package com.hl7ngs.core.graphql.input;

import com.hl7ngs.core.domain.OrderStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

public record CreateGeneticTestOrderInput(
        @NotNull UUID patientId,
        @NotBlank @Size(max = 64) String placerOrderNumber,
        @Size(max = 64) String fillerOrderNumber,
        @NotBlank @Size(max = 64) String testCode,
        @NotBlank @Size(max = 255) String testName,
        @Size(max = 64) String specimenType,
        @Size(max = 32) String clinicalIndicationIcd10,
        OrderStatus status
) {
}
