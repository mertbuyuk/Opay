package com.opay.cache;

import com.fasterxml.jackson.core.JsonProcessingException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import static io.lettuce.core.MigrateArgs.Builder.key;

@Component
@RequiredArgsConstructor
@Slf4j
public class RedisProductCacheAdapter implements ProductCachePort {

    private static final String KEY_PREFIX = "inventory:stock:";

    /** Each entry lives between 100% and 110% of the TTL, so entries written together don't all expire together. */
    private static final double MAX_JITTER_FRACTION = 0.10;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final CacheProperties cacheProperties;


    @Override
    public Optional<StockSnapshot> get(UUID merchantId, String sku) {
        try{
            String json = redisTemplate.opsForValue().get(key(merchantId,sku));
            if (json == null){
                return Optional.empty();
            }

            return  Optional.of(objectMapper.readValue(json,StockSnapshot.class));
        } catch (RuntimeException e) {
            log.warn("Cache read failed for sku {} -- falling back to the database: {}", sku, e.toString());
            return Optional.empty();
        }
    }

    @Override
    public void put(StockSnapshot snapshot) {
        try {
            String json = objectMapper.writeValueAsString(snapshot);
            redisTemplate.opsForValue().set(key(snapshot.merchantId(),snapshot.sku()), json, ttlWithJitter());
        } catch (RuntimeException  e) {
            log.warn("Cache write failed for sku {} -- continuing without cache: {}", snapshot.sku(), e.toString());
        }
    }

    @Override
    public void evict(UUID merchantId,String sku) {
        try {
            redisTemplate.delete(key(merchantId,sku));
        } catch (RuntimeException e) {
            // The entry stays until its TTL runs out -- that is what bounds the staleness.
            log.warn("Cache evict failed for sku {} -- entry stays until its TTL expires: {}", sku, e.toString());
        }
    }

    Duration ttlWithJitter() {
        Duration base = cacheProperties.stockTtl();
        long extraMillis = (long) (base.toMillis() * MAX_JITTER_FRACTION * ThreadLocalRandom.current().nextDouble());
        return base.plusMillis(extraMillis);
    }

    private static String key(UUID merchantId, String sku) {
        return KEY_PREFIX + merchantId + ":" + sku;
    }

}
