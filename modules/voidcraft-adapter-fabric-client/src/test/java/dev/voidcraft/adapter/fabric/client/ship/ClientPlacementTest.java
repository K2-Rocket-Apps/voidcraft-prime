package dev.voidcraft.adapter.fabric.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

/** Ship levels reuse block positions. Guard the places where the level could get lost before a lookup. */
class ClientPlacementTest {

    private static final String CLIENT = "dev/voidcraft/adapter/fabric/client/";
    private static final String BLOCK = CLIENT + "ship/ClientBlock";

    private static ClassNode read(String name) throws IOException {
        try (InputStream in = ClientPlacementTest.class.getClassLoader().getResourceAsStream(CLIENT + name + ".class")) {
            ClassNode node = new ClassNode();
            new ClassReader(Objects.requireNonNull(in, name)).accept(node, ClassReader.SKIP_DEBUG);
            return node;
        }
    }

    private static boolean calls(ClassNode type, String owner, String name) {
        for (var method : type.methods) {
            for (var instruction : method.instructions) {
                if (instruction instanceof MethodInsnNode call && call.owner.equals(owner) && call.name.equals(name)) {
                    return true;
                }
            }
        }
        return false;
    }

    @Test
    void everyPlacementConsumerTakesOwnerFromTheAddress() throws IOException {
        for (String name : List.of("appearance/AppearanceOutline", "appearance/AppearanceScreen", "audio/ShipPoints",
                "audio/TransporterLoopClient", "bridge/ShipMonitorHull", "bridge/TacticalConsoleScreen",
                "bridge/TransporterProjectionRenderer", "hud/OverlayLineOfSight", "seat/holo/SeatHoloRenderer",
                "viewscreen/ViewscreenRenderer")) {
            assertTrue(calls(read(name), BLOCK, "owner"), name);
        }
        assertTrue(calls(read("ship/ClientBlock"), CLIENT + "ship/ClientShipEngine", "shipOwningPlacedBlock"));
    }

    @Test
    void raysRespectTheLevelThatWasHit() throws IOException {
        for (String name : List.of("bridge/TacticalConsoleScreen", "hud/OverlayLineOfSight",
                "appearance/AppearanceClientRegistrations$1")) {
            assertTrue(calls(read(name), BLOCK, "hit"), name);
        }
    }

    @Test
    void neitherTheSeatNorAQueuedProjectionCanForgetItsLevel() throws IOException {
        ClassNode seat = read("seat/holo/SeatHoloRenderer");
        assertEquals("L" + BLOCK + ";", seat.fields.stream().filter(field -> field.name.equals("lastChair"))
                .findFirst().orElseThrow().desc);
        ClassNode projection = read("bridge/TransporterProjectionRenderer");
        for (String map : List.of("PENDING", "MIRRORS")) {
            assertTrue(projection.fields.stream().filter(field -> field.name.equals(map)).findFirst().orElseThrow()
                    .signature.startsWith("Ljava/util/Map<L" + BLOCK + ";"), map);
        }
    }
}
