package com.hl7ngs.core.graphql;

import com.hl7ngs.core.domain.GeneticTestOrder;
import com.hl7ngs.core.domain.Hl7MessageLog;
import com.hl7ngs.core.domain.Patient;
import com.hl7ngs.core.graphql.input.CreateGeneticTestOrderInput;
import com.hl7ngs.core.graphql.input.RecordHl7MessageLogInput;
import com.hl7ngs.core.graphql.input.UpdateOrderStatusInput;
import com.hl7ngs.core.graphql.input.UpsertPatientInput;
import com.hl7ngs.core.service.GeneticTestOrderService;
import com.hl7ngs.core.service.Hl7MessageLogService;
import com.hl7ngs.core.service.PatientService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.BatchMapping;
import org.springframework.graphql.data.method.annotation.MutationMapping;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;
import org.springframework.validation.annotation.Validated;

@Controller
@Validated
public class CoreGraphQlController {

    private final PatientService patientService;
    private final GeneticTestOrderService orderService;
    private final Hl7MessageLogService messageLogService;

    public CoreGraphQlController(
            PatientService patientService,
            GeneticTestOrderService orderService,
            Hl7MessageLogService messageLogService
    ) {
        this.patientService = patientService;
        this.orderService = orderService;
        this.messageLogService = messageLogService;
    }

    @QueryMapping
    public Patient patientByMrn(
            @Argument @NotBlank String mrn,
            @Argument @NotBlank String issuingAuthority
    ) {
        return patientService.findByMrn(mrn, issuingAuthority).orElse(null);
    }

    @QueryMapping
    public GeneticTestOrder orderByPlacerNumber(@Argument @NotBlank String placerOrderNumber) {
        return orderService.findByPlacerOrderNumber(placerOrderNumber).orElse(null);
    }

    @QueryMapping
    public List<GeneticTestOrder> ordersByPatient(@Argument UUID patientId) {
        return orderService.findByPatientId(patientId);
    }

    @MutationMapping
    public Patient upsertPatient(@Argument @Valid UpsertPatientInput input) {
        return patientService.upsertPatient(input);
    }

    @MutationMapping
    public GeneticTestOrder createGeneticTestOrder(@Argument @Valid CreateGeneticTestOrderInput input) {
        return orderService.createOrder(input);
    }

    @MutationMapping
    public GeneticTestOrder updateOrderStatus(@Argument @Valid UpdateOrderStatusInput input) {
        return orderService.updateOrderStatus(input);
    }

    @MutationMapping
    public Hl7MessageLog recordHl7MessageLog(@Argument @Valid RecordHl7MessageLogInput input) {
        return messageLogService.recordMessageLog(input);
    }

    @BatchMapping(typeName = "GeneticTestOrder", field = "patient")
    public Map<GeneticTestOrder, Patient> patient(List<GeneticTestOrder> orders) {
        Set<UUID> patientIds = orders.stream()
                .map(GeneticTestOrder::getPatientId)
                .collect(Collectors.toSet());
        Map<UUID, Patient> patientsById = patientService.findByIds(patientIds);

        Map<GeneticTestOrder, Patient> result = new LinkedHashMap<>();
        for (GeneticTestOrder order : orders) {
            result.put(order, patientsById.get(order.getPatientId()));
        }
        return result;
    }

    @BatchMapping(typeName = "Patient", field = "orders")
    public Map<Patient, List<GeneticTestOrder>> orders(List<Patient> patients) {
        Set<UUID> patientIds = patients.stream()
                .map(Patient::getId)
                .collect(Collectors.toSet());
        Map<UUID, List<GeneticTestOrder>> ordersByPatientId = orderService.findByPatientIds(patientIds);

        Map<Patient, List<GeneticTestOrder>> result = new LinkedHashMap<>();
        for (Patient patient : patients) {
            result.put(patient, ordersByPatientId.getOrDefault(patient.getId(), List.of()));
        }
        return result;
    }
}
