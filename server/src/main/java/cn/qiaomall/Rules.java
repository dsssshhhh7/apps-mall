package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/rules")
class Rules {
  private final Auth auth;
  private final JdbcClient db;
  private final Clock clock;

  Rules(Auth auth, JdbcClient db, Clock clock) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
  }

  record Rule(int tierYuan, int multiple, int draftMultiple, int share) {}

  record Edit(@Min(1) @Max(100) int multiple) {}

  @GetMapping
  List<Rule> list(HttpServletRequest req) {
    auth.admin(req);
    Map<Integer, Integer> weights = Map.of(998, 40, 2998, 30, 4998, 15, 14998, 10, 29998, 5);
    Map<Integer, Integer> drafts = new HashMap<>();
    db.sql("SELECT tier_yuan,multiple FROM rule_draft")
        .query((rs, n) -> Map.entry(rs.getInt(1), rs.getInt(2)))
        .list()
        .forEach(e -> drafts.put(e.getKey(), e.getValue()));
    return weights.keySet().stream()
        .sorted()
        .map(
            t -> {
              int m = Catalog.TIERS.get(t);
              return new Rule(t, m, drafts.getOrDefault(t, m), weights.get(t));
            })
        .toList();
  }

  @PostMapping("/{tier}")
  @Transactional
  public void edit(HttpServletRequest req, @PathVariable int tier, @Valid @RequestBody Edit f) {
    var admin = auth.admin(req);
    if (!Catalog.TIERS.containsKey(tier)) throw MallException.bad("未知档位");
    db.sql("DELETE FROM rule_draft WHERE tier_yuan=?").param(tier).update();
    db.sql("INSERT INTO rule_draft(tier_yuan,multiple,updated_at,actor_id) VALUES(?,?,?,?)")
        .params(tier, f.multiple(), clock.millis(), admin.id())
        .update();
  }
}
