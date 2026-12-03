package com.hmjai.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.*;
import static org.assertj.core.api.Assertions.*;

class OwnedProcessRestartLauncherTest {
    @TempDir Path directory;
    @Test void unmanagedApplicationNeverAdvertisesRestart() {
        var launcher=new OwnedProcessRestartLauncher(new ObjectMapper(),null,"");
        assertThat(launcher.availability().supported()).isFalse();
        assertThatThrownBy(()->launcher.restart(java.util.UUID.randomUUID())).isInstanceOf(java.io.IOException.class);
    }
    @Test void targetMustResolveInsideProjectRoot() throws Exception {
        Path project=Files.createDirectory(directory.resolve("project"));
        Files.writeString(directory.resolve("outside.ps1"),"exit");
        assertThatThrownBy(()->OwnedProcessRestartLauncher.inside(project,"../outside.ps1"))
                .isInstanceOf(java.io.IOException.class).hasMessageContaining("escapes workspace");
    }
    @Test void missingLauncherTargetIsRejected() {
        assertThatThrownBy(()->OwnedProcessRestartLauncher.inside(directory,"scripts/start.ps1"))
                .isInstanceOf(java.io.IOException.class);
    }
}
