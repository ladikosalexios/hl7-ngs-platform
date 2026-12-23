package com.hl7ngs.core.service;

import com.hl7ngs.core.domain.Hl7MessageLog;
import com.hl7ngs.core.graphql.input.RecordHl7MessageLogInput;
import com.hl7ngs.core.repository.Hl7MessageLogRepository;
import com.hl7ngs.core.service.exception.PhiViolationException;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class Hl7MessageLogService {

    private static final Pattern RAW_PID_SEGMENT_PATTERN =
            Pattern.compile("(?i)(?:^|[^A-Z0-9])PID\\|");

    private final Hl7MessageLogRepository messageLogRepository;
    private final Clock clock;

    public Hl7MessageLogService(Hl7MessageLogRepository messageLogRepository, Clock clock) {
        this.messageLogRepository = messageLogRepository;
        this.clock = clock;
    }

    @Transactional
    public Hl7MessageLog recordMessageLog(RecordHl7MessageLogInput input) {
        String messageControlId = input.messageControlId().trim();
        String messageType = input.messageType().trim();
        String status = input.status().trim();
        String ackCode = normalizeNullable(input.ackCode());
        String errorSummary = normalizeNullable(input.errorSummary());

        if (errorSummary != null && RAW_PID_SEGMENT_PATTERN.matcher(errorSummary).find()) {
            throw new PhiViolationException("errorSummary must not contain raw HL7 PID segment data");
        }

        messageLogRepository.upsertMessageLog(
                UUID.randomUUID(),
                messageControlId,
                messageType,
                input.direction().name(),
                status,
                ackCode,
                errorSummary,
                OffsetDateTime.now(clock)
        );

        return messageLogRepository.findByMessageControlId(messageControlId)
                .orElseThrow(() -> new IllegalStateException("Upserted HL7 message log could not be loaded"));
    }

    private static String normalizeNullable(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
