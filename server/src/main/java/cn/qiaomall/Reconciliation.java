package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;
import org.apache.commons.csv.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

@RestController
@RequestMapping("/api")
class Reconciliation {
  final JdbcClient db;
  final Auth auth;

  Reconciliation(JdbcClient db, Auth auth) {
    this.db = db;
    this.auth = auth;
  }

  record Voucher(
      String orderId, String store, String memberName, String operatorName, long verifiedAt, long points) {}

  record Totals(long orders, long points) {}

  record Report(Totals totals, List<Voucher> rows) {}

  record Scope(String where, List<Object> args) {}

  private Scope scope(HttpServletRequest req, LocalDate start, LocalDate end, String store) {
    var u = auth.user(req);
    if ("CLERK".equals(u.role())) {
      if (!store.isBlank() && !u.storeId().equals(store)) throw MallException.denied();
      store = u.storeId();
    } else if (!u.isAdmin() && !"FINANCE".equals(u.role())) throw MallException.denied();
    if (start.isAfter(end)) throw MallException.bad("开始日期晚于结束日期");
    List<Object> args =
        new ArrayList<>(
            List.of(
                start.atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli(),
                end.plusDays(1).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli()));
    String clause =
        " WHERE o.verified_at>=? AND o.verified_at<? AND o.status='DONE' AND o.kind='GIFT'";
    if (!store.isBlank()) {
      clause += " AND o.store_id=?";
      args.add(store);
    }
    return new Scope(clause, args);
  }

  private static final String VOUCHERS =
      "SELECT o.id order_id,o.store_name store,m.name member_name,COALESCE(s.name,'')"
          + " operator_name,o.verified_at,o.points FROM mall_order o JOIN mall_member m ON"
          + " m.id=o.member_id LEFT JOIN mall_staff s ON s.id=o.operator_id";

  @GetMapping("/admin/store-reconciliation")
  Report report(
      HttpServletRequest r,
      @RequestParam LocalDate start,
      @RequestParam LocalDate end,
      @RequestParam(defaultValue = "") String store,
      @RequestParam(defaultValue = "0") int page) {
    var k = scope(r, start, end, store);
    var total =
        db.sql(
                "SELECT COUNT(*) orders,COALESCE(SUM(o.points),0) points FROM mall_order o"
                    + k.where())
            .params(k.args())
            .query(Totals.class)
            .single();
    var params = new ArrayList<>(k.args());
    params.add(Math.clamp((long) page, 0, 100000) * 30);
    return new Report(
        total,
        db.sql(VOUCHERS + k.where() + " ORDER BY o.verified_at DESC,o.id LIMIT 30 OFFSET ?")
            .params(params)
            .query(Voucher.class)
            .list());
  }

  @GetMapping("/admin/store-reconciliation.csv")
  ResponseEntity<StreamingResponseBody> export(
      HttpServletRequest r,
      @RequestParam LocalDate start,
      @RequestParam LocalDate end,
      @RequestParam(defaultValue = "") String store) {
    var k = scope(r, start, end, store);
    StreamingResponseBody stream =
        out -> {
          var writer = new OutputStreamWriter(out, StandardCharsets.UTF_8);
          writer.write('\uFEFF');
          try (var csv = new CSVPrinter(writer, CSVFormat.DEFAULT);
              var rows =
                  db
                      .sql(VOUCHERS + k.where() + " ORDER BY o.verified_at DESC,o.id")
                      .params(k.args())
                      .query(Voucher.class)
                      .stream()) {
            csv.printRecord("订单号", "门店", "会员", "核销人", "核销时间（北京时间）", "实扣积分");
            var it = rows.iterator();
            while (it.hasNext()) {
              var x = it.next();
              csv.printRecord(
                  x.orderId(),
                  cell(x.store()),
                  cell(x.memberName()),
                  cell(x.operatorName()),
                  Instant.ofEpochMilli(x.verifiedAt()).atZone(BusinessDay.ZONE).toLocalDateTime(),
                  x.points());
            }
          }
        };
    return ResponseEntity.ok()
        .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
        .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=store-redemptions.csv")
        .body(stream);
  }

  private static String cell(String v) {
    return v.matches("(?s)^[=+@\\-\\t\\r].*") ? "'" + v : v;
  }

  record SettlementOrder(
      String orderId, String memberName, int amountFen, int refundFen, int netFen, String status) {}

  @GetMapping("/admin/settlements/{slot}/orders")
  List<SettlementOrder> cohort(
      HttpServletRequest r, @PathVariable long slot, @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    return db.sql(
            "SELECT s.order_id,m.name member_name,s.amount_fen,s.refund_fen,s.net_fen,s.status FROM"
                + " settlement_order s JOIN mall_order o ON o.id=s.order_id JOIN mall_member m ON"
                + " m.id=o.member_id WHERE s.due_at=? ORDER BY s.order_id LIMIT 50 OFFSET ?")
        .params(slot, Math.clamp((long) page, 0, 100000) * 50)
        .query(SettlementOrder.class)
        .list();
  }

  record Source(String title, String detail, String orderId) {}

  record Receipt(String reason, List<Source> sources) {}

  @GetMapping("/me/ledger/source")
  Receipt mine(
      HttpServletRequest r, @RequestParam String ref, @RequestParam(defaultValue = "0") int page) {
    return receipt(auth.member(r).id(), ref, page, false);
  }

  @GetMapping("/admin/members/{member}/ledger/source")
  Receipt financial(
      HttpServletRequest r,
      @PathVariable String member,
      @RequestParam String ref,
      @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    return receipt(member, ref, page, true);
  }

  private Receipt receipt(String member, String reference, int page, boolean staff) {
    var earned =
        db.sql(
                "SELECT"
                    + " kind,gross,redeemable,channel_tenths,reserved_tenths,due_at,posted_at,reason,reference_id"
                    + " FROM income_entry WHERE member_id=? AND reference_id=?")
            .params(member, reference)
            .query(Models.Income.class)
            .optional();
    int offset = Math.clamp(page, 0, 100000) * 40;
    if (earned.isPresent()) {
      var e = earned.get();
      List<Source> rows = List.of();
      if ("POOL".equals(e.kind()))
        rows =
            db.sql(
                    "SELECT l.name,l.spec,a.gross,o.id FROM pool_allocation a JOIN order_line l ON"
                        + " l.order_id=a.order_id AND l.item_id=a.item_id JOIN mall_order o ON"
                        + " o.id=a.order_id WHERE o.member_id=? AND a.due_at=? ORDER BY"
                        + " o.id,l.item_id LIMIT 40 OFFSET ?")
                .params(member, e.dueAt(), offset)
                .query(
                    (rs, i) ->
                        new Source(
                            rs.getString(1),
                            rs.getString(2) + " · 本单分红 " + rs.getLong(3) + " 分",
                            rs.getString(4)))
                .list();
      else if (reference.startsWith("s:"))
        rows =
            db.sql(
                    "SELECT m.name,b.direction,b.depth,b.base_points,b.source_id FROM sales_basis b"
                        + " JOIN mall_member m ON m.id=b.source_id WHERE b.member_id=? AND"
                        + " b.due_at=? ORDER BY b.direction,b.depth,b.source_id LIMIT 40 OFFSET ?")
                .params(member, e.dueAt(), offset)
                .query(
                    (rs, i) ->
                        new Source(
                            staff
                                ? rs.getString(1)
                                : "关联会员 · "
                                    + rs.getString(5)
                                        .substring(Math.max(0, rs.getString(5).length() - 4)),
                            ("UP".equals(rs.getString(2)) ? "上" : "下")
                                + rs.getInt(3)
                                + " 代 · 当日分红 "
                                + rs.getLong(4)
                                + " 分",
                            ""))
                .list();
      else if (reference.startsWith("a:"))
        rows =
            db.sql(
                    "SELECT b.order_id,b.net_fen,o.member_id FROM income_basis b JOIN mall_order o"
                        + " ON o.id=b.order_id WHERE b.approval_id=? ORDER BY b.order_id LIMIT 40"
                        + " OFFSET ?")
                .params(reference.substring(2), offset)
                .query(
                    (rs, i) ->
                        new Source(
                            "销售订单 · "
                                + rs.getString(1)
                                    .substring(Math.max(0, rs.getString(1).length() - 8)),
                            "核定销售净额 ¥"
                                + java.math.BigDecimal.valueOf(rs.getLong(2), 2).toPlainString(),
                            staff || member.equals(rs.getString(3)) ? rs.getString(1) : ""))
                .list();
      return new Receipt(e.reason(), rows);
    }
    var point =
        db.sql(
                "SELECT change_points,balance,reason,reference_id,created_at FROM point_entry WHERE"
                    + " member_id=? AND reference_id=?")
            .params(member, reference)
            .query(Models.Entry.class)
            .optional()
            .orElseThrow(MallException::missing);
    if ((reference.startsWith("use:") || reference.startsWith("return:")) && page == 0) {
      String order = reference.substring(reference.indexOf(':') + 1);
      return new Receipt(point.reason(), List.of(new Source("兑换订单", order, order)));
    }
    String detail = reference;
    if (reference.startsWith("reverse:"))
      detail =
          db.sql("SELECT reference_id FROM point_correction WHERE id=? AND member_id=?")
              .params(reference.substring(8), member)
              .query(String.class)
              .optional()
              .orElse(reference);
    if (reference.startsWith("opening:"))
      detail =
          db.sql("SELECT legacy_no FROM legacy_member WHERE member_id=?")
              .param(member)
              .query(String.class)
              .optional()
              .orElse(reference);
    return new Receipt(
        point.reason(),
        page == 0
            ? List.of(
                new Source(
                    reference.startsWith("reverse:")
                        ? "冲正对应原流水"
                        : reference.startsWith("opening:") ? "原会员编号" : "业务流水号",
                    detail,
                    ""))
            : List.of());
  }
}
