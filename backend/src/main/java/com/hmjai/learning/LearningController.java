package com.hmjai.learning;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.security.Actor;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/learning")
public class LearningController {
  private final LearningService learning;
  public LearningController(LearningService learning){this.learning=learning;}
  @GetMapping("/capabilities") public Map<String,Object> capabilities(){
    var flags=learning.settings();return Map.of("reviewEnabled",flags.reviewEnabled(),"captureEnabled",flags.captureEnabled(),"examplesEnabled",flags.examplesEnabled(),"exportEnabled",flags.exportEnabled(),"trainingEnabled",flags.trainingEnabled(),"canCapture",learning.canCapture(Actor.current()));
  }
  @PostMapping("/feedback") public Map<String,Object> feedback(@RequestBody JsonNode body){
    return learning.feedback(Actor.current(),id(body,"caseId"),body.path("kind").asText(),body.get("correctedOutput"),body.path("comment").asText(""));
  }
  static UUID id(JsonNode body,String field){try{return UUID.fromString(body.path(field).asText());}catch(Exception invalid){throw LearningService.bad("Invalid "+field);}}
}
