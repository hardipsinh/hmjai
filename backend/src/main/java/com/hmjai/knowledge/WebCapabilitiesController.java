package com.hmjai.knowledge;

import com.hmjai.security.Actor;
import java.util.Map;
import org.springframework.web.bind.annotation.*;

/** The browser must have a session, including a guest session, before inspecting capabilities. */
@RestController
@RequestMapping("/api/v1/web")
public class WebCapabilitiesController {
    private final WebSettings settings;
    public WebCapabilitiesController(WebSettings settings) { this.settings=settings; }
    @GetMapping("/capabilities") public Map<String,Boolean> capabilities() {
        Actor.current();var config=settings.get();
        return Map.of("enabled",config.enabled(),"guestEnabled",config.guestEnabled());
    }
}
