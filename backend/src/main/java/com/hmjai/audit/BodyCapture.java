package com.hmjai.audit;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Bounded previews; headers are never captured. An incomplete JSON body is omitted. */
final class BodyCapture {
  static final int LIMIT=32768;
  private final ByteArrayOutputStream prefix=new ByteArrayOutputStream();
  private final byte[] tail=new byte[4096];
  private int tailPosition,tailCount;
  private long total;
  synchronized void write(byte[] data,int offset,int length) {
    int keep=Math.min(length,LIMIT-prefix.size());
    if(keep>0) prefix.write(data,offset,keep);
    int tailStart=offset+Math.max(0,length-tail.length);
    for(int i=tailStart;i<offset+length;i++) { tail[tailPosition]=data[i];tailPosition=(tailPosition+1)%tail.length;tailCount=Math.min(tail.length,tailCount+1); }
    total+=length;
  }
  synchronized String text() { return prefix.toString(StandardCharsets.UTF_8); }
  synchronized boolean truncated() { return total>LIMIT; }
  synchronized String tail() {
    byte[] result=new byte[tailCount];
    for(int i=0;i<tailCount;i++) result[i]=tail[(tailPosition-tailCount+i+tail.length)%tail.length];
    return new String(result,StandardCharsets.UTF_8);
  }
  static String sanitized(String text,String type,ObjectMapper mapper) {
    if(text.isEmpty()) return text;
    if(type!=null && type.toLowerCase(Locale.ROOT).contains("json")) {
      try {
        JsonNode node=mapper.readTree(text);
        redact(node,0);
        return mapper.writeValueAsString(node);
      } catch(Exception invalid) { return "[Malformed or truncated JSON body omitted]"; }
    }
    // JSON records inside event streams are sanitized independently.
    if(type!=null && type.contains("text/event-stream"))
      return text.lines().map(line -> line.startsWith("data:")
          ? "data:"+sanitized(line.substring(5).strip(),"application/json",mapper):line)
          .collect(java.util.stream.Collectors.joining("\n"));
    return "[Non-JSON body omitted]";
  }
  private static void redact(JsonNode node,int depth) {
    if(depth>64) throw new IllegalArgumentException("Body nesting exceeds log limit");
    if(node instanceof ObjectNode object) {
      var names=new ArrayList<String>();object.fieldNames().forEachRemaining(names::add);
      for(String name:names) {
        String key=name.toLowerCase(Locale.ROOT).replaceAll("[-_]","");
        if(Set.of("password","passwd","secret","secretkey","apikey","authorization","cookie",
            "setcookie","accesstoken","refreshtoken","token").contains(key)) object.put(name,"[REDACTED]");
        else redact(object.get(name),depth+1);
      }
    } else if(node.isArray()) node.forEach(child -> redact(child,depth+1));
  }
}
