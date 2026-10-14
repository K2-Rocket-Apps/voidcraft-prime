package dev.voidcraft.bootstrap.seat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.voidcraft.adapter.fabric.seat.SeatIds;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0125 D2: Valkyrien Skies keeps an entity in the shipyard only when told to. Its default handler moves an unknown
 * entity out of the shipyard into the world, and the seat a pilot rides would leave the ship's frame with it, so the
 * camera and the rider's transform would no longer be the ship's. The pairing is data, read by the entity's registry
 * name, not a class name: this pins the file, its handler, and that its name is the seat entity's own.
 */
class VsSeatEntityHandlerPinTest {

    @Test
    @DisplayName("the seat entity is paired with Valkyrien Skies' shipyard handler, under its own registry name")
    void seatStaysInTheShipyard() throws IOException {
        String path = "/data/" + SeatIds.SEAT_ENTITY.getNamespace() + "/vs_entities/" + SeatIds.SEAT_ENTITY.getPath()
                + ".json";
        try (InputStream stream = VsSeatEntityHandlerPinTest.class.getResourceAsStream(path)) {
            assertNotNull(stream, path + " is on the mod's classpath; renaming the entity without it moves seats "
                    + "out of the shipyard");
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                JsonObject pairing = JsonParser.parseReader(reader).getAsJsonObject();
                assertEquals("valkyrienskies:shipyard", pairing.get("handler").getAsString());
            }
        }
    }
}
