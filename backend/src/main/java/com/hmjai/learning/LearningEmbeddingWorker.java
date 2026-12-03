package com.hmjai.learning;

import com.hmjai.knowledge.EmbeddingClient;
import java.time.Instant;
import java.util.UUID;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Index approved examples once; vector availability never grants approval or semantic replay. */
@Component
public class LearningEmbeddingWorker {
  private final LearningService learning;private final LearningJobs jobs;private final EmbeddingClient embeddings;
  public LearningEmbeddingWorker(LearningService learning,LearningJobs jobs,EmbeddingClient embeddings){this.learning=learning;this.jobs=jobs;this.embeddings=embeddings;}
  @Scheduled(fixedDelayString="${HMJAI_LEARNING_EMBED_POLL_MS:5000}")
  public void poll(){if(learning.settings().reviewEnabled() && learning.settings().examplesEnabled())jobs.claim("EMBED").ifPresent(this::process);}
  public void process(LearningJobs.Lease job){
    try{
      UUID id=UUID.fromString(job.payload().path("reviewId").asText());long revision=job.payload().path("revision").asLong();
      var rows=learning.rows("SELECT c.snapshot,r.output FROM learning_reviews r JOIN learning_cases c ON c.id=r.case_id WHERE r.id=? AND r.revision=? AND r.status='APPROVED' AND NOT c.benchmark AND NOT c.held_out",id,revision);
      if(rows.isEmpty()){jobs.complete(job);return;}
      String input=rows.getFirst().get("snapshot")+"\n"+rows.getFirst().get("output");if(input.length()>8000)input=input.substring(0,8000);
      var embedded=embeddings.embed(input,Instant.now().plusSeconds(5));
      if(embedded.isEmpty()){jobs.fail(job,"Local embedding runtime unavailable; lexical examples remain available",true);return;}
      String vector=LearningService.vector(embedded.get());
      learning.tx.executeWithoutResult(status->{
        if(!jobs.renew(job))return;
        learning.jdbc.update("UPDATE learning_reviews SET embedding=?::vector WHERE id=? AND revision=? AND status='APPROVED'",vector,id,revision);
        if(!jobs.complete(job))throw new IllegalStateException("Embedding lease expired");
      });
    }catch(Exception failure){jobs.fail(job,"Could not index approved example; lexical fallback remains available",true);}
  }
}
