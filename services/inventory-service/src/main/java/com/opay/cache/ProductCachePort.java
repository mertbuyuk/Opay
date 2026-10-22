package com.opay.cache;

import java.util.Optional;
import java.util.UUID;

public interface ProductCachePort {

    Optional<StockSnapshot> get(UUID merchantId, String sku);
    void put(StockSnapshot snapshot);
    void evict(UUID merchantId,String sku);
}
