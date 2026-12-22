package com.hl7ngs.gateway;

import com.hl7ngs.gateway.config.GatewayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties(GatewayProperties.class)
public class Hl7GatewayApplication {

    public static void main(String[] args) {
        SpringApplication.run(Hl7GatewayApplication.class, args);
    }
}
