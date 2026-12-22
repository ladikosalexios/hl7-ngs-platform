package com.hl7ngs.core.graphql.input;

import com.hl7ngs.core.domain.MessageDirection;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record RecordHl7MessageLogInput(
        @NotBlank @Size(max = 64) String messageControlId,
        @NotBlank @Size(max = 32) String messageType,
        @NotNull MessageDirection direction,
        @NotBlank @Size(max = 32) String status,
        @Size(max = 8) String ackCode,
        @Size(max = 512) String errorSummary
) {
}
