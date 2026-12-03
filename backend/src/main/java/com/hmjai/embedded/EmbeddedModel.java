package com.hmjai.embedded;

import com.fasterxml.jackson.databind.JsonNode;
import com.hmjai.*;
import com.hmjai.admin.AdminSettings;
import java.lang.foreign.*;
import java.lang.invoke.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static java.lang.foreign.ValueLayout.*;
import static com.hmjai.embedded.LlamaNative.*;

/** Owns one native model and context. The monitor prevents disposal during native use. */
final class EmbeddedModel implements AutoCloseable {
  private final LlamaNative api;
  private final boolean embedding;
  private final int contextSize;
  private MemorySegment model=MemorySegment.NULL,context=MemorySegment.NULL,vocab=MemorySegment.NULL;
  private volatile boolean closed;
  // Only a successfully evaluated input prefix is reusable; generated tails are removed.
  private int[] cachedPrompt = new int[0];

  EmbeddedModel(AdminSettings settings,boolean embedding,Instant deadline) {
    this.api=LlamaNative.load(settings.nativeLibraryDirectory());this.embedding=embedding;
    contextSize=embedding?512:settings.contextSize();
    try(var arena=Arena.ofShared()) {
      MemorySegment parameters=api.struct("llama_model_default_params",MODEL_PARAMS,arena);
      boolean gpu=!embedding && settings.computeBackend().equals("VULKAN");
      parameters.set(JAVA_INT,offset(MODEL_PARAMS,"n_gpu_layers"),gpu?settings.gpuLayers():0);
      // The terminated device list prevents automatic selection of another backend.
      var devices=arena.allocate(ADDRESS,2);
      devices.setAtIndex(ADDRESS,0,gpu?api.vulkanDevice(settings.gpuDevice()):MemorySegment.NULL);
      devices.setAtIndex(ADDRESS,1,MemorySegment.NULL);
      parameters.set(ADDRESS,offset(MODEL_PARAMS,"devices"),devices);
      try {
        var progress=MethodHandles.lookup().findStatic(EmbeddedModel.class,"continueLoad",MethodType.methodType(boolean.class,Instant.class,Thread.class,float.class,MemorySegment.class))
            .bindTo(deadline).bindTo(Thread.currentThread());
        parameters.set(ADDRESS,offset(MODEL_PARAMS,"progress_callback"),Linker.nativeLinker().upcallStub(progress,FunctionDescriptor.of(JAVA_BOOLEAN,JAVA_FLOAT,ADDRESS),arena));
      } catch(ReflectiveOperationException error) { throw new IllegalStateException(error); }
      model=require(api.ptr("llama_model_load_from_file",new MemoryLayout[]{ADDRESS,MODEL_PARAMS},
          arena.allocateFrom(embedding?settings.embeddingModelPath():settings.chatModelPath()),parameters),"Cannot load GGUF model");
      if(Instant.now().isAfter(deadline)) throw new IllegalStateException("Model loading exceeded activation deadline");
      vocab=require(api.ptr("llama_model_get_vocab",new MemoryLayout[]{ADDRESS},model),"Model has no vocabulary");
      if(embedding && api.integer("llama_model_n_embd",new MemoryLayout[]{ADDRESS},model)!=384)
        throw new IllegalArgumentException("Embedding model must produce 384 dimensions");
      var params=api.struct("llama_context_default_params",CONTEXT_PARAMS,arena);
      params.set(JAVA_INT,offset(CONTEXT_PARAMS,"n_ctx"),contextSize);
      params.set(JAVA_INT,offset(CONTEXT_PARAMS,"n_batch"),512);
      params.set(JAVA_INT,offset(CONTEXT_PARAMS,"n_ubatch"),512);
      params.set(JAVA_INT,offset(CONTEXT_PARAMS,"n_seq_max"),1);
      params.set(JAVA_INT,offset(CONTEXT_PARAMS,"n_threads"),embedding?Math.min(4,settings.threads()):settings.threads());
      params.set(JAVA_INT,offset(CONTEXT_PARAMS,"n_threads_batch"),embedding?Math.min(4,settings.threads()):settings.promptThreads());
      params.set(JAVA_BOOLEAN,offset(CONTEXT_PARAMS,"embeddings"),embedding);
      context=require(api.ptr("llama_init_from_model",new MemoryLayout[]{ADDRESS,CONTEXT_PARAMS},model,params),"Cannot allocate model context");
      if(!embedding) prompt(List.of(Map.of("role","user","content","Hello"))); // Reject unsupported templates before Ready.
    } catch(RuntimeException|Error error) { close();throw error; }
  }

  private static boolean continueLoad(Instant deadline,Thread loader,float progress,MemorySegment ignored) {
    return !loader.isInterrupted() && Instant.now().isBefore(deadline);
  }

  boolean alive() { return !closed; }
  private void checkOpen() {
    if(closed) throw new ApiException("RUNTIME_UNAVAILABLE","Embedded model is not loaded",503);
  }

  synchronized int promptTokens(List<Map<String,String>> messages) {
    checkOpen();try(var arena=Arena.ofConfined()) { return tokenize(prompt(messages),arena).length; }
  }

  private String prompt(List<Map<String,String>> messages) {
    try(var arena=Arena.ofConfined()) {
      var chat=arena.allocate(messages.size()*16L,8);
      for(int i=0;i<messages.size();i++) {
        chat.set(ADDRESS,i*16L,arena.allocateFrom(messages.get(i).get("role")));
        chat.set(ADDRESS,i*16L+8,arena.allocateFrom(messages.get(i).get("content")));
      }
      var template=require(api.ptr("llama_model_chat_template",new MemoryLayout[]{ADDRESS,ADDRESS},model,MemorySegment.NULL),"GGUF has no chat template");
      var signature=new MemoryLayout[]{ADDRESS,ADDRESS,JAVA_LONG,JAVA_BOOLEAN,ADDRESS,JAVA_INT};
      int capacity=262144;
      var output=arena.allocate(capacity);
      int length=api.integer("llama_chat_apply_template",signature,template,chat,(long)messages.size(),true,output,capacity);
      if(length<0 || length>=capacity) throw new ApiException("UNSUPPORTED_TEMPLATE","GGUF chat template is unsupported by the embedded native template API",422);
      String formatted=new String(output.asSlice(0,length).toArray(JAVA_BYTE),StandardCharsets.UTF_8);
      return Qwen3Prompt.withoutThinking(template.reinterpret(Long.MAX_VALUE).getString(0),formatted);
    }
  }

  private int[] tokenize(String input,Arena arena) {
    byte[] bytes=input.getBytes(StandardCharsets.UTF_8);
    var text=arena.allocateFrom(input);
    var signature=new MemoryLayout[]{ADDRESS,ADDRESS,JAVA_INT,ADDRESS,JAVA_INT,JAVA_BOOLEAN,JAVA_BOOLEAN};
    int size=api.integer("llama_tokenize",signature,vocab,text,bytes.length,MemorySegment.NULL,0,true,true);
    if(size==Integer.MIN_VALUE) throw new ApiException("CONTEXT_LIMIT","Tokenization input too large",422);
    size=Math.abs(size);
    if(size==0) return new int[0];
    var tokens=arena.allocate(size*4L,4);
    int count=api.integer("llama_tokenize",signature,vocab,text,bytes.length,tokens,size,true,true);
    if(count<0 || count>size) throw new IllegalStateException("Native tokenization failed");
    return tokens.asSlice(0,count*4L).toArray(JAVA_INT);
  }

  private MemorySegment batch(Arena arena,int[] values,int offset,int count) {
    var tokens=arena.allocate(count*4L,4);
    for(int i=0;i<count;i++) tokens.setAtIndex(JAVA_INT,i,values[offset+i]);
    return (MemorySegment)api.call("llama_batch_get_one",BATCH,new MemoryLayout[]{ADDRESS,JAVA_INT},arena,tokens,count);
  }

  private void clear() {
    var memory=api.ptr("llama_get_memory",new MemoryLayout[]{ADDRESS},context);
    if(!memory.equals(MemorySegment.NULL)) api.call("llama_memory_clear",null,new MemoryLayout[]{ADDRESS,JAVA_BOOLEAN},memory,true);
  }

  synchronized String generate(List<Map<String,String>> messages,JsonNode schema,Cancellation cancellation,int maxTokens,Consumer<String> consumer) {
    checkOpen();cancellation.check();
    var adjusted=new ArrayList<>(messages);
    if(schema!=null) adjusted.add(Map.of("role","system","content","Return only one JSON value that conforms to this JSON schema, without Markdown: "+schema));
    try(var arena=Arena.ofShared()) {
      long tokenizeStarted=System.nanoTime();
      int[] input=tokenize(prompt(adjusted),arena);
      var metrics=cancellation.metrics();
      metrics.elapsed("tokenizeMs",tokenizeStarted);
      metrics.add("promptTokens",input.length);
      if(input.length+maxTokens>contextSize) throw new ApiException("CONTEXT_LIMIT","Prompt and maximum output exceed context size",422);
      int reused=0;
      // Evaluate at least the final input token so logits are always available.
      while(reused<cachedPrompt.length && reused<input.length-1 && cachedPrompt[reused]==input[reused]) reused++;
      var memory=api.ptr("llama_get_memory",new MemoryLayout[]{ADDRESS},context);
      if(reused==0 || !api.bool("llama_memory_seq_rm",new MemoryLayout[]{ADDRESS,JAVA_INT,JAVA_INT,JAVA_INT},memory,0,reused,-1)) {
        clear();reused=0;
      }
      cachedPrompt=new int[0];
      metrics.add("reusedPromptTokens",reused);
      var aborted=new AtomicBoolean();cancellation.resource(()->aborted.set(true));
      installAbort(arena,aborted);
      MemorySegment sampler=MemorySegment.NULL;
      long promptStarted=System.nanoTime(),decodeStarted=0;
      try {
        for(int offset=reused;offset<input.length;offset+=512) {
          cancellation.check();
          decode(batch(arena,input,offset,Math.min(512,input.length-offset)),cancellation);
        }
        metrics.elapsed("promptMs",promptStarted);
        decodeStarted=System.nanoTime();
        sampler=require(api.ptr("llama_sampler_init_greedy",new MemoryLayout[]{}),"Cannot create sampler");
        var utf8=new Utf8Stream();var output=new StringBuilder();
        for(int index=0;index<maxTokens;index++) {
          cancellation.check();
          int token=api.integer("llama_sampler_sample",new MemoryLayout[]{ADDRESS,ADDRESS,JAVA_INT},sampler,context,-1);
          if(api.bool("llama_vocab_is_eog",new MemoryLayout[]{ADDRESS,JAVA_INT},vocab,token)) {
            emit(utf8.accept(new byte[0],true),output,consumer);cancellation.check();
            if(output.isEmpty()) throw new ApiException("INCOMPLETE_OUTPUT","Embedded inference returned no answer",502);
            cachedPrompt=input;
            return output.toString();
          }
          if(index==0) metrics.elapsed("firstTokenMs",tokenizeStarted);
          metrics.add("outputTokens",1);
          var piece=arena.allocate(4096);
          int length=api.integer("llama_token_to_piece",new MemoryLayout[]{ADDRESS,JAVA_INT,ADDRESS,JAVA_INT,JAVA_INT,JAVA_BOOLEAN},vocab,token,piece,4096,0,false);
          if(length<0 || length>4096) throw new IllegalStateException("Native token piece exceeds limit");
          emit(utf8.accept(piece.asSlice(0,length).toArray(JAVA_BYTE),false),output,consumer);
          if(output.length()>100000) throw new ApiException("OUTPUT_LIMIT","Inference output limit exceeded",502);
          decode(batch(arena,new int[]{token},0,1),cancellation);
        }
        if(schema==null) throw new ApiException("OUTPUT_TRUNCATED","Response exceeded the configured output token limit. Request a shorter answer.",422);
        return output.toString(); // SchemaGuard will reject truncation and allow its one correction attempt.
      } finally {
        if(decodeStarted==0) metrics.elapsed("promptMs",promptStarted);
        else metrics.elapsed("decodeMs",decodeStarted);
        api.call("llama_synchronize",null,new MemoryLayout[]{ADDRESS},context);
        api.call("llama_set_abort_callback",null,new MemoryLayout[]{ADDRESS,ADDRESS,ADDRESS},context,MemorySegment.NULL,MemorySegment.NULL);
        if(!sampler.equals(MemorySegment.NULL)) api.call("llama_sampler_free",null,new MemoryLayout[]{ADDRESS},sampler);
      }
    }
  }
  private static void emit(String text,StringBuilder output,Consumer<String> consumer) {
    if(!text.isEmpty()) { output.append(text);consumer.accept(text); }
  }
  private void decode(MemorySegment batch,Cancellation cancellation) {
    int result=api.integer("llama_decode",new MemoryLayout[]{ADDRESS,BATCH},context,batch);
    cancellation.check();
    if(result!=0) throw new ApiException("RUNTIME_ERROR","Embedded decode failed ("+result+")",503);
  }
  private void installAbort(Arena arena,AtomicBoolean flag) {
    try {
      var method=MethodHandles.lookup().findStatic(EmbeddedModel.class,"abort",MethodType.methodType(boolean.class,AtomicBoolean.class,MemorySegment.class)).bindTo(flag);
      var callback=Linker.nativeLinker().upcallStub(method,FunctionDescriptor.of(JAVA_BOOLEAN,ADDRESS),arena);
      api.call("llama_set_abort_callback",null,new MemoryLayout[]{ADDRESS,ADDRESS,ADDRESS},context,callback,MemorySegment.NULL);
    } catch(ReflectiveOperationException error) { throw new IllegalStateException(error); }
  }
  private static boolean abort(AtomicBoolean flag,MemorySegment ignored) { return flag.get(); }

  synchronized float[] embed(String text,Instant deadline) {
    checkOpen();if(Instant.now().isAfter(deadline)) throw new IllegalStateException("Embedding deadline exceeded");
    try(var arena=Arena.ofShared()) {
      int[] tokens=tokenize(text,arena);
      if(tokens.length==0 || tokens.length>512) throw new IllegalArgumentException("Embedding text exceeds 512 tokens");
      clear();
      var flag=new AtomicBoolean();
      var budget=new Cancellation(java.time.Duration.ofMillis(Math.max(1,java.time.Duration.between(Instant.now(),deadline).toMillis())));
      budget.resource(()->flag.set(true));
      installAbort(arena,flag);
      try {
        int result=api.integer("llama_encode",new MemoryLayout[]{ADDRESS,BATCH},context,batch(arena,tokens,0,tokens.length));
        if(result!=0 || flag.get()) throw new IllegalStateException("Embedding failed or timed out");
        var values=require(api.ptr("llama_get_embeddings_seq",new MemoryLayout[]{ADDRESS,JAVA_INT},context,0),"No pooled embedding output").reinterpret(384*4L).toArray(JAVA_FLOAT);
        double norm=0;for(float value:values) { if(!Float.isFinite(value)) throw new IllegalStateException("Invalid embedding");norm+=value*value; }
        if(norm==0) throw new IllegalStateException("Empty embedding");
        norm=Math.sqrt(norm);for(int i=0;i<values.length;i++) values[i]/=(float)norm;
        return values;
      } finally {
        budget.release();
        api.call("llama_synchronize",null,new MemoryLayout[]{ADDRESS},context);
        api.call("llama_set_abort_callback",null,new MemoryLayout[]{ADDRESS,ADDRESS,ADDRESS},context,MemorySegment.NULL,MemorySegment.NULL);
      }
    }
  }

  @Override public synchronized void close() {
    if(closed) return;closed=true;
    if(!context.equals(MemorySegment.NULL)) { api.call("llama_free",null,new MemoryLayout[]{ADDRESS},context);context=MemorySegment.NULL; }
    if(!model.equals(MemorySegment.NULL)) { api.call("llama_model_free",null,new MemoryLayout[]{ADDRESS},model);model=MemorySegment.NULL; }
  }
}
