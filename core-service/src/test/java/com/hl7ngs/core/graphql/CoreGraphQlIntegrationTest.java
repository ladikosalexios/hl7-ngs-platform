package com.hl7ngs.core.graphql;

import static org.assertj.core.api.Assertions.assertThat;

import com.hl7ngs.core.repository.GeneticTestOrderRepository;
import com.hl7ngs.core.repository.Hl7MessageLogRepository;
import com.hl7ngs.core.repository.PatientRepository;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Collectors;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.graphql.tester.AutoConfigureHttpGraphQlTester;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.graphql.execution.ErrorType;
import org.springframework.graphql.test.tester.HttpGraphQlTester;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureHttpGraphQlTester
@Testcontainers
class CoreGraphQlIntegrationTest {

    @Container
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:16-alpine")
            .withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    @Autowired
    private HttpGraphQlTester graphQlTester;

    @Autowired
    private PatientRepository patientRepository;

    @Autowired
    private GeneticTestOrderRepository orderRepository;

    @Autowired
    private Hl7MessageLogRepository messageLogRepository;

    @BeforeEach
    void cleanDatabase() {
        orderRepository.deleteAllInBatch();
        patientRepository.deleteAllInBatch();
        messageLogRepository.deleteAllInBatch();
    }

    @Test
    void upsertPatientIsIdempotentUpdatesDemographicsAndSurvivesConcurrency() throws Exception {
        String upsertMutation = """
                mutation UpsertPatient($input: UpsertPatientInput!) {
                    upsertPatient(input: $input) {
                        id
                        mrn
                        issuingAuthority
                        givenName
                        familyName
                        dateOfBirth
                        sex
                        createdAt
                        updatedAt
                    }
                }
                """;

        Map<String, Object> initialInput = Map.of(
                "mrn", "MRN-10001",
                "issuingAuthority", "GENOMICS_HOSP",
                "givenName", "Elena",
                "familyName", "Rostova",
                "dateOfBirth", "1988-04-12",
                "sex", "F"
        );

        HttpGraphQlTester.Response firstResponse = graphQlTester.document(upsertMutation)
                .variable("input", initialInput)
                .execute();

        String firstId = firstResponse.path("upsertPatient.id").entity(String.class).get();
        String firstCreatedAt = firstResponse.path("upsertPatient.createdAt").entity(String.class).get();
        String firstUpdatedAt = firstResponse.path("upsertPatient.updatedAt").entity(String.class).get();

        // Identical replay preserves id, createdAt, and updatedAt
        HttpGraphQlTester.Response replayResponse = graphQlTester.document(upsertMutation)
                .variable("input", initialInput)
                .execute();

        assertThat(replayResponse.path("upsertPatient.id").entity(String.class).get()).isEqualTo(firstId);
        assertThat(replayResponse.path("upsertPatient.createdAt").entity(String.class).get()).isEqualTo(firstCreatedAt);
        assertThat(OffsetDateTime.parse(replayResponse.path("upsertPatient.updatedAt").entity(String.class).get()))
                .isEqualTo(OffsetDateTime.parse(firstUpdatedAt));
        assertThat(patientRepository.count()).isEqualTo(1);

        // Demographic update preserves id and createdAt, updates fields
        Map<String, Object> updatedInput = Map.of(
                "mrn", "MRN-10001",
                "issuingAuthority", "GENOMICS_HOSP",
                "givenName", "Elena Maria",
                "familyName", "Rostova-chen",
                "dateOfBirth", "1988-04-12",
                "sex", "F"
        );

        HttpGraphQlTester.Response updatedResponse = graphQlTester.document(upsertMutation)
                .variable("input", updatedInput)
                .execute();

        assertThat(updatedResponse.path("upsertPatient.id").entity(String.class).get()).isEqualTo(firstId);
        assertThat(updatedResponse.path("upsertPatient.givenName").entity(String.class).get()).isEqualTo("Elena Maria");
        assertThat(updatedResponse.path("upsertPatient.familyName").entity(String.class).get()).isEqualTo("Rostova-chen");
        String afterDemographicUpdateTs = updatedResponse.path("upsertPatient.updatedAt").entity(String.class).get();
        assertThat(OffsetDateTime.parse(afterDemographicUpdateTs))
                .isAfterOrEqualTo(OffsetDateTime.parse(firstUpdatedAt));

        // Sparse update omitting dateOfBirth and sex preserves existing DOB and sex without bumping updatedAt
        Map<String, Object> sparseInput = Map.of(
                "mrn", "MRN-10001",
                "issuingAuthority", "GENOMICS_HOSP",
                "givenName", "Elena Maria",
                "familyName", "Rostova-chen"
        );
        HttpGraphQlTester.Response sparseResponse = graphQlTester.document(upsertMutation)
                .variable("input", sparseInput)
                .execute();

        sparseResponse.path("upsertPatient.dateOfBirth").entity(String.class).isEqualTo("1988-04-12");
        sparseResponse.path("upsertPatient.sex").entity(String.class).isEqualTo("F");
        assertThat(OffsetDateTime.parse(sparseResponse.path("upsertPatient.updatedAt").entity(String.class).get()))
                .isEqualTo(OffsetDateTime.parse(afterDemographicUpdateTs));

        // Validation error never echoes rejected input value
        String overlongPhiName = "SecretPhiName_" + "X".repeat(140);
        graphQlTester.document(upsertMutation)
                .variable("input", Map.of(
                        "mrn", "MRN-10001",
                        "issuingAuthority", "GENOMICS_HOSP",
                        "givenName", overlongPhiName,
                        "familyName", "Rostova"
                ))
                .execute()
                .errors()
                .satisfy(errors -> {
                    assertThat(errors).hasSize(1);
                    assertThat(errors.getFirst().getExtensions()).containsEntry("code", "VALIDATION_ERROR");
                    assertThat(errors.getFirst().getMessage()).doesNotContain("SecretPhiName_");
                });

        // Concurrent upserts for a brand-new patient never fail with constraint violations
        Map<String, Object> concurrentInput = Map.of(
                "mrn", "MRN-RACE-99",
                "issuingAuthority", "GENOMICS_HOSP",
                "givenName", "Marcus",
                "familyName", "Vance"
        );

        ExecutorService pool = Executors.newFixedThreadPool(6);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                tasks.add(() -> graphQlTester.document(upsertMutation)
                        .variable("input", concurrentInput)
                        .execute()
                        .path("upsertPatient.id")
                        .entity(String.class)
                        .get());
            }
            List<Future<String>> futures = pool.invokeAll(tasks);
            Set<String> ids = futures.stream().map(f -> {
                try {
                    return f.get();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }).collect(Collectors.toSet());

            assertThat(ids).hasSize(1);
            assertThat(patientRepository.count()).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void createGeneticTestOrderHandlesIdempotentReplayAndRejectsConflictingDuplicatePlacerNumber() {
        String patientId = upsertSamplePatient("MRN-20001", "ONCO_CLINIC");

        String createOrderMutation = """
                mutation CreateOrder($input: CreateGeneticTestOrderInput!) {
                    createGeneticTestOrder(input: $input) {
                        id
                        patientId
                        placerOrderNumber
                        testCode
                        testName
                        specimenType
                        clinicalIndicationIcd10
                        status
                        patient {
                            id
                            mrn
                            issuingAuthority
                        }
                    }
                }
                """;

        Map<String, Object> orderInput = Map.of(
                "patientId", patientId,
                "placerOrderNumber", "PLC-NGS-5001",
                "testCode", "NGS-500-SOLID",
                "testName", "Comprehensive 500-Gene Solid Tumor Panel",
                "specimenType", "FFPE_TISSUE",
                "clinicalIndicationIcd10", "C34.90"
        );

        HttpGraphQlTester.Response created = graphQlTester.document(createOrderMutation)
                .variable("input", orderInput)
                .execute();

        String orderId = created.path("createGeneticTestOrder.id").entity(String.class).get();
        created.path("createGeneticTestOrder.status").entity(String.class).isEqualTo("ORDERED");
        created.path("createGeneticTestOrder.patient.mrn").entity(String.class).isEqualTo("MRN-20001");

        // Exact retry returns the same order idempotently
        HttpGraphQlTester.Response replayed = graphQlTester.document(createOrderMutation)
                .variable("input", orderInput)
                .execute();

        replayed.path("createGeneticTestOrder.id").entity(String.class).isEqualTo(orderId);
        assertThat(orderRepository.count()).isEqualTo(1);

        // Conflicting reuse of placerOrderNumber with a different testCode fails cleanly
        Map<String, Object> conflictingTestInput = Map.of(
                "patientId", patientId,
                "placerOrderNumber", "PLC-NGS-5001",
                "testCode", "NGS-HEREDITARY-BRCA",
                "testName", "BRCA1/BRCA2 Germline Sequencing"
        );

        graphQlTester.document(createOrderMutation)
                .variable("input", conflictingTestInput)
                .execute()
                .errors()
                .satisfy(errors -> {
                    assertThat(errors).hasSize(1);
                    assertThat(errors.getFirst().getErrorType()).isEqualTo(ErrorType.BAD_REQUEST);
                    assertThat(errors.getFirst().getExtensions())
                            .containsEntry("code", "DUPLICATE_PLACER_ORDER_CONFLICT");
                });

        // Conflicting reuse of placerOrderNumber with a different patientId also fails cleanly
        String otherPatientId = upsertSamplePatient("MRN-20002", "ONCO_CLINIC");
        Map<String, Object> conflictingPatientInput = Map.of(
                "patientId", otherPatientId,
                "placerOrderNumber", "PLC-NGS-5001",
                "testCode", "NGS-500-SOLID",
                "testName", "Comprehensive 500-Gene Solid Tumor Panel"
        );

        graphQlTester.document(createOrderMutation)
                .variable("input", conflictingPatientInput)
                .execute()
                .errors()
                .satisfy(errors -> {
                    assertThat(errors).hasSize(1);
                    assertThat(errors.getFirst().getExtensions())
                            .containsEntry("code", "DUPLICATE_PLACER_ORDER_CONFLICT");
                });

        // Unknown patientId returns NOT_FOUND
        Map<String, Object> missingPatientInput = Map.of(
                "patientId", UUID.randomUUID().toString(),
                "placerOrderNumber", "PLC-NGS-9999",
                "testCode", "NGS-500-SOLID",
                "testName", "Comprehensive 500-Gene Solid Tumor Panel"
        );

        graphQlTester.document(createOrderMutation)
                .variable("input", missingPatientInput)
                .execute()
                .errors()
                .satisfy(errors -> {
                    assertThat(errors).hasSize(1);
                    assertThat(errors.getFirst().getErrorType()).isEqualTo(ErrorType.NOT_FOUND);
                    assertThat(errors.getFirst().getExtensions())
                            .containsEntry("code", "RESOURCE_NOT_FOUND");
                });
    }

    @Test
    void queriesAndStatusUpdatesAndMessageLogsWorkEndToEndWithBatchMapping() {
        String patientId = upsertSamplePatient("MRN-30001", "METRO_LABS");
        createSampleOrder(patientId, "PLC-301", "NGS-EXOME", "Clinical Whole Exome");
        createSampleOrder(patientId, "PLC-302", "NGS-HEME", "Myeloid Malignancy NGS Panel");

        // Query patientByMrn with nested orders via @BatchMapping (open-in-view=false)
        graphQlTester.document("""
                        query GetPatientWithOrders($mrn: String!, $authority: String!) {
                            patientByMrn(mrn: $mrn, issuingAuthority: $authority) {
                                id
                                mrn
                                orders {
                                    placerOrderNumber
                                    testCode
                                    status
                                }
                            }
                        }
                        """)
                .variable("mrn", "MRN-30001")
                .variable("authority", "METRO_LABS")
                .execute()
                .path("patientByMrn.id").entity(String.class).isEqualTo(patientId)
                .path("patientByMrn.orders").entityList(Object.class).hasSize(2);

        // Query ordersByPatient with nested patient via @BatchMapping
        graphQlTester.document("""
                        query OrdersByPatient($patientId: ID!) {
                            ordersByPatient(patientId: $patientId) {
                                placerOrderNumber
                                status
                                patient {
                                    mrn
                                    issuingAuthority
                                }
                            }
                        }
                        """)
                .variable("patientId", patientId)
                .execute()
                .path("ordersByPatient").entityList(Object.class).hasSize(2)
                .path("ordersByPatient[0].patient.mrn").entity(String.class).isEqualTo("MRN-30001");

        // Idempotent updateOrderStatus + orderByPlacerNumber query
        String updateMutation = """
                mutation UpdateStatus($input: UpdateOrderStatusInput!) {
                    updateOrderStatus(input: $input) {
                        placerOrderNumber
                        fillerOrderNumber
                        status
                    }
                }
                """;

        Map<String, Object> statusUpdate = Map.of(
                "placerOrderNumber", "PLC-301",
                "status", "IN_PROGRESS",
                "fillerOrderNumber", "FIL-LAB-7788"
        );

        graphQlTester.document(updateMutation)
                .variable("input", statusUpdate)
                .execute()
                .path("updateOrderStatus.status").entity(String.class).isEqualTo("IN_PROGRESS")
                .path("updateOrderStatus.fillerOrderNumber").entity(String.class).isEqualTo("FIL-LAB-7788");

        // Replay status update idempotently
        graphQlTester.document(updateMutation)
                .variable("input", statusUpdate)
                .execute()
                .path("updateOrderStatus.status").entity(String.class).isEqualTo("IN_PROGRESS");

        graphQlTester.document("""
                        query ByPlacer($placer: String!) {
                            orderByPlacerNumber(placerOrderNumber: $placer) {
                                placerOrderNumber
                                fillerOrderNumber
                                status
                            }
                        }
                        """)
                .variable("placer", "PLC-301")
                .execute()
                .path("orderByPlacerNumber.status").entity(String.class).isEqualTo("IN_PROGRESS")
                .path("orderByPlacerNumber.fillerOrderNumber").entity(String.class).isEqualTo("FIL-LAB-7788");

        // Wrong-patient cancel is rejected with ORDER_CONFLICT
        String otherPatientId = upsertSamplePatient("MRN-30099", "METRO_LABS");
        graphQlTester.document(updateMutation)
                .variable("input", Map.of(
                        "placerOrderNumber", "PLC-302",
                        "status", "CANCELLED",
                        "expectedPatientId", otherPatientId
                ))
                .execute()
                .errors()
                .satisfy(errors -> {
                    assertThat(errors).hasSize(1);
                    assertThat(errors.getFirst().getExtensions()).containsEntry("code", "ORDER_CONFLICT");
                });

        // Transitioning COMPLETED -> CANCELLED is rejected with ORDER_CONFLICT
        graphQlTester.document(updateMutation)
                .variable("input", Map.of(
                        "placerOrderNumber", "PLC-301",
                        "status", "COMPLETED"
                ))
                .execute()
                .errors()
                .verify();

        graphQlTester.document(updateMutation)
                .variable("input", Map.of(
                        "placerOrderNumber", "PLC-301",
                        "status", "CANCELLED",
                        "expectedPatientId", patientId
                ))
                .execute()
                .errors()
                .satisfy(errors -> {
                    assertThat(errors).hasSize(1);
                    assertThat(errors.getFirst().getExtensions()).containsEntry("code", "ORDER_CONFLICT");
                });

        // Idempotent recordHl7MessageLog + PHI guard
        String logMutation = """
                mutation LogMessage($input: RecordHl7MessageLogInput!) {
                    recordHl7MessageLog(input: $input) {
                        id
                        messageControlId
                        messageType
                        direction
                        status
                        ackCode
                        errorSummary
                    }
                }
                """;

        String logId = graphQlTester.document(logMutation)
                .variable("input", Map.of(
                        "messageControlId", "MSG-CTRL-9001",
                        "messageType", "OML^O21",
                        "direction", "IN",
                        "status", "RECEIVED"
                ))
                .execute()
                .path("recordHl7MessageLog.id")
                .entity(String.class)
                .get();

        // Re-recording same messageControlId updates status/ackCode idempotently on same row
        graphQlTester.document(logMutation)
                .variable("input", Map.of(
                        "messageControlId", "MSG-CTRL-9001",
                        "messageType", "OML^O21",
                        "direction", "IN",
                        "status", "PROCESSED",
                        "ackCode", "AA"
                ))
                .execute()
                .path("recordHl7MessageLog.id").entity(String.class).isEqualTo(logId)
                .path("recordHl7MessageLog.status").entity(String.class).isEqualTo("PROCESSED")
                .path("recordHl7MessageLog.ackCode").entity(String.class).isEqualTo("AA");

        assertThat(messageLogRepository.count()).isEqualTo(1);

        // Finalized AA receipt is immutable and cannot be overwritten by a later AE/REJECTED attempt
        graphQlTester.document(logMutation)
                .variable("input", Map.of(
                        "messageControlId", "MSG-CTRL-9001",
                        "messageType", "OML^O21",
                        "direction", "IN",
                        "status", "REJECTED",
                        "ackCode", "AE",
                        "errorSummary", "Attempted overwrite after AA"
                ))
                .execute()
                .path("recordHl7MessageLog.id").entity(String.class).isEqualTo(logId)
                .path("recordHl7MessageLog.status").entity(String.class).isEqualTo("PROCESSED")
                .path("recordHl7MessageLog.ackCode").entity(String.class).isEqualTo("AA")
                .path("recordHl7MessageLog.errorSummary").valueIsNull();

        // Raw PID segment in errorSummary is rejected at GraphQL boundary
        graphQlTester.document(logMutation)
                .variable("input", Map.of(
                        "messageControlId", "MSG-CTRL-PHI",
                        "messageType", "ADT^A01",
                        "direction", "IN",
                        "status", "REJECTED",
                        "ackCode", "AE",
                        "errorSummary", "Invalid DOB in PID|1||999^^^HOSP||SMITH^JOHN||bad-date|M"
                ))
                .execute()
                .errors()
                .satisfy(errors -> {
                    assertThat(errors).hasSize(1);
                    assertThat(errors.getFirst().getExtensions()).containsEntry("code", "PHI_NOT_ALLOWED");
                });
    }

    private String upsertSamplePatient(String mrn, String authority) {
        return graphQlTester.document("""
                        mutation Upsert($input: UpsertPatientInput!) {
                            upsertPatient(input: $input) {
                                id
                            }
                        }
                        """)
                .variable("input", Map.of(
                        "mrn", mrn,
                        "issuingAuthority", authority,
                        "givenName", "Test",
                        "familyName", "Patient",
                        "dateOfBirth", "1975-09-23",
                        "sex", "M"
                ))
                .execute()
                .path("upsertPatient.id")
                .entity(String.class)
                .get();
    }

    private void createSampleOrder(String patientId, String placerOrderNumber, String testCode, String testName) {
        graphQlTester.document("""
                        mutation Create($input: CreateGeneticTestOrderInput!) {
                            createGeneticTestOrder(input: $input) {
                                id
                            }
                        }
                        """)
                .variable("input", Map.of(
                        "patientId", patientId,
                        "placerOrderNumber", placerOrderNumber,
                        "testCode", testCode,
                        "testName", testName
                ))
                .execute()
                .errors()
                .verify();
    }
}
