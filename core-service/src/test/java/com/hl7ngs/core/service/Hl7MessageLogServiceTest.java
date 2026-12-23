package com.hl7ngs.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hl7ngs.core.domain.Hl7MessageLog;
import com.hl7ngs.core.domain.MessageDirection;
import com.hl7ngs.core.graphql.input.RecordHl7MessageLogInput;
import com.hl7ngs.core.repository.Hl7MessageLogRepository;
import com.hl7ngs.core.service.exception.PhiViolationException;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class Hl7MessageLogServiceTest {

    @Mock
    private Hl7MessageLogRepository repository;

    private Hl7MessageLogService service;

    @BeforeEach
    void setUp() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-21T15:00:00Z"), ZoneOffset.UTC);
        service = new Hl7MessageLogService(repository, clock);
    }

    @Test
    void rejectsRawPidSegmentInErrorSummary() {
        RecordHl7MessageLogInput input = new RecordHl7MessageLogInput(
                "MSG-0001",
                "ORM^O01",
                MessageDirection.IN,
                "ERROR",
                "AE",
                "Failed parsing segment: PID|1||12345^^^HOSP^MR||DOE^JANE||19850214|F"
        );

        assertThatThrownBy(() -> service.recordMessageLog(input))
                .isInstanceOf(PhiViolationException.class)
                .hasMessageContaining("PID");

        // Colon-prefixed and lowercase pid| variants are also blocked
        RecordHl7MessageLogInput lowercaseColonPid = new RecordHl7MessageLogInput(
                "MSG-0001B",
                "ADT^A04",
                MessageDirection.IN,
                "ERROR",
                "AE",
                "ParseError:pid|1||999^^^HOSP||Secret^Name"
        );
        assertThatThrownBy(() -> service.recordMessageLog(lowercaseColonPid))
                .isInstanceOf(PhiViolationException.class);

        verify(repository, never()).upsertMessageLog(any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void allowsNonPidWordsContainingPidSubstring() {
        Hl7MessageLog expected = new Hl7MessageLog(
                UUID.randomUUID(),
                "MSG-RAPID-1",
                "OML^O21",
                MessageDirection.IN,
                "ERROR",
                "AE",
                "RAPID|PANEL code lookup failed",
                OffsetDateTime.parse("2026-12-21T15:00:00Z")
        );
        when(repository.findByMessageControlId("MSG-RAPID-1")).thenReturn(Optional.of(expected));

        Hl7MessageLog actual = service.recordMessageLog(new RecordHl7MessageLogInput(
                "MSG-RAPID-1",
                "OML^O21",
                MessageDirection.IN,
                "ERROR",
                "AE",
                "RAPID|PANEL code lookup failed"
        ));
        assertThat(actual.getMessageControlId()).isEqualTo("MSG-RAPID-1");
    }

    @Test
    void recordsSanitizedMetadataLog() {
        Hl7MessageLog expected = new Hl7MessageLog(
                UUID.randomUUID(),
                "MSG-0002",
                "ORM^O01",
                MessageDirection.IN,
                "PROCESSED",
                "AA",
                null,
                OffsetDateTime.parse("2026-12-21T15:00:00Z")
        );
        when(repository.findByMessageControlId("MSG-0002")).thenReturn(Optional.of(expected));

        Hl7MessageLog actual = service.recordMessageLog(new RecordHl7MessageLogInput(
                "MSG-0002",
                "ORM^O01",
                MessageDirection.IN,
                "PROCESSED",
                "AA",
                null
        ));

        assertThat(actual.getMessageControlId()).isEqualTo("MSG-0002");
        assertThat(actual.getAckCode()).isEqualTo("AA");
    }
}
