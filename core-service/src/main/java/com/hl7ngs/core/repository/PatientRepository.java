package com.hl7ngs.core.repository;

import com.hl7ngs.core.domain.Patient;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PatientRepository extends JpaRepository<Patient, UUID> {

    Optional<Patient> findByMrnAndIssuingAuthority(String mrn, String issuingAuthority);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = """
                    INSERT INTO patients (
                        id, mrn, issuing_authority, given_name, family_name,
                        date_of_birth, sex, created_at, updated_at
                    ) VALUES (
                        :id, :mrn, :issuingAuthority, :givenName, :familyName,
                        CAST(:dateOfBirth AS DATE), CAST(:sex AS VARCHAR), :now, :now
                    )
                    ON CONFLICT (mrn, issuing_authority) DO UPDATE SET
                        given_name = EXCLUDED.given_name,
                        family_name = EXCLUDED.family_name,
                        date_of_birth = COALESCE(EXCLUDED.date_of_birth, patients.date_of_birth),
                        sex = COALESCE(EXCLUDED.sex, patients.sex),
                        updated_at = CASE
                            WHEN patients.given_name IS DISTINCT FROM EXCLUDED.given_name
                              OR patients.family_name IS DISTINCT FROM EXCLUDED.family_name
                              OR patients.date_of_birth IS DISTINCT FROM COALESCE(EXCLUDED.date_of_birth, patients.date_of_birth)
                              OR patients.sex IS DISTINCT FROM COALESCE(EXCLUDED.sex, patients.sex)
                            THEN EXCLUDED.updated_at
                            ELSE patients.updated_at
                        END
                    """,
            nativeQuery = true
    )
    void upsertPatient(
            @Param("id") UUID id,
            @Param("mrn") String mrn,
            @Param("issuingAuthority") String issuingAuthority,
            @Param("givenName") String givenName,
            @Param("familyName") String familyName,
            @Param("dateOfBirth") LocalDate dateOfBirth,
            @Param("sex") String sex,
            @Param("now") OffsetDateTime now
    );
}
