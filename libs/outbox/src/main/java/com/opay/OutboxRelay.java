package com.opay;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ClassUtils;
import org.testcontainers.shaded.com.fasterxml.jackson.core.JsonProcessingException;
import org.testcontainers.shaded.com.fasterxml.jackson.databind.ObjectMapper;

import javax.sql.DataSource;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final long ADVISORY_LOCK_KEY = 7_005_001L;

    private static final String SELECT_PENDING =
            "SELECT id, topic, message_key, event_type, payload::text AS payload"
            + "FROM outbox_events WHERE published_at IS NULL AND failed_at IS NULL"
            + "ORDER BY id LIMIT ?";

    private record Row(long id, String topic, String messageKey, String eventType, String payload){
    }

    private final JdbcTemplate jdbc;
    private final TransactionTemplate transaction;
    private final KafkaTemplate<String, Object> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final OutboxProperties properties;

    public OutboxRelay(DataSource dataSource,
                       KafkaTemplate<String, Object> kafkaTemplate,
                       ObjectMapper objectMapper,
                       OutboxProperties properties){
        this.jdbc = new JdbcTemplate(dataSource);
        // Own transaction manager on purpose: the relay only needs plain JDBC, not JPA.
        this.transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.properties = properties;
    }

    @Scheduled(fixedDelayString = "${opay.outbox.poll-interval-ms:500}")
    public void relay(){
        try {
            relayOnce();
        }catch (RuntimeException e){
            log.warn("Outbox relay run failed, will retry: {}",e.toString());
        }
    }

    public int relayOnce(){
        Integer sent = transaction.execute(status -> sendPendingBatch());
        return sent == null ? 0 : sent;
    }

    private int sendPendingBatch() {
        Boolean gotLock = jdbc.queryForObject(
                "SELECT pg_try_advisory_xact_lock(?)", Boolean.class, ADVISORY_LOCK_KEY);
        if (!Boolean.TRUE.equals(gotLock)) {
            return 0; // another instance is relaying right now
        }

        List<Row> rows = jdbc.query(
                SELECT_PENDING,
                (rs, i) -> new Row(
                        rs.getLong("id"),
                        rs.getString("topic"),
                        rs.getString("message_key"),
                        rs.getString("event_type"),
                        rs.getString("payload")),
                properties.batchSize());

        int sent = 0;
        for (Row row : rows) {
            Object event;
            try {
                event = toEvent(row);
            } catch (ClassNotFoundException | LinkageError | RuntimeException e) {
                markFailed(row, e);
                continue;
            }

            try {
                kafkaTemplate.send(row.topic(), row.messageKey(), event)
                        .get(properties.sendTimeout().toMillis(), TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (ExecutionException | TimeoutException | RuntimeException e) {
                // Kafka problem: stop here so later rows are not sent before this one.
                log.warn("Outbox: sending row {} to topic {} failed, stopping this run: {}",
                        row.id(), row.topic(), e.toString());
                break;
            }

            jdbc.update("UPDATE outbox_events SET published_at = now() WHERE id = ?", row.id());
            sent++;
        }

        if (sent > 0) {
            log.debug("Outbox relay sent {} event(s)", sent);
        }
        return sent;
    }

    private Object toEvent(Row row) throws ClassNotFoundException, JsonProcessingException {
        if (!row.eventType().startsWith(properties.allowedTypePrefix())) {
            throw new IllegalArgumentException(
                    "event type " + row.eventType() + " is not allowed (expected prefix "
                            + properties.allowedTypePrefix() + ")");
        }
        Class<?> type = ClassUtils.forName(row.eventType(), ClassUtils.getDefaultClassLoader());
        return objectMapper.readValue(row.payload(), type);
    }

    private void markFailed(Row row, Throwable cause) {
        String message = String.valueOf(cause);
        if (message.length() > 1000) {
            message = message.substring(0, 1000);
        }
        log.error("Outbox row {} (topic {}, type {}) cannot be sent and is marked failed: {}",
                row.id(), row.topic(), row.eventType(), message);
        jdbc.update("UPDATE outbox_events SET failed_at = now(), last_error = ? WHERE id = ?",
                message, row.id());
    }

    /** Deletes published rows older than the retention period, so the table does not grow forever. */
    @Scheduled(fixedDelayString = "${orbitpay.outbox.cleanup-interval-ms:3600000}")
    public void cleanup() {
        try {
            Timestamp cutoff = Timestamp.from(Instant.now().minus(properties.retention()));
            int deleted = jdbc.update("DELETE FROM outbox_events WHERE published_at < ?", cutoff);
            if (deleted > 0) {
                log.info("Outbox cleanup deleted {} published row(s)", deleted);
            }
        } catch (RuntimeException e) {
            log.warn("Outbox cleanup failed, will retry: {}", e.toString());
        }
    }
}
