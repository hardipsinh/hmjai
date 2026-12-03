package com.hmjai.audit;

import com.hmjai.ApiException;
import java.util.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/calls")
public class CallLogController {
  private final CallLogRepository repository;
  public CallLogController(CallLogRepository repository) { this.repository=repository; }
  @GetMapping
  public CallLogRepository.Page list(@RequestParam(defaultValue="") String path,
      @RequestParam(defaultValue="") String outcome,@RequestParam(required=false) UUID before) {
    if(path.length()>200 || (!outcome.isBlank() && !Set.of("RUNNING","SUCCEEDED","FAILED",
        "CANCELLED","TIMEOUT","INTERRUPTED").contains(outcome)))
      throw new ApiException("INVALID_INPUT","Invalid request log filter",400);
    return repository.list(path,outcome,before);
  }
  @GetMapping("/{id}")
  public CallLogRepository.Detail detail(@PathVariable UUID id) {
    return repository.detail(id).orElseThrow(()->new ApiException("NOT_FOUND","API call not found",404));
  }
  @ExceptionHandler(org.springframework.web.method.annotation.MethodArgumentTypeMismatchException.class)
  public org.springframework.http.ResponseEntity<?> invalid(Exception ignored) {
    return org.springframework.http.ResponseEntity.badRequest().body(Map.of("code","INVALID_INPUT","message","Invalid call identifier"));
  }
}
