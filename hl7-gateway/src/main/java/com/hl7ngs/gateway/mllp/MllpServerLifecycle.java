package com.hl7ngs.gateway.mllp;

import ca.uhn.hl7v2.HapiContext;
import ca.uhn.hl7v2.app.HL7Service;
import com.hl7ngs.gateway.config.GatewayProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "hl7.mllp", name = "enabled", havingValue = "true", matchIfMissing = true)
public class MllpServerLifecycle implements SmartLifecycle {

    private static final Logger log = LoggerFactory.getLogger(MllpServerLifecycle.class);

    private final HapiContext hapiContext;
    private final GatewayProperties properties;
    private final GatewayReceivingApplication receivingApplication;
    private final SanitizedMllpExceptionHandler exceptionHandler;
    private final TrackingSocketFactory socketFactory;

    private volatile HL7Service server;
    private volatile boolean running;

    public MllpServerLifecycle(
            HapiContext hapiContext,
            GatewayProperties properties,
            GatewayReceivingApplication receivingApplication,
            SanitizedMllpExceptionHandler exceptionHandler
    ) {
        this.hapiContext = hapiContext;
        this.properties = properties;
        this.receivingApplication = receivingApplication;
        this.exceptionHandler = exceptionHandler;
        this.socketFactory = new TrackingSocketFactory();
        this.hapiContext.setSocketFactory(this.socketFactory);
    }

    @Override
    public synchronized void start() {
        if (running) {
            return;
        }
        HL7Service hl7Server = hapiContext.newServer(properties.mllp().port(), false);
        hl7Server.registerApplication("*", "*", receivingApplication);
        hl7Server.setExceptionHandler(exceptionHandler);
        try {
            hl7Server.startAndWait();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while starting MLLP listener", ex);
        }
        this.server = hl7Server;
        this.running = true;
        log.info("HL7 MLLP listener started on TCP port {}", getListeningPort());
    }

    @Override
    public synchronized void stop() {
        if (!running) {
            return;
        }
        HL7Service current = this.server;
        if (current != null) {
            current.stopAndWait();
        }
        this.running = false;
        log.info("HL7 MLLP listener stopped");
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    public boolean isActivelyListening() {
        HL7Service current = this.server;
        return running && current != null && current.isRunning();
    }

    public int getListeningPort() {
        int bound = socketFactory.getBoundPort();
        return bound > 0 ? bound : properties.mllp().port();
    }
}
