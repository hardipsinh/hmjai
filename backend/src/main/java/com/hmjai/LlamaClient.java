package com.hmjai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import org.springframework.stereotype.Component;

@Component
public class LlamaClient {
  private final ObjectMapper mapper;
  private final AppProperties properties;
  private final com.hmjai.embedded.EmbeddedRuntime embedded;
  private final HttpClient http =
      HttpClient.newBuilder()
          .connectTimeout(Duration.ofSeconds(5))
          .version(HttpClient.Version.HTTP_1_1)
          .build();

  public LlamaClient(ObjectMapper mapper, AppProperties properties) {
    this(mapper,properties,null);
  }

  @org.springframework.beans.factory.annotation.Autowired
  public LlamaClient(ObjectMapper mapper, AppProperties properties, com.hmjai.embedded.EmbeddedRuntime embedded) {
    this.mapper = mapper;
    this.properties = properties;
    this.embedded = embedded;
  }

  public boolean available() {
    if(properties.getRuntimeMode().equals("EMBEDDED")) return embedded!=null && embedded.available();
    try {
      return http.send(
                  HttpRequest.newBuilder(URI.create(properties.getLlamaUrl() + "/health"))
                      .timeout(Duration.ofSeconds(2))
                      .GET()
                      .build(),
                  HttpResponse.BodyHandlers.discarding())
              .statusCode()
          == 200;
    } catch (Exception e) {
      return false;
    }
  }

  public OptionalInt promptTokens(List<Map<String, String>> messages, Cancellation cancellation) {
    if(properties.getRuntimeMode().equals("EMBEDDED")) {
      cancellation.check();
      return OptionalInt.of(embedded.promptTokens(messages));
    }
    try {
      var template =
          postJson(
              "/apply-template",
              Map.of(
                  "messages",
                  messages,
                  "add_generation_prompt",
                  true,
                  "chat_template_kwargs",
                  Map.of("enable_thinking", false)),
              cancellation);
      if (!template.path("prompt").isTextual()) return OptionalInt.empty();
      var tokens =
          postJson(
              "/tokenize",
              Map.of("content", template.path("prompt").asText(), "add_special", true),
              cancellation);
      return tokens.path("tokens").isArray()
          ? OptionalInt.of(tokens.path("tokens").size())
          : OptionalInt.empty();
    } catch (Exception e) {
      cancellation.check();
      return OptionalInt.empty();
    }
  }

  private JsonNode postJson(String path, Object body, Cancellation cancellation) throws Exception {
    var request =
        HttpRequest.newBuilder(URI.create(properties.getLlamaUrl() + path))
            .timeout(Duration.ofMillis(Math.min(3000, cancellation.remainingMillis())))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer " + RuntimeAccess.apiKey())
            .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
            .build();
    var pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    cancellation.resource(() -> pending.cancel(true));
    var response =
        pending.get(Math.min(3000, cancellation.remainingMillis()), TimeUnit.MILLISECONDS);
    cancellation.check();
    if (response.statusCode() != 200) throw new IOException("Tokenizer unavailable");
    return mapper.readTree(response.body());
  }

  public String complete(
      List<Map<String, String>> messages,
      JsonNode schema,
      Cancellation cancellation,
      Consumer<String> tokens) {
    return complete(messages, schema, cancellation, tokens, properties.getMaxTokens());
  }

  public String complete(
      List<Map<String, String>> messages,
      JsonNode schema,
      Cancellation cancellation,
      Consumer<String> tokens,
      int maxOutputTokens) {
    cancellation.check();
    if(properties.getRuntimeMode().equals("EMBEDDED"))
      return embedded.complete(messages,schema,cancellation,maxOutputTokens,tokens);
    var body = new LinkedHashMap<String, Object>();
    body.put("messages", messages);
    body.put("stream", true);
    body.put("temperature", 0);
    body.put("seed", 42);
    body.put("max_tokens", maxOutputTokens);
    body.put("chat_template_kwargs", Map.of("enable_thinking", false));
    body.put("cache_prompt", true);
    if (schema != null)
      body.put(
          "response_format",
          Map.of(
              "type",
              "json_schema",
              "json_schema",
              Map.of("name", "answer", "strict", true, "schema", schema)));
    try {
      var request =
          HttpRequest.newBuilder(URI.create(properties.getLlamaUrl() + "/v1/chat/completions"))
              .timeout(cancellation.remaining())
              .header("Content-Type", "application/json")
              .header("Authorization", "Bearer " + RuntimeAccess.apiKey())
              .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
              .build();
      var pending = http.sendAsync(request, HttpResponse.BodyHandlers.ofInputStream());
      cancellation.resource(() -> pending.cancel(true));
      var response = pending.get(cancellation.remainingMillis(), TimeUnit.MILLISECONDS);
      try (var stream = response.body()) {
        cancellation.resource(stream);
        if (response.statusCode() != 200)
          throw new ApiException(
              "RUNTIME_ERROR",
              "Local inference server returned HTTP " + response.statusCode(),
              503);
        var reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8));
        var output = new StringBuilder();
        String line;
        boolean done = false;
        while ((line = reader.readLine()) != null) {
          cancellation.check();
          if (!line.startsWith("data:")) continue;
          String data = line.substring(5).trim();
          if (data.equals("[DONE]")) {
            done = true;
            break;
          }
          if (data.isBlank()) continue;
          var event = mapper.readTree(data);
          if (event.has("error"))
            throw new ApiException("RUNTIME_ERROR", "Local runtime rejected inference", 503);
          var choice = event.path("choices").path(0);
          String text = choice.path("delta").path("content").asText("");
          if (!text.isEmpty()) {
            output.append(text);
            if (output.length() > 100000)
              throw new ApiException("OUTPUT_LIMIT", "Inference output limit exceeded", 502);
            tokens.accept(text);
          }
          if (schema == null && "length".equals(choice.path("finish_reason").asText()))
            throw new ApiException(
                "OUTPUT_TRUNCATED",
                "Response exceeded the configured output token limit. Request a shorter answer.",
                422);
          if (!choice.path("finish_reason").isMissingNode()
              && !choice.path("finish_reason").isNull()) done = true;
        }
        cancellation.check();
        if (!done || output.isEmpty())
          throw new ApiException(
              "INCOMPLETE_OUTPUT", "Local inference ended without a completed response", 502);
        return output.toString();
      }
    } catch (ApiException e) {
      throw e;
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException("CANCELLED", "Inference interrupted", 499);
    } catch (Exception e) {
      if (e instanceof TimeoutException
          || e instanceof HttpTimeoutException
          || (e.getCause() instanceof HttpTimeoutException)) {
        cancellation.timeout();
      }
      cancellation.check();
      throw new ApiException("RUNTIME_UNAVAILABLE", "Local inference runtime is unavailable", 503);
    }
  }
}
