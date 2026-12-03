package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.ApiException;
import com.hmjai.security.Actor;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/web")
public class WebAdminController {
    private final WebRepository repository;
    private final WebSettings settings;
    private final ObjectMapper mapper;
    public record BulkRequest(String action,List<WebRepository.ReviewItem> items) { }
    public record BulkResponse(List<WebRepository.ReviewResult> items) { }
    public WebAdminController(WebRepository repository,WebSettings settings,ObjectMapper mapper) {
        this.repository=repository;this.settings=settings;this.mapper=mapper;
    }
    private Actor admin() { Actor actor=Actor.current();WebRepository.requireAdmin(actor);return actor; }
    @GetMapping("/config") public WebSettings.Config config() { admin();return settings.get(); }
    @PutMapping("/config") public WebSettings.Config config(@RequestBody JsonNode body) {
        admin();
        if(!body.isObject() || !body.path("enabled").isBoolean() || !body.path("guestEnabled").isBoolean()
                || !body.path("providerOrder").isArray() || !body.path("blockedDomains").isArray())
            throw bad("Supply explicit flags, providerOrder and blockedDomains");
        for(String field:List.of("maxConcurrent","guestLimit","guestWindowSeconds","userLimit","userWindowSeconds"))
            if(!body.path(field).isIntegralNumber() || !body.path(field).canConvertToInt()) throw bad("Supply integer concurrency and rate limits");
        for(String field:List.of("providerOrder","blockedDomains"))
            for(JsonNode item:body.path(field)) if(!item.isTextual()) throw bad("Providers and blocked domains must be strings");
        try { return settings.save(mapper.convertValue(body,WebSettings.Config.class)); }
        catch(IllegalArgumentException invalid) { throw bad(invalid.getMessage()); }
    }
    @GetMapping("/sources") public List<WebRepository.WebRevision> sources() { admin();return repository.list(); }
    @GetMapping("/sources/{revisionId}") public ResponseEntity<WebRepository.WebRevision> source(@PathVariable UUID revisionId) {
        admin();repository.expirePending();return repository.detail(revisionId).map(ResponseEntity::ok).orElseGet(()->ResponseEntity.notFound().build());
    }
    @PostMapping("/sources/bulk") public BulkResponse review(@RequestBody BulkRequest request) {
        Actor actor=admin();
        try { return new BulkResponse(repository.review(actor,request.action(),request.items())); }
        catch(IllegalArgumentException invalid) { throw bad(invalid.getMessage()); }
    }
    private static ApiException bad(String message) { return new ApiException("INVALID_WEB_SETTINGS",message,400); }
}
