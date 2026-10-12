package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActivationPolicyTest {

    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");

    private static ContentType type(OptionalLong override) {
        return new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000, override);
    }

    @Test
    @DisplayName("the approved defaults: 192 m to trigger, 256 m to release, 320 m for a hull")
    void defaults() {
        ContentLimits limits = ContentLimits.standard();
        ContentType plain = type(OptionalLong.empty());
        assertEquals(192, ActivationPolicy.playerRange(plain, limits));
        assertEquals(256, ActivationPolicy.releaseRange(plain, limits));
        assertEquals(320, ActivationPolicy.hullRange(plain, limits));
        assertEquals(384, ActivationPolicy.hullReleaseRange(plain, limits));
    }

    @Test
    @DisplayName("a type's override replaces the player range and the others follow it")
    void override() {
        ContentLimits limits = ContentLimits.standard();
        ContentType wide = type(OptionalLong.of(400));
        assertEquals(400, ActivationPolicy.playerRange(wide, limits));
        assertEquals(464, ActivationPolicy.releaseRange(wide, limits));
        assertEquals(528, ActivationPolicy.hullRange(wide, limits));
        assertEquals(592, ActivationPolicy.hullReleaseRange(wide, limits));
    }

    @Test
    @DisplayName("the configured limit is the default a type without an override gets")
    void limitIsTheDefault() {
        ContentLimits base = ContentLimits.standard();
        ContentLimits near = new ContentLimits(base.maxTypes(), base.maxRegions(), base.maxDistributions(),
                base.maxCurated(), base.maxAddressableObjects(), base.projectedPerObserver(),
                base.plannedCellCache(), base.cellsPerQuery(), base.maxActiveObjects(),
                base.realizationBlocksPerTick(), 100, base.ticketedChunks(), base.durableStateRecords(), 32, 20_000);
        assertEquals(100, ActivationPolicy.playerRange(type(OptionalLong.empty()), near));
        assertEquals(228, ActivationPolicy.hullRange(type(OptionalLong.empty()), near));
        assertEquals(400, ActivationPolicy.playerRange(type(OptionalLong.of(400)), near));
    }

    @Test
    @DisplayName("the timings are the approved ones and the ticket lifespan covers three renewals")
    void timings() {
        assertEquals(64, ActivationPolicy.HYSTERESIS_METRES);
        assertEquals(128, ActivationPolicy.HULL_MARGIN_METRES);
        assertEquals(200, ActivationPolicy.GRACE_TICKS);
        assertEquals(3 * ActivationPolicy.TICKET_RENEW_TICKS, ActivationPolicy.TICKET_LIFESPAN_TICKS);
        assertEquals(8, ActivationPolicy.EXAMINE_FACTOR);
    }
}
