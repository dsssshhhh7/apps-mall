package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/rules")
class Rules {
  final Auth auth;
  final JdbcClient db;
  final Clock clock;
  final Catalog catalog;

  Rules(Auth auth, JdbcClient db, Clock clock, Catalog catalog) {
    this.auth = auth;
    this.db = db;
    this.clock = clock;
    this.catalog = catalog;
  }

  record Rule(
      int tierYuan, int multiple, int draftMultiple, int share, int poolLevel, boolean draft) {}

  record Edit(@Min(1) @Max(100) int multiple, @Min(1) @Max(5) Integer poolLevel) {}

  record Publish(@NotNull LocalDate date) {}

  record Draft(int tierYuan, int multiple, Integer poolLevel) {}

  @GetMapping
  List<Rule> list(HttpServletRequest r) {
    auth.admin(r);
    var active = catalog.tiers();
    var drafts = new HashMap<Integer, Draft>();
    db.sql(
            "SELECT d.tier_yuan,d.multiple,p.pool_level FROM rule_draft d LEFT JOIN draft_pool p ON"
                + " p.tier_yuan=d.tier_yuan")
        .query(Draft.class)
        .list()
        .forEach(d -> drafts.put(d.tierYuan(), d));
    var ids = new TreeSet<>(active.keySet());
    ids.addAll(drafts.keySet());
    var out = new ArrayList<Rule>();
    int[] weights = {40, 30, 15, 10, 5};
    for (int id : ids) {
      var a = active.get(id);
      var d = drafts.get(id);
      int level = d != null && d.poolLevel() != null ? d.poolLevel() : a.poolLevel();
      out.add(
          new Rule(
              id,
              a == null ? 0 : a.multiple(),
              d == null ? a.multiple() : d.multiple(),
              weights[level - 1],
              level,
              d != null));
    }
    return out;
  }

  @PostMapping("/{tier}")
  @Transactional
  public void edit(HttpServletRequest r, @PathVariable int tier, @Valid @RequestBody Edit f) {
    var user = auth.admin(r);
    if (tier <= 0 || tier > 100000) throw MallException.bad("档位金额须在 1 至 100000 元之间");
    var active = catalog.tiers().get(tier);
    if (active == null && f.poolLevel() == null) throw MallException.bad("请选择参与的分红池");
    int level = f.poolLevel() == null ? active.poolLevel() : f.poolLevel();
    long now = clock.millis();
    db.sql(
            "INSERT INTO rule_draft(tier_yuan,multiple,updated_at,actor_id) VALUES(?,?,?,?) ON"
                + " DUPLICATE KEY UPDATE multiple=?,updated_at=?,actor_id=?")
        .params(tier, f.multiple(), now, user.id(), f.multiple(), now, user.id())
        .update();
    db.sql(
            "INSERT INTO draft_pool(tier_yuan,pool_level) VALUES(?,?) ON DUPLICATE KEY UPDATE"
                + " pool_level=?")
        .params(tier, level, level)
        .update();
  }

  @PostMapping("/{tier}/publish")
  @Transactional
  public void publish(HttpServletRequest r, @PathVariable int tier, @Valid @RequestBody Publish f) {
    var admin = auth.admin(r);
    var today = clock.instant().atZone(BusinessDay.ZONE).toLocalDate();
    if (f.date().isBefore(today)) throw MallException.bad("生效日不能早于今天");
    var draft =
        db.sql(
                "SELECT d.tier_yuan,d.multiple,p.pool_level FROM rule_draft d LEFT JOIN draft_pool"
                    + " p ON p.tier_yuan=d.tier_yuan WHERE d.tier_yuan=? FOR UPDATE")
            .param(tier)
            .query(Draft.class)
            .optional()
            .orElseThrow(() -> MallException.bad("没有待发布草案"));
    int level =
        draft.poolLevel() == null ? catalog.tiers().get(tier).poolLevel() : draft.poolLevel();
    long date =
        f.date().equals(today)
            ? clock.millis()
            : f.date().atStartOfDay(BusinessDay.ZONE).toInstant().toEpochMilli();
    if (db.sql("SELECT COUNT(*) FROM tier_version WHERE tier_yuan=? AND effective_at=?")
            .params(tier, date)
            .query(Integer.class)
            .single()
        > 0) throw MallException.bad("该生效时间已有版本");
    db.sql(
            "INSERT INTO tier_version(tier_yuan,effective_at,multiple,pool_level,actor)"
                + " VALUES(?,?,?,?,?)")
        .params(tier, date, draft.multiple(), level, admin.name())
        .update();
    db.sql("DELETE FROM rule_draft WHERE tier_yuan=?").param(tier).update();
    db.sql("DELETE FROM draft_pool WHERE tier_yuan=?").param(tier).update();
  }

  record Version(int tierYuan, int multiple, int poolLevel, long effectiveAt, String actor) {}

  @GetMapping("/versions")
  List<Version> versions(HttpServletRequest r) {
    auth.admin(r);
    return db.sql(
            "SELECT tier_yuan,multiple,pool_level,effective_at,actor FROM tier_version WHERE"
                + " effective_at>0 ORDER BY effective_at DESC LIMIT 80")
        .query(Version.class)
        .list();
  }
}
