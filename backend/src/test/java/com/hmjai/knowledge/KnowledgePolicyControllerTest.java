package com.hmjai.knowledge;

import com.hmjai.ApiErrors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.net.URI;
import java.util.*;
import static org.assertj.core.api.Assertions.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class KnowledgePolicyControllerTest {
  @Test void hostsCanBeReadAndSavedWithoutModelActivation() throws Exception {
    var policy = new NetworkPolicy("openjdk.org",mock(KnowledgePolicyRepository.class));
    var mvc = MockMvcBuilders.standaloneSetup(new KnowledgePolicyController(policy))
        .setControllerAdvice(new ApiErrors()).build();
    mvc.perform(get("/api/v1/admin/knowledge-policy"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.hosts").isArray());
    mvc.perform(put("/api/v1/admin/knowledge-policy").contentType("application/json")
        .content("{\"hosts\":[\"openjdk.org\",\"docs.spring.io\"]}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.hosts[0]").value("docs.spring.io"));
    assertThat(policy.validate(URI.create("https://docs.spring.io/page"))).isEqualTo("docs.spring.io");
    mvc.perform(put("/api/v1/admin/knowledge-policy").contentType("application/json")
        .content("{\"hosts\":[]}"))
        .andExpect(status().isOk());
    assertThatThrownBy(() -> policy.validate(URI.create("https://docs.spring.io/page")))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings={"{\"hosts\":[\"https://example.org/page\"]}",
      "{\"hosts\":[\"*.example.org\"]}","{\"hosts\":[\"127.0.0.1\"]}",
      "{\"hosts\":[123]}","{\"hosts\":null}","{\"hosts\":[\"-bad.example.org\"]}"})
  void invalidPolicyCannotReplaceTheWorkingList(String body) throws Exception {
    var policy=new NetworkPolicy("openjdk.org",mock(KnowledgePolicyRepository.class));
    MockMvcBuilders.standaloneSetup(new KnowledgePolicyController(policy))
        .setControllerAdvice(new ApiErrors()).build()
        .perform(put("/api/v1/admin/knowledge-policy").contentType("application/json").content(body))
        .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_KNOWLEDGE_POLICY"));
    assertThat(policy.hosts()).containsExactly("openjdk.org");
  }

  @Test void failedPersistenceKeepsTheActivePolicyAndSavedEmptyListOverridesEnvironment() {
    var repository=mock(KnowledgePolicyRepository.class);
    var policy=new NetworkPolicy("openjdk.org",repository);
    doThrow(new IllegalStateException("Database unavailable")).when(repository).save(anyList());
    assertThatThrownBy(() -> policy.save(List.of("docs.spring.io")))
        .isInstanceOf(IllegalStateException.class);
    assertThat(policy.hosts()).containsExactly("openjdk.org");
    when(repository.load()).thenReturn(Optional.of(List.of()));
    assertThat(new NetworkPolicy("openjdk.org",repository).hosts()).isEmpty();
  }
}
