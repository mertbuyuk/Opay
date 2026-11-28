package com.opay.service;

import com.opay.cache.ProductCachePort;
import com.opay.cache.StockSnapshot;
import com.opay.exception.ProductNotFoundException;
import com.opay.messaging.InventoryEventPublisher;
import com.opay.model.ProductStock;
import com.opay.model.ReservationStatus;
import com.opay.model.StockReservation;
import com.opay.repository.ProductStockRepository;
import com.opay.repository.StockReservationRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import com.opay.events.order.OrderItemEvent;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Instant;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j//log nesnesi ekler
public class InventoryService {
    private final ProductStockRepository productStockRepository;
    private final StockReservationRepository stockReservationRepository;
    private final ProductCachePort productCachePort;
    private final InventoryEventPublisher inventoryEventPublisher;

    @Transactional
    public ReservationOutcome reserveStock(UUID orderId, UUID merchantId, List<OrderItemEvent> items){
        if (stockReservationRepository.existsByOrderId(orderId)){
            log.info("Ignoring duplicate OrderCreated for order {} -- reservation already exists", orderId);
            return ReservationOutcome.alreadProcessed();
        }

        List<OrderItemEvent> sortedItems = items.stream()
                .sorted(Comparator.comparing(OrderItemEvent::getSku))
                .toList();

        // Pass 1: check (with locks held for the rest of this transaction).
        for (OrderItemEvent item : sortedItems) {
            ProductStock stock = productStockRepository.findByMerchantIdAndSkuForUpdate(merchantId, item.getSku()).orElse(null);
            if (stock == null || stock.getAvailableQuantity() < item.getQuantity()) {
                log.info("Order {} cannot be reserved -- insufficient stock for merchant {} sku {}", orderId, merchantId, item.getSku());
                // Phase 5 (outbox): the OutOfStock event is written in this same transaction.
                inventoryEventPublisher.publishInventoryOutOfStock(orderId, item.getSku());
                return ReservationOutcome.outOfStock(item.getSku());
            }
        }

        // Pass 2: commit. Re-fetching re-uses the lock this transaction already holds from
        // pass 1 -- Postgres allows a transaction to re-lock rows it already locked.
        for (OrderItemEvent item : sortedItems) {
            ProductStock stock = productStockRepository.findByMerchantIdAndSkuForUpdate(merchantId, item.getSku()).orElseThrow();
            stock.setAvailableQuantity(stock.getAvailableQuantity() - item.getQuantity());
            stock.setReservedQuantity(stock.getReservedQuantity() + item.getQuantity());
            productStockRepository.save(stock);

            stockReservationRepository.save(StockReservation.builder()
                    .orderId(orderId)
                    .merchantId(merchantId)
                    .sku(item.getSku())
                    .quantity(item.getQuantity())
                    .status(ReservationStatus.RESERVED)
                    .build());
        }
        // Phase 5 (outbox): the Reserved event commits together with the stock change and the
        // reservation rows. A crash can no longer leave "stock reserved, nobody told the order".
        inventoryEventPublisher.publishInventoryReserved(orderId);

        evictAfterCommit(merchantId, sortedItems.stream().map(OrderItemEvent::getSku).distinct().toList());

        log.info("Reserved stock for order {} ({} line items)", orderId, sortedItems.size());
        return ReservationOutcome.reserved();
    }

    @Transactional
    public void releaseStock(UUID orderId) {
        List<StockReservation> reservations =
                stockReservationRepository.findByOrderIdAndStatus(orderId, ReservationStatus.RESERVED);

        if (reservations.isEmpty()) {
            log.info("No RESERVED stock found for order {} -- nothing to release", orderId);
            return;
        }

        for (StockReservation reservation : reservations) {
            ProductStock stock = productStockRepository.findByMerchantIdAndSkuForUpdate(reservation.getMerchantId(), reservation.getSku())
                    .orElseThrow(() -> new IllegalStateException(
                            "product_stock row missing for sku " + reservation.getSku()
                                    + " while releasing order " + orderId));
            stock.setAvailableQuantity(stock.getAvailableQuantity() + reservation.getQuantity());
            stock.setReservedQuantity(stock.getReservedQuantity() - reservation.getQuantity());
            productStockRepository.save(stock);

            reservation.setStatus(ReservationStatus.RELEASED);
            stockReservationRepository.save(reservation);
        }
        // All reservations of one order belong to the same merchant (the order's merchant).
        evictAfterCommit(reservations.get(0).getMerchantId(),
                reservations.stream().map(StockReservation::getSku).distinct().toList());

        log.info("Released stock for order {} ({} reservations)", orderId, reservations.size());
    }

    /** Upserts a SKU's available quantity -- used by the demo/ops seeding endpoint. */
    @Transactional
    public StockSnapshot upsertStock(UUID merchantId, String sku, int availableQuantity) {
        ProductStock stock = productStockRepository.findByMerchantIdAndSku(merchantId, sku)
                .orElseGet(() -> new ProductStock(merchantId, sku, 0));
        stock.setAvailableQuantity(availableQuantity);
        ProductStock saved = productStockRepository.save(stock);
        evictAfterCommit(merchantId, List.of(sku));
        return StockSnapshot.from(saved);
    }

    public StockSnapshot getStock(UUID merchantId, String sku){
        Optional<StockSnapshot> cached = productCachePort.get(merchantId, sku);
        if (cached.isPresent()){
            log.debug("Cache hit for merchant {} sku {}", merchantId, sku);
            return cached.get();
        }

        log.debug("Cache miss for merchant {} sku {}", merchantId, sku);
        StockSnapshot fresh = productStockRepository.findByMerchantIdAndSku(merchantId, sku)
                .map(StockSnapshot::from)
                .orElseThrow(() -> new ProductNotFoundException(sku));
        productCachePort.put(fresh);
        return fresh;
    }

    private void evictAfterCommit(UUID merchantId, Collection<String> skus) {
        Runnable evictAll = () -> skus.forEach(sku -> productCachePort.evict(merchantId, sku));

        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    evictAll.run();
                }
            });
        } else {
            evictAll.run();
        }
    }
}
