package cn.qiaomall;

import static cn.qiaomall.Models.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/staff")
class StaffDesk {
  private final Auth auth;
  private final JdbcClient db;
  private final Clock clock;
  private final Api api;

  StaffDesk(Auth auth, JdbcClient db, Clock clock, Api api) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
    this.api = api;
  }

  record Profile(String login, String name, String contact, String returnAddress) {}

  record Edit(
      @NotBlank @Size(max = 80) String name,
      @NotNull @Size(max = 80) String contact,
      @NotNull @Size(max = 240) String returnAddress) {}

  record Password(@NotBlank String current, @NotBlank @Size(min = 10, max = 64) String password) {}

  record Partner(@Valid @NotNull ClerkForm staff, @NotBlank String memberLogin) {}

  record Access(@NotNull Boolean disabled) {}

  record StoreStats(String name, long pending, long today, long month, long points) {}

  record Gift(String name, String spec, String image, String method, int points, int stock) {}

  @GetMapping("/profile")
  Profile profile(HttpServletRequest r) {
    var u = auth.user(r);
    if (u.isMember()) throw MallException.denied();
    return db.sql(
            """
            SELECT s.login,s.name,COALESCE(p.contact,'') contact,COALESCE(p.return_address,'') return_address
            FROM mall_staff s LEFT JOIN staff_profile p ON p.id=s.id WHERE s.id=?
            """)
        .param(u.id())
        .query(Profile.class)
        .single();
  }

  @PostMapping("/profile")
  @Transactional
  public void edit(HttpServletRequest r, @Valid @RequestBody Edit f) {
    var u = auth.user(r);
    if (u.isMember()) throw MallException.denied();
    db.sql("UPDATE mall_staff SET name=? WHERE id=?").params(f.name().strip(), u.id()).update();
    var address = "MERCHANT".equals(u.role()) ? f.returnAddress().strip() : "";
    db.sql(
            """
            INSERT INTO staff_profile(id,contact,return_address) VALUES(?,?,?)
            ON DUPLICATE KEY UPDATE contact=?,return_address=?
            """)
        .params(u.id(), f.contact().strip(), address, f.contact().strip(), address)
        .update();
  }

  @PostMapping("/password")
  @Transactional
  public void password(HttpServletRequest r, @Valid @RequestBody Password f) {
    var u = auth.user(r);
    if (u.isMember()) throw MallException.denied();
    var hash =
        db.sql("SELECT password_hash FROM mall_staff WHERE id=? FOR UPDATE")
            .param(u.id())
            .query(String.class)
            .single();
    if (!auth.passwordMatches(f.current(), hash)) throw MallException.bad("原密码不正确");
    db.sql("UPDATE mall_staff SET password_hash=? WHERE id=?")
        .params(auth.hashPassword(f.password()), u.id())
        .update();
    db.sql("DELETE FROM mall_session WHERE staff_id=?").param(u.id()).update();
  }

  @PostMapping("/partners")
  @Transactional
  public void createPartner(HttpServletRequest r, @Valid @RequestBody Partner f) {
    auth.admin(r);
    var member =
        db.sql("SELECT member_id FROM member_account WHERE login=?")
            .param(f.memberLogin().strip())
            .query(String.class)
            .optional()
            .orElseThrow(() -> MallException.bad("请核对合伙人的商城会员账号"));
    api.newClerk(r, f.staff());
    db.sql("INSERT INTO staff_profile(id,partner_id) SELECT id,? FROM mall_staff WHERE login=?")
        .params(member, f.staff().login())
        .update();
  }

  @PostMapping("/team/{id}")
  @Transactional
  public void access(HttpServletRequest r, @PathVariable String id, @Valid @RequestBody Access f) {
    var u = auth.teamManager(r);
    if (db.sql(
            """
            SELECT s.id FROM mall_staff s LEFT JOIN staff_profile p ON s.id=p.id
            WHERE s.id=? AND s.store_id IS NOT NULL AND (? OR (s.store_id=? AND p.partner_id IS NULL)) FOR UPDATE
            """)
        .params(id, u.isAdmin(), u.storeId())
        .query(String.class)
        .optional()
        .isEmpty()) throw MallException.denied();
    db.sql("INSERT INTO staff_profile(id,disabled) VALUES(?,?) ON DUPLICATE KEY UPDATE disabled=?")
        .params(id, f.disabled(), f.disabled())
        .update();
    if (f.disabled()) db.sql("DELETE FROM mall_session WHERE staff_id=?").param(id).update();
  }

  private Identity store(HttpServletRequest r) {
    var u = auth.user(r);
    if (!u.storeStaff()) throw MallException.denied();
    return u;
  }

  @GetMapping("/store")
  StoreStats storeStats(HttpServletRequest r) {
    var u = store(r);
    var today = LocalDate.now(clock.withZone(BusinessDay.ZONE));
    long start = today.atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
    long month = today.withDayOfMonth(1).atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
    return db.sql(
            """
            SELECT s.name,(SELECT COUNT(*) FROM mall_order WHERE store_id=s.id AND status='WAIT_VERIFY') pending,
            COUNT(CASE WHEN o.verified_at>=? THEN 1 END) today, COUNT(o.id) month_count,COALESCE(SUM(o.points),0) points
            FROM mall_store s LEFT JOIN mall_order o ON o.store_id=s.id AND o.verified_at>=?
            WHERE s.id=? GROUP BY s.id,s.name
            """)
        .params(start, month, u.storeId())
        .query(
            (rs, n) ->
                new StoreStats(
                    rs.getString(1), rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5)))
        .single();
  }

  @GetMapping("/gifts")
  List<Gift> gifts(HttpServletRequest r) {
    return db.sql(
            """
            SELECT i.name,i.spec,i.image,i.method,i.points,i.stock FROM item_store t JOIN mall_item i ON i.id=t.item_id
            WHERE t.store_id=? AND i.kind='GIFT' AND i.listed=TRUE ORDER BY i.name,i.id
            """)
        .param(store(r).storeId())
        .query(Gift.class)
        .list();
  }

  @GetMapping("/earnings")
  List<TradingStatements.StoreReport> earnings(
      HttpServletRequest r, @RequestParam(defaultValue = "0") int page) {
    var u = auth.teamManager(r);
    if (u.isAdmin()) throw MallException.denied();
    return db.sql(
            TradingStatements.STORE_SQL
                + """
                 JOIN staff_profile f ON f.partner_id=s.partner_id WHERE s.store_id=? AND f.id=?
                 ORDER BY s.end_day DESC,s.id LIMIT 20 OFFSET ?
                """)
        .params(u.storeId(), u.id(), Math.clamp((long) page, 0, 100000) * 20)
        .query(TradingStatements.StoreReport.class)
        .list();
  }
}
