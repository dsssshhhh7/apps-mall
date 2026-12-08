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

  Merchants(Auth auth, JdbcClient db, Orders orders) {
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

  record Delivery(Row order, String phone, String address, List<OrderLine> lines,List<Kit> kits) {}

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
                + ") x WHERE (?='' OR x.status=?) AND (?='' OR x.id=? OR x.receiver LIKE ?) ORDER"
                + " BY x.created_at DESC,x.id LIMIT 20 OFFSET ?")
        .params(
            m.id(), status, status, q, q, "%" + q + "%", Math.clamp((long) page, 0, 100000) * 20)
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
    return new Delivery(row, recipient[0], recipient[1], lines,db.sql("SELECT k.item_id,k.contents FROM order_kit k JOIN parcel_line l ON l.order_id=k.order_id AND l.item_id=k.item_id WHERE k.order_id=? AND l.merchant_id=?").params(id,m.id()).query(Kit.class).list());
  }

  @PostMapping("/merchant/orders/{id}/ship")
  void ship(HttpServletRequest req, @PathVariable String id, @Valid @RequestBody Dispatch f) {
    orders.ship(merchant(req), id, f.tracking());
  }
}
