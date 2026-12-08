package cn.qiaomall;

import java.math.*;
import java.time.Clock;
import java.util.*;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
class DailySettlement {
  final JdbcClient db;
  final Orders orders;
  final Clock clock;
  final TransactionTemplate tx;

  final SalesCommissions commissions;
  final TradingStatements statements;

  DailySettlement(
      JdbcClient db,
      Orders orders,
      Clock clock,
      TransactionTemplate tx,
      SalesCommissions commissions,
      TradingStatements statements) {
    this.commissions = commissions;
    this.statements = statements;
    this.db = db;
    this.orders = orders;
    this.clock = clock;
    this.tx = tx;
  }

  record Lot(
      String orderId,
      String itemId,
      String memberId,
      int poolLevel,
      int priceFen,
      int quantity,
      long room) {}

  record Approved(String id, String memberId, String kind, long points, String reason) {}

  static final Map<String, String> BENEFITS =
      Map.of(
          "SALES",
          "销售提成",
          "MANAGEMENT",
          "管理津贴",
          "STORE",
          "社区店津贴",
          "PARTNER",
          "门店利润分配",
          "WELFARE",
          "福利津贴");

  @Scheduled(cron = "0 0 0 * * *", zone = "Asia/Shanghai")
  @Scheduled(fixedDelay = 60000, initialDelay = 60000)
  @EventListener(ApplicationReadyEvent.class)
  public void postDue() {
    long cutoff = BusinessDay.midnight(clock.millis());
    var due =
        db.sql(
                """
                SELECT DISTINCT s.due_at FROM settlement_source s
                 WHERE s.due_at<=? AND NOT EXISTS(SELECT 1 FROM settlement_day d WHERE d.due_at=s.due_at)
                   AND EXISTS(SELECT 1 FROM settlement_policy r WHERE r.effective_at<=s.due_at)
                   AND NOT EXISTS(SELECT 1 FROM settlement_backfill b
                     WHERE s.due_at>=b.first_due_at AND s.due_at<b.before_due_at AND b.release_at>?)
                UNION SELECT a.due_at FROM income_approval a WHERE a.due_at<=? AND a.posted=FALSE AND NOT EXISTS (SELECT 1 FROM income_hold h WHERE h.approval_id=a.id)
                ORDER BY due_at
                """)
            .params(cutoff, cutoff, cutoff)
            .query(Long.class)
            .list();
    for (long slot : due) tx.executeWithoutResult(t -> post(slot));
  }

  private void post(long slot) {
    var ratio =
        db.sql(
                "SELECT points_per_yuan FROM settlement_policy WHERE effective_at<=? ORDER BY"
                    + " effective_at DESC LIMIT 1")
            .param(slot)
            .query(BigDecimal.class)
            .optional();
    if (ratio.isPresent()
        && db.sql(
                "SELECT COUNT(*) FROM settlement_backfill WHERE first_due_at<=?"
                    + " AND before_due_at>? AND release_at>?")
            .params(slot, slot, BusinessDay.midnight(clock.millis()))
            .query(Integer.class)
            .single()
            == 0
        && db.sql("SELECT COUNT(*) FROM settlement_source WHERE due_at=?")
                .param(slot)
                .query(Long.class)
                .single()
            > 0) {
      db.sql(
              "INSERT INTO settlement_day(due_at,turnover_fen,budget,awarded,posted_at)"
                  + " VALUES(?,0,0,0,0) ON DUPLICATE KEY UPDATE due_at=due_at")
          .param(slot)
          .update();
      if (db.sql("SELECT posted_at FROM settlement_day WHERE due_at=? FOR UPDATE")
              .param(slot)
              .query(Long.class)
              .single()
          == 0) {
        db.sql(
                """
                INSERT INTO settlement_order(due_at,order_id,amount_fen,refund_fen,net_fen,status)
                SELECT ?,q.id,q.amount_fen,q.refunded,CASE WHEN q.status IN ('PAID','SHIPPED','DONE') THEN q.amount_fen-q.refunded ELSE 0 END,q.status
                 FROM (SELECT o.id,o.amount_fen,o.status,COALESCE((SELECT SUM(r.amount_fen) FROM sale_refund r WHERE r.order_id=o.id AND r.completed_at IS NOT NULL),CASE WHEN o.status='REFUNDED' THEN o.amount_fen ELSE 0 END) refunded
                  FROM settlement_source s JOIN mall_order o ON o.id=s.order_id WHERE s.due_at=?) q
                """)
            .params(slot, slot)
            .update();
        long fen =
            db.sql("SELECT COALESCE(SUM(net_fen),0) FROM settlement_order WHERE due_at=?")
                .param(slot)
                .query(Long.class)
                .single();
        long budget =
            BigDecimal.valueOf(fen)
                .multiply(ratio.get())
                .multiply(new BigDecimal("0.004"))
                .setScale(0, RoundingMode.DOWN)
                .longValueExact();
        long awarded = distribute(slot, budget);
        db.sql(
                "UPDATE settlement_day SET turnover_fen=?,budget=?,awarded=?,posted_at=? WHERE"
                    + " due_at=?")
            .params(fen, budget, awarded, clock.millis(), slot)
            .update();
      }
    }
    var approved =
        db.sql(
                "SELECT id,member_id,kind,points,reason FROM income_approval WHERE due_at=? AND"
                    + " posted=FALSE AND NOT EXISTS (SELECT 1 FROM income_hold h WHERE"
                    + " h.approval_id=income_approval.id) ORDER BY member_id,id FOR UPDATE")
            .param(slot)
            .query(Approved.class)
            .list();
    for (var a : approved) {
      Long points =
          "MANAGEMENT".equals(a.kind()) ? statements.managementPoints(a, slot) : Long.valueOf(a.points());
      if (points == null) continue;
      if ("SALES".equals(a.kind())
          && db.sql("SELECT COUNT(*) FROM sales_checked_approval WHERE approval_id=?")
                  .param(a.id())
                  .query(Long.class)
                  .single()
              == 0) {
        db.sql("INSERT INTO income_hold VALUES(?,'旧销售提成缺少当日分红和代数依据，请撤销后重新核定')")
            .param(a.id())
            .update();
        continue;
      }
      long changed =
          db.sql(
                  """
                  SELECT COUNT(*) FROM income_basis b JOIN mall_order o ON o.id=b.order_id
                   WHERE b.approval_id=? AND (o.status NOT IN ('PAID','SHIPPED','DONE') OR o.eligible_at>?
                   OR b.net_fen<>o.amount_fen-COALESCE((SELECT SUM(r.amount_fen) FROM sale_refund r WHERE r.order_id=o.id AND r.completed_at IS NOT NULL),0))
                  """)
              .params(a.id(), slot)
              .query(Long.class)
              .single();
      if (changed > 0) {
        db.sql("INSERT INTO income_hold VALUES(?,'关联订单退款或金额变动，请重新核定')").param(a.id()).update();
        continue;
      }
      credit(
          a.memberId(),
          a.kind(),
          points,
          BENEFITS.get(a.kind()) + " · " + a.reason(),
          slot,
          "a:" + a.id(),
          false);
      db.sql("UPDATE income_approval SET posted=TRUE WHERE id=?").param(a.id()).update();
    }
  }

  private long distribute(long slot, long budget) {
    if (budget == 0) return 0;
    var lots =
        db.sql(
                """
                SELECT l.order_id,l.item_id,o.member_id,t.pool_level,l.price_fen,(l.quantity-COALESCE(r.quantity,0)) quantity,l.cap_points-COALESCE(r.quantity,0)*(l.cap_points/l.quantity)-COALESCE(a.awarded,0) room
                FROM settlement_source s JOIN mall_order o ON o.id=s.order_id JOIN order_line l ON l.order_id=o.id
                  JOIN order_tier t ON t.order_id=l.order_id AND t.item_id=l.item_id
                  LEFT JOIN returned_line r ON r.order_id=l.order_id AND r.item_id=l.item_id
                  LEFT JOIN lot_award a ON a.order_id=l.order_id AND a.item_id=l.item_id
                WHERE s.due_at<=? AND o.status IN ('PAID','SHIPPED','DONE') AND l.cap_points-COALESCE(r.quantity,0)*(l.cap_points/l.quantity)>COALESCE(a.awarded,0)
                ORDER BY o.paid_at,l.order_id,l.item_id
                """)
            .param(slot)
            .query(Lot.class)
            .list();
    long[] gains = new long[lots.size()];
    int[] weights = {40, 30, 15, 10, 5};
    long cumulative = 0, previous = 0;
    for (int p = 0; p < weights.length; p++) {
      cumulative += weights[p];
      long part =
          BigInteger.valueOf(budget)
              .multiply(BigInteger.valueOf(cumulative))
              .divide(BigInteger.valueOf(100))
              .longValueExact();
      long remaining = part - previous;
      previous = part;
      // Each unit is one share. Redistribute within this pool when a lot reaches its cap.
      while (remaining > 0) {
        List<Integer> eligible = new ArrayList<>();
        long units = 0;
        for (int i = 0; i < lots.size(); i++) {
          Lot lot = lots.get(i);
          if (lot.poolLevel() >= p + 1 && gains[i] < lot.room()) {
            eligible.add(i);
            units += lot.quantity();
          }
        }
        if (units == 0) break;
        long start = remaining;
        Map<Integer, Long> fractions = new HashMap<>();
        for (int i : eligible) {
          Lot lot = lots.get(i);
          var split =
              BigInteger.valueOf(start)
                  .multiply(BigInteger.valueOf(lot.quantity()))
                  .divideAndRemainder(BigInteger.valueOf(units));
          long award = Math.min(split[0].longValueExact(), lot.room() - gains[i]);
          gains[i] += award;
          remaining -= award;
          fractions.put(i, split[1].longValueExact());
        }
        eligible.sort(Comparator.comparingLong((Integer i) -> fractions.get(i)).reversed());
        for (int i : eligible) {
          if (remaining == 0) break;
          if (gains[i] < lots.get(i).room()) {
            gains[i]++;
            remaining--;
          }
        }
      }
    }
    var members = new TreeMap<String, Long>();
    for (int i = 0; i < lots.size(); i++)
      if (gains[i] > 0) {
        Lot l = lots.get(i);
        db.sql(
                "INSERT INTO lot_award(order_id,item_id,awarded) VALUES(?,?,?) ON DUPLICATE KEY"
                    + " UPDATE awarded=awarded+?")
            .params(l.orderId(), l.itemId(), gains[i], gains[i])
            .update();
        db.sql("INSERT INTO pool_allocation VALUES(?,?,?,?)")
            .params(slot, l.orderId(), l.itemId(), gains[i])
            .update();
        members.merge(l.memberId(), gains[i], Long::sum);
      }
    members.forEach(
        (member, gross) ->
            credit(member, "POOL", gross, "营业日套餐分红", slot, "p:" + slot + ":" + member, true));
    for (var award : commissions.calculate(slot, lots, members))
      credit(
          award.memberId(),
          "SALES",
          award.gross(),
          "营业日销售提成",
          slot,
          "s:" + slot + ":" + award.memberId(),
          award.split());
    return members.values().stream().mapToLong(Long::longValue).sum();
  }

  private void credit(
      String member, String kind, long gross, String reason, long slot, String ref, boolean split) {
    orders.lockMember(member);
    long redeem = gross;
    if (split) {
      long previous =
          db.sql(
                  "SELECT COALESCE(SUM(gross),0) FROM income_entry WHERE member_id=? AND"
                      + " channel_tenths>0")
              .param(member)
              .query(Long.class)
              .single();
      // The wallet spends whole points. Keep fractions across days, including after redemptions.
      redeem = (previous + gross) * 3 / 10 - previous * 3 / 10;
    }
    db.sql(
            "INSERT INTO"
                + " income_entry(id,member_id,kind,gross,redeemable,channel_tenths,reserved_tenths,due_at,posted_at,reason,reference_id)"
                + " VALUES(?,?,?,?,?,?,?,?,?,?,?)")
        .params(
            Auth.id(),
            member,
            kind,
            gross,
            redeem,
            split ? gross * 5 : 0,
            split ? gross * 2 : 0,
            slot,
            clock.millis(),
            reason,
            ref)
        .update();
    if (redeem > 0) orders.points(member, redeem, reason, ref);
  }
}
