package com.hmjai.system;

import com.hmjai.AskService;
import com.hmjai.AppProperties;
import com.hmjai.admin.AdminService;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.util.Map;
import java.util.UUID;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class SystemControllerTest {
    @Test void acceptedRestartReturnsOperationForClientReconnect() throws Exception {
        var service=mock(SystemService.class); var id=UUID.randomUUID();
        when(service.restart()).thenReturn(new SystemService.RestartAccepted("RESTARTING",id));
        var mvc=MockMvcBuilders.standaloneSetup(new SystemController(service)).build();
        mvc.perform(post("/api/v1/admin/system/restart")).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("RESTARTING"))
                .andExpect(jsonPath("$.operationId").value(id.toString()));
    }
    @Test void statusExposesRuntimeMemoryAndRestartContract() throws Exception {
        var ask=mock(AskService.class);
        when(ask.status()).thenReturn(Map.of("runtime",Map.of("available",false,"active",0,"waiting",0,"model","model")));
        RestartLauncher launcher=new RestartLauncher() {
            public Availability availability(){return new Availability(false,"Unmanaged process");}
            public void restart(UUID id){throw new AssertionError("Status must never restart");}
        };
        var service=new SystemService(ask,mock(AdminService.class),new AppProperties(),launcher);
        var mvc=MockMvcBuilders.standaloneSetup(new SystemController(service)).build();
        mvc.perform(get("/api/v1/admin/system")).andExpect(status().isOk())
                .andExpect(jsonPath("$.application.name").value("HMJ AI"))
                .andExpect(jsonPath("$.application.pid").isNumber())
                .andExpect(jsonPath("$.application.uptimeMs").isNumber())
                .andExpect(jsonPath("$.runtime.active").value(0))
                .andExpect(jsonPath("$.runtime.runtimeMode").value("SERVER"))
                .andExpect(jsonPath("$.runtime.computeBackend").exists())
                .andExpect(jsonPath("$.memory.heapUsedBytes").isNumber())
                .andExpect(jsonPath("$.restart.supported").value(false))
                .andExpect(jsonPath("$.restart.inProgress").value(false))
                .andExpect(jsonPath("$.managementBasePath").value("/actuator"));
    }
}
