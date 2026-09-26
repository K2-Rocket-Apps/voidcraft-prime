package dev.voidcraft.domain.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.alert.ShipAlertFeed;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectilePhase;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161: a TORPEDO INCOMING alert is a sensor answer, so the defending crew is told of a launch
 * only when it holds a contact on the ship that fired it (ADR-0031).
 *
 * <p>Lives in the sensor package for {@link SensorFixtures}; what it tests is
 * {@link ShipAlertFeed#detectedTargets}.
 */
class LaunchWarningKnowledgeTest {

    private static final ShipKey SHOOTER = SensorFixtures.TARGET;
    private static final ShipKey DEFENDER = SensorFixtures.OWN_SHIP;
    private static final ProjectileKey ROUND = new ProjectileKey(7L);

    @Test
    @DisplayName("an undetected shooter's launch is not announced to its target")
    void undetectedShooterIsNotAnnounced() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        ledger.register(SensorFixtures.science(1L));

        assertTrue(lookup(ledger).apply(ROUND).isEmpty());
    }

    @Test
    @DisplayName("once the defending crew holds a contact on the shooter, the launch is announced to it")
    void detectedShooterIsAnnounced() {
        KnowledgeLedger ledger = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
        ObserverContext science = SensorFixtures.science(1L);
        ledger.register(science);
        ledger.observe(science.id(), Observation.genuine(SHOOTER, ScanTier.BASIC, Confidence.FULL,
                SensorFixtures.estimate(), Provenance.OWN_SENSORS,
                TruthReduction.reduce(SensorFixtures.truth(), SensorFixtures.estimate(),
                        SensorFixtures.geometry(), ScanTier.BASIC, science.grants()),
                new TickStamp(5L)));

        assertEquals(Optional.of(DEFENDER), lookup(ledger).apply(ROUND));
        assertTrue(ShipAlertFeed.detectedTargets(key -> Optional.empty(), ledger).apply(ROUND).isEmpty(),
                "no committed projectile, no alert");
    }

    private static Function<ProjectileKey, Optional<ShipKey>> lookup(KnowledgeLedger ledger) {
        ProjectileState round = new ProjectileState(ROUND, SHOOTER, new ComponentKey(1L),
                ProjectileTuning.torpedoDefaults(), Optional.of(new TargetRef(DEFENDER)),
                new WorldPoint(0.0, 0.0, 0.0), new WorldVector(1.0, 0.0, 0.0), 0, LockQuality.NONE,
                ProjectilePhase.IN_FLIGHT, new TickStamp(5L), 1L);
        return ShipAlertFeed.detectedTargets(
                key -> key.equals(ROUND) ? Optional.of(round) : Optional.empty(), ledger);
    }
}
