package com.hmjai.embedded;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.*;
import com.hmjai.admin.*;
import org.springframework.stereotype.Component;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;

@Component
public class EmbeddedRuntime {
  private volatile EmbeddedModel chat,embedding;
  public RuntimeDriver.Running start(AdminSettings settings,RuntimeDriver.Kind kind) {
    var loaded=new EmbeddedModel(settings,kind==RuntimeDriver.Kind.EMBEDDING,Instant.now().plusSeconds(120));
    if(kind==RuntimeDriver.Kind.CHAT) chat=loaded;else embedding=loaded;
    return new RuntimeDriver.Running() {
      @Override public boolean alive() { return loaded.alive(); }
      @Override public boolean awaitReady(Instant deadline) { return loaded.alive() && Instant.now().isBefore(deadline); }
      @Override public void close() {
        if(kind==RuntimeDriver.Kind.CHAT && chat==loaded) chat=null;
        if(kind==RuntimeDriver.Kind.EMBEDDING && embedding==loaded) embedding=null;
        loaded.close();
      }
    };
  }
  public boolean available() { var current=chat;return current!=null && current.alive(); }
  private EmbeddedModel chat() {
    var current=chat;if(current==null) throw new ApiException("RUNTIME_UNAVAILABLE","Embedded model is not loaded",503);
    return current;
  }
  public int promptTokens(List<Map<String,String>> messages) { return chat().promptTokens(messages); }
  public String complete(List<Map<String,String>> messages,JsonNode schema,Cancellation cancellation,int maxTokens,Consumer<String> tokens) {
    return chat().generate(messages,schema,cancellation,maxTokens,tokens);
  }
  public Optional<float[]> embed(String text,Instant deadline) {
    var current=embedding;if(current==null) return Optional.empty();
    try { return Optional.of(current.embed(text,deadline)); }
    catch(RuntimeException unavailable) { return Optional.empty(); }
  }
}
