package com.opay.cache;

import com.opay.model.ProductStock;

import java.time.Instant;

public record StockSnapshot(String sku, int availableQuantity, int reservedQuantity, Instant updatedAt){

    public static StockSnapshot from(ProductStock productStock){
        return new StockSnapshot(
                productStock.getSku(),
                productStock.getAvailableQuantity(),
                productStock.getReservedQuantity(),
                productStock.getUpdatedAt()
                );
    }
}