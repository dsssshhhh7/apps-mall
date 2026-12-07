package cn.qiaomall;

import static cn.qiaomall.Models.*;
import static org.assertj.core.api.Assertions.*;

import java.io.*;
import java.time.*;
import java.util.*;
import org.apache.poi.ss.usermodel.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.*;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=${MALL_TEST_DB_URL:jdbc:h2:mem:ops;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
      "spring.datasource.username=${MALL_TEST_DB_USER:sa}",
      "spring.datasource.password=${MALL_TEST_DB_PASSWORD:}",
      "mall.admin-password=test-operator-password"
    })
@ActiveProfiles("local")
@Import(CommerceTest.TimeConfig.class)
@Transactional
class OperationsTest {
  @Autowired PointReview review;
  @Autowired Rules rules;
  @Autowired Referrals referrals;
  @Autowired Auth auth;
  @Autowired Merchants merchants;
  @Autowired Orders orders;
  @Autowired Payments pay;
  @Autowired Catalog catalog;
  @Autowired ProductImport importer;
  @Autowired CommerceTest.MutableClock clock;
  @Autowired JdbcClient db;
  @Autowired DailySettlement settlement;
  @Autowired IncomeDesk desk;
  MockHttpServletRequest admin;
  Identity user;

  static MockHttpServletRequest as(Session s) {
    var req = new MockHttpServletRequest();
    req.addHeader("Authorization", "Bearer " + s.token());
    return req;
  }

  @BeforeEach
  void setup() {
    clock.time.set(Instant.parse("2026-12-07T07:00:00Z").toEpochMilli());
    admin = as(auth.staffSession(new StaffLogin("admin", "test-operator-password")));
    user = auth.memberSession("ops-user").user();
  }

  Checkout buy(List<BuyLine> lines) {
    return new Checkout(Auth.id(), lines, null, "客户", "13800000000", "测试收货地址");
  }

  Map.Entry<String, MockHttpServletRequest> merchant(String name) {
    merchants.create(admin, new Merchants.Account(name, name, "merchant-password"));
    var s = auth.staffSession(new StaffLogin(name, "merchant-password"));
    assertThat(s.user().role()).isEqualTo("MERCHANT");
    return Map.entry(s.user().id(), as(s));
  }

  @Test
  void aSecondFinanceAccountCanReverseOneManualCreditOnce() {
    review.account(admin, new Merchants.Account("财务一", "finance-test", "finance-password"));
    var finance = as(auth.staffSession(new StaffLogin("finance-test", "finance-password")));
    var ops = auth.user(admin);
    orders.grant(user.id(), new PointGrant(18, "期初核对", "manual-one"), ops);
    review.propose(admin, new PointReview.Proposal(user.id(), "grant:manual-one", "重复登记"));
    String id = review.list(finance).getFirst().id();
    assertThatThrownBy(() -> review.decide(admin, id, new PointReview.Decision(true)))
        .hasMessageContaining("另一位");
    review.decide(finance, id, new PointReview.Decision(true));
    review.decide(finance, id, new PointReview.Decision(true));
    assertThat(orders.wallet(user.id()).balance()).isZero();
    assertThat(review.list(finance).getFirst().state()).isEqualTo("APPROVED");
    assertThatThrownBy(() -> auth.admin(finance)).isInstanceOf(MallException.class);
  }

  @Test
  void referralAndEditedTierAffectOnlySubsequentPurchases() {
    var friend = auth.memberSession("friend");
    var me = auth.memberSession("ops-user");
    var milk = catalog.items("SALE", true, "牦牛奶").getFirst();
    String own = orders.checkout(me.user(), buy(List.of(new BuyLine(milk.id(), 1, 99800, 0))));
    pay.start(me.user(), own);
    referrals.bind(as(friend), new Referrals.Link(me.user().id()));
    String before =
        orders.checkout(friend.user(), buy(List.of(new BuyLine(milk.id(), 2, 99800, 0))));
    pay.start(friend.user(), before);
    rules.edit(admin, 998, new Rules.Edit(3, 1));
    rules.publish(admin, 998, new Rules.Publish(LocalDate.of(2026, 12, 7)));
    String later =
        orders.checkout(friend.user(), buy(List.of(new BuyLine(milk.id(), 1, 99800, 0))));
    pay.start(friend.user(), later);
    clock.time.set(orders.detail(friend.user(), before).order().eligibleAt());
    assertThat(orders.wallet(friend.user().id()).capPoints()).isEqualTo(9980 + 2994);
    assertThat(referrals.overview(as(me)).sales().units()).isEqualTo(3);
    assertThat(referrals.overview(as(me)).sales().referredFen()).isEqualTo(299400);
    assertThatThrownBy(() -> referrals.bind(as(me), new Referrals.Link(friend.user().id())))
        .hasMessageContaining("循环");
  }

  @Test
  void partialRefundUsesRemainingUnitsForPayoutAndDoesNotDoubleReturnStock() {
    var milk = catalog.items("SALE", true, "牦牛奶").getFirst();
    String id = orders.checkout(user, buy(List.of(new BuyLine(milk.id(), 3, 99800, 0))));
    pay.start(user, id);
    var request = new RefundForm("one", List.of(new RefundLine(milk.id(), 1)));
    assertThat(orders.requestRefund(user, id, request)).isTrue();
    var transfer = orders.beginRefund(id);
    assertThat(transfer.amountFen()).isEqualTo(99800);
    assertThat(transfer.totalFen()).isEqualTo(299400);
    orders.refunded(id, 99800, transfer.refundNo());
    orders.refunded(id, 99800, transfer.refundNo());
    assertThat(orders.requestRefund(user, id, request)).isFalse();
    assertThat(orders.detail(user, id).order().status()).isEqualTo("PAID");
    assertThat(catalog.item(milk.id(), false).stock()).isEqualTo(milk.stock() - 2);
    clock.time.set(orders.detail(user, id).order().eligibleAt());
    settlement.postDue();
    assertThat(orders.wallet(user.id()).capPoints()).isEqualTo(9980);
    assertThat(desk.report(admin).days().getFirst().turnoverFen()).isEqualTo(199600);
  }

  @Test
  void merchantsOnlyShipTheirOwnSnapshotAndCustomerSeesBothTrackingNumbers() {
    var a = merchant("甲商家");
    var b = merchant("乙商家");
    var third = merchant("丙商家");
    var lines = new ArrayList<BuyLine>();
    for (var m : List.of(a, b)) {
      var id =
          catalog.saveItem(
              null,
              new ItemForm(
                  "SALE",
                  m.getKey(),
                  "一份",
                  "",
                  "/media/p0.webp",
                  100,
                  0,
                  3,
                  "SHIP",
                  true,
                  0,
                  List.of(),
                  null,
                  m.getKey()));
      lines.add(new BuyLine(id, 1, 100, 0));
    }
    String id = orders.checkout(user, buy(lines));
    assertThat(merchants.list(a.getValue(), "", "", 0)).isEmpty();
    pay.start(user, id);
    assertThat(merchants.detail(a.getValue(), id).lines())
        .extracting(OrderLine::name)
        .containsExactly(a.getKey());
    assertThat(merchants.detail(b.getValue(), id).lines())
        .extracting(OrderLine::name)
        .containsExactly(b.getKey());
    assertThatThrownBy(() -> merchants.detail(third.getValue(), id))
        .isInstanceOf(MallException.class);
    assertThatThrownBy(() -> merchants.ship(third.getValue(), id, new Merchants.Dispatch("无关物流")))
        .isInstanceOf(MallException.class);
    assertThatThrownBy(() -> auth.admin(a.getValue())).isInstanceOf(MallException.class);
    assertThatThrownBy(() -> auth.staff(a.getValue())).isInstanceOf(MallException.class);
    merchants.ship(a.getValue(), id, new Merchants.Dispatch("顺丰 A123"));
    assertThat(orders.detail(user, id).order().status()).isEqualTo("PAID");
    merchants.ship(b.getValue(), id, new Merchants.Dispatch("京东 B123"));
    merchants.ship(a.getValue(), id, new Merchants.Dispatch("顺丰 A123"));
    assertThat(orders.detail(user, id).order().status()).isEqualTo("SHIPPED");
    assertThat(orders.detail(user, id).parcels())
        .extracting(Parcel::tracking)
        .containsExactlyInAnyOrder("顺丰 A123", "京东 B123");
    assertThat(orders.requestRefund(user, id)).isFalse();
  }

  @Test
  void templateAndOneHundredRowsImportOnceWithExplicitHandlingOfInvalidRows() throws Exception {
    var bytes = importer.template(admin, "SALE").getBody();
    byte[] file;
    try (var book = WorkbookFactory.create(new ByteArrayInputStream(bytes));
        var out = new ByteArrayOutputStream()) {
      var sheet = book.getSheetAt(0);
      Map<String, Integer> cols = new HashMap<>();
      for (var c : sheet.getRow(0)) cols.put(c.getStringCellValue(), c.getColumnIndex());
      for (int i = 0; i < 101; i++) {
        var row = sheet.createRow(i + 1);
        row.createCell(cols.get("商品名称")).setCellValue("测试商品" + i);
        row.createCell(cols.get("售价（元）")).setCellValue(12.34);
        row.createCell(cols.get("库存")).setCellValue(i == 100 ? -1 : 5);
      }
      book.write(out);
      file = out.toByteArray();
    }
    var excel = new MockMultipartFile("file", "测试.xlsx", "application/octet-stream", file);
    var preview = importer.preview(admin, "SALE", excel, "{}");
    assertThat(preview.ready()).isEqualTo(100);
    assertThat(preview.errors()).isOne();
    assertThatThrownBy(() -> importer.commit(admin, "SALE", excel, "{}", false))
        .hasMessageContaining("更正");
    var ok = importer.commit(admin, "SALE", excel, "{}", true);
    assertThat(ok.inserted()).isEqualTo(100);
    assertThat(importer.commit(admin, "SALE", excel, "{}", true).skipped()).isEqualTo(100);
    assertThat(catalog.items("SALE", false, "测试商品"))
        .hasSize(100)
        .allMatch(i -> !i.listed() && i.stock() == 5 && i.priceFen() == 1234);
  }

  @Test
  void rollingRefundWindowThenOneMidnightBatchIncludesSharesAndApprovedBenefitsOnce() {
    var milk = catalog.items("SALE", true, "牦牛奶").getFirst();
    var other = auth.memberSession("two-units").user();
    referrals.bind(as(auth.memberSession("ops-user")), new Referrals.Link(other.id()));
    String one = orders.checkout(user, buy(List.of(new BuyLine(milk.id(), 1, 99800, 0))));
    pay.start(user, one);
    String two = orders.checkout(other, buy(List.of(new BuyLine(milk.id(), 2, 99800, 0))));
    pay.start(other, two);
    String refund = orders.checkout(user, buy(List.of(new BuyLine(milk.id(), 1, 99800, 0))));
    pay.start(user, refund);
    desk.approve(
        admin,
        new IncomeDesk.Approval(
            "management-held",
            other.id(),
            "MANAGEMENT",
            12,
            LocalDate.of(2026, 12, 7),
            "待发订单依据",
            List.of(refund)));
    orders.ship(auth.user(admin), refund, "测试 001");
    orders.requestRefund(user, refund);
    desk.approve(
        admin,
        new IncomeDesk.Approval(
            "management-1",
            other.id(),
            "MANAGEMENT",
            18,
            LocalDate.of(2026, 12, 7),
            "已核对的推荐销售",
            List.of(one)));
    long due = orders.detail(user, one).order().eligibleAt();
    clock.time.set(due - 1);
    settlement.postDue();
    assertThat(orders.wallet(user.id()).incomes()).isEmpty();
    assertThat(orders.wallet(other.id()).balance()).isZero();
    clock.time.set(due);
    settlement.postDue();
    settlement.postDue();
    // 2,994 yuan => 1,197 whole pool points. This tier shares 478 points by unit weight.
    assertThat(orders.wallet(user.id()).totals().distributed()).isEqualTo(159);
    assertThat(orders.wallet(other.id()).totals().distributed()).isEqualTo(319);
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(47);
    assertThat(orders.wallet(other.id()).balance()).isEqualTo(95 + 18);
    assertThat(orders.wallet(other.id()).incomes()).hasSize(2);
    assertThat(desk.report(admin).days().getFirst().turnoverFen()).isEqualTo(299400);
    assertThat(desk.report(admin).approvals())
        .anyMatch(a -> a.id().equals("management-held") && a.hold() != null && !a.posted());
    pay.submitRefund(refund);
    assertThat(orders.wallet(user.id()).capPoints()).isEqualTo(4990);
  }
}
