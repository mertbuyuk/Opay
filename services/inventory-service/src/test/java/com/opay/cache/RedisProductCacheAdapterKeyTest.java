package com.opay.cache;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The merchant is part of the Redis key, so two merchants never share a cache entry. */
class RedisProductCacheAdapterKeyTest {

    private static final UUID MERCHANT_A = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID MERCHANT_B = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @SuppressWarnings("unchecked")
    @Test
    void keysContainMerchantAndSku() {
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        ValueOperations<String, String> ops = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(ops);
        ObjectMapper mapper = JsonMapper.builder().build();
        RedisProductCacheAdapter adapter =
                new RedisProductCacheAdapter(redis, mapper, new CacheProperties(Duration.ofSeconds(30)));

        adapter.put(new StockSnapshot(MERCHANT_A, "SKU-1", 5, 0, Instant.parse("2026-01-01T00:00:00Z")));
        verify(ops).set(eq("inventory:stock:" + MERCHANT_A + ":SKU-1"), any(String.class), any(Duration.class));

        adapter.get(MERCHANT_B, "SKU-1");
        verify(ops).get("inventory:stock:" + MERCHANT_B + ":SKU-1");

        adapter.evict(MERCHANT_A, "SKU-1");
        verify(redis).delete("inventory:stock:" + MERCHANT_A + ":SKU-1");

        assertThat(MERCHANT_A).isNotEqualTo(MERCHANT_B);
    }
}
