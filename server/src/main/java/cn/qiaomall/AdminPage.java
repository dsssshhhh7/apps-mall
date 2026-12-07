package cn.qiaomall;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
class AdminPage {
  @GetMapping({"/", "/admin", "/admin/"})
  String open() {
    return "redirect:/admin/index.html";
  }
}
