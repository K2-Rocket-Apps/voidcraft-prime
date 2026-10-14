package dev.voidcraft.contract.systems;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldRegion;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.Test;

/**
 * ADR-0127 Amendment 3's crew status: a reduction of the Captain's systems projection that keeps the own-ship glass's
 * summary and drops everything that places something on the hull, and its strict codec.
 */
class CrewStatusTest {

    private final CrewStatusCodec codec = new CrewStatusCodec();

    @Test
    void theReductionKeepsTheSummary() {
        ShipSystemsProjection systems = ShipSystemsFixtures.frigate();
        CrewStatusProjection status = CrewStatusProjection.of(systems);
        assertEquals(6, status.faces().size());
        for (SystemsShieldFace face : systems.shields()) {
            CrewStatusProjection.Face reduced = status.faces().get(face.region().ordinal());
            assertEquals(face.chargePermille(), reduced.chargePermille(), face.region().name());
            assertEquals(face.enabled(), reduced.enabled());
            assertEquals(face.collapsed(), reduced.collapsed());
            assertEquals(face.emitters() > 0, reduced.fitted());
        }
        assertEquals(systems.power().available(), status.power().isPresent());
        status.power().ifPresent(power -> {
            assertEquals(systems.power().servedWatts(), power.servedWatts());
            assertEquals(systems.power().demandWatts(), power.demandWatts());
        });
        assertEquals(systems.reactors().size() + systems.omittedReactors(), status.reactors());
        assertEquals(systems.destroyedBlocks(), status.destroyedBlocks());
        assertEquals(systems.damagedBlocks(), status.damagedBlocks());
        assertEquals(systems.breaches().size() + systems.omittedBreaches(), status.breaches());
    }

    @Test
    void nothingThatPlacesAnythingOnTheHullCrosses() {
        // The record's own components are the whole of what can cross: a new field is a disclosure decision, and fails
        // here first. None is a cell, a list of rows or a type id.
        Set<String> fields = new TreeSet<>();
        for (var component : CrewStatusProjection.class.getRecordComponents()) {
            fields.add(component.getName());
        }
        assertEquals(new TreeSet<>(List.of("faces", "power", "reactorsRunning", "reactors", "hottestReactorPermille",
                "destroyedBlocks", "damagedBlocks", "breaches")), fields);
        Set<String> faceFields = new TreeSet<>();
        for (var component : CrewStatusProjection.Face.class.getRecordComponents()) {
            faceFields.add(component.getName());
        }
        assertEquals(new TreeSet<>(List.of("region", "fitted", "enabled", "collapsed", "chargePermille")), faceFields);
    }

    @Test
    void itRoundTripsWithAndWithoutPower() {
        CrewStatusProjection full = CrewStatusProjection.of(ShipSystemsFixtures.atCaps());
        assertEquals(full, codec.decode(codec.encode(full)));
        assertTrue(codec.encode(full).length <= CrewStatusCodec.MAXIMUM_BYTES);
        CrewStatusProjection unpowered = new CrewStatusProjection(faces(0), Optional.empty(), 0, 0, 0, 0, 0, 0);
        assertEquals(unpowered, codec.decode(codec.encode(unpowered)));
        assertFalse(codec.decode(codec.encode(unpowered)).power().isPresent());
    }

    @Test
    void malformedBytesAreRefused() {
        byte[] good = codec.encode(CrewStatusProjection.of(ShipSystemsFixtures.frigate()));
        byte[] trailing = Arrays.copyOf(good, good.length + 1);
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(trailing));
        byte[] shortened = Arrays.copyOf(good, good.length - 1);
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(shortened));
        byte[] version = good.clone();
        version[0] = 2;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(version));
        byte[] flags = good.clone();
        flags[1] = 8;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(flags));
        byte[] charge = good.clone();
        charge[2] = 0x7F;
        assertThrows(MalformedShipSystemsException.class, () -> codec.decode(charge));
    }

    @Test
    void randomBytesNeverDecodeToSomethingInvalid() {
        Random random = new Random(20261014L);
        for (int run = 0; run < 20_000; run++) {
            byte[] data = new byte[random.nextInt(CrewStatusCodec.MAXIMUM_BYTES + 4)];
            random.nextBytes(data);
            if (data.length > 0) {
                data[0] = (byte) CrewStatusCodec.VERSION;
            }
            try {
                CrewStatusProjection status = codec.decode(data);
                assertArrayEquals(data, codec.encode(status), "a decode is the bytes it came from");
            } catch (MalformedShipSystemsException expected) {
                // refused, as it should be
            }
        }
    }

    private static List<CrewStatusProjection.Face> faces(int charge) {
        return Arrays.stream(ShieldRegion.values())
                .map(region -> new CrewStatusProjection.Face(region, true, true, false, charge)).toList();
    }
}
