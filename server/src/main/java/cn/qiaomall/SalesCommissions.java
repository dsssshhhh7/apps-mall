package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/sales-commissions")
class SalesCommissions {
  final JdbcClient db;
  final JdbcTemplate batch;
  final Clock clock;
  final Auth auth;

  SalesCommissions(JdbcClient db, JdbcTemplate batch, Clock clock, Auth auth) {
    this.db = db;
    this.batch = batch;
    this.clock = clock;
    this.auth = auth;
  }

  record Policy(long effectiveAt, String mode, String threshold, String actor) {}

  record Setting(
      @NotNull @Pattern(regexp = "CHECKED|SPLIT|REDEEM") String mode,
      @NotNull @Pattern(regexp = "OWN_TIER|REFERRED_SALES") String threshold) {}

  @GetMapping("/policies")
  List<Policy> policies(HttpServletRequest r) {
    auth.finance(r);
    return db.sql(
            "SELECT effective_at,mode,threshold_kind AS threshold,actor FROM sales_policy ORDER BY"
                + " effective_at DESC LIMIT 12")
        .query(Policy.class)
        .list();
  }

  @PostMapping("/policies")
  void configure(HttpServletRequest r, @Valid @RequestBody Setting f) {
    var who = auth.finance(r);
    long effective = BusinessDay.settlementAt(clock.millis());
    db.sql(
            "INSERT INTO sales_policy(effective_at,mode,threshold_kind,actor) VALUES(?,?,?,?) ON"
                + " DUPLICATE KEY UPDATE mode=?,threshold_kind=?,actor=?")
        .params(effective, f.mode(), f.threshold(), who.name(), f.mode(), f.threshold(), who.name())
        .update();
  }

  record Network(String memberId, String referrerId) {}

  record Performance(String memberId, long units, long netFen) {}

  record Evidence(String memberId, String sourceId, String direction, int depth, long base) {}

  record Rule(int up, int down) {}

  static Rule reach(long units, long thresholdFen) {
    if (units >= 5 && thresholdFen >= 1499800) return new Rule(10, 10);
    if (units >= 3 && thresholdFen >= 499800) return new Rule(8, 8);
    if (units >= 2) return new Rule(6, 6);
    if (units == 1) return new Rule(4, 4);
    return new Rule(2, 0);
  }

  record Award(String memberId, long gross, boolean split) {}

  List<Award> calculate(long slot, List<DailySettlement.Lot> lots, Map<String, Long> poolIncome) {
    var policy =
        db.sql(
                "SELECT effective_at,mode,threshold_kind AS threshold,actor FROM sales_policy WHERE"
                    + " effective_at<=? ORDER BY effective_at DESC LIMIT 1")
            .param(slot)
            .query(Policy.class)
            .optional();
    if (policy.isEmpty() || poolIncome.isEmpty()) return List.of();
    var settings = policy.get();
    boolean checkedMode = settings.mode().equals("CHECKED");
    var own = new HashMap<String, Integer>();
    for (var l : lots) own.merge(l.memberId(), l.priceFen(), Math::max);
    var direct = new HashMap<String, Performance>();
    db.sql(
            """
            SELECT r.referrer_id member_id,
             SUM(CASE WHEN l.cap_points>0 THEN l.quantity-COALESCE(b.quantity,0) ELSE 0 END) units,
             SUM(1.0*l.price_fen*(l.quantity-COALESCE(b.quantity,0))) net_fen
            FROM referred_order r JOIN settlement_source s ON s.order_id=r.order_id
            JOIN mall_order o ON o.id=r.order_id JOIN order_line l ON l.order_id=r.order_id
            LEFT JOIN returned_line b ON b.order_id=l.order_id AND b.item_id=l.item_id
            WHERE s.due_at<=? AND o.status IN ('PAID','SHIPPED','DONE') GROUP BY r.referrer_id
            """)
        .param(slot)
        .query(Performance.class)
        .list()
        .forEach(p -> direct.put(p.memberId(), p));
    long endOfTradingDay =
        Instant.ofEpochMilli(slot).atZone(BusinessDay.ZONE).minusDays(1).toInstant().toEpochMilli();
    var parent = new HashMap<String, String>();
    db.sql("SELECT member_id,referrer_id FROM member_referral WHERE linked_at<?")
        .param(endOfTradingDay)
        .query(Network.class)
        .list()
        .forEach(edge -> parent.put(edge.memberId(), edge.referrerId()));
    var limits = new HashMap<String, Rule>();
    own.forEach(
        (member, tier) -> {
          var performance = direct.getOrDefault(member, new Performance(member, 0, 0));
          limits.put(
              member,
              reach(
                  performance.units(),
                  settings.threshold().equals("OWN_TIER") ? tier : performance.netFen()));
        });
    // Visit each ancestor/descendant pair once. Only today's package dividend is a commission base.
    var entries = new ArrayList<Evidence>();
    for (String descendant : own.keySet()) {
      String ancestor = parent.get(descendant);
      for (int depth = 1;
          ancestor != null && depth <= 10;
          depth++, ancestor = parent.get(ancestor)) {
        long above = poolIncome.getOrDefault(ancestor, 0L),
            below = poolIncome.getOrDefault(descendant, 0L);
        if (above > 0 && limits.get(descendant).up() >= depth)
          entries.add(new Evidence(descendant, ancestor, "UP", depth, above));
        var limit = limits.get(ancestor);
        if (below > 0 && limit != null && limit.down() >= depth)
          entries.add(new Evidence(ancestor, descendant, "DOWN", depth, below));
      }
    }
    // A legacy manual payment may have posted while the pool budget was still unconfigured.
    // An unpaid legacy approval is held separately and must not suppress the correct calculation.
    var previouslyPaid =
        db.sql(
                "SELECT member_id FROM income_approval WHERE kind='SALES' AND due_at=? AND"
                    + " posted=TRUE")
            .param(slot)
            .query(String.class)
            .set();
    entries.removeIf(e -> previouslyPaid.contains(e.memberId()));
    var sums = new TreeMap<String, Long>();
    for (var e : entries) sums.merge(e.memberId(), e.base(), Math::addExact);
    var awards = new ArrayList<Award>();
    for (var row : sums.entrySet()) {
      String member = row.getKey();
      long base = row.getValue();
      int carry =
          db.sql(
                  "SELECT carry_out FROM sales_result WHERE member_id=? AND due_at<? ORDER BY"
                      + " due_at DESC LIMIT 1")
              .params(member, slot)
              .query(Integer.class)
              .optional()
              .orElse(0);
      long total = Math.addExact(base, carry), amount = total / 10;
      var rule = limits.get(member);
      var stats = direct.get(member);
      db.sql(
              "INSERT INTO"
                  + " sales_result(due_at,member_id,units,up_depth,down_depth,base_points,carry_in,carry_out,awarded,mode)"
                  + " VALUES(?,?,?,?,?,?,?,?,?,?)")
          .params(
              slot,
              member,
              stats == null ? 0 : stats.units(),
              rule.up(),
              rule.down(),
              base,
              carry,
              total % 10,
              amount,
              settings.mode())
          .update();
      if (amount > 0 && !checkedMode)
        awards.add(new Award(member, amount, settings.mode().equals("SPLIT")));
    }
    batch.batchUpdate(
        "INSERT INTO sales_basis(due_at,member_id,source_id,direction,depth,base_points)"
            + " VALUES(?,?,?,?,?,?)",
        entries,
        400,
        (ps, e) -> {
          ps.setLong(1, slot);
          ps.setString(2, e.memberId());
          ps.setString(3, e.sourceId());
          ps.setString(4, e.direction());
          ps.setInt(5, e.depth());
          ps.setLong(6, e.base());
        });
    return awards;
  }

  record SourceOrder(String id, String memberId, long basePoints, int netFen) {}

  List<SourceOrder> checkApproval(IncomeDesk.Approval form, long tradingSlot) {
    var result =
        db.sql(
                "SELECT base_points,carry_in FROM sales_result WHERE due_at=? AND member_id=? AND"
                    + " mode='CHECKED'")
            .params(tradingSlot, form.memberId())
            .query(CheckedTotal.class)
            .optional()
            .orElseThrow(() -> MallException.bad("请先按手工核定口径完成该营业日结算，并确认会员有可核定的销售提成"));
    var ids = new LinkedHashSet<>(form.orderIds());
    if (ids.isEmpty()) throw MallException.bad("请填写提成来源会员的分红订单号");
    var sources =
        db.sql(
                """
                SELECT o.id,o.member_id,b.base_points,o.amount_fen-COALESCE(
                  (SELECT SUM(r.amount_fen) FROM sale_refund r WHERE r.order_id=o.id AND r.completed_at IS NOT NULL),0) net_fen
                FROM sales_basis b JOIN mall_order o ON o.member_id=b.source_id
                WHERE b.due_at=:slot AND b.member_id=:member AND o.id IN (:ids)
                  AND o.status IN ('PAID','SHIPPED','DONE') AND o.eligible_at<=:slot
                  AND EXISTS (SELECT 1 FROM pool_allocation a WHERE a.due_at=b.due_at AND a.order_id=o.id)
                """)
            .param("slot", tradingSlot)
            .param("member", form.memberId())
            .param("ids", ids)
            .query(SourceOrder.class)
            .list();
    if (sources.size() != ids.size()) throw MallException.bad("存在无有效上下级提成关系或未参与本期分红的来源订单");
    var byMember = new HashMap<String, Long>();
    sources.forEach(source -> byMember.put(source.memberId(), source.basePoints()));
    long base = byMember.values().stream().mapToLong(Long::longValue).sum();
    long limit = (base + (base == result.basePoints() ? result.carryIn() : 0)) / 10;
    if (form.points() > limit) throw MallException.bad("核定积分超过所选来源可计提的 " + limit + " 分");
    var existing =
        db.sql(
                "SELECT COALESCE(h.reason,'') FROM sales_checked_approval c LEFT JOIN income_hold h"
                    + " ON h.approval_id=c.approval_id WHERE c.due_at=? AND c.member_id=?")
            .params(tradingSlot, form.memberId())
            .query(String.class)
            .optional();
    if (existing.isPresent()) {
      if (!existing.get().startsWith("已撤销")) throw MallException.bad("该会员本营业日已有销售提成核定记录");
      db.sql("DELETE FROM sales_checked_approval WHERE due_at=? AND member_id=?")
          .params(tradingSlot, form.memberId())
          .update();
    }
    return sources;
  }

  private record CheckedTotal(long basePoints, int carryIn) {}

  record Row(
      String memberId,
      String name,
      long units,
      int upDepth,
      int downDepth,
      long basePoints,
      int carryIn,
      int carryOut,
      long awarded,
      String mode,
      Long confirmedPoints,
      boolean posted) {}

  @GetMapping
  List<Row> rows(
      HttpServletRequest r,
      @RequestParam LocalDate businessDate,
      @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    long slot = businessDate.plusDays(2).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
    return db.sql(
            "SELECT"
                + " s.member_id,m.name,s.units,s.up_depth,s.down_depth,s.base_points,s.carry_in,s.carry_out,s.awarded,s.mode,"
                + " CASE WHEN h.reason LIKE '已撤销%' THEN NULL ELSE a.points END confirmed_points,"
                + " COALESCE(a.posted,FALSE) posted FROM sales_result s JOIN mall_member m ON"
                + " m.id=s.member_id LEFT JOIN sales_checked_approval c ON c.member_id=s.member_id"
                + " AND c.due_at=s.due_at LEFT JOIN income_approval a ON a.id=c.approval_id LEFT"
                + " JOIN income_hold h ON h.approval_id=a.id WHERE s.due_at=? ORDER BY s.awarded"
                + " DESC,s.member_id LIMIT 30 OFFSET ?")
        .params(slot, Math.clamp((long) page, 0, 100000) * 30)
        .query(Row.class)
        .list();
  }

  record Source(String name, String direction, int depth, long basePoints, String orderId) {}

  @GetMapping("/{member}/sources")
  List<Source> sources(
      HttpServletRequest r,
      @PathVariable String member,
      @RequestParam LocalDate businessDate,
      @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    long slot = businessDate.plusDays(2).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
    return db.sql(
            "SELECT m.name,s.direction,s.depth,s.base_points, (SELECT MIN(a.order_id) FROM"
                + " mall_order o JOIN pool_allocation a ON a.order_id=o.id AND a.due_at=s.due_at"
                + " WHERE o.member_id=s.source_id) order_id FROM sales_basis s JOIN mall_member m"
                + " ON m.id=s.source_id WHERE s.due_at=? AND s.member_id=? ORDER BY"
                + " s.direction,s.depth,s.source_id LIMIT 50 OFFSET ?")
        .params(slot, member, Math.clamp((long) page, 0, 100000) * 50)
        .query(Source.class)
        .list();
  }
}
