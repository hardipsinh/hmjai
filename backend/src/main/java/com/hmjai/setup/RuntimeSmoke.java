package com.hmjai.setup;

import com.hmjai.embedded.LlamaNative;
import java.beans.Introspector;
import java.lang.foreign.*;
import java.lang.management.ManagementFactory;
import java.net.http.HttpClient;
import java.sql.DriverManager;
import java.util.List;
import javax.net.ssl.SSLContext;

/** Runs via PropertiesLauncher without starting Spring, a database or model process. */
public final class RuntimeSmoke {
  public static List<String> verify(String nativeDirectory) throws Exception {
    Linker.nativeLinker();
    try (var arena=Arena.ofConfined()) { arena.allocate(8).set(ValueLayout.JAVA_LONG,0,25L); }
    SSLContext.getDefault().createSSLEngine();
    if (java.security.Security.getProvider("SunEC")==null) throw new IllegalStateException("Missing EC TLS crypto provider");
    try (var http=HttpClient.newHttpClient()) { http.sslContext(); }
    Class.forName("org.postgresql.Driver");
    DriverManager.getDriver("jdbc:postgresql://localhost:5432/hmjai");
    ManagementFactory.getPlatformMBeanServer();
    Introspector.getBeanInfo(RuntimeSmoke.class);
    if (nativeDirectory!=null) LlamaNative.load(nativeDirectory);
    return List.of("FFM", "TLS", "JDBC", "management", "http", "beans");
  }
  public static void main(String[] args) throws Exception {
    if (args.length>1) {
      var uri=java.net.URI.create(args[1]);
      if (!"https".equals(uri.getScheme())) throw new IllegalArgumentException("TLS smoke requires HTTPS");
      try (var http=HttpClient.newBuilder().connectTimeout(java.time.Duration.ofSeconds(30)).build()) {
        var response=http.send(java.net.http.HttpRequest.newBuilder(uri).timeout(java.time.Duration.ofSeconds(30)).method("HEAD",java.net.http.HttpRequest.BodyPublishers.noBody()).build(),java.net.http.HttpResponse.BodyHandlers.discarding());
        if (response.sslSession().isEmpty()) throw new IllegalStateException("TLS smoke did not establish a TLS session");
        System.out.println("Verified HTTPS certificate trust and TLS handshake.");
      }
    }
    System.out.println("Runtime smoke passed: "+String.join(", ",verify(args.length==0?null:args[0]))+(args.length==0?"":"; pinned native backend loaded"));
  }
}
