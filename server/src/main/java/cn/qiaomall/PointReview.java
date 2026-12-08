package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.util.List;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/point-review")
class PointReview {
  final Auth auth;
  final JdbcClient db;
  final Orders orders;
  final Clock clock;

  PointReview(Auth auth, JdbcClient db, Orders orders, Clock clock) {
    this.auth = auth;
    this.db = db;
    this.orders = orders;
    this.clock = clock;
  }

  record Proposal(
      @NotBlank String memberId,
      @NotBlank @Size(max = 72) String referenceId,
      @NotBlank @Size(max = 80) String reason) {}

  record Decision(boolean approve) {}

  record Review(
      String id,
      String memberName,
      String reason,
      String referenceId,
      long points,
      String state,
      String proposer,
      String reviewer,
      long proposedAt,
      Long reviewedAt) {}

  @GetMapping
  List<Review> list(HttpServletRequest req) {
    auth.finance(req);
    return db.sql(
            """
            SELECT c.id,m.name member_name,c.reason,c.reference_id,p.change_points points,c.state,a.name proposer,b.name reviewer,c.proposed_at,c.reviewed_at
             FROM point_correction c JOIN point_entry p ON p.member_id=c.member_id AND p.reference_id=c.reference_id JOIN mall_member m ON m.id=c.member_id
             JOIN mall_staff a ON a.id=c.proposer LEFT JOIN mall_staff b ON b.id=c.reviewer ORDER BY c.proposed_at DESC LIMIT 100
            """)
        .query(Review.class)
        .list();
  }

  @PostMapping
  @Transactional
  public void propose(HttpServletRequest req, @Valid @RequestBody Proposal f) {
    var actor = auth.finance(req);
    String reference = f.referenceId();
    boolean openingOrGrant =
        reference.startsWith("grant:")
            || reference.startsWith("opening:")
            || reference.equals("local-opening");
    if (!openingOrGrant
        && !db.sql(
                """
                SELECT EXISTS(SELECT 1 FROM income_entry
                  WHERE member_id=? AND reference_id=? AND kind IN ('MANAGEMENT','SALES')
                    AND redeemable=gross AND gross>0 AND channel_tenths=0 AND reserved_tenths=0)
                """)
            .params(f.memberId(), reference)
            .query(Boolean.class)
            .single()) throw MallException.bad("此入口用于冲正期初、人工补分或全额计入可兑换积分的提成和管理津贴");
    var entry =
        db.sql("SELECT id FROM point_entry WHERE member_id=? AND reference_id=? FOR UPDATE")
            .params(f.memberId(), f.referenceId())
            .query(String.class)
            .optional();
    if (entry.isEmpty()) throw MallException.bad("找不到原流水");
    var prior =
        db.sql("SELECT state FROM point_correction WHERE member_id=? AND reference_id=?")
            .params(f.memberId(), f.referenceId())
            .query(String.class)
            .optional();
    if (prior.isPresent()) throw MallException.bad("这笔流水已有复核记录");
    db.sql(
            "INSERT INTO"
                + " point_correction(id,member_id,reference_id,reason,proposer,proposed_at,state)"
                + " VALUES(?,?,?,?,?,?,'PENDING')")
        .params(
            Auth.id(),
            f.memberId(),
            f.referenceId(),
            f.reason().strip(),
            actor.id(),
            clock.millis())
        .update();
  }

  record Detail(String memberId, String proposer, String state, long points) {}

  @PostMapping("/{id}")
  @Transactional
  public void decide(HttpServletRequest req, @PathVariable String id, @RequestBody Decision f) {
    var actor = auth.finance(req);
    var d =
        db.sql(
                "SELECT c.member_id,c.proposer,c.state,p.change_points points FROM point_correction"
                    + " c JOIN point_entry p ON p.member_id=c.member_id AND"
                    + " p.reference_id=c.reference_id WHERE c.id=? FOR UPDATE")
            .param(id)
            .query(Detail.class)
            .optional()
            .orElseThrow(MallException::missing);
    if (!"PENDING".equals(d.state())) return;
    if (actor.id().equals(d.proposer())) throw MallException.bad("请由另一位财务或总部账号复核");
    if (f.approve()) {
      orders.lockMember(d.memberId());
      orders.points(d.memberId(), -d.points(), "积分冲正 · " + actor.name(), "reverse:" + id);
    }
    db.sql("UPDATE point_correction SET reviewer=?,reviewed_at=?,state=? WHERE id=?")
        .params(actor.id(), clock.millis(), f.approve() ? "APPROVED" : "REJECTED", id)
        .update();
  }

  @PostMapping("/accounts")
  @Transactional
  public void account(HttpServletRequest req, @Valid @RequestBody Merchants.Account f) {
    auth.admin(req);
    String id = Auth.id();
    try {
      db.sql("INSERT INTO mall_staff(id,name,login,password_hash) VALUES(?,?,?,?)")
          .params(id, f.name().strip(), f.login().strip(), auth.hashPassword(f.password()))
          .update();
    } catch (DuplicateKeyException e) {
      throw MallException.bad("账号名称已使用");
    }
    db.sql("INSERT INTO finance_staff(id) VALUES(?)").param(id).update();
  }
}
