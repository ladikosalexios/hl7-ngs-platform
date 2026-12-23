package com.hl7ngs.gateway.mllp;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.hl7ngs.gateway.dedup.ProcessedMessageCache;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ExtendWith(OutputCaptureExtension.class)
class Hl7GatewayMllpIntegrationTest {

    private static final byte MLLP_START_BLOCK = 0x0B;
    private static final byte MLLP_END_BLOCK = 0x1C;
    private static final byte MLLP_CARRIAGE_RETURN = 0x0D;

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static HttpServer graphqlStubServer;
    private static final List<RecordedGraphQlCall> RECORDED_CALLS =
            Collections.synchronizedList(new ArrayList<>());
    private static final AtomicReference<StubBehavior> STUB_BEHAVIOR =
            new AtomicReference<>(StubBehavior.normal());

    @Autowired
    private MllpServerLifecycle mllpServerLifecycle;

    @Autowired
    private ProcessedMessageCache processedMessageCache;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private MllpHealthIndicator mllpHealthIndicator;

    @LocalServerPort
    private int managementPort;

    @DynamicPropertySource
    static void registerProperties(DynamicPropertyRegistry registry) throws IOException {
        ensureStubServerStarted();
        String stubUrl = "http://127.0.0.1:" + graphqlStubServer.getAddress().getPort() + "/graphql";
        registry.add("hl7.mllp.port", () -> 0);
        registry.add("hl7.core-service.graphql-url", () -> stubUrl);
        registry.add("hl7.core-service.connect-timeout", () -> "500ms");
        registry.add("hl7.core-service.read-timeout", () -> "400ms");
    }

    @AfterAll
    static void stopStubServer() {
        if (graphqlStubServer != null) {
            graphqlStubServer.stop(0);
        }
    }

    @BeforeEach
    void resetState() {
        RECORDED_CALLS.clear();
        STUB_BEHAVIOR.set(StubBehavior.normal());
        processedMessageCache.clear();
    }

    @Test
    void processesAdtA04AndA08AndOmlO21AndOrmO01AndOrderCancelWithZeroPhiLeakage(CapturedOutput output)
            throws Exception {
        // 1. ADT^A04 registration
        String adtA04 = String.join("\r",
                "MSH|^~\\&|HIS|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221100000||ADT^A04|MSG-ADT-001|P|2.5.1",
                "EVN|A04|20261221100000",
                "PID|1||MRN-PHI-1001^^^GENOMICS_HOSP^MR||RostovaSecret^ElenaSecret||19880412|F"
        ) + "\r";

        String ackAdt04 = sendMllpMessage(adtA04);
        assertAck(ackAdt04, "AA", "MSG-ADT-001");

        // 2. ADT^A08 demographic update
        String adtA08 = String.join("\r",
                "MSH|^~\\&|HIS|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221100500||ADT^A08|MSG-ADT-002|P|2.5.1",
                "EVN|A08|20261221100500",
                "PID|1||MRN-PHI-1001^^^GENOMICS_HOSP^MR||RostovaSecret^ElenaMariaSecret||19880412|F"
        ) + "\r";

        String ackAdt08 = sendMllpMessage(adtA08);
        assertAck(ackAdt08, "AA", "MSG-ADT-002");

        // 3. OML^O21 new NGS genetic test order
        String omlO21 = String.join("\r",
                "MSH|^~\\&|ORDER_EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221101000||OML^O21|MSG-OML-001|P|2.5.1",
                "PID|1||MRN-PHI-1001^^^GENOMICS_HOSP^MR||RostovaSecret^ElenaMariaSecret||19880412|F",
                "ORC|NW|PLC-NGS-5001|FIL-LAB-100",
                "OBR|1|PLC-NGS-5001|FIL-LAB-100|NGS-BRCA^BRCA1/2 Hereditary Panel^LOCAL",
                "DG1|1||C50.9^Breast neoplasm^ICD10",
                "SPM|1|||WHOLE_BLOOD^Whole Blood EDTA"
        ) + "\r";

        String ackOml = sendMllpMessage(omlO21);
        assertAck(ackOml, "AA", "MSG-OML-001");

        // Verify createGeneticTestOrder variables sent to core-service
        RecordedGraphQlCall createCall = RECORDED_CALLS.stream()
                .filter(c -> c.query().contains("createGeneticTestOrder"))
                .findFirst()
                .orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> createInput = (Map<String, Object>) createCall.variables().get("input");
        assertThat(createInput)
                .containsEntry("placerOrderNumber", "PLC-NGS-5001")
                .containsEntry("testCode", "NGS-BRCA")
                .containsEntry("specimenType", "WHOLE_BLOOD")
                .containsEntry("clinicalIndicationIcd10", "C50.9");

        // 4. ORM^O01 legacy genetic order using OBR-15 specimen fallback
        String ormO01 = String.join("\r",
                "MSH|^~\\&|LEGACY_EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221101200||ORM^O01|MSG-ORM-001|P|2.3",
                "PID|1||MRN-PHI-1001^^^GENOMICS_HOSP^MR||RostovaSecret^ElenaMariaSecret||19880412|F",
                "ORC|NW|PLC-NGS-5002",
                "OBR|1|PLC-NGS-5002||NGS-WES^Clinical Whole Exome^LOCAL|||||||||||SALIVA"
        ) + "\r";

        String ackOrm = sendMllpMessage(ormO01);
        assertAck(ackOrm, "AA", "MSG-ORM-001");

        // 5. OML^O21 order cancellation (ORC-1=CA)
        String omlCancel = String.join("\r",
                "MSH|^~\\&|ORDER_EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221101500||OML^O21|MSG-OML-CA-1|P|2.5.1",
                "PID|1||MRN-PHI-1001^^^GENOMICS_HOSP^MR||RostovaSecret^ElenaMariaSecret||19880412|F",
                "ORC|CA|PLC-NGS-5001|FIL-LAB-100"
        ) + "\r";

        String ackCancel = sendMllpMessage(omlCancel);
        assertAck(ackCancel, "AA", "MSG-OML-CA-1");

        RecordedGraphQlCall cancelCall = RECORDED_CALLS.stream()
                .filter(c -> c.query().contains("updateOrderStatus"))
                .findFirst()
                .orElseThrow();
        @SuppressWarnings("unchecked")
        Map<String, Object> cancelInput = (Map<String, Object>) cancelCall.variables().get("input");
        assertThat(cancelInput)
                .containsEntry("placerOrderNumber", "PLC-NGS-5001")
                .containsEntry("status", "CANCELLED")
                .containsKey("expectedPatientId");

        // 6. Verify ZERO PHI in application logs or recorded hl7_message_logs calls
        assertNoPhiLeaked(output.getAll(), List.of("RostovaSecret", "ElenaSecret", "ElenaMariaSecret", "MRN-PHI-1001", "19880412", "PID|"));
    }

    @Test
    void shortCircuitsDuplicateMsh10ReplayAndHandlesConcurrentDuplicatesSafely() throws Exception {
        String omlO21 = String.join("\r",
                "MSH|^~\\&|ORDER_EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221102000||OML^O21|MSG-REPLAY-001|P|2.5.1",
                "PID|1||MRN-2001^^^GENOMICS_HOSP^MR||Vance^Marcus||19800101|M",
                "ORC|NW|PLC-REPLAY-1",
                "OBR|1|PLC-REPLAY-1||NGS-ONCO^Solid Tumor Panel"
        ) + "\r";

        assertAck(sendMllpMessage(omlO21), "AA", "MSG-REPLAY-001");
        int callsAfterFirstDelivery = RECORDED_CALLS.size();
        assertThat(callsAfterFirstDelivery).isEqualTo(3); // upsertPatient + createOrder + recordLog

        // Replay exact same MSH-10 over MLLP -> returns AA immediately without hitting GraphQL
        String replayAck = sendMllpMessage(omlO21);
        assertAck(replayAck, "AA", "MSG-REPLAY-001");
        assertThat(RECORDED_CALLS).hasSize(callsAfterFirstDelivery);

        // Concurrent duplicate MLLP deliveries of a brand-new MSH-10 execute GraphQL mutations once
        RECORDED_CALLS.clear();
        String concurrentOml = String.join("\r",
                "MSH|^~\\&|ORDER_EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221102100||OML^O21|MSG-RACE-777|P|2.5.1",
                "PID|1||MRN-2002^^^GENOMICS_HOSP^MR||Vance^Marcus||19800101|M",
                "ORC|NW|PLC-RACE-777",
                "OBR|1|PLC-RACE-777||NGS-ONCO^Solid Tumor Panel"
        ) + "\r";

        ExecutorService pool = Executors.newFixedThreadPool(5);
        try {
            List<Callable<String>> tasks = new ArrayList<>();
            for (int i = 0; i < 5; i++) {
                tasks.add(() -> sendMllpMessage(concurrentOml));
            }
            List<Future<String>> futures = pool.invokeAll(tasks);
            for (Future<String> future : futures) {
                assertAck(future.get(), "AA", "MSG-RACE-777");
            }
        } finally {
            pool.shutdownNow();
        }

        long createOrderCalls = RECORDED_CALLS.stream()
                .filter(c -> c.query().contains("createGeneticTestOrder"))
                .count();
        assertThat(createOrderCalls).isEqualTo(1);
    }

    @Test
    void returnsAeOnValidationAndDuplicatePlacerConflictAndArOnUnsupportedUnparseableOrOutage(CapturedOutput output)
            throws Exception {
        // 1. Missing MRN -> AE
        String missingMrn = String.join("\r",
                "MSH|^~\\&|HIS|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103000||ADT^A04|MSG-ERR-MRN|P|2.5.1",
                "PID|1||||DoePhiName^JanePhiName||19900515|F"
        ) + "\r";
        assertAck(sendMllpMessage(missingMrn), "AE", "MSG-ERR-MRN");

        // 2. Missing placer order number -> AE
        String missingPlacer = String.join("\r",
                "MSH|^~\\&|EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103100||OML^O21|MSG-ERR-PLC|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F",
                "ORC|NW||FIL-ONLY-99",
                "OBR|1|||NGS-BRCA^BRCA Panel"
        ) + "\r";
        assertAck(sendMllpMessage(missingPlacer), "AE", "MSG-ERR-PLC");

        // 3. Downstream DUPLICATE_PLACER_ORDER_CONFLICT from core-service -> AE
        STUB_BEHAVIOR.set(StubBehavior.domainErrorOnCreateOrder("DUPLICATE_PLACER_ORDER_CONFLICT"));
        String conflictOrder = String.join("\r",
                "MSH|^~\\&|EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103200||OML^O21|MSG-ERR-DUP|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F",
                "ORC|NW|PLC-CONFLICT-1",
                "OBR|1|PLC-CONFLICT-1||NGS-WES^Whole Exome"
        ) + "\r";
        assertAck(sendMllpMessage(conflictOrder), "AE", "MSG-ERR-DUP");
        assertThat(processedMessageCache.isAlreadyProcessed("MSG-ERR-DUP")).isFalse();

        // 4. Unsupported message type (ORU^R01) -> AR
        STUB_BEHAVIOR.set(StubBehavior.normal());
        String unsupportedOru = String.join("\r",
                "MSH|^~\\&|LAB|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103300||ORU^R01|MSG-UNSUP-1|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F"
        ) + "\r";
        assertAck(sendMllpMessage(unsupportedOru), "AR", "MSG-UNSUP-1");

        // 5. Completely unparseable payload -> AR
        String unparseableAck = sendMllpMessage("TOTALLY_UNPARSEABLE_PAYLOAD_WITH_PID|SECRET_PHI\r");
        assertAck(unparseableAck, "AR", "UNKNOWN");

        // 6. Downstream core-service outage (HTTP 503) -> AR, NOT cached, NO crash on recordHl7MessageLog,
        //    and succeeds with AA once core-service recovers!
        RECORDED_CALLS.clear();
        STUB_BEHAVIOR.set(StubBehavior.http503Outage());
        String outageMsg = String.join("\r",
                "MSH|^~\\&|HIS|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103500||ADT^A04|MSG-OUTAGE-1|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F"
        ) + "\r";
        assertAck(sendMllpMessage(outageMsg), "AR", "MSG-OUTAGE-1");
        assertThat(processedMessageCache.isAlreadyProcessed("MSG-OUTAGE-1")).isFalse();
        assertThat(RECORDED_CALLS.stream().noneMatch(c -> c.query().contains("recordHl7MessageLog"))).isTrue();

        // Core-service recovers -> retry with same MSH-10 now succeeds with AA!
        STUB_BEHAVIOR.set(StubBehavior.normal());
        assertAck(sendMllpMessage(outageMsg), "AA", "MSG-OUTAGE-1");
        assertThat(processedMessageCache.isAlreadyProcessed("MSG-OUTAGE-1")).isTrue();

        // 7. Downstream core-service read timeout -> AR cleanly
        STUB_BEHAVIOR.set(StubBehavior.slowTimeout(750));
        String timeoutMsg = String.join("\r",
                "MSH|^~\\&|HIS|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103600||ADT^A04|MSG-TIMEOUT-1|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F"
        ) + "\r";
        assertAck(sendMllpMessage(timeoutMsg), "AR", "MSG-TIMEOUT-1");
        assertThat(processedMessageCache.isAlreadyProcessed("MSG-TIMEOUT-1")).isFalse();

        // 8. GraphQL HTTP 200 with INTERNAL_ERROR (no domain code, e.g. DB down in core-service) -> AR (not AE!)
        RECORDED_CALLS.clear();
        STUB_BEHAVIOR.set(StubBehavior.withInternalGraphQlError());
        String internalErrMsg = String.join("\r",
                "MSH|^~\\&|HIS|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103700||ADT^A04|MSG-INTERNAL-ERR-1|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F"
        ) + "\r";
        assertAck(sendMllpMessage(internalErrMsg), "AR", "MSG-INTERNAL-ERR-1");
        assertThat(processedMessageCache.isAlreadyProcessed("MSG-INTERNAL-ERR-1")).isFalse();
        assertThat(RECORDED_CALLS.stream().noneMatch(c -> c.query().contains("recordHl7MessageLog"))).isTrue();

        // 9. Multi-ORC OML^O21 -> rejected with AE (never silently drops second order)
        STUB_BEHAVIOR.set(StubBehavior.normal());
        String multiOrcMsg = String.join("\r",
                "MSH|^~\\&|EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103800||OML^O21|MSG-MULTI-ORC-1|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F",
                "ORC|NW|PLC-M1",
                "OBR|1|PLC-M1||NGS-1^Panel 1",
                "ORC|NW|PLC-M2",
                "OBR|2|PLC-M2||NGS-2^Panel 2"
        ) + "\r";
        assertAck(sendMllpMessage(multiOrcMsg), "AE", "MSG-MULTI-ORC-1");

        // 10. Wrong-patient or completed-order cancel returning ORDER_CONFLICT -> AE
        STUB_BEHAVIOR.set(StubBehavior.domainErrorOnUpdateStatus("ORDER_CONFLICT"));
        String badCancelMsg = String.join("\r",
                "MSH|^~\\&|EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221103900||OML^O21|MSG-BAD-CANCEL-1|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F",
                "ORC|CA|PLC-COMPLETED-99"
        ) + "\r";
        assertAck(sendMllpMessage(badCancelMsg), "AE", "MSG-BAD-CANCEL-1");

        // 11. Unsafe MSH-10 characters are rejected with AE and replaced with UNKNOWN in MSA-2
        STUB_BEHAVIOR.set(StubBehavior.normal());
        String unsafeMsh10Msg = String.join("\r",
                "MSH|^~\\&|HIS|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221104000||ADT^A04|BAD MSH10 SecretPhiToken|P|2.5.1",
                "PID|1||MRN-303^^^GENOMICS_HOSP^MR||DoePhiName^JanePhiName||19900515|F"
        ) + "\r";
        String unsafeAck = sendMllpMessage(unsafeMsh10Msg);
        assertAck(unsafeAck, "AE", "UNKNOWN");
        assertThat(unsafeAck).doesNotContain("SecretPhiToken");

        assertNoPhiLeaked(
                output.getAll(),
                List.of("DoePhiName", "JanePhiName", "MRN-303", "SECRET_PHI", "SecretPhiToken", "PID|")
        );
    }

    @Test
    void readinessEndpointIncludesMllpListenerHealthOnHttpPort() {
        ResponseEntity<String> readiness = restTemplate.getForEntity(
                "http://127.0.0.1:" + managementPort + "/actuator/health/readiness",
                String.class
        );
        assertThat(readiness.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(readiness.getBody()).contains("\"status\":\"UP\"");
        assertThat(mllpHealthIndicator.health().getStatus().getCode()).isEqualTo("UP");
        assertThat(mllpHealthIndicator.health().getDetails())
                .containsEntry("port", mllpServerLifecycle.getListeningPort());
    }

    private String sendMllpMessage(String hl7Payload) throws IOException {
        int port = mllpServerLifecycle.getListeningPort();
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(5000);
            OutputStream out = socket.getOutputStream();
            out.write(MLLP_START_BLOCK);
            out.write(hl7Payload.getBytes(StandardCharsets.UTF_8));
            out.write(MLLP_END_BLOCK);
            out.write(MLLP_CARRIAGE_RETURN);
            out.flush();

            InputStream in = socket.getInputStream();
            int firstByte = in.read();
            assertThat(firstByte)
                    .as("MLLP response must start with VT (0x0B)")
                    .isEqualTo(MLLP_START_BLOCK);

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            int b;
            while ((b = in.read()) != -1) {
                if (b == MLLP_END_BLOCK) {
                    int trailingCr = in.read();
                    assertThat(trailingCr)
                            .as("MLLP FS (0x1C) must be followed by CR (0x0D)")
                            .isEqualTo(MLLP_CARRIAGE_RETURN);
                    break;
                }
                buffer.write(b);
            }
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }

    private static void assertAck(String rawAck, String expectedAckCode, String expectedControlId) {
        assertThat(rawAck).startsWith("MSH|^~\\&|");
        assertThat(rawAck).contains("\rMSA|" + expectedAckCode + "|" + expectedControlId);
    }

    private static void assertNoPhiLeaked(String appLogs, List<String> forbiddenTokens) {
        for (String token : forbiddenTokens) {
            assertThat(appLogs)
                    .as("Application logs must never contain PHI token: " + token)
                    .doesNotContain(token);
        }
        for (RecordedGraphQlCall call : RECORDED_CALLS) {
            if (call.query().contains("recordHl7MessageLog")) {
                String serializedVars = call.variables().toString();
                for (String token : forbiddenTokens) {
                    assertThat(serializedVars)
                            .as("hl7_message_logs payload must never contain PHI token: " + token)
                            .doesNotContain(token);
                }
            }
        }
    }

    private static synchronized void ensureStubServerStarted() throws IOException {
        if (graphqlStubServer != null) {
            return;
        }
        graphqlStubServer = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger idCounter = new AtomicInteger(1);
        graphqlStubServer.createContext("/graphql", (HttpExchange exchange) -> {
            byte[] reqBytes = exchange.getRequestBody().readAllBytes();
            Map<String, Object> body = MAPPER.readValue(reqBytes, new TypeReference<>() {});
            String query = body.get("query").toString();
            @SuppressWarnings("unchecked")
            Map<String, Object> variables = (Map<String, Object>) body.getOrDefault("variables", Map.of());
            RECORDED_CALLS.add(new RecordedGraphQlCall(query, variables));

            StubBehavior behavior = STUB_BEHAVIOR.get();
            if (behavior.delayMillis() > 0) {
                try {
                    Thread.sleep(behavior.delayMillis());
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                }
            }

            if (behavior.httpStatus() != 200) {
                byte[] err = "{\"error\":\"unavailable\"}".getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(behavior.httpStatus(), err.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(err);
                }
                return;
            }

            String responseJson;
            if (behavior.internalGraphQlError()) {
                responseJson = """
                        {
                          "data": null,
                          "errors": [
                            {
                              "message": "Database connection pool exhausted",
                              "extensions": { "classification": "INTERNAL_ERROR" }
                            }
                          ]
                        }
                        """;
            } else if (behavior.createOrderErrorCode() != null && query.contains("createGeneticTestOrder")) {
                responseJson = """
                        {
                          "data": null,
                          "errors": [
                            {
                              "message": "Conflict in core-service",
                              "extensions": { "code": "%s" }
                            }
                          ]
                        }
                        """.formatted(behavior.createOrderErrorCode());
            } else if (behavior.updateStatusErrorCode() != null && query.contains("updateOrderStatus")) {
                responseJson = """
                        {
                          "data": null,
                          "errors": [
                            {
                              "message": "Order status conflict in core-service",
                              "extensions": { "code": "%s" }
                            }
                          ]
                        }
                        """.formatted(behavior.updateStatusErrorCode());
            } else {
                String generatedId = new UUID(0L, idCounter.getAndIncrement()).toString();
                String rootField = resolveRootField(query);
                responseJson = """
                        {
                          "data": {
                            "%s": {
                              "id": "%s",
                              "status": "ORDERED"
                            }
                          }
                        }
                        """.formatted(rootField, generatedId);
            }

            byte[] respBytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, respBytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(respBytes);
            }
        });
        graphqlStubServer.setExecutor(Executors.newCachedThreadPool());
        graphqlStubServer.start();
    }

    private static String resolveRootField(String query) {
        if (query.contains("upsertPatient")) return "upsertPatient";
        if (query.contains("createGeneticTestOrder")) return "createGeneticTestOrder";
        if (query.contains("updateOrderStatus")) return "updateOrderStatus";
        if (query.contains("recordHl7MessageLog")) return "recordHl7MessageLog";
        return "unknown";
    }

    private record RecordedGraphQlCall(String query, Map<String, Object> variables) {
    }

    private record StubBehavior(
            int httpStatus,
            String createOrderErrorCode,
            String updateStatusErrorCode,
            boolean internalGraphQlError,
            long delayMillis
    ) {
        static StubBehavior normal() {
            return new StubBehavior(200, null, null, false, 0);
        }

        static StubBehavior domainErrorOnCreateOrder(String code) {
            return new StubBehavior(200, code, null, false, 0);
        }

        static StubBehavior domainErrorOnUpdateStatus(String code) {
            return new StubBehavior(200, null, code, false, 0);
        }

        static StubBehavior withInternalGraphQlError() {
            return new StubBehavior(200, null, null, true, 0);
        }

        static StubBehavior http503Outage() {
            return new StubBehavior(503, null, null, false, 0);
        }

        static StubBehavior slowTimeout(long delayMillis) {
            return new StubBehavior(200, null, null, false, delayMillis);
        }
    }
}
