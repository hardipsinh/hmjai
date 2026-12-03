package com.hmjai.learning;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.ApiException;
import com.hmjai.security.Actor;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/** Immutable membership, reproducible grouped splits, and fenced atomic export jobs. */
@Service
public class LearningDatasets {
  private static final String DIRECT_CAPTURE_SQL="coalesce(c.snapshot #> '{provenance,reviewedExampleIds}','[]'::jsonb)='[]'::jsonb AND coalesce(c.snapshot #> '{input,useExamples}','null'::jsonb) IN ('null'::jsonb,'false'::jsonb)";
  private final LearningService learning;
  private final LearningJobs jobs;
  private final Path root;
  public LearningDatasets(LearningService learning,LearningJobs jobs,
      @Value("${HMJAI_LEARNING_ARTIFACT_ROOT:${user.home}/.hmjai/learning}") String root) {
    this.learning=learning;this.jobs=jobs;this.root=Path.of(root).toAbsolutePath().normalize();
  }
  public Map<String,Object> create(Actor actor,String name) {
    LearningService.admin(actor);
    if(!learning.settings().exportEnabled())throw new ApiException("LEARNING_DISABLED","Dataset export is disabled",409);
    if(name==null || name.isBlank() || name.length()>120)throw LearningService.bad("Dataset name must contain 1 to 120 characters");
    return learning.tx.execute(status->{
      lockWebEligibility();
      // Lock current reviews to prevent membership taking a concurrent withdrawn approval.
      // Few-shot prompts carry transitive review permissions and can contain held-out labels.
      // Exclude them entirely instead of exporting another review's content or crossing splits.
      var approved=learning.rows("SELECT r.*,c.snapshot,c.output_schema,c.output_format,c.model_version,c.prompt_version FROM learning_reviews r JOIN learning_cases c ON c.id=r.case_id WHERE r.status='APPROVED' AND r.exportable AND NOT c.benchmark AND NOT c.held_out AND ("+LearningService.WEB_SOURCE_ELIGIBILITY_SQL+") AND "+DIRECT_CAPTURE_SQL+" ORDER BY r.id LIMIT 1001 FOR UPDATE OF r");
      if(approved.size()>1000)throw LearningService.bad("A dataset may contain at most 1000 reviewed cases");
      UUID id=UUID.randomUUID();
      learning.jdbc.update("INSERT INTO learning_datasets(id,name,created_by) VALUES (?,?,?)",id,name.strip(),actor.id());
      Set<String> hashes=new HashSet<>();long totalBytes=0;
      for(var row:approved) {
        JsonNode snapshot=(JsonNode)row.get("snapshot");
        JsonNode messages=snapshot.path("messages");
        if(!messages.isArray() || messages.isEmpty())continue;
        // Only explicit captures with a valid complete message sequence can enter SFT.
        var sequence=learning.mapper.createArrayNode();boolean valid=true;
        for(var message:messages) {
          String role=message.path("role").asText();
          if(!Set.of("system","user","assistant").contains(role) || !message.path("content").isTextual()) {valid=false;break;}
          sequence.add(learning.mapper.createObjectNode().put("role",role).put("content",message.path("content").asText()));
        }
        if(!valid || !sequence.get(sequence.size()-1).path("role").asText().equals("user"))continue;
        JsonNode output=(JsonNode)row.get("output");
        sequence.add(learning.mapper.createObjectNode().put("role","assistant").put("content",output.isTextual()?output.asText():output.toString()));
        var example=learning.mapper.createObjectNode().set("messages",sequence);
        String hash=LearningService.hash(learning.json(example));
        if(!hashes.add(hash))continue;
        totalBytes+=learning.json(example).getBytes(StandardCharsets.UTF_8).length;
        if(totalBytes>32L*1024*1024)throw LearningService.bad("Dataset examples exceed the 32 MiB limit");
        String group=(String)row.get("scenarioGroup");
        learning.jdbc.update("INSERT INTO learning_dataset_members(dataset_id,review_id,revision,scenario_group,split,content_hash,example) VALUES (?,?,?,?,?,?,?::jsonb)",id,row.get("id"),row.get("revision"),group,split(group),hash,learning.json(example));
      }
      int count=learning.jdbc.queryForObject("SELECT count(*) FROM learning_dataset_members WHERE dataset_id=?",Integer.class,id);
      if(count==0)throw LearningService.bad("No approved, exportable cases with complete messages are eligible");
      UUID job=jobs.enqueue("EXPORT",id,learning.mapper.createObjectNode());
      learning.audit(actor.id(),"DATASET_REQUESTED",id,learning.mapper.createObjectNode().put("members",count));
      return Map.of("datasetId",id,"jobId",job);
    });
  }
  public static String split(String scenarioGroup) {
    int bucket=Integer.parseInt(LearningService.hash(scenarioGroup).substring(0,6),16)%100;
    return bucket<80?"train":bucket<90?"validation":"test";
  }
  public List<Map<String,Object>> list(){return learning.rows("SELECT id,name,status,manifest,error,created_at FROM learning_datasets ORDER BY created_at DESC LIMIT 100");}
  public Map<String,Object> detail(UUID id){var data=learning.one("SELECT id,name,status,manifest,error,created_at FROM learning_datasets WHERE id=?",id);data.put("members",learning.rows("SELECT review_id,revision,scenario_group,split,content_hash FROM learning_dataset_members WHERE dataset_id=? ORDER BY review_id",id));return data;}
  public byte[] download(UUID id) {
    if(!learning.settings().exportEnabled())throw new ApiException("LEARNING_DISABLED","Dataset export is disabled",409);
    return learning.tx.execute(status->{
      lockWebEligibility();
      var data=learning.one("SELECT * FROM learning_datasets WHERE id=? FOR UPDATE",id);
      verifyCurrent(id);
      if(!"COMPLETE".equals(data.get("status")))throw new ApiException("DATASET_NOT_READY","Dataset is not ready for download",409);
      try {
        Path artifact=artifact(id);
        if(!artifact.toString().equals(data.get("artifactPath")))throw new IOException("Artifact path mismatch");
        if(Files.size(artifact)>64L*1024*1024)throw new IOException("Artifact exceeds download limit");
        byte[] bytes=Files.readAllBytes(artifact);
        var manifest=(JsonNode)data.get("manifest");
        if(!sha(bytes).equals(manifest.path("archiveSha256").asText()))throw new IOException("Artifact checksum mismatch");
        return bytes;
      }catch(IOException failure){throw new ApiException("DATASET_ARTIFACT_ERROR","Dataset artifact is unavailable or failed checksum validation",409);}
    });
  }
  void verifyCurrent(UUID id) {
    Boolean revoked=learning.jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM learning_dataset_members m JOIN learning_reviews r ON r.id=m.review_id JOIN learning_cases c ON c.id=r.case_id WHERE m.dataset_id=? AND (r.status<>'APPROVED' OR NOT r.exportable OR r.revision<>m.revision OR c.benchmark OR c.held_out OR NOT ("+DIRECT_CAPTURE_SQL+") OR NOT ("+LearningService.WEB_SOURCE_ELIGIBILITY_SQL+")))",Boolean.class,id);
    if(Boolean.TRUE.equals(revoked))throw new ApiException("DATASET_REVOKED","Dataset review or capture eligibility changed; rebuild before export or training",409);
  }
  /** Web review changes take the epoch exclusively before changing dependent datasets. */
  private void lockWebEligibility() { learning.jdbc.queryForList("SELECT id FROM web_dependency_epoch WHERE id=1 FOR SHARE"); }
  @Scheduled(fixedDelayString="${HMJAI_LEARNING_POLL_MS:2000}")
  public void poll() {
    if(!learning.settings().exportEnabled())return;
    jobs.claim("EXPORT").ifPresent(this::export);
  }
  public void export(LearningJobs.Lease job) {
    Path temporary=null;
    try {
      verifyCurrent(job.datasetId());
      learning.jdbc.update("UPDATE learning_datasets SET status='RUNNING' WHERE id=? AND status<>'REVOKED'",job.datasetId());
      var rows=learning.rows("SELECT m.*,c.id AS case_id,c.request_id,c.conversation_id,c.snapshot,c.output AS original_output,c.output_schema,c.output_format,c.model_version,c.prompt_version FROM learning_dataset_members m JOIN learning_reviews r ON r.id=m.review_id JOIN learning_cases c ON c.id=r.case_id WHERE m.dataset_id=? ORDER BY m.scenario_group,m.content_hash",job.datasetId());
      Map<String,byte[]> files=new LinkedHashMap<>();Map<String,Object> checksums=new TreeMap<>(),counts=new TreeMap<>();
      for(String split:List.of("train","validation","test")) {
        StringBuilder lines=new StringBuilder();int count=0;
        for(var row:rows)if(split.equals(row.get("split"))){lines.append(learning.json(row.get("example"))).append('\n');count++;}
        byte[] bytes=lines.toString().getBytes(StandardCharsets.UTF_8);files.put(split+".jsonl",bytes);checksums.put(split+".jsonl",sha(bytes));counts.put(split,count);
      }
      var members=rows.stream().map(this::memberProvenance).toList();
      Map<String,Object> manifest=new LinkedHashMap<>();manifest.put("version",1);manifest.put("datasetId",job.datasetId());manifest.put("format","chat-messages-jsonl");manifest.put("splitPolicy","sha256(scenarioGroup) modulo 100: 80/10/10");manifest.put("counts",counts);manifest.put("checksums",checksums);manifest.put("members",members);
      files.put("manifest.json",learning.json(manifest).getBytes(StandardCharsets.UTF_8));
      var bytes=new ByteArrayOutputStream();
      try(var zip=new ZipOutputStream(bytes,StandardCharsets.UTF_8)) {for(var entry:files.entrySet()){var item=new ZipEntry(entry.getKey());item.setTime(0);zip.putNextEntry(item);zip.write(entry.getValue());zip.closeEntry();}}
      if(bytes.size()>64*1024*1024)throw new IOException("Dataset exceeds 64 MiB export limit");
      Files.createDirectories(root);temporary=Files.createTempFile(root,".dataset-",".tmp");Files.write(temporary,bytes.toByteArray());
      if(!jobs.renew(job))throw new IOException("Job lease expired");
      Path ready=temporary;
      learning.tx.executeWithoutResult(status->{
        lockWebEligibility();
        // Lock in the same order as moderation, then fence publication with the current job token.
        learning.rows("SELECT r.id FROM learning_reviews r JOIN learning_dataset_members m ON m.review_id=r.id WHERE m.dataset_id=? ORDER BY r.id FOR UPDATE OF r",job.datasetId());
        verifyCurrent(job.datasetId());
        if(!jobs.renew(job))throw new IllegalStateException("Export lease lost");
        try {Files.move(ready,artifact(job.datasetId()),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(IOException e){throw new java.io.UncheckedIOException(e);}
        manifest.put("archiveSha256",sha(bytes.toByteArray()));
        learning.jdbc.update("UPDATE learning_datasets SET status='COMPLETE',artifact_path=?,manifest=?::jsonb,error=NULL WHERE id=? AND status<>'REVOKED'",artifact(job.datasetId()).toString(),learning.json(manifest),job.datasetId());
        if(!jobs.complete(job))throw new IllegalStateException("Export lease lost");
      });
    }catch(Exception failure){
      // Do not leak file paths, chat content or credentials into the job feed.
      String reason=failure instanceof ApiException api?api.getMessage():"Dataset export failed; verify the artifact directory and retry";
      if(jobs.fail(job,reason,true))learning.jdbc.update("UPDATE learning_datasets SET status=?,error=? WHERE id=? AND status<>'REVOKED'",job.attempts()<5?"QUEUED":"FAILED",reason,job.datasetId());
    }finally{if(temporary!=null)try{Files.deleteIfExists(temporary);}catch(IOException ignored){}}
  }
  private Path artifact(UUID id){return root.resolve(id+".zip");}
  /** Keep the training messages clean while making each accepted revision independently traceable. */
  private Map<String,Object> memberProvenance(Map<String,Object> row) {
    Map<String,Object> member=new LinkedHashMap<>();
    for(String field:List.of("reviewId","revision","scenarioGroup","split","caseId","requestId","conversationId","modelVersion","promptVersion","outputFormat"))member.put(field,row.get(field));
    member.put("sha256",row.get("contentHash"));
    member.put("outputSchema",row.get("outputSchema"));
    member.put("schemaSha256",LearningService.hash(learning.json(row.get("outputSchema"))));
    member.put("snapshotSha256",LearningService.hash(learning.json(row.get("snapshot"))));
    member.put("originalOutputSha256",LearningService.hash(learning.json(row.get("originalOutput"))));
    JsonNode snapshot=(JsonNode)row.get("snapshot");
    member.put("provenance",snapshot.has("provenance")?snapshot.get("provenance"):learning.mapper.createObjectNode());
    return member;
  }
  private static String sha(byte[] value){try{return HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(value));}catch(Exception e){throw new IllegalStateException(e);}}
}
