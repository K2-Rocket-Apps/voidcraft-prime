package dev.voidcraft.contract.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.collision.CollisionCue.Fracture;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #683 (E1): {@code voidcraft:collision_event} round-trips exactly and refuses what is not its own. */
class CollisionEventWireTest {

    private static CollisionEventProjection crush(int i) {
        return new CollisionEventProjection(7L + i, 3, 10 + i, CollisionCue.Kind.CRUSH,
                new ModelPoint(-28665856.5, 128.25, 12290047.5), new ModelVector(0, -1, 0),
                CollisionCue.Band.HEAVY, Optional.empty(), 3455 + i);
    }

    private static CollisionEventProjection scrape() {
        return new CollisionEventProjection(9L, 1, 2, CollisionCue.Kind.SCRAPE, new ModelPoint(4.5, 1, 2.25),
                new ModelVector(1, 0, 0), CollisionCue.Band.LIGHT, Optional.of(new ModelPoint(4.5, 1, 9.75)), 100);
    }

    @Test
    void fractureSurvivesTheWireAndCannotBeForgedOnAnUndamagedContact() {
        var sample = crush(0);
        for (var material : Fracture.values()) {
            var event = new CollisionEventProjection(1, 1, 1, sample.kind(), sample.anchor(), sample.normal(),
                    sample.band(), Optional.empty(), 1, CollisionCue.Against.GROUND, material);
            byte[] payload = CollisionEventWire.encode(List.of(event));
            assertEquals(3, payload[0]);
            assertEquals(List.of(event), CollisionEventWire.decode(payload));
            if (material != Fracture.NONE) {
                payload[2 + 24] = (byte) CollisionCue.Kind.CONTACT_CUE.ordinal();
                assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(payload));
            }
            payload[2 + 24] = (byte) sample.kind().ordinal();
            payload[payload.length - 1] = 99;
            assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(payload));
        }
    }

    @Test
    void aFullBatchOfEveryKindRoundTripsUnderItsCeiling() {
        List<CollisionEventProjection> events = new ArrayList<>();
        events.add(scrape());
        for (CollisionCue.Kind kind : CollisionCue.Kind.values()) {
            if (kind != CollisionCue.Kind.SCRAPE) {
                events.add(new CollisionEventProjection(1, 1, 1, kind, new ModelPoint(0, 0, 0),
                        new ModelVector(0, 0, 1), CollisionCue.Band.SEVERE, Optional.empty(), 0));
            }
        }
        while (events.size() < CollisionEventWire.MAX_EVENTS) {
            events.add(crush(events.size()));
        }
        byte[] bytes = CollisionEventWire.encode(events);
        assertTrue(bytes.length <= CollisionEventWire.BATCH_BYTES, bytes.length + " bytes");
        assertEquals(events, CollisionEventWire.decode(bytes));
    }

    @Test
    void aShipyardAnchorKeepsItsHalfBlock() {
        var decoded = CollisionEventWire.decode(CollisionEventWire.encode(List.of(crush(0)))).get(0);
        assertEquals(-28665856.5, decoded.anchor().x());
        assertEquals(12290047.5, decoded.anchor().z());
    }

    @Test
    void anEmptyOrOversizedBatchIsNotEncoded() {
        assertThrows(IllegalArgumentException.class, () -> CollisionEventWire.encode(List.of()));
        List<CollisionEventProjection> many = new ArrayList<>();
        for (int i = 0; i <= CollisionEventWire.MAX_EVENTS; i++) {
            many.add(crush(i));
        }
        assertThrows(IllegalArgumentException.class, () -> CollisionEventWire.encode(many));
    }

    @Test
    void aWrongVersionBadOrdinalNonUnitNormalOrBadLengthIsRefused() {
        byte[] good = CollisionEventWire.encode(List.of(crush(0)));
        byte[] version = good.clone();
        version[0] = (byte) (CollisionEventWire.VERSION + 1);
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(version));
        byte[] count = good.clone();
        count[1] = (byte) (CollisionEventWire.MAX_EVENTS + 1);
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(count));
        byte[] kind = good.clone();
        kind[2 + 24] = 99;
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(kind));
        byte[] normal = good.clone();
        // The normal's y float, -1.0f (0xbf800000), becomes -2.0f (0xc0000000): not unit length.
        normal[2 + 24 + 1 + 24 + 4] = (byte) 0xc0;
        normal[2 + 24 + 1 + 24 + 5] = 0;
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(normal));
        byte[] nan = good.clone();
        // The anchor's x double becomes 0x7ff8... : NaN.
        nan[2 + 24 + 1] = 0x7f;
        nan[2 + 24 + 2] = (byte) 0xf8;
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(nan));
        byte[] track = good.clone();
        track[2 + 24 + 1 + 24 + 12 + 1] = 1;
        assertThrows(MalformedCollisionEventPayloadException.class, () -> CollisionEventWire.decode(track));
        assertThrows(MalformedCollisionEventPayloadException.class,
                () -> CollisionEventWire.decode(Arrays.copyOf(good, good.length - 1)));
        assertThrows(MalformedCollisionEventPayloadException.class,
                () -> CollisionEventWire.decode(Arrays.copyOf(good, good.length + 1)));
        assertThrows(MalformedCollisionEventPayloadException.class,
                () -> CollisionEventWire.decode(new byte[CollisionEventWire.BATCH_BYTES + 1]));
        assertEquals(List.of(crush(0)), CollisionEventWire.decode(good));
    }
}
