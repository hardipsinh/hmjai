package com.hmjai;

import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class UiControllerTest {
  @Test void onlyBrowserEntryPointsForwardToBuiltUi() throws Exception {
    var mvc = MockMvcBuilders.standaloneSetup(new UiController()).build();
    for (String path : new String[]{"/", "/admin", "/admin/"}) {
      mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }
    for (String path : new String[]{"/api/missing", "/actuator/missing", "/assets/missing.js", "/missing"}) {
      mvc.perform(get(path)).andExpect(status().isNotFound()).andExpect(forwardedUrl(null));
    }
  }
}
