package dev.voidcraft.adapter.vs.serialization;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.JsonSerializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializerProvider;
import com.fasterxml.jackson.databind.module.SimpleModule;
import java.io.IOException;
import java.util.Arrays;
import org.valkyrienskies.core.api.ships.properties.IShipActiveChunksSet;

/** Issue #494: identical chunk membership must produce identical create and delta baselines. */
public final class VsActiveChunksSerialization {

    private VsActiveChunksSerialization() {
    }

    /** Register before a mapper has serialized a ship, while VS constructs its mappers. */
    public static void register(ObjectMapper mapper) {
        SimpleModule module = new SimpleModule("voidcraft-active-chunks");
        module.addSerializer(IShipActiveChunksSet.class, new CanonicalSerializer());
        mapper.registerModule(module);
    }

    private static final class CanonicalSerializer extends JsonSerializer<Object> {
        @Override
        public void serialize(Object value, JsonGenerator generator, SerializerProvider provider) throws IOException {
            IShipActiveChunksSet chunks = (IShipActiveChunksSet) value;
            long[] packed = new long[chunks.getSize()];
            int[] cursor = {0};
            chunks.forEach((x, z) -> packed[cursor[0]++] = IShipActiveChunksSet.Companion.chunkPosToLong(x, z));
            Arrays.sort(packed);
            generator.writeStartObject();
            generator.writeArrayFieldStart("chunkClaimSet");
            for (long column : packed) {
                generator.writeNumber(column);
            }
            generator.writeEndArray();
            generator.writeEndObject();
        }
    }
}
