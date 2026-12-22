package com.hl7ngs.core.graphql.input;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;

public record UpsertPatientInput(
        @NotBlank @Size(max = 64) String mrn,
        @NotBlank @Size(max = 64) String issuingAuthority,
        @NotBlank @Size(max = 128) String givenName,
        @NotBlank @Size(max = 128) String familyName,
        LocalDate dateOfBirth,
        @Size(max = 32) String sex
) {
}
