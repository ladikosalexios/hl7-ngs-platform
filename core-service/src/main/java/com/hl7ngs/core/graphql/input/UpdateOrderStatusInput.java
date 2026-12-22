package com.hl7ngs.core.graphql.input;

import com.hl7ngs.core.domain.OrderStatus;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record UpdateOrderStatusInput(
        @NotBlank @Size(max = 64) String placerOrderNumber,
        @NotNull OrderStatus status,
        @Size(max = 64) String fillerOrderNumber
) {
}
