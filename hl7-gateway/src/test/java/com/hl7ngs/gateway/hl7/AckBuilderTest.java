package com.hl7ngs.gateway.hl7;

import static org.assertj.core.api.Assertions.assertThat;

import ca.uhn.hl7v2.AcknowledgmentCode;
import ca.uhn.hl7v2.DefaultHapiContext;
import ca.uhn.hl7v2.model.v251.message.ACK;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class AckBuilderTest {

    @Test
    void stripsUnsafeOrShiftedPhiTokensFromOutboundAckHeaderAndMsa2() throws Exception {
        AckBuilder builder = new AckBuilder(Clock.fixed(Instant.parse("2026-12-22T15:00:00Z"), ZoneOffset.UTC));

        ParsedMshHeader taintedHeader = new ParsedMshHeader(
                "BAD APP WITH SPACES",
                "PID|SECRET_FACILITY",
                "REC$UNSAFE",
                "FAC/UNSAFE",
                "ADT",
                "A04",
                "SHIFTED_PID_SECRET^NAME",
                "P$BAD",
                "2.5.1"
        );

        ACK ack = builder.buildAck(taintedHeader, AcknowledgmentCode.AE, "Missing or invalid MSH-10 message control ID");
        try (DefaultHapiContext ctx = new DefaultHapiContext()) {
            String encoded = ctx.getPipeParser().encode(ack);
            assertThat(encoded)
                    .contains("MSH|^~\\&|HL7_GATEWAY|NGS_CORE|||20261222150000||ACK^A04^ACK|")
                    .contains("\rMSA|AE|UNKNOWN|Missing or invalid MSH-10 message control ID")
                    .doesNotContain("SECRET_FACILITY")
                    .doesNotContain("SHIFTED_PID_SECRET")
                    .doesNotContain("BAD APP");
        }
    }
}
