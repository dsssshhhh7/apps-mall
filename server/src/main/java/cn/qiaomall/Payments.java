package cn.qiaomall;

import static cn.qiaomall.Models.*;

import com.wechat.pay.java.core.RSAPublicKeyConfig;
import com.wechat.pay.java.core.exception.ServiceException;
import com.wechat.pay.java.core.notification.NotificationParser;
import com.wechat.pay.java.core.notification.RequestParam;
import com.wechat.pay.java.service.payments.jsapi.JsapiServiceExtension;
import com.wechat.pay.java.service.payments.jsapi.model.*;
import com.wechat.pay.java.service.payments.model.Transaction;
import com.wechat.pay.java.service.refund.RefundService;
import com.wechat.pay.java.service.refund.model.AmountReq;
import com.wechat.pay.java.service.refund.model.CreateRequest;
import com.wechat.pay.java.service.refund.model.RefundNotification;
import com.wechat.pay.java.service.refund.model.Status;
import jakarta.servlet.http.HttpServletRequest;
import java.time.*;
import java.util.*;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@Service
class Payments {
  private final Orders orders;
  private final Clock clock;
  private final JdbcClient db;
  final boolean local;
  private final String merchant, appId, notifyBase;
  private final JsapiServiceExtension pay;
  private final RefundService refunds;
  private final NotificationParser parser;

  Payments(Orders orders, JdbcClient db, Clock clock, Environment env) {
    this.orders = orders;
    this.db = db;
    this.clock = clock;
    local = env.matchesProfiles("local");
    merchant = env.getProperty("MALL_WX_MCHID", "");
    appId = env.getProperty("mall.wx-appid", "");
    notifyBase = env.getProperty("MALL_PUBLIC_URL", "").replaceAll("/+$", "");
    if (local || merchant.isBlank()) {
      pay = null;
      refunds = null;
      parser = null;
      return;
    }
    if (!notifyBase.startsWith("https://") || appId.isBlank())
      throw new IllegalArgumentException("请配置支付回调 HTTPS 地址和 AppID");
    var config =
        new RSAPublicKeyConfig.Builder()
            .merchantId(merchant)
            .merchantSerialNumber(env.getRequiredProperty("MALL_WX_CERT_SERIAL"))
            .privateKeyFromPath(env.getRequiredProperty("MALL_WX_PRIVATE_KEY_PATH"))
            .publicKeyFromPath(env.getRequiredProperty("MALL_WX_PUBLIC_KEY_PATH"))
            .publicKeyId(env.getRequiredProperty("MALL_WX_PUBLIC_KEY_ID"))
            .apiV3Key(env.getRequiredProperty("MALL_WX_APIV3_KEY"))
            .build();
    pay = new JsapiServiceExtension.Builder().config(config).build();
    refunds = new RefundService.Builder().config(config).build();
    parser = new NotificationParser(config);
  }

  String mode() {
    return local ? "LOCAL" : pay != null ? "WECHAT" : "UNCONFIGURED";
  }

  private void configured() {
    if (pay == null) throw new MallException(HttpStatus.SERVICE_UNAVAILABLE, "当前环境尚未配置微信支付");
  }

  private void lock(String id) {
    db.sql("SELECT id FROM mall_order WHERE id=? FOR UPDATE")
        .param(id)
        .query(String.class)
        .optional()
        .orElseThrow(MallException::missing);
  }

  @Transactional
  public Map<String, String> start(Identity u, String id) {
    lock(id);
    OrderDetail detail = orders.detail(u, id);
    OrderRow o = detail.order();
    if (!"WAIT_PAY".equals(o.status()) || !"SALE".equals(o.kind()))
      throw MallException.bad("订单当前不可付款");
    if (clock.millis() - o.createdAt() >= Duration.ofMinutes(30).toMillis())
      throw MallException.bad("订单已过支付时限，请重新下单");
    String openId = orders.openId(u.id());
    if (local) {
      orders.paid(id, o.amountFen(), "LOCAL-" + id, clock.millis(), openId);
      return Map.of("mode", "LOCAL");
    }
    configured();
    var req = new PrepayRequest();
    req.setAppid(appId);
    req.setMchid(merchant);
    req.setOutTradeNo(id);
    req.setDescription("旭恒鸿域商城订单");
    req.setNotifyUrl(notifyBase + "/api/payment/notify");
    req.setTimeExpire(
        Instant.ofEpochMilli(o.createdAt())
            .plus(Duration.ofMinutes(30))
            .truncatedTo(java.time.temporal.ChronoUnit.SECONDS)
            .atOffset(ZoneOffset.ofHours(8))
            .toString());
    var amount = new Amount();
    amount.setTotal(o.amountFen());
    amount.setCurrency("CNY");
    req.setAmount(amount);
    var payer = new Payer();
    payer.setOpenid(openId);
    req.setPayer(payer);
    var r = pay.prepayWithRequestPayment(req);
    return Map.of(
        "mode",
        "WECHAT",
        "timeStamp",
        r.getTimeStamp(),
        "nonceStr",
        r.getNonceStr(),
        "package",
        r.getPackageVal(),
        "signType",
        r.getSignType(),
        "paySign",
        r.getPaySign());
  }

  private void settle(Transaction t) {
    if (t.getTradeState() != Transaction.TradeStateEnum.SUCCESS) return;
    if (!appId.equals(t.getAppid())
        || !merchant.equals(t.getMchid())
        || !"CNY".equals(t.getAmount().getCurrency())) throw MallException.bad("支付商户或币种不匹配");
    orders.paid(
        t.getOutTradeNo(),
        t.getAmount().getTotal(),
        t.getTransactionId(),
        OffsetDateTime.parse(t.getSuccessTime()).toInstant().toEpochMilli(),
        t.getPayer().getOpenid());
  }

  private void queryPayment(String id) {
    var q = new QueryOrderByOutTradeNoRequest();
    q.setOutTradeNo(id);
    q.setMchid(merchant);
    try {
      settle(pay.queryOrderByOutTradeNo(q));
    } catch (ServiceException e) {
      if (!"ORDER_NOT_EXIST".equals(e.getErrorCode())) throw e;
    }
  }

  void sync(Identity u, String id) {
    var o = orders.detail(u, id).order();
    if (pay == null) return;
    if ("WAIT_PAY".equals(o.status())) queryPayment(id);
    if ("REFUNDING".equals(o.status())) {
      var q = new com.wechat.pay.java.service.refund.model.QueryByOutRefundNoRequest();
      q.setOutRefundNo(orders.refundTransfer(id).refundNo());
      var r = refunds.queryByOutRefundNo(q);
      if (r.getStatus() == Status.SUCCESS)
        orders.refunded(
            r.getOutTradeNo(), Math.toIntExact(r.getAmount().getRefund()), r.getOutRefundNo());
    }
  }

  @Transactional
  public void cancel(Identity u, String id) {
    lock(id);
    var o = orders.detail(u, id).order();
    if (pay != null && "WAIT_PAY".equals(o.status())) {
      var req = new CloseOrderRequest();
      req.setOutTradeNo(id);
      req.setMchid(merchant);
      try {
        pay.closeOrder(req);
      } catch (ServiceException e) {
        if ("ORDERPAID".equals(e.getErrorCode())) {
          queryPayment(id);
          return;
        }
        if (!Set.of("ORDER_NOT_EXIST", "ORDERCLOSED").contains(e.getErrorCode())) throw e;
      }
    }
    orders.cancel(u, id);
  }

  void submitRefund(String id) {
    if (!local) configured();
    var o = orders.beginRefund(id);
    if (local) {
      orders.refunded(id, o.amountFen(), o.refundNo());
      return;
    }
    var amount = new AmountReq();
    amount.setRefund((long) o.amountFen());
    amount.setTotal((long) o.totalFen());
    amount.setCurrency("CNY");
    var req = new CreateRequest();
    req.setOutTradeNo(id);
    req.setOutRefundNo(o.refundNo());
    req.setReason("会员退单");
    req.setNotifyUrl(notifyBase + "/api/payment/refund-notify");
    req.setAmount(amount);
    var r = refunds.create(req);
    if (r.getStatus() == Status.SUCCESS)
      orders.refunded(id, Math.toIntExact(r.getAmount().getRefund()), r.getOutRefundNo());
  }

  void notify(HttpServletRequest h, String body, boolean refund) {
    configured();
    var param =
        new RequestParam.Builder()
            .serialNumber(h.getHeader("Wechatpay-Serial"))
            .nonce(h.getHeader("Wechatpay-Nonce"))
            .signature(h.getHeader("Wechatpay-Signature"))
            .timestamp(h.getHeader("Wechatpay-Timestamp"))
            .body(body)
            .build();
    if (!refund) {
      settle(parser.parse(param, Transaction.class));
      return;
    }
    RefundNotification n = parser.parse(param, RefundNotification.class);
    if (n.getRefundStatus() == Status.SUCCESS)
      orders.refunded(
          n.getOutTradeNo(), Math.toIntExact(n.getAmount().getRefund()), n.getOutRefundNo());
  }
}

@RestController
@RequestMapping("/api/payment")
class PaymentNotifications {
  final Payments payments;

  PaymentNotifications(Payments payments) {
    this.payments = payments;
  }

  @PostMapping("/notify")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void paid(HttpServletRequest h, @RequestBody String body) {
    payments.notify(h, body, false);
  }

  @PostMapping("/refund-notify")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  void refunded(HttpServletRequest h, @RequestBody String body) {
    payments.notify(h, body, true);
  }
}

@Service
@EnableScheduling
class PendingOrders {
  private static final org.slf4j.Logger log =
      org.slf4j.LoggerFactory.getLogger(PendingOrders.class);
  final Payments payments;
  final JdbcClient db;
  final Clock clock;

  PendingOrders(Payments payments, JdbcClient db, Clock clock) {
    this.payments = payments;
    this.db = db;
    this.clock = clock;
  }

  record Pending(String id, String memberId) {}

  @Scheduled(fixedDelay = 60000, initialDelay = 60000)
  void releaseExpired() {
    var pending =
        db.sql(
                "SELECT id,member_id FROM mall_order WHERE status='WAIT_PAY' AND created_at<=?"
                    + " ORDER BY created_at LIMIT 50")
            .param(clock.millis() - Duration.ofMinutes(30).toMillis())
            .query(Pending.class)
            .list();
    for (var o : pending) {
      try {
        payments.cancel(new Identity(o.memberId(), "超时关单", "MEMBER", null), o.id());
      } catch (RuntimeException e) {
        log.warn("超时关单将在下次重试，订单 {}，异常 {}", o.id(), e.getClass().getSimpleName());
      }
    }
  }
}
