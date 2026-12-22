package com.hl7ngs.gateway.hl7;

import java.util.regex.Pattern;

public record ParsedMshHeader(
        String sendingApplication,
        String sendingFacility,
        String receivingApplication,
        String receivingFacility,
        String messageCode,
        String triggerEvent,
        String messageControlId,
        String processingId,
        String versionId
) {

    private static final Pattern SAFE_TYPE_TOKEN = Pattern.compile("^[A-Z0-9]{1,8}$");

    public String safeMessageType() {
        String code = (messageCode != null && SAFE_TYPE_TOKEN.matcher(messageCode).matches())
                ? messageCode
                : null;
        String trigger = (triggerEvent != null && SAFE_TYPE_TOKEN.matcher(triggerEvent).matches())
                ? triggerEvent
                : null;
        if (code != null && trigger != null) {
            return code + "^" + trigger;
        }
        if (code != null) {
            return code;
        }
        return "UNKNOWN";
    }

    /**
     * Safely extracts non-PHI MSH envelope fields from a raw message whose body failed HAPI parsing,
     * so an AR ACK can still address the sender and echo MSH-10 in MSA-2.
     */
    public static ParsedMshHeader tryExtractFromRaw(String rawMessage) {
        if (rawMessage == null || rawMessage.length() < 8 || !rawMessage.startsWith("MSH")) {
            return fallback();
        }
        char fieldSep = rawMessage.charAt(3);
        int lineEnd = findFirstLineEnd(rawMessage);
        String mshLine = rawMessage.substring(0, lineEnd);
        String[] tokens = mshLine.split(Pattern.quote(String.valueOf(fieldSep)), -1);
        if (tokens.length < 9) {
            return fallback();
        }

        char compSep = tokens[1].isEmpty() ? '^' : tokens[1].charAt(0);
        String sendApp = firstComponent(tokens, 2, compSep);
        String sendFac = firstComponent(tokens, 3, compSep);
        String recApp = firstComponent(tokens, 4, compSep);
        String recFac = firstComponent(tokens, 5, compSep);

        String msgCode = null;
        String trigger = null;
        if (tokens.length > 8 && !tokens[8].isBlank()) {
            String[] msgTypeParts = tokens[8].split(Pattern.quote(String.valueOf(compSep)), -1);
            msgCode = trimToNull(msgTypeParts[0]);
            if (msgTypeParts.length > 1) {
                trigger = trimToNull(msgTypeParts[1]);
            }
        }

        String controlId = tokens.length > 9 ? trimToNull(tokens[9]) : null;
        String procId = tokens.length > 10 ? firstComponent(tokens, 10, compSep) : "P";
        String version = tokens.length > 11 ? firstComponent(tokens, 11, compSep) : "2.5.1";

        return new ParsedMshHeader(
                sendApp,
                sendFac,
                recApp,
                recFac,
                msgCode,
                trigger,
                controlId,
                procId != null ? procId : "P",
                version != null ? version : "2.5.1"
        );
    }

    public static ParsedMshHeader fallback() {
        return new ParsedMshHeader(null, null, "HL7_GATEWAY", "NGS_CORE", null, null, null, "P", "2.5.1");
    }

    private static int findFirstLineEnd(String text) {
        int cr = text.indexOf('\r');
        int lf = text.indexOf('\n');
        if (cr == -1 && lf == -1) return text.length();
        if (cr == -1) return lf;
        if (lf == -1) return cr;
        return Math.min(cr, lf);
    }

    private static String firstComponent(String[] tokens, int index, char compSep) {
        if (index >= tokens.length || tokens[index].isBlank()) {
            return null;
        }
        int sepIdx = tokens[index].indexOf(compSep);
        String raw = sepIdx >= 0 ? tokens[index].substring(0, sepIdx) : tokens[index];
        return trimToNull(raw);
    }

    private static String trimToNull(String value) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
