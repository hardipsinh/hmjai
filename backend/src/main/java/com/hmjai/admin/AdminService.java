package com.hmjai.admin;

import com.hmjai.ApiException;
import com.hmjai.AppProperties;
import com.hmjai.AskService;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;

@Service
public class AdminService implements AutoCloseable {
    public enum RuntimeState { STOPPED,LOADING,READY,ERROR }
    public record RuntimeView(RuntimeState state,boolean managed,String error,String modelVersion,String modelFingerprint,String runtimeMode) { }
    public record Config(AdminSettings settings,RuntimeView runtime) { }
    private record Active(AdminSettings settings,ModelIdentity identity,RuntimeDriver.Running chat,RuntimeDriver.Running embedding) {
        void close() { if(embedding!=null) embedding.close();chat.close(); }
        boolean alive() { return chat.alive() && (embedding==null || embedding.alive()); }
    }
    private final AdminRepository repository;
    private final SettingsValidator validator;
    private final RuntimeDriver driver;
    private final AppProperties properties;
    private final AskService ask;
    private final Semaphore switching=new Semaphore(1);
    private final ExecutorService executor=Executors.newVirtualThreadPerTaskExecutor();
    private final Object stateLock=new Object();
    private volatile AdminSettings desired;
    private volatile RuntimeView runtime;
    private volatile Active active;
    private volatile boolean closing;

    public AdminService(AdminRepository repository,SettingsValidator validator,RuntimeDriver driver,AppProperties properties,AskService ask,
                        @Value("${HMJAI_LLAMA_EXECUTABLE:}") String executable,
                        @Value("${HMJAI_CHAT_MODEL_PATH:}") String chatModel,
                        @Value("${HMJAI_EMBEDDING_MODEL_PATH:}") String embeddingModel) {
        this.repository=repository;this.validator=validator;this.driver=driver;this.properties=properties;this.ask=ask;
        desired=new AdminSettings(executable,chatModel,embeddingModel,properties.getContextSize(),properties.getMaxTokens(),8,properties.getTimeoutSeconds(),
                properties.getRuntimeMode(),properties.getNativeLibraryDirectory());
        runtime=view(RuntimeState.STOPPED,false,null);
    }

    @EventListener(ApplicationReadyEvent.class)
    public void initialize() {
        try {
            desired=repository.load().orElse(desired);
            validator.validate(desired);
        } catch(Exception unavailable) {
            runtime=view(RuntimeState.STOPPED,false,message(unavailable));
            return;
        }
        try { activate(); }
        catch(Exception unavailable) { runtime=view(RuntimeState.ERROR,false,message(unavailable)); }
    }

    public Config config() {
        synchronized(stateLock) {
            if(runtime.state()==RuntimeState.READY && active!=null && !active.alive())
                runtime=view(RuntimeState.ERROR,true,"A managed native runtime exited; inspect .local/logs and activate again");
            return new Config(desired,runtime);
        }
    }

    public synchronized Config save(AdminSettings settings) {
        validator.validate(settings);
        repository.save(settings);
        desired=settings;
        return config();
    }

    public UUID activate() {
        if(closing) throw new ApiException("RUNTIME_CLOSING","Application is shutting down",503);
        AdminSettings selected=validator.validate(desired);
        if(!switching.tryAcquire()) throw busy();
        AskService.RuntimeLease lease=null;
        RuntimeView previousView=runtime;
        try {
            if(active==null) ensurePortsFree(selected);
            lease=ask.pauseForRuntimeChange();
            UUID id=UUID.randomUUID();
            runtime=view(RuntimeState.LOADING,true,null);
            AskService.RuntimeLease held=lease;
            executor.submit(()->{
                try { switchTo(selected); }
                finally { held.close();switching.release(); }
            });
            return id;
        } catch(RuntimeException failure) {
            runtime=previousView;
            if(lease!=null) lease.close();
            switching.release();
            throw failure;
        }
    }

    private void switchTo(AdminSettings selected) {
        Active previous=active;
        boolean stoppedPrevious=false;
        RuntimeDriver.Running chat=null,embedding=null;
        try {
            Instant deadline=Instant.now().plusSeconds(120);
            validator.validate(selected);
            ModelIdentity identity=ModelIdentity.read(selected.chatModelPath(),deadline);
            if(previous!=null) {
                previous.close();stoppedPrevious=true;
                synchronized(stateLock) { active=null; }
            }
            ensurePortsFree(selected);
            chat=driver.start(selected,RuntimeDriver.Kind.CHAT);
            if(!chat.awaitReady(deadline)) throw new IOException(chat.diagnostic());
            if(!selected.embeddingModelPath().isBlank()) {
                embedding=driver.start(selected,RuntimeDriver.Kind.EMBEDDING);
                if(!embedding.awaitReady(deadline)) throw new IOException(embedding.diagnostic());
            }
            identity.verifyUnchanged();
            if(closing) throw new IOException("Application is shutting down");
            synchronized(stateLock) {
                if(closing) throw new IOException("Application is shutting down");
                active=new Active(selected,identity,chat,embedding);
                apply(selected,identity);
                runtime=view(RuntimeState.READY,true,null);
            }
            chat=null;embedding=null;
        } catch(Exception failed) {
            if(embedding!=null) embedding.close();
            if(chat!=null) chat.close();
            if(closing) return;
            String error="Activation failed: "+message(failed);
            if(previous!=null && !stoppedPrevious && previous.alive()) {
                synchronized(stateLock) { active=previous;runtime=view(RuntimeState.READY,true,error+"; previous model kept running"); }
            } else if(previous!=null && stoppedPrevious) {
                restore(previous,error);
            } else {
                synchronized(stateLock) { active=null;runtime=view(RuntimeState.ERROR,false,error); }
            }
        }
    }

    private void restore(Active previous,String failure) {
        RuntimeDriver.Running chat=null,embedding=null;
        try {
            Instant deadline=Instant.now().plusSeconds(120);
            validator.validate(previous.settings());
            ModelIdentity identity=ModelIdentity.read(previous.settings().chatModelPath(),deadline);
            if(!identity.fingerprint().equals(previous.identity().fingerprint())) throw new IOException("Previous model file changed; rollback cannot preserve its identity");
            ensurePortsFree(previous.settings());
            chat=driver.start(previous.settings(),RuntimeDriver.Kind.CHAT);
            if(!chat.awaitReady(deadline)) throw new IOException(chat.diagnostic());
            if(!previous.settings().embeddingModelPath().isBlank()) {
                embedding=driver.start(previous.settings(),RuntimeDriver.Kind.EMBEDDING);
                if(!embedding.awaitReady(deadline)) throw new IOException(embedding.diagnostic());
            }
            identity.verifyUnchanged();
            synchronized(stateLock) {
                if(closing) throw new IOException("Application is shutting down");
                active=new Active(previous.settings(),identity,chat,embedding);
                apply(previous.settings(),identity);
                runtime=view(RuntimeState.READY,true,failure+"; previous model restored");
            }
        } catch(Exception rollbackFailed) {
            if(embedding!=null) embedding.close();
            if(chat!=null) chat.close();
            synchronized(stateLock) { active=null;runtime=view(RuntimeState.ERROR,false,failure+"; rollback failed: "+message(rollbackFailed)); }
        }
    }

    public Config stop() {
        if(!switching.tryAcquire()) throw busy();
        try(var lease=ask.pauseForRuntimeChange()) {
            Active managed=active;
            if(managed==null && !properties.getRuntimeMode().equals("EMBEDDED") && !driver.portFree(8081)) throw new ApiException("EXTERNAL_RUNTIME","Port 8081 belongs to an external server; it will not be stopped",409);
            if(managed!=null) managed.close();
            synchronized(stateLock) { active=null;runtime=view(RuntimeState.STOPPED,false,null); }
            return config();
        } finally { switching.release(); }
    }

    private void ensurePortsFree(AdminSettings settings) {
        if(settings.runtimeMode().equals("EMBEDDED")) return;
        if(!driver.portFree(8081) || (!settings.embeddingModelPath().isBlank() && !driver.portFree(8082)))
            throw new ApiException("EXTERNAL_RUNTIME","Required loopback port is occupied by an external server; stop it yourself before activation",409);
    }

    private void apply(AdminSettings settings,ModelIdentity identity) {
        properties.setLlamaUrl("http://127.0.0.1:8081");
        properties.setRuntimeMode(settings.runtimeMode());
        properties.setContextSize(settings.contextSize());
        properties.setMaxTokens(settings.maxTokens());
        properties.setTimeoutSeconds(settings.requestTimeoutSeconds());
        properties.setComputeBackend(settings.computeBackend());
        properties.setGpuLayers(settings.computeBackend().equals("CPU")?0:settings.gpuLayers());
        properties.setComputeDevice(settings.computeBackend().equals("CPU")?"CPU":(settings.gpuDevice().isBlank()?"Vulkan0":settings.gpuDevice()));
        properties.setInferenceProfile(settings.threads()+":"+settings.promptThreads()+":"+settings.computeBackend()+":"+properties.getGpuLayers()+":"+properties.getComputeDevice());
        properties.setModelVersion(identity.version());
        properties.setModelFingerprint(identity.fingerprint());
    }
    private RuntimeView view(RuntimeState state,boolean managed,String error) {
        return new RuntimeView(state,managed,error,properties.getModelVersion(),properties.getModelFingerprint(),properties.getRuntimeMode());
    }
    private static ApiException busy() { return new ApiException("MODEL_SWITCHING","A native runtime change is already in progress",409); }
    private static String message(Exception error) {
        String value=error.getMessage()==null?error.getClass().getSimpleName():error.getMessage();
        return value.substring(0,Math.min(1800,value.length()));
    }
    @Override @PreDestroy public void close() {
        closing=true;
        executor.shutdownNow();
        synchronized(stateLock) { if(active!=null) active.close();active=null;runtime=view(RuntimeState.STOPPED,false,null); }
    }
}
