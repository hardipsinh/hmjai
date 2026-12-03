package com.hmjai.audit;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingRequestWrapper;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE+5)
public class CallLogFilter extends OncePerRequestFilter {
  private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(CallLogFilter.class);
  private final CallLogRepository repository;
  private final ObjectMapper mapper;
  public CallLogFilter(CallLogRepository repository,ObjectMapper mapper) { this.repository=repository;this.mapper=mapper; }
  @Override protected boolean shouldNotFilter(HttpServletRequest request) {
    String path=request.getRequestURI();
    return request.getMethod().equals("OPTIONS")
        || !(path.startsWith("/api/") || path.startsWith("/v1/"))
        || path.equals("/api/v1/status")
        || path.equals("/api/v1/admin/calls") || path.startsWith("/api/v1/admin/calls/");
  }
  @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)
      throws ServletException,IOException {
    UUID id=UUID.randomUUID();
    long started=System.nanoTime();
    String path=request.getRequestURI();
    var parsed=org.springframework.web.util.ServletRequestPathUtils.parseAndCache(request).pathWithinApplication();
    var patterns=org.springframework.web.util.pattern.PathPatternParser.defaultInstance;
    boolean credentialOperation=patterns.parse("/api/v1/auth/**").matches(parsed)
        || (patterns.parse("/api/v1/admin/users").matches(parsed) && request.getMethod().equals("POST"));
    boolean recorded=safely(()->repository.begin(id,request.getMethod(),path.substring(0,Math.min(2048,path.length()))));
    response.setHeader("X-HMJ-Call-ID",id.toString());
    var input=new ContentCachingRequestWrapper(request,BodyCapture.LIMIT) {
      private boolean overflow;
      @Override protected void handleContentOverflow(int limit) { overflow=true; }
      boolean truncated() { return overflow; }
    };
    var output=new CapturingResponse(response);
    var completed=new AtomicBoolean();
    var reason=new java.util.concurrent.atomic.AtomicReference<String>();
    Runnable finish=()-> {
      output.flushWriter();
      if(!recorded || !completed.compareAndSet(false,true)) return;
      String type=Optional.ofNullable(output.getContentType()).orElse("");
      String tail=output.capture.tail();
      boolean streamFailure=type.contains("text/event-stream")
          && java.util.regex.Pattern.compile("(?m)^event:\\s*error\\s*$").matcher(tail).find();
      String outcome=reason.get();
      if(outcome==null) outcome=output.getStatus()>=400 || streamFailure?"FAILED":"SUCCEEDED";
      if((output.getStatus()>=400 || streamFailure) && tail.matches("(?s).*\"code\"\\s*:\\s*\"CANCELLED\".*")) outcome="CANCELLED";
      if((output.getStatus()>=400 || streamFailure) && tail.matches("(?s).*\"code\"\\s*:\\s*\"TIMEOUT\".*")) outcome="TIMEOUT";
      String finalOutcome=outcome;
      safely(()->repository.complete(id,output.getStatus(),finalOutcome,
          TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started),
          credentialOperation ? "[Credential operation body omitted]" : BodyCapture.sanitized(new String(input.getContentAsByteArray(),StandardCharsets.UTF_8),input.getContentType(),mapper),
          credentialOperation ? "[Credential operation body omitted]" : BodyCapture.sanitized(output.capture.text(),type,mapper),input.truncated(),output.capture.truncated(),
          type.substring(0,Math.min(160,type.length()))));
    };
    try { chain.doFilter(input,output); }
    catch(IOException | ServletException | RuntimeException failure) { reason.set("FAILED");throw failure; }
    catch(Error failure) { reason.set("FAILED");throw failure; }
    finally {
      if(input.isAsyncStarted()) {
        if(recorded) safely(()->repository.request(id,credentialOperation ? "[Credential operation body omitted]" : BodyCapture.sanitized(
            new String(input.getContentAsByteArray(),StandardCharsets.UTF_8),input.getContentType(),mapper),input.truncated()));
        AsyncListener listener=new AsyncListener() {
          @Override public void onComplete(AsyncEvent event) { finish.run(); }
          @Override public void onTimeout(AsyncEvent event) { reason.set("TIMEOUT"); }
          @Override public void onError(AsyncEvent event) { reason.compareAndSet(null,"FAILED"); }
          @Override public void onStartAsync(AsyncEvent event) { event.getAsyncContext().addListener(this); }
        };
        try { input.getAsyncContext().addListener(listener); }
        catch(IllegalStateException alreadyCompleted) { finish.run(); }
      } else finish.run();
    }
  }
  private static boolean safely(Runnable action) {
    try { action.run();return true; }
    catch(RuntimeException unavailable) { LOG.warn("API call log persistence failed: {}",unavailable.getClass().getSimpleName());return false; }
  }
  private static final class CapturingResponse extends HttpServletResponseWrapper {
    final BodyCapture capture=new BodyCapture();
    private ServletOutputStream stream;
    private PrintWriter writer;
    CapturingResponse(HttpServletResponse response) { super(response); }
    @Override public ServletOutputStream getOutputStream() throws IOException {
      if(stream==null) {
        ServletOutputStream delegate=super.getOutputStream();
        stream=new ServletOutputStream() {
          @Override public void write(int value) throws IOException { byte[] one={(byte)value};write(one,0,1); }
          @Override public void write(byte[] bytes,int offset,int length) throws IOException {
            delegate.write(bytes,offset,length);capture.write(bytes,offset,length);
          }
          @Override public void flush() throws IOException { delegate.flush(); }
          @Override public void close() throws IOException { delegate.close(); }
          @Override public boolean isReady() { return delegate.isReady(); }
          @Override public void setWriteListener(WriteListener listener) { delegate.setWriteListener(listener); }
        };
      }
      return stream;
    }
    @Override public PrintWriter getWriter() throws IOException {
      if(writer==null) writer=new PrintWriter(new OutputStreamWriter(getOutputStream(),getCharacterEncoding()));
      return writer;
    }
    void flushWriter() { if(writer!=null) writer.flush(); }
    @Override public void flushBuffer() throws IOException { flushWriter();super.flushBuffer(); }
  }
}
