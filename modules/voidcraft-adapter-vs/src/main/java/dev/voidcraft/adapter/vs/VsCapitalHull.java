package dev.voidcraft.adapter.vs;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;
import java.io.UncheckedIOException;
import org.valkyrienskies.core.api.VsCoreApi;
import org.valkyrienskies.core.api.attachment.BinaryAttachmentSerializer;

/**
 * Persisted ADR-0082 qualification, available before a reloaded ship's first physics frame. This is plain
 * attachment data, with no physics listener. Presence means the hull already qualified; zero means its
 * qualification came from the bound rather than a known occupied count. The stable binary key and fields
 * do not depend on class or member names in the protected jar.
 */
record VsCapitalHull(long knownBlocks) {
    static final String KEY = "voidcraft:capital_hull";
    private static final int SCHEMA = 1;

    VsCapitalHull {
        if (knownBlocks < 0) { throw new IllegalArgumentException("negative hull workload"); }
    }

    void restore(VsCapitalDragState state) {
        state.prepare(knownBlocks);
        state.retainQualification();
    }

    static void register(VsCoreApi api) {
        api.registerAttachment(api.newAttachmentRegistrationBuilder(VsCapitalHull.class)
                .key(KEY).serializer(new Serializer()).build());
    }

    static final class Serializer implements BinaryAttachmentSerializer<VsCapitalHull> {
        @Override
        public void serialize(VsCapitalHull value, DataOutput output) {
            try {
                output.writeInt(SCHEMA);
                output.writeLong(value.knownBlocks());
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        @Override
        public VsCapitalHull deserialize(DataInput input) {
            try {
                int schema = input.readInt();
                if (schema != SCHEMA) { throw new IOException("unsupported capital hull schema " + schema); }
                long blocks = input.readLong();
                if (blocks < 0) { throw new IOException("negative hull workload"); }
                return new VsCapitalHull(blocks);
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }
    }
}
