package cn.qiaomall;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.io.IOException;
import java.time.Clock;
import java.util.*;
import org.springframework.http.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api")
class LegacyMembers {
  final Auth auth;
  final Orders orders;
  final JdbcClient db;
  final Clock clock;

  LegacyMembers(Auth auth, Orders orders, JdbcClient db, Clock clock) {
    this.auth = auth;
    this.orders = orders;
    this.db = db;
    this.clock = clock;
  }

  record ImportRow(
      int row, String number, String name, long points, String status, String message) {}

  record Code(String number, String code) {}

  record Result(
      List<ImportRow> rows, int ready, int skipped, int errors, int inserted, List<Code> codes) {}

  record Claim(@NotBlank @Size(max = 60) String number, @NotBlank @Size(max = 64) String code) {}

  record Previous(
      String legacyNo,
      String name,
      long openingPoints,
      String memberId,
      String phoneTail,
      long importedAt) {}

  @GetMapping("/admin/legacy-members")
  List<Previous> history(
      HttpServletRequest r,
      @RequestParam(defaultValue = "") String q,
      @RequestParam(defaultValue = "0") int page) {
    auth.finance(r);
    return db.sql(
            "SELECT legacy_no,name,opening_points,member_id,phone_tail,imported_at FROM"
                + " legacy_member WHERE legacy_no LIKE ? OR name LIKE ? OR phone_tail=? ORDER BY"
                + " imported_at DESC,legacy_no LIMIT 30 OFFSET ?")
        .params("%" + q + "%", "%" + q + "%", q, Math.clamp((long) page, 0, 100000) * 30)
        .query(Previous.class)
        .list();
  }

  @PostMapping("/admin/legacy-members/preview")
  Result preview(HttpServletRequest r, @RequestParam MultipartFile file) throws IOException {
    return inspect(file, auth.finance(r), false);
  }

  @PostMapping("/admin/legacy-members/import")
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public Result store(HttpServletRequest r, @RequestParam MultipartFile file) throws IOException {
    var actor = auth.finance(r);
    db.sql("INSERT INTO import_guard(kind) VALUES('MEMBER') ON DUPLICATE KEY UPDATE kind=kind")
        .update();
    db.sql("SELECT kind FROM import_guard WHERE kind='MEMBER' FOR UPDATE")
        .query(String.class)
        .single();
    return inspect(file, actor, true);
  }

  private Result inspect(MultipartFile file, Models.Identity actor, boolean commit)
      throws IOException {
    var sheet = ImportSheet.read(file, "会员");
    var header = sheet.getFirst().cells();
    for (String key : List.of("原会员编号", "姓名", "核定可兑换积分"))
      if (!header.contains(key)) throw MallException.bad("缺少表头：" + key);
    var nums = new HashSet<String>();
    var openIds = new HashSet<String>();
    var rows = new ArrayList<ImportRow>();
    var codes = new ArrayList<Code>();
    int ready = 0, skipped = 0, errors = 0;
    for (var row : sheet.subList(1, sheet.size())) {
      Map<String, String> v = new HashMap<>();
      for (int i = 0; i < Math.min(header.size(), row.cells().size()); i++)
        v.put(header.get(i), row.cells().get(i));
      String no = v.getOrDefault("原会员编号", ""),
          name = v.getOrDefault("姓名", ""),
          openid = v.getOrDefault("同一小程序openid", ""),
          tail = v.getOrDefault("手机尾号", ""),
          msg = "";
      long balance = 0;
      String status = "READY";
      try {
        if (!no.matches("[\\p{L}\\p{N}_-]{1,60}") || name.isBlank() || name.length() > 80)
          throw MallException.bad("请填写原会员编号和姓名");
        if (!tail.isEmpty() && !tail.matches("[0-9]{4}")) throw MallException.bad("手机尾号应为 4 位数字");
        if (!openid.isEmpty() && !openid.matches("[A-Za-z0-9_-]{1,128}"))
          throw MallException.bad("openid 格式有误");
        try {
          balance = new java.math.BigDecimal(v.getOrDefault("核定可兑换积分", "")).longValueExact();
        } catch (ArithmeticException | NumberFormatException e) {
          throw MallException.bad("期初积分须填非负整数");
        }
        if (balance < 0 || balance > 9007199254740991L) throw MallException.bad("期初积分超出支持范围");
        if (!nums.add(no)
            || db.sql("SELECT COUNT(*) FROM legacy_member WHERE legacy_no=?")
                    .param(no)
                    .query(Integer.class)
                    .single()
                > 0) {
          status = "SKIP";
          msg = "原编号已导入或表内重复";
          skipped++;
        } else {
          if (!openid.isEmpty()
              && (!openIds.add(openid)
                  || db.sql(
                              "SELECT COUNT(*) FROM mall_member m JOIN legacy_member l ON"
                                  + " l.member_id=m.id WHERE m.open_id=?")
                          .param(openid)
                          .query(Integer.class)
                          .single()
                      > 0)) throw MallException.bad("该微信身份已关联其他原会员编号");
          ready++;
          msg = openid.isEmpty() ? "凭一次性认领码接入" : "按已核实的微信身份接入";
          if (commit) {
            String member = openid.isEmpty() ? null : auth.memberForOpenId(openid, name).id(),
                code = member == null ? Auth.id() : null;
            db.sql(
                    "INSERT INTO"
                        + " legacy_member(legacy_no,name,phone_tail,opening_points,member_id,activation_hash,imported_at,claimed_at,actor)"
                        + " VALUES(?,?,?,?,?,?,?,?,?)")
                .params(
                    no,
                    name,
                    tail,
                    balance,
                    member,
                    code == null ? null : Auth.digest(code),
                    clock.millis(),
                    member == null ? null : clock.millis(),
                    actor.name())
                .update();
            if (member != null && balance > 0) {
              orders.lockMember(member);
              orders.points(member, balance, "经核对的历史期初积分", "opening:" + Auth.digest(no));
            }
            if (code != null) codes.add(new Code(no, code));
          }
        }
      } catch (MallException e) {
        if (commit) throw MallException.bad("第 " + row.row() + " 行：" + e.getMessage());
        status = "ERROR";
        msg = e.getMessage();
        errors++;
      }
      rows.add(new ImportRow(row.row(), no, name, balance, status, msg));
    }
    return new Result(rows, ready, skipped, errors, commit ? ready : 0, codes);
  }

  @PostMapping("/admin/legacy-members/{no}/new-code")
  @Transactional
  public Code newCode(HttpServletRequest r, @PathVariable String no) {
    auth.finance(r);
    String next = Auth.id();
    if (db.sql("UPDATE legacy_member SET activation_hash=? WHERE legacy_no=? AND member_id IS NULL")
            .params(Auth.digest(next), no)
            .update()
        != 1) throw MallException.bad("该会员已认领或编号不存在");
    return new Code(no, next);
  }

  @GetMapping("/me/legacy-member")
  Map<String, String> mine(HttpServletRequest r) {
    String member = auth.member(r).id();
    return Map.of(
        "number",
        db.sql("SELECT legacy_no FROM legacy_member WHERE member_id=?")
            .param(member)
            .query(String.class)
            .optional()
            .orElse(""));
  }

  @PostMapping("/me/legacy-member")
  @Transactional(isolation = Isolation.READ_COMMITTED)
  public void claim(HttpServletRequest r, @Valid @RequestBody Claim f) {
    String member = auth.member(r).id();
    orders.lockMember(member);
    var linked =
        db.sql("SELECT legacy_no FROM legacy_member WHERE member_id=?")
            .param(member)
            .query(String.class)
            .optional();
    if (linked.isPresent()) {
      if (linked.get().equals(f.number())) return;
      throw MallException.bad("当前账户已关联原会员");
    }
    var balance =
        db.sql(
                "SELECT opening_points FROM legacy_member WHERE legacy_no=? AND activation_hash=?"
                    + " AND member_id IS NULL FOR UPDATE")
            .params(f.number().trim(), Auth.digest(f.code().strip()))
            .query(Long.class)
            .optional()
            .orElseThrow(() -> MallException.bad("编号或认领码无效"));
    db.sql(
            "UPDATE legacy_member SET member_id=?,claimed_at=?,activation_hash=NULL WHERE"
                + " legacy_no=?")
        .params(member, clock.millis(), f.number().trim())
        .update();
    if (balance > 0)
      orders.points(member, balance, "经核对的历史期初积分", "opening:" + Auth.digest(f.number().trim()));
  }
}
