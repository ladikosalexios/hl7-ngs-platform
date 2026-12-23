package com.hl7ngs.gateway.service;

import ca.uhn.hl7v2.AcknowledgmentCode;
import ca.uhn.hl7v2.model.Message;
import ca.uhn.hl7v2.model.v251.message.ACK;
import com.hl7ngs.gateway.client.CoreGraphQlClient;
import com.hl7ngs.gateway.client.CoreGraphQlClient.MessageLogPayload;
import com.hl7ngs.gateway.client.CoreGraphQlClient.PatientPayload;
import com.hl7ngs.gateway.client.CoreServiceDomainException;
import com.hl7ngs.gateway.client.CoreServiceUnavailableException;
import com.hl7ngs.gateway.dedup.ProcessedMessageCache;
import com.hl7ngs.gateway.hl7.AckBuilder;
import com.hl7ngs.gateway.hl7.Hl7MessageExtractor;
import com.hl7ngs.gateway.hl7.Hl7MessageExtractor.ExtractedOrderCommand;
import com.hl7ngs.gateway.hl7.Hl7MessageExtractor.OrderAction;
import com.hl7ngs.gateway.hl7.Hl7ValidationException;
import com.hl7ngs.gateway.hl7.ParsedMshHeader;
import com.hl7ngs.gateway.hl7.UnsupportedHl7MessageException;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

@Service
public class Hl7IngestionService {

    private static final Logger log = LoggerFactory.getLogger(Hl7IngestionService.class);

    private static final Set<String> PATIENT_MESSAGE_TYPES = Set.of("ADT^A04", "ADT^A08");
    private static final Set<String> ORDER_MESSAGE_TYPES = Set.of("OML^O21", "ORM^O01");
    private static final Pattern SAFE_CONTROL_ID = Pattern.compile("^[A-Za-z0-9._-]{1,64}$");

    private final Hl7MessageExtractor extractor;
    private final CoreGraphQlClient graphQlClient;
    private final ProcessedMessageCache processedMessageCache;
    private final AckBuilder ackBuilder;

    public Hl7IngestionService(
            Hl7MessageExtractor extractor,
            CoreGraphQlClient graphQlClient,
            ProcessedMessageCache processedMessageCache,
            AckBuilder ackBuilder
    ) {
        this.extractor = extractor;
        this.graphQlClient = graphQlClient;
        this.processedMessageCache = processedMessageCache;
        this.ackBuilder = ackBuilder;
    }

    public ACK process(Message message) {
        ParsedMshHeader header;
        try {
            header = extractor.extractHeader(message);
        } catch (UnsupportedHl7MessageException ex) {
            log.warn("Rejected message without valid MSH header: ackCode=AR");
            return ackBuilder.buildAck(ParsedMshHeader.fallback(), AcknowledgmentCode.AR, ex.getMessage());
        }

        String messageType = header.safeMessageType();
        String controlId = sanitizeControlId(header.messageControlId());

        if (!isSupportedType(messageType)) {
            String reason = "Unsupported HL7 message type: " + messageType;
            recordMessageLogBestEffort(controlId, messageType, "REJECTED", "AR", reason);
            log.warn("Rejected unsupported HL7 message: controlId={}, messageType={}, ackCode=AR",
                    safeLogToken(controlId), messageType);
            return ackBuilder.buildAck(header, AcknowledgmentCode.AR, reason);
        }

        if (controlId == null) {
            String reason = "Missing or invalid MSH-10 message control ID";
            log.warn("Rejected HL7 message with missing/invalid MSH-10: messageType={}, ackCode=AE", messageType);
            return ackBuilder.buildAck(header, AcknowledgmentCode.AE, reason);
        }

        try {
            return processedMessageCache.executeWithControlIdLock(
                    controlId,
                    () -> processSupportedMessage(message, header, messageType, controlId)
            );
        } catch (Exception ex) {
            log.error("Unexpected internal error processing HL7 message: controlId={}, messageType={}, ackCode=AR, errorType={}",
                    safeLogToken(controlId), messageType, ex.getClass().getSimpleName());
            return ackBuilder.buildAck(header, AcknowledgmentCode.AR, "Internal processing failure");
        }
    }

    public void recordUnparseableRejectBestEffort(ParsedMshHeader partialHeader) {
        if (partialHeader == null) {
            return;
        }
        String controlId = sanitizeControlId(partialHeader.messageControlId());
        if (controlId == null) {
            return;
        }
        recordMessageLogBestEffort(
                controlId,
                partialHeader.safeMessageType(),
                "REJECTED",
                "AR",
                "Unparseable or malformed HL7 v2 message"
        );
    }

    private ACK processSupportedMessage(
            Message message,
            ParsedMshHeader header,
            String messageType,
            String controlId
    ) {
        if (processedMessageCache.isAlreadyProcessed(controlId)) {
            log.info("Idempotent MSH-10 replay short-circuited: controlId={}, messageType={}, ackCode=AA",
                    safeLogToken(controlId), messageType);
            return ackBuilder.buildAck(header, AcknowledgmentCode.AA, "Idempotent replay: message already processed");
        }

        try {
            if (PATIENT_MESSAGE_TYPES.contains(messageType)) {
                PatientPayload patient = extractor.extractPatient(message, header);
                graphQlClient.upsertPatient(patient);
            } else {
                // Validate both PID and ORC/OBR before calling core-service
                PatientPayload patient = extractor.extractPatient(message, header);
                ExtractedOrderCommand orderCommand = extractor.extractOrder(message);

                UUID patientId = graphQlClient.upsertPatient(patient);
                if (orderCommand.action() == OrderAction.CREATE) {
                    graphQlClient.createGeneticTestOrder(orderCommand.toCreatePayload(patientId));
                } else {
                    graphQlClient.cancelGeneticTestOrder(
                            patientId,
                            orderCommand.placerOrderNumber(),
                            orderCommand.fillerOrderNumber()
                    );
                }
            }

            recordMessageLogBestEffort(controlId, messageType, "PROCESSED", "AA", null);
            processedMessageCache.markProcessed(controlId);

            log.info("Processed HL7 message: controlId={}, messageType={}, ackCode=AA",
                    safeLogToken(controlId), messageType);
            return ackBuilder.buildAck(header, AcknowledgmentCode.AA, null);

        } catch (Hl7ValidationException ex) {
            recordMessageLogBestEffort(controlId, messageType, "REJECTED", "AE", ex.getMessage());
            log.warn("HL7 validation failure: controlId={}, messageType={}, ackCode=AE, reason={}",
                    safeLogToken(controlId), messageType, ex.getMessage());
            return ackBuilder.buildAck(header, AcknowledgmentCode.AE, ex.getMessage());

        } catch (CoreServiceDomainException ex) {
            recordMessageLogBestEffort(controlId, messageType, "ERROR", "AE", ex.getMessage());
            log.warn("Downstream domain rejection: controlId={}, messageType={}, ackCode=AE, code={}",
                    safeLogToken(controlId), messageType, ex.getErrorCode());
            return ackBuilder.buildAck(header, AcknowledgmentCode.AE, ex.getMessage());

        } catch (CoreServiceUnavailableException ex) {
            // Do NOT attempt recordHl7MessageLog or markProcessed when core-service is down
            log.error("Downstream core-service unavailable: controlId={}, messageType={}, ackCode=AR",
                    safeLogToken(controlId), messageType);
            return ackBuilder.buildAck(
                    header,
                    AcknowledgmentCode.AR,
                    "Downstream persistence service unavailable"
            );
        }
    }

    private void recordMessageLogBestEffort(
            String controlId,
            String messageType,
            String status,
            String ackCode,
            String sanitizedErrorSummary
    ) {
        if (controlId == null) {
            return;
        }
        try {
            graphQlClient.recordHl7MessageLog(new MessageLogPayload(
                    controlId,
                    messageType,
                    "IN",
                    status,
                    ackCode,
                    sanitizedErrorSummary
            ));
        } catch (CoreServiceUnavailableException | CoreServiceDomainException ex) {
            log.warn("Could not record HL7 message log in core-service: controlId={}, messageType={}, ackCode={}",
                    safeLogToken(controlId), messageType, ackCode);
        }
    }

    private static boolean isSupportedType(String messageType) {
        return PATIENT_MESSAGE_TYPES.contains(messageType) || ORDER_MESSAGE_TYPES.contains(messageType);
    }

    private static String sanitizeControlId(String rawControlId) {
        if (rawControlId == null) {
            return null;
        }
        String trimmed = rawControlId.trim();
        if (!SAFE_CONTROL_ID.matcher(trimmed).matches()) {
            return null;
        }
        return trimmed;
    }

    private static String safeLogToken(String value) {
        if (value == null) {
            return "NONE";
        }
        String cleaned = value.replaceAll("[^A-Za-z0-9._-]", "_");
        return cleaned.substring(0, Math.min(cleaned.length(), 64));
    }
}
