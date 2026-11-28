package com.opay.service;

import com.opay.cache.ProductCachePort;
import com.opay.cache.StockSnapshot;
import com.opay.events.order.OrderItemEvent;
import com.opay.exception.ProductNotFoundException;
import com.opay.messaging.InventoryEventPublisher;
import com.opay.model.ProductStock;
import com.opay.model.StockReservation;
import com.opay.repository.ProductStockRepository;
import com.opay.repository.StockReservationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Phase 6: stock is per (merchant, sku). Plain Mockito, no Spring context. */
class InventoryServiceTenancyTest {

    private static final UUID MERCHANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID MERCHANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    private ProductStockRepository stockRepository;
    private StockReservationRepository reservationRepository;
    private ProductCachePort cache;
    private InventoryEventPublisher publisher;
    private InventoryService service;

    @BeforeEach
    void setUp() {
        stockRepository = mock(ProductStockRepository.class);
        reservationRepository = mock(StockReservationRepository.class);
        cache = mock(ProductCachePort.class);
        publisher = mock(InventoryEventPublisher.class);
        service = new InventoryService(stockRepository, reservationRepository, cache, publisher);
    }

    private static OrderItemEvent item(String sku, int quantity) {
        return new OrderItemEvent(sku, quantity, new BigDecimal("5.00"));
    }

    // ---- reserve ----

    @Test
    void reservesFromTheOrdersOwnMerchantStock() {
        UUID orderId = UUID.randomUUID();
        ProductStock stockA = new ProductStock(MERCHANT_A, "SKU-1", 10);
        when(stockRepository.findByMerchantIdAndSkuForUpdate(MERCHANT_A, "SKU-1")).thenReturn(Optional.of(stockA));

        ReservationOutcome outcome = service.reserveStock(orderId, MERCHANT_A, List.of(item("SKU-1", 3)));

        assertThat(outcome.type()).isEqualTo(ReservationOutcome.Type.RESERVED);
        assertThat(stockA.getAvailableQuantity()).isEqualTo(7);
        assertThat(stockA.getReservedQuantity()).isEqualTo(3);
        ArgumentCaptor<StockReservation> saved = ArgumentCaptor.forClass(StockReservation.class);
        verify(reservationRepository).save(saved.capture());
        assertThat(saved.getValue().getMerchantId()).isEqualTo(MERCHANT_A);
        verify(publisher).publishInventoryReserved(orderId);
        verify(cache).evict(MERCHANT_A, "SKU-1");
    }

    @Test
    void anotherMerchantsStockIsNotUsed() {
        UUID orderId = UUID.randomUUID();
        // Merchant B has plenty of SKU-1, merchant A has none.
        when(stockRepository.findByMerchantIdAndSkuForUpdate(MERCHANT_A, "SKU-1")).thenReturn(Optional.empty());
        when(stockRepository.findByMerchantIdAndSkuForUpdate(MERCHANT_B, "SKU-1"))
                .thenReturn(Optional.of(new ProductStock(MERCHANT_B, "SKU-1", 1000)));

        ReservationOutcome outcome = service.reserveStock(orderId, MERCHANT_A, List.of(item("SKU-1", 1)));

        assertThat(outcome.type()).isEqualTo(ReservationOutcome.Type.OUT_OF_STOCK);
        verify(publisher).publishInventoryOutOfStock(orderId, "SKU-1");
        verify(stockRepository, never()).findByMerchantIdAndSkuForUpdate(MERCHANT_B, "SKU-1");
        verify(reservationRepository, never()).save(any());
    }

    // ---- read ----

    @Test
    void cacheHitIsServedWithoutTouchingTheDatabase() {
        StockSnapshot snapshot = new StockSnapshot(MERCHANT_A, "SKU-1", 5, 0, null);
        when(cache.get(MERCHANT_A, "SKU-1")).thenReturn(Optional.of(snapshot));

        assertThat(service.getStock(MERCHANT_A, "SKU-1")).isSameAs(snapshot);
        verify(stockRepository, never()).findByMerchantIdAndSku(any(), anyString());
    }

    @Test
    void cacheMissReadsTheMerchantsRowAndFillsTheCache() {
        when(cache.get(MERCHANT_A, "SKU-1")).thenReturn(Optional.empty());
        when(stockRepository.findByMerchantIdAndSku(MERCHANT_A, "SKU-1"))
                .thenReturn(Optional.of(new ProductStock(MERCHANT_A, "SKU-1", 8)));

        StockSnapshot result = service.getStock(MERCHANT_A, "SKU-1");

        assertThat(result.merchantId()).isEqualTo(MERCHANT_A);
        assertThat(result.availableQuantity()).isEqualTo(8);
        verify(cache).put(result);
    }

    @Test
    void merchantCannotSeeAnotherMerchantsSku() {
        when(cache.get(MERCHANT_A, "ONLY-B")).thenReturn(Optional.empty());
        when(stockRepository.findByMerchantIdAndSku(MERCHANT_A, "ONLY-B")).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service.getStock(MERCHANT_A, "ONLY-B"))
                .isInstanceOf(ProductNotFoundException.class);
        verify(cache, never()).put(any());
    }

    // ---- upsert ----

    @Test
    void upsertCreatesTheRowForTheCallersMerchant() {
        when(stockRepository.findByMerchantIdAndSku(MERCHANT_A, "NEW")).thenReturn(Optional.empty());
        when(stockRepository.save(any(ProductStock.class))).thenAnswer(inv -> inv.getArgument(0));

        StockSnapshot result = service.upsertStock(MERCHANT_A, "NEW", 12);

        assertThat(result.merchantId()).isEqualTo(MERCHANT_A);
        assertThat(result.availableQuantity()).isEqualTo(12);
        verify(cache).evict(MERCHANT_A, "NEW");
    }
}
