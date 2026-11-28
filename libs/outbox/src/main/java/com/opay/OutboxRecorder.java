package com.opay;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.ObjectMapper;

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
        // Jackson 3: JacksonException unchecked, try/catch gerekmez.
        String payload = objectMapper.writeValueAsString(event);
        jdbc.update(INSERT, topic, key, event.getClass().getName(), payload);
    }

}
