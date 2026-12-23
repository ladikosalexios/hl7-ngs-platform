package com.hl7ngs.gateway.mllp;

import com.hl7ngs.gateway.config.GatewayProperties;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.stereotype.Component;

@Component("mllp")
public class MllpHealthIndicator implements HealthIndicator {

    private final GatewayProperties properties;
    private final ObjectProvider<MllpServerLifecycle> lifecycleProvider;

    public MllpHealthIndicator(
            GatewayProperties properties,
            ObjectProvider<MllpServerLifecycle> lifecycleProvider
    ) {
        this.properties = properties;
        this.lifecycleProvider = lifecycleProvider;
    }

    @Override
    public Health health() {
        if (!properties.mllp().enabled()) {
            return Health.up().withDetail("enabled", false).build();
        }
        MllpServerLifecycle lifecycle = lifecycleProvider.getIfAvailable();
        if (lifecycle != null && lifecycle.isActivelyListening()) {
            return Health.up().withDetail("port", lifecycle.getListeningPort()).build();
        }
        return Health.down().withDetail("reason", "MLLP TCP listener is not running").build();
    }
}
