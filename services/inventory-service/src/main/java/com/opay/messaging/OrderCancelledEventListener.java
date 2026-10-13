package com.opay.messaging;

import com.opay.events.order.OrderCancelledEvent;
import com.opay.events.topic.KafkaTopics;
import com.opay.service.InventoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class OrderCancelledEventListener {

    private final InventoryService inventoryService;

    @KafkaListener(topics = KafkaTopics.ORDER_CANCELLED)
    public void onOrderCancelled(OrderCancelledEvent event) {
        log.info("Received OrderCancelled for order {} (reason={})", event.getOrderId(), event.getReason());
        inventoryService.releaseStock(event.getOrderId());
    }
}
