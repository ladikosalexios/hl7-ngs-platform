package com.hl7ngs.gateway.hl7;

import ca.uhn.hl7v2.AcknowledgmentCode;
import ca.uhn.hl7v2.HL7Exception;
import ca.uhn.hl7v2.model.v251.message.ACK;
import ca.uhn.hl7v2.model.v251.segment.MSA;
import ca.uhn.hl7v2.model.v251.segment.MSH;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.UUID;
import org.springframework.stereotype.Component;

@Component
public class AckBuilder {

    private static final DateTimeFormatter HL7_TS_FORMAT = DateTimeFormatter.ofPattern("yyyyMMddHHmmss");

    private final Clock clock;

    public AckBuilder(Clock clock) {
        this.clock = clock;
    }

    public ACK buildAck(ParsedMshHeader inboundHeader, AcknowledgmentCode code, String sanitizedMessage) {
        ParsedMshHeader header = inboundHeader != null ? inboundHeader : ParsedMshHeader.fallback();
        try {
            ACK ack = new ACK();
            MSH msh = ack.getMSH();
            msh.getFieldSeparator().setValue("|");
            msh.getEncodingCharacters().setValue("^~\\&");

            msh.getSendingApplication().getNamespaceID().setValue(
                    defaultIfBlank(header.receivingApplication(), "HL7_GATEWAY")
            );
            msh.getSendingFacility().getNamespaceID().setValue(
                    defaultIfBlank(header.receivingFacility(), "NGS_CORE")
            );
            if (header.sendingApplication() != null) {
                msh.getReceivingApplication().getNamespaceID().setValue(header.sendingApplication());
            }
            if (header.sendingFacility() != null) {
                msh.getReceivingFacility().getNamespaceID().setValue(header.sendingFacility());
            }

            msh.getDateTimeOfMessage().getTime().setValue(
                    HL7_TS_FORMAT.format(OffsetDateTime.now(clock))
            );
            msh.getMessageType().getMessageCode().setValue("ACK");
            if (header.triggerEvent() != null && header.triggerEvent().matches("^[A-Z0-9]{1,8}$")) {
                msh.getMessageType().getTriggerEvent().setValue(header.triggerEvent());
            }
            msh.getMessageType().getMessageStructure().setValue("ACK");

            String ackControlId = "ACK-" + UUID.randomUUID().toString().replace("-", "").substring(0, 15);
            msh.getMessageControlID().setValue(ackControlId);
            msh.getProcessingID().getProcessingID().setValue(defaultIfBlank(header.processingId(), "P"));
            msh.getVersionID().getVersionID().setValue("2.5.1");

            MSA msa = ack.getMSA();
            msa.getAcknowledgmentCode().setValue(code.name());
            msa.getMessageControlID().setValue(defaultIfBlank(header.messageControlId(), "UNKNOWN"));
            if (sanitizedMessage != null && !sanitizedMessage.isBlank()) {
                msa.getTextMessage().setValue(sanitizedMessage);
            }

            return ack;
        } catch (HL7Exception ex) {
            throw new IllegalStateException("Failed to construct outbound HL7 ACK", ex);
        }
    }

    private static String defaultIfBlank(String value, String fallback) {
        return (value == null || value.isBlank()) ? fallback : value;
    }
}
