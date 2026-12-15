package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/orders/{order}/stock-returns")
class ReturnedStock {
  final Auth auth;
  final JdbcClient db;
  final Clock clock;

  ReturnedStock(Auth auth, JdbcClient db, Clock clock) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
  }

  record Line(String itemId, String name, String spec, int units, int received) {}

  record Delivery(String name, int units, String actor, long receivedAt) {}

  record Report(List<Line> lines, List<Delivery> receipts) {}

  record Receive(
      @NotBlank @Size(max = 64) String key, @NotBlank String itemId, @Min(1) @Max(99) int units) {}

  @GetMapping
  Report list(HttpServletRequest r, @PathVariable String order) {
    auth.admin(r);
    return new Report(
        db.sql(
                "SELECT s.item_id,l.name,l.spec,s.units,s.received FROM stock_to_receive s JOIN"
                    + " order_line l ON l.order_id=s.order_id AND l.item_id=s.item_id WHERE"
                    + " s.order_id=? ORDER BY l.name,l.item_id")
            .param(order)
            .query(Line.class)
            .list(),
        db.sql(
                "SELECT l.name,s.units,s.actor,s.received_at FROM stock_receipt s JOIN order_line l"
                    + " ON l.order_id=s.order_id AND l.item_id=s.item_id WHERE s.order_id=? ORDER"
                    + " BY s.received_at,s.request_key")
            .param(order)
            .query(Delivery.class)
            .list());
  }

  @PostMapping
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void receive(
      HttpServletRequest r, @PathVariable String order, @Valid @RequestBody Receive f) {
    var who = auth.user(r);
    if (!who.isAdmin() && (!"MERCHANT".equals(who.role()) ||
        db.sql("SELECT COUNT(*) FROM parcel_line WHERE order_id=? AND item_id=? AND merchant_id=?")
          .params(order,f.itemId(),who.id()).query(Integer.class).single()==0)) throw MallException.denied();
    int remaining =
        db.sql(
                "SELECT units-received FROM stock_to_receive WHERE order_id=? AND item_id=? FOR"
                    + " UPDATE")
            .params(order, f.itemId())
            .query(Integer.class)
            .optional()
            .orElseThrow(() -> MallException.bad("该商品没有待收退货"));
    if (db.sql("SELECT COUNT(*) FROM stock_receipt WHERE order_id=? AND request_key=?")
            .params(order, f.key())
            .query(Integer.class)
            .single()
        > 0) return;
    if (f.units() > remaining) throw MallException.bad("入库数量超过尚未收回的件数");
    db.sql("INSERT INTO stock_receipt VALUES(?,?,?,?,?,?)")
        .params(order, f.key(), f.itemId(), f.units(), who.name(), clock.millis())
        .update();
    db.sql("UPDATE stock_to_receive SET received=received+? WHERE order_id=? AND item_id=?")
        .params(f.units(), order, f.itemId())
        .update();
    db.sql("UPDATE mall_item SET stock=stock+? WHERE id=?").params(f.units(), f.itemId()).update();
  }
}
