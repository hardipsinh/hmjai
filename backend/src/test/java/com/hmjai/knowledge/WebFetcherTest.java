package com.hmjai.knowledge;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WebFetcherTest {
    @Test void publicPolicyRejectsCredentialsPrivateNamesPortsAndBlockedSubdomains() {
        for(String url: List.of("http://example.org/a","https://127.0.0.1/a","https://[::1]/", "https://localhost/a", "https://a.local/a", "https://user@example.org/", "https://example.org:444/", "https://sub.blocked.org/a"))
            assertThatThrownBy(()->WebFetcher.validate(url,List.of("blocked.org"))).isInstanceOf(IllegalArgumentException.class);
        assertThat(WebFetcher.validate("https://example.org/article#section",List.of()).getHost()).isEqualTo("example.org");
    }
    @Test void redirectRevalidatesPublicPolicyAndNeverFollowsPrivateTarget() {
        var fetcher=new WebFetcher((uri,host,deadline)->new PageTransport.Response(302,Map.of("location","https://127.0.0.1/admin"),new byte[0]));
        assertThatThrownBy(()->fetcher.fetch("https://example.org/",Instant.now().plusSeconds(2),List.of())).isInstanceOf(IOException.class);
    }
    @Test void rejectsChallengeLoginAndBinaryPayloads() {
        for(String body:List.of("<title>Just a moment...</title><body>Checking your browser</body>","<body><form><input type=password></form>Sign in to continue</body>")) {
            var fetcher=new WebFetcher((uri,host,deadline)->new PageTransport.Response(200,Map.of("content-type","text/html"),body.getBytes()));
            assertThatThrownBy(()->fetcher.fetch("https://example.org/",Instant.now().plusSeconds(2),List.of())).isInstanceOf(WebFetcher.Unavailable.class);
        }
        var binary=new WebFetcher((uri,host,deadline)->new PageTransport.Response(200,Map.of("content-type","application/pdf"),new byte[]{1,2,3}));
        assertThatThrownBy(()->binary.fetch("https://example.org/",Instant.now().plusSeconds(2),List.of())).isInstanceOf(IOException.class);
    }
    @Test void extractsPassiveReadableArticleText() throws Exception {
        var fetcher=new WebFetcher((uri,host,deadline)->new PageTransport.Response(200,Map.of("content-type","text/html"),"<title>News</title><body><nav>menu</nav><main><p>Fresh public information.</p><script>run()</script></main></body>".getBytes()));
        assertThat(fetcher.fetch("https://example.org/",Instant.now().plusSeconds(2),List.of()).text()).isEqualTo("Fresh public information.");
    }
}
