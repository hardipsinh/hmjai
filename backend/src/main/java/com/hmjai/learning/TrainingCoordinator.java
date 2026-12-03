package com.hmjai.learning;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.ApiException;
import com.hmjai.security.Actor;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** One bounded optional process per backend; job leases persist across backend restarts. */
@Service
public class TrainingCoordinator {
  private static final List<String> TYPES=List.of("TRAIN","CONVERT","EVALUATE");
  private final LearningService learning;private final LearningJobs jobs;private final LearningDatasets datasets;private final TrainingRuntime runtime;
  private final ExecutorService workers=Executors.newVirtualThreadPerTaskExecutor();private final AtomicBoolean busy=new AtomicBoolean();
  public TrainingCoordinator(LearningService learning,LearningJobs jobs,LearningDatasets datasets,TrainingRuntime runtime){this.learning=learning;this.jobs=jobs;this.datasets=datasets;this.runtime=runtime;}
  public TrainingRuntime.Readiness readiness(){return runtime.readiness(learning.settings().trainingEnabled());}
  public UUID enqueue(Actor admin,JsonNode body){
    LearningService.admin(admin);String type=body.path("type").asText();
    body.fieldNames().forEachRemaining(field->{if(!Set.of("type","datasetId","parentJobId").contains(field))throw LearningService.bad("Unsupported training field: "+field);});
    if(!TYPES.contains(type))throw LearningService.bad("Use TRAIN, CONVERT or EVALUATE");
    if(!readiness().ready())throw new ApiException("TRAINING_NOT_READY","Configure and verify the optional training environment first",409);
    UUID dataset=LearningController.id(body,"datasetId");
    return learning.tx.execute(status->{
      requireDataset(dataset);
      var payload=learning.mapper.createObjectNode();payload.put("requestedBy",admin.id().toString());
      if(!type.equals("TRAIN")) {
        UUID parent=LearningController.id(body,"parentJobId");var previous=jobs.detail(parent);
        if(!dataset.equals(previous.get("datasetId")) || !"COMPLETE".equals(previous.get("status")) || !(type.equals("CONVERT")?"TRAIN":"CONVERT").equals(previous.get("type")))throw LearningService.bad("Parent job must be complete, have the required type and belong to the same dataset");
        if(!((JsonNode)previous.get("payload")).has("result"))throw LearningService.bad("Parent job has no verified artifact result");
        payload.put("parentJobId",parent.toString());
      }
      UUID id=jobs.enqueue(type,dataset,payload);learning.audit(admin.id(),"TRAINING_"+type+"_REQUESTED",id,body);return id;
    });
  }
  private void requireDataset(UUID id){
    var dataset=datasets.detail(id);datasets.verifyCurrent(id);
    if(!"COMPLETE".equals(dataset.get("status")))throw new ApiException("DATASET_NOT_READY","A complete, approved dataset is required",409);
  }
  @Scheduled(fixedDelayString="${HMJAI_TRAINING_POLL_MS:5000}")
  public void poll(){
    if(!learning.settings().trainingEnabled() || !busy.compareAndSet(false,true))return;
    try {
      if(!runtime.readiness(true).ready()){busy.set(false);return;}
      Optional<LearningJobs.Lease> claim=Optional.empty();String type=null;
      for(String candidate:TYPES){claim=jobs.claim(candidate);if(claim.isPresent()){type=candidate;break;}}
      if(claim.isEmpty()){busy.set(false);return;}
      var job=claim.get();String operation=type;workers.submit(()->{try{process(operation,job);}finally{busy.set(false);}});
    }catch(Exception failure){busy.set(false);}
  }
  public void process(String type,LearningJobs.Lease job){
    try{
      requireDataset(job.datasetId());Path directory=runtime.directory(job.id(),job.token());
      byte[] archive=datasets.download(job.datasetId());Path dataset=directory.resolve("dataset.zip");Files.write(dataset,archive);
      var request=learning.mapper.createObjectNode().put("version",1).put("type",type).put("dataset_id",job.datasetId().toString()).put("dataset_zip",dataset.toString()).put("dataset_sha256",TrainingRuntime.sha(dataset));
      UUID parentId=null;
      if(!type.equals("TRAIN")){
        parentId=UUID.fromString(job.payload().path("parentJobId").asText());var parent=jobs.detail(parentId);
        if(!"COMPLETE".equals(parent.get("status")))throw new IOException("Parent job is not complete");
        var payload=(JsonNode)parent.get("payload");Path result=Path.of(payload.path("resultPath").asText()).toRealPath();
        if(!result.startsWith(runtime.directory(parentId).toRealPath()))throw new IOException("Parent result path escapes its job");
        if(!TrainingRuntime.sha(result).equals(payload.path("resultSha256").asText()))throw new IOException("Parent result checksum changed");
        request.put("parent_result",result.toString());
      }
      JsonNode result=runtime.execute(job.id(),job.token(),request,()->{
        if(!learning.settings().trainingEnabled())return false;
        try{datasets.verifyCurrent(job.datasetId());return jobs.renew(job);}catch(Exception revoked){return false;}
      });
      if(!type.equals(result.path("type").asText()) || !"COMPLETE".equals(result.path("status").asText()))throw new IOException("Invalid runner result type or status");
      Path artifact=directory.resolve(result.path("artifact").asText()).normalize().toRealPath();
      if(!artifact.startsWith(directory.toRealPath()) || !Files.isRegularFile(artifact) || Files.size(artifact)==0 || !TrainingRuntime.sha(artifact).equals(result.path("sha256").asText()))throw new IOException("Runner artifact failed path or checksum validation");
      if(type.equals("CONVERT")){try(var in=Files.newInputStream(artifact)){if(!Arrays.equals(in.readNBytes(4),new byte[]{'G','G','U','F'}))throw new IOException("Conversion did not produce GGUF");}}
      String resultHash=TrainingRuntime.sha(directory.resolve("result.json"));
      learning.tx.executeWithoutResult(status->{
        learning.rows("SELECT r.id FROM learning_reviews r JOIN learning_dataset_members m ON m.review_id=r.id WHERE m.dataset_id=? ORDER BY r.id FOR UPDATE OF r",job.datasetId());
        datasets.verifyCurrent(job.datasetId());if(!jobs.renew(job))throw new IllegalStateException("Training lease lost");
        if(type.equals("CONVERT"))jobs.registerCandidate(job.id(),job.datasetId(),artifact.toString(),result.path("sha256").asText(),result);
        var saved=learning.mapper.createObjectNode();saved.set("result",result);saved.put("resultSha256",resultHash);saved.put("resultPath",directory.resolve("result.json").toString());
        learning.jdbc.update("UPDATE learning_jobs SET payload=payload||?::jsonb WHERE id=? AND lease_token=?",learning.json(saved),job.id(),job.token());
        if(!jobs.complete(job))throw new IllegalStateException("Training lease lost before publication");
      });
    }catch(Exception failure){
      // The trusted runner can be inspected locally; persisted feeds must not echo environment secrets.
      jobs.fail(job,"Optional "+type+" operation failed, was cancelled, timed out or lost approval; inspect the fixed local environment",false);
      if(failure instanceof InterruptedException)Thread.currentThread().interrupt();
    }
  }
  public List<Map<String,Object>> releases(){return learning.rows("SELECT id,job_id,dataset_id,status,artifact_path,artifact_sha256,metadata,created_at FROM learning_model_releases ORDER BY created_at DESC LIMIT 100");}
  @PreDestroy public void close(){workers.shutdownNow();}
}
