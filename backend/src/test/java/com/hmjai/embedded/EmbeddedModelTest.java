package com.hmjai.embedded;

import com.hmjai.*;
import com.hmjai.admin.AdminSettings;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import static org.assertj.core.api.Assertions.*;

class EmbeddedModelTest {
  @Test void utf8TokenBoundariesPreserveUnicode() {
    var stream=new Utf8Stream();var bytes="नमस्ते 世界 😀".getBytes(StandardCharsets.UTF_8);
    var result=new StringBuilder();
    for(byte value:bytes) result.append(stream.accept(new byte[]{value},false));
    result.append(stream.accept(new byte[0],true));
    assertThat(result.toString()).isEqualTo("नमस्ते 世界 😀");
  }
  @Test void rejectsIncompleteUtf8AtEnd() {
    var stream=new Utf8Stream();stream.accept(new byte[]{(byte)0xe2},false);
    assertThatThrownBy(()->stream.accept(new byte[0],true)).isInstanceOf(IllegalStateException.class);
  }
  @Test void cAbiLayoutsMatchPinnedWindowsX64Header() {
    assertThat(LlamaNative.MODEL_PARAMS.byteSize()).isEqualTo(80);
    assertThat(LlamaNative.CONTEXT_PARAMS.byteSize()).isEqualTo(168);
    assertThat(LlamaNative.BATCH.byteSize()).isEqualTo(56);
  }
  @Test @EnabledIfEnvironmentVariable(named="HMJAI_NATIVE_TESTS",matches="true")
  void actualGgufsGenerateEmbedCancelAndRecoverWithoutHttp() {
    var root=java.nio.file.Path.of("..").toAbsolutePath().normalize();
    var settings=new AdminSettings("", "D:/Development/models/hmjai/Qwen3-4B-Instruct-2507-Q4_K_M.gguf",
        "D:/Development/models/hmjai/bge-small-en-v1.5-Q8_0.gguf",4096,128,8,120,"EMBEDDED",root.resolve(".local/tools/llama-b11960"+("true".equals(System.getenv("HMJAI_GPU_TESTS"))?"-vulkan":"")).toString());
    try(var chat=new EmbeddedModel(settings,false,Instant.now().plusSeconds(120))) {
      var messages=List.of(Map.of("role","user","content","Reply with exactly: Embedded model works."));
      assertThat(chat.promptTokens(messages)).isPositive();
      var budget=new Cancellation();
      String first;
      try {
        first=chat.generate(messages,null,budget,64,ignored->{});
        assertThat(first).contains("Embedded model works");
        assertThat(budget.metrics().snapshot()).containsKeys("promptTokens","outputTokens","promptMs","decodeMs");
      }
      finally { budget.release(); }
      var repeated=new Cancellation();
      try {
        assertThat(chat.generate(messages,null,repeated,64,ignored->{})).isEqualTo(first);
        assertThat(repeated.metrics().snapshot().get("reusedPromptTokens")).isPositive();
      } finally { repeated.release(); }
      var changed=new Cancellation();
      try {
        assertThat(chat.generate(List.of(Map.of("role","user","content","Reply with exactly: Separate request.")),null,changed,64,ignored->{}))
            .contains("Separate request").doesNotContain("Embedded model works");
      } finally { changed.release(); }
      var cancelled=new Cancellation();
      try {
        assertThatThrownBy(()->chat.generate(List.of(Map.of("role","user","content","Write a detailed essay about architecture.")),null,cancelled,128,text->cancelled.cancel()))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code).isEqualTo("CANCELLED"));
      } finally { cancelled.release(); }
      var retry=new Cancellation();
      try { assertThat(chat.generate(messages,null,retry,64,ignored->{})).contains("Embedded model works"); }
      finally { retry.release(); }
      assertThat(retry.metrics().snapshot().get("reusedPromptTokens")).isZero();
    }
    try(var embeddings=new EmbeddedModel(settings,true,Instant.now().plusSeconds(120))) {
      var vector=embeddings.embed("Java virtual threads improve concurrent I/O workloads.",Instant.now().plusSeconds(10));
      double norm=0;for(float value:vector) norm+=value*value;
      assertThat(vector).hasSize(384);
      assertThat(norm).isCloseTo(1,within(0.0001));
    }
  }
  @Test @EnabledIfEnvironmentVariable(named="HMJAI_GPU_TESTS",matches="true")
  void actualIntelVulkanGeneratesCancelsAndRecovers() {
    var root=java.nio.file.Path.of("..").toAbsolutePath().normalize();
    var settings=new AdminSettings("", "D:/Development/models/hmjai/Qwen3-4B-Instruct-2507-Q4_K_M.gguf",
        "",4096,128,8,120,"EMBEDDED",root.resolve(".local/tools/llama-b11960-vulkan").toString(),24,"VULKAN",99,"Vulkan0");
    try(var chat=new EmbeddedModel(settings,false,Instant.now().plusSeconds(120))) {
      var messages=List.of(Map.of("role","user","content","Reply with exactly: Vulkan model works."));
      var first=new Cancellation();
      try { assertThat(chat.generate(messages,null,first,64,ignored->{})).contains("Vulkan model works"); }
      finally { first.release(); }
      var cancelled=new Cancellation();
      try {
        assertThatThrownBy(()->chat.generate(List.of(Map.of("role","user","content","Write a detailed essay about architecture.")),null,cancelled,128,text->cancelled.cancel()))
            .isInstanceOfSatisfying(ApiException.class,e->assertThat(e.code).isEqualTo("CANCELLED"));
      } finally { cancelled.release(); }
      var retry=new Cancellation();
      try { assertThat(chat.generate(messages,null,retry,64,ignored->{})).contains("Vulkan model works"); }
      finally { retry.release(); }
    }
  }
}
