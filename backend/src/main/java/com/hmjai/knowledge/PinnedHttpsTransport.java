package com.hmjai.knowledge;

import org.springframework.stereotype.Component;
import javax.net.ssl.SNIHostName;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import static com.hmjai.knowledge.SafePageFetcher.*;

/** No proxy, URL connection or second DNS lookup participates in the pinned connection. */
@Component
final class PinnedHttpsTransport implements PageTransport {
    private final Semaphore resolutions=new Semaphore(4);

    @Override public Response exchange(URI uri,String host,Instant deadline) throws IOException {
        InetAddress[] addresses=resolve(host,deadline);
        if (addresses.length==0 || Arrays.stream(addresses).anyMatch(a->!NetworkPolicy.isPublic(a)))
            throw new IOException("Source DNS includes a non-public address");
        try (Socket transport=new Socket()) {
            transport.connect(new InetSocketAddress(addresses[0],443),timeout(deadline));
            transport.setSoTimeout(timeout(deadline));
            try (SSLSocket tls=(SSLSocket)((SSLSocketFactory)SSLSocketFactory.getDefault()).createSocket(transport,host,443,true)) {
                SSLParameters parameters=tls.getSSLParameters();
                parameters.setEndpointIdentificationAlgorithm("HTTPS");
                parameters.setServerNames(List.of(new SNIHostName(host)));
                tls.setSSLParameters(parameters);
                tls.setSoTimeout(timeout(deadline));
                tls.startHandshake();
                String path=Optional.ofNullable(uri.getRawPath()).filter(p->!p.isEmpty()).orElse("/");
                if (uri.getRawQuery()!=null) path+="?"+uri.getRawQuery();
                if (path.chars().anyMatch(c->c<33 || c>126)) throw new IOException("Invalid source request path");
                OutputStream out=tls.getOutputStream();
                out.write(("GET "+path+" HTTP/1.1\r\nHost: "+host
                        +"\r\nUser-Agent: HMJ-AI-Knowledge/1.0\r\nAccept: text/html, text/plain\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n")
                        .getBytes(StandardCharsets.US_ASCII));
                out.flush();
                InputStream input=new BufferedInputStream(new FilterInputStream(tls.getInputStream()) {
                    @Override public int read() throws IOException { tls.setSoTimeout(timeout(deadline));return super.read(); }
                    @Override public int read(byte[] bytes,int offset,int length) throws IOException {
                        tls.setSoTimeout(timeout(deadline));return in.read(bytes,offset,length);
                    }
                });
                String status=line(input,8_192,deadline);
                if (!status.matches("HTTP/1\\.[01] [0-9]{3}.*")) throw new IOException("Invalid HTTP status");
                int code=Integer.parseInt(status.substring(9,12));
                Map<String,String> headers=new HashMap<>();
                int headerBytes=status.length();
                for (String header;!(header=line(input,8_192,deadline)).isEmpty();) {
                    headerBytes+=header.length();
                    if (headerBytes>32_768) throw new IOException("HTTP header limit exceeded");
                    int colon=header.indexOf(':');
                    if (colon<1) throw new IOException("Malformed HTTP header");
                    String key=header.substring(0,colon).toLowerCase(Locale.ROOT);
                    if (headers.putIfAbsent(key,header.substring(colon+1).strip())!=null
                            && Set.of("content-length","transfer-encoding","location","content-type","content-encoding").contains(key))
                        throw new IOException("Duplicate HTTP header");
                }
                if (code!=200) return new Response(code,Map.copyOf(headers),new byte[0]);
                if (!headers.getOrDefault("content-encoding","identity").equalsIgnoreCase("identity"))
                    throw new IOException("Compressed sources are not accepted");
                String transfer=headers.getOrDefault("transfer-encoding","");
                byte[] body;
                if (!transfer.isEmpty()) {
                    if (!transfer.equalsIgnoreCase("chunked") || headers.containsKey("content-length"))
                        throw new IOException("Unsupported source transfer encoding");
                    body=readChunked(input,MAX_BYTES,deadline);
                } else if (headers.containsKey("content-length")) {
                    long length;
                    try { length=Long.parseLong(headers.get("content-length")); }
                    catch (NumberFormatException invalid) { throw new IOException("Invalid content length",invalid); }
                    if (length<0 || length>MAX_BYTES) throw new IOException("Source body limit exceeded");
                    body=readExact(input,(int)length,deadline);
                } else body=readLimited(input,MAX_BYTES,deadline);
                return new Response(code,Map.copyOf(headers),body);
            }
        }
    }

    private InetAddress[] resolve(String host,Instant deadline) throws IOException {
        if (!resolutions.tryAcquire()) throw new IOException("DNS resolution busy; retry later");
        CompletableFuture<InetAddress[]> resolution=new CompletableFuture<>();
        Thread.ofVirtual().name("knowledge-dns").start(()->{
            try { resolution.complete(InetAddress.getAllByName(host)); }
            catch (Exception error) { resolution.completeExceptionally(error); }
            finally { resolutions.release(); }
        });
        try { return resolution.get(timeout(deadline),TimeUnit.MILLISECONDS); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt();throw new IOException("DNS interrupted",interrupted); }
        catch (ExecutionException | TimeoutException unavailable) { throw new IOException("DNS resolution unavailable",unavailable); }
    }
}
