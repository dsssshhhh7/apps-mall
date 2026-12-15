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
  @Autowired IncomeReview incomeReview;
  @Autowired Api api;
  @Autowired SalesCommissions sales;
  @Autowired TradingStatements statements;
  @Autowired LegacyMembers legacy;
  @Autowired Reconciliation recon;
  @Autowired ReturnedStock stock;
  @Autowired VoucherExpiry vouchers;
  @Autowired PointReview review;
  @Autowired Rules rules;
  @Autowired Referrals referrals;
  @Autowired Auth auth;
  @Autowired Merchants merchants;
  @Autowired StaffDesk staffDesk;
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
  Identity demoMerchant;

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
    demoMerchant = new Identity(db.sql("SELECT id FROM mall_staff WHERE login='demo-merchant'")
        .query(String.class).single(), "试用发货商家", "MERCHANT", null);
  }

  Checkout buy(List<BuyLine> lines) {
    return new Checkout(Auth.id(), lines, null, "客户", "13800000000", "测试收货地址");
  }

  private void existingManagementApproval(String key, String member, long points, String orderId) {
    var order = db.sql("SELECT * FROM mall_order WHERE id=?").param(orderId).query(OrderRow.class).single();
    desk.queue(key, member, "MANAGEMENT", points, order.eligibleAt(), "历史核定", "财务");
    db.sql("INSERT INTO income_basis VALUES(?,?,?)").params(key, orderId, order.amountFen()).update();
  }

  Map.Entry<String, MockHttpServletRequest> merchant(String name) {
    merchants.create(admin, new Merchants.Account(name, name, "merchant-password"));
    var s = auth.staffSession(new StaffLogin(name, "merchant-password"));
    assertThat(s.user().role()).isEqualTo("MERCHANT");
    return Map.entry(s.user().id(), as(s));
  }

  @Test
  void salesUseRelatedDailyIncomeOnlyAndCarryFractionsAcrossMidnights() {
    var top = auth.memberSession("sales-top");
    var mid = auth.memberSession("sales-mid");
    var bottom = auth.memberSession("sales-bottom");
    referrals.bind(as(mid), new Referrals.Link(top.user().id()));
    referrals.bind(as(bottom), new Referrals.Link(mid.user().id()));
    long slot = BusinessDay.settlementAt(clock.millis());
    var lots =
        List.of(top, mid, bottom).stream()
            .map(s -> new DailySettlement.Lot("order", "item", s.user().id(), 1, 99800, 1, 4990))
            .toList();
    var awards =
        sales.calculate(
            slot,
            lots,
            Map.of(top.user().id(), 100L, mid.user().id(), 200L, bottom.user().id(), 700L));
    assertThat(awards).anyMatch(a -> a.memberId().equals(bottom.user().id()) && a.gross() == 30);
    assertThat(sales.sources(admin, bottom.user().id(), LocalDate.of(2026, 12, 7), 0))
        .extracting(SalesCommissions.Source::basePoints)
        .containsExactly(200L, 100L);
    assertThat(awards).noneMatch(a -> a.memberId().equals(top.user().id()));
    assertThat(SalesCommissions.reach(1, 0)).isEqualTo(new SalesCommissions.Rule(4, 4));
    assertThat(SalesCommissions.reach(2, 0)).isEqualTo(new SalesCommissions.Rule(6, 6));
    assertThat(SalesCommissions.reach(4, 499800)).isEqualTo(new SalesCommissions.Rule(8, 8));
    assertThat(SalesCommissions.reach(5, 1499799)).isEqualTo(new SalesCommissions.Rule(8, 8));
    assertThat(SalesCommissions.reach(5, 1499800)).isEqualTo(new SalesCommissions.Rule(10, 10));
    long day = Duration.ofDays(1).toMillis();
    sales.calculate(slot + day, lots, Map.of(top.user().id(), 9L));
    assertThat(sales.calculate(slot + 2 * day, lots, Map.of(top.user().id(), 1L)))
        .anyMatch(a -> a.memberId().equals(bottom.user().id()) && a.gross() == 1);
  }

  @Test
  void partialRefundHeldIncomeCanBeRecheckedWithoutPayingTheOldAmount() throws Exception{
    var friend=auth.memberSession("recheck-friend");
    referrals.bind(as(friend),new Referrals.Link(user.id()));var milk=catalog.items("SALE",true,"牦牛奶").getFirst();
    String id=orders.checkout(friend.user(),buy(List.of(new BuyLine(milk.id(),2,99800,0))));pay.start(friend.user(),id);
    existingManagementApproval("hold-partial", user.id(), 18, id);
    orders.requestRefund(friend.user(),id,new RefundForm("half",List.of(new RefundLine(milk.id(),1))));pay.submitRefund(id);
    long slot=orders.detail(friend.user(),id).order().eligibleAt();clock.time.set(slot);settlement.postDue();
    assertThat(orders.wallet(user.id()).balance()).isZero();
    var next=new IncomeReview.Form("once",false,9L,null,null,"按剩余一份核定");
    incomeReview.resolve(admin,"hold-partial",next);incomeReview.resolve(admin,"hold-partial",next);
    assertThat(incomeReview.get(admin,"hold-partial").history()).hasSize(1);
    clock.time.addAndGet(Duration.ofDays(1).toMillis());settlement.postDue();settlement.postDue();
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(9);
  }

  @Test
  void onlyTheFulfillingStoreSeesVerifiedQuantitiesAndCanExportThem() throws Exception{
    var gift=catalog.items("GIFT",true,"双人品鉴").getFirst();String sid=catalog.storeIds(gift.id()).getFirst();
    api.newClerk(admin,new ClerkForm("verify-store","核销员","clerk-password",sid));
    var clerk=auth.staffSession(new StaffLogin("verify-store","clerk-password"));
    orders.grant(user.id(),new PointGrant(300,"试用积分","store-review"),auth.user(admin));
    String id=orders.checkout(user,new Checkout(Auth.id(),List.of(new BuyLine(gift.id(),1,0,300)),sid,"","",""));
    var code=orders.detail(user,id).order().redeemCode();orders.verify(clerk.user(),orders.findVoucher(clerk.user(),code),code);
    var day=LocalDate.of(2026,12,7);var report=recon.report(as(clerk),day,day,"",0);
    assertThat(report.totals().points()).isEqualTo(300);assertThat(report.rows().getFirst().orderId()).isEqualTo(id);
    assertThatThrownBy(()->recon.report(as(clerk),day,day,"unrelated",0)).isInstanceOf(MallException.class);
    try(var out=new ByteArrayOutputStream()){recon.export(as(clerk),day,day,"").getBody().writeTo(out);assertThat(out.toString(java.nio.charset.StandardCharsets.UTF_8)).contains(id,"核销员","300");}
  }

  @Test
  void capExhaustionStopsPaymentsUntilAnotherPackageWithNewQuota() {
    var milk = catalog.items("SALE", true, "牦牛奶").getFirst();
    var ordinary =
        catalog.saveItem(
            null,
            new ItemForm(
                "SALE",
                "普通货品",
                "一件",
                "",
                "/media/p0.webp",
                4000000,
                0,
                5,
                "SHIP",
                true,
                0,
                List.of(),
                null,
                demoMerchant.id()));
    String first =
        orders.checkout(
            user,
            buy(
                List.of(
                    new BuyLine(milk.id(), 1, 99800, 0), new BuyLine(ordinary, 1, 4000000, 0))));
    pay.start(user, first);
    clock.time.set(orders.detail(user, first).order().eligibleAt());
    settlement.postDue();
    assertThat(orders.wallet(user.id()).totals().distributed()).isEqualTo(4990);
    String later = orders.checkout(user, buy(List.of(new BuyLine(ordinary, 1, 4000000, 0))));
    pay.start(user, later);
    clock.time.set(orders.detail(user, later).order().eligibleAt());
    settlement.postDue();
    assertThat(orders.wallet(user.id()).totals().distributed()).isEqualTo(4990);
    String second =
        orders.checkout(
            user,
            buy(
                List.of(
                    new BuyLine(milk.id(), 1, 99800, 0), new BuyLine(ordinary, 1, 4000000, 0))));
    pay.start(user, second);
    clock.time.set(orders.detail(user, second).order().eligibleAt());
    settlement.postDue();
    settlement.postDue();
    var wallet = orders.wallet(user.id());
    assertThat(wallet.totals().distributed()).isEqualTo(9980);
    var ref = wallet.incomes().getFirst().referenceId();
    assertThat(recon.mine(as(auth.memberSession("ops-user")), ref, 0).sources())
        .extracting(Reconciliation.Source::orderId)
        .containsExactly(second);
    assertThat(recon.cohort(admin, orders.detail(user, second).order().eligibleAt(), 0))
        .singleElement()
        .extracting(Reconciliation.SettlementOrder::netFen)
        .isEqualTo(4099800);
  }

  @Test
  void managementStoreProfitAndCarUseSeparateBasesAndReleaseTogether() {
    var friend = auth.memberSession("retail-friend");
    var operator = as(auth.memberSession("ops-user"));
    referrals.bind(as(friend), new Referrals.Link(user.id()));
    var shop = catalog.stores().getFirst();
    String item =
        catalog.saveItem(
            null,
            new ItemForm(
                "SALE",
                "销售样账",
                "一件",
                "",
                "/media/p0.webp",
                10000000,
                0,
                3,
                "SHIP",
                true,
                0,
                List.of(),
                null,
                demoMerchant.id()));
    String referred =
        orders.checkout(friend.user(), buy(List.of(new BuyLine(item, 1, 10000000, 0))));
    pay.start(friend.user(), referred);
    String mine = orders.checkout(user, buy(List.of(new BuyLine(item, 1, 10000000, 0))));
    pay.start(user, mine);
    LocalDate d = LocalDate.of(2026, 12, 7);
    var management =
        new TradingStatements.ManagementForm(
            "manager", user.id(), d, d, null, 1000000L, "直接推荐，财务核定");
    var calc = statements.preview(admin, management);
    assertThat(calc.netFen()).isEqualTo(10000000L);
    assertThat(calc.rankName()).isEqualTo("主管");
    assertThat(calc.amountFen()).isEqualTo(50000L);
    statements.management(admin, management);
    statements.management(admin, management);
    var form =
        new TradingStatements.StoreForm(
            "shop",
            shop.id(),
            user.id(),
            friend.user().id(),
            d,
            d,
            1000000L,
            100000L,
            40000L,
            100000L,
            true,
            "本期收入与实际成本");
    var amounts = statements.previewStore(admin, form);
    assertThat(amounts.companyCapitalFen()).isEqualTo(510000L);
    assertThat(amounts.partnerCapitalFen()).isEqualTo(490000L);
    assertThat(amounts.companyFen()).isEqualTo(18000L);
    assertThat(amounts.partnerFen()).isEqualTo(42000L);
    assertThat(amounts.allowanceFen()).isEqualTo(10000L);
    statements.store(admin, form);
    statements.store(admin, form);
    statements.vehicle(
        admin, new TradingStatements.VehicleForm("car", user.id(), d, "全额汽车", "已核准的实物福利"));
    assertThat(statements.member(operator, 0).vehicles()).isEmpty();
    assertThatThrownBy(() -> statements.deliver(admin, "car")).hasMessageContaining("尚未到");
    clock.time.set(calc.dueAt());
    settlement.postDue();
    settlement.postDue();
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(500 + 420);
    assertThat(orders.wallet(friend.user().id()).balance()).isEqualTo(100);
    assertThat(statements.member(as(friend), 0).stores().getFirst().partnerFen()).isZero();
    assertThat(statements.member(operator, 0).stores().getFirst().allowanceFen()).isZero();
    statements.deliver(admin, "car");
    assertThat(statements.member(operator, 0).vehicles().getFirst().deliveredAt())
        .isEqualTo(calc.dueAt());
  }

  @Test
  void verifiedLegacyBalancesCanBeClaimedOnceAndAreScopedToTheCorrectMember() throws Exception {
    String csv =
        "原会员编号,姓名,核定可兑换积分,同一小程序openid,手机尾号\nL001,原会员甲,150,verified-open,1288\nL002,原会员乙,220,,";
    var file =
        new MockMultipartFile(
            "file", "会员.csv", "text/csv", csv.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    assertThat(legacy.preview(admin, file).ready()).isEqualTo(2);
    var saved = legacy.store(admin, file);
    assertThat(saved.inserted()).isEqualTo(2);
    assertThat(legacy.store(admin, file).skipped()).isEqualTo(2);
    var known = auth.memberSession("verified-open");
    assertThat(orders.wallet(known.user().id()).balance()).isEqualTo(150);
    var pending = auth.memberSession("ops-user");
    var claim = new LegacyMembers.Claim("L002", saved.codes().getFirst().code());
    legacy.claim(as(pending), claim);
    legacy.claim(as(pending), claim);
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(220);
    assertThatThrownBy(() -> legacy.claim(as(auth.memberSession("stranger")), claim))
        .hasMessageContaining("无效");
    var source = recon.mine(as(pending), "opening:" + Auth.digest("L002"), 0);
    assertThat(source.sources().getFirst().detail()).isEqualTo("L002");
  }

  @Test
  void variantsRemainDistinctAndExpiredVouchersReturnPointsAndStockOnce() {
    var shop = catalog.stores().getFirst();
    var opts = new Options("style-test", 1, "备案示例", "/media/p0.webp");
    var a =
        catalog.saveItem(
            null,
            new ItemForm(
                "GIFT",
                "同款试用",
                "小份",
                "",
                "/media/p0.webp",
                0,
                200,
                2,
                "PICKUP",
                true,
                0,
                List.of(shop.id()),
                null,
                null,
                opts));
    var b =
        catalog.saveItem(
            null,
            new ItemForm(
                "GIFT",
                "同款试用",
                "大份",
                "",
                "/media/p1.webp",
                0,
                300,
                2,
                "PICKUP",
                true,
                0,
                List.of(shop.id()),
                null,
                null,
                opts));
    assertThat(catalog.listed("GIFT", "同款试用")).hasSize(1);
    assertThat(catalog.variants(catalog.item(a, true), opts))
        .extracting(Catalog.Variant::id)
        .containsExactly(a, b);
    orders.grant(user.id(), new PointGrant(300, "期初", "voucher-opening"), auth.user(admin));
    var order =
        orders.checkout(
            user,
            new Checkout(Auth.id(), List.of(new BuyLine(b, 1, 0, 300)), shop.id(), "", "", ""));
    var detail = orders.detail(user, order);
    var clerk = new Identity("clerk", "店员", "CLERK", shop.id());
    assertThat(orders.findVoucher(clerk, detail.order().redeemCode())).isEqualTo(order);
    assertThatThrownBy(
            () ->
                orders.findVoucher(
                    new Identity("other", "异店", "CLERK", "wrong"), detail.order().redeemCode()))
        .hasMessageContaining("本店");
    clock.time.set(detail.voucherExpiresAt());
    assertThat(orders.detail(user, order).order().redeemCode()).isNull();
    assertThatThrownBy(() -> orders.verify(clerk, order, detail.order().redeemCode()))
        .hasMessageContaining("到期");
    vouchers.release();
    vouchers.release();
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(300);
    assertThat(catalog.item(b, false).stock()).isEqualTo(2);
  }

  @Test
  void partnerManagesOnlyOwnClerksAndLosesNoStoreIsolation() {
    var stores = catalog.stores();
    String sid = stores.getFirst().id(), other = stores.getLast().id();
    db.sql("INSERT INTO member_account VALUES(?,?,?)").params(user.id(),"partnerMember",auth.hashPassword("member-test")).update();
    var form = new StaffDesk.Partner(new ClerkForm("localPartner","合伙人","partner-pass",sid),"partnerMember");
    staffDesk.createPartner(admin,form);
    var partner = as(auth.staffSession(new StaffLogin("localPartner","partner-pass")));
    assertThat(auth.user(partner).role()).isEqualTo("PARTNER");
    assertThat(staffDesk.storeStats(partner).name()).isEqualTo(stores.getFirst().name());
    assertThatThrownBy(()->api.newClerk(partner,new ClerkForm("cross","跨店","clerk-password",other))).isInstanceOf(MallException.class);
    api.newClerk(partner,new ClerkForm("localClerk","本店","clerk-password",sid));
    var clerk=as(auth.staffSession(new StaffLogin("localClerk","clerk-password")));
    assertThatThrownBy(()->staffDesk.earnings(clerk,0)).isInstanceOf(MallException.class);
    assertThatThrownBy(()->recon.report(partner,LocalDate.now(),LocalDate.now(),other,0)).isInstanceOf(MallException.class);
    assertThatThrownBy(()->staffDesk.access(partner,auth.user(partner).id(),new StaffDesk.Access(true))).isInstanceOf(MallException.class);
    staffDesk.access(partner,auth.user(clerk).id(),new StaffDesk.Access(true));
    assertThatThrownBy(()->auth.user(clerk)).isInstanceOf(MallException.class);
    assertThatThrownBy(()->auth.staffSession(new StaffLogin("localClerk","clerk-password"))).isInstanceOf(MallException.class);
  }

  @Test
  void merchantStockAndPhysicalReturnsRequireCorrectSeller() {
    var milk=catalog.items("SALE",true,"牦牛奶").getFirst();
    var own=as(auth.session(demoMerchant));
    var outside=merchant("other-desk").getValue();
    var adjust=new Merchants.Change(milk.stock(),4);
    assertThatThrownBy(()->merchants.change(outside,milk.id(),adjust)).isInstanceOf(MallException.class);
    merchants.change(own,milk.id(),adjust);
    assertThatThrownBy(()->merchants.change(own,milk.id(),adjust)).isInstanceOf(MallException.class);
    assertThat(merchants.stats(own).low()).isPositive();
    String id=orders.checkout(user,buy(List.of(new BuyLine(milk.id(),1,99800,0))));
    pay.start(user,id);
    orders.ship(demoMerchant,id,"试用物流");
    orders.requestRefund(user,id);
    pay.submitRefund(id);
    var receipt=new ReturnedStock.Receive("received",milk.id(),1);
    assertThatThrownBy(()->stock.receive(outside,id,receipt)).isInstanceOf(MallException.class);
    assertThat(merchants.returns(outside,0)).isEmpty();
    merchants.tracking(own,id,milk.id(),new Merchants.Dispatch("退货单号"));
    stock.receive(own,id,receipt);
    stock.receive(own,id,receipt);
    assertThat(catalog.item(milk.id(),false).stock()).isEqualTo(4);
    assertThat(merchants.returns(own,0).getFirst().received()).isEqualTo(1);
  }

  @Test
  void returnedParcelIsRestockedOnlyAfterPhysicalReceipt() {
    var milk = catalog.items("SALE", true, "牦牛奶").getFirst();
    String id = orders.checkout(user, buy(List.of(new BuyLine(milk.id(), 2, 99800, 0))));
    pay.start(user, id);
    orders.ship(demoMerchant, id, "物流");
    orders.requestRefund(user, id);
    pay.submitRefund(id);
    assertThat(stock.list(admin, id).lines().getFirst().units()).isEqualTo(2);
    assertThat(catalog.item(milk.id(), false).stock()).isEqualTo(milk.stock() - 2);
    var received = new ReturnedStock.Receive("parcel1", milk.id(), 1);
    stock.receive(admin, id, received);
    stock.receive(admin, id, received);
    assertThat(catalog.item(milk.id(), false).stock()).isEqualTo(milk.stock() - 1);
    assertThat(stock.list(admin, id).receipts()).hasSize(1);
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
    existingManagementApproval("management-held", other.id(), 12, refund);
    orders.ship(demoMerchant, refund, "测试 001");
    orders.requestRefund(user, refund);
    existingManagementApproval("management-1", other.id(), 18, one);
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
    assertThat(orders.wallet(user.id()).balance()).isEqualTo(57);
    assertThat(orders.wallet(other.id()).balance()).isEqualTo(100 + 18);
    assertThat(orders.wallet(other.id()).incomes()).hasSize(3);
    assertThat(orders.wallet(user.id()).incomes())
        .anyMatch(x -> x.kind().equals("SALES") && x.gross() == 31);
    assertThat(orders.wallet(other.id()).incomes())
        .anyMatch(x -> x.kind().equals("SALES") && x.gross() == 15);
    assertThat(desk.report(admin).days().getFirst().turnoverFen()).isEqualTo(299400);
    assertThat(desk.report(admin).approvals())
        .anyMatch(a -> a.id().equals("management-held") && a.hold() != null && !a.posted());
    pay.submitRefund(refund);
    assertThat(orders.wallet(user.id()).capPoints()).isEqualTo(4990);
  }
}
