package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/settlements")
class IncomeDesk {
  final Auth auth;
  final JdbcClient db;
  final Clock clock;

  IncomeDesk(Auth auth, JdbcClient db, Clock clock) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
  }

  record Policy(
      @NotNull @DecimalMin("0.0001") @DecimalMax("1000") @Digits(integer = 4, fraction = 4)
          BigDecimal pointsPerYuan) {}

  record Approval(
      @NotBlank @Size(max = 60) String requestKey,
      @NotBlank String memberId,
      @NotBlank String kind,
      @Min(1) @Max(1000000) long points,
      @NotNull LocalDate businessDate,
      @NotBlank @Size(max = 80) String reason,
      @NotNull List<@NotBlank @Size(max = 36) String> orderIds) {}

  record Day(long dueAt, long turnoverFen, long budget, long awarded, long postedAt) {}

  record Pending(
      String id,
      String name,
      String kind,
      long points,
      long dueAt,
      String reason,
      boolean posted,
      String hold) {}

  record Rate(long effectiveAt, BigDecimal pointsPerYuan, String actor) {}

  record Report(List<Day> days, List<Pending> approvals, List<Rate> rates) {}

  @GetMapping
  Report report(HttpServletRequest r) {
    auth.finance(r);
    return new Report(
        db.sql("SELECT * FROM settlement_day ORDER BY due_at DESC LIMIT 31")
            .query(Day.class)
            .list(),
        db.sql(
                "SELECT a.id,m.name,a.kind,a.points,a.due_at,a.reason,a.posted,h.reason hold FROM"
                    + " income_approval a JOIN mall_member m ON m.id=a.member_id LEFT JOIN"
                    + " income_hold h ON h.approval_id=a.id ORDER BY a.due_at DESC,a.id LIMIT 60")
            .query(Pending.class)
            .list(),
        db.sql(
                "SELECT effective_at,points_per_yuan,actor FROM settlement_policy ORDER BY"
                    + " effective_at DESC LIMIT 2")
            .query(Rate.class)
            .list());
  }

  @PostMapping("/policy")
  public void policy(HttpServletRequest r, @Valid @RequestBody Policy f) {
    var actor = auth.finance(r);
    long effective = BusinessDay.settlementAt(clock.millis());
    db.sql(
            "INSERT INTO settlement_policy(effective_at,points_per_yuan,actor) VALUES(?,?,?) ON"
                + " DUPLICATE KEY UPDATE points_per_yuan=?,actor=?")
        .params(effective, f.pointsPerYuan(), actor.name(), f.pointsPerYuan(), actor.name())
        .update();
  }

  @PostMapping("/approve")
  @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
  public void approve(HttpServletRequest r, @Valid @RequestBody Approval f) {
    var actor = auth.finance(r);
    if (!DailySettlement.BENEFITS.containsKey(f.kind())) throw MallException.bad("收益类型无效");
    LocalDate today = clock.instant().atZone(BusinessDay.ZONE).toLocalDate();
    if (f.businessDate().isAfter(today)) throw MallException.bad("营业日尚未发生");
    if ("SALES".equals(f.kind())
        && !db.sql(
                "SELECT mode FROM sales_policy WHERE effective_at<=? ORDER BY effective_at DESC"
                    + " LIMIT 1")
            .param(
                f.businessDate()
                    .plusDays(2)
                    .atStartOfDay(BusinessDay.ZONE)
                    .toInstant()
                    .toEpochMilli())
            .query(String.class)
            .optional()
            .orElse("CHECKED")
            .equals("CHECKED")) throw MallException.bad("该营业日的销售提成由系统计算，可在销售提成明细核对");
    db.sql("SELECT id FROM mall_member WHERE id=? FOR UPDATE")
        .param(f.memberId())
        .query(String.class)
        .optional()
        .orElseThrow(() -> MallException.bad("会员编号不存在"));
    if (db.sql("SELECT COUNT(*) FROM income_approval WHERE id=?")
            .param(f.requestKey())
            .query(Integer.class)
            .single()
        > 0) return;
    var sources = new LinkedHashMap<String, Integer>();
    boolean management = "MANAGEMENT".equals(f.kind()), sales = "SALES".equals(f.kind());
    if ((sales || management) && f.orderIds().isEmpty()) throw MallException.bad("请填写收益对应的销售订单号");
    long lastDue = 0;
    for (String id : new LinkedHashSet<>(f.orderIds())) {
      var basis =
          db.sql(
                  """
                  SELECT o.member_id,o.status,o.eligible_at,r.referrer_id,
                   o.amount_fen-COALESCE((SELECT SUM(c.amount_fen) FROM sale_refund c WHERE c.order_id=o.id AND c.completed_at IS NOT NULL),0) net
                  FROM mall_order o LEFT JOIN referred_order r ON r.order_id=o.id WHERE o.id=? AND o.kind='SALE' AND o.paid_at IS NOT NULL
                  """)
              .param(id)
              .query(Basis.class)
              .optional()
              .orElseThrow(() -> MallException.bad("找不到已付款的销售订单"));
      if (!Set.of("PAID", "SHIPPED", "DONE").contains(basis.status()))
        throw MallException.bad("关联订单已退单或正在退款");
      if ((sales || management) && basis.memberId().equals(f.memberId()))
        throw MallException.bad("自购订单只参与套餐分红");
      if (management && !f.memberId().equals(basis.referrerId()))
        throw MallException.bad("管理津贴须关联该会员推荐产生的销售");
      sources.put(id, basis.net());
      lastDue = Math.max(lastDue, basis.eligibleAt());
    }
    long due = Math.max(lastDue, BusinessDay.releaseFor(f.businessDate(), clock));
    queue(
        f.requestKey(), f.memberId(), f.kind(), f.points(), due, f.reason().strip(), actor.name());
    sources.forEach(
        (id, net) ->
            db.sql("INSERT INTO income_basis VALUES(?,?,?)")
                .params(f.requestKey(), id, net)
                .update());
  }

  void queue(
      String id, String member, String kind, long points, long due, String reason, String who) {
    db.sql(
            "INSERT INTO income_approval(id,member_id,kind,points,due_at,reason,actor)"
                + " VALUES(?,?,?,?,?,?,?)")
        .params(id, member, kind, points, due, reason, who)
        .update();
  }

  record Basis(String memberId, String status, long eligibleAt, String referrerId, int net) {}
}
