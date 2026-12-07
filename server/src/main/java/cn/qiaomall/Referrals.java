package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/me/referral")
class Referrals {
  final Auth auth;
  final JdbcClient db;
  final Clock clock;

  Referrals(Auth auth, JdbcClient db, Clock clock) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
  }

  record Link(@NotBlank @Size(max = 40) String code) {}

  record Totals(long units, long referredFen) {}

  record Overview(String code, String referrer, Totals sales) {}

  @GetMapping
  Overview overview(HttpServletRequest req) {
    String member = auth.member(req).id();
    String parent =
        db.sql(
                "SELECT m.name FROM member_referral r JOIN mall_member m ON m.id=r.referrer_id"
                    + " WHERE r.member_id=?")
            .param(member)
            .query(String.class)
            .optional()
            .orElse("");
    var sales =
        db.sql(
                """
                SELECT COALESCE(SUM(CASE WHEN l.cap_points>0 THEN l.quantity-COALESCE(b.quantity,0) ELSE 0 END),0) units,
                 COALESCE(SUM(1.0*l.price_fen*(l.quantity-COALESCE(b.quantity,0))),0) referred_fen
                 FROM referred_order r JOIN mall_order o ON o.id=r.order_id JOIN order_line l ON l.order_id=r.order_id LEFT JOIN returned_line b ON b.order_id=l.order_id AND b.item_id=l.item_id
                 WHERE r.referrer_id=? AND o.kind='SALE' AND o.status IN ('PAID','SHIPPED','DONE') AND o.eligible_at<=?
                """)
            .params(member, clock.millis())
            .query(Totals.class)
            .single();
    return new Overview(member, parent, sales);
  }

  @PostMapping
  @Transactional(isolation = Isolation.SERIALIZABLE)
  public void bind(HttpServletRequest req, @Valid @RequestBody Link form) {
    String member = auth.member(req).id(), parent = form.code().strip();
    if (member.equals(parent)) throw MallException.bad("不能把自己设为推荐人");
    var pair =
        db.sql("SELECT id FROM mall_member WHERE id IN (?,?) ORDER BY id FOR UPDATE")
            .params(member, parent)
            .query(String.class)
            .list();
    if (pair.size() != 2) throw MallException.bad("推荐码不存在");
    var current =
        db.sql("SELECT referrer_id FROM member_referral WHERE member_id=?")
            .param(member)
            .query(String.class)
            .optional();
    if (current.isPresent()) {
      if (current.get().equals(parent)) return;
      throw MallException.bad("该会员已有推荐人");
    }
    String cursor = parent;
    while (cursor != null) {
      if (member.equals(cursor)) throw MallException.bad("推荐关系不能形成循环");
      cursor =
          db.sql("SELECT referrer_id FROM member_referral WHERE member_id=?")
              .param(cursor)
              .query(String.class)
              .optional()
              .orElse(null);
    }
    db.sql("INSERT INTO member_referral VALUES(?,?,?)")
        .params(member, parent, clock.millis())
        .update();
  }
}
