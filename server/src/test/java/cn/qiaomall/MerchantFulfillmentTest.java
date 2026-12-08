package cn.qiaomall;

import static cn.qiaomall.Models.*;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest(
    properties = {
      "spring.datasource.url=${MALL_TEST_DB_URL:jdbc:h2:mem:merchant;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1}",
      "spring.datasource.username=${MALL_TEST_DB_USER:sa}",
      "spring.datasource.password=${MALL_TEST_DB_PASSWORD:}",
      "mall.admin-password=test-operator-password"
    })
@AutoConfigureMockMvc
@ActiveProfiles("local")
@Transactional
class MerchantFulfillmentTest {
  @Autowired MockMvc http;
  @Autowired ObjectMapper json;
  @Autowired Auth auth;
  @Autowired JdbcClient db;
  private Session admin;
  private Session buyer;

  @BeforeEach
  void signIn() {
    admin = auth.staffSession(new StaffLogin("admin", "test-operator-password"));
    buyer = auth.memberSession("merchant-fulfillment-buyer");
  }

  private static String bearer(Session session) {
    return "Bearer " + session.token();
  }

  private Session merchant(String login, String name) throws Exception {
    http.perform(
            post("/api/admin/merchants")
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsBytes(
                        new Merchants.Account(name, login, "test-seller-password"))))
        .andExpect(status().isOk());
    return auth.staffSession(new StaffLogin(login, "test-seller-password"));
  }

  private ItemForm product(String name, String merchant, boolean listed) {
    return new ItemForm(
        "SALE",
        name,
        "一件",
        "",
        "/media/p0.webp",
        2000,
        0,
        10,
        "SHIP",
        listed,
        0,
        List.of(),
        null,
        merchant);
  }

  private String add(ItemForm form) throws Exception {
    var result =
        http.perform(
                post("/api/admin/items")
                    .header("Authorization", bearer(admin))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(form)))
            .andExpect(status().isOk())
            .andReturn();
    return json.readTree(result.getResponse().getContentAsByteArray()).get("id").asText();
  }

  private String checkout(String... items) throws Exception {
    var form =
        new Checkout(
            Auth.id(),
            Arrays.stream(items).map(id -> new BuyLine(id, 1, 2000, 0)).toList(),
            null,
            "验收收件人",
            "13800000000",
            "验收详细收货地址");
    var result =
        http.perform(
                post("/api/me/orders")
                    .header("Authorization", bearer(buyer))
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(json.writeValueAsBytes(form)))
            .andExpect(status().isOk())
            .andReturn();
    String id = json.readTree(result.getResponse().getContentAsByteArray()).get("id").asText();
    http.perform(post("/api/me/orders/{id}/pay", id).header("Authorization", bearer(buyer)))
        .andExpect(status().isOk());
    return id;
  }

  @Test
  void sellerIsRequiredForPublishingQuicklyAndOwnsItsParcel() throws Exception {
    var seller = merchant("shipping-seller-a", "验收商家甲");
    var other = merchant("shipping-seller-b", "验收商家乙");
    http.perform(
            post("/api/admin/items")
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(product("缺商家直接上架", null, true))))
        .andExpect(status().isBadRequest());
    var gift =
        new ItemForm(
            "GIFT",
            "缺商家快递兑换",
            "一件",
            "",
            "/media/p0.webp",
            0,
            300,
            10,
            "SHIP",
            true,
            0,
            List.of(),
            null,
            null);
    http.perform(
            post("/api/admin/items")
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(gift)))
        .andExpect(status().isBadRequest());
    String draft = add(product("可存草稿", null, false));
    // A stale listing with no supplier must also stay out of public quotes and checkout.
    db.sql("UPDATE mall_item SET listed=TRUE WHERE id=?").param(draft).update();
    http.perform(get("/api/items/{id}", draft)).andExpect(status().isNotFound());
    http.perform(
            post("/api/me/orders")
                .header("Authorization", bearer(buyer))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsBytes(
                        new Checkout(
                            Auth.id(),
                            List.of(new BuyLine(draft, 1, 2000, 0)),
                            null,
                            "验收收件人",
                            "13800000000",
                            "验收详细收货地址"))))
        .andExpect(status().isBadRequest());

    var csv =
        new MockMultipartFile(
            "file",
            "sku.csv",
            "text/csv",
            ("商品名称,规格,售价（元）,库存,是否上架,发货商家账号\n"
                    + "缺商家批量上架,一件,20,10,是,\n"
                    + "商家可批量上架,一件,20,10,是,shipping-seller-a\n"
                    + "待定商家草稿,一件,20,10,否,\n")
                .getBytes(StandardCharsets.UTF_8));
    http.perform(
            multipart("/api/admin/import/preview")
                .file(csv)
                .param("kind", "SALE")
                .header("Authorization", bearer(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.rows[0].status").value("ERROR"))
        .andExpect(jsonPath("$.rows[1].status").value("READY"))
        .andExpect(jsonPath("$.rows[2].status").value("READY"));
    http.perform(
            multipart("/api/admin/import/commit")
                .file(csv)
                .param("kind", "SALE")
                .param("skipInvalid", "true")
                .header("Authorization", bearer(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.inserted").value(2));
    String sku =
        db.sql("SELECT id FROM mall_item WHERE name='商家可批量上架'").query(String.class).single();
    String id = checkout(sku);
    http.perform(get("/api/merchant/orders/{id}", id).header("Authorization", bearer(seller)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.lines[0].itemId").value(sku));
    http.perform(get("/api/merchant/orders/{id}", id).header("Authorization", bearer(other)))
        .andExpect(status().isNotFound());
    http.perform(
            post("/api/admin/orders/{id}/actions", id)
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsBytes(new Action("ship", "总部代填", seller.user().id()))))
        .andExpect(status().isForbidden());
    http.perform(
            post("/api/merchant/orders/{id}/ship", id)
                .header("Authorization", bearer(seller))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tracking\":\"顺丰 SF1208A\"}"))
        .andExpect(status().isOk());
    http.perform(get("/api/me/orders/{id}", id).header("Authorization", bearer(buyer)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.order.status").value("SHIPPED"))
        .andExpect(jsonPath("$.order.tracking").value("顺丰 SF1208A"))
        .andExpect(jsonPath("$.parcels[0].merchantName").value("验收商家甲"));
  }

  @ParameterizedTest
  @ValueSource(booleans = {true, false})
  void headOfficeAssignsOnlyOutstandingLegacyLinesAndBothMerchantsShipTheirOwn(boolean hadParcel)
      throws Exception {
    var first = merchant("legacy-seller-a", "历史测试甲");
    var next = merchant("legacy-seller-b", "历史测试乙");
    String a = add(product("已经定商家", first.user().id(), true));
    String b = add(product("历史待派商品", next.user().id(), true));
    String id = checkout(a, b);
    // Old headquarters orders can have an unshipped headquarters parcel, or no parcel at all.
    if (hadParcel) {
      db.sql("INSERT INTO order_parcel(order_id,merchant_id) VALUES(?,'HQ')").param(id).update();
      db.sql("UPDATE parcel_line SET merchant_id='HQ' WHERE order_id=? AND item_id=?")
          .params(id, b)
          .update();
    } else {
      db.sql("DELETE FROM parcel_line WHERE order_id=? AND item_id=?").params(id, b).update();
    }
    db.sql("DELETE FROM order_parcel WHERE order_id=? AND merchant_id=?")
        .params(id, next.user().id())
        .update();
    String adminOrder = "/api/admin/orders/" + id;
    http.perform(
            get("/api/admin/orders")
                .param("status", "UNASSIGNED")
                .param("q", id)
                .header("Authorization", bearer(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].id").value(id));
    http.perform(get(adminOrder).header("Authorization", bearer(admin)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unassignedItemIds[0]").value(b));
    http.perform(
            post("/api/merchant/orders/{id}/ship", id)
                .header("Authorization", bearer(first))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tracking\":\"京东 JD1208A\"}"))
        .andExpect(status().isOk());
    http.perform(get("/api/me/orders/{id}", id).header("Authorization", bearer(buyer)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.order.status").value("PAID"));
    http.perform(
            post(adminOrder + "/actions")
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsBytes(new Action("assign-merchant", b, first.user().id()))))
        .andExpect(status().isBadRequest());
    http.perform(
            post(adminOrder + "/actions")
                .header("Authorization", bearer(admin))
                .contentType(MediaType.APPLICATION_JSON)
                .content(
                    json.writeValueAsBytes(new Action("assign-merchant", b, next.user().id()))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.unassignedItemIds").isEmpty());
    http.perform(get("/api/merchant/orders/{id}", id).header("Authorization", bearer(next)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.lines.length()").value(1))
        .andExpect(jsonPath("$.lines[0].itemId").value(b));
    http.perform(
            post("/api/merchant/orders/{id}/ship", id)
                .header("Authorization", bearer(next))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"tracking\":\"顺丰 SF1208B\"}"))
        .andExpect(status().isOk());
    http.perform(get("/api/me/orders/{id}", id).header("Authorization", bearer(buyer)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.order.status").value("SHIPPED"))
        .andExpect(
            jsonPath("$.parcels[*].tracking", containsInAnyOrder("京东 JD1208A", "顺丰 SF1208B")));
  }
}
