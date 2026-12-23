package com.hl7ngs.gateway.hl7;

import ca.uhn.hl7v2.HL7Exception;
import ca.uhn.hl7v2.model.Group;
import ca.uhn.hl7v2.model.Message;
import ca.uhn.hl7v2.model.Segment;
import ca.uhn.hl7v2.model.Structure;
import ca.uhn.hl7v2.model.Type;
import ca.uhn.hl7v2.util.Terser;
import com.hl7ngs.gateway.client.CoreGraphQlClient.PatientPayload;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.UUID;
import com.hl7ngs.gateway.client.CoreGraphQlClient.CreateOrderPayload;
import org.springframework.stereotype.Component;

@Component
public class Hl7MessageExtractor {

    private static final DateTimeFormatter HL7_DATE_FORMAT = DateTimeFormatter.BASIC_ISO_DATE;

    public enum OrderAction {
        CREATE,
        CANCEL
    }

    public record ExtractedOrderCommand(
            OrderAction action,
            String placerOrderNumber,
            String fillerOrderNumber,
            String testCode,
            String testName,
            String specimenType,
            String clinicalIndicationIcd10
    ) {
        public CreateOrderPayload toCreatePayload(UUID patientId) {
            return new CreateOrderPayload(
                    patientId,
                    placerOrderNumber,
                    fillerOrderNumber,
                    testCode,
                    testName,
                    specimenType,
                    clinicalIndicationIcd10
            );
        }
    }

    public ParsedMshHeader extractHeader(Message message) {
        Segment msh = findFirstSegment(message, "MSH");
        if (msh == null) {
            throw new UnsupportedHl7MessageException("Missing required MSH header segment");
        }
        return new ParsedMshHeader(
                read(msh, 3, 0, 1, 1),
                read(msh, 4, 0, 1, 1),
                read(msh, 5, 0, 1, 1),
                read(msh, 6, 0, 1, 1),
                read(msh, 9, 0, 1, 1),
                read(msh, 9, 0, 2, 1),
                read(msh, 10, 0, 1, 1),
                defaultIfNull(read(msh, 11, 0, 1, 1), "P"),
                defaultIfNull(read(msh, 12, 0, 1, 1), "2.5.1")
        );
    }

    public PatientPayload extractPatient(Message message, ParsedMshHeader header) {
        Segment pid = findFirstSegment(message, "PID");
        if (pid == null) {
            throw new Hl7ValidationException("Missing required PID segment");
        }

        int chosenRep = chooseMrnRepetition(pid);
        String mrn = read(pid, 3, chosenRep, 1, 1);
        if (mrn == null) {
            throw new Hl7ValidationException("Missing required patient MRN in PID-3.1");
        }

        String issuingAuthority = read(pid, 3, chosenRep, 4, 1);
        if (issuingAuthority == null) {
            issuingAuthority = read(pid, 3, chosenRep, 4, 2);
        }
        if (issuingAuthority == null) {
            issuingAuthority = header.sendingFacility();
        }
        if (issuingAuthority == null) {
            throw new Hl7ValidationException("Missing required issuing authority in PID-3.4 or MSH-4");
        }

        String familyName = read(pid, 5, 0, 1, 1);
        String givenName = read(pid, 5, 0, 2, 1);
        if (familyName == null || givenName == null) {
            throw new Hl7ValidationException("Missing required patient family or given name in PID-5");
        }

        LocalDate dob = parseOptionalDob(read(pid, 7, 0, 1, 1));
        String sex = read(pid, 8, 0, 1, 1);

        return new PatientPayload(mrn, issuingAuthority, givenName, familyName, dob, sex);
    }

    public ExtractedOrderCommand extractOrder(Message message) {
        int orcCount = countSegments(message, "ORC");
        if (orcCount == 0) {
            throw new Hl7ValidationException("Missing required ORC segment");
        }
        if (orcCount > 1) {
            throw new Hl7ValidationException("Multiple ORC segments in a single HL7 message are not supported");
        }
        int obrCount = countSegments(message, "OBR");
        if (obrCount > 1) {
            throw new Hl7ValidationException("Multiple OBR segments in a single HL7 message are not supported");
        }

        Segment orc = findFirstSegment(message, "ORC");
        Segment obr = findFirstSegment(message, "OBR");

        String orderControl = read(orc, 1, 0, 1, 1);
        if (orderControl == null) {
            throw new Hl7ValidationException("Missing required order control code in ORC-1");
        }

        OrderAction action = switch (orderControl) {
            case "NW" -> OrderAction.CREATE;
            case "CA" -> OrderAction.CANCEL;
            default -> throw new Hl7ValidationException("Unsupported ORC-1 order control code");
        };

        String placerOrderNumber = firstNonNull(
                read(orc, 2, 0, 1, 1),
                obr != null ? read(obr, 2, 0, 1, 1) : null
        );
        if (placerOrderNumber == null) {
            throw new Hl7ValidationException("Missing required placer order number in ORC-2 or OBR-2");
        }

        String fillerOrderNumber = firstNonNull(
                read(orc, 3, 0, 1, 1),
                obr != null ? read(obr, 3, 0, 1, 1) : null
        );

        if (action == OrderAction.CANCEL) {
            return new ExtractedOrderCommand(
                    OrderAction.CANCEL,
                    placerOrderNumber,
                    fillerOrderNumber,
                    null,
                    null,
                    null,
                    null
            );
        }

        if (obr == null) {
            throw new Hl7ValidationException("Missing required OBR segment for new genetic test order");
        }

        String testCode = read(obr, 4, 0, 1, 1);
        if (testCode == null) {
            throw new Hl7ValidationException("Missing required genetic test code in OBR-4.1");
        }

        String testName = read(obr, 4, 0, 2, 1);
        if (testName == null) {
            throw new Hl7ValidationException("Missing required genetic test name in OBR-4.2");
        }

        Segment spm = findFirstSegment(message, "SPM");
        String specimenType = firstNonNull(
                spm != null ? read(spm, 4, 0, 1, 1) : null,
                read(obr, 15, 0, 1, 1)
        );

        Segment dg1 = findFirstSegment(message, "DG1");
        String icd10 = dg1 != null ? read(dg1, 3, 0, 1, 1) : null;

        return new ExtractedOrderCommand(
                OrderAction.CREATE,
                placerOrderNumber,
                fillerOrderNumber,
                testCode,
                testName,
                specimenType,
                icd10
        );
    }

    private static int chooseMrnRepetition(Segment pid) {
        try {
            Type[] reps = pid.getField(3);
            if (reps == null || reps.length <= 1) {
                return 0;
            }
            for (int i = 0; i < reps.length; i++) {
                String id = read(pid, 3, i, 1, 1);
                String typeCode = read(pid, 3, i, 5, 1);
                if (id != null && "MR".equalsIgnoreCase(typeCode)) {
                    return i;
                }
            }
            for (int i = 0; i < reps.length; i++) {
                if (read(pid, 3, i, 1, 1) != null) {
                    return i;
                }
            }
            return 0;
        } catch (HL7Exception ex) {
            return 0;
        }
    }

    private static LocalDate parseOptionalDob(String rawDob) {
        if (rawDob == null) {
            return null;
        }
        if (rawDob.length() < 8) {
            throw new Hl7ValidationException("Invalid PID-7 date of birth format; expected YYYYMMDD");
        }
        String yyyymmdd = rawDob.substring(0, 8);
        try {
            return LocalDate.parse(yyyymmdd, HL7_DATE_FORMAT);
        } catch (DateTimeParseException ex) {
            throw new Hl7ValidationException("Invalid PID-7 date of birth format; expected YYYYMMDD");
        }
    }

    private static int countSegments(Group group, String targetName) {
        int count = 0;
        try {
            for (String name : group.getNames()) {
                for (Structure structure : group.getAll(name)) {
                    if (targetName.equals(structure.getName()) && structure instanceof Segment) {
                        count++;
                    } else if (structure instanceof Group nested) {
                        count += countSegments(nested, targetName);
                    }
                }
            }
        } catch (HL7Exception ignored) {
            // Return count collected so far
        }
        return count;
    }

    private static Segment findFirstSegment(Group group, String targetName) {
        try {
            for (String name : group.getNames()) {
                for (Structure structure : group.getAll(name)) {
                    if (targetName.equals(structure.getName()) && structure instanceof Segment segment) {
                        return segment;
                    }
                    if (structure instanceof Group nested) {
                        Segment found = findFirstSegment(nested, targetName);
                        if (found != null) {
                            return found;
                        }
                    }
                }
            }
            return null;
        } catch (HL7Exception ex) {
            return null;
        }
    }

    private static String read(Segment segment, int field, int rep, int comp, int subcomp) {
        try {
            String value = Terser.get(segment, field, rep, comp, subcomp);
            if (value == null) {
                return null;
            }
            String trimmed = value.trim();
            return trimmed.isEmpty() ? null : trimmed;
        } catch (HL7Exception ex) {
            return null;
        }
    }

    private static String firstNonNull(String first, String second) {
        return first != null ? first : second;
    }

    private static String defaultIfNull(String value, String fallback) {
        return value != null ? value : fallback;
    }
}
