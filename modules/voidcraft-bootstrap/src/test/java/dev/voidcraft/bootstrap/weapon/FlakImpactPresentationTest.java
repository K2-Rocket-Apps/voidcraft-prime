package dev.voidcraft.bootstrap.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.domain.damage.DamageOutcomeObserver.DamageOutcome;
import dev.voidcraft.domain.projectile.FlakShotEvent;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.QueuedDamage;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldImpactOutcome;
import dev.voidcraft.model.shield.ShieldImpactSeverity;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FlakImpactPresentationTest {

    private static final ShipKey TARGET = new ShipKey(4L);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final ProjectileKey SHELL = new ProjectileKey(31L);

    private final List<FlakTurretPackets.Impact> sent = new ArrayList<>();
    private final FlakImpactPresentation looks = new FlakImpactPresentation(new FlakImpactPresentation.Port() {
        @Override
        public Optional<Long> engineIdFor(ShipKey ship) {
            return ship.equals(TARGET) ? Optional.of(900L) : Optional.empty();
        }

        @Override
        public Optional<ShipFrame> frameOf(ShipKey ship) {
            return Optional.of(new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0));
        }

        @Override
        public void send(ShipFrame frame, WorldPoint at, FlakTurretPackets.Impact impact) {
            sent.add(impact);
        }
    });

    @Test
    @DisplayName("a flak shell's committed shield hit is sent at the anchor the shield system committed")
    void aShieldHitIsSentAtItsCommittedAnchor() {
        fire(ComponentGrade.CAPITAL);
        ShieldSurfaceAnchor anchor = new ShieldSurfaceAnchor(ShieldRegion.PORT, new ModelPoint(-6, 1, 2),
                new ModelVector(-1, 0, 0), new ModelVector(0, 0, 1), new ModelVector(0, 1, 0), 6.0, 4.0, 2.5);
        looks.onShieldImpact(new ShieldImpactEvent(TARGET, ShieldRegion.PORT, anchor, 0, 60,
                ShieldImpactSeverity.HEAVY, false, ShieldColour.VIOLET, new TickStamp(10L), 1L));
        looks.onDamageOutcome(outcome(ProjectileSystem.causeRef(SHELL), 60, new EnergyAccount(60, 60, 0, 0, 0, 0, 0,
                0), Optional.of(new ShieldImpactOutcome(ShieldRegion.PORT, ShieldRegionState.charged(ShieldRegion.PORT,
                40), 60, 0, 0, 0, 0, 0, 60, 0, false, ShieldImpactSeverity.HEAVY))));
        looks.tick();
        assertEquals(1, sent.size(), sent.toString());
        FlakTurretPackets.Impact impact = sent.get(0);
        assertEquals(FlakTurretPackets.IMPACT_SHIELD, impact.kind());
        assertEquals(900L, impact.shipId());
        assertEquals(ComponentGrade.CAPITAL.ordinal(), impact.grade());
        assertEquals(-6f, impact.x());
        assertEquals(ShieldRegion.PORT.ordinal(), impact.region());
        assertEquals(ShieldColour.VIOLET.wireId(), impact.colour());
        assertEquals(SHELL.value(), impact.seed());
        assertTrue(impact.intensity() > 0f && impact.intensity() <= 1f);
    }

    @Test
    @DisplayName("a hull hit is heavy when armour spent most of it, light when the plating tore")
    void hullHitsReadHeavyOrLightFromTheCommittedAccount() {
        fire(ComponentGrade.STANDARD);
        looks.onDamageOutcome(outcome(ProjectileSystem.causeRef(SHELL), 50, new EnergyAccount(50, 0, 0, 50, 40, 10,
                0, 0), Optional.empty()));
        looks.onDamageOutcome(outcome(ProjectileSystem.causeRef(SHELL), 50, new EnergyAccount(50, 0, 0, 50, 5, 45,
                0, 0), Optional.empty()));
        looks.tick();
        assertEquals(List.of(FlakTurretPackets.IMPACT_HULL_HEAVY, FlakTurretPackets.IMPACT_HULL_LIGHT),
                sent.stream().map(FlakTurretPackets.Impact::kind).toList());
        FlakTurretPackets.Impact heavy = sent.get(0);
        assertEquals(-1, heavy.region());
        assertEquals(-1f, heavy.normalZ(), 1e-6f, "sparks leave back along the fragments' path");
    }

    @Test
    @DisplayName("nothing is drawn for a cause no flak shell fired, nor for a refused request")
    void onlyCommittedFlakDamageIsDrawn() {
        looks.onDamageOutcome(outcome("phaser:1", 50, new EnergyAccount(50, 0, 0, 50, 0, 50, 0, 0),
                Optional.empty()));
        fire(ComponentGrade.LIGHT);
        DamageOutcome refused = outcome(ProjectileSystem.causeRef(SHELL), 50,
                new EnergyAccount(50, 0, 0, 50, 0, 50, 0, 0), Optional.empty());
        looks.onDamageOutcome(new DamageOutcome(refused.queued(), Optional.empty(), Optional.empty(),
                Optional.of(dev.voidcraft.model.damage.DamageFaultCode.PROTECTED), refused.tick()));
        looks.tick();
        assertTrue(sent.isEmpty(), sent.toString());
        assertFalse(FlakImpactPresentation.heavyArmour(new EnergyAccount(10, 0, 0, 10, 0, 10, 0, 0)),
                "no armour spent is never heavy");
    }

    private void fire(ComponentGrade grade) {
        looks.onFlakShot(new FlakShotEvent(SHELL, new ShipKey(1L), new ComponentKey(2L), grade, OVERWORLD,
                new WorldPoint(0, 0, 0), new WorldVector(0, 0, 1), 100, 0, false, new TickStamp(9L)));
    }

    private static DamageOutcome outcome(String cause, int incoming, EnergyAccount energy,
            Optional<ShieldImpactOutcome> shield) {
        ShipHandle handle = new ShipHandle(TARGET, ShipEpoch.INITIAL);
        DamageRequest request = new DamageRequest(handle, 1, new WorldPoint(0, 0, 5), new WorldPoint(0, 0, 0),
                Optional.of(new WorldVector(0, 0, 1)), incoming, 10, DamageKind.BLAST, DamageIngress.LEGACY_EXTERNAL,
                2, 0, cause, 10, Optional.empty());
        QueuedDamage queued = new QueuedDamage(10, request, new ModelPoint(0, 0, 5), new ModelPoint(0, 0, 0),
                Optional.empty(), Optional.empty(), 10, 0);
        DamagePlan plan = new DamagePlan(2, handle, 10, 10, DamageKind.BLAST, cause, List.of(), List.of(),
                energy, new SplitObservation(PartitionVerdict.INCONCLUSIVE, 0, 1), List.of(), List.of(), false);
        return new DamageOutcome(queued, Optional.of(plan), shield, Optional.empty(), new TickStamp(10L));
    }
}
