package com.hmjai.system;

import org.springframework.boot.actuate.web.exchanges.InMemoryHttpExchangeRepository;
import org.springframework.boot.actuate.web.exchanges.HttpExchangeRepository;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class SystemManagementConfig {
    @Bean HttpExchangeRepository httpExchangeRepository() {
        var repository=new InMemoryHttpExchangeRepository();
        repository.setCapacity(100);
        return repository;
    }
}
