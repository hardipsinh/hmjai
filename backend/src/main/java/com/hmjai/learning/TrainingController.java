package com.hmjai.learning;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.security.Actor;
import java.util.*;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController @RequestMapping("/api/v1/admin/learning/training")
public class TrainingController {
  private final TrainingCoordinator training;
  public TrainingController(TrainingCoordinator training){this.training=training;}
  private Actor admin(){Actor actor=Actor.current();LearningService.admin(actor);return actor;}
  @GetMapping("/readiness") public TrainingRuntime.Readiness readiness(){admin();return training.readiness();}
  @PostMapping("/jobs") public ResponseEntity<?> enqueue(@RequestBody JsonNode body){return ResponseEntity.accepted().body(Map.of("jobId",training.enqueue(admin(),body)));}
  @GetMapping("/releases") public List<Map<String,Object>> releases(){admin();return training.releases();}
}
