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
  final SalesCommissions commissions;

  IncomeDesk(Auth auth, JdbcClient db, Clock clock, SalesCommissions commissions) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
    this.commissions = commissions;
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

  record Report(List<Day> days, List<Pending> approvals, List<Rate> rates, Long firstUnconfiguredDue) {}

  private Long firstUnconfiguredDue() {
    return db.sql(
            """
            SELECT MIN(s.due_at) FROM settlement_source s
              WHERE s.due_at < COALESCE((SELECT MIN(effective_at) FROM settlement_policy),9223372036854775807)
                AND NOT EXISTS (SELECT 1 FROM settlement_day d WHERE d.due_at=s.due_at)
            """)
        .query(Long.class)
        .optional()
        .orElse(null);
  }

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
            .list(),
        firstUnconfiguredDue());
  }

  @PostMapping("/policy")
  @Transactional
  public void policy(HttpServletRequest r, @Valid @RequestBody Policy f) {
    var actor = auth.finance(r);
    long effective = BusinessDay.settlementAt(clock.millis());
    db.sql(
            "INSERT INTO settlement_policy(effective_at,points_per_yuan,actor) VALUES(?,?,?) ON"
                + " DUPLICATE KEY UPDATE points_per_yuan=?,actor=?")
        .params(effective, f.pointsPerYuan(), actor.name(), f.pointsPerYuan(), actor.name())
        .update();
    Long first = firstUnconfiguredDue();
    if (first == null) return;
    long before = db.sql("SELECT MIN(effective_at) FROM settlement_policy").query(Long.class).single();
    db.sql(
            "INSERT INTO settlement_policy(effective_at,points_per_yuan,actor) VALUES(?,?,?)"
                + " ON DUPLICATE KEY UPDATE effective_at=effective_at")
        .params(first, f.pointsPerYuan(), actor.name())
        .update();
    db.sql(
            "INSERT INTO settlement_backfill(first_due_at,before_due_at,release_at) VALUES(?,?,?)"
                + " ON DUPLICATE KEY UPDATE first_due_at=first_due_at")
        .params(first, before, BusinessDay.nextMidnight(clock.millis()))
        .update();
  }

  @PostMapping("/approve")
  @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
  public void approve(HttpServletRequest r, @Valid @RequestBody Approval f) {
    var actor = auth.finance(r);
    if (!DailySettlement.BENEFITS.containsKey(f.kind())) throw MallException.bad("收益类型无效");
    if ("MANAGEMENT".equals(f.kind())) throw MallException.bad("请到「管理津贴」核定，同一会员同一考核期间只发放一次");
    LocalDate today = clock.instant().atZone(BusinessDay.ZONE).toLocalDate();
    if (f.businessDate().isAfter(today)) throw MallException.bad("营业日尚未发生");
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
    if ("SALES".equals(f.kind())) {
      long tradingSlot =
          f.businessDate().plusDays(2).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
      var checked = commissions.checkApproval(f, tradingSlot);
      long due = BusinessDay.releaseFor(f.businessDate(), clock);
      queue(f.requestKey(), f.memberId(), f.kind(), f.points(), due, f.reason().strip(), actor.name());
      db.sql("INSERT INTO sales_checked_approval(due_at,member_id,approval_id) VALUES(?,?,?)")
          .params(tradingSlot, f.memberId(), f.requestKey())
          .update();
      checked.forEach(
          order -> db.sql("INSERT INTO income_basis VALUES(?,?,?)")
              .params(f.requestKey(), order.id(), order.netFen())
              .update());
      return;
    }
    var sources = new LinkedHashMap<String, Integer>();
    long lastDue = 0;
    for (String id : new LinkedHashSet<>(f.orderIds())) {
      var basis =
          db.sql(
                  """
                  SELECT o.status,o.eligible_at,
                   o.amount_fen-COALESCE((SELECT SUM(c.amount_fen) FROM sale_refund c WHERE c.order_id=o.id AND c.completed_at IS NOT NULL),0) net
                  FROM mall_order o WHERE o.id=? AND o.kind='SALE' AND o.paid_at IS NOT NULL
                  """)
              .param(id)
              .query(Basis.class)
              .optional()
              .orElseThrow(() -> MallException.bad("找不到已付款的销售订单"));
      if (!Set.of("PAID", "SHIPPED", "DONE").contains(basis.status()))
        throw MallException.bad("关联订单已退单或正在退款");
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

  record Basis(String status, long eligibleAt, int net) {}
}
