package com.hmjai.knowledge;

import org.junit.jupiter.api.Test;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.RuntimeAccess;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import static org.assertj.core.api.Assertions.*;

class EmbeddingClientTest {
    @Test void refusesWrongDimensionsAndNonFiniteValues() {
        assertThatThrownBy(() -> EmbeddingClient.validate(new float[383])).isInstanceOf(IllegalArgumentException.class);
        float[] vector = new float[384];
        vector[5] = Float.NaN;
        assertThatThrownBy(() -> EmbeddingClient.validate(vector)).isInstanceOf(IllegalArgumentException.class);
        vector[5] = 1;
        assertThat(EmbeddingClient.validate(vector)).hasSize(384);
    }
    @Test void embeddingRuntimeRequiresBackendAccessKeyOnRealHttpRequests() throws Exception {
        var server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/v1/embeddings",exchange->{
            boolean authorized=("Bearer "+RuntimeAccess.apiKey()).equals(exchange.getRequestHeaders().getFirst("Authorization"));
            byte[] body=(authorized?"{\"data\":[{\"embedding\":[1"+",0".repeat(383)+"]}]}":"{\"error\":\"Unauthorized\"}").getBytes();
            exchange.sendResponseHeaders(authorized?200:401,body.length);
            try(var output=exchange.getResponseBody()) { output.write(body); }
        });
        server.start();
        try {
            var client=new EmbeddingClient(new ObjectMapper(),URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/v1/embeddings"));
            assertThat(client.embed("local evidence",Instant.now().plusSeconds(3))).isPresent();
        } finally { server.stop(0); }
    }
}
