package cn.qiaomall;

import static cn.qiaomall.Models.*;
import static org.assertj.core.api.Assertions.*;

import java.time.*;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=${MALL_TEST_DB_URL:jdbc:h2:mem:review_sales;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
      "spring.datasource.username=${MALL_TEST_DB_USER:sa}",
      "spring.datasource.password=${MALL_TEST_DB_PASSWORD:}",
      "mall.admin-password=test-operator-password"
    })
@ActiveProfiles("local")
@Import(CommerceTest.TimeConfig.class)
@Transactional
class SalesSettlementReviewTest {
  @Autowired SalesCommissions sales;
  @Autowired IncomeDesk desk;
  @Autowired IncomeReview review;
  @Autowired DailySettlement settlement;
  @Autowired Auth auth;
  @Autowired Referrals referrals;
  @Autowired Orders orders;
  @Autowired Payments payments;
  @Autowired Catalog catalog;
  @Autowired Merchants merchants;
  @Autowired JdbcClient db;
  @Autowired CommerceTest.MutableClock clock;

  static final LocalDate DAY = LocalDate.of(2026, 12, 7);
  MockHttpServletRequest finance;
  Item milk;
  String merchant;

  @BeforeEach
  void setUp() {
    clock.time.set(Instant.parse("2026-12-07T07:00:00Z").toEpochMilli());
    finance =
        OperationsTest.as(auth.staffSession(new StaffLogin("admin", "test-operator-password")));
    milk = catalog.items("SALE", true, "牦牛奶").getFirst();
    merchants.create(
        finance, new Merchants.Account("复验商家", "sales-review-ship", "merchant-password"));
    merchant =
        db.sql("SELECT id FROM mall_staff WHERE login='sales-review-ship'")
            .query(String.class)
            .single();
  }

  @Test
  void manualSalesRejectsUnrelatedAndExcessPaymentAndCreditsVerifiedSourceOnce() {
    sales.configure(finance, new SalesCommissions.Setting("CHECKED", "OWN_TIER"));
    var ancestor = auth.memberSession("review-sales-above");
    var receiver = auth.memberSession("review-sales-receiver");
    var unrelated = auth.memberSession("review-sales-unrelated");
    referrals.bind(OperationsTest.as(receiver), new Referrals.Link(ancestor.user().id()));

    String unrelatedOrder = buy(unrelated.user(), milk);
    String source = buy(ancestor.user(), milk);
    String secondSourceOrder = buy(ancestor.user(), milk);
    buy(receiver.user(), milk);
    buy(unrelated.user(), offered("补齐限额的普通商品", 100800, 0));
    long payout = settleCurrentDay();
    assertThat(sales.rows(finance, DAY, 0))
        .filteredOn(row -> row.memberId().equals(receiver.user().id()))
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.awarded()).isEqualTo(40);
              assertThat(row.confirmedPoints()).isNull();
            });
    assertThat(sales.sources(finance, receiver.user().id(), DAY, 0))
        .singleElement()
        .satisfies(row -> assertThat(row.orderId()).isIn(source, secondSourceOrder));
    assertThatThrownBy(
            () -> desk.approve(finance, approval("wrong-relation", receiver, 60, unrelatedOrder)))
        .hasMessageContaining("无有效上下级提成关系");
    assertThatThrownBy(
            () ->
                desk.approve(
                    finance, approval("wrong-amount", receiver, 41, source, secondSourceOrder)))
        .hasMessageContaining("40");
    var correct = approval("verified", receiver, 40, source, secondSourceOrder);
    desk.approve(finance, correct);
    desk.approve(finance, correct);
    assertThatThrownBy(() -> desk.approve(finance, approval("duplicate", receiver, 40, source)))
        .hasMessageContaining("已有销售提成");
    settlement.postDue();
    assertThat(salesCredits(receiver.user())).isEmpty();
    clock.time.set(payout + Duration.ofDays(1).toMillis());
    settlement.postDue();
    settlement.postDue();
    assertThat(salesCredits(receiver.user()))
        .singleElement()
        .extracting(Income::gross)
        .isEqualTo(40L);
    assertThat(sales.rows(finance, DAY, 0))
        .filteredOn(row -> row.memberId().equals(receiver.user().id()))
        .singleElement()
        .satisfies(
            row -> {
              assertThat(row.confirmedPoints()).isEqualTo(40L);
              assertThat(row.posted()).isTrue();
            });
  }

  @Test
  void exhaustedPackageStopsSalesCommissionAndRepurchaseRestoresIt() {
    var receiver = auth.memberSession("review-capped-sales").user();
    var friend = auth.memberSession("review-capped-friend");
    var shopper = auth.memberSession("review-capped-other").user();
    referrals.bind(OperationsTest.as(friend), new Referrals.Link(receiver.id()));
    Item premium = offered("三万档", 2999800, 29998);
    buy(receiver, milk);
    buy(friend.user(), premium);
    buy(shopper, offered("普通购物", 10000000, 0));
    long first = settleCurrentDay();
    assertThat(orders.wallet(receiver.id()).totals().distributed()).isEqualTo(4990);
    assertThat(salesCredits(receiver)).hasSize(1);

    Item small = offered("普通小单", 100000, 0);
    buy(shopper, small);
    long capped = settleCurrentDay();
    assertThat(
            orders.wallet(friend.user().id()).incomes().stream()
                .filter(inc -> inc.kind().equals("POOL") && inc.dueAt() == capped))
        .singleElement()
        .extracting(Income::gross)
        .isEqualTo(400L);
    assertThat(salesCredits(receiver)).hasSize(1);

    buy(receiver, milk);
    buy(shopper, small);
    long resumed = settleCurrentDay();
    assertThat(resumed).isGreaterThan(first);
    assertThat(orders.wallet(receiver.id()).capPoints()).isEqualTo(9980);
    assertThat(salesCredits(receiver)).hasSize(2).anyMatch(inc -> inc.dueAt() == resumed);
  }

  @Test
  void pendingLegacySalesCannotBypassSourceReview() {
    var receiver = auth.memberSession("old-sales-approval").user();
    long due = BusinessDay.settlementAt(clock.millis());
    desk.queue("legacy-unverified", receiver.id(), "SALES", 60, due, "旧核定", "复验员");
    clock.time.set(due);
    settlement.postDue();
    assertThat(salesCredits(receiver)).isEmpty();
    assertThat(desk.report(finance).approvals())
        .anyMatch(
            a -> a.id().equals("legacy-unverified") && !a.posted() && a.hold().contains("缺少当日分红"));
    var manualOverride = new IncomeReview.Form("old-recheck", false, 60L, null, null, "重新补发");
    assertThatThrownBy(() -> review.resolve(finance, "legacy-unverified", manualOverride))
        .hasMessageContaining("先撤销原记录");
  }

  private IncomeDesk.Approval approval(String key, Session receiver, int points, String... orders) {
    return new IncomeDesk.Approval(
        key, receiver.user().id(), "SALES", points, DAY, "复核", List.of(orders));
  }

  private Item offered(String name, int fen, int tier) {
    var id =
        catalog.saveItem(
            null,
            new ItemForm(
                "SALE",
                name,
                "件",
                "",
                "/media/p0.webp",
                fen,
                0,
                10,
                "SHIP",
                true,
                tier,
                List.of(),
                null,
                merchant));
    return catalog.item(id, false);
  }

  private String buy(Identity buyer, Item item) {
    String id =
        orders.checkout(
            buyer,
            new Checkout(
                Auth.id(),
                List.of(new BuyLine(item.id(), 1, item.priceFen(), 0)),
                null,
                "客户",
                "13800000000",
                "复核地址"));
    payments.start(buyer, id);
    return id;
  }

  private long settleCurrentDay() {
    long due = BusinessDay.settlementAt(clock.millis());
    clock.time.set(due);
    settlement.postDue();
    return due;
  }

  private List<Income> salesCredits(Identity member) {
    return orders.wallet(member.id()).incomes().stream()
        .filter(inc -> inc.kind().equals("SALES"))
        .toList();
  }
}
