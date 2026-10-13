package com.opay.cache;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

@ConfigurationProperties(prefix = "orbitpay.cache")
public record CacheProperties(@DefaultValue("30s") Duration stockTtl) {
}
