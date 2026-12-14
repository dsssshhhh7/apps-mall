package cn.qiaomall;

import static org.assertj.core.api.Assertions.*;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletRequest;

@SpringBootTest(
    properties = {
      "spring.datasource.url=jdbc:h2:mem:profile;MODE=MySQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
      "spring.datasource.username=sa",
      "spring.datasource.password="
    })
class MemberProfileTest {
  @Autowired MemberProfile profile;
  @Autowired Auth auth;

  HttpServletRequest as(Models.Session s) {
    var req = new MockHttpServletRequest();
    req.addHeader("Authorization", "Bearer " + s.token());
    return req;
  }

  @Test
  void bindingKeepsExistingWechatIdentity() {
    var mini = auth.memberSession("wx-link-test");
    var credentials = new MemberProfile.Credentials("member_link", "long-enough-12");
    profile.bind(as(mini), credentials);
    var app = profile.login(new MemberProfile.Login(credentials.login(), credentials.password()));
    assertThat(app.user().id()).isEqualTo(mini.user().id());
    assertThat(app.token()).isNotEqualTo(mini.token());
    assertThatThrownBy(() -> profile.register(credentials)).isInstanceOf(MallException.class);
  }

  @Test
  void addressesHaveOneOwnerAndOneDefault() {
    var s = profile.register(new MemberProfile.Credentials("addressuser", "addresspass"));
    var req = as(s);
    var form = new MemberProfile.AddressForm("收件人", "13800000000", "第一处地址", false);
    String first = profile.save(req, null, form).get("id");
    var next = new MemberProfile.AddressForm("收件人", "13800000000", "第二处地址", true);
    String second = profile.save(req, null, next).get("id");
    assertThat(profile.addresses(req))
        .extracting(MemberProfile.Address::isDefault)
        .containsExactly(true, false);
    assertThat(
            profile
                .addresses(
                    as(profile.login(new MemberProfile.Login("addressuser", "addresspass"))))
                .getFirst()
                .id())
        .isEqualTo(second);
    var other = as(auth.memberSession("wx-other-address"));
    assertThatThrownBy(() -> profile.save(other, first, next)).isInstanceOf(MallException.class);
    assertThatThrownBy(() -> profile.remove(other, first)).isInstanceOf(MallException.class);
    profile.remove(req, second);
    assertThat(profile.addresses(req).getFirst().isDefault()).isTrue();
  }
}
