package com.hl7ngs.gateway.mllp;

import ca.uhn.hl7v2.AcknowledgmentCode;
import ca.uhn.hl7v2.HL7Exception;
import ca.uhn.hl7v2.HapiContext;
import ca.uhn.hl7v2.model.v251.message.ACK;
import ca.uhn.hl7v2.protocol.ReceivingApplicationExceptionHandler;
import com.hl7ngs.gateway.hl7.AckBuilder;
import com.hl7ngs.gateway.hl7.ParsedMshHeader;
import com.hl7ngs.gateway.service.Hl7IngestionService;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
public class SanitizedMllpExceptionHandler implements ReceivingApplicationExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(SanitizedMllpExceptionHandler.class);

    private final HapiContext hapiContext;
    private final AckBuilder ackBuilder;
    private final Hl7IngestionService ingestionService;

    public SanitizedMllpExceptionHandler(
            HapiContext hapiContext,
            AckBuilder ackBuilder,
            Hl7IngestionService ingestionService
    ) {
        this.hapiContext = hapiContext;
        this.ackBuilder = ackBuilder;
        this.ingestionService = ingestionService;
    }

    @Override
    public String processException(
            String incomingMessage,
            Map<String, Object> incomingMetadata,
            String outgoingMessage,
            Exception e
    ) throws HL7Exception {
        ParsedMshHeader partialHeader = ParsedMshHeader.tryExtractFromRaw(incomingMessage);
        ingestionService.recordUnparseableRejectBestEffort(partialHeader);

        // Never log incomingMessage or e.getMessage(), as either may contain raw HL7 or PID PHI
        log.warn("Rejected unparseable HL7 payload over MLLP: messageType={}, ackCode=AR, exceptionType={}",
                partialHeader.safeMessageType(),
                e != null ? e.getClass().getSimpleName() : "Unknown");

        ACK arAck = ackBuilder.buildAck(
                partialHeader,
                AcknowledgmentCode.AR,
                "Unparseable or malformed HL7 v2 message"
        );
        return hapiContext.getPipeParser().encode(arAck);
    }
}
