package com.opay.adapter.out.kafka;

import com.opay.OutboxRecorder;
import com.opay.application.port.PaymentEventPublisherPort;
import com.opay.domain.Payment;
import com.opay.events.payment.PaymentCompletedEvent;
import com.opay.events.payment.PaymentFailedEvent;
import com.opay.events.topic.KafkaTopics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class PaymentEventPublisherAdapter implements PaymentEventPublisherPort {

    private final KafkaTemplate<String,Object> kafkaTemplate;


    private final OutboxRecorder outboxRecorder;

    @Override
    public void publishPaymentCompleted(Payment payment) {
        PaymentCompletedEvent event = new PaymentCompletedEvent(
                UUID.randomUUID(), payment.getOrderId(), payment.getId(), payment.getAmount(), Instant.now()
        );
        log.info("Recording PaymentCompleted for order {} in the outbox", payment.getOrderId());
        outboxRecorder.record(KafkaTopics.PAYMENT_COMPLETED, event.getOrderId().toString(), event);
    }

    @Override
    public void publishPaymentFailed(Payment payment) {
        PaymentFailedEvent event = new PaymentFailedEvent(
                UUID.randomUUID(), payment.getOrderId(), payment.getFailureReason(), Instant.now());
        log.info("Recording PaymentFailed for order {} (reason={}) in the outbox",
                payment.getOrderId(), payment.getFailureReason());
        outboxRecorder.record(KafkaTopics.PAYMENT_FAILED, payment.getOrderId().toString(), event);
    }
}
