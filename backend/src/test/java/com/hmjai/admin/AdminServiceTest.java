package com.hmjai.admin;

import com.hmjai.ApiException;
import com.hmjai.AppProperties;
import com.hmjai.AskService;
import com.hmjai.SchemaGuard;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminServiceTest {
    @TempDir Path directory;
    @Test void freshDefaultsHonorBoundEmbeddedRuntimeAndNativeDirectory() {
        var source=new MapConfigurationPropertySource(Map.of(
                "hmjai.runtime-mode","EMBEDDED",
                "hmjai.native-library-directory",directory.resolve("native libraries").toString()));
        var properties=new Binder(source).bind("hmjai",Bindable.of(AppProperties.class)).get();
        try(var service=new AdminService(mock(AdminRepository.class),new SettingsValidator(),new Driver(),properties,
                mock(AskService.class),"","chat.gguf","embedding.gguf")) {
            var settings=service.config().settings();
            assertThat(settings.runtimeMode()).isEqualTo("EMBEDDED");
            assertThat(settings.nativeLibraryDirectory()).isEqualTo(directory.resolve("native libraries").toString());
            assertThat(settings.llamaExecutable()).isEmpty();
            assertThat(settings.chatModelPath()).isEqualTo("chat.gguf");
            assertThat(settings.embeddingModelPath()).isEqualTo("embedding.gguf");
        }
    }
    @Test void unconfiguredFreshInstallKeepsServerRuntimeDefault() {
        try(var service=new AdminService(mock(AdminRepository.class),new SettingsValidator(),new Driver(),new AppProperties(),
                mock(AskService.class),"llama-server.exe","chat.gguf","")) {
            assertThat(service.config().settings().runtimeMode()).isEqualTo("SERVER");
            assertThat(service.config().settings().nativeLibraryDirectory()).isEmpty();
        }
    }
    @Test void savedDatabaseSettingsOverrideFreshEmbeddedDefaultsOnInitialization() throws Exception {
        var saved=SettingsValidatorTest.valid(directory,"saved.gguf");
        var repository=mock(AdminRepository.class);
        when(repository.load()).thenReturn(Optional.of(saved));
        var source=new MapConfigurationPropertySource(Map.of(
                "hmjai.runtime-mode","EMBEDDED",
                "hmjai.native-library-directory",directory.resolve("relocated-native").toString()));
        var properties=new Binder(source).bind("hmjai",Bindable.of(AppProperties.class)).get();
        var driver=new Driver();
        try(var service=new AdminService(repository,new SettingsValidator(),driver,properties,
                new AskService(null,null,null,properties,null),"","unconfigured.gguf","")) {
            service.initialize();await(service);
            assertThat(service.config().settings()).isEqualTo(saved);
            assertThat(service.config().runtime().state()).isEqualTo(AdminService.RuntimeState.READY);
            assertThat(driver.started).containsExactly(saved);
            assertThat(properties.getRuntimeMode()).isEqualTo("SERVER");
        }
    }
    @Test void invalidSaveRetainsDesiredConfigAndNeverPersists() throws Exception {
        var settings=SettingsValidatorTest.valid(directory,"old.gguf");
        var repository=mock(AdminRepository.class);
        try(var service=service(settings,repository,new Driver(),new AppProperties(),mock(AskService.class))) {
            var invalid=new AdminSettings(settings.llamaExecutable(),directory.resolve("missing.gguf").toString(),"",4096,512,4,120);
            assertThatThrownBy(()->service.save(invalid)).isInstanceOf(IllegalArgumentException.class);
            assertThat(service.config().settings()).isEqualTo(settings);
            verify(repository,never()).save(any());
        }
    }
    @Test void activeRequestRejectsSwitchBeforeProcessLaunch() throws Exception {
        var settings=SettingsValidatorTest.valid(directory,"old.gguf");
        var ask=new AskService(null,null,new SchemaGuard(new ObjectMapper()),new AppProperties(),null);
        var request=ask.create(new AskService.Request("active request",null,"OFFLINE",null));
        Driver driver=new Driver();
        try(var service=service(settings,mock(AdminRepository.class),driver,new AppProperties(),ask)) {
            assertThatThrownBy(service::activate).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status).isEqualTo(409));
            assertThat(driver.started).isEmpty();
        } finally { ask.discard(request); }
    }
    @Test void failedReplacementRestoresOldRuntimeAndIdentity() throws Exception {
        var old=SettingsValidatorTest.valid(directory,"old.gguf");
        Driver driver=new Driver();AppProperties properties=new AppProperties();
        var ask=new AskService(null,null,null,properties,null);
        try(var service=service(old,mock(AdminRepository.class),driver,properties,ask)) {
            service.activate();await(service);
            String fingerprint=properties.getModelFingerprint();
            assertThat(service.config().runtime().state()).isEqualTo(AdminService.RuntimeState.READY);
            var replacement=SettingsValidatorTest.valid(directory,"replacement.gguf");
            java.nio.file.Files.write(Path.of(replacement.chatModelPath()),new byte[]{99},java.nio.file.StandardOpenOption.APPEND);
            service.save(replacement);driver.failModel="replacement.gguf";
            service.activate();await(service);
            assertThat(properties.getModelVersion()).isEqualTo("old");
            assertThat(properties.getModelFingerprint()).isEqualTo(fingerprint);
            assertThat(service.config().runtime().state()).isEqualTo(AdminService.RuntimeState.READY);
            assertThat(service.config().runtime().error()).contains("restored");
            assertThat(driver.started).extracting(s->Path.of(s.chatModelPath()).getFileName().toString()).containsExactly("old.gguf","replacement.gguf","old.gguf");
        }
    }
    @Test void externalServerIsNeverStoppedOrAdopted() throws Exception {
        var settings=SettingsValidatorTest.valid(directory,"old.gguf");
        Driver driver=new Driver();driver.portFree=false;
        try(var service=service(settings,mock(AdminRepository.class),driver,new AppProperties(),mock(AskService.class))) {
            assertThatThrownBy(service::activate).isInstanceOfSatisfying(ApiException.class,e->assertThat(e.status).isEqualTo(409));
            assertThat(driver.started).isEmpty();
            assertThat(service.config().runtime().managed()).isFalse();
        }
    }
    private static AdminService service(AdminSettings s,AdminRepository repository,Driver driver,AppProperties props,AskService ask) {
        return new AdminService(repository,new SettingsValidator(),driver,props,ask,s.llamaExecutable(),s.chatModelPath(),s.embeddingModelPath());
    }
    private static void await(AdminService service) throws Exception {
        long end=System.nanoTime()+java.time.Duration.ofSeconds(5).toNanos();
        while(service.config().runtime().state()==AdminService.RuntimeState.LOADING && System.nanoTime()<end) Thread.sleep(10);
        assertThat(service.config().runtime().state()).isNotEqualTo(AdminService.RuntimeState.LOADING);
    }
    private static class Driver implements RuntimeDriver {
        final List<AdminSettings> started=new ArrayList<>();
        volatile String failModel;
        boolean portFree=true;
        @Override public boolean portFree(int port) { return portFree; }
        @Override public Running start(AdminSettings settings,Kind kind) {
            started.add(settings);
            boolean succeeds=!Path.of(settings.chatModelPath()).getFileName().toString().equals(failModel);
            return new Running() {
                @Override public boolean awaitReady(Instant deadline) { return succeeds; }
                @Override public boolean alive() { return true; }
                @Override public void close() { }
            };
        }
    }
}
