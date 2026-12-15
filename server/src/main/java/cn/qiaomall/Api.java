package cn.qiaomall;

import static cn.qiaomall.Models.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class Api {
  private final Auth auth;
  private final Catalog catalog;
  private final Orders orders;
  private final Payments pay;
  private final JdbcClient db;

  Api(Auth auth, Catalog catalog, Orders orders, Payments pay, JdbcClient db) {
    this.auth = auth;
    this.catalog = catalog;
    this.orders = orders;
    this.pay = pay;
    this.db = db;
  }

  @GetMapping("/info")
  Map<String, Object> info() {
    return Map.of("application", "qiao-mall", "local", "LOCAL".equals(pay.mode()), "payment", pay.mode());
  }

  @GetMapping("/home")
  Home home() {
    return catalog.home(true);
  }

  @GetMapping("/items")
  List<Item> items(
      @RequestParam(defaultValue = "SALE") String kind,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "false") boolean grouped) {
    return grouped ? catalog.listed(kind, q) : catalog.items(kind, true, q);
  }

  @GetMapping("/items/{id}")
  Map<String, Object> item(@PathVariable String id) {
    var item = catalog.item(id, true);
    var options = catalog.options(id);
    return Map.of(
        "item",
        item,
        "storeIds",
        catalog.storeIds(id),
        "options",
        options,
        "variants",
        catalog.variants(item, options),
        "fulfiller",
        db.sql(
                "SELECT s.name FROM item_merchant m JOIN mall_staff s ON s.id=m.merchant_id WHERE"
                    + " m.item_id=?")
            .param(id)
            .query(String.class)
            .optional()
            .orElse(""));
  }

  record QuoteRequest(
      @jakarta.validation.constraints.NotEmpty @jakarta.validation.constraints.Size(max = 30)
          List<@jakarta.validation.constraints.NotBlank String> ids) {}

  record Quote(List<Item> items, List<String> allowedStores) {}

  @PostMapping("/checkout/quote")
  Quote quote(@Valid @RequestBody QuoteRequest form) {
    var ids = new LinkedHashSet<>(form.ids());
    var items =
        db.sql("SELECT i.* FROM mall_item i WHERE id IN (:ids) AND " + Catalog.PUBLIC_ITEM)
            .param("ids", ids)
            .query(Item.class)
            .list();
    var stores =
        items.stream().anyMatch(i -> !"SHIP".equals(i.method()))
            ? db.sql(
                    "SELECT store_id FROM item_store WHERE item_id IN (:ids) GROUP BY store_id"
                        + " HAVING COUNT(*)=:n ORDER BY store_id")
                .param("ids", ids)
                .param("n", ids.size())
                .query(String.class)
                .list()
            : List.<String>of();
    return new Quote(items, stores);
  }

  @GetMapping("/stores")
  List<Store> stores() {
    return catalog.stores();
  }

  @GetMapping("/stores/{id}")
  Map<String, Object> store(@PathVariable String id) {
    return Map.of(
        "store",
        catalog.store(id),
        "items",
        db.sql(
                "SELECT i.* FROM item_store s JOIN mall_item i ON s.item_id=i.id WHERE s.store_id=?"
                    + " AND i.listed=TRUE ORDER BY i.created_at DESC")
            .param(id)
            .query(Item.class)
            .list());
  }

  @GetMapping("/me")
  Identity me(HttpServletRequest r) {
    return auth.member(r);
  }

  @GetMapping("/me/wallet")
  Wallet wallet(HttpServletRequest r, @RequestParam(defaultValue = "0") int page) {
    return orders.wallet(auth.member(r).id(), page);
  }

  @PostMapping("/me/orders")
  Map<String, String> checkout(HttpServletRequest r, @Valid @RequestBody Checkout f) {
    return Map.of("id", orders.checkout(auth.member(r), f));
  }

  @GetMapping("/me/orders")
  List<Orders.Summary> myOrders(
      HttpServletRequest r,
      @RequestParam(defaultValue = "") String status,
      @RequestParam(defaultValue = "0") int page) {
    return orders.list(auth.member(r), status, "", page, false, "", 30);
  }

  @GetMapping("/me/orders/{id}")
  OrderDetail detail(HttpServletRequest r, @PathVariable String id) {
    return orders.detail(auth.member(r), id);
  }

  @PostMapping("/me/orders/{id}/pay")
  Map<String, String> start(HttpServletRequest r, @PathVariable String id) {
    return pay.start(auth.member(r), id);
  }

  @PostMapping("/me/orders/{id}/returns")
  OrderDetail partial(
      HttpServletRequest r, @PathVariable String id, @Valid @RequestBody RefundForm form) {
    var member = auth.member(r);
    if (orders.requestRefund(member, id, form)) pay.submitRefund(id);
    return orders.detail(member, id);
  }

  @PostMapping("/me/orders/{id}/actions")
  OrderDetail action(HttpServletRequest r, @PathVariable String id, @Valid @RequestBody Action f) {
    Identity u = auth.member(r);
    switch (f.action()) {
      case "cancel" -> pay.cancel(u, id);
      case "receive" -> orders.receive(u, id);
      case "sync" -> pay.sync(u, id);
      case "refund" -> {
        if (orders.requestRefund(u, id)) pay.submitRefund(id);
      }
      default -> throw MallException.bad("未知订单操作");
    }
    return orders.detail(u, id);
  }

  @GetMapping("/admin/me")
  Identity adminMe(HttpServletRequest r) {
    var actor = auth.user(r);
    if (actor.isMember()) throw MallException.denied();
    return actor;
  }

  @GetMapping("/admin/items")
  List<Item> catalog(
      HttpServletRequest r,
      @RequestParam(defaultValue = "SALE") String kind,
      @RequestParam(defaultValue = "") String q) {
    auth.admin(r);
    return catalog.items(kind, false, q);
  }

  @GetMapping("/admin/items/{id}")
  Map<String, Object> editItem(HttpServletRequest r, @PathVariable String id) {
    auth.admin(r);
    return Map.of(
        "item",
        catalog.item(id, false),
        "options",
        catalog.options(id),
        "storeIds",
        catalog.storeIds(id),
        "merchantId",
        db.sql("SELECT merchant_id FROM item_merchant WHERE item_id=?")
            .param(id)
            .query(String.class)
            .optional()
            .orElse(""));
  }

  @PostMapping({"/admin/items", "/admin/items/{id}"})
  Map<String, String> save(
      HttpServletRequest r,
      @PathVariable(required = false) String id,
      @Valid @RequestBody ItemForm f) {
    auth.admin(r);
    return Map.of("id", catalog.saveItem(id, f));
  }

  @PostMapping({"/admin/stores", "/admin/stores/{id}"})
  Map<String, String> saveStore(
      HttpServletRequest r,
      @PathVariable(required = false) String id,
      @Valid @RequestBody StoreForm f) {
    auth.admin(r);
    return Map.of("id", catalog.saveStore(id, f));
  }

  @GetMapping("/admin/home")
  Home editHome(HttpServletRequest r) {
    auth.admin(r);
    return catalog.home(false);
  }

  @PostMapping("/admin/home")
  void saveHome(HttpServletRequest r, @Valid @RequestBody HomeForm f) {
    auth.admin(r);
    catalog.saveHome(f);
  }

  @GetMapping("/admin/orders")
  List<Orders.Summary> orders(
      HttpServletRequest r,
      @RequestParam(defaultValue = "") String status,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "0") int page,
      @RequestParam(defaultValue = "false") boolean pickup,
      @RequestParam(defaultValue = "") String kind,
      @RequestParam(defaultValue = "30") int size) {
    return orders.list(auth.staff(r), status, q, page, pickup, kind, size);
  }

  @GetMapping("/admin/order-counts")
  Map<String, Long> counts(
      HttpServletRequest r,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "false") boolean pickup,
      @RequestParam(defaultValue = "") String kind) {
    return orders.counts(auth.staff(r), q, pickup, kind);
  }

  record VoucherCode(
      @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 32)
          String code) {}

  @PostMapping("/admin/verification/lookup")
  Map<String, String> voucher(HttpServletRequest r, @Valid @RequestBody VoucherCode f) {
    return Map.of("id", orders.findVoucher(auth.staff(r), f.code()));
  }

  @GetMapping("/admin/orders/{id}")
  OrderDetail staffOrder(HttpServletRequest r, @PathVariable String id) {
    return orders.detail(auth.staff(r), id);
  }

  @PostMapping("/admin/orders/{id}/actions")
  OrderDetail handleOrder(
      HttpServletRequest r, @PathVariable String id, @Valid @RequestBody Action f) {
    Identity u = auth.staff(r);
    switch (f.action()) {
      case "ship" -> orders.ship(u, id, f.value());
      case "assign-merchant" -> orders.assignMerchant(u, id, f.value(), f.merchantId());
      case "verify" -> orders.verify(u, id, f.value());
      case "refund" -> {
        if (!u.isAdmin()) throw MallException.denied();
        pay.submitRefund(id);
      }
      default -> throw MallException.bad("未知操作");
    }
    return orders.detail(u, id);
  }

  @GetMapping("/admin/members")
  List<Member> members(
      HttpServletRequest r,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    String query = q.trim();
    String sql = "SELECT m.id,m.name,m.points,m.created_at FROM mall_member m";
    List<Object> args = new ArrayList<>();
    if (!query.isEmpty()) {
      sql +=
          " WHERE m.name LIKE ? OR m.id LIKE ? OR EXISTS(SELECT 1 FROM legacy_member l WHERE"
              + " l.member_id=m.id AND (l.legacy_no LIKE ? OR l.phone_tail=?))";
      args.addAll(List.of("%" + query + "%", "%" + query + "%", "%" + query + "%", query));
    }
    args.add(Math.clamp((long) page, 0, 100000) * 30);
    return db.sql(sql + " ORDER BY m.created_at DESC,m.id LIMIT 30 OFFSET ?")
        .params(args)
        .query(Member.class)
        .list();
  }

  @GetMapping("/admin/members/{id}/wallet")
  Wallet account(
      HttpServletRequest r, @PathVariable String id, @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    return orders.wallet(id, page);
  }

  @PostMapping("/admin/members/{id}/points")
  Wallet grant(HttpServletRequest r, @PathVariable String id, @Valid @RequestBody PointGrant f) {
    orders.grant(id, f, auth.admin(r));
    return orders.wallet(id);
  }

  @GetMapping("/admin/clerks")
  List<Map<String, Object>> clerks(HttpServletRequest r) {
    var who = auth.teamManager(r);
    return db.sql("""
        SELECT s.id,s.login,s.name,t.name AS store,IFNULL(p.disabled,0) AS disabled,
          CASE WHEN p.partner_id IS NULL THEN 'CLERK' ELSE 'PARTNER' END AS role
        FROM mall_staff s JOIN mall_store t ON t.id=s.store_id LEFT JOIN staff_profile p ON p.id=s.id
        WHERE ? OR (s.store_id=? AND p.partner_id IS NULL) ORDER BY t.name,s.login
        """)
        .params(who.isAdmin(),who.storeId()).query().listOfRows();
  }

  @PostMapping("/admin/clerks")
  void newClerk(HttpServletRequest r, @Valid @RequestBody ClerkForm f) {
    var who=auth.teamManager(r);
    if (!who.isAdmin() && !f.storeId().equals(who.storeId())) throw MallException.denied();
    catalog.store(f.storeId());
    try {
      db.sql("INSERT INTO mall_staff(id,login,password_hash,name,store_id) VALUES(?,?,?,?,?)")
          .params(Auth.id(), f.login(), auth.hashPassword(f.password()), f.name(), f.storeId())
          .update();
    } catch (DuplicateKeyException e) {
      throw MallException.bad("账号名称已使用");
    }
  }
}
