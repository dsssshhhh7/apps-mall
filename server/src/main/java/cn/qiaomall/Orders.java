package cn.qiaomall;

import static cn.qiaomall.Models.*;

import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Orders {
  static final long COOLING_MS = Duration.ofHours(24).toMillis();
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
    if (u.isMember() ? u.id().equals(o.memberId()) : u.storeId().equals(o.storeId())) return;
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
    if (!u.isMember() || !"WAIT_VERIFY".equals(o.status())) o = hideCode(o);
    return new OrderDetail(
        o,
        lines(id),
        db.sql(
                "SELECT status,actor,occurred_at FROM order_event WHERE order_id=? ORDER BY"
                    + " occurred_at,id")
            .param(id)
            .query(Event.class)
            .list());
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

  List<Summary> list(Identity u, String status, String keyword, int page, boolean pickup) {
    var sql =
        new StringBuilder(
            """
            SELECT o.id,o.kind,o.status,o.method,o.amount_fen,o.points,o.store_name,o.created_at,m.name member_name,
                   l.name item_name,l.image, (SELECT SUM(x.quantity) FROM order_line x WHERE x.order_id=o.id) quantity
            FROM (SELECT o.id FROM mall_order o WHERE 1=1
            """);
    List<Object> args = new ArrayList<>();
    if (pickup) sql.append(" AND o.store_id IS NOT NULL");
    if (u.isMember()) {
      sql.append(" AND o.member_id=?");
      args.add(u.id());
    } else if (!u.isAdmin()) {
      sql.append(" AND o.store_id=?");
      args.add(u.storeId());
    }
    if (!status.isBlank()) {
      sql.append(" AND o.status=?");
      args.add(status);
    }
    if (!keyword.isBlank()) {
      sql.append(
          " AND (o.id LIKE ? OR EXISTS(SELECT 1 FROM mall_member u WHERE u.id=o.member_id AND"
              + " u.name LIKE ?) OR EXISTS(SELECT 1 FROM order_line z WHERE z.order_id=o.id AND"
              + " z.name LIKE ?))");
      for (int i = 0; i < 3; i++) args.add("%" + keyword + "%");
    }
    sql.append(
        """
         ORDER BY o.created_at DESC,o.id DESC LIMIT 30 OFFSET ?) page_ids
         JOIN mall_order o ON o.id=page_ids.id JOIN mall_member m ON m.id=o.member_id
         JOIN order_line l ON l.order_id=o.id AND l.item_id=(SELECT MIN(y.item_id) FROM order_line y WHERE y.order_id=o.id)
         ORDER BY o.created_at DESC,o.id DESC
        """);
    args.add(Math.clamp((long) page, 0, 100000) * 30);
    return db.sql(sql.toString()).params(args).query(Summary.class).list();
  }

  private String lockMember(String id) {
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
    String kind = null, method = null, last = null;
    long totalFen = 0, totalPoints = 0;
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
      }
      totalFen += (long) i.priceFen() * l.quantity();
      totalPoints += (long) i.points() * l.quantity();
      long cap = (long) i.tierYuan() * Catalog.TIERS.getOrDefault(i.tierYuan(), 0) * l.quantity();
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
      db.sql("UPDATE mall_item SET stock=stock-? WHERE id=?")
          .params(l.quantity(), l.itemId())
          .update();
    }
    if (gift) points(u.id(), -totalPoints, "积分兑换", "use:" + id);
    event(id, status, u.name());
    return id;
  }

  private void points(String member, long delta, String reason, String ref) {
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
    long balance =
        db.sql("SELECT points FROM mall_member WHERE id=?")
            .param(member)
            .query(Long.class)
            .optional()
            .orElseThrow(MallException::missing);
    long cap =
        db.sql(
                """
                SELECT COALESCE(SUM(l.cap_points),0) FROM order_line l JOIN mall_order o ON o.id=l.order_id
                 WHERE o.member_id=? AND o.kind='SALE' AND o.status IN ('PAID','SHIPPED','DONE') AND o.eligible_at<=?
                """)
            .params(member, clock.millis())
            .query(Long.class)
            .single();
    var entries =
        db.sql(
                "SELECT change_points,balance,reason,reference_id,created_at FROM point_entry WHERE"
                    + " member_id=? ORDER BY created_at DESC,id DESC LIMIT 100")
            .param(member)
            .query(Entry.class)
            .list();
    return new Wallet(balance, cap, entries);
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
    db.sql("UPDATE mall_order SET status='PAID',paid_at=?,eligible_at=?,payment_ref=? WHERE id=?")
        .params(paidAt, paidAt + COOLING_MS, ref, id)
        .update();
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
    OrderRow o = load(id, true);
    requireAccess(u, o);
    if (Set.of("REFUND_REQUESTED", "REFUNDING", "REFUNDED").contains(o.status())) return false;
    if (!"SALE".equals(o.kind()) || !Set.of("PAID", "SHIPPED", "DONE").contains(o.status()))
      throw MallException.bad("当前订单无法申请退款");
    change(id, "REFUND_REQUESTED", u.name());
    return "PAID".equals(o.status()) && o.eligibleAt() != null && clock.millis() < o.eligibleAt();
  }

  @Transactional
  public OrderRow beginRefund(String id) {
    OrderRow o = load(id, true);
    if ("REFUNDING".equals(o.status())) return o;
    if (!"REFUND_REQUESTED".equals(o.status())) throw MallException.bad("订单没有待处理退款");
    db.sql("UPDATE mall_order SET status='REFUNDING',refund_no=? WHERE id=?")
        .params(id, id)
        .update();
    event(id, "REFUNDING", "退款受理");
    return o;
  }

  @Transactional
  public void refunded(String id, int fen, String refundNo) {
    OrderRow o = load(id, true);
    if (!id.equals(refundNo) || fen != o.amountFen() || !"SALE".equals(o.kind()))
      throw MallException.bad("退款信息不匹配");
    if ("REFUNDED".equals(o.status())) return;
    if (!"REFUNDING".equals(o.status())) throw MallException.bad("退款状态不匹配");
    boolean shipped =
        db.sql("SELECT COUNT(*) FROM order_event WHERE order_id=? AND status='SHIPPED'")
                .param(id)
                .query(Integer.class)
                .single()
            > 0;
    if (!shipped) restock(id);
    change(id, "REFUNDED", "退款确认");
  }

  @Transactional
  public void ship(Identity u, String id, String tracking) {
    OrderRow o = load(id, true);
    if (!u.isAdmin()) throw MallException.denied();
    if (!"PAID".equals(o.status()) || !"SHIP".equals(o.method()))
      throw MallException.bad("订单当前不能发货");
    if (tracking == null || tracking.isBlank()) throw MallException.bad("请输入快递公司及单号");
    db.sql("UPDATE mall_order SET tracking=? WHERE id=?").params(tracking.trim(), id).update();
    change(id, "SHIPPED", u.name());
  }

  @Transactional
  public void receive(Identity u, String id) {
    OrderRow o = load(id, true);
    requireAccess(u, o);
    if (!"SHIPPED".equals(o.status())) throw MallException.bad("订单尚不能确认收货");
    change(id, "DONE", u.name());
  }

  @Transactional
  public void verify(Identity u, String id, String code) {
    OrderRow o = load(id, true);
    requireAccess(u, o);
    if (u.isAdmin() || u.isMember()) throw MallException.denied();
    if (!"WAIT_VERIFY".equals(o.status())
        || code == null
        || !code.trim().equalsIgnoreCase(o.redeemCode())) throw MallException.bad("凭证有误、已使用或已作废");
    db.sql("UPDATE mall_order SET verified_at=?,operator_id=? WHERE id=?")
        .params(clock.millis(), u.id(), id)
        .update();
    change(id, "DONE", u.name());
  }
}
