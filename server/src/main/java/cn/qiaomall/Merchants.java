package cn.qiaomall;

import static cn.qiaomall.Models.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class Merchants {
  final Auth auth;
  final JdbcClient db;
  final Orders orders;

  final java.time.Clock clock;

  Merchants(Auth auth, JdbcClient db, Orders orders, java.time.Clock clock) {
    this.clock = clock;
    this.auth = auth;
    this.db = db;
    this.orders = orders;
  }

  record Merchant(String id, String name, String login) {}

  record Account(
      @NotBlank @Size(max = 80) String name,
      @NotBlank @Size(max = 80) String login,
      @Size(min = 10, max = 64) @NotNull String password) {}

  record Dispatch(@NotBlank @Size(max = 120) String tracking) {}

  record Row(String id, String status, long createdAt, String receiver, String tracking) {}

  record Delivery(Row order, String phone, String address, List<OrderLine> lines, List<Kit> kits) {}

  @GetMapping("/admin/merchants")
  List<Merchant> merchants(HttpServletRequest req) {
    auth.admin(req);
    return db.sql(
            "SELECT s.id,s.name,s.login FROM mall_merchant m JOIN mall_staff s ON s.id=m.id ORDER"
                + " BY s.name,s.id")
        .query(Merchant.class)
        .list();
  }

  @PostMapping("/admin/merchants")
  @Transactional
  public void create(HttpServletRequest req, @Valid @RequestBody Account f) {
    auth.admin(req);
    String id = Auth.id();
    try {
      db.sql("INSERT INTO mall_staff(id,name,login,password_hash) VALUES(?,?,?,?)")
          .params(id, f.name().strip(), f.login().strip(), auth.hashPassword(f.password()))
          .update();
    } catch (DuplicateKeyException e) {
      throw MallException.bad("账号名称已使用");
    }
    db.sql("INSERT INTO mall_merchant(id) VALUES(?)").param(id).update();
  }

  private Identity merchant(HttpServletRequest req) {
    var u = auth.user(req);
    if (!"MERCHANT".equals(u.role())) throw MallException.denied();
    return u;
  }

  private static final String VIEW =
      """
      SELECT o.id,CASE WHEN o.status='PAID' AND p.shipped_at IS NOT NULL THEN 'SHIPPED' ELSE o.status END status,
        o.created_at,o.receiver,p.tracking FROM order_parcel p JOIN mall_order o ON o.id=p.order_id
        WHERE p.merchant_id=? AND o.status NOT IN ('WAIT_PAY','CANCELED')
      AND (o.status IN('REFUND_REQUESTED','REFUNDING','REFUNDED') OR p.shipped_at IS NOT NULL OR EXISTS
        (SELECT 1 FROM parcel_line x JOIN order_line l ON l.order_id=x.order_id AND l.item_id=x.item_id LEFT JOIN returned_line r ON r.order_id=x.order_id AND r.item_id=x.item_id
         WHERE x.order_id=p.order_id AND x.merchant_id=p.merchant_id AND l.quantity>COALESCE(r.quantity,0)))
      """;

  @GetMapping("/merchant/orders")
  List<Row> list(
      HttpServletRequest req,
      @RequestParam(defaultValue = "") String status,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "0") int page) {
    var m = merchant(req);
    return db.sql(
            "SELECT x.* FROM ("
                + VIEW
                + ") x WHERE (?='' OR x.status=?) AND x.created_at>=? AND (?='' OR x.id=? OR"
                + " x.receiver LIKE ? OR x.tracking LIKE ?) ORDER BY x.created_at DESC,x.id LIMIT"
                + " 20 OFFSET ?")
        .params(
            m.id(),
            status.equals("TODAY") ? "" : status,
            status,
            status.equals("TODAY") ? todayStart() : 0L,
            q,
            q,
            "%" + q + "%",
            "%" + q + "%",
            Math.clamp((long) page, 0, 100000) * 20)
        .query(Row.class)
        .list();
  }

  @GetMapping("/merchant/orders/{id}")
  Delivery detail(HttpServletRequest req, @PathVariable String id) {
    var m = merchant(req);
    var row =
        db.sql(VIEW + " AND o.id=?")
            .params(m.id(), id)
            .query(Row.class)
            .optional()
            .orElseThrow(MallException::missing);
    var recipient =
        db.sql("SELECT phone,address FROM mall_order WHERE id=?")
            .param(id)
            .query((rs, n) -> new String[] {rs.getString(1), rs.getString(2)})
            .single();
    var lines =
        db.sql(
                "SELECT"
                    + " l.item_id,l.name,l.spec,l.image,l.price_fen,l.points,l.quantity-COALESCE(r.quantity,0)"
                    + " quantity,l.cap_points FROM parcel_line p JOIN order_line l ON"
                    + " l.order_id=p.order_id AND l.item_id=p.item_id LEFT JOIN returned_line r ON"
                    + " r.order_id=p.order_id AND r.item_id=p.item_id WHERE p.order_id=? AND"
                    + " p.merchant_id=? ORDER BY l.item_id")
            .params(id, m.id())
            .query(OrderLine.class)
            .list();
    return new Delivery(
        row,
        recipient[0],
        recipient[1],
        lines,
        db.sql(
                "SELECT k.item_id,k.contents FROM order_kit k JOIN parcel_line l ON"
                    + " l.order_id=k.order_id AND l.item_id=k.item_id WHERE k.order_id=? AND"
                    + " l.merchant_id=?")
            .params(id, m.id())
            .query(Kit.class)
            .list());
  }

  @PostMapping("/merchant/orders/{id}/ship")
  void ship(HttpServletRequest req, @PathVariable String id, @Valid @RequestBody Dispatch f) {
    orders.ship(merchant(req), id, f.tracking());
  }

  record Stock(String id, String name, String spec, String image, int stock, boolean listed) {}

  record Change(@NotNull @Min(0) Integer previous, @NotNull @Min(0) @Max(999999) Integer stock) {}

  record Shipment(String id, String receiver, String tracking, long shippedAt) {}

  record Refund(
      String id,
      String itemId,
      String name,
      String spec,
      int quantity,
      long requestedAt,
      Long completedAt,
      int units,
      int received,
      String tracking) {}

  record Rank(String name, long units, long fen) {}

  record Stats(long today, long waiting, long sent, long returns, long low, List<Rank> ranking) {}

  private long todayStart() {
    return clock
        .instant()
        .atZone(BusinessDay.ZONE)
        .toLocalDate()
        .atStartOfDay(BusinessDay.ZONE)
        .toInstant()
        .toEpochMilli();
  }

  @GetMapping("/merchant/stats")
  Stats stats(HttpServletRequest req) {
    var m = merchant(req);
    var day = java.time.LocalDate.now(clock.withZone(BusinessDay.ZONE));
    long start = day.atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
    long month = day.withDayOfMonth(1).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
    var ranking =
        db.sql(
                """
                SELECT l.name,SUM(l.quantity-COALESCE(r.quantity,0)) units,
                  SUM((l.quantity-COALESCE(r.quantity,0))*l.price_fen) fen
                FROM order_parcel p JOIN parcel_line x ON x.order_id=p.order_id AND x.merchant_id=p.merchant_id
                JOIN mall_order o ON o.id=x.order_id JOIN order_line l ON l.order_id=x.order_id AND l.item_id=x.item_id
                LEFT JOIN returned_line r ON r.order_id=l.order_id AND r.item_id=l.item_id
                WHERE p.merchant_id=? AND o.kind='SALE' AND o.paid_at>=? AND o.status NOT IN ('REFUNDED','CANCELED')
                  AND l.quantity>COALESCE(r.quantity,0)
                GROUP BY l.name ORDER BY units DESC,fen DESC,l.name
                """)
            .params(m.id(), month)
            .query(Rank.class)
            .list();
    return db.sql(
            """
            SELECT COUNT(CASE WHEN v.created_at>=? THEN 1 END),
              COUNT(CASE WHEN v.status='PAID' THEN 1 END),
              (SELECT COUNT(*) FROM order_parcel WHERE merchant_id=? AND shipped_at>=?),
              (SELECT COUNT(*) FROM stock_to_receive s JOIN parcel_line l ON l.order_id=s.order_id AND l.item_id=s.item_id
               WHERE l.merchant_id=? AND s.units>s.received),
              (SELECT COUNT(*) FROM item_merchant t JOIN mall_item i ON i.id=t.item_id
               WHERE t.merchant_id=? AND i.listed=TRUE AND i.stock<=5)
            FROM (
            """
                + VIEW
                + ") v")
        .params(start, m.id(), start, m.id(), m.id(), m.id())
        .query(
            (rs, n) ->
                new Stats(
                    rs.getLong(1),
                    rs.getLong(2),
                    rs.getLong(3),
                    rs.getLong(4),
                    rs.getLong(5),
                    ranking))
        .single();
  }

  @GetMapping("/merchant/stock")
  List<Stock> stock(
      HttpServletRequest req,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "0") int page) {
    return db.sql(
            """
            SELECT i.id,i.name,i.spec,i.image,i.stock,i.listed FROM item_merchant m JOIN mall_item i ON i.id=m.item_id
            WHERE m.merchant_id=? AND (i.name LIKE ? OR i.spec LIKE ?)
            ORDER BY i.listed DESC,i.stock,i.id LIMIT 20 OFFSET ?
            """)
        .params(
            merchant(req).id(),
            "%" + q + "%",
            "%" + q + "%",
            Math.clamp((long) page, 0, 100000) * 20)
        .query(Stock.class)
        .list();
  }

  @PostMapping("/merchant/stock/{id}")
  void change(HttpServletRequest req, @PathVariable String id, @Valid @RequestBody Change f) {
    if (db.sql(
                """
                UPDATE mall_item SET stock=? WHERE id=? AND stock=? AND EXISTS
                (SELECT 1 FROM item_merchant WHERE item_id=? AND merchant_id=?)
                """)
            .params(f.stock(), id, f.previous(), id, merchant(req).id())
            .update()
        == 0) throw MallException.bad("库存或供货关系已变动，请刷新后再调整");
  }

  @GetMapping("/merchant/shipments")
  List<Shipment> shipments(
      HttpServletRequest req,
      @RequestParam(defaultValue = "false") boolean today,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "0") int page) {
    return db.sql(
            """
            SELECT o.id,o.receiver,p.tracking,p.shipped_at FROM order_parcel p JOIN mall_order o ON o.id=p.order_id
            WHERE p.merchant_id=? AND p.shipped_at>=? AND (p.tracking LIKE ? OR o.id=? OR o.receiver LIKE ?)
            ORDER BY p.shipped_at DESC,o.id LIMIT 50 OFFSET ?
            """)
        .params(
            merchant(req).id(),
            today ? todayStart() : 0L,
            "%" + q + "%",
            q,
            "%" + q + "%",
            Math.clamp((long) page, 0, 100000) * 50)
        .query(Shipment.class)
        .list();
  }

  @GetMapping("/merchant/returns")
  List<Refund> returns(HttpServletRequest req, @RequestParam(defaultValue = "0") int page) {
    return db.sql(
            """
            SELECT o.id,l.item_id,l.name,l.spec,SUM(f.quantity) quantity,MAX(a.requested_at) requested_at,
              CASE WHEN COUNT(a.completed_at)=COUNT(*) THEN MAX(a.completed_at) END completed_at,
              COALESCE(s.units,0) units,COALESCE(s.received,0) received,COALESCE(t.tracking,'') tracking
            FROM parcel_line p JOIN mall_order o ON o.id=p.order_id
            JOIN order_line l ON l.order_id=p.order_id AND l.item_id=p.item_id
            JOIN sale_refund a ON a.order_id=p.order_id JOIN sale_refund_line f ON f.refund_id=a.id AND f.item_id=p.item_id
            LEFT JOIN stock_to_receive s ON s.order_id=p.order_id AND s.item_id=p.item_id
            LEFT JOIN return_tracking t ON t.order_id=p.order_id AND t.item_id=p.item_id
            WHERE p.merchant_id=? GROUP BY o.id,l.item_id,l.name,l.spec,s.units,s.received,t.tracking
            ORDER BY (COALESCE(s.units,0)>COALESCE(s.received,0)) DESC,requested_at DESC,o.id,l.item_id LIMIT 20 OFFSET ?
            """)
        .params(merchant(req).id(), Math.clamp((long) page, 0, 100000) * 20)
        .query(Refund.class)
        .list();
  }

  @PostMapping("/merchant/returns/{order}/{item}")
  void tracking(
      HttpServletRequest req,
      @PathVariable String order,
      @PathVariable String item,
      @Valid @RequestBody Dispatch f) {
    if (db.sql(
                """
                INSERT INTO return_tracking(order_id,item_id,tracking)
                SELECT p.order_id,p.item_id,? FROM parcel_line p JOIN stock_to_receive s
                ON s.order_id=p.order_id AND s.item_id=p.item_id
                WHERE p.order_id=? AND p.item_id=? AND p.merchant_id=? AND s.units>s.received
                ON DUPLICATE KEY UPDATE tracking=?
                """)
            .params(f.tracking().strip(), order, item, merchant(req).id(), f.tracking().strip())
            .update()
        == 0) throw MallException.bad("没有待收货的商品");
  }
}
