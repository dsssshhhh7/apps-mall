package cn.qiaomall;

import static cn.qiaomall.Models.*;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=${MALL_TEST_DB_URL:jdbc:h2:mem:management;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
      "spring.datasource.username=${MALL_TEST_DB_USER:sa}",
      "spring.datasource.password=${MALL_TEST_DB_PASSWORD:}",
      "mall.admin-password=test-operator-password"
    })
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Import(CommerceTest.TimeConfig.class)
@Transactional
class ManagementSettlementTest {
  private static final LocalDate BUSINESS_DAY = LocalDate.of(2026, 12, 7);
  private static final long PAYOUT = Instant.parse("2026-12-08T16:00:00Z").toEpochMilli();

  @Autowired CommerceTest.MutableClock clock;
  @Autowired JdbcClient db;
  @Autowired MockMvc http;
  @Autowired ObjectMapper json;
  @Autowired Auth auth;
  @Autowired Catalog catalog;
  @Autowired Referrals referrals;
  @Autowired Merchants merchants;
  @Autowired Orders orders;
  @Autowired Payments pay;
  @Autowired IncomeDesk desk;
  @Autowired TradingStatements statements;
  @Autowired PointReview review;
  @Autowired DailySettlement settlement;

  Session admin;
  Session reseller;
  Session friend;
  String sku;

  @BeforeEach
  void setup() {
    clock.time.set(Instant.parse("2026-12-07T07:00:00Z").toEpochMilli());
    admin = auth.staffSession(new StaffLogin("admin", "test-operator-password"));
    reseller = auth.memberSession("management-sample-reseller");
    friend = auth.memberSession("management-sample-friend");
    referrals.bind(OperationsTest.as(friend), new Referrals.Link(reseller.user().id()));
    merchants.create(
        OperationsTest.as(admin),
        new Merchants.Account("结算样账发货方", "management-seller", "merchant-password"));
    String merchant =
        auth.staffSession(new StaffLogin("management-seller", "merchant-password")).user().id();
    sku =
        catalog.saveItem(
            null,
            new ItemForm(
                "SALE",
                "销售样账",
                "件",
                "",
                "/media/p0.webp",
                10000000,
                0,
                5,
                "SHIP",
                true,
                0,
                List.of(),
                null,
                merchant));
  }

  private String buy(int units) {
    String id =
        orders.checkout(
            friend.user(),
            new Checkout(
                Auth.id(),
                List.of(new BuyLine(sku, units, 10000000, 0)),
                null,
                "客户",
                "13800000000",
                "测试地址"));
    pay.start(friend.user(), id);
    return id;
  }

  private TradingStatements.ManagementForm form(String id, long basis, Long assessed) {
    return new TradingStatements.ManagementForm(
        id, reseller.user().id(), BUSINESS_DAY, BUSINESS_DAY, assessed, basis, "同一笔管理津贴");
  }

  private void settle() {
    clock.time.set(PAYOUT - 1);
    settlement.postDue();
    assertThat(orders.wallet(reseller.user().id()).incomes()).isEmpty();
    clock.time.set(PAYOUT);
    settlement.postDue();
    settlement.postDue();
  }

  @Test
  void sameManagementAllowanceDoesNotPayThroughBothEntryPoints() throws Exception {
    String order = buy(1);
    var form = form("allowance", 10000000L, null);
    var approval =
        new IncomeDesk.Approval(
            "copy-before-specialized",
            reseller.user().id(),
            "MANAGEMENT",
            5000,
            BUSINESS_DAY,
            "同一笔管理津贴",
            List.of(order));
    http.perform(
            post("/api/admin/statements/management")
                .header("Authorization", "Bearer " + admin.token())
                .contentType("application/json")
                .content(json.writeValueAsBytes(form)))
        .andExpect(status().isOk());
    http.perform(
            post("/api/admin/settlements/approve")
                .header("Authorization", "Bearer " + admin.token())
                .contentType("application/json")
                .content(json.writeValueAsBytes(approval)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("「管理津贴」")));
    // On upgrade, a second unpaid copy can already be in the historical queue.
    desk.queue(
        approval.requestKey(),
        approval.memberId(),
        approval.kind(),
        approval.points(),
        PAYOUT,
        approval.reason(),
        "历史操作员");
    db.sql("INSERT INTO income_basis VALUES(?,?,?)")
        .params(approval.requestKey(), order, 10000000)
        .update();
    settle();
    var wallet = orders.wallet(approval.memberId());
    assertThat(wallet.balance()).isEqualTo(5000);
    assertThat(wallet.incomes()).singleElement().extracting(Income::gross).isEqualTo(5000L);
    assertThat(desk.report(OperationsTest.as(admin)).approvals())
        .anyMatch(
            x -> x.id().equals(approval.requestKey()) && !x.posted() && x.hold().contains("其他记录"));
  }

  @Test
  void recalculatesTheClosedBusinessPeriodAtMidnightWithoutUpdatingPostedLedger() {
    var reviewer = OperationsTest.as(admin);
    String first = buy(1);
    var form = form("changing-tier", 1000000L, null);
    assertThat(statements.preview(reviewer, form).points()).isEqualTo(500);
    statements.management(reviewer, form);
    clock.time.addAndGet(Duration.ofHours(1).toMillis());
    String later = buy(2);
    assertThat(statements.preview(reviewer, form).points()).isEqualTo(900);
    settle();
    var wallet = orders.wallet(reseller.user().id());
    assertThat(wallet.balance()).isEqualTo(900);
    assertThat(wallet.incomes())
        .singleElement()
        .satisfies(
            i -> {
              assertThat(i.dueAt()).isEqualTo(PAYOUT);
              assertThat(i.referenceId()).isEqualTo("a:m:changing-tier");
            });
    assertThat(statements.report(reviewer, 0).management())
        .singleElement()
        .satisfies(
            m -> {
              assertThat(m.netFen()).isEqualTo(30000000L);
              assertThat(m.rate()).isEqualTo(9);
              assertThat(m.points()).isEqualTo(900);
              assertThat(m.state()).isEqualTo("POSTED");
            });
    assertThat(
            db.sql("SELECT order_id FROM income_basis WHERE approval_id='m:changing-tier'")
                .query(String.class)
                .set())
        .containsExactlyInAnyOrder(first, later);
  }

  @Test
  void respectsAnExplicitAssessmentAndCorrectsOnlyThroughASecondAccount() {
    buy(1);
    MockHttpServletRequest finance = OperationsTest.as(admin);
    statements.management(finance, form("fixed-assessment", 1000000L, 10000000L));
    clock.time.addAndGet(Duration.ofHours(1).toMillis());
    buy(2);
    settle();
    String recipient = reseller.user().id(), reference = "a:m:fixed-assessment";
    assertThat(orders.wallet(recipient).balance()).isEqualTo(500);
    review.propose(finance, new PointReview.Proposal(recipient, reference, "收益重复登记"));
    String correction =
        review.list(finance).stream()
            .filter(row -> row.referenceId().equals(reference))
            .findFirst()
            .orElseThrow()
            .id();
    assertThatThrownBy(() -> review.decide(finance, correction, new PointReview.Decision(true)))
        .hasMessageContaining("另一位");
    review.account(
        finance, new Merchants.Account("复核财务", "management-reviewer", "reviewer-password"));
    var second =
        OperationsTest.as(
            auth.staffSession(new StaffLogin("management-reviewer", "reviewer-password")));
    review.decide(second, correction, new PointReview.Decision(true));
    review.decide(second, correction, new PointReview.Decision(true));
    var wallet = orders.wallet(recipient);
    assertThat(wallet.balance()).isZero();
    assertThat(wallet.incomes()).singleElement().extracting(Income::gross).isEqualTo(500L);
    assertThat(wallet.entries())
        .extracting(Entry::changePoints)
        .containsExactlyInAnyOrder(500L, -500L);
  }
}
