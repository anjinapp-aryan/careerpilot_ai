package ai.careerpilot.service.profile;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.List;

/**
 * Tiny, null-safe {@code List<AiEvidenceEntry> <-> JSONB string} mapping, mirroring {@link
 * JsonLists}'s convention for the plain string-list fields. Never throws — malformed or null
 * input yields an empty list / null column, matching {@link JsonLists}'s own defensive style.
 */
public final class AiEvidenceJson {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final TypeReference<List<AiEvidenceEntry>> LIST_TYPE = new TypeReference<>() {};

    private AiEvidenceJson() {}

    public static List<AiEvidenceEntry> toList(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            List<AiEvidenceEntry> raw = MAPPER.readValue(json, LIST_TYPE);
            return raw == null ? List.of() : raw;
        } catch (Exception e) {
            return List.of();
        }
    }

    public static String toJson(List<AiEvidenceEntry> entries) {
        if (entries == null || entries.isEmpty()) return null;
        try {
            return MAPPER.writeValueAsString(entries);
        } catch (Exception e) {
            return null;
        }
    }
}
