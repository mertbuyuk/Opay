package com.opay.cache;

import com.opay.model.ProductStock;

import java.time.Instant;
import java.util.UUID;

public record StockSnapshot(UUID merchantId, String sku, int availableQuantity, int reservedQuantity, Instant updatedAt){

    public static StockSnapshot from(ProductStock productStock){
        return new StockSnapshot(
                productStock.getMerchantId(),
                productStock.getSku(),
                productStock.getAvailableQuantity(),
                productStock.getReservedQuantity(),
                productStock.getUpdatedAt()
                );
    }
}