package com.hmjai.admin;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.ApiException;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
    private final AdminService service;
    private final ObjectMapper mapper;
    public AdminController(AdminService service,ObjectMapper mapper) { this.service=service;this.mapper=mapper; }

    @GetMapping("/config") public AdminService.Config config() { return service.config(); }
    @PutMapping("/config") public AdminService.Config save(@RequestBody JsonNode body) {
        try {
            JsonNode settings=body.has("settings")?body.get("settings"):body;
            return service.save(mapper.treeToValue(settings,AdminSettings.class));
        } catch(IllegalArgumentException | com.fasterxml.jackson.core.JsonProcessingException invalid) {
            throw new ApiException("INVALID_SETTINGS",invalid.getMessage(),400);
        }
    }
    @PostMapping("/models/activate") public ResponseEntity<?> activate() {
        try { return ResponseEntity.accepted().body(Map.of("activationId",service.activate())); }
        catch(IllegalArgumentException invalid) { throw new ApiException("INVALID_SETTINGS",invalid.getMessage(),400); }
    }
    @PostMapping("/models/stop") public AdminService.Config stop() { return service.stop(); }
}
