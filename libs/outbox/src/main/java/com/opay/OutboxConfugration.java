package com.opay;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import tools.jackson.databind.ObjectMapper;

import javax.sql.DataSource;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
@EnableConfigurationProperties(OutboxProperties.class)
public class OutboxConfugration {

    @Bean
    public OutboxRecorder outboxRecorder(DataSource dataSource, ObjectMapper objectMapper){
        return new OutboxRecorder(dataSource, objectMapper);
    }

    // Outbox tablosunu okuyup Kafka'ya yollayan sinif. Bean olarak kayit EDILMEZSE hic calismaz:
    // event outbox tablosuna yazilir ama Kafka'ya asla gitmez (diger servisler siparisi gormez).
    @Bean
    public OutboxRelay outboxRelay(DataSource dataSource,
                                   KafkaTemplate<String, Object> kafkaTemplate,
                                   ObjectMapper objectMapper,
                                   OutboxProperties properties) {
        return new OutboxRelay(dataSource, kafkaTemplate, objectMapper, properties);
    }
}
