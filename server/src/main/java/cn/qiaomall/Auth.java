package cn.qiaomall;

import static cn.qiaomall.Models.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;

@Service
class Auth {
  final JdbcClient db;
  final Clock clock;
  private final BCryptPasswordEncoder passwords = new BCryptPasswordEncoder();

  String hashPassword(String password) {
    return passwords.encode(password);
  }

  private final SecureRandom random = new SecureRandom();

  Auth(JdbcClient db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  static String id() {
    return UUID.randomUUID().toString().replace("-", "");
  }

  static String digest(String token) {
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  private String token(HttpServletRequest req) {
    String h = req.getHeader("Authorization");
    if (h == null || !h.startsWith("Bearer ") || h.length() != 50)
      throw new MallException(HttpStatus.UNAUTHORIZED, "请先登录");
    return h.substring(7);
  }

  Identity user(HttpServletRequest req) {
    return db.sql(
            """
            SELECT COALESCE(m.id,s.id) id, COALESCE(m.name,s.name) name,
              CASE WHEN m.id IS NOT NULL THEN 'MEMBER' WHEN f.id IS NOT NULL THEN 'FINANCE' WHEN v.id IS NOT NULL THEN 'MERCHANT' WHEN p.partner_id IS NOT NULL THEN 'PARTNER' WHEN s.store_id IS NULL THEN 'ADMIN' ELSE 'CLERK' END role,
              s.store_id FROM mall_session t LEFT JOIN mall_member m ON m.id=t.member_id
              LEFT JOIN mall_staff s ON s.id=t.staff_id LEFT JOIN mall_merchant v ON v.id=s.id LEFT JOIN finance_staff f ON f.id=s.id LEFT JOIN staff_profile p ON p.id=s.id WHERE COALESCE(p.disabled,FALSE)=FALSE AND t.token_hash=? AND t.expires_at>?
            """)
        .params(digest(token(req)), clock.millis())
        .query(Identity.class)
        .optional()
        .orElseThrow(() -> new MallException(HttpStatus.UNAUTHORIZED, "登录已过期，请重新登录"));
  }

  Identity member(HttpServletRequest r) {
    Identity u = user(r);
    if (!u.isMember()) throw MallException.denied();
    return u;
  }

  Identity staff(HttpServletRequest r) {
    Identity u = user(r);
    if (!u.isAdmin() && !u.storeStaff()) throw MallException.denied();
    return u;
  }

  Identity teamManager(HttpServletRequest r) {
    var u = user(r);
    if (!u.isAdmin() && !"PARTNER".equals(u.role())) throw MallException.denied();
    return u;
  }

  Identity finance(HttpServletRequest r) {
    var u = user(r);
    if (!u.isAdmin() && !"FINANCE".equals(u.role())) throw MallException.denied();
    return u;
  }

  Identity admin(HttpServletRequest r) {
    Identity u = user(r);
    if (!u.isAdmin()) throw MallException.denied();
    return u;
  }

  void logout(HttpServletRequest r) {
    db.sql("DELETE FROM mall_session WHERE token_hash=?").param(digest(token(r))).update();
  }

  Session session(Identity u) {
    byte[] bytes = new byte[32];
    random.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    db.sql("INSERT INTO mall_session(token_hash,member_id,staff_id,expires_at) VALUES(?,?,?,?)")
        .params(
            digest(token),
            u.isMember() ? u.id() : null,
            u.isMember() ? null : u.id(),
            clock.millis() + Duration.ofDays(7).toMillis())
        .update();
    return new Session(token, u);
  }

  @Transactional
  public Session memberSession(String openId) {
    var member = memberForOpenId(openId, null);
    return session(new Identity(member.id(), member.name(), "MEMBER", null));
  }

  Member memberForOpenId(String openId, String initialName) {
    String candidate = id();
    db.sql(
            "INSERT INTO mall_member(id,open_id,name,points,created_at) VALUES(?,?,?,0,?) ON"
                + " DUPLICATE KEY UPDATE open_id=open_id")
        .params(
            candidate,
            openId,
            initialName == null ? "会员" + candidate.substring(0, 5) : initialName,
            clock.millis())
        .update();
    return db.sql("SELECT id,name,points,created_at FROM mall_member WHERE open_id=?")
        .param(openId)
        .query(Member.class)
        .single();
  }

  record Staff(String id, String name, String storeId, String passwordHash, String role) {}

  boolean passwordMatches(String input, String hash) {
    return passwords.matches(input, hash);
  }

  Session staffSession(StaffLogin login) {
    Staff staff =
        db.sql(
                "SELECT s.id,s.name,s.store_id,s.password_hash,CASE WHEN f.id IS NOT NULL THEN"
                    + " 'FINANCE' WHEN v.id IS NOT NULL THEN 'MERCHANT' WHEN p.partner_id IS NOT NULL THEN 'PARTNER' WHEN s.store_id IS NULL"
                    + " THEN 'ADMIN' ELSE 'CLERK' END role FROM mall_staff s LEFT JOIN"
                    + " mall_merchant v ON v.id=s.id LEFT JOIN finance_staff f ON f.id=s.id LEFT JOIN staff_profile p ON p.id=s.id WHERE COALESCE(p.disabled,FALSE)=FALSE AND"
                    + " s.login=?")
            .param(login.login())
            .query(Staff.class)
            .optional()
            .orElse(null);
    if (staff == null || !passwords.matches(login.password(), staff.passwordHash()))
      throw new MallException(HttpStatus.UNAUTHORIZED, "账号或密码不正确");
    return session(new Identity(staff.id(), staff.name(), staff.role(), staff.storeId()));
  }
}

@RestController
@RequestMapping("/api/auth")
class AuthEndpoints {
  private final Auth auth;
  private final ObjectMapper json;
  private final RestClient client = RestClient.create();

  @Value("${mall.wx-appid}")
  String appId;

  @Value("${mall.wx-secret}")
  String secret;

  AuthEndpoints(Auth auth, ObjectMapper json) {
    this.auth = auth;
    this.json = json;
  }

  @PostMapping("/staff")
  Session staff(@Valid @RequestBody StaffLogin form) {
    return auth.staffSession(form);
  }

  @PostMapping("/wechat")
  Session wechat(@Valid @RequestBody WxLogin form) {
    if (appId.isBlank() || secret.isBlank())
      throw new MallException(HttpStatus.SERVICE_UNAVAILABLE, "当前环境尚未配置微信登录");
    String response;
    try {
      response =
          client
              .get()
              .uri(
                  "https://api.weixin.qq.com/sns/jscode2session?appid={id}&secret={secret}&js_code={code}&grant_type=authorization_code",
                  appId,
                  secret,
                  form.code())
              .retrieve()
              .body(String.class);
    } catch (org.springframework.web.client.RestClientException e) {
      throw new MallException(HttpStatus.BAD_GATEWAY, "微信登录暂时不可用");
    }
    JsonNode data;
    try {
      data = json.readTree(response);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new MallException(HttpStatus.BAD_GATEWAY, "微信登录响应异常");
    }
    String openId = data.path("openid").asText("");
    if (openId.isBlank()) throw MallException.bad("微信登录失败，请重新进入小程序");
    return auth.memberSession(openId);
  }

  @PostMapping("/logout")
  void logout(HttpServletRequest req) {
    auth.logout(req);
  }
}

@RestController
@Profile("local")
class LocalLogin {
  private final Auth auth;

  LocalLogin(Auth auth) {
    this.auth = auth;
  }

  @PostMapping("/api/auth/local-member")
  Session login() {
    return auth.memberSession("local-wechat-test-user");
  }
}
