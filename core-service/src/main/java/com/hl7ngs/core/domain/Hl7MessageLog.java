package com.hl7ngs.core.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "hl7_message_logs")
public class Hl7MessageLog {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "message_control_id", nullable = false, updatable = false, unique = true, length = 64)
    private String messageControlId;

    @Column(name = "message_type", nullable = false, length = 32)
    private String messageType;

    @Enumerated(EnumType.STRING)
    @Column(name = "direction", nullable = false, length = 8)
    private MessageDirection direction;

    @Column(name = "status", nullable = false, length = 32)
    private String status;

    @Column(name = "ack_code", length = 8)
    private String ackCode;

    @Column(name = "error_summary", length = 512)
    private String errorSummary;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected Hl7MessageLog() {
    }

    public Hl7MessageLog(
            UUID id,
            String messageControlId,
            String messageType,
            MessageDirection direction,
            String status,
            String ackCode,
            String errorSummary,
            OffsetDateTime createdAt
    ) {
        this.id = id;
        this.messageControlId = messageControlId;
        this.messageType = messageType;
        this.direction = direction;
        this.status = status;
        this.ackCode = ackCode;
        this.errorSummary = errorSummary;
        this.createdAt = createdAt;
    }

    public UUID getId() {
        return id;
    }

    public String getMessageControlId() {
        return messageControlId;
    }

    public String getMessageType() {
        return messageType;
    }

    public MessageDirection getDirection() {
        return direction;
    }

    public String getStatus() {
        return status;
    }

    public String getAckCode() {
        return ackCode;
    }

    public String getErrorSummary() {
        return errorSummary;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Hl7MessageLog that)) return false;
        return Objects.equals(id, that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hashCode(id);
    }
}
