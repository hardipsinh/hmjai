package com.hmjai.knowledge;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.jsoup.Jsoup;
import org.springframework.stereotype.Component;

/** Public HTTPS policy is independent of the administrator's strict source allowlist. */
@Component
public class WebFetcher {
    private final PageTransport transport;
    public record Page(String url,String title,String text) { }
    record Raw(String url,String type,byte[] body) { }
    public static final class Unavailable extends IOException {
        private final String outcome;
        Unavailable(String outcome,String message) { super(message);this.outcome=outcome; }
        public String outcome() { return outcome; }
    }
    public WebFetcher(PageTransport transport) { this.transport=transport; }

    static URI validate(String input,List<String> blockedDomains) {
        URI uri=URI.create(input);
        String host=uri.getHost();
        if(input.length()>2048 || !"https".equalsIgnoreCase(uri.getScheme()) || host==null
            || uri.getRawUserInfo()!=null || (uri.getPort()!=-1 && uri.getPort()!=443)
            || input.chars().anyMatch(c->c<=32 || c==127))
            throw new IllegalArgumentException("Only public HTTPS URLs without credentials or custom ports are accepted");
        host=host.toLowerCase(Locale.ROOT);
        final String normalizedHost=host;
        if(host.length()>253 || !host.contains(".") || host.matches("[0-9.]+")
            || !List.of(host.split("\\.",-1)).stream().allMatch(label->label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))
            || List.of("localhost","local","internal","home","lan","localdomain").stream().anyMatch(s->normalizedHost.equals(s)||normalizedHost.endsWith("."+s))
            || blockedDomains.stream().map(s->s.toLowerCase(Locale.ROOT)).anyMatch(s->normalizedHost.equals(s)||normalizedHost.endsWith("."+s)))
            throw new IllegalArgumentException("URL host is not an eligible public website");
        try {
            // Drop fragments without decoding/re-encoding path separators or query parameters.
            String clean=uri.toASCIIString().split("#",2)[0];
            return new URI(clean);
        } catch(URISyntaxException invalid) { throw new IllegalArgumentException("Invalid public URL",invalid); }
    }

    Raw request(String url,Instant deadline,List<String> blockedDomains) throws IOException {
        URI uri;
        try { uri=validate(url,blockedDomains); }
        catch(IllegalArgumentException rejected) { throw new Unavailable("BLOCKED",rejected.getMessage()); }
        for(int hop=0;hop<=3;hop++) {
            if(Thread.currentThread().isInterrupted()) throw new IOException("Web acquisition interrupted");
            SafePageFetcher.timeout(deadline);
            var response=transport.exchange(uri,uri.getHost().toLowerCase(Locale.ROOT),deadline);
            if(Set.of(301,302,303,307,308).contains(response.code())) {
                String location=response.headers().get("location");
                if(location==null || hop==3) throw new IOException("Web redirect limit exceeded");
                try { uri=validate(uri.resolve(location).toASCIIString(),blockedDomains); }
                catch(IllegalArgumentException rejected) { throw new Unavailable("BLOCKED","Unsafe web redirect"); }
                continue;
            }
            if(response.code()==401 || response.code()==402 || response.code()==403 || response.code()==429)
                throw new Unavailable("BLOCKED","Website requires access or blocked the request");
            if(response.code()!=200) throw new IOException("Website returned HTTP "+response.code());
            if(response.body().length>SafePageFetcher.MAX_BYTES) throw new IOException("Web body limit exceeded");
            String type=response.headers().getOrDefault("content-type","").split(";",2)[0].strip().toLowerCase(Locale.ROOT);
            return new Raw(uri.toASCIIString(),type,response.body());
        }
        throw new IOException("Web redirect limit exceeded");
    }

    public Page fetch(String url,Instant deadline,List<String> blockedDomains) throws IOException {
        Raw raw=request(url,deadline,blockedDomains);
        if(!Set.of("text/html","application/xhtml+xml","text/plain").contains(raw.type()))
            throw new IOException("Only passive HTML and plain text pages are accepted");
        var document=Jsoup.parse(new ByteArrayInputStream(raw.body()),null,raw.url());
        String original=document.text().toLowerCase(Locale.ROOT);
        if(challenge(original)) throw new Unavailable("CHALLENGE","Website presented a browser challenge");
        boolean gated=!document.select("input[type=password]").isEmpty();
        for(String marker:List.of("sign in to continue","log in to continue","subscribe to continue","subscribe to read","subscription required","this content is for subscribers"))
            gated|=original.contains(marker);
        if(gated) throw new Unavailable("BLOCKED","Website requires login or subscription");
        document.select("script,style,noscript,iframe,object,embed,svg,form,template,nav,footer,header,aside,[hidden],[aria-hidden=true]").remove();
        var article=document.selectFirst("article,main,[role=main]");
        String text=(article==null?document.body():article).text().strip();
        if(text.isEmpty()) throw new Unavailable("EMPTY","Website has no readable public text");
        if(text.indexOf('\0')>=0 || text.chars().filter(c->c<32 && c!='\n' && c!='\r' && c!='\t').count()>5)
            throw new IOException("Website contains a binary payload");
        String title=document.title().strip();
        if(title.isEmpty()) title=URI.create(raw.url()).getHost();
        return new Page(raw.url(),title.substring(0,Math.min(500,title.length())),text.substring(0,Math.min(100_000,text.length())));
    }

    static boolean challenge(String text) {
        return text.contains("checking your browser") || text.contains("verify you are human")
            || text.contains("just a moment") || text.contains("complete the following challenge")
            || text.contains("unusual traffic") || text.contains("captcha") || text.contains("access denied")
            || text.contains("bots use duckduckgo");
    }
}
