package cn.qiaomall;

import static cn.qiaomall.Models.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Orders {
  private final JdbcClient db;
  private final Catalog catalog;
  private final Clock clock;

  Orders(JdbcClient db, Catalog catalog, Clock clock) {
    this.db = db;
    this.catalog = catalog;
    this.clock = clock;
  }

  private OrderRow load(String id, boolean lock) {
    return db.sql("SELECT * FROM mall_order WHERE id=?" + (lock ? " FOR UPDATE" : ""))
        .param(id)
        .query(OrderRow.class)
        .optional()
        .orElseThrow(MallException::missing);
  }

  private void requireAccess(Identity u, OrderRow o) {
    if (u.isAdmin()) return;
    if (u.isMember() && u.id().equals(o.memberId())) return;
    if ("CLERK".equals(u.role()) && u.storeId() != null && u.storeId().equals(o.storeId())) return;
    throw MallException.missing();
  }

  private void event(String order, String status, String actor) {
    db.sql("INSERT INTO order_event(id,order_id,status,actor,occurred_at) VALUES(?,?,?,?,?)")
        .params(Auth.id(), order, status, actor, clock.millis())
        .update();
  }

  List<OrderLine> lines(String id) {
    return db.sql("SELECT * FROM order_line WHERE order_id=? ORDER BY item_id")
        .param(id)
        .query(OrderLine.class)
        .list();
  }

  OrderDetail detail(Identity u, String id) {
    OrderRow o = load(id, false);
    requireAccess(u, o);
    Long expiry = o.redeemCode() == null ? null : voucherExpiry(id);
    if (!u.isMember()
        || !"WAIT_VERIFY".equals(o.status())
        || expiry != null && expiry <= clock.millis()) o = hideCode(o);
    return new OrderDetail(
        o,
        lines(id),
        db.sql(
                "SELECT status,actor,occurred_at FROM order_event WHERE order_id=? ORDER BY"
                    + " occurred_at,id")
            .param(id)
            .query(Event.class)
            .list(),
        parcels(id),
        db.sql(
                "SELECT id,amount_fen,requested_at,completed_at FROM sale_refund WHERE order_id=?"
                    + " ORDER BY requested_at,id")
            .param(id)
            .query(RefundRecord.class)
            .list(),
        db.sql("SELECT item_id,quantity FROM returned_line WHERE order_id=?")
            .param(id)
            .query(RefundLine.class)
            .list(),
        expiry,
        db.sql("SELECT item_id,contents FROM order_kit WHERE order_id=? ORDER BY item_id")
            .param(id)
            .query(Kit.class)
            .list(),
        clock.millis(),
        o.storeId() == null ? null : catalog.store(o.storeId()),
        u.isAdmin() && "SHIP".equals(o.method()) && Set.of("WAIT_PAY", "PAID").contains(o.status())
            ? unassignedItemIds(id)
            : List.of());
  }

  List<Parcel> parcels(String id) {
    return db.sql(
            "SELECT p.merchant_id, COALESCE(s.name,CASE WHEN p.shipped_at IS NULL THEN '待分派商家'"
                + " ELSE '总部（历史发货）' END) merchant_name,p.tracking,p.shipped_at FROM"
                + " order_parcel p LEFT JOIN mall_staff s ON s.id=p.merchant_id WHERE p.order_id=?"
                + " AND (p.shipped_at IS NOT NULL OR EXISTS (SELECT 1 FROM parcel_line x JOIN"
                + " order_line l ON l.order_id=x.order_id AND l.item_id=x.item_id LEFT JOIN"
                + " returned_line r ON r.order_id=x.order_id AND r.item_id=x.item_id WHERE"
                + " x.order_id=p.order_id AND x.merchant_id=p.merchant_id AND"
                + " l.quantity>COALESCE(r.quantity,0))) ORDER BY p.merchant_id")
        .param(id)
        .query(Parcel.class)
        .list();
  }

  private static final String UNASSIGNED_LINES =
      """
         order_line l
         LEFT JOIN returned_line r ON r.order_id=l.order_id AND r.item_id=l.item_id
         LEFT JOIN parcel_line x ON x.order_id=l.order_id AND x.item_id=l.item_id
         LEFT JOIN order_parcel p ON p.order_id=x.order_id AND p.merchant_id=x.merchant_id
        WHERE l.quantity>COALESCE(r.quantity,0)
          AND (x.merchant_id IS NULL OR (x.merchant_id='HQ' AND p.shipped_at IS NULL))
      """;

  private List<String> unassignedItemIds(String id) {
    return db.sql(
            "SELECT l.item_id FROM " + UNASSIGNED_LINES + " AND l.order_id=? ORDER BY l.item_id")
        .param(id)
        .query(String.class)
        .list();
  }

  private OrderRow hideCode(OrderRow o) {
    return new OrderRow(
        o.id(),
        o.memberId(),
        o.kind(),
        o.status(),
        o.method(),
        o.amountFen(),
        o.points(),
        o.storeId(),
        o.storeName(),
        o.receiver(),
        o.phone(),
        o.address(),
        null,
        o.tracking(),
        o.createdAt(),
        o.paidAt(),
        o.verifiedAt(),
        o.eligibleAt());
  }

  record Summary(
      String id,
      String kind,
      String status,
      String method,
      int amountFen,
      int points,
      String storeName,
      long createdAt,
      String memberName,
      String itemName,
      String image,
      int quantity) {}

  private String conditions(
      Identity u, String status, String keyword, boolean pickup, String kind, List<Object> args) {
    var sql = new StringBuilder();
    if (!kind.isEmpty()) {
      if (!Set.of("SALE", "GIFT").contains(kind)) throw MallException.bad("订单类型有误");
      sql.append(" AND o.kind=?");
      args.add(kind);
    }
    if (pickup) sql.append(" AND o.store_id IS NOT NULL");
    if (u.isMember()) {
      sql.append(" AND o.member_id=?");
      args.add(u.id());
    } else if (!u.isAdmin()) {
      sql.append(" AND o.store_id=?");
      args.add(u.storeId());
    }
    if ("AFTERSALE".equals(status))
      sql.append(
          " AND (o.status IN ('REFUND_REQUESTED','REFUNDING','REFUNDED') OR EXISTS(SELECT 1 FROM"
              + " sale_refund f WHERE f.order_id=o.id))");
    else if ("UNASSIGNED".equals(status)) {
      if (!u.isAdmin()) throw MallException.denied();
      sql.append(
              " AND o.method='SHIP' AND o.status IN ('WAIT_PAY','PAID') AND EXISTS (SELECT 1 FROM ")
          .append(UNASSIGNED_LINES)
          .append(" AND l.order_id=o.id)");
    } else if (!status.isBlank()) {
      sql.append(" AND o.status=?");
      args.add(status);
    }
    if (!keyword.isBlank()) {
      sql.append(
          " AND (o.id LIKE ? OR EXISTS(SELECT 1 FROM mall_member m WHERE m.id=o.member_id AND"
              + " m.name LIKE ?) OR EXISTS(SELECT 1 FROM order_line z WHERE z.order_id=o.id AND"
              + " z.name LIKE ?))");
      for (int i = 0; i < 3; i++) args.add("%" + keyword + "%");
    }
    return sql.toString();
  }

  Map<String, Long> counts(Identity u, String q, boolean pickup, String kind) {
    List<Object> args = new ArrayList<>();
    String filter = conditions(u, "", q, pickup, kind, args);
    var counts = new HashMap<String, Long>();
    db.sql(
            "SELECT o.status,COUNT(*) n FROM mall_order o WHERE 1=1 "
                + filter
                + " GROUP BY o.status")
        .params(args)
        .query((rs, i) -> Map.entry(rs.getString(1), rs.getLong(2)))
        .list()
        .forEach(e -> counts.put(e.getKey(), e.getValue()));
    counts.put("ALL", counts.values().stream().mapToLong(Long::longValue).sum());
    return counts;
  }

  List<Summary> list(
      Identity u, String status, String keyword, int page, boolean pickup, String kind, int size) {
    var sql =
        new StringBuilder(
            """
            SELECT o.id,o.kind,o.status,o.method,o.amount_fen,o.points,o.store_name,o.created_at,m.name member_name,
                   l.name item_name,l.image, (SELECT SUM(x.quantity) FROM order_line x WHERE x.order_id=o.id) quantity
            FROM (SELECT o.id FROM mall_order o WHERE 1=1
            """);
    List<Object> args = new ArrayList<>();
    sql.append(conditions(u, status, keyword, pickup, kind, args));
    sql.append(
        """
         ORDER BY o.created_at DESC,o.id DESC LIMIT ? OFFSET ?) page_ids
         JOIN mall_order o ON o.id=page_ids.id JOIN mall_member m ON m.id=o.member_id
         JOIN order_line l ON l.order_id=o.id AND l.item_id=(SELECT MIN(y.item_id) FROM order_line y WHERE y.order_id=o.id)
         ORDER BY o.created_at DESC,o.id DESC
        """);
    size = Math.clamp(size, 1, 30);
    args.add(size);
    args.add(Math.clamp((long) page, 0, 100000) * size);
    return db.sql(sql.toString()).params(args).query(Summary.class).list();
  }

  String lockMember(String id) {
    return db.sql("SELECT id FROM mall_member WHERE id=? FOR UPDATE")
        .param(id)
        .query(String.class)
        .optional()
        .orElseThrow(MallException::missing);
  }

  @Transactional
  public String checkout(Identity u, Checkout form) {
    lockMember(u.id());
    var duplicate =
        db.sql("SELECT id FROM mall_order WHERE member_id=? AND request_key=?")
            .params(u.id(), form.requestKey())
            .query(String.class)
            .optional();
    if (duplicate.isPresent()) return duplicate.get();
    List<BuyLine> sorted =
        form.lines().stream().sorted(Comparator.comparing(BuyLine::itemId)).toList();
    var cart = new ArrayList<OrderLine>();
    var tiers = catalog.tiers();
    String kind = null, method = null, last = null;
    long totalFen = 0, totalPoints = 0;
    int validityDays = Integer.MAX_VALUE;
    Store store = null;
    for (BuyLine l : sorted) {
      if (l.itemId().equals(last)) throw MallException.bad("同一商品请合并数量");
      last = l.itemId();
      Item i =
          db.sql("SELECT * FROM mall_item WHERE id=? FOR UPDATE")
              .param(l.itemId())
              .query(Item.class)
              .optional()
              .orElseThrow(MallException::missing);
      if (!i.listed() || i.stock() < l.quantity()) throw MallException.bad(i.name() + " 已下架或库存不足");
      if (i.priceFen() != l.expectedPriceFen() || i.points() != l.expectedPoints())
        throw MallException.bad("商品价格已更新，请重新确认");
      if (kind != null && (!kind.equals(i.kind()) || !method.equals(i.method())))
        throw MallException.bad("请选择相同结算和领取方式");
      kind = i.kind();
      method = i.method();
      if ("SALE".equals(kind) && i.priceFen() == 0) throw MallException.bad("此商品暂仅供展示");
      if (!"SHIP".equals(method)) {
        if (form.storeId() == null || !catalog.storeIds(i.id()).contains(form.storeId()))
          throw MallException.bad("请选择本商品适用的门店");
        store = catalog.store(form.storeId());
        int days = catalog.options(i.id()).validDays();
        if (days > 0) validityDays = Math.min(validityDays, days);
      }
      totalFen += (long) i.priceFen() * l.quantity();
      totalPoints += (long) i.points() * l.quantity();
      var tier = tiers.get(i.tierYuan());
      if (i.tierYuan() != 0 && tier == null) throw MallException.bad("商品套餐已变更，请重新选择");
      long cap = tier == null ? 0 : (long) tier.tierYuan() * tier.multiple() * l.quantity();
      cart.add(
          new OrderLine(
              i.id(), i.name(), i.spec(), i.image(), i.priceFen(), i.points(), l.quantity(), cap));
    }
    if (totalFen > Integer.MAX_VALUE || totalPoints > Integer.MAX_VALUE)
      throw MallException.bad("订单金额或积分超出单笔范围");
    boolean ship = "SHIP".equals(method);
    if (ship
        && (form.receiver() == null
            || form.receiver().isBlank()
            || form.address() == null
            || form.address().isBlank()
            || form.phone() == null
            || !form.phone().matches("1[0-9]{10}"))) throw MallException.bad("请填写收件人、11 位手机号和详细地址");
    var sellers = new HashMap<String, String>();
    if (ship) {
      db.sql("SELECT item_id,merchant_id FROM item_merchant WHERE item_id IN (:items) FOR UPDATE")
          .param("items", cart.stream().map(OrderLine::itemId).toList())
          .query((rs, n) -> Map.entry(rs.getString(1), rs.getString(2)))
          .list()
          .forEach(row -> sellers.put(row.getKey(), row.getValue()));
      for (var line : cart)
        if (!sellers.containsKey(line.itemId()))
          throw MallException.bad(line.name() + " 暂未安排发货商家，请联系商城");
    }
    String id = Auth.id();
    boolean gift = "GIFT".equals(kind);
    String status = gift ? (ship ? "PAID" : "WAIT_VERIFY") : "WAIT_PAY";
    long now = clock.millis();
    db.sql(
            """
            INSERT INTO mall_order(id,member_id,request_key,kind,status,method,amount_fen,points,store_id,store_name,
                receiver,phone,address,redeem_code,tracking,created_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,'',?)
            """)
        .params(
            id,
            u.id(),
            form.requestKey(),
            kind,
            status,
            method,
            totalFen,
            totalPoints,
            store == null ? null : store.id(),
            store == null ? "" : store.name(),
            ship ? form.receiver() : "",
            ship ? form.phone() : "",
            ship ? form.address() : "",
            ship ? null : Auth.id().substring(0, 12).toUpperCase(Locale.ROOT),
            now)
        .update();
    for (OrderLine l : cart) {
      db.sql("INSERT INTO order_line VALUES(?,?,?,?,?,?,?,?,?)")
          .params(
              id,
              l.itemId(),
              l.name(),
              l.spec(),
              l.image(),
              l.priceFen(),
              l.points(),
              l.quantity(),
              l.capPoints())
          .update();
      if (l.capPoints() > 0)
        db.sql("INSERT INTO order_tier VALUES(?,?,?)")
            .params(id, l.itemId(), tiers.get(l.priceFen() / 100).poolLevel())
            .update();
      db.sql("UPDATE mall_item SET stock=stock-? WHERE id=?")
          .params(l.quantity(), l.itemId())
          .update();
    }
    db.sql("INSERT INTO order_kit SELECT l.order_id,l.item_id,k.contents FROM order_line l JOIN item_kit k ON k.item_id=l.item_id WHERE l.order_id=?").param(id).update();
    if (ship) {
      for (String seller : new TreeSet<>(sellers.values()))
        db.sql("INSERT INTO order_parcel(order_id,merchant_id) VALUES(?,?)")
            .params(id, seller)
            .update();
      for (var line : cart)
        db.sql("INSERT INTO parcel_line VALUES(?,?,?)")
            .params(id, line.itemId(), sellers.get(line.itemId()))
            .update();
    }
    if (!gift)
      db.sql(
              "INSERT INTO referred_order(order_id,referrer_id) SELECT ?,referrer_id FROM"
                  + " member_referral WHERE member_id=?")
          .params(id, u.id())
          .update();
    if (validityDays < Integer.MAX_VALUE)
      db.sql("INSERT INTO voucher_term VALUES(?,?)")
          .params(id, now + Duration.ofDays(validityDays).toMillis())
          .update();
    if (gift) points(u.id(), -totalPoints, "积分兑换", "use:" + id);
    event(id, status, u.name());
    return id;
  }

  void points(String member, long delta, String reason, String ref) {
    int n =
        db.sql("UPDATE mall_member SET points=points+? WHERE id=? AND points+?>=0")
            .params(delta, member, delta)
            .update();
    if (n != 1) throw MallException.bad("可兑换积分不足");
    long balance =
        db.sql("SELECT points FROM mall_member WHERE id=?")
            .param(member)
            .query(Long.class)
            .single();
    db.sql(
            "INSERT INTO"
                + " point_entry(id,member_id,change_points,balance,reason,reference_id,created_at)"
                + " VALUES(?,?,?,?,?,?,?)")
        .params(Auth.id(), member, delta, balance, reason, ref, clock.millis())
        .update();
  }

  @Transactional
  public void grant(String member, PointGrant f, Identity actor) {
    lockMember(member);
    String ref = "grant:" + f.requestKey();
    if (db.sql("SELECT COUNT(*) FROM point_entry WHERE member_id=? AND reference_id=?")
            .params(member, ref)
            .query(Integer.class)
            .single()
        > 0) return;
    points(member, f.points(), f.reason() + " · " + actor.name(), ref);
  }

  Wallet wallet(String member) {
    return wallet(member, 0);
  }

  Wallet wallet(String member, int page) {
    long offset = Math.clamp((long) page, 0, 100000) * 100;
    long balance =
        db.sql("SELECT points FROM mall_member WHERE id=?")
            .param(member)
            .query(Long.class)
            .optional()
            .orElseThrow(MallException::missing);
    long cap =
        db.sql(
                """
                SELECT COALESCE(SUM(l.cap_points-COALESCE(r.quantity,0)*(l.cap_points/l.quantity)),0) FROM order_line l JOIN mall_order o ON o.id=l.order_id LEFT JOIN returned_line r ON r.order_id=l.order_id AND r.item_id=l.item_id
                 WHERE o.member_id=? AND o.kind='SALE' AND o.status IN ('PAID','SHIPPED','DONE') AND o.eligible_at<=?
                """)
            .params(member, clock.millis())
            .query(Long.class)
            .single();
    var entries =
        db.sql(
                "SELECT change_points,balance,reason,reference_id,created_at FROM point_entry WHERE"
                    + " member_id=? ORDER BY created_at DESC,id DESC LIMIT 100 OFFSET ?")
            .params(member, offset)
            .query(Entry.class)
            .list();
    var income =
        db.sql(
                "SELECT"
                    + " kind,gross,redeemable,channel_tenths,reserved_tenths,due_at,posted_at,reason,reference_id"
                    + " FROM income_entry WHERE member_id=? ORDER BY due_at DESC,posted_at DESC,id"
                    + " LIMIT 100 OFFSET ?")
            .params(member, offset)
            .query(Income.class)
            .list();
    var totals =
        db.sql(
                "SELECT COALESCE(SUM(CASE WHEN kind='POOL' THEN gross ELSE 0 END),0)"
                    + " distributed,COALESCE(SUM(channel_tenths),0)"
                    + " channel_tenths,COALESCE(SUM(reserved_tenths),0) reserved_tenths FROM"
                    + " income_entry WHERE member_id=?")
            .param(member)
            .query(IncomeTotals.class)
            .single();
    return new Wallet(balance, cap, entries, totals, income);
  }

  private void restock(String id) {
    for (OrderLine l : lines(id))
      db.sql("UPDATE mall_item SET stock=stock+? WHERE id=?")
          .params(l.quantity(), l.itemId())
          .update();
  }

  @Transactional
  public void paid(String id, int fen, String ref, long paidAt, String openId) {
    OrderRow o = load(id, true);
    if (!"SALE".equals(o.kind()) || fen != o.amountFen() || !openId(o.memberId()).equals(openId))
      throw MallException.bad("支付订单信息不匹配");
    if (o.paidAt() != null) return;
    if (!"WAIT_PAY".equals(o.status())) throw MallException.bad("订单已关闭");
    long due = BusinessDay.settlementAt(paidAt);
    if (clock.millis() >= due)
      due =
          Instant.ofEpochMilli(clock.millis())
              .atZone(BusinessDay.ZONE)
              .toLocalDate()
              .plusDays(1)
              .atStartOfDay(BusinessDay.ZONE)
              .toInstant()
              .toEpochMilli();
    db.sql("UPDATE mall_order SET status='PAID',paid_at=?,eligible_at=?,payment_ref=? WHERE id=?")
        .params(paidAt, due, ref, id)
        .update();
    db.sql("INSERT INTO settlement_source(order_id,due_at) VALUES(?,?)").params(id, due).update();
    event(id, "PAID", "支付确认");
  }

  String openId(String member) {
    return db.sql("SELECT open_id FROM mall_member WHERE id=?")
        .param(member)
        .query(String.class)
        .single();
  }

  @Transactional
  public void cancel(Identity u, String id) {
    OrderRow o = load(id, true);
    requireAccess(u, o);
    if ("CANCELED".equals(o.status())) return;
    if (!"WAIT_PAY".equals(o.status())
        && !("GIFT".equals(o.kind()) && Set.of("PAID", "WAIT_VERIFY").contains(o.status())))
      throw MallException.bad("当前状态无法取消");
    if (parcels(id).stream().anyMatch(p -> p.shippedAt() != null))
      throw MallException.bad("商品正在配送，无法取消兑换");
    restock(id);
    if ("GIFT".equals(o.kind())) points(u.id(), o.points(), "取消兑换", "return:" + id);
    change(id, "CANCELED", u.name());
  }

  private void change(String id, String status, String actor) {
    db.sql("UPDATE mall_order SET status=? WHERE id=?").params(status, id).update();
    event(id, status, actor);
  }

  @Transactional
  public boolean requestRefund(Identity u, String id) {
    return requestRefund(u, id, null);
  }

  @Transactional
  public boolean requestRefund(Identity u, String id, RefundForm form) {
    long now = clock.millis();
    OrderRow o = load(id, true);
    requireAccess(u, o);
    String key = form == null ? "remaining" : "items:" + form.requestKey();
    if (db.sql("SELECT COUNT(*) FROM sale_refund WHERE order_id=? AND request_key=?")
            .params(id, key)
            .query(Integer.class)
            .single()
        > 0) return false;
    if (Set.of("REFUND_REQUESTED", "REFUNDING", "REFUNDED").contains(o.status())) {
      if (form == null) return false;
      throw MallException.bad("该订单已有退款记录或待处理的申请");
    }
    if (!"SALE".equals(o.kind()) || !Set.of("PAID", "SHIPPED", "DONE").contains(o.status()))
      throw MallException.bad("当前订单无法申请退款");
    if (o.paidAt() == null || now >= BusinessDay.refundUntil(o.paidAt()))
      throw MallException.bad("已超过付款后 24 小时的退单期限");
    Map<String, Integer> selected = new LinkedHashMap<>();
    if (form != null)
      for (var l : form.lines())
        if (selected.put(l.itemId(), l.quantity()) != null) throw MallException.bad("请合并同一商品的退货数量");
    var remaining =
        db.sql(
                "SELECT l.item_id,(l.quantity-COALESCE(r.quantity,0)) quantity,l.price_fen FROM"
                    + " order_line l LEFT JOIN returned_line r ON r.order_id=l.order_id AND"
                    + " r.item_id=l.item_id WHERE l.order_id=?")
            .param(id)
            .query(Refundable.class)
            .list();
    int total = 0, matched = 0;
    for (var l : remaining) {
      if (form == null && l.quantity() > 0) selected.put(l.itemId(), l.quantity());
      var n = selected.get(l.itemId());
      if (n == null) continue;
      if (n < 1 || n > l.quantity()) throw MallException.bad("退货数量超过可退件数");
      total += l.priceFen() * n;
      matched++;
    }
    if (total == 0 || matched != selected.size()) throw MallException.bad("请选择本订单中可退的商品");
    String ref = form == null && total == o.amountFen() ? id : Auth.id();
    db.sql(
            "INSERT INTO"
                + " sale_refund(id,order_id,request_key,amount_fen,original_status,requested_at)"
                + " VALUES(?,?,?,?,?,?)")
        .params(ref, id, key, total, o.status(), now)
        .update();
    selected.forEach(
        (item, count) ->
            db.sql("INSERT INTO sale_refund_line VALUES(?,?,?)").params(ref, item, count).update());
    db.sql("UPDATE mall_order SET refund_no=? WHERE id=?").params(ref, id).update();
    change(id, "REFUND_REQUESTED", u.name());
    return "PAID".equals(o.status()) && parcels(id).stream().noneMatch(p -> p.shippedAt() != null);
  }

  record Refundable(String itemId, int quantity, int priceFen) {}

  record Transfer(String refundNo, int amountFen, int totalFen) {}

  Transfer refundTransfer(String id) {
    return db.sql(
            "SELECT COALESCE(o.refund_no,o.id) refund_no,COALESCE(r.amount_fen,o.amount_fen)"
                + " amount_fen,o.amount_fen total_fen FROM mall_order o LEFT JOIN sale_refund r ON"
                + " r.id=o.refund_no WHERE o.id=?")
        .param(id)
        .query(Transfer.class)
        .single();
  }

  @Transactional
  public Transfer beginRefund(String id) {
    var o = load(id, true);
    if ("REFUNDING".equals(o.status())) return refundTransfer(id);
    if (!"REFUND_REQUESTED".equals(o.status())) throw MallException.bad("订单没有待处理退款");
    db.sql("UPDATE mall_order SET status='REFUNDING',refund_no=COALESCE(refund_no,id) WHERE id=?")
        .param(id)
        .update();
    event(id, "REFUNDING", "退款受理");
    return refundTransfer(id);
  }

  @Transactional
  public void refunded(String id, int fen, String refundNo) {
    var o = load(id, true);
    if (!"SALE".equals(o.kind())) throw MallException.bad("退款信息不匹配");
    var claim =
        db.sql(
                "SELECT id,amount_fen,requested_at,completed_at FROM sale_refund WHERE order_id=?"
                    + " AND id=?")
            .params(id, refundNo)
            .query(RefundRecord.class)
            .optional();
    if (claim.isPresent() && claim.get().amountFen() == fen && claim.get().completedAt() != null)
      return;
    var x = refundTransfer(id);
    if (!x.refundNo().equals(refundNo) || fen != x.amountFen()) throw MallException.bad("退款信息不匹配");
    if ("REFUNDED".equals(o.status())) return;
    if (!"REFUNDING".equals(o.status())) throw MallException.bad("退款状态不匹配");
    boolean shipped =
        db.sql("SELECT COUNT(*) FROM order_event WHERE order_id=? AND status='SHIPPED'")
                .param(id)
                .query(Integer.class)
                .single()
            > 0;
    var shippedItems =
        db.sql(
                "SELECT l.item_id FROM parcel_line l JOIN order_parcel p ON p.order_id=l.order_id"
                    + " AND p.merchant_id=l.merchant_id WHERE l.order_id=? AND p.shipped_at IS NOT"
                    + " NULL")
            .param(id)
            .query(String.class)
            .set();
    var counts =
        claim.isPresent()
            ? db.sql("SELECT item_id,quantity FROM sale_refund_line WHERE refund_id=?")
                .param(refundNo)
                .query(RefundLine.class)
                .list()
            : lines(id).stream().map(l -> new RefundLine(l.itemId(), l.quantity())).toList();
    for (var l : counts) {
      if (!shipped && !shippedItems.contains(l.itemId()))
        db.sql("UPDATE mall_item SET stock=stock+? WHERE id=?")
            .params(l.quantity(), l.itemId())
            .update();
      else
        db.sql(
                "INSERT INTO stock_to_receive(order_id,item_id,units) VALUES(?,?,?) ON DUPLICATE"
                    + " KEY UPDATE units=units+?")
            .params(id, l.itemId(), l.quantity(), l.quantity())
            .update();
      db.sql(
              "INSERT INTO returned_line(order_id,item_id,quantity) VALUES(?,?,?) ON DUPLICATE KEY"
                  + " UPDATE quantity=quantity+?")
          .params(id, l.itemId(), l.quantity(), l.quantity())
          .update();
    }
    if (claim.isEmpty()) {
      change(id, "REFUNDED", "退款确认");
      return;
    }
    long now = clock.millis();
    db.sql("UPDATE sale_refund SET completed_at=? WHERE id=?").params(now, refundNo).update();
    int refunded =
        db.sql(
                "SELECT SUM(amount_fen) FROM sale_refund WHERE order_id=? AND completed_at IS NOT"
                    + " NULL")
            .param(id)
            .query(Integer.class)
            .single();
    if (refunded == o.amountFen()) {
      change(id, "REFUNDED", "退款确认");
      return;
    }
    String original =
        db.sql("SELECT original_status FROM sale_refund WHERE id=?")
            .param(refundNo)
            .query(String.class)
            .single();
    // A timely claim can finish after the original batch. Settle the retained merchandise once at
    // the next midnight.
    if (now >= o.eligibleAt()) {
      long next =
          clock
              .instant()
              .atZone(BusinessDay.ZONE)
              .toLocalDate()
              .plusDays(1)
              .atStartOfDay(BusinessDay.ZONE)
              .toInstant()
              .toEpochMilli();
      db.sql("UPDATE settlement_source SET due_at=? WHERE order_id=?").params(next, id).update();
      db.sql("UPDATE mall_order SET eligible_at=? WHERE id=?").params(next, id).update();
    }
    event(id, "PARTIAL_REFUND", "部分退款完成");
    if ("PAID".equals(original)
        && parcels(id).stream().allMatch(p -> p.shippedAt() != null)
        && unassignedItemIds(id).isEmpty()
        && !shippedItems.isEmpty()) original = "SHIPPED";
    change(id, original, "剩余商品继续履约");
  }

  @Transactional
  public void ship(Identity u, String id, String tracking) {
    if (!"MERCHANT".equals(u.role())) throw MallException.denied();
    OrderRow o = load(id, true);
    var packages = parcels(id);
    var parcel =
        packages.stream()
            .filter(p -> p.merchantId().equals(u.id()))
            .findFirst()
            .orElseThrow(MallException::missing);
    if (parcel.shippedAt() != null
        && parcel.tracking().equals(tracking == null ? "" : tracking.trim())) return;
    if (parcel.shippedAt() != null) throw MallException.bad("该包裹已经发货");
    if (!"PAID".equals(o.status()) || !"SHIP".equals(o.method()))
      throw MallException.bad("订单当前不能发货");
    if (tracking == null || tracking.isBlank()) throw MallException.bad("请输入快递公司及单号");
    db.sql("UPDATE order_parcel SET tracking=?,shipped_at=? WHERE order_id=? AND merchant_id=?")
        .params(tracking.trim(), clock.millis(), id, u.id())
        .update();
    if (packages.stream().filter(p -> p.shippedAt() == null).count() > 1
        || !unassignedItemIds(id).isEmpty()) {
      event(id, "PARCEL_SHIPPED", u.name());
      return;
    }
    db.sql("UPDATE mall_order SET tracking=? WHERE id=?")
        .params(packages.size() > 1 ? "" : tracking.trim(), id)
        .update();
    change(id, "SHIPPED", u.name());
  }

  @Transactional
  public void assignMerchant(Identity u, String id, String itemId, String merchantId) {
    if (!u.isAdmin()) throw MallException.denied();
    var order = load(id, true);
    if (!"SHIP".equals(order.method()) || !Set.of("WAIT_PAY", "PAID").contains(order.status()))
      throw MallException.bad("当前订单不可分派发货商家");
    if (itemId == null || merchantId == null || !catalog.merchantExists(merchantId))
      throw MallException.bad("请选择有效的发货商家和待分派商品");
    if (!unassignedItemIds(id).contains(itemId)) throw MallException.bad("该商品已分派或无待发数量");
    if (parcels(id).stream()
        .anyMatch(p -> p.merchantId().equals(merchantId) && p.shippedAt() != null))
      throw MallException.bad("该商家的现有包裹已发货，请选择其他可发货商家");
    db.sql(
            "INSERT INTO order_parcel(order_id,merchant_id) VALUES(?,?)"
                + " ON DUPLICATE KEY UPDATE merchant_id=merchant_id")
        .params(id, merchantId)
        .update();
    db.sql("INSERT INTO parcel_line VALUES(?,?,?) ON DUPLICATE KEY UPDATE merchant_id=?")
        .params(id, itemId, merchantId, merchantId)
        .update();
    db.sql(
            "DELETE FROM order_parcel WHERE order_id=? AND merchant_id='HQ' AND shipped_at IS NULL"
                + " AND NOT EXISTS(SELECT 1 FROM parcel_line WHERE order_id=? AND"
                + " merchant_id='HQ')")
        .params(id, id)
        .update();
    event(id, "MERCHANT_ASSIGNED", u.name());
  }

  @Transactional
  public void receive(Identity u, String id) {
    OrderRow o = load(id, true);
    requireAccess(u, o);
    if (!"SHIPPED".equals(o.status())) throw MallException.bad("订单尚不能确认收货");
    change(id, "DONE", u.name());
  }

  private Long voucherExpiry(String id) {
    return db.sql("SELECT expires_at FROM voucher_term WHERE order_id=?")
        .param(id)
        .query(Long.class)
        .optional()
        .orElse(null);
  }

  String findVoucher(Identity u, String code) {
    if (!"CLERK".equals(u.role())) throw MallException.denied();
    return db.sql(
            "SELECT o.id FROM mall_order o LEFT JOIN voucher_term t ON t.order_id=o.id WHERE"
                + " o.redeem_code=? AND o.store_id=? AND o.status='WAIT_VERIFY' AND (t.expires_at"
                + " IS NULL OR t.expires_at>?)")
        .params(code.strip().toUpperCase(Locale.ROOT), u.storeId(), clock.millis())
        .query(String.class)
        .optional()
        .orElseThrow(() -> MallException.bad("凭证无效、已到期或不属于本店"));
  }

  @Transactional
  public void expireVoucher(String id) {
    var o = load(id, true);
    Long expiry = voucherExpiry(id);
    if (!"WAIT_VERIFY".equals(o.status()) || expiry == null || expiry > clock.millis()) return;
    restock(id);
    points(o.memberId(), o.points(), "到店凭证到期退分", "return:" + id);
    change(id, "CANCELED", "凭证到期");
  }

  @Transactional
  public void verify(Identity u, String id, String code) {
    OrderRow o = load(id, true);
    requireAccess(u, o);
    if (!"CLERK".equals(u.role())) throw MallException.denied();
    Long until = voucherExpiry(id);
    if (until != null && clock.millis() >= until) throw MallException.bad("核销凭证已到期");
    if (!"WAIT_VERIFY".equals(o.status())
        || code == null
        || !code.trim().equalsIgnoreCase(o.redeemCode())) throw MallException.bad("凭证有误、已使用或已作废");
    db.sql("UPDATE mall_order SET verified_at=?,operator_id=? WHERE id=?")
        .params(clock.millis(), u.id(), id)
        .update();
    change(id, "DONE", u.name());
  }
}
