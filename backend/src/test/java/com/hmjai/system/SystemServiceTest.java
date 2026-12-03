package com.hmjai.system;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.hmjai.*;
import com.hmjai.admin.AdminService;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SystemServiceTest {
    @Test void unmanagedProcessCannotRestart() {
        var launcher = new FakeLauncher(); launcher.available = false;
        var ask = mock(AskService.class);
        var service = new SystemService(ask, admin(false), new AppProperties(), launcher);
        assertThatThrownBy(service::restart).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code).isEqualTo("RESTART_UNAVAILABLE"));
        verify(ask, never()).pauseForRuntimeChange();
        assertThat(launcher.launches).isZero();
    }
    @Test void activeJobsAreNeverInterrupted() {
        var ask = new AskService(null,null,new SchemaGuard(new ObjectMapper()),new AppProperties(),null);
        var job = ask.create(new AskService.Request("request",null,"OFFLINE",null));
        var launcher = new FakeLauncher();
        var service = new SystemService(ask,admin(false),new AppProperties(),launcher);
        assertThatThrownBy(service::restart).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code).isEqualTo("REQUESTS_ACTIVE"));
        assertThat(launcher.launches).isZero();
        ask.discard(job);
    }
    @Test void activationCannotOverlapRestart() {
        var ask = mock(AskService.class);
        var launcher = new FakeLauncher();
        var service = new SystemService(ask,admin(true),new AppProperties(),launcher);
        assertThatThrownBy(service::restart).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code).isEqualTo("REQUESTS_ACTIVE"));
        verify(ask,never()).pauseForRuntimeChange();
    }
    @Test void acceptedRestartRetainsAdmissionLeaseAndRejectsDuplicates() {
        var ask = mock(AskService.class);
        var realAsk = new AskService(null,null,null,new AppProperties(),null);
        var lease = realAsk.pauseForRuntimeChange();
        when(ask.pauseForRuntimeChange()).thenReturn(lease);
        var launcher = new FakeLauncher();
        var service = new SystemService(ask,admin(false),new AppProperties(),launcher);
        var accepted = service.restart();
        assertThat(accepted.status()).isEqualTo("RESTARTING");
        assertThat(accepted.operationId()).isNotNull();
        assertThatThrownBy(service::restart).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.code).isEqualTo("RESTART_IN_PROGRESS"));
        assertThat(launcher.launches).isOne();
        assertThatThrownBy(realAsk::pauseForRuntimeChange).isInstanceOf(ApiException.class);
    }
    @Test void launcherFailureReleasesAdmissionAndAllowsRetry() {
        var ask=new AskService(null,null,null,new AppProperties(),null);
        var launcher=new FakeLauncher(); launcher.fail=true;
        var service=new SystemService(ask,admin(false),new AppProperties(),launcher);
        assertThatThrownBy(service::restart).isInstanceOf(ApiException.class);
        try(var released=ask.pauseForRuntimeChange()) { assertThat(released).isNotNull(); }
        launcher.fail=false;
        assertThat(service.restart().status()).isEqualTo("RESTARTING");
    }
    private static AdminService admin(boolean loading) {
        var admin=mock(AdminService.class);
        when(admin.config()).thenReturn(new AdminService.Config(null,new AdminService.RuntimeView(
                loading?AdminService.RuntimeState.LOADING:AdminService.RuntimeState.STOPPED,false,null,"model","fingerprint","EMBEDDED")));
        return admin;
    }
    static class FakeLauncher implements RestartLauncher {
        boolean available=true,fail; int launches;
        public Availability availability() {return new Availability(available,available?null:"Unmanaged process");}
        public void restart(UUID id) throws Exception {if(fail)throw new java.io.IOException("fake launch failure"); launches++;}
    }
}
