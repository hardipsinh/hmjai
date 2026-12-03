package com.hmjai.system;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

@RestController
@RequestMapping("/api/v1/admin/system")
public class SystemController {
    private final SystemService service;
    public SystemController(SystemService service) {this.service=service;}
    @GetMapping public Map<String,Object> status() {return service.status();}
    @PostMapping("/restart") @ResponseStatus(HttpStatus.ACCEPTED)
    public SystemService.RestartAccepted restart() {return service.restart();}
}
