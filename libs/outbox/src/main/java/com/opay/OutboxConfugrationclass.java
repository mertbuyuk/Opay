package com.opay;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.testcontainers.shaded.com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxConfugrationclass {

    @Bean
    public OutboxRecorder outboxRecorder(DataSource dataSource, ObjectMapper objectMapper){
        return new OutboxRecorder(dataSource, objectMapper);
    }

    @Bean
    public OutboxR
}
