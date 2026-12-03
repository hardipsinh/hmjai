package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.ApiException;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/knowledge-policy")
public class KnowledgePolicyController {
    private final NetworkPolicy policy;
    public KnowledgePolicyController(NetworkPolicy policy) { this.policy=policy; }
    @GetMapping public Map<String,Object> config() { return Map.of("hosts",policy.hosts()); }
    @PutMapping public Map<String,Object> save(@RequestBody JsonNode body) {
        if(!body.isObject() || body.size()!=1 || !body.path("hosts").isArray())
            throw invalid("Supply an object with a hosts array");
        var hosts=new ArrayList<String>();
        body.get("hosts").forEach(host -> {
            if(!host.isTextual()) throw invalid("Each website hostname must be a string");
            hosts.add(host.textValue());
        });
        try { return Map.of("hosts",policy.save(hosts)); }
        catch(IllegalArgumentException rejected) { throw invalid(rejected.getMessage()); }
    }
    private static ApiException invalid(String message) {
        return new ApiException("INVALID_KNOWLEDGE_POLICY",message,400);
    }
    @ExceptionHandler(org.springframework.http.converter.HttpMessageNotReadableException.class)
    public org.springframework.http.ResponseEntity<?> malformed(Exception ignored) {
        return org.springframework.http.ResponseEntity.badRequest().body(
            Map.of("code","INVALID_KNOWLEDGE_POLICY","message","Invalid request JSON"));
    }
}
