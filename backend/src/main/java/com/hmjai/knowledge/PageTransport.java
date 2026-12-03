package com.hmjai.knowledge;

import java.io.IOException;
import java.net.URI;
import java.time.Instant;
import java.util.Map;

/** The production transport pins verified public DNS addresses to TLS. */
interface PageTransport {
    record Response(int code,Map<String,String> headers,byte[] body) { }
    Response exchange(URI uri,String host,Instant deadline) throws IOException;
}
