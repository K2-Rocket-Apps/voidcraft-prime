package dev.voidcraft.model.assembly;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Bounded transport encoding for server-produced assembly summaries. */
public final class AssemblySummaryCodec {
    private AssemblySummaryCodec() {}

    public static byte[] encode(AssemblySummary s) {
        try {
            var bytes = new ByteArrayOutputStream();
            var out = new DataOutputStream(bytes);
            out.writeUTF(s.name());
            out.writeInt(s.blocks());
            out.writeInt(s.width());
            out.writeInt(s.height());
            out.writeInt(s.length());
            out.writeBoolean(s.helm());
            out.writeBoolean(s.engines());
            out.writeBoolean(s.power());
            out.writeBoolean(s.lifeSupport());
            out.writeBoolean(s.assemblyAllowed());
            out.writeBoolean(s.flightReady());
            out.writeByte(s.warnings().size());
            for (String warning : s.warnings()) {
                out.writeUTF(warning);
            }
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalArgumentException("Cannot encode assembly summary", e);
        }
    }

    public static AssemblySummary decode(byte[] bytes) {
        if (bytes.length > 16_384) {
            throw new IllegalArgumentException("Assembly summary is too large");
        }
        try {
            var in = new DataInputStream(new ByteArrayInputStream(bytes));
            String name = in.readUTF();
            int blocks = in.readInt();
            int width = in.readInt();
            int height = in.readInt();
            int length = in.readInt();
            boolean helm = in.readBoolean();
            boolean engines = in.readBoolean();
            boolean power = in.readBoolean();
            boolean life = in.readBoolean();
            boolean assembly = in.readBoolean();
            boolean flight = in.readBoolean();
            int count = in.readUnsignedByte();
            if (count > 16) {
                throw new IllegalArgumentException("Too many warnings");
            }
            List<String> warnings = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                warnings.add(in.readUTF());
            }
            if (in.available() != 0) {
                throw new IllegalArgumentException("Trailing assembly data");
            }
            return new AssemblySummary(name, blocks, width, height, length, helm, engines, power, life,
                    assembly, flight, warnings);
        } catch (IOException e) {
            throw new IllegalArgumentException("Invalid assembly summary", e);
        }
    }
}
