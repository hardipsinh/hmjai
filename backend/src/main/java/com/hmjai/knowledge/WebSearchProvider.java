package com.hmjai.knowledge;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Component;
import org.xml.sax.InputSource;

/** Two passive, public, keyless search providers; snippets are never used as page evidence. */
@Component
public class WebSearchProvider implements SearchProvider {
    private final WebFetcher fetcher;
    public WebSearchProvider(WebFetcher fetcher) { this.fetcher=fetcher; }

    @Override public Results search(String query,Instant deadline,List<String> order,List<String> blockedDomains) {
        query=normalizeQuery(query);
        if(query.isBlank()) return new Results(List.of(),"EMPTY","");
        String outcome="EMPTY",last="";
        for(String provider:order) {
            if(Thread.currentThread().isInterrupted() || !Instant.now().isBefore(deadline)) break;
            last=provider;
            String url=switch(provider) {
                case "DUCKDUCKGO" -> "https://html.duckduckgo.com/html/?q=";
                case "BING" -> "https://www.bing.com/search?format=rss&q=";
                default -> null;
            };
            if(url==null) continue;
            try {
                var raw=fetcher.request(url+URLEncoder.encode(query,StandardCharsets.UTF_8),deadline,blockedDomains);
                if(!Set.of("text/html","application/xhtml+xml","application/rss+xml","application/xml","text/xml").contains(raw.type()))
                    throw new IOException("Unsupported search response type");
                String body=new String(raw.body(),StandardCharsets.UTF_8);
                if(WebFetcher.challenge(Jsoup.parse(body).text().toLowerCase(Locale.ROOT))) { outcome="CHALLENGE";continue; }
                List<Result> parsed=provider.equals("DUCKDUCKGO")?parseDuckDuckGo(body):parseBing(body);
                List<Result> safe=new ArrayList<>();
                Set<String> seen=new HashSet<>();
                for(Result result:parsed) {
                    try {
                        String clean=WebFetcher.validate(result.url(),blockedDomains).toASCIIString();
                        if(seen.add(clean)) safe.add(new Result(clean,result.title()));
                    } catch(IllegalArgumentException rejected) { /* Unusable search entries are not fetched. */ }
                    if(safe.size()==10) break;
                }
                if(!safe.isEmpty()) return new Results(safe,"SUCCESS",provider);
                if(!outcome.equals("CHALLENGE") && !outcome.equals("BLOCKED")) outcome="EMPTY";
            } catch(WebFetcher.Unavailable rejected) { outcome=rejected.outcome(); }
            catch(Exception failed) { if(!Set.of("BLOCKED","CHALLENGE").contains(outcome)) outcome="FAILURE"; }
        }
        return new Results(List.of(),outcome,last);
    }

    static List<Result> parseDuckDuckGo(String html) {
        List<Result> result=new ArrayList<>();
        for(var anchor:Jsoup.parse(html,"https://html.duckduckgo.com/").select("a.result__a")) {
            String url=anchor.attr("abs:href");
            try {
                URI uri=URI.create(url);
                if(Set.of("duckduckgo.com","www.duckduckgo.com","html.duckduckgo.com").contains(Optional.ofNullable(uri.getHost()).orElse("").toLowerCase(Locale.ROOT))
                    && uri.getPath().equals("/l/") && uri.getRawQuery()!=null) {
                    for(String pair:uri.getRawQuery().split("&")) {
                        String[] values=pair.split("=",2);
                        if(values.length==2 && values[0].equals("uddg")) { url=URLDecoder.decode(values[1],StandardCharsets.UTF_8);break; }
                    }
                }
                if(!url.isBlank()) result.add(new Result(url,anchor.text()));
            } catch(IllegalArgumentException ignored) { }
        }
        return List.copyOf(result);
    }

    static List<Result> parseBing(String xml) throws Exception {
        var factory=DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl",true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities",false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities",false);
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd",false);
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD,"");
        factory.setAttribute(XMLConstants.ACCESS_EXTERNAL_SCHEMA,"");
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);
        var builder=factory.newDocumentBuilder();
        builder.setErrorHandler(new org.xml.sax.helpers.DefaultHandler() {
            @Override public void fatalError(org.xml.sax.SAXParseException error) throws org.xml.sax.SAXException { throw error; }
        });
        var items=builder.parse(new InputSource(new StringReader(xml))).getElementsByTagName("item");
        List<Result> result=new ArrayList<>();
        for(int i=0;i<items.getLength() && result.size()<10;i++) {
            var item=(org.w3c.dom.Element)items.item(i);
            var links=item.getElementsByTagName("link");
            var titles=item.getElementsByTagName("title");
            if(links.getLength()>0) result.add(new Result(links.item(0).getTextContent().strip(),titles.getLength()==0?"":titles.item(0).getTextContent().strip()));
        }
        return List.copyOf(result);
    }

    static String normalizeQuery(String value) {
        String normalized=Objects.requireNonNullElse(value,"").replaceAll("(?i)https?://\\S+", " ").replaceAll("[\\p{Cntrl}\\s]+"," ").strip();
        return normalized.substring(0,Math.min(512,normalized.length()));
    }
}
