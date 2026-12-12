package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CrewJolt.Posture;
import dev.voidcraft.domain.collision.CrewJolt.Tier;
import dev.voidcraft.domain.gravity.DamperCapacity;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.gravity.DamperRatings;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #681 (D5): a pulse's tier from the felt velocity change, by posture and direction; once a pulse. */
class CrewJoltTest {
    private static final EpisodeId EPISODE = new EpisodeId(new DimensionKey("minecraft", "overworld"),
            new ShipKey(1), Optional.empty(), 1, 1, 0, new BlockCell(0, 0, 0));
    private static final ModelPoint CENTRE = new ModelPoint(0, 0, 0);
    private static final ModelVector UP = new ModelVector(0, 1, 0);
    private static final CrewJolt.Ratings RULES = CrewJolt.Ratings.DEFAULTS;
    private static final double STEP = 1.0 / 60.0;

    private static CrewJolt.Pulse ram(double deltaZ) {
        return new CrewJolt.Pulse(EPISODE, 1, new ModelVector(0, 0, deltaZ), new ModelVector(0, 0, 0), CENTRE, STEP);
    }

    private static CrewJolt.Outcome undamped(CrewJolt.Pulse pulse, Posture posture) {
        return CrewJolt.assess(pulse, CENTRE, UP, posture, DamperCapacity.NONE, 0, 1, RULES);
    }

    @Test
    @DisplayName("tiers rise with the felt pulse; a seat takes most of it, no field adds to it")
    void tiersByPosture() {
        assertEquals(Tier.NONE, undamped(ram(-0.4), Posture.STANDING).tier());
        assertEquals(Tier.JOLT, undamped(ram(-1), Posture.STANDING).tier());
        assertEquals(Tier.STAGGER, undamped(ram(-4), Posture.STANDING).tier());
        assertEquals(Tier.KNOCKDOWN, undamped(ram(-10), Posture.STANDING).tier());
        CrewJolt.Outcome hurt = undamped(ram(-20), Posture.STANDING);
        assertEquals(Tier.INJURY, hurt.tier());
        assertEquals(2.5, hurt.health(), 1e-9, "(20 - 15) * 0.5");
        assertEquals(RULES.maxHealth(), undamped(ram(-200), Posture.STANDING).health(), 1e-9);

        assertEquals(Tier.JOLT, undamped(ram(-4), Posture.SEATED).tier(), "4 * 0.35 = 1.4 m/s: only a jolt");
        assertEquals(Tier.STAGGER, undamped(ram(-4), Posture.WEIGHTLESS).tier(), "4 * 1.5 = 6 m/s");
        assertEquals(Tier.KNOCKDOWN, undamped(ram(-6), Posture.WEIGHTLESS).tier(), "6 * 1.5 = 9 m/s");
    }

    @Test
    @DisplayName("standing, a pulse along the deck's normal is taken in the legs")
    void directionAgainstTheDeck() {
        var vertical = new CrewJolt.Pulse(EPISODE, 1, new ModelVector(0, 6, 0), new ModelVector(0, 0, 0), CENTRE,
                STEP);
        CrewJolt.Outcome standing = undamped(vertical, Posture.STANDING);
        assertEquals(3.6, standing.felt(), 1e-9, "6 m/s along the deck's normal at 0.6");
        assertEquals(Tier.STAGGER, standing.tier());
        assertEquals(-1.0, standing.direction().y(), 1e-9, "thrown against the hull's change: down into the deck");
    }

    @Test
    @DisplayName("a slow push and a hull at rest are never pulses")
    void slowPushAndRestQualifyNever() {
        var push = new CrewJolt.Pulse(EPISODE, 1, new ModelVector(0, 0, -20), new ModelVector(0, 0, 0), CENTRE,
                1.0);
        assertEquals(CrewJolt.Outcome.NONE, undamped(push, Posture.WEIGHTLESS), "20 m/s^2 is a manoeuvre");
        assertEquals(CrewJolt.Outcome.NONE, undamped(ram(0), Posture.WEIGHTLESS));
    }

    @Test
    @DisplayName("every acceleration a Helm can command, over a step or a second, gives nothing to anybody")
    void ordinaryFlightGivesNothing() {
        DamperCapacity healthy = DamperCapacity.of(ComponentGrade.STANDARD, 1.0, new ComponentHealth(10, 10),
                DamperRatings.DEFAULTS);
        for (double acceleration : new double[] {20.0, 19.6, 14.3, 7.24, 4.3, 0.85}) {
            for (double seconds : new double[] {STEP, 0.05, 1.0}) {
                var burn = new CrewJolt.Pulse(EPISODE, 1, new ModelVector(acceleration * seconds, 0, 0),
                        new ModelVector(0, 0, 0), CENTRE, seconds);
                for (Posture posture : Posture.values()) {
                    assertEquals(Tier.NONE, CrewJolt.assess(burn, CENTRE, UP, posture, healthy, healthy.pulse(), 1,
                            RULES).tier(), acceleration + " m/s^2 for " + seconds + " s, " + posture);
                }
            }
        }
    }

    @Test
    @DisplayName("a turn's change of spin reaches a crew member far from the centre, not one at it")
    void spinLeverArm() {
        var yaw = new CrewJolt.Pulse(EPISODE, 1, new ModelVector(0, 0, 0), new ModelVector(0, 0.5, 0), CENTRE,
                STEP);
        assertEquals(CrewJolt.Outcome.NONE, undamped(yaw, Posture.STANDING));
        var bow = CrewJolt.assess(yaw, new ModelPoint(0, 0, 20), UP, Posture.STANDING, DamperCapacity.NONE, 0, 1,
                RULES);
        assertEquals(10.0, bow.felt(), 1e-9, "0.5 rad/s change at 20 m: 10 m/s across the deck");
        assertEquals(Tier.KNOCKDOWN, bow.tier());
    }

    @Test
    @DisplayName("the same ram on a healthy, a half-powered and a destroyed generator: three outcomes")
    void sameRamThreeDampers() {
        CrewJolt.Pulse pulse = ram(-22);
        Tier[] tiers = new Tier[3];
        double[] served = {1.0, 0.5, 0.0};
        for (int i = 0; i < 3; i++) {
            DamperCapacity damper = DamperCapacity.of(ComponentGrade.STANDARD, served[i],
                    new ComponentHealth(10, 10), DamperRatings.DEFAULTS);
            tiers[i] = CrewJolt.assess(pulse, CENTRE, UP, Posture.STANDING, damper, damper.pulse(), 1, RULES)
                    .tier();
        }
        assertEquals(Tier.STAGGER, tiers[0], "15 m/s of headroom leaves 7 of 22");
        assertEquals(Tier.KNOCKDOWN, tiers[1], "7.5 m/s of headroom leaves 14.5");
        assertEquals(Tier.INJURY, tiers[2], "no damper leaves all 22");
    }

    @Test
    @DisplayName("a crew member feels a pulse once")
    void oncePerPulse() {
        CrewPulseLedger ledger = new CrewPulseLedger();
        UUID crew = UUID.randomUUID();
        assertTrue(ledger.claim(EPISODE, 1, crew));
        assertFalse(ledger.claim(EPISODE, 1, crew));
        assertTrue(ledger.claim(EPISODE, 2, crew));
        assertTrue(ledger.claim(EPISODE, 1, UUID.randomUUID()));
        for (int i = 0; i < CrewPulseLedger.MAX_KEYS + 10; i++) {
            ledger.claim(EPISODE, 100 + i, crew);
        }
        assertEquals(CrewPulseLedger.MAX_KEYS, ledger.size());
    }
}
