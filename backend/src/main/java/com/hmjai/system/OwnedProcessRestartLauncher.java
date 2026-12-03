package com.hmjai.system;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.file.*;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

@Component
public class OwnedProcessRestartLauncher implements RestartLauncher {
    record Owned(Path root, Path executable, String startedAt, Path helper, Path powershell) { }
    private final ObjectMapper mapper;
    private final ConfigurableApplicationContext context;
    private final String projectRoot;
    public OwnedProcessRestartLauncher(ObjectMapper mapper, ConfigurableApplicationContext context,
                                      @Value("${HMJAI_PROJECT_ROOT:}") String projectRoot) {
        this.mapper=mapper; this.context=context; this.projectRoot=projectRoot;
    }
    @Override public Availability availability() {
        try {owned(); return new Availability(true,null);}
        catch(Exception unavailable) {return new Availability(false,"Restart requires the verified Windows project launcher (scripts/start.ps1)");}
    }
    private Owned owned() throws IOException {
        if(!System.getProperty("os.name","").startsWith("Windows") || projectRoot.isBlank())
            throw new IOException("Unmanaged process");
        Path root=Path.of(projectRoot).toRealPath();
        Path helper=inside(root,"scripts/restart-backend.ps1");
        inside(root,"scripts/start.ps1");
        Path jar=inside(root,".local/app/hmjai-0.1.0.jar");
        inside(root,"backend/target/hmjai-0.1.0.jar");
        JsonNode config=mapper.readTree(inside(root,".local/runtime.json").toFile());
        // Installed releases serve the built UI from the JAR. Node is a development-only option.
        if(config.path("developerPreview").asBoolean(false)) {
            inside(root,"frontend/dist/index.html");
            inside(root,"frontend/node_modules/vite/bin/vite.js");
            Path node=Path.of(config.path("nodeHome").asText()).resolve("node.exe").toRealPath();
            if(!Files.isRegularFile(node)) throw new IOException("Missing configured Node runtime");
        }
        Path expectedJava=Path.of(config.path("javaHome").asText()).resolve("bin/java.exe").toRealPath();
        var current=ProcessHandle.current(); var info=current.info();
        Path command=Path.of(info.command().orElseThrow(()->new IOException("No executable identity"))).toRealPath();
        if(!command.equals(expectedJava)) throw new IOException("Unexpected JVM executable");
        String[] arguments=info.arguments().orElse(new String[0]);
        boolean ownedJar=false;
        for(int i=0;i<arguments.length-1;i++)
            if(arguments[i].equals("-jar") && Path.of(arguments[i+1]).toRealPath().equals(jar)) ownedJar=true;
        // Windows OpenJDK does not expose ProcessHandle arguments. The project launcher
        // passes only the JAR, so the JVM launch property must match that exact file.
        // Before shutdown the helper independently validates the OS CIM command line.
        if(arguments.length==0) {
            String launched=System.getProperty("sun.java.command","");
            if(!launched.isBlank()) {
                try { ownedJar=Path.of(launched).toRealPath().equals(jar); }
                catch(InvalidPathException|IOException invalid) { ownedJar=false; }
            }
        }
        if(!ownedJar) throw new IOException("JVM is not running the owned application JAR");
        Instant started=info.startInstant().orElseThrow(()->new IOException("No JVM start identity"));
        JsonNode processes=mapper.readTree(inside(root,".local/processes.json").toFile());
        for(JsonNode saved:processes) {
            if(saved.path("name").asText().equals("backend") && saved.path("id").asLong()==current.pid()) {
                if(!Path.of(saved.path("executable").asText()).toRealPath().equals(command)
                        || Math.abs(Instant.parse(saved.path("startedAt").asText()).toEpochMilli()-started.toEpochMilli())>2)
                    throw new IOException("Saved JVM identity does not match");
                Path powershell=Path.of(System.getenv("SystemRoot"),"System32/WindowsPowerShell/v1.0/powershell.exe").toRealPath();
                return new Owned(root,command,saved.path("startedAt").asText(),helper,powershell);
            }
        }
        throw new IOException("Backend process is not recorded by project launcher");
    }
    static Path inside(Path root,String relative) throws IOException {
        Path path=root.resolve(relative).toRealPath();
        if(!path.startsWith(root)) throw new IOException("Project target escapes workspace");
        return path;
    }
    @Override public void restart(UUID operationId) throws Exception {
        Owned owned=owned();
        Path folder=owned.root().resolve(".local/restarts");
        Files.createDirectories(folder);
        if(!folder.toRealPath().startsWith(owned.root())) throw new IOException("Restart directory escapes workspace");
        Path ready=folder.resolve(operationId+".ready");
        Path commit=folder.resolve(operationId+".commit");
        Path log=folder.resolve(operationId+".log");
        ProcessBuilder builder=new ProcessBuilder(owned.powershell().toString(),"-NoProfile","-NonInteractive",
                "-WindowStyle","Hidden","-ExecutionPolicy","Bypass","-File",owned.helper().toString(),
                "-ExpectedPid",Long.toString(ProcessHandle.current().pid()),"-ExpectedExecutable",owned.executable().toString(),
                "-ExpectedStartedAt",owned.startedAt(),"-OperationId",operationId.toString());
        builder.directory(owned.root().toFile());
        builder.environment().remove("HMJAI_ADMIN_PASSWORD");
        builder.redirectErrorStream(true).redirectOutput(log.toFile());
        Process helper=builder.start();
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(10);
        while(!Files.isRegularFile(ready)) {
            if(!helper.isAlive() || System.nanoTime()>until) throw new IOException("Restart helper did not verify its targets");
            Thread.sleep(50);
        }
        // Two-phase handshake: helper cannot restart unless shutdown was successfully scheduled.
        var scheduler=Executors.newSingleThreadScheduledExecutor(r->{var thread=new Thread(r,"owned-backend-restart");thread.setDaemon(true);return thread;});
        try {
            scheduler.schedule(()->{
                if(!Files.isRegularFile(commit)) return;
                int code=SpringApplication.exit(context,()->0);
                System.exit(code);
            },2,TimeUnit.SECONDS);
            Files.writeString(commit,operationId.toString(),StandardOpenOption.CREATE_NEW);
        } catch(Exception failed) {scheduler.shutdownNow();throw failed;}
    }
}
