package com.hmjai.knowledge;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WebSearchProviderTest {
    @Test void parsesDuckDuckGoLinksAndUnwrapsOnlyKnownProviderRedirects() {
        var links=WebSearchProvider.parseDuckDuckGo("<a class=result__a href='//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fa'>A</a><a class=result__a href='https://evil.org/l/?uddg=https%3A%2F%2Fexample.org'>B</a>");
        assertThat(links).extracting(WebSearchProvider.Result::url).containsExactly("https://example.org/a","https://evil.org/l/?uddg=https%3A%2F%2Fexample.org");
    }
    @Test void parsesBingRssAndDisablesExternalEntities() throws Exception {
        assertThat(WebSearchProvider.parseBing("<rss><channel><item><title>Article</title><link>https://example.org/a</link></item></channel></rss>"))
            .extracting(WebSearchProvider.Result::url).containsExactly("https://example.org/a");
        assertThatThrownBy(()->WebSearchProvider.parseBing("<!DOCTYPE rss [<!ENTITY x SYSTEM 'file:///secret'>]><rss><channel><item><link>&x;</link></item></channel></rss>"))
            .isInstanceOf(Exception.class);
    }
    @Test void providerFallsBackWhenDuckDuckGoChallenges() throws Exception {
        var fetcher=new WebFetcher((uri,host,deadline)->new PageTransport.Response(200,Map.of("content-type",host.equals("html.duckduckgo.com")?"text/html":"application/rss+xml"),(host.equals("html.duckduckgo.com")?"<body>Unfortunately, bots use DuckDuckGo too. Please complete the following challenge</body>":"<rss><channel><item><title>A</title><link>https://example.org/a</link></item></channel></rss>").getBytes()));
        var result=new WebSearchProvider(fetcher).search("latest news",Instant.now().plusSeconds(3),List.of("DUCKDUCKGO","BING"),List.of());
        assertThat(result.outcome()).isEqualTo("SUCCESS");
        assertThat(result.results()).hasSize(1);
    }
    @Test void queryIsNormalizedBoundedAndDoesNotIncludeExplicitUrls() {
        assertThat(WebSearchProvider.normalizeQuery("  find\n news https://example.org/private?q=x  ")).isEqualTo("find news");
        assertThat(WebSearchProvider.normalizeQuery("a".repeat(700))).hasSize(512);
    }
}
