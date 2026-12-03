package com.hmjai.learning;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import org.springframework.stereotype.Service;

/** Durable typed jobs. Tokens fence a restarted or expired worker from publishing results. */
@Service
public class LearningJobs {
  public record Lease(UUID id,UUID token,UUID datasetId,JsonNode payload,int attempts) {}
  private final LearningService learning;
  public LearningJobs(LearningService learning) {this.learning=learning;}
  public UUID enqueue(String type,UUID datasetId,JsonNode payload) {
    if(!Set.of("EXPORT","TRAIN","EVALUATE","CONVERT","EMBED").contains(type))throw LearningService.bad("Invalid learning job type");
    LearningService.bounded(payload,16000,"Job payload");UUID id=UUID.randomUUID();
    learning.jdbc.update("INSERT INTO learning_jobs(id,type,dataset_id,payload) VALUES (?,?,?,?::jsonb)",id,type,datasetId,learning.json(payload==null?learning.mapper.createObjectNode():payload));return id;
  }
  public Optional<Lease> claim(String type) {
    return learning.tx.execute(status->{
      learning.jdbc.update("UPDATE learning_jobs SET status='FAILED',error='Worker retry limit reached after lease expiry',lease_token=NULL,lease_until=NULL,updated_at=now() WHERE type=? AND status='RUNNING' AND lease_until<now() AND attempts>=5",type);
      var rows=learning.rows("SELECT * FROM learning_jobs WHERE type=? AND (status IN ('QUEUED','RETRY') OR (status='RUNNING' AND lease_until<now())) AND next_attempt_at<=now() AND attempts<5 ORDER BY created_at FOR UPDATE SKIP LOCKED LIMIT 1",type);
      if(rows.isEmpty())return Optional.empty();
      var job=rows.getFirst();UUID token=UUID.randomUUID(),id=(UUID)job.get("id");
      learning.jdbc.update("UPDATE learning_jobs SET status='RUNNING',attempts=attempts+1,lease_token=?,lease_until=now()+interval '60 seconds',updated_at=now() WHERE id=?",token,id);
      return Optional.of(new Lease(id,token,(UUID)job.get("datasetId"),(JsonNode)job.get("payload"),((Number)job.get("attempts")).intValue()+1));
    });
  }
  public boolean renew(Lease job) {return learning.jdbc.update("UPDATE learning_jobs SET lease_until=now()+interval '60 seconds',updated_at=now() WHERE id=? AND lease_token=? AND status='RUNNING' AND lease_until>now()",job.id(),job.token())==1;}
  public boolean complete(Lease job) {return learning.jdbc.update("UPDATE learning_jobs SET status='COMPLETE',lease_token=NULL,lease_until=NULL,error=NULL,updated_at=now() WHERE id=? AND lease_token=? AND status='RUNNING' AND lease_until>now()",job.id(),job.token())==1;}
  public boolean fail(Lease job,String error,boolean retry) {
    String safe=Objects.toString(error,"Learning job failed");if(safe.length()>1000)safe=safe.substring(0,1000);
    return learning.jdbc.update("UPDATE learning_jobs SET status=?,error=?,lease_token=NULL,lease_until=NULL,next_attempt_at=now()+interval '30 seconds',updated_at=now() WHERE id=? AND lease_token=? AND status='RUNNING' AND lease_until>now()",retry&&job.attempts()<5?"RETRY":"FAILED",safe,job.id(),job.token())==1;
  }
  public List<Map<String,Object>> list(){return learning.rows("SELECT id,type,status,dataset_id,attempts,error,created_at,updated_at FROM learning_jobs ORDER BY created_at DESC LIMIT 100");}
  public Map<String,Object> detail(UUID id){return learning.one("SELECT * FROM learning_jobs WHERE id=?",id);}
  public UUID registerCandidate(UUID jobId,UUID datasetId,String path,String sha256,JsonNode metadata) {
    if(path==null || sha256==null || !sha256.matches("[a-f0-9]{64}"))throw LearningService.bad("Candidate artifact and SHA-256 are required");
    LearningService.bounded(metadata,32000,"Candidate metadata");
    UUID id=UUID.randomUUID();learning.jdbc.update("INSERT INTO learning_model_releases(id,job_id,dataset_id,artifact_path,artifact_sha256,metadata) VALUES (?,?,?,?,?,?::jsonb)",id,jobId,datasetId,path,sha256,learning.json(metadata));return id;
  }
}
