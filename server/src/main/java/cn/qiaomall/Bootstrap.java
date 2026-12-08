package cn.qiaomall;

import static cn.qiaomall.Models.*;

import java.time.Clock;
import java.util.*;
import org.springframework.boot.*;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class Bootstrap implements ApplicationRunner {
  final JdbcClient db;
  final Environment env;
  final Auth auth;
  final Catalog catalog;
  final Clock clock;

  Bootstrap(JdbcClient db, Environment env, Auth auth, Catalog catalog, Clock clock) {
    this.db = db;
    this.env = env;
    this.auth = auth;
    this.catalog = catalog;
    this.clock = clock;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    if (db.sql("SELECT COUNT(*) FROM mall_schema_step WHERE name='settlement-clock-v2'")
            .query(Integer.class)
            .single()
        == 0) {
      // Historical eligible_at held the end of the rolling refund window.
      var paid =
          db.sql("SELECT id,paid_at FROM mall_order WHERE kind='SALE' AND paid_at IS NOT NULL")
              .query((rs, i) -> Map.entry(rs.getString(1), rs.getLong(2)))
              .list();
      for (var row : paid)
        db.sql("UPDATE mall_order SET eligible_at=? WHERE id=?")
            .params(BusinessDay.settlementAt(row.getValue()), row.getKey())
            .update();
      db.sql("INSERT INTO mall_schema_step(name) VALUES('settlement-clock-v2')").update();
    }
    if (db.sql("SELECT COUNT(*) FROM mall_schema_step WHERE name='settlement-sources-v1'")
            .query(Integer.class)
            .single()
        == 0) {
      db.sql(
              "INSERT INTO settlement_source(order_id,due_at) SELECT id,eligible_at FROM mall_order"
                  + " WHERE kind='SALE' AND eligible_at IS NOT NULL")
          .update();
      db.sql("INSERT INTO mall_schema_step(name) VALUES('settlement-sources-v1')").update();
    }
    if (env.matchesProfiles("local")) {
      db.sql(
              "INSERT INTO sales_policy(effective_at,mode,threshold_kind,actor)"
                  + " VALUES(0,'SPLIT','OWN_TIER','本地试用') ON DUPLICATE KEY UPDATE actor=actor")
          .update();
      db.sql(
              "INSERT INTO settlement_policy(effective_at,points_per_yuan,actor) VALUES(0,1,'本地试用')"
                  + " ON DUPLICATE KEY UPDATE actor=actor")
          .update();
    }
    int level = 0;
    for (var tier : new TreeMap<>(Catalog.TIERS).entrySet())
      db.sql(
              "INSERT INTO tier_version(tier_yuan,effective_at,multiple,pool_level,actor)"
                  + " VALUES(?,0,?,?,'初始档位') ON DUPLICATE KEY UPDATE tier_yuan=tier_yuan")
          .params(tier.getKey(), tier.getValue(), ++level)
          .update();
    if (db.sql("SELECT COUNT(*) FROM mall_schema_step WHERE name='order-tier-v1'")
            .query(Integer.class)
            .single()
        == 0) {
      db.sql(
              "INSERT INTO order_tier SELECT l.order_id,l.item_id,t.pool_level FROM order_line l"
                  + " JOIN tier_version t ON l.price_fen=t.tier_yuan*100 AND t.effective_at=0 WHERE"
                  + " l.cap_points>0")
          .update();
      db.sql("INSERT INTO mall_schema_step(name) VALUES('order-tier-v1')").update();
    }
    String password = env.getProperty("mall.admin-password", "");
    if (!password.isBlank()
        && db.sql("SELECT COUNT(*) FROM mall_staff WHERE login='admin'")
                .query(Integer.class)
                .single()
            == 0) {
      if (password.length() < 10) throw new IllegalArgumentException("初始管理密码至少 10 位");
      db.sql("INSERT INTO mall_staff(id,login,password_hash,name) VALUES(?,'admin',?,'总部运营')")
          .params(Auth.id(), auth.hashPassword(password))
          .update();
    }
    if (!env.matchesProfiles("local")) return;
    String demoMerchant = demoMerchant();
    if (db.sql("SELECT COUNT(*) FROM home_content").query(Integer.class).single() > 0) {
      db.sql(
              """
              INSERT INTO item_merchant(item_id,merchant_id)
              SELECT i.id,? FROM mall_item i LEFT JOIN item_merchant m ON m.item_id=i.id
               WHERE m.item_id IS NULL AND i.method='SHIP'
                 AND ((i.kind='SALE' AND i.name='牦牛奶' AND i.spec='试用组合'
                       AND i.description='试用商品，配图仅供界面验证。' AND i.image='/media/p0.webp')
                   OR (i.kind='GIFT' AND i.name='随行保温杯' AND i.spec='单只装'
                       AND i.description='兑换后快递到家。' AND i.image='/media/p6.webp'))
              """)
          .param(demoMerchant)
          .update();
      return;
    }
    String lake =
        catalog.saveStore(
            null,
            new StoreForm(
                "湖滨社区店",
                "杭州",
                "上城区 · 湖滨路 18 号（试用）",
                "09:00–20:00",
                30.258,
                120.1596,
                "/media/s0.webp"));
    String west =
        catalog.saveStore(
            null,
            new StoreForm(
                "文新社区店",
                "杭州",
                "西湖区 · 文三西路 68 号（试用）",
                "10:00–19:00",
                30.2824,
                120.1062,
                "/media/s1.webp"));
    String south =
        catalog.saveStore(
            null,
            new StoreForm(
                "玉林社区店",
                "成都",
                "武侯区 · 玉林南路 26 号（试用）",
                "09:30–20:00",
                30.6224,
                104.0602,
                "/media/s2.webp"));
    var items = new ArrayList<String>();
    String[] products = {"牦牛奶", "眼部治疗仪", "大力丸", "太赫磁凳子", "太赫磁治疗仪", "43 度太赫磁治疗舱"};
    for (int i = 0; i < products.length; i++)
      items.add(
          catalog.saveItem(
              null,
              new ItemForm(
                  "SALE",
                  products[i],
                  "试用组合",
                  "试用商品，配图仅供界面验证。",
                  "/media/p" + i + ".webp",
                  i == 0 ? 99800 : 0,
                  0,
                  i == 0 ? 128 : 0,
                  "SHIP",
                  true,
                  i == 0 ? 998 : 0,
                  List.of(),
                  null,
                  i == 0 ? demoMerchant : null)));
    catalog.saveItem(
        null,
        new ItemForm(
            "GIFT",
            "随行保温杯",
            "单只装",
            "兑换后快递到家。",
            "/media/p6.webp",
            0,
            1200,
            48,
            "SHIP",
            true,
            0,
            List.of(),
            null,
            demoMerchant));
    catalog.saveItem(
        null,
        new ItemForm(
            "GIFT",
            "纯棉毛巾套装",
            "两条装",
            "持凭证到所选门店领取。",
            "/media/p7.webp",
            0,
            880,
            28,
            "PICKUP",
            true,
            0,
            List.of(lake, west, south),
            null,
            null));
    catalog.saveItem(
        null,
        new ItemForm(
            "GIFT",
            "牦牛奶双人品鉴",
            "两人一次",
            "在适用门店出示凭证。",
            "/media/p8.webp",
            0,
            300,
            36,
            "SERVICE",
            true,
            0,
            List.of(lake, south),
            null,
            null));
    catalog.saveHome(
        new HomeForm(items.getFirst(), "牦牛奶", "/media/reel.mp4", "/media/hero.webp", true, items));
    String id = Auth.id();
    db.sql(
            "INSERT INTO mall_member(id,open_id,name,points,created_at)"
                + " VALUES(?,'local-wechat-test-user','试用会员',3300,?)")
        .params(id, clock.millis())
        .update();
    db.sql("INSERT INTO point_entry VALUES(?,?,3300,3300,'本地试用期初积分','local-opening',?)")
        .params(Auth.id(), id, clock.millis())
        .update();
    String clerk = env.getProperty("MALL_LOCAL_CLERK_PASSWORD", "");
    if (!clerk.isBlank())
      db.sql("INSERT INTO mall_staff VALUES(?,'clerk',?,'湖滨店员',?)")
          .params(Auth.id(), auth.hashPassword(clerk), lake)
          .update();
  }

  private String demoMerchant() {
    var existing =
        db.sql(
                "SELECT s.id FROM mall_staff s JOIN mall_merchant m ON m.id=s.id"
                    + " WHERE s.login='demo-merchant'")
            .query(String.class)
            .optional();
    if (existing.isPresent()) return existing.get();
    String password = env.getProperty("MALL_LOCAL_MERCHANT_PASSWORD", "");
    if (password.isBlank()) password = Auth.id();
    if (password.length() < 10) throw new IllegalArgumentException("试用商家密码至少 10 位");
    String id = Auth.id();
    db.sql(
            "INSERT INTO mall_staff(id,login,password_hash,name)"
                + " VALUES(?,'demo-merchant',?,'试用发货商家')")
        .params(id, auth.hashPassword(password))
        .update();
    db.sql("INSERT INTO mall_merchant(id) VALUES(?)").param(id).update();
    return id;
  }
}
