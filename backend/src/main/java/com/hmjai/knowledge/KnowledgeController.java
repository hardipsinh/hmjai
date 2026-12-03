package com.hmjai.knowledge;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/knowledge")
public class KnowledgeController {
    private final KnowledgeService knowledge;
    public record AddSource(@NotBlank @Size(max=2_048) String url) { }
    public record AddText(@NotBlank @Size(max=200) String title,@NotBlank @Size(max=100_000) String text) { }
    public record EditText(@NotBlank @Size(max=200) String title,@NotBlank @Size(max=100_000) String text,
                           @jakarta.validation.constraints.Positive long version) { }
    public KnowledgeController(KnowledgeService knowledge) { this.knowledge=knowledge; }

    @GetMapping("/sources") public List<KnowledgeService.Source> sources() { return knowledge.sources(); }
    @GetMapping("/text/{id}") public KnowledgeService.TextSource text(@PathVariable UUID id) { return knowledge.text(id); }

    @PutMapping("/text/{id}") public ResponseEntity<?> editText(@PathVariable UUID id,@Valid @RequestBody EditText request) {
        UUID job=knowledge.updateText(id,request.title(),request.text(),request.version());
        return ResponseEntity.accepted().location(URI.create("/api/v1/knowledge/jobs/"+job)).body(Map.of("jobId",job));
    }

    @ExceptionHandler(com.hmjai.ApiException.class) public ResponseEntity<?> error(com.hmjai.ApiException error) {
        return ResponseEntity.status(error.status).body(Map.of("code",error.code,"message",error.getMessage()));
    }
    @ExceptionHandler(IllegalArgumentException.class) public ResponseEntity<?> invalid(IllegalArgumentException error) {
        return ResponseEntity.badRequest().body(Map.of("code","INVALID_INPUT","message",error.getMessage()));
    }

    @PostMapping("/sources") public ResponseEntity<?> add(@Valid @RequestBody AddSource request) {
        try {
            UUID job=knowledge.add(request.url());
            return ResponseEntity.accepted().location(URI.create("/api/v1/knowledge/jobs/"+job)).body(Map.of("jobId",job));
        } catch (IllegalArgumentException rejected) {
            return ResponseEntity.badRequest().body(Map.of("error",rejected.getMessage()));
        }
    }

    @PostMapping("/text") public ResponseEntity<?> addText(@Valid @RequestBody AddText request) {
        try {
            UUID job=knowledge.addText(request.title(),request.text());
            return ResponseEntity.accepted().location(URI.create("/api/v1/knowledge/jobs/"+job)).body(Map.of("jobId",job));
        } catch(IllegalArgumentException rejected) {
            return ResponseEntity.badRequest().body(Map.of("error",rejected.getMessage()));
        }
    }

    @GetMapping("/jobs/{id}") public ResponseEntity<KnowledgeRepository.Job> job(@PathVariable UUID id) {
        return knowledge.job(id).map(ResponseEntity::ok).orElseGet(()->ResponseEntity.notFound().build());
    }
}
