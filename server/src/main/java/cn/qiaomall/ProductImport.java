package cn.qiaomall;

import static cn.qiaomall.Models.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Validator;
import java.io.*;
import java.math.BigDecimal;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/admin/import")
class ProductImport {
  private final Auth auth;
  private final Catalog catalog;
  private final Media media;
  private final Validator validator;
  private final ObjectMapper json;
  private final JdbcClient db;

  ProductImport(
      Auth auth,
      Catalog catalog,
      Media media,
      Validator validator,
      ObjectMapper json,
      JdbcClient db) {
    this.auth = auth;
    this.catalog = catalog;
    this.media = media;
    this.validator = validator;
    this.json = json;
    this.db = db;
  }

  record ImportRow(
      int row,
      String name,
      String spec,
      String sku,
      String photo,
      String status,
      String message,
      ItemForm item) {}

  record Result(List<ImportRow> rows, int ready, int skipped, int errors, int inserted) {}

  private static List<String> columns(String kind) {
    if (!Set.of("SALE", "GIFT").contains(kind)) throw MallException.bad("请选择自营商品或兑换项目");
    var cols =
        new ArrayList<>(
            List.of(
                "商品名称",
                "规格",
                "货号",
                kind.equals("SALE") ? "售价（元）" : "兑换积分",
                "库存",
                "商品图片",
                "商品介绍",
                "是否上架"));
    cols.addAll(List.of("发货商家账号", "同款款号", "注册或备案信息","每套装箱清单"));
    cols.addAll(kind.equals("SALE") ? List.of("套餐档位") : List.of("领取方式", "适用门店", "到店凭证有效天数"));
    return cols;
  }

  @GetMapping("/template")
  ResponseEntity<byte[]> template(HttpServletRequest r, @RequestParam String kind)
      throws IOException {
    auth.admin(r);
    var cols = columns(kind);
    try (var book = new XSSFWorkbook();
        var output = new ByteArrayOutputStream()) {
      var tab = book.createSheet("商品");
      var head = tab.createRow(0);
      head.setHeightInPoints(28);
      var style = book.createCellStyle();
      style.setFillForegroundColor(IndexedColors.DARK_TEAL.getIndex());
      style.setFillPattern(FillPatternType.SOLID_FOREGROUND);
      var font = book.createFont();
      font.setBold(true);
      font.setColor(IndexedColors.WHITE.getIndex());
      style.setFont(font);
      for (int i = 0; i < cols.size(); i++) {
        var c = head.createCell(i);
        c.setCellValue(cols.get(i));
        c.setCellStyle(style);
        tab.setColumnWidth(i, (i == 0 ? 30 : 20) * 256);
      }
      tab.createFreezePane(1, 1);
      var help = book.createSheet("填写说明");
      help.setColumnWidth(0, 110 * 256);
      List<String> tips =
          new ArrayList<>(
              List.of(
                  "在「商品」工作表第 2 行起填写，每个规格一行。",
                  "商品名称、库存及价格为必填列；货号可选，建议使用稳定的货号。",
                  "货号已存在或商品名与规格均相同会跳过；不会覆盖原库存。",
                  "商品图片可填文件名并在导入时多选对应图片，也可填商城已有的 /media/ 路径。留空使用占位图。",
                  "是否上架填“是”或“否”，留空作为草稿。规格留空为标准装。",
                  "可下单的快递商品上架时须填已有的发货商家账号。暂未确定的商品可作为草稿导入。"));
      tips.add(
          kind.equals("SALE")
              ? "价格单位为元，最多两位小数；套餐档位按后台已启用的档位填写，普通商品可留空。"
              : "领取方式填“快递到家”“到店自提”或“到店体验”。多个适用门店用 | 分隔，同名门店写成 城市/门店名。");
      for (int i = 0; i < tips.size(); i++)
        help.createRow(i).createCell(0).setCellValue(tips.get(i));
      book.write(output);
      return ResponseEntity.ok()
          .contentType(
              MediaType.parseMediaType(
                  "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
          .header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=mall-products.xlsx")
          .body(output.toByteArray());
    }
  }

  private int number(String value, String field, boolean yuan) {
    try {
      var decimal = new BigDecimal(value);
      if (yuan) decimal = decimal.movePointRight(2);
      int n = decimal.intValueExact();
      if (n < 0) throw new ArithmeticException();
      return n;
    } catch (NumberFormatException | ArithmeticException e) {
      throw MallException.bad(field + (yuan ? "须为非负金额，最多两位小数" : "须为非负整数"));
    }
  }

  private static String normalized(String text) {
    return text.strip().toLowerCase(Locale.ROOT);
  }

  private Result inspect(
      String kind,
      MultipartFile file,
      Map<String, String> photos,
      boolean commit,
      boolean skipInvalid)
      throws IOException {
    columns(kind);
    var sheet = ImportSheet.read(file, "商品");
    List<String> header = sheet.getFirst().cells();
    String priceField = kind.equals("SALE") ? "售价（元）" : "兑换积分";
    for (String col : List.of("商品名称", priceField, "库存"))
      if (!header.contains(col)) throw MallException.bad("缺少表头：" + col);
    var existing = new HashSet<String>();
    for (Item item : catalog.items(kind, false, ""))
      existing.add(normalized(item.name()) + "\t" + normalized(item.spec()));
    var skus =
        new HashSet<>(
            db.sql("SELECT sku FROM item_import_code WHERE kind=?")
                .param(kind)
                .query(String.class)
                .list());
    var shops = catalog.stores();
    var result = new ArrayList<ImportRow>();
    int ready = 0, skipped = 0, errors = 0;
    for (ImportSheet.RowData row : sheet.subList(1, sheet.size())) {
      Map<String, String> v = new HashMap<>();
      for (int c = 0; c < header.size() && c < row.cells().size(); c++)
        if (!row.cells().get(c).isBlank()) v.put(header.get(c), row.cells().get(c));
      String name = v.getOrDefault("商品名称", ""),
          spec = v.getOrDefault("规格", "标准装"),
          sku = normalized(v.getOrDefault("货号", "")),
          photo = v.getOrDefault("商品图片", "");
      String natural = normalized(name) + "\t" + normalized(spec);
      if (existing.contains(natural) || (!sku.isEmpty() && skus.contains(sku))) {
        skipped++;
        result.add(new ImportRow(row.row(), name, spec, sku, photo, "SKIP", "已存在或表内重复", null));
        continue;
      }
      try {
        if (name.isBlank()) throw MallException.bad("请填写商品名称");
        if (sku.length() > 100) throw MallException.bad("货号超过 100 个字符");
        boolean sale = kind.equals("SALE");
        int price = number(v.getOrDefault(priceField, ""), priceField, sale),
            stock = number(v.getOrDefault("库存", ""), "库存", false);
        String image = photo;
        if (photo.isBlank()) image = "/media/placeholder.png";
        else if (!photo.startsWith("/media/")) {
          if (!photos.containsKey(photo)) throw MallException.bad("未匹配到图片：" + photo);
          image = photos.get(photo);
          if (!commit && image.isEmpty()) image = "/media/placeholder.png";
        }
        Media.check(image, false);
        if (image.isBlank()
            || !(image.startsWith("/media/uploads/")
                ? java.nio.file.Files.isRegularFile(media.dir.resolve(image.substring(15)))
                : new ClassPathResource("static" + image).exists()))
          throw MallException.bad("图片尚未上传或不存在");
        String listed = v.getOrDefault("是否上架", "否");
        if (!Set.of("是", "否", "上架", "下架", "1", "0").contains(listed))
          throw MallException.bad("是否上架请填是或否");
        String method =
            switch (v.getOrDefault("领取方式", "快递到家")) {
              case "快递到家" -> "SHIP";
              case "到店自提" -> "PICKUP";
              case "到店体验" -> "SERVICE";
              default -> throw MallException.bad("领取方式无效");
            };
        var ids = new LinkedHashSet<String>();
        for (String shop : v.getOrDefault("适用门店", "").split("[|｜]")) {
          String key = shop.strip();
          if (key.isEmpty()) continue;
          var matches =
              shops.stream()
                  .filter(
                      s ->
                          s.id().equals(key)
                              || s.name().equals(key)
                              || (s.city() + "/" + s.name()).equals(key))
                  .toList();
          if (matches.size() != 1) throw MallException.bad("门店不存在或重名，请填写城市/门店名：" + key);
          ids.add(matches.getFirst().id());
        }
        String merchantId = null;
        if (v.containsKey("发货商家账号"))
          merchantId =
              db.sql(
                      "SELECT m.id FROM mall_merchant m JOIN mall_staff s ON s.id=m.id WHERE"
                          + " s.login=?")
                  .param(v.get("发货商家账号"))
                  .query(String.class)
                  .optional()
                  .orElseThrow(() -> MallException.bad("发货商家账号不存在"));
        var item =
            new ItemForm(
                kind,
                name,
                spec,
                v.getOrDefault("商品介绍", ""),
                image,
                sale ? price : 0,
                sale ? 0 : price,
                stock,
                method,
                Set.of("是", "上架", "1").contains(listed),
                number(v.getOrDefault("套餐档位", "0"), "套餐档位", false),
                List.copyOf(ids),
                null,
                merchantId,
                new Options(
                    v.getOrDefault("同款款号", ""),
                    number(v.getOrDefault("到店凭证有效天数", "0"), "有效天数", false),
                    v.getOrDefault("注册或备案信息", ""),
                    "",v.getOrDefault("每套装箱清单","")));
        var issues = validator.validate(item);
        if (!issues.isEmpty())
          throw MallException.bad("内容超出字段限制：" + issues.iterator().next().getPropertyPath());
        catalog.validateItem(item);
        ready++;
        existing.add(natural);
        if (!sku.isBlank()) skus.add(sku);
        result.add(
            new ImportRow(
                row.row(), name, spec, sku, photo, "READY", item.listed() ? "上架" : "草稿", item));
      } catch (MallException e) {
        errors++;
        result.add(new ImportRow(row.row(), name, spec, sku, photo, "ERROR", e.getMessage(), null));
      }
    }
    if (commit && errors > 0 && !skipInvalid)
      throw MallException.bad("有 " + errors + " 行需要更正，请重新预览");
    int inserted = 0;
    if (commit)
      for (var row : result)
        if (row.item() != null) {
          String id = catalog.writeItem(null, row.item());
          if (!row.sku().isBlank())
            db.sql("INSERT INTO item_import_code(kind,sku,item_id) VALUES(?,?,?)")
                .params(kind, row.sku(), id)
                .update();
          inserted++;
        }
    return new Result(result, ready, skipped, errors, inserted);
  }

  @PostMapping("/preview")
  Result preview(
      HttpServletRequest req,
      @RequestParam String kind,
      @RequestParam MultipartFile file,
      @RequestParam(defaultValue = "{}") String images)
      throws IOException {
    auth.admin(req);
    return inspect(kind, file, json.readValue(images, new TypeReference<>() {}), false, false);
  }

  @PostMapping("/commit")
  @Transactional(isolation = org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
  public Result commit(
      HttpServletRequest req,
      @RequestParam String kind,
      @RequestParam MultipartFile file,
      @RequestParam(defaultValue = "{}") String images,
      @RequestParam(defaultValue = "false") boolean skipInvalid)
      throws IOException {
    auth.admin(req);
    columns(kind);
    db.sql("INSERT INTO import_guard(kind) VALUES(?) ON DUPLICATE KEY UPDATE kind=kind")
        .param(kind)
        .update();
    db.sql("SELECT kind FROM import_guard WHERE kind=? FOR UPDATE")
        .param(kind)
        .query(String.class)
        .single();
    return inspect(kind, file, json.readValue(images, new TypeReference<>() {}), true, skipInvalid);
  }
}
