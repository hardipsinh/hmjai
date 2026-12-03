package com.hmjai.learning;

import static org.assertj.core.api.Assertions.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import com.fasterxml.jackson.databind.ObjectMapper;

class TrainingRuntimeTest {
  @TempDir Path root;
  @Test void missingOptionalEnvironmentIsReportedWithoutLaunchingAnything() {
    var runtime=new TrainingRuntime(new ObjectMapper(),"","","","",root.toString(),7200);
    var state=runtime.readiness(true);
    assertThat(state.ready()).isFalse();assertThat(state.reasons()).isNotEmpty();
    assertThat(runtime.readiness(false).enabled()).isFalse();
  }
  @Test void runnerMustHaveAnExplicitMatchingSha256() throws Exception {
    Path python=Files.writeString(root.resolve("python.exe"),"not executable");
    Path runner=Files.writeString(root.resolve("runner.py"),"print('untrusted')");
    Path environment=Files.writeString(root.resolve("environment.json"),"{\"version\":1}");
    var runtime=new TrainingRuntime(new ObjectMapper(),python.toString(),runner.toString(),environment.toString(),"0".repeat(64),root.toString(),7200);
    assertThat(runtime.readiness(true).reasons()).anyMatch(reason->reason.contains("checksum"));
  }
  @Test void reclaimedLeasesUseSeparateArtifactAndResultDirectories() throws Exception {
    var runtime=new TrainingRuntime(new ObjectMapper(),"","","","",root.toString(),7200);
    var job=java.util.UUID.randomUUID();Path old=runtime.directory(job,java.util.UUID.randomUUID()),current=runtime.directory(job,java.util.UUID.randomUUID());
    Files.writeString(old.resolve("result.json"),"old worker result");
    assertThat(current).isNotEqualTo(old);assertThat(current).startsWith(runtime.directory(job));
    assertThat(Files.exists(current.resolve("result.json"))).isFalse();
  }
}
