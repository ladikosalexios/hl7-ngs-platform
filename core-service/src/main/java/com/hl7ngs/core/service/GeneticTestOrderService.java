package com.hl7ngs.core.service;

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
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GeneticTestOrderService {

    private final GeneticTestOrderRepository orderRepository;
    private final PatientRepository patientRepository;
    private final Clock clock;

    public GeneticTestOrderService(
            GeneticTestOrderRepository orderRepository,
            PatientRepository patientRepository,
            Clock clock
    ) {
        this.orderRepository = orderRepository;
        this.patientRepository = patientRepository;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public Optional<GeneticTestOrder> findByPlacerOrderNumber(String placerOrderNumber) {
        return orderRepository.findByPlacerOrderNumber(placerOrderNumber.trim());
    }

    @Transactional(readOnly = true)
    public List<GeneticTestOrder> findByPatientId(UUID patientId) {
        return orderRepository.findByPatientIdOrderByCreatedAtDesc(patientId);
    }

    @Transactional(readOnly = true)
    public Map<UUID, List<GeneticTestOrder>> findByPatientIds(Collection<UUID> patientIds) {
        if (patientIds.isEmpty()) {
            return Map.of();
        }
        return orderRepository.findByPatientIdInOrderByCreatedAtDesc(patientIds).stream()
                .collect(Collectors.groupingBy(GeneticTestOrder::getPatientId));
    }

    @Transactional
    public GeneticTestOrder createOrder(CreateGeneticTestOrderInput input) {
        if (!patientRepository.existsById(input.patientId())) {
            throw new ResourceNotFoundException("Patient not found for id: " + input.patientId());
        }

        String placerOrderNumber = input.placerOrderNumber().trim();
        String fillerOrderNumber = normalizeNullable(input.fillerOrderNumber());
        String testCode = input.testCode().trim();
        String testName = input.testName().trim();
        String specimenType = normalizeNullable(input.specimenType());
        String clinicalIndicationIcd10 = normalizeNullable(input.clinicalIndicationIcd10());
        OrderStatus effectiveStatus = input.status() != null ? input.status() : OrderStatus.ORDERED;
        OffsetDateTime now = OffsetDateTime.now(clock);

        int inserted = orderRepository.insertIfAbsent(
                UUID.randomUUID(),
                input.patientId(),
                placerOrderNumber,
                fillerOrderNumber,
                testCode,
                testName,
                specimenType,
                clinicalIndicationIcd10,
                effectiveStatus.name(),
                now
        );

        GeneticTestOrder existing = orderRepository.findByPlacerOrderNumber(placerOrderNumber)
                .orElseThrow(() -> new IllegalStateException("Order missing after upsert check"));

        if (inserted == 0 && !isEquivalentReplay(existing, input.patientId(), testCode)) {
            throw new DuplicateOrderConflictException(
                    "placerOrderNumber '" + placerOrderNumber
                            + "' already exists with conflicting patientId or testCode"
            );
        }

        return existing;
    }

    @Transactional
    public GeneticTestOrder updateOrderStatus(UpdateOrderStatusInput input) {
        String placerOrderNumber = input.placerOrderNumber().trim();
        GeneticTestOrder order = orderRepository.findByPlacerOrderNumber(placerOrderNumber)
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Genetic test order not found for placerOrderNumber: " + placerOrderNumber
                ));

        if (input.expectedPatientId() != null
                && !order.getPatientId().equals(input.expectedPatientId())) {
            throw new OrderConflictException(
                    "placerOrderNumber '" + placerOrderNumber + "' belongs to a different patient"
            );
        }

        if (order.getStatus() == OrderStatus.COMPLETED && input.status() == OrderStatus.CANCELLED) {
            throw new OrderConflictException(
                    "Cannot transition COMPLETED order '" + placerOrderNumber + "' to CANCELLED"
            );
        }

        String newFiller = normalizeNullable(input.fillerOrderNumber());
        boolean statusChanged = order.getStatus() != input.status();
        boolean fillerChanged = newFiller != null && !Objects.equals(order.getFillerOrderNumber(), newFiller);

        if (statusChanged || fillerChanged) {
            order.setStatus(input.status());
            if (newFiller != null) {
                order.setFillerOrderNumber(newFiller);
            }
            order.setUpdatedAt(OffsetDateTime.now(clock));
            return orderRepository.save(order);
        }

        return order;
    }

    private static boolean isEquivalentReplay(GeneticTestOrder existing, UUID patientId, String testCode) {
        return existing.getPatientId().equals(patientId)
                && existing.getTestCode().equals(testCode);
    }

    private static String normalizeNullable(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
