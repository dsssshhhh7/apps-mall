package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class TradingStatements {
  final JdbcClient db;
  final org.springframework.jdbc.core.JdbcTemplate batch;
  final Auth auth;
  final Clock clock;
  final IncomeDesk income;

  TradingStatements(
      JdbcClient db,
      org.springframework.jdbc.core.JdbcTemplate batch,
      Auth auth,
      Clock clock,
      IncomeDesk income) {
    this.batch = batch;
    this.db = db;
    this.auth = auth;
    this.clock = clock;
    this.income = income;
  }

  record ManagementForm(
      @NotBlank @Size(max = 48) String requestKey,
      @NotBlank String memberId,
      @NotNull LocalDate start,
      @NotNull LocalDate end,
      @Min(0) Long assessedFen,
      @Positive @Max(999999999999L) long basisFen,
      @NotBlank @Size(max = 80) String reason) {}

  record StoreForm(
      @NotBlank @Size(max = 48) String requestKey,
      @NotBlank String storeId,
      @NotBlank String partnerId,
      String allowanceMember,
      @NotNull LocalDate start,
      @NotNull LocalDate end,
      @Min(0) @Max(999999999999L) long capitalFen,
      @Min(0) @Max(999999999999L) long revenueFen,
      @Min(0) @Max(999999999999L) long costFen,
      @Min(0) @Max(999999999999L) long basisFen,
      boolean creditPoints,
      @NotBlank @Size(max = 80) String reason) {}

  record VehicleForm(
      @NotBlank @Size(max = 48) String requestKey,
      @NotBlank String memberId,
      @NotNull LocalDate businessDate,
      @NotBlank @Size(max = 80) String model,
      @NotBlank @Size(max = 80) String reason) {}

  record Management(
      String id,
      String name,
      LocalDate startDay,
      LocalDate endDay,
      long netFen,
      long assessedFen,
      long basisFen,
      String rankName,
      int rate,
      long amountFen,
      long points,
      String reason,
      String state) {}

  record StoreReport(
      String id,
      String store,
      String partner,
      String allowanceMember,
      LocalDate startDay,
      LocalDate endDay,
      long capitalFen,
      long revenueFen,
      long costFen,
      long basisFen,
      long companyFen,
      long partnerFen,
      long allowanceFen,
      long partnerPoints,
      long allowancePoints,
      long dueAt,
      String reason) {}

  record Vehicle(
      String id,
      String name,
      LocalDate businessDate,
      String modelName,
      String reason,
      long dueAt,
      Long deliveredAt) {}

  record Report(List<Management> management, List<StoreReport> stores, List<Vehicle> vehicles) {}

  record SaleBasis(String orderId, long netFen, long dueAt) {}

  record Assessment(
      long netFen,
      long assessedFen,
      long basisFen,
      String rankName,
      int rate,
      long amountFen,
      long points,
      long dueAt) {
    @com.fasterxml.jackson.annotation.JsonProperty String proof(){return Auth.digest(toString());}
  }

  record StoreAmounts(
      long companyCapitalFen,
      long partnerCapitalFen,
      long netFen,
      long companyFen,
      long partnerFen,
      long allowanceFen,
      long partnerPoints,
      long allowancePoints,
      long dueAt) {
    @com.fasterxml.jackson.annotation.JsonProperty String proof(){return Auth.digest(toString());}
  }

  private void period(LocalDate from, LocalDate end) {
    if (from.isAfter(end) || end.isAfter(clock.instant().atZone(BusinessDay.ZONE).toLocalDate()))
      throw MallException.bad("请选择已经发生的营业日期");
  }

  private void lockMember(String id) {
    db.sql("SELECT id FROM mall_member WHERE id=? FOR UPDATE")
        .param(id)
        .query(String.class)
        .optional()
        .orElseThrow(() -> MallException.bad("会员编号不存在"));
  }

  private long points(long positiveFen, long target) {
    if (positiveFen <= 0) return 0;
    var ratio =
        db.sql(
                "SELECT points_per_yuan FROM settlement_policy WHERE effective_at<=? ORDER BY"
                    + " effective_at DESC LIMIT 1")
            .param(target)
            .query(BigDecimal.class)
            .optional()
            .orElseThrow(() -> MallException.bad("请先设置预算折分比例"));
    return BigDecimal.valueOf(positiveFen, 2)
        .multiply(ratio)
        .setScale(0, RoundingMode.DOWN)
        .longValueExact();
  }

  List<SaleBasis> sources(ManagementForm f) {
    period(f.start(), f.end());
    return db.sql(
            """
            SELECT o.id order_id,o.amount_fen-COALESCE((SELECT SUM(x.amount_fen) FROM sale_refund x WHERE x.order_id=o.id AND x.completed_at IS NOT NULL),0) net_fen,
             s.due_at FROM referred_order r JOIN mall_order o ON o.id=r.order_id JOIN settlement_source s ON s.order_id=o.id
             WHERE r.referrer_id=? AND o.member_id<>r.referrer_id AND o.paid_at>=? AND o.paid_at<? AND o.status IN ('PAID','SHIPPED','DONE')
             ORDER BY o.id
            """)
        .params(
            f.memberId(),
            f.start().atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli(),
            f.end().plusDays(1).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli())
        .query(SaleBasis.class)
        .list();
  }

  Assessment assess(ManagementForm f, List<SaleBasis> sources) {
    long net = sources.stream().mapToLong(SaleBasis::netFen).sum(),
        assessed = f.assessedFen() == null ? net : f.assessedFen();
    if (assessed > net) throw MallException.bad("核定考核业绩超过推荐订单净额");
    long[] levels = {10000000L, 30000000L, 100000000L, 300000000L, 1000000000L};
    String[] names = {"主管", "主任", "总监", "经理", "总裁"};
    int[] rates = {5, 9, 13, 16, 20};
    String rank = "未达标";
    int rate = 0;
    for (int i = 0; i < levels.length && assessed >= levels[i]; i++) {
      rank = names[i];
      rate = rates[i];
    }
    long due =
        Math.max(
            BusinessDay.releaseFor(f.end(), clock),
            sources.stream().mapToLong(SaleBasis::dueAt).max().orElse(0));
    long amount = f.basisFen() * rate / 100;
    return new Assessment(
        net, assessed, f.basisFen(), rank, rate, amount, points(amount, due), due);
  }

  @PostMapping("/admin/statements/management/preview")
  Assessment preview(HttpServletRequest r, @Valid @RequestBody ManagementForm f) {
    auth.finance(r);
    return assess(f, sources(f));
  }

  @PostMapping("/admin/statements/management")
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void management(HttpServletRequest r, @Valid @RequestBody ManagementForm f) {
    var actor = auth.finance(r);
    lockMember(f.memberId());
    if (db.sql("SELECT COUNT(*) FROM management_statement WHERE id=?")
            .param(f.requestKey())
            .query(Integer.class)
            .single()
        > 0) return;
    if (db.sql(
                "SELECT COUNT(*) FROM management_statement WHERE member_id=? AND start_day<=? AND"
                    + " end_day>=?")
            .params(f.memberId(), f.end(), f.start())
            .query(Integer.class)
            .single()
        > 0) throw MallException.bad("该会员所选期间已有管理津贴核算记录");
    var basis = sources(f);
    var a = assess(f, basis);
    if(r.getParameter("quote")!=null&&!a.proof().equals(r.getParameter("quote")))throw MallException.bad("金额已更新，请重新计算后确认");
    if (a.rate() == 0 || a.points() == 0) throw MallException.bad("未达到津贴档位或可入账积分不足一分");
    db.sql("INSERT INTO management_statement VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")
        .params(
            f.requestKey(),
            f.memberId(),
            f.start(),
            f.end(),
            a.netFen(),
            a.assessedFen(),
            a.basisFen(),
            a.rankName(),
            a.rate(),
            a.amountFen(),
            a.points(),
            f.reason(),
            actor.name())
        .update();
    String key = "m:" + f.requestKey();
    income.queue(key, f.memberId(), "MANAGEMENT", a.points(), a.dueAt(), f.reason(), actor.name());
    batch.batchUpdate(
        "INSERT INTO income_basis VALUES(?,?,?)",
        basis,
        400,
        (ps, b) -> {
          ps.setString(1, key);
          ps.setString(2, b.orderId());
          ps.setLong(3, b.netFen());
        });
  }

  private StoreAmounts amounts(StoreForm f) {
    period(f.start(), f.end());
    long due = BusinessDay.releaseFor(f.end(), clock),
        companyCapital = f.capitalFen() * 51 / 100,
        net = f.revenueFen() - f.costFen();
    long distributable=Math.max(0,net),company = distributable * 30 / 100, partner = distributable - company, allowance = f.basisFen() / 10;
    return new StoreAmounts(
        companyCapital,
        f.capitalFen() - companyCapital,
        net,
        company,
        partner,
        allowance,
        f.creditPoints() ? points(partner, due) : 0,
        f.creditPoints() ? points(allowance, due) : 0,
        due);
  }

  @PostMapping("/admin/statements/store/preview")
  StoreAmounts previewStore(HttpServletRequest r, @Valid @RequestBody StoreForm f) {
    auth.finance(r);
    return amounts(f);
  }

  @PostMapping("/admin/statements/store")
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void store(HttpServletRequest r, @Valid @RequestBody StoreForm f) {
    var who = auth.finance(r);
    db.sql("SELECT id FROM mall_store WHERE id=? FOR UPDATE")
        .param(f.storeId())
        .query(String.class)
        .optional()
        .orElseThrow(() -> MallException.bad("门店不存在"));
    if (db.sql("SELECT COUNT(*) FROM store_statement WHERE id=?")
            .param(f.requestKey())
            .query(Integer.class)
            .single()
        > 0) return;
    var a = amounts(f);
    if(r.getParameter("quote")!=null&&!a.proof().equals(r.getParameter("quote")))throw MallException.bad("金额已更新，请重新计算后确认");
    lockMember(f.partnerId());
    String recipient =
        f.allowanceMember() == null || f.allowanceMember().isBlank() ? null : f.allowanceMember();
    if (a.allowanceFen() > 0) {
      if (recipient == null) throw MallException.bad("请指定社区店津贴领取人");
      lockMember(recipient);
    }
    if (db.sql(
                "SELECT COUNT(*) FROM store_statement WHERE store_id=? AND start_day<=? AND"
                    + " end_day>=?")
            .params(f.storeId(), f.end(), f.start())
            .query(Integer.class)
            .single()
        > 0) throw MallException.bad("该门店所选期间已有结算单");
    db.sql("INSERT INTO store_statement VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")
        .params(
            f.requestKey(),
            f.storeId(),
            f.partnerId(),
            recipient,
            f.start(),
            f.end(),
            f.capitalFen(),
            f.revenueFen(),
            f.costFen(),
            f.basisFen(),
            a.companyFen(),
            a.partnerFen(),
            a.allowanceFen(),
            a.partnerPoints(),
            a.allowancePoints(),
            a.dueAt(),
            f.reason(),
            who.name())
        .update();
    if (a.partnerPoints() > 0)
      income.queue(
          "p:" + f.requestKey(),
          f.partnerId(),
          "PARTNER",
          a.partnerPoints(),
          a.dueAt(),
          f.reason(),
          who.name());
    if (a.allowancePoints() > 0)
      income.queue(
          "t:" + f.requestKey(),
          recipient,
          "STORE",
          a.allowancePoints(),
          a.dueAt(),
          f.reason(),
          who.name());
  }

  @PostMapping("/admin/statements/vehicles")
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void vehicle(HttpServletRequest r, @Valid @RequestBody VehicleForm f) {
    var who = auth.finance(r);
    period(f.businessDate(), f.businessDate());
    lockMember(f.memberId());
    db.sql(
            "INSERT INTO vehicle_benefit(id,member_id,business_date,model_name,reason,due_at,actor)"
                + " VALUES(?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id")
        .params(
            f.requestKey(),
            f.memberId(),
            f.businessDate(),
            f.model(),
            f.reason(),
            BusinessDay.releaseFor(f.businessDate(), clock),
            who.name())
        .update();
  }

  @PostMapping("/admin/statements/vehicles/{id}/deliver")
  void deliver(HttpServletRequest r, @PathVariable String id) {
    var who = auth.finance(r);
    var item =
        db.sql("SELECT due_at FROM vehicle_benefit WHERE id=?")
            .param(id)
            .query(Long.class)
            .optional()
            .orElseThrow(MallException::missing);
    if (item > clock.millis()) throw MallException.bad("福利尚未到发放时间");
    db.sql(
            "UPDATE vehicle_benefit SET delivered_at=?,delivered_by=? WHERE id=? AND delivered_at"
                + " IS NULL")
        .params(clock.millis(), who.name(), id)
        .update();
  }

  private static final String STORE_SQL =
      "SELECT s.id,t.name store,p.name partner,m.name"
          + " allowance_member,s.start_day,s.end_day,s.capital_fen,s.revenue_fen,s.cost_fen,s.basis_fen,s.company_fen,s.partner_fen,s.allowance_fen,s.partner_points,s.allowance_points,s.due_at,s.reason"
          + " FROM store_statement s JOIN mall_store t ON t.id=s.store_id JOIN mall_member p ON"
          + " p.id=s.partner_id LEFT JOIN mall_member m ON m.id=s.allowance_member";
  private static final String CAR_SQL =
      "SELECT v.id,m.name,v.business_date,v.model_name,v.reason,v.due_at,v.delivered_at FROM"
          + " vehicle_benefit v JOIN mall_member m ON m.id=v.member_id";

  @GetMapping("/admin/statements")
  Report report(HttpServletRequest r, @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    long offset = Math.clamp((long) page, 0, 100000) * 30;
    return new Report(
        db.sql(
                "SELECT"
                    + " s.id,m.name,s.start_day,s.end_day,s.net_fen,s.assessed_fen,s.basis_fen,s.rank_name,s.rate,s.amount_fen,s.points,s.reason,CASE"
                    + " WHEN h.reason LIKE '已撤销%' THEN 'VOID' WHEN h.approval_id IS NOT NULL THEN 'HOLD' WHEN a.posted THEN 'POSTED' ELSE"
                    + " 'PENDING' END state FROM management_statement s JOIN mall_member m ON"
                    + " m.id=s.member_id JOIN income_approval a ON a.id=CONCAT('m:',s.id) LEFT JOIN"
                    + " income_hold h ON h.approval_id=a.id ORDER BY s.end_day DESC,s.id LIMIT 30"
                    + " OFFSET ?")
            .param(offset)
            .query(Management.class)
            .list(),
        db.sql(STORE_SQL + " ORDER BY s.end_day DESC,s.id LIMIT 30 OFFSET ?")
            .param(offset)
            .query(StoreReport.class)
            .list(),
        db.sql(CAR_SQL + " ORDER BY v.due_at DESC,v.id LIMIT 30 OFFSET ?")
            .param(offset)
            .query(Vehicle.class)
            .list());
  }

  record OwnStore(
      String id,
      String store,
      LocalDate startDay,
      LocalDate endDay,
      long partnerFen,
      long allowanceFen,
      long partnerPoints,
      long allowancePoints,
      long dueAt) {}

  record MyBenefits(List<OwnStore> stores, List<Vehicle> vehicles) {}

  @GetMapping("/me/benefits")
  MyBenefits member(HttpServletRequest r, @RequestParam(defaultValue = "0") int page) {
    String id = auth.member(r).id();
    long offset = Math.clamp((long) page, 0, 100000) * 30;
    return new MyBenefits(
        db.sql(
                "SELECT s.id,t.name store,s.start_day,s.end_day,CASE WHEN s.partner_id=? THEN"
                    + " s.partner_fen ELSE 0 END partner_fen,CASE WHEN s.allowance_member=? THEN"
                    + " s.allowance_fen ELSE 0 END allowance_fen,CASE WHEN s.partner_id=? THEN"
                    + " s.partner_points ELSE 0 END partner_points,CASE WHEN s.allowance_member=?"
                    + " THEN s.allowance_points ELSE 0 END allowance_points,s.due_at FROM"
                    + " store_statement s JOIN mall_store t ON t.id=s.store_id WHERE"
                    + " (s.partner_id=? OR s.allowance_member=?) AND s.due_at<=? ORDER BY s.due_at"
                    + " DESC,s.id LIMIT 30 OFFSET ?")
            .params(id, id, id, id, id, id, clock.millis(), offset)
            .query(OwnStore.class)
            .list(),
        db.sql(
                CAR_SQL
                    + " WHERE v.member_id=? AND v.due_at<=? ORDER BY v.due_at DESC,v.id LIMIT 30"
                    + " OFFSET ?")
            .params(id, clock.millis(), offset)
            .query(Vehicle.class)
            .list());
  }
}
