package com.hl7ngs.core.repository;

import com.hl7ngs.core.domain.Hl7MessageLog;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface Hl7MessageLogRepository extends JpaRepository<Hl7MessageLog, UUID> {

    Optional<Hl7MessageLog> findByMessageControlId(String messageControlId);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(
            value = """
                    INSERT INTO hl7_message_logs (
                        id, message_control_id, message_type, direction,
                        status, ack_code, error_summary, created_at
                    ) VALUES (
                        :id, :messageControlId, :messageType, :direction,
                        :status, CAST(:ackCode AS VARCHAR), CAST(:errorSummary AS VARCHAR), :createdAt
                    )
                    ON CONFLICT (message_control_id) DO UPDATE SET
                        message_type = EXCLUDED.message_type,
                        direction = EXCLUDED.direction,
                        status = EXCLUDED.status,
                        ack_code = EXCLUDED.ack_code,
                        error_summary = EXCLUDED.error_summary
                    WHERE hl7_message_logs.ack_code IS DISTINCT FROM 'AA'
                    """,
            nativeQuery = true
    )
    void upsertMessageLog(
            @Param("id") UUID id,
            @Param("messageControlId") String messageControlId,
            @Param("messageType") String messageType,
            @Param("direction") String direction,
            @Param("status") String status,
            @Param("ackCode") String ackCode,
            @Param("errorSummary") String errorSummary,
            @Param("createdAt") OffsetDateTime createdAt
    );
}
