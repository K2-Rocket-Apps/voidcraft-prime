package dev.voidcraft.adapter.fabric.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.internal.UnsafeAllocator;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Objects;
import net.minecraft.SharedConstants;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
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
    void anIdenticalCellOnAnotherHullNeverTakesAQueuedHit() throws Exception {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        // Identity tokens only. Never read a chunk or start a connection in this test.
        ClientLevel world = UnsafeAllocator.INSTANCE.newInstance(ClientLevel.class);
        ClientLevel one = UnsafeAllocator.INSTANCE.newInstance(ClientLevel.class);
        ClientLevel two = UnsafeAllocator.INSTANCE.newInstance(ClientLevel.class);
        BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos(10, 20, 30);
        ClientBlock first = new ClientBlock(one, cursor);
        ClientBlock second = new ClientBlock(two, cursor);
        BlockHitResult aboard = new ShipHitResult(first, new Vec3(10, 20, 30), Direction.UP, true);
        BlockHitResult vanilla = new BlockHitResult(Vec3.ZERO, Direction.UP, cursor.immutable(), false);
        cursor.move(Direction.EAST);
        BlockHitResult adjacent = aboard.withDirection(Direction.DOWN).withPosition(cursor);
        cursor.move(Direction.EAST);
        assertEquals(new BlockPos(10, 20, 30), first.pos());
        assertEquals(2, java.util.Set.of(first, second).size());
        assertEquals(first, ClientBlock.hit(world, aboard));
        assertEquals(new ClientBlock(one, new BlockPos(11, 20, 30)), ClientBlock.hit(world, adjacent));
        assertEquals(new ClientBlock(world, first.pos()), ClientBlock.hit(world, vanilla));
        assertEquals(Direction.DOWN, adjacent.getDirection());
        assertTrue(adjacent.isInside());
    }

    @Test
    void theSeatStyleAndCameraReadTheSameAddressAsTheHologram() throws IOException {
        for (String name : List.of("seat/FighterFlightInput", "seat/SeatChaseView", "seat/holo/SeatHoloRenderer")) {
            assertTrue(calls(read(name), CLIENT + "seat/SeatClientState", "placedChair"), name);
        }
    }

    @Test
    void cellsOnDifferentShipsCanShareAHostAndCoordinates() throws IOException {
        ClassNode monitors = read("bridge/ShipMonitorHull");
        assertTrue(monitors.fields.stream().filter(field -> field.name.equals("MONITOR_OWNERS")).findFirst()
                .orElseThrow().signature.startsWith("Ljava/util/Map<L" + BLOCK + ";"));
        ClassNode audio = read("audio/ShipSoundscapeClient");
        assertTrue(audio.fields.stream().filter(field -> field.name.equals("MACHINES")).findFirst()
                .orElseThrow().signature.contains("<L" + BLOCK + ";"));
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
