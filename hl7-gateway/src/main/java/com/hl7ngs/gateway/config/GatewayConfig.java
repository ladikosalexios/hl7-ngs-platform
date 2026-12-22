package com.hl7ngs.gateway.config;

import ca.uhn.hl7v2.DefaultHapiContext;
import ca.uhn.hl7v2.HapiContext;
import ca.uhn.hl7v2.parser.GenericModelClassFactory;
import ca.uhn.hl7v2.validation.impl.ValidationContextFactory;
import com.hl7ngs.gateway.dedup.ProcessedMessageCache;
import java.net.http.HttpClient;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
public class GatewayConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public ProcessedMessageCache processedMessageCache(GatewayProperties properties) {
        return new ProcessedMessageCache(properties.mllp().dedupCacheMaxSize());
    }

    @Bean
    public RestClient coreServiceRestClient(GatewayProperties properties) {
        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.coreService().connectTimeout())
                .build();

        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(properties.coreService().readTimeout());

        return RestClient.builder()
                .baseUrl(properties.coreService().graphqlUrl())
                .requestFactory(requestFactory)
                .build();
    }

    @Bean(destroyMethod = "close")
    public HapiContext hapiContext() {
        DefaultHapiContext context = new DefaultHapiContext();
        context.setValidationContext(ValidationContextFactory.noValidation());
        context.setModelClassFactory(new GenericModelClassFactory());
        return context;
    }
}
