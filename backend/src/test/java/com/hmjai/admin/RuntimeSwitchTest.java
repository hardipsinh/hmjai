package com.hmjai.admin;

import com.hmjai.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RuntimeSwitchTest {
  @TempDir Path directory;
  @Test void activeModeChangesOnlyAfterActivationAndRestoresAcrossModesOnFailure() throws Exception {
    var initial=SettingsValidatorTest.valid(directory,"chat.gguf");
    var embedded=new AdminSettings(initial.llamaExecutable(),initial.chatModelPath(),"",4096,512,8,120,"EMBEDDED",directory.toString());
    var validator=mock(SettingsValidator.class);
    when(validator.validate(any())).thenAnswer(call->call.getArgument(0));
    var driver=mock(RuntimeDriver.class);
    when(driver.portFree(anyInt())).thenReturn(true);
    var running=mock(RuntimeDriver.Running.class);
    when(running.alive()).thenReturn(true);when(running.awaitReady(any())).thenReturn(true);
    when(driver.start(any(),any())).thenReturn(running);
    var properties=new AppProperties();
    var ask=new AskService(null,null,null,properties,null);
    try(var service=new AdminService(mock(AdminRepository.class),validator,driver,properties,ask,initial.llamaExecutable(),initial.chatModelPath(),"")) {
      service.activate();await(service);
      service.save(embedded);
      assertThat(service.config().settings().runtimeMode()).isEqualTo("EMBEDDED");
      assertThat(service.config().runtime().runtimeMode()).isEqualTo("SERVER");
      service.activate();await(service);
      assertThat(properties.getRuntimeMode()).isEqualTo("EMBEDDED");
      // Failed SERVER switch must restore the previous EMBEDDED model, not silently choose a new mode.
      when(driver.start(argThat(s->s.runtimeMode().equals("SERVER")),any())).thenThrow(new java.io.IOException("fixture failure"));
      service.save(initial);service.activate();await(service);
      assertThat(service.config().runtime().state()).isEqualTo(AdminService.RuntimeState.READY);
      assertThat(service.config().runtime().runtimeMode()).isEqualTo("EMBEDDED");
      assertThat(service.config().runtime().error()).contains("restored");
    }
  }
  private void await(AdminService service) throws InterruptedException {
    long deadline=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(5);
    while(service.config().runtime().state()==AdminService.RuntimeState.LOADING && System.nanoTime()<deadline) Thread.sleep(10);
    assertThat(service.config().runtime().state()).isNotEqualTo(AdminService.RuntimeState.LOADING);
  }
}
