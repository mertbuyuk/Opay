package com.opay;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties(prefix = "orbitpay.security")
public record OrbitPaySecurityProperties(@DefaultValue("true") boolean docsPublic) {
}
