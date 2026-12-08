package cn.qiaomall;

import static cn.qiaomall.Models.*;
import static org.assertj.core.api.Assertions.*;

import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:commerce;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@ActiveProfiles("local")
class CommerceTest {
  @TestConfiguration
  static class TimeConfig {
    @Bean
    @Primary
    MutableClock businessClock() {
      return new MutableClock();
    }
  }

  static class MutableClock extends Clock {
    final AtomicLong time = new AtomicLong(1796601600000L);

    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    public Clock withZone(ZoneId zone) {
      return this;
    }

    public Instant instant() {
      return Instant.ofEpochMilli(time.get());
    }
  }

  @Autowired Orders orders;
  @Autowired Payments pay;
  @Autowired Auth auth;
  @Autowired Catalog catalog;
  @Autowired JdbcClient db;
  @Autowired MutableClock clock;
  private final Identity admin = new Identity("operator", "运营", "ADMIN", null);
  private Identity sender;
  private Item milk, gift;
  private Identity user;

  @BeforeEach
  void scenario() {
    clock.time.set(Instant.parse("2026-12-07T07:00:00Z").toEpochMilli());
    user = auth.memberSession("test-" + Auth.id()).user();
    sender =
        new Identity(
            db.sql("SELECT id FROM mall_staff WHERE login='demo-merchant'")
                .query(String.class)
                .single(),
            "试用发货商家",
            "MERCHANT",
            null);
    orders.grant(user.id(), new PointGrant(3300, "期初余额", Auth.id()), admin);
    milk = catalog.items("SALE", true, "牦牛奶").getFirst();
    gift = catalog.items("GIFT", true, "双人品鉴").getFirst();
  }

  Checkout buy(String key, Item item, int count, String store) {
    return new Checkout(
        key,
        List.of(new BuyLine(item.id(), count, item.priceFen(), item.points())),
        store,
        "试用",
        "13800000000",
        "测试收货地址");
  }

  @Test
  void eligibilityStartsAtSecondMidnightAndRepurchaseAddsOnlyNewQuota() {
    String order = orders.checkout(user, buy(Auth.id(), milk, 2, null));
    pay.start(user, order);
    OrderRow paid = orders.detail(user, order).order();
    assertThat(paid.refundUntil()).isEqualTo(Instant.parse("2026-12-08T07:00:00Z").toEpochMilli());
    assertThat(paid.eligibleAt()).isEqualTo(Instant.parse("2026-12-08T16:00:00Z").toEpochMilli());
    clock.time.set(paid.eligibleAt() - 1);
    assertThat(orders.wallet(user.id()).capPoints()).isZero();
    clock.time.incrementAndGet();
    assertThat(orders.wallet(user.id()).capPoints()).isEqualTo(9980);
    String again = orders.checkout(user, buy(Auth.id(), milk, 1, null));
    pay.start(user, again);
    assertThat(orders.wallet(user.id()).capPoints()).isEqualTo(9980);
    clock.time.set(orders.detail(user, again).order().eligibleAt());
    assertThat(orders.wallet(user.id()).capPoints()).isEqualTo(14970);
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(3300);
  }

  @Test
  void allPaymentsOnOneShanghaiDaySettleTogetherAfterTheirIndividualRefundWindows() {
    long midnight = Instant.parse("2026-12-06T16:00:00Z").toEpochMilli();
    long next = midnight + Duration.ofDays(1).toMillis();
    long payout = Instant.parse("2026-12-08T16:00:00Z").toEpochMilli();
    assertThat(BusinessDay.settlementAt(midnight)).isEqualTo(payout);
    assertThat(BusinessDay.settlementAt(next - 1)).isEqualTo(payout);
    assertThat(BusinessDay.settlementAt(next)).isEqualTo(payout + Duration.ofDays(1).toMillis());
    clock.time.set(next - 1);
    String before = orders.checkout(user, buy(Auth.id(), milk, 1, null));
    pay.start(user, before);
    String exact = orders.checkout(user, buy(Auth.id(), milk, 1, null));
    pay.start(user, exact);
    orders.ship(sender, before, "快递 01");
    long deadline = orders.detail(user, before).order().refundUntil();
    clock.time.set(deadline - 1);
    assertThat(orders.requestRefund(user, before)).isFalse();
    clock.time.set(deadline);
    assertThatThrownBy(() -> orders.requestRefund(user, exact)).hasMessageContaining("24 小时");
    assertThat(orders.detail(user, exact).order().status()).isEqualTo("PAID");
    assertThat(orders.wallet(user.id()).capPoints()).isZero();
    clock.time.set(payout);
    assertThat(orders.wallet(user.id()).capPoints()).isEqualTo(4990);
    assertThat(orders.requestRefund(user, before)).isFalse();
    pay.submitRefund(before);
    assertThat(orders.detail(user, before).order().status()).isEqualTo("REFUNDED");
  }

  @Test
  void payAndRefundAreIdempotent() {
    int stock = milk.stock();
    String id = orders.checkout(user, buy(Auth.id(), milk, 1, null));
    pay.start(user, id);
    var o = orders.detail(user, id).order();
    orders.paid(id, o.amountFen(), "LOCAL-" + id, o.paidAt(), orders.openId(user.id()));
    orders.requestRefund(user, id);
    pay.submitRefund(id);
    orders.refunded(id, o.amountFen(), id);
    assertThat(catalog.item(milk.id(), false).stock()).isEqualTo(stock);
    clock.time.set(o.eligibleAt());
    assertThat(orders.wallet(user.id()).capPoints()).isZero();
    assertThat(orders.detail(user, id).order().status()).isEqualTo("REFUNDED");
  }

  @Test
  void retryingRedemptionChargesOnceAndOnlyItsStoreMayVerify() throws Exception {
    String store = catalog.storeIds(gift.id()).getFirst();
    Checkout req = buy(Auth.id(), gift, 1, store);
    try (var pool = Executors.newFixedThreadPool(2)) {
      var results =
          pool.invokeAll(
              List.<Callable<String>>of(
                  () -> orders.checkout(user, req), () -> orders.checkout(user, req)));
      assertThat(results.get(0).get()).isEqualTo(results.get(1).get());
      String id = results.getFirst().get();
      assertThat(orders.wallet(user.id()).balance()).isEqualTo(3000);
      var clerk = new Identity("clerk", "店员", "CLERK", store);
      var code = orders.detail(user, id).order().redeemCode();
      assertThat(orders.detail(clerk, id).order().redeemCode()).isNull();
      assertThatThrownBy(
              () -> orders.verify(new Identity("other", "异店", "CLERK", "wrong"), id, code))
          .isInstanceOf(MallException.class);
      assertThatThrownBy(() -> orders.verify(clerk, id, "INVALID"))
          .isInstanceOf(MallException.class);
      orders.verify(clerk, id, code);
      assertThatThrownBy(() -> orders.verify(clerk, id, code)).isInstanceOf(MallException.class);
      assertThatThrownBy(() -> orders.cancel(user, id)).isInstanceOf(MallException.class);
      assertThat(orders.detail(user, id).order().redeemCode()).isNull();
    }
  }

  @Test
  void cancellationRollsBackPointsAndStockExactlyOnce() {
    var id = orders.checkout(user, buy(Auth.id(), gift, 2, catalog.storeIds(gift.id()).getFirst()));
    orders.cancel(user, id);
    orders.cancel(user, id);
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(3300);
    assertThat(catalog.item(gift.id(), true).stock()).isEqualTo(gift.stock());
    assertThatThrownBy(() -> orders.detail(auth.memberSession("other-" + id).user(), id))
        .isInstanceOf(MallException.class);
  }

  @Test
  void insufficientBalanceAndPriceChangeLeaveStockIntact() {
    var poor = auth.memberSession("new-" + Auth.id()).user();
    assertThatThrownBy(
            () ->
                orders.checkout(
                    poor, buy(Auth.id(), gift, 1, catalog.storeIds(gift.id()).getFirst())))
        .isInstanceOf(MallException.class);
    assertThat(catalog.item(gift.id(), true).stock()).isEqualTo(gift.stock());
    var tampered =
        new Checkout(
            Auth.id(), List.of(new BuyLine(milk.id(), 1, 1, 0)), null, "测试", "13800000000", "测试");
    assertThatThrownBy(() -> orders.checkout(user, tampered)).isInstanceOf(MallException.class);
    assertThat(catalog.item(milk.id(), true).stock()).isEqualTo(milk.stock());
  }

  @Test
  void returningShippedGoodsRequiresReviewAndDoesNotReplenishUntilReceived() {
    String id = orders.checkout(user, buy(Auth.id(), milk, 1, null));
    pay.start(user, id);
    orders.ship(sender, id, "试用快递 001");
    assertThat(orders.requestRefund(user, id)).isFalse();
    pay.submitRefund(id);
    assertThat(catalog.item(milk.id(), false).stock()).isEqualTo(milk.stock() - 1);
  }

  @Test
  void expiredOrdersReturnReservedInventory() {
    var order = orders.checkout(user, buy(Auth.id(), milk, 1, null));
    clock.time.addAndGet(Duration.ofMinutes(31).toMillis());
    new PendingOrders(pay, db, clock).releaseExpired();
    assertThat(orders.detail(user, order).order().status()).isEqualTo("CANCELED");
    assertThat(catalog.item(milk.id(), true).stock()).isEqualTo(milk.stock());
  }
}
