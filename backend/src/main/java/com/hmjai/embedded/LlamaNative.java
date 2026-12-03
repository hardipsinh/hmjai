package com.hmjai.embedded;

import java.lang.foreign.*;
import java.lang.invoke.MethodHandle;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.io.*;
import java.nio.charset.StandardCharsets;
import static java.lang.foreign.ValueLayout.*;

/** Hand-mapped llama.cpp b11960 C ABI, Windows x64 only. Never load another ABI with these layouts. */
public final class LlamaNative {
  public static final String VERSION = "llama.cpp-b11960-ffm-v1";
  public static final String DLL_SHA256 = "af13ed8cb1454a80689dbd390310995b6c4b23333e096152453fe6d0fef17356";
  static final StructLayout MODEL_PARAMS = MemoryLayout.structLayout(
      ADDRESS.withName("devices"), ADDRESS.withName("tensor_buft_overrides"), JAVA_INT.withName("n_gpu_layers"),
      JAVA_INT,JAVA_INT,JAVA_INT,JAVA_INT,MemoryLayout.paddingLayout(4),
      ADDRESS,ADDRESS.withName("progress_callback"),ADDRESS,ADDRESS,MemoryLayout.sequenceLayout(6,JAVA_BOOLEAN),MemoryLayout.paddingLayout(2));
  static final StructLayout CONTEXT_PARAMS = MemoryLayout.structLayout(
      JAVA_INT.withName("n_ctx"),JAVA_INT.withName("n_batch"),JAVA_INT.withName("n_ubatch"),JAVA_INT.withName("n_seq_max"),
      JAVA_INT,JAVA_INT,JAVA_INT,JAVA_INT.withName("n_threads"),JAVA_INT.withName("n_threads_batch"),
      JAVA_INT,JAVA_INT,JAVA_INT,JAVA_INT,JAVA_INT,MemoryLayout.sequenceLayout(8,JAVA_FLOAT),
      ADDRESS,ADDRESS,JAVA_INT,JAVA_INT,JAVA_LONG,ADDRESS,ADDRESS,
      JAVA_BOOLEAN.withName("embeddings"),MemoryLayout.sequenceLayout(5,JAVA_BOOLEAN),MemoryLayout.paddingLayout(2),ADDRESS,JAVA_LONG,ADDRESS);
  static final StructLayout BATCH = MemoryLayout.structLayout(
      JAVA_INT,MemoryLayout.paddingLayout(4),ADDRESS,ADDRESS,ADDRESS,ADDRESS,ADDRESS,ADDRESS);
  private static LlamaNative instance;
  // Native backends are process-global. Keep DLL arenas alive until JVM exit; models are freed separately.
  private final Arena libraries = Arena.ofShared();
  private final SymbolLookup symbols;
  private final Path directory;
  private final Map<String,MethodHandle> functions = new ConcurrentHashMap<>();
  private static final Linker LINKER = Linker.nativeLinker();

  public static void validateDirectory(String value) {
    if(!System.getProperty("os.name").startsWith("Windows") || !System.getProperty("os.arch").equals("amd64"))
      throw new IllegalArgumentException("Embedded b11960 currently requires Windows x64");
    if(value==null || value.isBlank()) throw new IllegalArgumentException("Native library directory is required for EMBEDDED mode");
    Path path=Path.of(value);
    if(!path.isAbsolute() || !Files.isDirectory(path)) throw new IllegalArgumentException("Native library directory must be an existing absolute directory");
    for(String name : List.of("llama.dll","ggml.dll","ggml-base.dll","libomp.dll"))
      if(!Files.isRegularFile(path.resolve(name))) throw new IllegalArgumentException("Missing native dependency: "+name);
    try(var files=Files.list(path)) {
      if(files.noneMatch(p->p.getFileName().toString().toLowerCase(Locale.ROOT).startsWith("ggml-cpu-") && p.toString().toLowerCase(Locale.ROOT).endsWith(".dll")))
        throw new IllegalArgumentException("Native directory has no CPU backend DLL");
    } catch(java.io.IOException error) { throw new IllegalArgumentException("Cannot inspect native directory",error); }
    try(var source=LlamaNative.class.getResourceAsStream("/native/b11960-windows-x64.sha256")) {
      if(source==null) throw new IllegalStateException("Bundled native checksum manifest is missing");
      Map<String,String> hashes=new HashMap<>();
      new BufferedReader(new InputStreamReader(source,StandardCharsets.US_ASCII)).lines().forEach(line -> {
        var parts=line.split("  ",2);hashes.put(parts[1],parts[0]);
      });
      try(var files=Files.list(path)) {
        for(Path file:files.filter(p->p.toString().toLowerCase(Locale.ROOT).endsWith(".dll")).toList()) {
          String expected=hashes.get(file.getFileName().toString().toLowerCase(Locale.ROOT));
          if(expected==null) throw new IllegalArgumentException("Unrecognized DLL in native directory: "+file.getFileName());
          var digest=MessageDigest.getInstance("SHA-256");
          try(var input=Files.newInputStream(file)) {
            byte[] buffer=new byte[65536];int read;
            while((read=input.read(buffer))>=0) digest.update(buffer,0,read);
          }
          if(!HexFormat.of().formatHex(digest.digest()).equals(expected))
            throw new IllegalArgumentException("Embedded binding requires the pinned llama.cpp b11960 DLLs; incompatible or modified file: "+file.getFileName());
        }
      }
    } catch(IllegalArgumentException error) { throw error; }
    catch(Exception error) { throw new IllegalArgumentException("Cannot verify native library",error); }
  }

  public static synchronized LlamaNative load(String value) {
    validateDirectory(value);
    Path directory=Path.of(value).toAbsolutePath().normalize();
    if(instance!=null) {
      if(!instance.directory.equals(directory)) throw new IllegalArgumentException("Native library directory is fixed after first load; restart Java to change it");
      return instance;
    }
    instance=new LlamaNative(directory);
    return instance;
  }

  private LlamaNative(Path directory) {
    this.directory=directory;
    SymbolLookup lookup=SymbolLookup.libraryLookup(directory.resolve("libomp.dll"),libraries);
    for(String name : List.of("ggml-base.dll","ggml.dll","llama.dll"))
      lookup=SymbolLookup.libraryLookup(directory.resolve(name),libraries).or(lookup);
    symbols=lookup;
    try(var arena=Arena.ofConfined()) {
      // Select the supported CPU variant. Registration does not start servers or connections.
      call("ggml_backend_load_all_from_path",null,new MemoryLayout[]{ADDRESS},arena.allocateFrom(directory.toString()));
      call("llama_backend_init",null,new MemoryLayout[]{});
    }
  }

  Object call(String name,MemoryLayout result,MemoryLayout[] args,Object... values) {
    var method=functions.computeIfAbsent(name,key -> LINKER.downcallHandle(
        symbols.find(key).orElseThrow(()->new IllegalStateException("Missing native export "+key)),
        result==null?FunctionDescriptor.ofVoid(args):FunctionDescriptor.of(result,args)));
    try { return method.invokeWithArguments(values); }
    catch(RuntimeException|Error error) { throw error; }
    catch(Throwable error) { throw new IllegalStateException("Native call failed: "+name,error); }
  }
  MemorySegment ptr(String name,MemoryLayout[] args,Object... values) { return (MemorySegment)call(name,ADDRESS,args,values); }
  MemorySegment vulkanDevice(String requested) {
    String selected=requested.isBlank()?"Vulkan0":requested;
    long count=(long)call("ggml_backend_dev_count",JAVA_LONG,new MemoryLayout[]{});
    for(long i=0;i<count;i++) {
      var device=ptr("ggml_backend_dev_get",new MemoryLayout[]{JAVA_LONG},i);
      String name=ptr("ggml_backend_dev_name",new MemoryLayout[]{ADDRESS},device).reinterpret(256).getString(0);
      int type=integer("ggml_backend_dev_type",new MemoryLayout[]{ADDRESS},device);
      if(name.equals(selected) && (type==1 || type==2)) return device;
    }
    throw new IllegalArgumentException("Requested Vulkan GPU is unavailable: "+selected+". Select CPU or install a compatible Intel graphics driver.");
  }
  int integer(String name,MemoryLayout[] args,Object... values) { return (int)call(name,JAVA_INT,args,values); }
  boolean bool(String name,MemoryLayout[] args,Object... values) { return (boolean)call(name,JAVA_BOOLEAN,args,values); }
  MemorySegment struct(String name,StructLayout layout,Arena arena) {
    return (MemorySegment)call(name,layout,new MemoryLayout[]{},arena);
  }
  static MemorySegment require(MemorySegment pointer,String description) {
    if(pointer.equals(MemorySegment.NULL)) throw new IllegalStateException(description);
    return pointer;
  }
  static long offset(StructLayout layout,String field) { return layout.byteOffset(MemoryLayout.PathElement.groupElement(field)); }
}
