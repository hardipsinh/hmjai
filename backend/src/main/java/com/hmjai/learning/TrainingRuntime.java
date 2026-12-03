package com.hmjai.learning;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/** Optional fixed executable contract. Browser requests cannot supply commands or paths. */
@Component
public class TrainingRuntime {
  public record Readiness(boolean enabled,boolean ready,List<String> reasons,List<String> operations) {}
  private final ObjectMapper mapper;
  private final String python,runner,environment,runnerHash;
  private final Path root;
  private final long timeoutSeconds;
  private volatile Readiness cached;
  private volatile Instant checked=Instant.EPOCH;
  public TrainingRuntime(ObjectMapper mapper,
      @Value("${HMJAI_TRAINING_PYTHON:}") String python,
      @Value("${HMJAI_TRAINING_RUNNER:}") String runner,
      @Value("${HMJAI_TRAINING_ENV:}") String environment,
      @Value("${HMJAI_TRAINING_RUNNER_SHA256:}") String runnerHash,
      @Value("${HMJAI_TRAINING_ARTIFACT_ROOT:${user.home}/.hmjai/training}") String root,
      @Value("${HMJAI_TRAINING_TIMEOUT_SECONDS:7200}") long timeoutSeconds) {
    this.mapper=mapper;this.python=python;this.runner=runner;this.environment=environment;this.runnerHash=runnerHash;
    this.root=Path.of(root).toAbsolutePath().normalize();this.timeoutSeconds=Math.max(60,Math.min(86400,timeoutSeconds));
  }
  public synchronized Readiness readiness(boolean enabled) {
    var operations=List.of("TRAIN","CONVERT","EVALUATE");
    if(!enabled)return new Readiness(false,false,List.of("Optional training is disabled by the administrator"),operations);
    if(cached!=null && checked.plusSeconds(300).isAfter(Instant.now()))return cached;
    List<String> reasons=new ArrayList<>();
    for(var file:Map.of("Python executable",python,"Trusted runner",runner,"Training environment",environment).entrySet()) {
      try {if(file.getValue().isBlank() || !Path.of(file.getValue()).isAbsolute() || !Files.isRegularFile(Path.of(file.getValue())))reasons.add(file.getKey()+" is not configured as an existing absolute file");}
      catch(InvalidPathException invalid){reasons.add(file.getKey()+" path is invalid");}
    }
    try {
      if(!runnerHash.matches("[a-f0-9]{64}") || !runnerHash.equals(sha(Path.of(runner))))reasons.add("Trusted runner checksum is missing or mismatched");
    }catch(Exception invalid){if(reasons.isEmpty())reasons.add("Trusted runner checksum could not be verified");}
    if(reasons.isEmpty())try {
      Process process=start(List.of("--check","--environment",environment));
      var output=new ByteArrayOutputStream();Thread reader=Thread.ofVirtual().start(()->drain(process.getInputStream(),output,32000));
      if(!process.waitFor(60,TimeUnit.SECONDS)){stop(process);reasons.add("Training environment readiness check timed out");}
      else {reader.join(1000);JsonNode check=mapper.readTree(output.toByteArray());if(process.exitValue()!=0 || check==null || !check.path("ready").asBoolean())reasons.add("Optional Python dependencies, local base model, or llama.cpp tools are not ready; run runner.py --check manually for details");}
    }catch(Exception invalid){reasons.add("Training environment readiness check failed");}
    cached=new Readiness(true,reasons.isEmpty(),List.copyOf(reasons),operations);checked=Instant.now();return cached;
  }
  public Path directory(UUID id) throws IOException {
    Files.createDirectories(root);Path canonical=root.toRealPath();Path directory=canonical.resolve(id.toString());
    Files.createDirectories(directory);if(!directory.toRealPath().startsWith(canonical))throw new IOException("Training artifact path escapes configured root");return directory;
  }
  public Path directory(UUID id,UUID leaseToken) throws IOException {
    Path job=directory(id);Path attempt=job.resolve(leaseToken.toString());Files.createDirectories(attempt);
    if(!attempt.toRealPath().startsWith(job.toRealPath()))throw new IOException("Training attempt path escapes its job");return attempt;
  }
  public JsonNode execute(UUID jobId,UUID leaseToken,JsonNode request,BooleanSupplier heartbeat) throws Exception {
    if(!readiness(true).ready())throw new IOException("Training environment is not ready");
    // Check the trusted runner again immediately before executing it.
    if(!runnerHash.equals(sha(Path.of(runner))))throw new IOException("Training runner checksum changed");
    Path directory=directory(jobId,leaseToken);Path input=directory.resolve("request.json");
    mapper.writeValue(input.toFile(),request);
    Process process=start(List.of("--environment",environment,"--request",input.toString(),"--output",directory.toString()));
    Thread reader=Thread.ofVirtual().start(()->drain(process.getInputStream(),null,0));
    long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(timeoutSeconds);
    try {
      while(!process.waitFor(10,TimeUnit.SECONDS)) {
        if(System.nanoTime()>end)throw new IOException("Training operation reached its configured timeout");
        if(!heartbeat.getAsBoolean())throw new IOException("Training job approval or lease is no longer current");
      }
      reader.join(1000);if(process.exitValue()!=0)throw new IOException("Optional runner failed; inspect the trusted environment locally");
      if(!heartbeat.getAsBoolean())throw new IOException("Training job lease lost before publication");
      Path result=directory.resolve("result.json");if(!Files.isRegularFile(result) || Files.size(result)>64000)throw new IOException("Training result is missing or oversized");
      return mapper.readTree(result.toFile());
    }finally {stop(process);}
  }
  private Process start(List<String> arguments) throws IOException {
    var command=new ArrayList<String>();command.add(python);command.add("-I");command.add(runner);command.addAll(arguments);
    var builder=new ProcessBuilder(command).redirectErrorStream(true);
    // The dedicated environment is offline and receives no application DB/admin/API credentials.
    var previous=Map.copyOf(builder.environment());builder.environment().clear();
    for(String key:List.of("SystemRoot","WINDIR","PATH","TEMP","TMP","HOME","USERPROFILE","CUDA_PATH","LD_LIBRARY_PATH"))if(previous.containsKey(key))builder.environment().put(key,previous.get(key));
    builder.environment().put("HF_HUB_OFFLINE","1");builder.environment().put("TRANSFORMERS_OFFLINE","1");builder.environment().put("HF_DATASETS_OFFLINE","1");builder.environment().put("WANDB_DISABLED","true");
    return builder.start();
  }
  static void stop(Process process) {process.descendants().forEach(child->{try{child.destroyForcibly();}catch(Exception ignored){}});if(process.isAlive())process.destroyForcibly();}
  private static void drain(InputStream stream,ByteArrayOutputStream capture,int max) {try(stream){byte[] buffer=new byte[4096];int count;while((count=stream.read(buffer))>=0)if(capture!=null && capture.size()<max)capture.write(buffer,0,Math.min(count,max-capture.size()));}catch(IOException ignored){}}
  static String sha(Path path) throws IOException {try(var in=Files.newInputStream(path)){var digest=MessageDigest.getInstance("SHA-256");byte[] buffer=new byte[65536];int read;while((read=in.read(buffer))!=-1)digest.update(buffer,0,read);return HexFormat.of().formatHex(digest.digest());}catch(java.security.NoSuchAlgorithmException impossible){throw new IllegalStateException(impossible);}}
}
