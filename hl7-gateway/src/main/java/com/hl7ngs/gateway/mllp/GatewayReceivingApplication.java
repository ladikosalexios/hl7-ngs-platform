package com.hl7ngs.gateway.mllp;

import ca.uhn.hl7v2.model.Message;
import ca.uhn.hl7v2.protocol.ReceivingApplication;
import com.hl7ngs.gateway.service.Hl7IngestionService;
import java.util.Map;
import org.springframework.stereotype.Component;

@Component
public class GatewayReceivingApplication implements ReceivingApplication<Message> {

    private final Hl7IngestionService ingestionService;

    public GatewayReceivingApplication(Hl7IngestionService ingestionService) {
        this.ingestionService = ingestionService;
    }

    @Override
    public Message processMessage(Message theMessage, Map<String, Object> theMetadata) {
        return ingestionService.process(theMessage);
    }

    @Override
    public boolean canProcess(Message theIn) {
        return true;
    }
}
