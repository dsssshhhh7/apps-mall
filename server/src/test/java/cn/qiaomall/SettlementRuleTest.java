package cn.qiaomall;

import static cn.qiaomall.Models.*;
import static org.assertj.core.api.Assertions.*;

import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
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
class SettlementRuleTest {
  @Autowired Auth auth;
  @Autowired Catalog catalog;
  @Autowired Merchants merchants;
  @Autowired Orders orders;
  @Autowired Payments payments;
  @Autowired DailySettlement settlement;
  @Autowired IncomeDesk desk;
  @Autowired Rules rules;
  @Autowired JdbcClient db;
  @Autowired CommerceTest.MutableClock clock;
  MockHttpServletRequest admin;
  Identity buyer;
  String item;

  @BeforeEach
  void setup() {
    clock.time.set(Instant.parse("2026-12-07T07:00:00Z").toEpochMilli());
    admin = OperationsTest.as(auth.staffSession(new StaffLogin("admin", "test-operator-password")));
    String sellerLogin = "rules-" + Auth.id();
    merchants.create(admin, new Merchants.Account("样账发货商", sellerLogin, "merchant-password"));
    String seller = auth.staffSession(new StaffLogin(sellerLogin, "merchant-password")).user().id();
    buyer = auth.memberSession("rule-buyer-" + Auth.id()).user();
    item =
        catalog.saveItem(
            null,
            new ItemForm(
                "SALE",
                "复核套餐",
                "一件",
                "",
                "/media/p0.webp",
                99800,
                0,
                10,
                "SHIP",
                true,
                998,
                List.of(),
                null,
                seller));
  }

  String purchase() {
    String id =
        orders.checkout(
            buyer,
            new Checkout(
                Auth.id(),
                List.of(new BuyLine(item, 1, 99800, 0)),
                null,
                "试用",
                "13800000000",
                "测试收货地址"));
    payments.start(buyer, id);
    return id;
  }

  long due(String order) {
    return orders.detail(buyer, order).order().eligibleAt();
  }

  @Test
  void firstRateConfiguredTheDayAfterPurchaseKeepsBoth998YuanOrdersInTheirBatches() {
    db.sql("DELETE FROM settlement_policy").update();
    String earlier = purchase();
    assertThat(desk.report(admin).firstUnconfiguredDue()).isEqualTo(due(earlier));
    clock.time.addAndGet(Duration.ofDays(1).toMillis());
    desk.policy(admin, new IncomeDesk.Policy(BigDecimal.ONE));
    String current = purchase();
    assertThat(desk.report(admin).firstUnconfiguredDue()).isNull();
    clock.time.set(due(earlier));
    settlement.postDue();
    settlement.postDue();
    assertThat(desk.report(admin).days())
        .singleElement()
        .extracting(IncomeDesk.Day::turnoverFen)
        .isEqualTo(99800L);
    clock.time.set(due(current));
    settlement.postDue();
    settlement.postDue();
    assertThat(desk.report(admin).days())
        .extracting(IncomeDesk.Day::dueAt)
        .containsExactly(due(current), due(earlier));
    assertThat(desk.report(admin).days())
        .extracting(IncomeDesk.Day::budget)
        .containsExactly(399L, 399L);
    assertThat(
            db.sql("SELECT COUNT(*) FROM settlement_order WHERE order_id IN (?,?)")
                .params(earlier, current)
                .query(Integer.class)
                .single())
        .isEqualTo(2);
  }

  @Test
  void fillingAnAlreadyOverdueGapWaitsForMidnightAndKeepsNewerRatesAndOriginalDates() {
    db.sql("DELETE FROM settlement_policy").update();
    String old = purchase();
    long oldDue = due(old);
    clock.time.addAndGet(Duration.ofDays(1).toMillis());
    String newer = purchase();
    long newerDue = due(newer);
    db.sql("INSERT INTO settlement_policy VALUES(?,2,'之前的版本')").param(newerDue).update();
    clock.time.set(oldDue + Duration.ofHours(12).toMillis());
    desk.policy(admin, new IncomeDesk.Policy(BigDecimal.ONE));
    settlement.postDue();
    assertThat(desk.report(admin).days()).isEmpty();
    clock.time.set(newerDue);
    settlement.postDue();
    settlement.postDue();
    assertThat(desk.report(admin).days())
        .extracting(IncomeDesk.Day::dueAt)
        .containsExactly(newerDue, oldDue);
    assertThat(desk.report(admin).days())
        .extracting(IncomeDesk.Day::budget)
        .containsExactly(798L, 399L);
  }

  @Test
  void draftPoolAndMultiplierAreShownSeparatelyAndPublishAffectsOnlyNewOrders() {
    String original = purchase();
    rules.edit(admin, 998, new Rules.Edit(6, 5));
    var row = rules.list(admin).stream().filter(r -> r.tierYuan() == 998).findFirst().orElseThrow();
    assertThat(row.multiple()).isEqualTo(5);
    assertThat(row.poolLevel()).isEqualTo(1);
    assertThat(row.draft().multiple()).isEqualTo(6);
    assertThat(row.draft().poolLevel()).isEqualTo(5);
    String whileDraft = purchase();
    rules.publish(admin, 998, new Rules.Publish(LocalDate.of(2026, 12, 7)));
    String afterPublish = purchase();
    assertThat(orders.lines(original).getFirst().capPoints()).isEqualTo(4990);
    assertThat(orders.lines(whileDraft).getFirst().capPoints()).isEqualTo(4990);
    assertThat(orders.lines(afterPublish).getFirst().capPoints()).isEqualTo(5988);
    assertThat(
            db.sql("SELECT pool_level FROM order_tier WHERE order_id=?")
                .param(afterPublish)
                .query(Integer.class)
                .single())
        .isEqualTo(5);
  }
}
