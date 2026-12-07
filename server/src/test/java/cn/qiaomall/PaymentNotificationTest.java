package cn.qiaomall;

import static cn.qiaomall.Models.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:notify;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
@ActiveProfiles("local")
class PaymentNotificationTest {
  @Autowired Orders orders;
  @Autowired Auth auth;
  @Autowired Catalog catalog;
  @Autowired JdbcClient db;
  @Autowired ObjectMapper json;
  @TempDir Path directory;

  @Test
  void signedAndEncryptedCallbacksCheckAmountAndSettleOnlyOnce() throws Exception {
    var generator = KeyPairGenerator.getInstance("RSA");
    generator.initialize(2048);
    var merchant = generator.generateKeyPair();
    var platform = generator.generateKeyPair();
    Path privateKey = directory.resolve("merchant.pem"),
        publicKey = directory.resolve("platform.pem");
    Files.writeString(privateKey, pem("PRIVATE KEY", merchant.getPrivate().getEncoded()));
    Files.writeString(publicKey, pem("PUBLIC KEY", platform.getPublic().getEncoded()));
    String aesKey = Auth.id(), keyId = "PUB_KEY_ID_TEST", mch = "1900000001", app = "wx-test";
    var env =
        new MockEnvironment()
            .withProperty("MALL_WX_MCHID", mch)
            .withProperty("mall.wx-appid", app)
            .withProperty("MALL_PUBLIC_URL", "https://mall.example.invalid")
            .withProperty("MALL_WX_CERT_SERIAL", "1234")
            .withProperty("MALL_WX_PRIVATE_KEY_PATH", privateKey.toString())
            .withProperty("MALL_WX_PUBLIC_KEY_PATH", publicKey.toString())
            .withProperty("MALL_WX_PUBLIC_KEY_ID", keyId)
            .withProperty("MALL_WX_APIV3_KEY", aesKey);
    var gateway = new Payments(orders, db, Clock.systemUTC(), env);
    String open = "notify-" + Auth.id();
    var member = auth.memberSession(open).user();
    var item = catalog.items("SALE", true, "牦牛奶").getFirst();
    String id =
        orders.checkout(
            member,
            new Checkout(
                Auth.id(),
                List.of(new BuyLine(item.id(), 1, item.priceFen(), 0)),
                null,
                "测试",
                "13800000000",
                "测试地址"));
    Map<String, Object> payment =
        new HashMap<>(
            Map.of(
                "appid",
                app,
                "mchid",
                mch,
                "out_trade_no",
                id,
                "transaction_id",
                Auth.id(),
                "trade_state",
                "SUCCESS",
                "success_time",
                OffsetDateTime.now(ZoneOffset.ofHours(8)).minusMinutes(5).withNano(0).toString(),
                "payer",
                Map.of("openid", open),
                "amount",
                Map.of("total", 1, "currency", "CNY")));
    Callback wrong = signed(payment, "TRANSACTION.SUCCESS", aesKey, keyId, platform.getPrivate());
    assertThatThrownBy(() -> gateway.notify(wrong.headers(), wrong.body(), false))
        .isInstanceOf(MallException.class);
    payment.put("amount", Map.of("total", item.priceFen(), "currency", "CNY"));
    Callback good = signed(payment, "TRANSACTION.SUCCESS", aesKey, keyId, platform.getPrivate());
    assertThatThrownBy(() -> gateway.notify(good.headers(), good.body() + " ", false))
        .isInstanceOf(RuntimeException.class);
    assertThat(orders.detail(member, id).order().status()).isEqualTo("WAIT_PAY");
    gateway.notify(good.headers(), good.body(), false);
    gateway.notify(good.headers(), good.body(), false);
    var order = orders.detail(member, id).order();
    assertThat(order.eligibleAt())
        .isEqualTo(
            BusinessDay.settlementAt(
                OffsetDateTime.parse((String) payment.get("success_time"))
                    .toInstant()
                    .toEpochMilli()));
    assertThat(orders.detail(member, id).events())
        .filteredOn(e -> e.status().equals("PAID"))
        .hasSize(1);
    orders.requestRefund(member, id);
    orders.beginRefund(id);
    var refund =
        signed(
            Map.of(
                "out_trade_no",
                id,
                "out_refund_no",
                id,
                "refund_status",
                "SUCCESS",
                "amount",
                Map.of("refund", item.priceFen(), "total", item.priceFen(), "currency", "CNY")),
            "REFUND.SUCCESS",
            aesKey,
            keyId,
            platform.getPrivate());
    gateway.notify(refund.headers(), refund.body(), true);
    gateway.notify(refund.headers(), refund.body(), true);
    assertThat(orders.detail(member, id).order().status()).isEqualTo("REFUNDED");
    assertThat(catalog.item(item.id(), false).stock()).isEqualTo(item.stock());
  }

  private record Callback(MockHttpServletRequest headers, String body) {}

  private Callback signed(
      Map<String, Object> data, String event, String key, String publicId, PrivateKey signer)
      throws Exception {
    String nonce = Auth.id().substring(0, 12), associated = "mall-test";
    Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
    cipher.init(
        Cipher.ENCRYPT_MODE,
        new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"),
        new GCMParameterSpec(128, nonce.getBytes(StandardCharsets.UTF_8)));
    cipher.updateAAD(associated.getBytes(StandardCharsets.UTF_8));
    String encrypted =
        Base64.getEncoder().encodeToString(cipher.doFinal(json.writeValueAsBytes(data)));
    String body =
        json.writeValueAsString(
            Map.of(
                "id",
                Auth.id(),
                "event_type",
                event,
                "resource_type",
                "encrypt-resource",
                "resource",
                Map.of(
                    "algorithm",
                    "AEAD_AES_256_GCM",
                    "nonce",
                    nonce,
                    "associated_data",
                    associated,
                    "ciphertext",
                    encrypted)));
    String timestamp = String.valueOf(Instant.now().getEpochSecond());
    var signature = Signature.getInstance("SHA256withRSA");
    signature.initSign(signer);
    signature.update(
        (timestamp + "\n" + nonce + "\n" + body + "\n").getBytes(StandardCharsets.UTF_8));
    var request = new MockHttpServletRequest();
    request.addHeader("Wechatpay-Serial", publicId);
    request.addHeader("Wechatpay-Nonce", nonce);
    request.addHeader("Wechatpay-Timestamp", timestamp);
    request.addHeader("Wechatpay-Signature", Base64.getEncoder().encodeToString(signature.sign()));
    return new Callback(request, body);
  }

  private static String pem(String type, byte[] encoded) {
    return "-----BEGIN "
        + type
        + "-----\n"
        + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(encoded)
        + "\n-----END "
        + type
        + "-----\n";
  }
}
