package com.opay;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.testcontainers.shaded.com.fasterxml.jackson.core.JsonProcessingException;
import org.testcontainers.shaded.com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;

public class OutboxRecorder {

    private static final String INSERT =
            "INSERT INTO outbox_events (topic, message_key, event_type, payload) VALUES (?, ?, ?, ?::jsonb)";

    private final JdbcTemplate jdbc;
    private final ObjectMapper objectMapper;

    public OutboxRecorder(DataSource dataSource, ObjectMapper objectMapper){
        this.jdbc = new JdbcTemplate(dataSource);
        this.objectMapper = objectMapper;
    }

    public void record(String topic, String key, Object event){
        if (!TransactionSynchronizationManager.isActualTransactionActive()) {
            throw new IllegalStateException(
                    "OutboxRecorder.record(...) must be called inside a transaction -- otherwise the "
                            + "outbox row is not committed together with the business data");
        }
        String payload = null;
        try {
            payload = objectMapper.writeValueAsString(event);
        } catch (JsonProcessingException e) {
            throw new RuntimeException(e);
        }
        jdbc.update(INSERT, topic, key, event.getClass().getName(), payload);
    }

}
