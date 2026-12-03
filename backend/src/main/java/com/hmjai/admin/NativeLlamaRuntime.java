package com.hmjai.admin;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@Component
public class NativeLlamaRuntime implements RuntimeDriver {
    private final Path logs;
    private final HttpClient http=HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(1)).followRedirects(HttpClient.Redirect.NEVER).build();

    public NativeLlamaRuntime(@Value("${HMJAI_PROJECT_ROOT:..}") String root) {
        logs=Path.of(root).toAbsolutePath().normalize().resolve(".local/logs");
    }

    @Override public boolean portFree(int port) {
        try(var socket=new ServerSocket()) {
            socket.setReuseAddress(false);
            socket.bind(new InetSocketAddress("127.0.0.1",port));
            return true;
        } catch(IOException occupied) { return false; }
    }

    static List<String> command(AdminSettings settings,Kind kind) {
        List<String> command=new ArrayList<>();
        command.add(settings.llamaExecutable());
        command.addAll(List.of("--model",kind==Kind.CHAT?settings.chatModelPath():settings.embeddingModelPath(),
                "--host","127.0.0.1","--port",kind==Kind.CHAT?"8081":"8082",
                "--ctx-size",kind==Kind.CHAT?Integer.toString(settings.contextSize()):"512",
                "--parallel","1","--threads",kind==Kind.CHAT?Integer.toString(settings.threads()):"4","--no-webui"));
        command.addAll(List.of("--threads-batch",kind==Kind.CHAT?Integer.toString(settings.promptThreads()):"4"));
        boolean gpu=kind==Kind.CHAT && settings.computeBackend().equals("VULKAN");
        command.addAll(List.of("--gpu-layers",gpu?Integer.toString(settings.gpuLayers()):"0",
                "--device",gpu?(settings.gpuDevice().isBlank()?"Vulkan0":settings.gpuDevice()):"none"));
        if(kind==Kind.CHAT) command.addAll(List.of("--jinja","--reasoning-format","none"));
        else command.addAll(List.of("--alias","bge-small-en-v1.5","--embedding"));
        return List.copyOf(command);
    }

    @Override public Running start(AdminSettings settings,Kind kind) throws IOException {
        Files.createDirectories(logs);
        Path logfile=logs.resolve("llama-"+kind.name().toLowerCase(java.util.Locale.ROOT)+"-"+UUID.randomUUID()+".log");
        Process process=processBuilder(settings,kind,logfile).start();
        int port=kind==Kind.CHAT?8081:8082;
        return new Running() {
            @Override public boolean alive() { return process.isAlive(); }
            @Override public boolean awaitReady(Instant deadline) throws IOException,InterruptedException {
                int consecutive=0;
                while(Instant.now().isBefore(deadline) && process.isAlive()) {
                    long millis=Math.min(2_000,Duration.between(Instant.now(),deadline).toMillis());
                    if(millis<=0) return false;
                    try {
                        var request=HttpRequest.newBuilder(URI.create("http://127.0.0.1:"+port+"/health")).timeout(Duration.ofMillis(millis)).GET().build();
                        int status=http.send(request,HttpResponse.BodyHandlers.discarding()).statusCode();
                        consecutive=status==200?consecutive+1:0;
                        if(consecutive>=2 && process.isAlive()) return true;
                    } catch(IOException loading) { consecutive=0; }
                    long pause=Math.min(200,Math.max(0,Duration.between(Instant.now(),deadline).toMillis()));
                    if(pause>0) Thread.sleep(pause);
                }
                return false;
            }
            @Override public String diagnostic() {
                return "Native "+kind.name().toLowerCase(java.util.Locale.ROOT)+" runtime "+(process.isAlive()?"did not become ready":"exited with code "+process.exitValue())+"; log: "+logfile;
            }
            @Override public void close() {
                if(!process.isAlive()) return;
                process.destroy();
                try {
                    if(!process.waitFor(5,TimeUnit.SECONDS)) {
                        process.destroyForcibly();
                        process.waitFor(5,TimeUnit.SECONDS);
                    }
                } catch(InterruptedException interrupted) { process.destroyForcibly();Thread.currentThread().interrupt(); }
            }
        };
    }

    ProcessBuilder processBuilder(AdminSettings settings,Kind kind,Path logfile) {
        ProcessBuilder process=new ProcessBuilder(command(settings,kind)).directory(Path.of(settings.llamaExecutable()).getParent().toFile())
                .redirectErrorStream(true).redirectOutput(logfile.toFile());
        // Windows native command-line parsing removes embedded JSON quotes. The documented
        // environment option preserves the JSON exactly without escaping paths or using a shell.
        if(kind==Kind.CHAT) process.environment().put("LLAMA_ARG_CHAT_TEMPLATE_KWARGS","{\"enable_thinking\":false}");
        else process.environment().remove("LLAMA_ARG_CHAT_TEMPLATE_KWARGS");
        process.environment().put("LLAMA_API_KEY",com.hmjai.RuntimeAccess.apiKey());
        process.environment().put("LLAMA_ARG_CORS_ORIGINS","http://127.0.0.1:8080");
        return process;
    }
}
