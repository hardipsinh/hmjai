package com.hmjai.learning;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.security.Actor;
import java.util.*;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/learning")
public class LearningAdminController {
  private final LearningService learning;private final LearningDatasets datasets;private final LearningJobs jobs;
  public LearningAdminController(LearningService learning,LearningDatasets datasets,LearningJobs jobs){this.learning=learning;this.datasets=datasets;this.jobs=jobs;}
  private Actor admin(){Actor actor=Actor.current();LearningService.admin(actor);return actor;}
  @GetMapping("/config") public LearningService.Settings config(){admin();return learning.settings();}
  @PutMapping("/config") public LearningService.Settings config(@RequestBody JsonNode body){
    admin();for(String field:List.of("reviewEnabled","captureEnabled","examplesEnabled","exportEnabled","trainingEnabled"))if(!body.path(field).isBoolean())throw LearningService.bad("All learning flags must be explicit booleans");
    return learning.configure(Actor.current(),new LearningService.Settings(body.get("reviewEnabled").asBoolean(),body.get("captureEnabled").asBoolean(),body.get("examplesEnabled").asBoolean(),body.get("exportEnabled").asBoolean(),body.get("trainingEnabled").asBoolean()));
  }
  @GetMapping("/cases") public List<Map<String,Object>> cases(){return learning.cases(admin());}
  @GetMapping("/cases/{id}") public Map<String,Object> detail(@PathVariable UUID id){return learning.caseDetail(admin(),id);}
  @GetMapping("/reviews") public List<Map<String,Object>> reviews(){return learning.reviews(admin());}
  @PutMapping("/reviews/{id}") public Map<String,Object> review(@PathVariable UUID id,@RequestBody JsonNode body){return learning.moderate(admin(),id,body);}
  @GetMapping("/datasets") public List<Map<String,Object>> datasets(){admin();return datasets.list();}
  @PostMapping("/datasets") public ResponseEntity<?> dataset(@RequestBody JsonNode body){return ResponseEntity.accepted().body(datasets.create(admin(),body.path("name").asText()));}
  @GetMapping("/datasets/{id}") public Map<String,Object> dataset(@PathVariable UUID id){admin();return datasets.detail(id);}
  @GetMapping("/datasets/{id}/download") public ResponseEntity<byte[]> download(@PathVariable UUID id){admin();return ResponseEntity.ok().contentType(MediaType.parseMediaType("application/zip")).header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=\"dataset-"+id+".zip\"").body(datasets.download(id));}
  @GetMapping("/jobs") public List<Map<String,Object>> jobs(){admin();return jobs.list();}
  @GetMapping("/jobs/{id}") public Map<String,Object> job(@PathVariable UUID id){admin();return jobs.detail(id);}
}
