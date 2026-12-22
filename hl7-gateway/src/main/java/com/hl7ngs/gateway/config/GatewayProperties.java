package com.hl7ngs.gateway.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@Validated
@ConfigurationProperties(prefix = "hl7")
public record GatewayProperties(
        @Valid @NotNull MllpProperties mllp,
        @Valid @NotNull CoreServiceProperties coreService
) {

    public record MllpProperties(
            boolean enabled,
            @Min(0) @Max(65535) int port,
            @Min(1) int dedupCacheMaxSize
    ) {
    }

    public record CoreServiceProperties(
            @NotBlank String graphqlUrl,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout
    ) {
    }
}
