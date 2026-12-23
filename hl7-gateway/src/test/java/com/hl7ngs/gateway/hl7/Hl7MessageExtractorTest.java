package com.hl7ngs.gateway.hl7;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ca.uhn.hl7v2.DefaultHapiContext;
import ca.uhn.hl7v2.model.Message;
import ca.uhn.hl7v2.parser.GenericModelClassFactory;
import ca.uhn.hl7v2.validation.impl.ValidationContextFactory;
import com.hl7ngs.gateway.client.CoreGraphQlClient.PatientPayload;
import com.hl7ngs.gateway.hl7.Hl7MessageExtractor.ExtractedOrderCommand;
import com.hl7ngs.gateway.hl7.Hl7MessageExtractor.OrderAction;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class Hl7MessageExtractorTest {

    private DefaultHapiContext hapiContext;
    private Hl7MessageExtractor extractor;

    @BeforeEach
    void setUp() {
        hapiContext = new DefaultHapiContext();
        hapiContext.setValidationContext(ValidationContextFactory.noValidation());
        hapiContext.setModelClassFactory(new GenericModelClassFactory());
        extractor = new Hl7MessageExtractor();
    }

    @Test
    void extractsMrRepetitionFromRepeatingPid3AndParsesTimestampDob() throws Exception {
        String raw = String.join("\r",
                "MSH|^~\\&|EHR|GENOMICS_HOSP|HL7_GATEWAY|NGS_CORE|20261221120000||ADT^A04|MSG-101|P|2.3",
                "PID|1||999-00-1111^^^SSA^SS~MRN-7788^^^METRO_AUTH^MR||Rostova^Elena||19880412093000|F"
        ) + "\r";

        Message parsed = hapiContext.getPipeParser().parse(raw);
        ParsedMshHeader header = extractor.extractHeader(parsed);
        PatientPayload patient = extractor.extractPatient(parsed, header);

        assertThat(header.safeMessageType()).isEqualTo("ADT^A04");
        assertThat(header.messageControlId()).isEqualTo("MSG-101");
        assertThat(patient.mrn()).isEqualTo("MRN-7788");
        assertThat(patient.issuingAuthority()).isEqualTo("METRO_AUTH");
        assertThat(patient.givenName()).isEqualTo("Elena");
        assertThat(patient.familyName()).isEqualTo("Rostova");
        assertThat(patient.dateOfBirth()).isEqualTo(LocalDate.of(1988, 4, 12));
        assertThat(patient.sex()).isEqualTo("F");
    }

    @Test
    void extractsOmlO21WithSpmAndDg1AndOrmO01FallbackAndCancel() throws Exception {
        String omlRaw = String.join("\r",
                "MSH|^~\\&|LIS|ONCO_CLINIC|HL7_GATEWAY|NGS_CORE|20261221120500||OML^O21|MSG-201|P|2.5.1",
                "PID|1||MRN-9001^^^ONCO_CLINIC^MR||Vance^Marcus||19791103|M",
                "ORC|NW|PLC-8801|FIL-1001",
                "OBR|1|PLC-8801|FIL-1001|NGS-500^Comprehensive 500-Gene Panel^LOCAL",
                "DG1|1||C34.90^Malignant neoplasm of lung^ICD10",
                "SPM|1|||FFPE_TISSUE^FFPE Tumor Block"
        ) + "\r";

        Message omlMsg = hapiContext.getPipeParser().parse(omlRaw);
        ExtractedOrderCommand omlOrder = extractor.extractOrder(omlMsg);

        assertThat(omlOrder.action()).isEqualTo(OrderAction.CREATE);
        assertThat(omlOrder.placerOrderNumber()).isEqualTo("PLC-8801");
        assertThat(omlOrder.fillerOrderNumber()).isEqualTo("FIL-1001");
        assertThat(omlOrder.testCode()).isEqualTo("NGS-500");
        assertThat(omlOrder.testName()).isEqualTo("Comprehensive 500-Gene Panel");
        assertThat(omlOrder.specimenType()).isEqualTo("FFPE_TISSUE");
        assertThat(omlOrder.clinicalIndicationIcd10()).isEqualTo("C34.90");

        String cancelRaw = String.join("\r",
                "MSH|^~\\&|LIS|ONCO_CLINIC|HL7_GATEWAY|NGS_CORE|20261221120600||OML^O21|MSG-202|P|2.5.1",
                "PID|1||MRN-9001^^^ONCO_CLINIC^MR||Vance^Marcus||19791103|M",
                "ORC|CA|PLC-8801|FIL-1001"
        ) + "\r";

        Message cancelMsg = hapiContext.getPipeParser().parse(cancelRaw);
        ExtractedOrderCommand cancelOrder = extractor.extractOrder(cancelMsg);
        assertThat(cancelOrder.action()).isEqualTo(OrderAction.CANCEL);
        assertThat(cancelOrder.placerOrderNumber()).isEqualTo("PLC-8801");
    }

    @Test
    void doesNotLeakInvalidDobValueInValidationExceptionMessage() throws Exception {
        String badDobRaw = String.join("\r",
                "MSH|^~\\&|EHR|HOSP|HL7_GATEWAY|NGS_CORE|20261221120000||ADT^A08|MSG-103|P|2.5.1",
                "PID|1||MRN-SECRET-42^^^HOSP^MR||SecretLast^SecretFirst||19889999|F"
        ) + "\r";

        Message parsed = hapiContext.getPipeParser().parse(badDobRaw);
        ParsedMshHeader header = extractor.extractHeader(parsed);

        assertThatThrownBy(() -> extractor.extractPatient(parsed, header))
                .isInstanceOf(Hl7ValidationException.class)
                .satisfies(ex -> {
                    assertThat(ex.getMessage()).doesNotContain("19889999");
                    assertThat(ex.getMessage()).doesNotContain("SecretLast");
                    assertThat(ex.getMessage()).doesNotContain("MRN-SECRET-42");
                });
    }

    @Test
    void rejectsMultipleOrcSegmentsInSingleMessage() throws Exception {
        String multiOrcRaw = String.join("\r",
                "MSH|^~\\&|LIS|ONCO_CLINIC|HL7_GATEWAY|NGS_CORE|20261221121000||OML^O21|MSG-MULTI-1|P|2.5.1",
                "PID|1||MRN-9001^^^ONCO_CLINIC^MR||Vance^Marcus||19791103|M",
                "ORC|NW|PLC-8801",
                "OBR|1|PLC-8801||NGS-500^Comprehensive 500-Gene Panel",
                "ORC|NW|PLC-8802",
                "OBR|2|PLC-8802||NGS-RNA^RNA Fusion Panel"
        ) + "\r";

        Message parsed = hapiContext.getPipeParser().parse(multiOrcRaw);

        assertThatThrownBy(() -> extractor.extractOrder(parsed))
                .isInstanceOf(Hl7ValidationException.class)
                .hasMessageContaining("Multiple ORC segments");
    }
}
