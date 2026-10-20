package com.opay.orderservices.messaging;

import com.opay.OutboxRecorder;
import com.opay.events.order.OrderCancelledEvent;
import com.opay.events.order.OrderCreatedEvent;
import com.opay.events.order.OrderItemEvent;
import com.opay.events.topic.KafkaTopics;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Component
@RequiredArgsConstructor
@Slf4j
public class OrderEventPublisher {
    private final OutboxRecorder outboxRecorder;

    public void publishOrderCreated(OrderCreatedApplicationEvent orderCreatedApplicationEvent){
        OrderCreatedEvent event = new OrderCreatedEvent(
                UUID.randomUUID(),
                orderCreatedApplicationEvent.orderId(),
                orderCreatedApplicationEvent.merchantId(),
                orderCreatedApplicationEvent.totalAmount(),
                orderCreatedApplicationEvent.items(),
                Instant.now()
        );
        log.info("Recording OrderCreated for order {} in the outbox", orderCreatedApplicationEvent.orderId().toString());
        outboxRecorder.record(KafkaTopics.ORDER_CREATED, orderCreatedApplicationEvent.orderId().toString(), event);
    }

    public void publishOrderCancelled(OrderCancelledApplicationEvent orderCancelledApplicationEvent, String reason){
        OrderCancelledEvent event = new OrderCancelledEvent(
                UUID.randomUUID(),
                orderCancelledApplicationEvent.orderId(),
                orderCancelledApplicationEvent.reason(),
                Instant.now()
        );
        log.info("Recording OrderCancelled for order {} (reason={}) in the outbox", orderCancelledApplicationEvent.orderId().toString(), reason);
        outboxRecorder.record(KafkaTopics.ORDER_CANCELLED,orderCancelledApplicationEvent.orderId().toString(), event);
    }
}
