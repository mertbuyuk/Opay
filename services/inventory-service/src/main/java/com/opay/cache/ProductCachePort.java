package com.opay.cache;

import java.util.Optional;

public interface ProductCachePort {

    Optional<StockSnapshot> get(String sku);
    void put(StockSnapshot snapshot);
    void evict(String sku);
}
