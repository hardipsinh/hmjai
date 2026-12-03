package com.hmjai;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;

class InferenceTest {
  @Test
  void templateAndTokenizerUseTheInternalBearerSecret() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    for (String path : List.of("/apply-template", "/tokenize"))
      server.createContext(
          path,
          exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (!("Bearer " + RuntimeAccess.apiKey())
                .equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
              exchange.sendResponseHeaders(401, -1);
              exchange.close();
              return;
            }
            byte[] body =
                (path.equals("/apply-template")
                        ? "{\"prompt\":\"rendered\"}"
                        : "{\"tokens\":[1,2,3]}")
                    .getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
          });
    server.start();
    try {
      var properties = new AppProperties();
      properties.setLlamaUrl("http://127.0.0.1:" + server.getAddress().getPort());
      var actual =
          new LlamaClient(new ObjectMapper(), properties)
              .promptTokens(
                  List.of(Map.of("role", "user", "content", "Hello")), new Cancellation());
      assertThat(actual).hasValue(3);
      assertThat(RuntimeAccess.apiKey().matches("[a-f0-9]{64}")).isTrue();
      var rejected =
          java.net.http.HttpClient.newHttpClient()
              .send(
                  java.net.http.HttpRequest.newBuilder(
                          java.net.URI.create(properties.getLlamaUrl() + "/tokenize"))
                      .header("Authorization", "Bearer incorrect")
                      .POST(java.net.http.HttpRequest.BodyPublishers.ofString("{}"))
                      .build(),
                  java.net.http.HttpResponse.BodyHandlers.discarding());
      assertThat(rejected.statusCode()).isEqualTo(401);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void inferenceUsesTheRemainingDeadlineRatherThanStartingAnotherTimeout() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.setExecutor(java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
    server.createContext(
        "/v1/chat/completions",
        exchange -> {
          exchange.getRequestBody().readAllBytes();
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0);
          try {
            Thread.sleep(2000);
          } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
          } finally {
            exchange.close();
          }
        });
    server.start();
    try {
      var properties = new AppProperties();
      properties.setLlamaUrl("http://127.0.0.1:" + server.getAddress().getPort());
      var client = new LlamaClient(new ObjectMapper(), properties);
      var cancellation = new Cancellation(java.time.Duration.ofMillis(400));
      Thread.sleep(200);
      long started = System.nanoTime();
      assertThatThrownBy(
              () ->
                  client.complete(
                      List.of(Map.of("role", "user", "content", "hi")),
                      null,
                      cancellation,
                      ignored -> {}))
          .isInstanceOfSatisfying(
              ApiException.class,
              error -> {
                assertThat(error.code).isEqualTo("TIMEOUT");
                assertThat(error.status).isEqualTo(504);
              });
      assertThat(java.util.concurrent.TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started))
          .isLessThan(1000);
    } finally {
      server.stop(0);
    }
  }

  @Test
  void streamsTokensFromRealHttpSseEndpoint() throws Exception {
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/v1/chat/completions",
        exchange -> {
          var request = new String(exchange.getRequestBody().readAllBytes());
          assertThat(request).contains("\"stream\":true", "enable_thinking");
          if (!("Bearer " + RuntimeAccess.apiKey())
              .equals(exchange.getRequestHeaders().getFirst("Authorization"))) {
            exchange.sendResponseHeaders(401, -1);
            exchange.close();
            return;
          }
          var body =
              "data: {\"choices\":[{\"delta\":{\"content\":\"Hello\"}}]}\n\n"
                  + "data: {\"choices\":[{\"delta\":{\"content\":\" world\"}}]}\n\n"
                  + "data: [DONE]\n\n";
          exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
          exchange.sendResponseHeaders(200, 0);
          exchange.getResponseBody().write(body.getBytes());
          exchange.close();
        });
    server.start();
    try {
      var properties = new AppProperties();
      properties.setLlamaUrl("http://127.0.0.1:" + server.getAddress().getPort());
      var tokens = new CopyOnWriteArrayList<String>();
      var output =
          new LlamaClient(new ObjectMapper(), properties)
              .complete(
                  List.of(Map.of("role", "user", "content", "hi")),
                  null,
                  new Cancellation(),
                  tokens::add);
      assertThat(output).isEqualTo("Hello world");
      assertThat(tokens).containsExactly("Hello", " world");
    } finally {
      server.stop(0);
    }
  }

  @Test
  void boundedAdmissionRejectsBeyondConfiguredCapacity() {
    var gate = new InferenceGate(1, 1);
    try (var active = gate.enter(new Cancellation())) {
      assertThat(gate.active()).isEqualTo(1);
      var cancellation = new Cancellation();
      cancellation.cancel();
      assertThatThrownBy(() -> gate.enter(cancellation)).isInstanceOf(ApiException.class);
    }
    assertThat(gate.active()).isZero();
  }
}
