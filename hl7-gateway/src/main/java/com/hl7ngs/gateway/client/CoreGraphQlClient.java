package com.hl7ngs.gateway.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Component
public class CoreGraphQlClient {

    private static final String UPSERT_PATIENT_MUTATION = """
            mutation UpsertPatient($input: UpsertPatientInput!) {
                upsertPatient(input: $input) {
                    id
                }
            }
            """;

    private static final String CREATE_ORDER_MUTATION = """
            mutation CreateOrder($input: CreateGeneticTestOrderInput!) {
                createGeneticTestOrder(input: $input) {
                    id
                    status
                }
            }
            """;

    private static final String UPDATE_ORDER_STATUS_MUTATION = """
            mutation UpdateOrderStatus($input: UpdateOrderStatusInput!) {
                updateOrderStatus(input: $input) {
                    id
                    status
                }
            }
            """;

    private static final String RECORD_MESSAGE_LOG_MUTATION = """
            mutation RecordMessageLog($input: RecordHl7MessageLogInput!) {
                recordHl7MessageLog(input: $input) {
                    id
                }
            }
            """;

    private static final Set<String> KNOWN_DOMAIN_ERROR_CODES = Set.of(
            "DUPLICATE_PLACER_ORDER_CONFLICT",
            "ORDER_CONFLICT",
            "RESOURCE_NOT_FOUND",
            "VALIDATION_ERROR",
            "PHI_NOT_ALLOWED"
    );

    private final RestClient restClient;

    public CoreGraphQlClient(RestClient coreServiceRestClient) {
        this.restClient = coreServiceRestClient;
    }

    public UUID upsertPatient(PatientPayload patient) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("mrn", patient.mrn());
        input.put("issuingAuthority", patient.issuingAuthority());
        input.put("givenName", patient.givenName());
        input.put("familyName", patient.familyName());
        if (patient.dateOfBirth() != null) {
            input.put("dateOfBirth", patient.dateOfBirth().toString());
        }
        if (patient.sex() != null) {
            input.put("sex", patient.sex());
        }

        Map<String, Object> data = execute(UPSERT_PATIENT_MUTATION, Map.of("input", input));
        return extractId(data, "upsertPatient");
    }

    public UUID createGeneticTestOrder(CreateOrderPayload order) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("patientId", order.patientId().toString());
        input.put("placerOrderNumber", order.placerOrderNumber());
        if (order.fillerOrderNumber() != null) {
            input.put("fillerOrderNumber", order.fillerOrderNumber());
        }
        input.put("testCode", order.testCode());
        input.put("testName", order.testName());
        if (order.specimenType() != null) {
            input.put("specimenType", order.specimenType());
        }
        if (order.clinicalIndicationIcd10() != null) {
            input.put("clinicalIndicationIcd10", order.clinicalIndicationIcd10());
        }
        input.put("status", "ORDERED");

        Map<String, Object> data = execute(CREATE_ORDER_MUTATION, Map.of("input", input));
        return extractId(data, "createGeneticTestOrder");
    }

    public UUID cancelGeneticTestOrder(UUID expectedPatientId, String placerOrderNumber, String fillerOrderNumber) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("placerOrderNumber", placerOrderNumber);
        input.put("status", "CANCELLED");
        if (fillerOrderNumber != null) {
            input.put("fillerOrderNumber", fillerOrderNumber);
        }
        if (expectedPatientId != null) {
            input.put("expectedPatientId", expectedPatientId.toString());
        }

        Map<String, Object> data = execute(UPDATE_ORDER_STATUS_MUTATION, Map.of("input", input));
        return extractId(data, "updateOrderStatus");
    }

    public void recordHl7MessageLog(MessageLogPayload logPayload) {
        Map<String, Object> input = new LinkedHashMap<>();
        input.put("messageControlId", logPayload.messageControlId());
        input.put("messageType", logPayload.messageType());
        input.put("direction", logPayload.direction());
        input.put("status", logPayload.status());
        if (logPayload.ackCode() != null) {
            input.put("ackCode", logPayload.ackCode());
        }
        if (logPayload.errorSummary() != null) {
            input.put("errorSummary", logPayload.errorSummary());
        }

        Map<String, Object> data = execute(RECORD_MESSAGE_LOG_MUTATION, Map.of("input", input));
        extractId(data, "recordHl7MessageLog");
    }

    private Map<String, Object> execute(String query, Map<String, Object> variables) {
        GraphQlResponse response;
        try {
            response = restClient.post()
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(new GraphQlRequest(query, variables))
                    .retrieve()
                    .body(new ParameterizedTypeReference<>() {});
        } catch (RestClientException ex) {
            throw new CoreServiceUnavailableException("Downstream core-service persistence unavailable", ex);
        }

        if (response == null) {
            throw new CoreServiceUnavailableException("Empty response from core-service GraphQL endpoint");
        }

        if (response.errors() != null && !response.errors().isEmpty()) {
            GraphQlError first = response.errors().getFirst();
            Map<String, Object> extensions = first.extensions();
            String classification = extensions != null
                    ? Objects.toString(extensions.get("classification"), null)
                    : null;
            String code = extensions != null
                    ? Objects.toString(extensions.get("code"), null)
                    : null;

            if ("INTERNAL_ERROR".equalsIgnoreCase(classification)
                    || code == null
                    || !KNOWN_DOMAIN_ERROR_CODES.contains(code)) {
                throw new CoreServiceUnavailableException(
                        "Downstream core-service returned internal or transient GraphQL failure"
                );
            }
            throw new CoreServiceDomainException(code, sanitizeDomainErrorCode(code));
        }

        if (response.data() == null) {
            throw new CoreServiceUnavailableException("Missing data payload in core-service GraphQL response");
        }

        return response.data();
    }

    @SuppressWarnings("unchecked")
    private static UUID extractId(Map<String, Object> data, String rootField) {
        Object nested = data.get(rootField);
        if (!(nested instanceof Map<?, ?> nestedMap) || nestedMap.get("id") == null) {
            throw new CoreServiceUnavailableException("Malformed data field '" + rootField + "' from core-service");
        }
        return UUID.fromString(nestedMap.get("id").toString());
    }

    private static String sanitizeDomainErrorCode(String code) {
        return switch (code) {
            case "DUPLICATE_PLACER_ORDER_CONFLICT" ->
                    "Conflicting duplicate placerOrderNumber rejected by core-service";
            case "ORDER_CONFLICT" ->
                    "Order update or cancellation conflicted with existing order state in core-service";
            case "RESOURCE_NOT_FOUND" ->
                    "Referenced patient or order was not found in core-service";
            case "VALIDATION_ERROR" ->
                    "Input failed validation in core-service";
            case "PHI_NOT_ALLOWED" ->
                    "Log payload rejected by core-service PHI policy";
            default ->
                    "Domain error returned by core-service (" + sanitizeToken(code) + ")";
        };
    }

    private static String sanitizeToken(String raw) {
        if (raw == null) {
            return "UNKNOWN";
        }
        String cleaned = raw.replaceAll("[^A-Za-z0-9_]", "");
        return cleaned.isEmpty() ? "UNKNOWN" : cleaned.substring(0, Math.min(cleaned.length(), 40));
    }

    public record PatientPayload(
            String mrn,
            String issuingAuthority,
            String givenName,
            String familyName,
            LocalDate dateOfBirth,
            String sex
    ) {
    }

    public record CreateOrderPayload(
            UUID patientId,
            String placerOrderNumber,
            String fillerOrderNumber,
            String testCode,
            String testName,
            String specimenType,
            String clinicalIndicationIcd10
    ) {
    }

    public record MessageLogPayload(
            String messageControlId,
            String messageType,
            String direction,
            String status,
            String ackCode,
            String errorSummary
    ) {
    }

    private record GraphQlRequest(String query, Map<String, Object> variables) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GraphQlResponse(Map<String, Object> data, List<GraphQlError> errors) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    private record GraphQlError(String message, Map<String, Object> extensions) {
    }
}
