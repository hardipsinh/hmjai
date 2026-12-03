package com.hmjai.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;

/** This client only contacts the fixed loopback local embedding runtime. */
@Component
public class EmbeddingClient {
    public static final String MODEL = "bge-small-en-v1.5";
    public static final int DIMENSIONS = 384;
    private final ObjectMapper mapper;
    private final URI endpoint;
    private com.hmjai.embedded.EmbeddedRuntime embedded;
    private com.hmjai.AppProperties properties;
    private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1))
            .followRedirects(HttpClient.Redirect.NEVER).build();

    public EmbeddingClient(ObjectMapper mapper) { this(mapper,URI.create("http://127.0.0.1:8082/v1/embeddings")); }

    @Autowired
    public EmbeddingClient(ObjectMapper mapper,com.hmjai.embedded.EmbeddedRuntime embedded,com.hmjai.AppProperties properties) {
        this(mapper);this.embedded=embedded;this.properties=properties;
    }

    EmbeddingClient(ObjectMapper mapper,URI endpoint) {
        if(!"http".equals(endpoint.getScheme()) || !"127.0.0.1".equals(endpoint.getHost())
                || endpoint.getPort()<1 || endpoint.getPort()>65535 || !"/v1/embeddings".equals(endpoint.getPath())
                || endpoint.getRawUserInfo()!=null || endpoint.getRawQuery()!=null || endpoint.getRawFragment()!=null)
            throw new IllegalArgumentException("Embedding runtime must be the loopback embedding endpoint");
        this.mapper=mapper;this.endpoint=endpoint;
    }

    public Optional<float[]> embed(String input, Instant deadline) {
        if(properties!=null && properties.getRuntimeMode().equals("EMBEDDED"))
            return embedded.embed(input,Instant.now().plusMillis(Math.max(0,Math.min(5000,Duration.between(Instant.now(),deadline).toMillis()))));
        long millis = Math.min(5_000, Duration.between(Instant.now(), deadline).toMillis());
        if (millis <= 0) return Optional.empty();
        try {
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofMillis(millis)).header("Content-Type", "application/json")
                    .header("Authorization","Bearer "+com.hmjai.RuntimeAccess.apiKey())
                    .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(Map.of("model", MODEL, "input", input))))
                    .build();
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 200 || response.body().length() > 100_000) return Optional.empty();
            JsonNode vector = mapper.readTree(response.body()).path("data").path(0).path("embedding");
            if (!vector.isArray() || vector.size() != DIMENSIONS) return Optional.empty();
            float[] values = new float[DIMENSIONS];
            for (int i = 0; i < values.length; i++) {
                if (!vector.get(i).isNumber()) return Optional.empty();
                values[i] = vector.get(i).floatValue();
            }
            return Optional.of(validate(values));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        } catch (Exception unavailable) {
            return Optional.empty();
        }
    }

    static float[] validate(float[] values) {
        if (values.length != DIMENSIONS) throw new IllegalArgumentException("Embedding must contain 384 dimensions");
        double norm = 0;
        for (float value : values) {
            if (!Float.isFinite(value)) throw new IllegalArgumentException("Embedding contains non-finite values");
            norm += (double) value * value;
        }
        if (norm == 0) throw new IllegalArgumentException("Embedding cannot be a zero vector");
        return values;
    }

    static String pgvector(float[] values) {
        validate(values);
        StringBuilder builder = new StringBuilder("[");
        for (int i = 0; i < values.length; i++) {
            if (i > 0) builder.append(',');
            builder.append(values[i]);
        }
        return builder.append(']').toString();
    }
}
