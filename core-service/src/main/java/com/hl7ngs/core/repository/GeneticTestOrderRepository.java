package com.hl7ngs.core.repository;

import com.hl7ngs.core.domain.GeneticTestOrder;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GeneticTestOrderRepository extends JpaRepository<GeneticTestOrder, UUID> {

    Optional<GeneticTestOrder> findByPlacerOrderNumber(String placerOrderNumber);

    List<GeneticTestOrder> findByPatientIdOrderByCreatedAtDesc(UUID patientId);

    List<GeneticTestOrder> findByPatientIdInOrderByCreatedAtDesc(Collection<UUID> patientIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = """
                    INSERT INTO genetic_test_orders (
                        id, patient_id, placer_order_number, filler_order_number,
                        test_code, test_name, specimen_type, clinical_indication_icd10,
                        status, created_at, updated_at
                    ) VALUES (
                        :id, :patientId, :placerOrderNumber, CAST(:fillerOrderNumber AS VARCHAR),
                        :testCode, :testName, CAST(:specimenType AS VARCHAR), CAST(:clinicalIndicationIcd10 AS VARCHAR),
                        :status, :now, :now
                    )
                    ON CONFLICT (placer_order_number) DO NOTHING
                    """,
            nativeQuery = true
    )
    int insertIfAbsent(
            @Param("id") UUID id,
            @Param("patientId") UUID patientId,
            @Param("placerOrderNumber") String placerOrderNumber,
            @Param("fillerOrderNumber") String fillerOrderNumber,
            @Param("testCode") String testCode,
            @Param("testName") String testName,
            @Param("specimenType") String specimenType,
            @Param("clinicalIndicationIcd10") String clinicalIndicationIcd10,
            @Param("status") String status,
            @Param("now") OffsetDateTime now
    );
}
