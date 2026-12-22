package com.hl7ngs.core.service;

import com.hl7ngs.core.domain.Patient;
import com.hl7ngs.core.graphql.input.UpsertPatientInput;
import com.hl7ngs.core.repository.PatientRepository;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PatientService {

    private final PatientRepository patientRepository;
    private final Clock clock;

    public PatientService(PatientRepository patientRepository, Clock clock) {
        this.patientRepository = patientRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<Patient> findByMrn(String mrn, String issuingAuthority) {
        return patientRepository.findByMrnAndIssuingAuthority(mrn.trim(), issuingAuthority.trim());
    }

    @Transactional(readOnly = true)
    public Map<UUID, Patient> findByIds(Collection<UUID> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        return patientRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Patient::getId, Function.identity()));
    }

    @Transactional
    public Patient upsertPatient(UpsertPatientInput input) {
        String mrn = input.mrn().trim();
        String issuingAuthority = input.issuingAuthority().trim();
        String givenName = input.givenName().trim();
        String familyName = input.familyName().trim();
        String sex = normalizeNullable(input.sex());
        OffsetDateTime now = OffsetDateTime.now(clock);

        patientRepository.upsertPatient(
                UUID.randomUUID(),
                mrn,
                issuingAuthority,
                givenName,
                familyName,
                input.dateOfBirth(),
                sex,
                now
        );

        return patientRepository.findByMrnAndIssuingAuthority(mrn, issuingAuthority)
                .orElseThrow(() -> new IllegalStateException("Upserted patient could not be loaded"));
    }

    private static String normalizeNullable(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
