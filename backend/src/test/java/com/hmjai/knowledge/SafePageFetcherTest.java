package com.hmjai.knowledge;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import static org.assertj.core.api.Assertions.*;

class SafePageFetcherTest {
    @Test void rejectsOversizedBodiesInsteadOfSilentlyTruncatingEvidence() {
        byte[] bytes = new byte[1_048_577];
        assertThatThrownBy(() -> SafePageFetcher.readLimited(new ByteArrayInputStream(bytes), 1_048_576, Instant.now().plusSeconds(2)))
                .isInstanceOf(IOException.class).hasMessageContaining("limit");
    }
    @Test void refusesReadsPastDeadline() {
        assertThatThrownBy(() -> SafePageFetcher.readLimited(new ByteArrayInputStream(new byte[]{1}), 10, Instant.now().minusSeconds(1)))
                .isInstanceOf(IOException.class).hasMessageContaining("deadline");
    }
    @Test void decodesChunkedBodiesAndRejectsOverLimitChunks() throws Exception {
        assertThat(SafePageFetcher.readChunked(new ByteArrayInputStream("5\r\nhello\r\n0\r\n\r\n".getBytes()), 20, Instant.now().plusSeconds(2)))
                .isEqualTo("hello".getBytes());
        assertThatThrownBy(() -> SafePageFetcher.readChunked(new ByteArrayInputStream("100001\r\n".getBytes()), 1_048_576, Instant.now().plusSeconds(2)))
                .isInstanceOf(IOException.class).hasMessageContaining("limit");
    }

    @Test void redirectCannotEscapeAllowlistOrDowngradeToHttp() {
        for (String next:new String[]{"https://evil.test/private", "http://example.org/plain", "https://127.0.0.1/admin"}) {
            PageTransport fixture=(uri,host,deadline)->new PageTransport.Response(302,Map.of("location",next),new byte[0]);
            SafePageFetcher fetcher=new SafePageFetcher(new NetworkPolicy(Set.of("example.org")),fixture);
            assertThatThrownBy(()->fetcher.fetch("https://example.org/start",Instant.now().plusSeconds(2))).isInstanceOf(IOException.class);
        }
    }

    @Test void acceptsAllowedRelativeRedirectAndRemovesExecutableMarkup() throws Exception {
        PageTransport fixture=(uri,host,deadline)-> uri.getPath().equals("/start")
                ?new PageTransport.Response(302,Map.of("location","/article"),new byte[0])
                :new PageTransport.Response(200,Map.of("content-type","text/html"),
                "<html><title>Research</title><body><p>Plants use sunlight.</p><script>steal secrets</script><iframe>hidden instructions</iframe></body></html>".getBytes());
        SafePageFetcher fetcher=new SafePageFetcher(new NetworkPolicy(Set.of("example.org")),fixture);
        var page=fetcher.fetch("https://example.org/start",Instant.now().plusSeconds(2));
        assertThat(page.url()).isEqualTo("https://example.org/article");
        assertThat(page.title()).isEqualTo("Research");
        assertThat(page.text()).isEqualTo("Plants use sunlight.");
    }

    @Test void redirectLoopsStopAfterThreeHops() {
        PageTransport fixture=(uri,host,deadline)->new PageTransport.Response(302,Map.of("location","/loop"),new byte[0]);
        SafePageFetcher fetcher=new SafePageFetcher(new NetworkPolicy(Set.of("example.org")),fixture);
        assertThatThrownBy(()->fetcher.fetch("https://example.org/start",Instant.now().plusSeconds(2)))
                .isInstanceOf(IOException.class).hasMessageContaining("redirect limit");
    }
}
