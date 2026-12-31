package dev.voidcraft.model.hull;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/** One section of a network snapshot. */
public final class SectionCodec {

    private SectionCodec() {
    }

    public static void write(DataOutput out, FrozenSection section) throws IOException {
    }

    public static FrozenSection read(DataInput in) throws IOException {
        return null;
    }
}
