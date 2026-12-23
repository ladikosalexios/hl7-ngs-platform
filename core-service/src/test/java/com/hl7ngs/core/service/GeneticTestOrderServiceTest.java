package com.hl7ngs.core.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.hl7ngs.core.domain.GeneticTestOrder;
import com.hl7ngs.core.domain.OrderStatus;
import com.hl7ngs.core.graphql.input.CreateGeneticTestOrderInput;
import com.hl7ngs.core.graphql.input.UpdateOrderStatusInput;
import com.hl7ngs.core.repository.GeneticTestOrderRepository;
import com.hl7ngs.core.repository.PatientRepository;
import com.hl7ngs.core.service.exception.DuplicateOrderConflictException;
import com.hl7ngs.core.service.exception.OrderConflictException;
import com.hl7ngs.core.service.exception.ResourceNotFoundException;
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
class GeneticTestOrderServiceTest {

    @Mock
    private GeneticTestOrderRepository orderRepository;

    @Mock
    private PatientRepository patientRepository;

    private Clock fixedClock;
    private GeneticTestOrderService service;

    @BeforeEach
    void setUp() {
        fixedClock = Clock.fixed(Instant.parse("2026-12-21T15:00:00Z"), ZoneOffset.UTC);
        service = new GeneticTestOrderService(orderRepository, patientRepository, fixedClock);
    }

    @Test
    void createOrderThrowsNotFoundWhenPatientMissing() {
        UUID missingPatientId = UUID.randomUUID();
        when(patientRepository.existsById(missingPatientId)).thenReturn(false);

        CreateGeneticTestOrderInput input = new CreateGeneticTestOrderInput(
                missingPatientId,
                "PLC-1001",
                null,
                "NGS-BRCA",
                "BRCA1/2 Hereditary Panel",
                "BLOOD",
                "C50.9",
                OrderStatus.ORDERED
        );

        assertThatThrownBy(() -> service.createOrder(input))
                .isInstanceOf(ResourceNotFoundException.class)
                .hasMessageContaining(missingPatientId.toString());
    }

    @Test
    void createOrderReturnsExistingOrderOnEquivalentIdempotentReplay() {
        UUID patientId = UUID.randomUUID();
        OffsetDateTime earlier = OffsetDateTime.parse("2026-12-21T14:00:00Z");
        GeneticTestOrder existing = new GeneticTestOrder(
                UUID.randomUUID(),
                patientId,
                "PLC-1001",
                null,
                "NGS-BRCA",
                "BRCA1/2 Hereditary Panel",
                "BLOOD",
                "C50.9",
                OrderStatus.ORDERED,
                earlier,
                earlier
        );

        when(patientRepository.existsById(patientId)).thenReturn(true);
        when(orderRepository.insertIfAbsent(
                any(), eq(patientId), eq("PLC-1001"), any(), eq("NGS-BRCA"), any(), any(), any(), any(), any()
        )).thenReturn(0);
        when(orderRepository.findByPlacerOrderNumber("PLC-1001")).thenReturn(Optional.of(existing));

        CreateGeneticTestOrderInput replay = new CreateGeneticTestOrderInput(
                patientId,
                "PLC-1001",
                null,
                "NGS-BRCA",
                "BRCA1/2 Hereditary Panel",
                "BLOOD",
                "C50.9",
                null
        );

        GeneticTestOrder result = service.createOrder(replay);
        assertThat(result.getId()).isEqualTo(existing.getId());
    }

    @Test
    void createOrderThrowsConflictWhenPlacerOrderReusedForDifferentTestOrPatient() {
        UUID patientId = UUID.randomUUID();
        OffsetDateTime earlier = OffsetDateTime.parse("2026-12-21T14:00:00Z");
        GeneticTestOrder existing = new GeneticTestOrder(
                UUID.randomUUID(),
                patientId,
                "PLC-1001",
                null,
                "NGS-BRCA",
                "BRCA1/2 Hereditary Panel",
                "BLOOD",
                "C50.9",
                OrderStatus.ORDERED,
                earlier,
                earlier
        );

        when(patientRepository.existsById(patientId)).thenReturn(true);
        when(orderRepository.insertIfAbsent(
                any(), eq(patientId), eq("PLC-1001"), any(), eq("NGS-WES"), any(), any(), any(), any(), any()
        )).thenReturn(0);
        when(orderRepository.findByPlacerOrderNumber("PLC-1001")).thenReturn(Optional.of(existing));

        CreateGeneticTestOrderInput conflicting = new CreateGeneticTestOrderInput(
                patientId,
                "PLC-1001",
                null,
                "NGS-WES",
                "Whole Exome Sequencing",
                "BLOOD",
                "Q99.9",
                OrderStatus.ORDERED
        );

        assertThatThrownBy(() -> service.createOrder(conflicting))
                .isInstanceOf(DuplicateOrderConflictException.class)
                .hasMessageContaining("PLC-1001");
    }

    @Test
    void updateOrderStatusIsNoOpWhenAlreadyAtTargetState() {
        OffsetDateTime earlier = OffsetDateTime.parse("2026-12-21T14:00:00Z");
        GeneticTestOrder existing = new GeneticTestOrder(
                UUID.randomUUID(),
                UUID.randomUUID(),
                "PLC-2002",
                "FIL-900",
                "NGS-ONCO",
                "Solid Tumor NGS Panel",
                "FFPE",
                "C34.90",
                OrderStatus.IN_PROGRESS,
                earlier,
                earlier
        );

        when(orderRepository.findByPlacerOrderNumber("PLC-2002")).thenReturn(Optional.of(existing));

        GeneticTestOrder result = service.updateOrderStatus(
                new UpdateOrderStatusInput("PLC-2002", OrderStatus.IN_PROGRESS, "FIL-900")
        );

        assertThat(result.getUpdatedAt()).isEqualTo(earlier);
        verify(orderRepository, never()).save(any());
    }

    @Test
    void updateOrderStatusRejectsPatientMismatchAndCompletedToCancelled() {
        UUID ownerPatientId = UUID.randomUUID();
        UUID wrongPatientId = UUID.randomUUID();
        OffsetDateTime earlier = OffsetDateTime.parse("2026-12-21T14:00:00Z");

        GeneticTestOrder activeOrder = new GeneticTestOrder(
                UUID.randomUUID(),
                ownerPatientId,
                "PLC-3001",
                null,
                "NGS-BRCA",
                "BRCA Panel",
                "BLOOD",
                "C50.9",
                OrderStatus.ORDERED,
                earlier,
                earlier
        );
        when(orderRepository.findByPlacerOrderNumber("PLC-3001")).thenReturn(Optional.of(activeOrder));

        assertThatThrownBy(() -> service.updateOrderStatus(
                new UpdateOrderStatusInput("PLC-3001", OrderStatus.CANCELLED, null, wrongPatientId)
        ))
                .isInstanceOf(OrderConflictException.class)
                .hasMessageContaining("different patient");

        GeneticTestOrder completedOrder = new GeneticTestOrder(
                UUID.randomUUID(),
                ownerPatientId,
                "PLC-3002",
                "FIL-3002",
                "NGS-BRCA",
                "BRCA Panel",
                "BLOOD",
                "C50.9",
                OrderStatus.COMPLETED,
                earlier,
                earlier
        );
        when(orderRepository.findByPlacerOrderNumber("PLC-3002")).thenReturn(Optional.of(completedOrder));

        assertThatThrownBy(() -> service.updateOrderStatus(
                new UpdateOrderStatusInput("PLC-3002", OrderStatus.CANCELLED, null, ownerPatientId)
        ))
                .isInstanceOf(OrderConflictException.class)
                .hasMessageContaining("COMPLETED");

        verify(orderRepository, never()).save(any());
    }
}
