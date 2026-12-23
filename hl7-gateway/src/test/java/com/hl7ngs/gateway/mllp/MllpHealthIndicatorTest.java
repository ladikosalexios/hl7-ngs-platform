package com.hl7ngs.gateway.mllp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hl7ngs.gateway.config.GatewayProperties;
import com.hl7ngs.gateway.config.GatewayProperties.CoreServiceProperties;
import com.hl7ngs.gateway.config.GatewayProperties.MllpProperties;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.Status;

class MllpHealthIndicatorTest {

    @Test
    void reportsUpWhenListeningAndDownWhenStopped() {
        GatewayProperties props = new GatewayProperties(
                new MllpProperties(true, 2575, 1000),
                new CoreServiceProperties("http://localhost:8080/graphql", Duration.ofSeconds(2), Duration.ofSeconds(5))
        );
        MllpServerLifecycle lifecycle = mock(MllpServerLifecycle.class);
        @SuppressWarnings("unchecked")
        ObjectProvider<MllpServerLifecycle> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(lifecycle);

        MllpHealthIndicator indicator = new MllpHealthIndicator(props, provider);

        when(lifecycle.isActivelyListening()).thenReturn(true);
        when(lifecycle.getListeningPort()).thenReturn(2575);
        Health upHealth = indicator.health();
        assertThat(upHealth.getStatus()).isEqualTo(Status.UP);
        assertThat(upHealth.getDetails()).containsEntry("port", 2575);

        when(lifecycle.isActivelyListening()).thenReturn(false);
        Health downHealth = indicator.health();
        assertThat(downHealth.getStatus()).isEqualTo(Status.DOWN);
    }
}
