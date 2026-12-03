package com.hmjai;

import java.io.IOException;
import com.hmjai.security.Actor;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

@RestController
@RequestMapping("/api/v1")
public class ApiController {
  private static final org.slf4j.Logger LOG =
      org.slf4j.LoggerFactory.getLogger(ApiController.class);
  private final AskService service;
  private final Store store;
  private final ExecutorService streams = Executors.newVirtualThreadPerTaskExecutor();

  public ApiController(AskService service, Store store) {
    this.service = service;
    this.store = store;
  }

  @PostMapping(value = "/ask", produces = MediaType.APPLICATION_JSON_VALUE)
  public AskService.Response ask(@RequestBody AskService.Request request) {
    var job = service.create(request,Actor.current().id());
    return service.execute(job, ignored -> {});
  }

  @PostMapping(value = "/ask", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  public SseEmitter stream(@RequestBody AskService.Request request) {
    var job = service.create(request,Actor.current().id());
    var emitter = new SseEmitter(job.cancellation().remainingMillis() + 2000);
    emitter.onTimeout(job.cancellation()::cancel);
    emitter.onError(error -> job.cancellation().cancel());
    streams.submit(
        () -> {
          try {
            send(
                emitter,
                "meta",
                Map.of("requestId", job.requestId(), "conversationId", job.conversationId()));
            var result =
                service.execute(
                    job,
                    text -> {
                      job.cancellation().check();
                      send(emitter, "token", Map.of("text", text));
                    });
            send(emitter, "result", result);
            emitter.complete();
          } catch (Exception e) {
            if (!(e instanceof ApiException))
              LOG.error("Streaming request {} failed", job.requestId(), e);
            service.discard(job);
            var error =
                e instanceof ApiException a
                    ? a
                    : new ApiException("INTERNAL_ERROR", "Request could not be completed", 500);
            try {
              send(emitter, "error", Map.of("code", error.code, "message", error.getMessage()));
              emitter.complete();
            } catch (Exception ignored) {
              emitter.completeWithError(error);
            }
          }
        });
    return emitter;
  }

  private static void send(SseEmitter emitter, String event, Object value) {
    try {
      emitter.send(SseEmitter.event().name(event).data(value, MediaType.APPLICATION_JSON));
    } catch (IOException e) {
      throw new ApiException("CANCELLED", "Client disconnected", 499);
    }
  }

  @DeleteMapping("/requests/{id}")
  public Map<String, Boolean> cancel(@PathVariable UUID id) {
    return Map.of("cancelled", service.cancel(id,Actor.current().id()));
  }

  @GetMapping("/status")
  public Map<String, Object> status() {
    return service.status();
  }

  @GetMapping("/conversations")
  public List<Map<String, Object>> conversations() {
    return store.conversations(Actor.current().id());
  }

  @GetMapping("/conversations/{id}/messages")
  public List<Map<String, Object>> messages(@PathVariable UUID id) {
    if (!store.exists(id,Actor.current().id())) throw new ApiException("NOT_FOUND", "Conversation not found", 404);
    return store.messages(id,Actor.current().id());
  }

  @DeleteMapping("/conversations/{id}")
  @ResponseStatus(HttpStatus.NO_CONTENT)
  public void delete(@PathVariable UUID id) {
    service.delete(id,Actor.current().id());
  }

  @ExceptionHandler(ApiException.class)
  public ResponseEntity<Map<String, String>> error(ApiException e) {
    return ResponseEntity.status(e.status == 499 ? 408 : e.status)
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("code", e.code, "message", e.getMessage()));
  }

  @ExceptionHandler({
    org.springframework.http.converter.HttpMessageNotReadableException.class,
    org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class
  })
  public ResponseEntity<Map<String, String>> invalid(Exception e) {
    return ResponseEntity.badRequest()
        .contentType(MediaType.APPLICATION_JSON)
        .body(Map.of("code", "INVALID_INPUT", "message", "Request JSON or identifier is invalid"));
  }

  @ExceptionHandler(Exception.class)
  public ResponseEntity<Map<String, String>> unexpected(Exception e) {
    LOG.error("API request failed", e);
    return ResponseEntity.internalServerError()
        .contentType(MediaType.APPLICATION_JSON)
        .body(
            Map.of(
                "code",
                "INTERNAL_ERROR",
                "message",
                "Request could not be completed. Check local service logs."));
  }

  @jakarta.annotation.PreDestroy
  void stop() {
    streams.shutdownNow();
  }
}
