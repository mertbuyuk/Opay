package com.opay.controller;

import com.opay.cache.StockSnapshot;
import com.opay.model.ProductStock;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Getter
@Builder
@AllArgsConstructor
public class StockResponse{
    private UUID merchantId;
    private String sku;
    private int availableQuantity;
    private int reservedQuantity;
    private Instant updatedAt;

    public static StockResponse from(StockSnapshot productStock){
        return StockResponse.builder()
                .merchantId(productStock.merchantId())
                .sku(productStock.sku())
                .availableQuantity(productStock.availableQuantity())
                .reservedQuantity(productStock.reservedQuantity())
                .updatedAt(productStock.updatedAt())
                .build();
    }
}
