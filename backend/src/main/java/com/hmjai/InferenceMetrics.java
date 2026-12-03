package com.hmjai;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Request-local counters. Never estimate token counts from characters. */
public final class InferenceMetrics {
  private final Map<String, Long> values = new LinkedHashMap<>();
  public synchronized void add(String name, long value) { values.merge(name, value, Long::sum); }
  public void elapsed(String name, long startedNanos) {
    add(name, TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedNanos));
  }
  public synchronized Map<String, Long> snapshot() { return Map.copyOf(values); }
  public synchronized Map<String, Long> usage() {
    if (!values.containsKey("promptTokens")) return Map.of();
    long input = values.get("promptTokens"), output = values.getOrDefault("outputTokens", 0L);
    return Map.of("input_tokens", input, "output_tokens", output, "total_tokens", input + output);
  }
}
