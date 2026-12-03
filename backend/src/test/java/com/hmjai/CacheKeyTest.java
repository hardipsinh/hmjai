package com.hmjai;

import static org.assertj.core.api.Assertions.*;

import org.junit.jupiter.api.Test;

class CacheKeyTest {
  @Test
  void eachInferenceInputChangesTheCacheIdentity() {
    String original = CacheKey.of("history", "model", "prompt", "schema", "settings", "knowledge");
    for (int i = 0; i < 6; i++) {
      String[] values = {"history", "model", "prompt", "schema", "settings", "knowledge"};
      values[i] += "changed";
      assertThat(CacheKey.of(values)).isNotEqualTo(original);
    }
    assertThat(CacheKey.of("ab", "c")).isNotEqualTo(CacheKey.of("a", "bc"));
  }
}
