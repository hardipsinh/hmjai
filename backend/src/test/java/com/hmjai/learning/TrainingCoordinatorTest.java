package com.hmjai.learning;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import com.fasterxml.jackson.databind.*;
import com.hmjai.*;
import com.hmjai.knowledge.EmbeddingClient;
import com.hmjai.security.Actor;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.*;

class TrainingCoordinatorTest {
  ObjectMapper mapper=new ObjectMapper();LearningService learning;LearningJobs jobs;LearningDatasets datasets;TrainingRuntime runtime;TrainingCoordinator training;
  UUID dataset=UUID.randomUUID();Actor admin=new Actor(Actor.ADMIN_ID,"admin","ADMIN");
  @BeforeEach void setup(){
    var manager=mock(PlatformTransactionManager.class);when(manager.getTransaction(any())).thenReturn(mock(TransactionStatus.class));
    learning=spy(new LearningService(mock(JdbcTemplate.class),mapper,manager,new SchemaGuard(mapper),mock(EmbeddingClient.class)));
    doReturn(new LearningService.Settings(true,true,true,true,true)).when(learning).settings();
    jobs=mock(LearningJobs.class);datasets=mock(LearningDatasets.class);runtime=mock(TrainingRuntime.class);
    when(runtime.readiness(true)).thenReturn(new TrainingRuntime.Readiness(true,true,List.of(),List.of("TRAIN","CONVERT","EVALUATE")));
    when(datasets.detail(dataset)).thenReturn(Map.of("status","COMPLETE"));
    training=new TrainingCoordinator(learning,jobs,datasets,runtime);
  }
  @AfterEach void close(){training.close();}
  JsonNode body(String type){return mapper.createObjectNode().put("type",type).put("datasetId",dataset.toString());}
  @Test void ordinaryUsersAndMissingOptionalEnvironmentCannotEnqueue(){
    assertThatThrownBy(()->training.enqueue(new Actor(UUID.randomUUID(),"owner","USER"),body("TRAIN"))).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.status).isEqualTo(403));
    when(runtime.readiness(true)).thenReturn(new TrainingRuntime.Readiness(true,false,List.of("Missing Python"),List.of()));
    assertThatThrownBy(()->training.enqueue(admin,body("TRAIN"))).isInstanceOfSatisfying(ApiException.class,error->assertThat(error.status).isEqualTo(409));verifyNoInteractions(jobs);
  }
  @Test void jobRequestsCannotSpecifyExecutablesOrUnverifiedParents(){
    var arbitrary=mapper.createObjectNode().put("type","TRAIN").put("datasetId",dataset.toString()).put("command","cmd.exe");
    assertThatThrownBy(()->training.enqueue(admin,arbitrary)).isInstanceOf(ApiException.class);
    UUID parent=UUID.randomUUID();when(jobs.detail(parent)).thenReturn(Map.of("datasetId",dataset,"status","COMPLETE","type","TRAIN","payload",mapper.createObjectNode()));
    var convert=mapper.createObjectNode().put("type","CONVERT").put("datasetId",dataset.toString()).put("parentJobId",parent.toString());
    assertThatThrownBy(()->training.enqueue(admin,convert)).isInstanceOf(ApiException.class);verify(jobs,never()).enqueue(any(),any(),any());
  }
  @Test void validRequestContainsOnlyServerConstructedJobPayload(){
    UUID id=UUID.randomUUID();when(jobs.enqueue(eq("TRAIN"),eq(dataset),any())).thenReturn(id);
    assertThat(training.enqueue(admin,body("TRAIN"))).isEqualTo(id);
    var capture=org.mockito.ArgumentCaptor.forClass(JsonNode.class);verify(jobs).enqueue(eq("TRAIN"),eq(dataset),capture.capture());
    assertThat(capture.getValue().size()).isEqualTo(1);assertThat(capture.getValue().path("requestedBy").asText()).isEqualTo(admin.id().toString());
  }
}
