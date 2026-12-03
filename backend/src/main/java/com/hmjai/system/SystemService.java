package com.hmjai.system;

import com.hmjai.ApiException;
import com.hmjai.AppProperties;
import com.hmjai.AskService;
import com.hmjai.admin.AdminService;
import java.lang.management.ManagementFactory;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.stereotype.Service;

@Service
public class SystemService {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(SystemService.class);
    public record RestartAccepted(String status, UUID operationId) { }
    private final AskService ask;
    private final AdminService admin;
    private final AppProperties properties;
    private final RestartLauncher launcher;
    private volatile boolean restarting;

    public SystemService(AskService ask, AdminService admin, AppProperties properties, RestartLauncher launcher) {
        this.ask=ask; this.admin=admin; this.properties=properties; this.launcher=launcher;
    }

    public Map<String,Object> status() {
        var vm=ManagementFactory.getRuntimeMXBean();
        var memory=ManagementFactory.getMemoryMXBean();
        var runtime=new LinkedHashMap<>((Map<String,Object>)ask.status().get("runtime"));
        runtime.put("runtimeMode",properties.getRuntimeMode());
        runtime.put("computeBackend",properties.getComputeBackend());
        var restart=launcher.availability();
        var restartView=new LinkedHashMap<String,Object>();
        restartView.put("supported",restart.supported());
        restartView.put("inProgress",restarting);
        restartView.put("reason",restart.reason());
        return Map.of("application",Map.of("name","HMJ AI","pid",ProcessHandle.current().pid(),
                        "uptimeMs",vm.getUptime(),"javaVersion",System.getProperty("java.version")),
                "runtime",runtime,"memory",Map.of("heapUsedBytes",memory.getHeapMemoryUsage().getUsed(),
                        "heapMaxBytes",memory.getHeapMemoryUsage().getMax(),"nonHeapUsedBytes",memory.getNonHeapMemoryUsage().getUsed()),
                "restart",restartView,"managementBasePath","/actuator");
    }

    public synchronized RestartAccepted restart() {
        if(restarting) throw new ApiException("RESTART_IN_PROGRESS","A backend restart is already in progress",409);
        var available=launcher.availability();
        if(!available.supported()) throw new ApiException("RESTART_UNAVAILABLE",available.reason(),409);
        if(admin.config().runtime().state()==AdminService.RuntimeState.LOADING)
            throw new ApiException("REQUESTS_ACTIVE","Wait for model activation to complete before restarting",409);
        // All request admission slots also exclude concurrent activation/stop. Retain until JVM exit.
        AskService.RuntimeLease lease=ask.pauseForRuntimeChange();
        try {
            if(admin.config().runtime().state()==AdminService.RuntimeState.LOADING)
                throw new ApiException("REQUESTS_ACTIVE","Wait for model activation to complete before restarting",409);
            UUID id=UUID.randomUUID();
            restarting=true;
            launcher.restart(id);
            return new RestartAccepted("RESTARTING",id);
        } catch(Exception failed) {
            restarting=false;
            lease.close();
            if(failed instanceof ApiException api) throw api;
            log.error("Owned backend restart preparation failed",failed);
            throw new ApiException("RESTART_FAILED","The owned backend restart helper could not be prepared; inspect server logs",503);
        }
    }
}
