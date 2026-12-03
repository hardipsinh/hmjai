package com.hmjai;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Only known browser entry points use the SPA; API and asset errors stay errors. */
@Controller
public class UiController {
  @GetMapping({"/", "/admin", "/admin/"})
  public String index() { return "forward:/index.html"; }
}
