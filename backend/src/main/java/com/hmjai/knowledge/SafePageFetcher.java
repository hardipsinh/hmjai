package com.hmjai.knowledge;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.springframework.stereotype.Component;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/** Fetches passive text, revalidating every redirect before it reaches the transport. */
@Component
public class SafePageFetcher {
    static final int MAX_BYTES=1_048_576;
    private final NetworkPolicy policy;
    private final PageTransport transport;
    public record Page(String url,String title,String text) { }

    public SafePageFetcher(NetworkPolicy policy,PageTransport transport) { this.policy=policy;this.transport=transport; }
    public void validate(String url) { policy.validate(URI.create(url)); }

    public Page fetch(String url,Instant deadline) throws IOException {
        URI uri;
        try { uri=URI.create(url); }
        catch (IllegalArgumentException invalid) { throw new IOException("Invalid source URL",invalid); }
        for (int redirect=0;redirect<=3;redirect++) {
            timeout(deadline);
            String host;
            try { host=policy.validate(uri); }
            catch (IllegalArgumentException rejected) { throw new IOException(rejected.getMessage(),rejected); }
            var response=transport.exchange(uri,host,deadline);
            if (Set.of(301,302,303,307,308).contains(response.code())) {
                String location=response.headers().get("location");
                if (location==null || redirect==3) throw new IOException("Source redirect limit exceeded");
                try { uri=uri.resolve(location); }
                catch (IllegalArgumentException invalid) { throw new IOException("Invalid redirect",invalid); }
                continue;
            }
            if (response.code()!=200) throw new IOException("Source returned HTTP "+response.code());
            String type=response.headers().getOrDefault("content-type","").split(";",2)[0].strip().toLowerCase(Locale.ROOT);
            if (!Set.of("text/html","text/plain","application/xhtml+xml").contains(type))
                throw new IOException("Only HTML and plain text sources are accepted");
            if (response.body().length>MAX_BYTES) throw new IOException("Source body limit exceeded");
            Document document=Jsoup.parse(new ByteArrayInputStream(response.body()),null,uri.toASCIIString());
            document.select("script,style,noscript,iframe,object,embed,svg,form,template").remove();
            String text=document.body().text().strip();
            if (text.isEmpty()) throw new IOException("Source contains no readable text");
            String title=document.title().strip();
            return new Page(uri.toASCIIString(),title.isEmpty()?host:title.substring(0,Math.min(500,title.length())),text);
        }
        throw new IOException("Source redirect limit exceeded");
    }

    static int timeout(Instant deadline) throws IOException {
        long remaining=Duration.between(Instant.now(),deadline).toMillis();
        if (remaining<=0) throw new IOException("Source acquisition deadline exceeded");
        return (int)Math.min(5_000,remaining);
    }

    static byte[] readLimited(InputStream input,int limit,Instant deadline) throws IOException {
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        byte[] buffer=new byte[8_192];
        while (true) {
            timeout(deadline);
            int read=input.read(buffer,0,Math.min(buffer.length,limit-result.size()+1));
            if (read<0) return result.toByteArray();
            if (result.size()+read>limit) throw new IOException("Source body limit exceeded");
            result.write(buffer,0,read);
        }
    }

    static byte[] readChunked(InputStream input,int limit,Instant deadline) throws IOException {
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        while (true) {
            String raw=line(input,128,deadline).split(";",2)[0];
            long size;
            try { size=Long.parseLong(raw,16); }
            catch (NumberFormatException invalid) { throw new IOException("Invalid chunk size",invalid); }
            if (size<0 || size>limit-result.size()) throw new IOException("Source body limit exceeded");
            if (size==0) return result.toByteArray();
            result.write(readExact(input,(int)size,deadline));
            if (!line(input,2,deadline).isEmpty()) throw new IOException("Malformed chunk boundary");
        }
    }

    static byte[] readExact(InputStream input,int length,Instant deadline) throws IOException {
        ByteArrayOutputStream result=new ByteArrayOutputStream(length);
        byte[] buffer=new byte[Math.min(8_192,Math.max(1,length))];
        while (result.size()<length) {
            timeout(deadline);
            int read=input.read(buffer,0,Math.min(buffer.length,length-result.size()));
            if (read<0) throw new EOFException("Truncated source body");
            result.write(buffer,0,read);
        }
        return result.toByteArray();
    }

    static String line(InputStream input,int limit,Instant deadline) throws IOException {
        ByteArrayOutputStream result=new ByteArrayOutputStream();
        for (int i=0;i<=limit;i++) {
            timeout(deadline);
            int value=input.read();
            if (value<0) throw new EOFException("Truncated source headers");
            if (value=='\n') {
                byte[] bytes=result.toByteArray();
                if (bytes.length==0 || bytes[bytes.length-1]!='\r') throw new IOException("Invalid HTTP line ending");
                return new String(bytes,0,bytes.length-1,StandardCharsets.ISO_8859_1);
            }
            result.write(value);
        }
        throw new IOException("HTTP line limit exceeded");
    }
}
