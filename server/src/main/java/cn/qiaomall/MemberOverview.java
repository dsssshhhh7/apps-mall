package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
class MemberOverview {
  private final Auth auth;
  private final JdbcClient db;
  private final Clock clock;

  MemberOverview(Auth auth, JdbcClient db, Clock clock) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
  }

  record Totals(long members, long balance, long newThisMonth) {}

  record Movement(
      String id,
      String memberId,
      String name,
      long changePoints,
      long balance,
      String reason,
      long createdAt) {}

  record Overview(Totals totals, List<Movement> recent) {}

  @GetMapping("/api/admin/member-overview")
  Overview overview(HttpServletRequest req) {
    auth.finance(req);
    var zone = BusinessDay.ZONE;
    long start =
        clock
            .instant()
            .atZone(zone)
            .toLocalDate()
            .withDayOfMonth(1)
            .atStartOfDay(zone)
            .toInstant()
            .toEpochMilli();
    var totals =
        db.sql(
                "SELECT COUNT(*) members,COALESCE(SUM(points),0) balance,COALESCE(SUM(CASE WHEN"
                    + " created_at>=? THEN 1 ELSE 0 END),0) new_this_month FROM mall_member")
            .param(start)
            .query(Totals.class)
            .single();
    var rows =
        db.sql(
                "SELECT p.id,p.member_id,m.name,p.change_points,p.balance,p.reason,p.created_at"
                    + " FROM point_entry p JOIN mall_member m ON m.id=p.member_id ORDER BY"
                    + " p.created_at DESC,p.id DESC LIMIT 6")
            .query(Movement.class)
            .list();
    return new Overview(totals, rows);
  }
}
