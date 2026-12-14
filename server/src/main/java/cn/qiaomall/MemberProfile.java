package cn.qiaomall;

import static cn.qiaomall.Models.*;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class MemberProfile {
  private final JdbcClient db;
  private final Auth auth;
  private final Clock clock;

  MemberProfile(JdbcClient db, Auth auth, Clock clock) {
    this.db = db;
    this.auth = auth;
    this.clock = clock;
  }

  record Credentials(
      @NotNull @Pattern(regexp = "[A-Za-z0-9_]{4,48}") String login,
      @NotBlank @Size(min = 8, max = 64) String password) {}

  record Account(String id, String name, String passwordHash) {}

  record Login(@NotBlank @Size(max = 48) String login, @NotBlank @Size(max = 64) String password) {}

  record Address(String id, String receiver, String phone, String address, boolean isDefault) {}

  record AddressForm(
      @NotBlank @Size(max = 50) String receiver,
      @NotNull @Pattern(regexp = "1[0-9]{10}") String phone,
      @NotBlank @Size(max = 240) String address,
      boolean isDefault) {}

  @PostMapping("/auth/account")
  Session login(@Valid @RequestBody Login form) {
    var account =
        db.sql(
                "SELECT m.id,m.name,a.password_hash FROM member_account a JOIN mall_member m ON"
                    + " m.id=a.member_id WHERE a.login=?")
            .param(form.login().toLowerCase(Locale.ROOT))
            .query(Account.class)
            .optional();
    if (account.isEmpty() || !auth.passwordMatches(form.password(), account.get().passwordHash()))
      throw new MallException(HttpStatus.UNAUTHORIZED, "账号或密码不正确");
    return auth.session(new Identity(account.get().id(), account.get().name(), "MEMBER", null));
  }

  @PostMapping("/auth/register")
  @Transactional
  public Session register(@Valid @RequestBody Credentials form) {
    String id = Auth.id();
    var member = new Identity(id, "会员" + id.substring(0, 5), "MEMBER", null);
    db.sql("INSERT INTO mall_member(id,open_id,name,points,created_at) VALUES(?,?,?,0,?)")
        .params(id, "account:" + id, member.name(), clock.millis())
        .update();
    attach(id, form);
    return auth.session(member);
  }

  @GetMapping("/me/account")
  Map<String, String> account(HttpServletRequest req) {
    return Map.of(
        "login",
        db.sql("SELECT login FROM member_account WHERE member_id=?")
            .param(auth.member(req).id())
            .query(String.class)
            .optional()
            .orElse(""));
  }

  @PostMapping("/me/account")
  @Transactional
  public void bind(HttpServletRequest req, @Valid @RequestBody Credentials form) {
    attach(auth.member(req).id(), form);
  }

  private void attach(String member, Credentials form) {
    try {
      db.sql("INSERT INTO member_account(member_id,login,password_hash) VALUES(?,?,?)")
          .params(member, form.login().toLowerCase(Locale.ROOT), auth.hashPassword(form.password()))
          .update();
    } catch (DuplicateKeyException e) {
      throw MallException.bad("该账号已存在，或当前会员已绑定账号");
    }
  }

  @GetMapping("/me/addresses")
  List<Address> addresses(HttpServletRequest req) {
    return db.sql(
            "SELECT id,receiver,phone,address,is_default FROM member_address WHERE member_id=?"
                + " ORDER BY is_default DESC,edited_at DESC,id")
        .param(auth.member(req).id())
        .query(Address.class)
        .list();
  }

  @PostMapping({"/me/addresses", "/me/addresses/{id}"})
  @Transactional
  public Map<String, String> save(
      HttpServletRequest req,
      @PathVariable(required = false) String id,
      @Valid @RequestBody AddressForm f) {
    String member = lockMember(req);
    boolean primary = f.isDefault();
    if (id == null) {
      primary |=
          db.sql("SELECT COUNT(*) FROM member_address WHERE member_id=?")
                  .param(member)
                  .query(Integer.class)
                  .single()
              == 0;
    } else {
      primary |=
          db.sql("SELECT is_default FROM member_address WHERE member_id=? AND id=?")
              .params(member, id)
              .query(Boolean.class)
              .optional()
              .orElseThrow(MallException::missing);
    }
    if (primary)
      db.sql("UPDATE member_address SET is_default=FALSE WHERE member_id=? AND is_default=TRUE")
          .param(member)
          .update();
    if (id == null) {
      id = Auth.id();
      db.sql(
              "INSERT INTO member_address(id,member_id,receiver,phone,address,is_default,edited_at)"
                  + " VALUES(?,?,?,?,?,?,?)")
          .params(
              id,
              member,
              f.receiver().trim(),
              f.phone(),
              f.address().trim(),
              primary,
              clock.millis())
          .update();
    } else
      db.sql(
              "UPDATE member_address SET receiver=?,phone=?,address=?,is_default=?,edited_at=?"
                  + " WHERE id=? AND member_id=?")
          .params(
              f.receiver().trim(),
              f.phone(),
              f.address().trim(),
              primary,
              clock.millis(),
              id,
              member)
          .update();
    return Map.of("id", id);
  }

  @PostMapping("/me/addresses/{id}/remove")
  @Transactional
  public void remove(HttpServletRequest req, @PathVariable String id) {
    String member = lockMember(req);
    if (db.sql("DELETE FROM member_address WHERE member_id=? AND id=?").params(member, id).update()
        == 0) throw MallException.missing();
    db.sql(
            "SELECT id FROM member_address WHERE member_id=? ORDER BY is_default DESC,edited_at"
                + " DESC,id LIMIT 1")
        .param(member)
        .query(String.class)
        .optional()
        .ifPresent(
            next ->
                db.sql("UPDATE member_address SET is_default=TRUE WHERE id=?")
                    .param(next)
                    .update());
  }

  private String lockMember(HttpServletRequest req) {
    String member = auth.member(req).id();
    return db.sql("SELECT id FROM mall_member WHERE id=? FOR UPDATE")
        .param(member)
        .query(String.class)
        .single();
  }
}
