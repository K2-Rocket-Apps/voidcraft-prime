package dev.voidcraft.adapter.vs;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Base64;
import org.valkyrienskies.core.api.VsCoreApi;

/**
 * Persisted ADR-0082 qualification, available before a reloaded ship's first physics frame. This is plain
 * attachment data, with no physics listener. Presence means the hull already qualified; zero means its
 * qualification came from the bound rather than a known occupied count. The explicit JSON key and fields
 * do not depend on class or member names in the protected jar. Existing schema-1 binary saves are migrated
 * when read; VS 2.4.11's binary attachment adapter cannot read its own base64 text after a JSON save.
 */
record VsCapitalHull(long knownBlocks) {
    static final String KEY = "voidcraft:capital_hull";
    private static final int SCHEMA = 1;
    private static final int LEGACY_BYTES = Integer.BYTES + Long.BYTES;

    VsCapitalHull {
        if (knownBlocks < 0) { throw new IllegalArgumentException("negative hull workload"); }
    }

    void restore(VsCapitalDragState state) {
        state.prepare(knownBlocks);
        state.retainQualification();
    }

    static void register(VsCoreApi api) {
        api.registerAttachment(api.newAttachmentRegistrationBuilder(VsCapitalHull.class)
                .key(KEY).useJacksonSerializer().build());
    }

    @JsonValue
    JsonNode json() {
        return JsonNodeFactory.instance.objectNode().put("schema", SCHEMA).put("knownBlocks", knownBlocks);
    }

    @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
    static VsCapitalHull fromJson(JsonNode value) throws IOException {
        if (value == null) { throw new IOException("missing capital hull marker"); }
        if (value.isTextual() || value.isBinary()) {
            byte[] bytes;
            if (value.isTextual()) {
                String text = value.textValue();
                if (text.length() != 16) { throw new IOException("invalid capital hull binary length"); }
                try {
                    bytes = Base64.getDecoder().decode(text);
                } catch (IllegalArgumentException invalid) {
                    throw new IOException("invalid capital hull base64", invalid);
                }
            } else {
                bytes = value.binaryValue();
            }
            if (bytes.length != LEGACY_BYTES) { throw new IOException("invalid capital hull binary length"); }
            ByteBuffer input = ByteBuffer.wrap(bytes);
            return checked(input.getInt(), input.getLong());
        }
        JsonNode schema = value.get("schema"), blocks = value.get("knownBlocks");
        if (!value.isObject() || value.size() != 2 || schema == null || !schema.isIntegralNumber()
                || !schema.canConvertToInt() || blocks == null || !blocks.isIntegralNumber()
                || !blocks.canConvertToLong()) {
            throw new IOException("invalid capital hull marker fields");
        }
        return checked(schema.intValue(), blocks.longValue());
    }

    private static VsCapitalHull checked(int schema, long blocks) throws IOException {
        if (schema != SCHEMA) { throw new IOException("unsupported capital hull schema " + schema); }
        if (blocks < 0) { throw new IOException("negative hull workload"); }
        return new VsCapitalHull(blocks);
    }
}
