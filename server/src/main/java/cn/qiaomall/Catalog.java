package cn.qiaomall;

import static cn.qiaomall.Models.*;

import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class Catalog {
  static final String PUBLIC_ITEM =
      """
      i.listed=TRUE AND (i.method<>'SHIP' OR (i.kind='SALE' AND i.price_fen=0)
      OR EXISTS (SELECT 1 FROM item_merchant seller WHERE seller.item_id=i.id))
      """;

  final JdbcClient db;
  private final Clock clock;

  Catalog(JdbcClient db, Clock clock) {
    this.db = db;
    this.clock = clock;
  }

  List<Item> items(String kind, boolean publicOnly, String keyword) {
    return db.sql(
            "SELECT i.* FROM mall_item i WHERE kind=? AND (?=FALSE OR ("
                + PUBLIC_ITEM
                + ")) AND name LIKE ?"
                + " ORDER BY created_at DESC,id")
        .params(kind, publicOnly, "%" + keyword + "%")
        .query(Item.class)
        .list();
  }

  List<Item> listed(String kind, String q) {
    return db.sql(
            """
            SELECT r.* FROM (
              SELECT i.*,ROW_NUMBER() OVER(PARTITION BY i.kind,i.method,COALESCE(m.merchant_id,'HQ'),
               CASE WHEN COALESCE(v.style_code,'')='' THEN CONCAT('i:',i.id) ELSE CONCAT('g:',v.style_code) END
               ORDER BY CASE WHEN i.stock>0 THEN 0 ELSE 1 END,i.price_fen,i.points,i.created_at DESC,i.id) display_rank
               FROM mall_item i LEFT JOIN item_options v ON v.item_id=i.id LEFT JOIN item_merchant m ON m.item_id=i.id
               WHERE i.kind=? AND i.name LIKE ? AND
            """
                + PUBLIC_ITEM
                + """
                 ) r WHERE r.display_rank=1 ORDER BY r.created_at DESC,r.id
                """)
        .params(kind, "%" + q + "%")
        .query(Item.class)
        .list();
  }

  Options options(String item) {
    return db.sql(
            "SELECT v.style_code,v.valid_days,v.certificate_no,v.certificate_image,COALESCE(k.contents,'') pack_list FROM item_options v LEFT JOIN item_kit k ON k.item_id=v.item_id WHERE v.item_id=?")
        .param(item)
        .query(Options.class)
        .optional()
        .orElse(DEFAULT_OPTIONS);
  }

  record Variant(String id, String spec) {}

  List<Variant> variants(Item item, Options options) {
    if (options.styleCode().isBlank()) return List.of(new Variant(item.id(), item.spec()));
    return db.sql(
            "SELECT i.id,i.spec FROM item_options v JOIN mall_item i ON i.id=v.item_id LEFT JOIN"
                + " item_merchant m ON m.item_id=i.id WHERE v.style_code=? AND i.kind=? AND"
                + " i.method=? AND ("
                + PUBLIC_ITEM
                + ") AND COALESCE(m.merchant_id,'HQ')=COALESCE((SELECT"
                + " merchant_id FROM item_merchant WHERE item_id=?),'HQ') ORDER BY"
                + " i.price_fen,i.points,i.spec,i.id")
        .params(options.styleCode(), item.kind(), item.method(), item.id())
        .query(Variant.class)
        .list();
  }

  Item item(String id, boolean publicOnly) {
    return db.sql("SELECT i.* FROM mall_item i WHERE id=? AND (?=FALSE OR (" + PUBLIC_ITEM + "))")
        .params(id, publicOnly)
        .query(Item.class)
        .optional()
        .orElseThrow(MallException::missing);
  }

  List<Store> stores() {
    return db.sql("SELECT * FROM mall_store ORDER BY city,name").query(Store.class).list();
  }

  List<String> storeIds(String id) {
    return db.sql("SELECT store_id FROM item_store WHERE item_id=? ORDER BY store_id")
        .param(id)
        .query(String.class)
        .list();
  }

  Store store(String id) {
    return db.sql("SELECT * FROM mall_store WHERE id=?")
        .param(id)
        .query(Store.class)
        .optional()
        .orElseThrow(MallException::missing);
  }

  static final Map<Integer, Integer> TIERS = Map.of(998, 5, 2998, 6, 4998, 7, 14998, 8, 29998, 9);

  record Tier(int tierYuan, int multiple, int poolLevel) {}

  Map<Integer, Tier> tiers() {
    var active = new LinkedHashMap<Integer, Tier>();
    db.sql(
            "SELECT t.tier_yuan,t.multiple,t.pool_level FROM tier_version t WHERE"
                + " t.effective_at=(SELECT MAX(v.effective_at) FROM tier_version v WHERE"
                + " v.tier_yuan=t.tier_yuan AND v.effective_at<=?) ORDER BY t.tier_yuan")
        .param(clock.millis())
        .query(Tier.class)
        .list()
        .forEach(t -> active.put(t.tierYuan(), t));
    return active;
  }

  @Transactional
  public String saveItem(String id, ItemForm f) {
    validateItem(f);
    for (String storeId : new HashSet<>(f.storeIds())) store(storeId);
    return writeItem(id, f);
  }

  void validateItem(ItemForm f) {
    if (f.kind().equals("SALE")) {
      if (f.points() != 0 || !f.method().equals("SHIP") || !f.storeIds().isEmpty())
        throw MallException.bad("自营商品使用人民币并快递发货");
    } else if (f.priceFen() != 0 || f.points() <= 0 || f.tierYuan() != 0)
      throw MallException.bad("兑换项目需要正整数积分价");
    if (f.method().equals("SHIP") != f.storeIds().isEmpty())
      throw MallException.bad("到店项目必须指定适用门店，快递项目无需选店");
    if (f.tierYuan() != 0
        && (!tiers().containsKey(f.tierYuan()) || f.priceFen() != f.tierYuan() * 100))
      throw MallException.bad("套餐档位与售价不匹配");
    if (f.listed()
        && "SHIP".equals(f.method())
        && (f.priceFen() > 0 || f.points() > 0)
        && f.merchantId() == null) throw MallException.bad("可下单的快递商品上架前须选择发货商家");
    if (f.merchantId() != null && (!f.method().equals("SHIP") || !merchantExists(f.merchantId())))
      throw MallException.bad("请选择有效的快递发货商家");
    Media.check(f.image(), false);
    if (f.options() != null) {
      Media.check(f.options().certificateImage(), false);
      if (f.options().validDays() > 0 && "SHIP".equals(f.method()))
        throw MallException.bad("到店凭证有效天数只适用于自提和体验");
    }
  }

  boolean merchantExists(String merchantId) {
    return db.sql("SELECT id FROM mall_merchant WHERE id=?")
        .param(merchantId)
        .query(String.class)
        .optional()
        .isPresent();
  }

  String writeItem(String id, ItemForm f) {
    if (id == null) {
      id = Auth.id();
      db.sql(
              "INSERT INTO"
                  + " mall_item(name,spec,description,image,price_fen,points,stock,method,listed,tier_yuan,kind,created_at,id)"
                  + " VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)")
          .params(
              f.name(),
              f.spec(),
              f.description(),
              f.image(),
              f.priceFen(),
              f.points(),
              f.stock(),
              f.method(),
              f.listed(),
              f.tierYuan(),
              f.kind(),
              clock.millis(),
              id)
          .update();
    } else {
      if (!item(id, false).kind().equals(f.kind())) throw MallException.bad("商品类型不可更改");
      if (f.expectedStock() == null) throw MallException.bad("编辑时需要原库存，请刷新商品");
      int changed =
          db.sql(
                  "UPDATE mall_item SET"
                      + " name=?,spec=?,description=?,image=?,price_fen=?,points=?,stock=?,method=?,listed=?,tier_yuan=?"
                      + " WHERE id=? AND stock=?")
              .params(
                  f.name(),
                  f.spec(),
                  f.description(),
                  f.image(),
                  f.priceFen(),
                  f.points(),
                  f.stock(),
                  f.method(),
                  f.listed(),
                  f.tierYuan(),
                  id,
                  f.expectedStock())
              .update();
      if (changed == 0) throw MallException.bad("库存已发生变化，请重新打开商品");
      db.sql("DELETE FROM item_store WHERE item_id=?").param(id).update();
    }
    db.sql("DELETE FROM item_merchant WHERE item_id=?").param(id).update();
    if (f.merchantId() != null)
      db.sql("INSERT INTO item_merchant VALUES(?,?)").params(id, f.merchantId()).update();
    if (f.options() != null) {
      var v = f.options();
      db.sql(
              "INSERT INTO item_options VALUES(?,?,?,?,?) ON DUPLICATE KEY UPDATE"
                  + " style_code=?,valid_days=?,certificate_no=?,certificate_image=?")
          .params(
              id,
              v.styleCode().strip(),
              v.validDays(),
              v.certificateNo().strip(),
              v.certificateImage(),
              v.styleCode().strip(),
              v.validDays(),
              v.certificateNo().strip(),
              v.certificateImage())
          .update();
    }
    if(f.options()!=null && f.options().packList()!=null){
      String contents=f.options().packList().strip();
      if(contents.isEmpty())db.sql("DELETE FROM item_kit WHERE item_id=?").param(id).update();
      else db.sql("INSERT INTO item_kit VALUES(?,?) ON DUPLICATE KEY UPDATE contents=?").params(id,contents,contents).update();
    }
    for (String storeId : new HashSet<>(f.storeIds()))
      db.sql("INSERT INTO item_store(item_id,store_id) VALUES(?,?)").params(id, storeId).update();
    return id;
  }

  String saveStore(String id, StoreForm f) {
    Media.check(f.image(), false);
    if (id == null) {
      id = Auth.id();
      db.sql(
              "INSERT INTO mall_store(name,city,address,hours,latitude,longitude,image,id)"
                  + " VALUES(?,?,?,?,?,?,?,?)")
          .params(
              f.name(),
              f.city(),
              f.address(),
              f.hours(),
              f.latitude(),
              f.longitude(),
              f.image(),
              id)
          .update();
    } else {
      store(id);
      db.sql(
              "UPDATE mall_store SET name=?,city=?,address=?,hours=?,latitude=?,longitude=?,image=?"
                  + " WHERE id=?")
          .params(
              f.name(),
              f.city(),
              f.address(),
              f.hours(),
              f.latitude(),
              f.longitude(),
              f.image(),
              id)
          .update();
    }
    return id;
  }

  Home home(boolean publicOnly) {
    Banner b =
        db.sql("SELECT item_id,title,video,poster,enabled FROM home_content WHERE id=1")
            .query(Banner.class)
            .optional()
            .orElse(new Banner(null, "", "", "", false));
    if (publicOnly
        && (!b.enabled()
            || b.itemId() == null
            || db.sql("SELECT COUNT(*) FROM mall_item i WHERE id=? AND " + PUBLIC_ITEM)
                    .param(b.itemId())
                    .query(Integer.class)
                    .single()
                == 0)) b = new Banner(null, "", "", "", false);
    var items =
        db.sql(
                "SELECT i.* FROM featured_item f JOIN mall_item i ON i.id=f.item_id WHERE (?=FALSE"
                    + " OR ("
                    + PUBLIC_ITEM
                    + ")) ORDER BY f.sort_order")
            .param(publicOnly)
            .query(Item.class)
            .list();
    return new Home(b, items);
  }

  @Transactional
  public void saveHome(HomeForm f) {
    if (f.enabled() && (f.itemId() == null || f.video().isBlank()))
      throw MallException.bad("请选择视频及关联商品");
    if (f.itemId() != null && !item(f.itemId(), false).kind().equals("SALE"))
      throw MallException.bad("请选择自营商品");
    Media.check(f.poster(), false);
    Media.check(f.video(), true);
    db.sql("DELETE FROM home_content WHERE id=1").update();
    db.sql("INSERT INTO home_content(id,item_id,title,video,poster,enabled) VALUES(1,?,?,?,?,?)")
        .params(f.itemId(), f.title(), f.video(), f.poster(), f.enabled())
        .update();
    db.sql("DELETE FROM featured_item").update();
    int pos = 0;
    for (String id : new LinkedHashSet<>(f.featuredIds())) {
      if (!item(id, false).kind().equals("SALE")) throw MallException.bad("精选只支持自营商品");
      db.sql("INSERT INTO featured_item(item_id,sort_order) VALUES(?,?)")
          .params(id, pos++)
          .update();
    }
  }
}
