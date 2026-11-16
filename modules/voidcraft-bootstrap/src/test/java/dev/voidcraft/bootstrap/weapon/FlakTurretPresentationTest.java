package dev.voidcraft.bootstrap.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.domain.projectile.FlakBurstEvent;
import dev.voidcraft.domain.projectile.FlakFuseTrigger;
import dev.voidcraft.domain.projectile.FlakShotEvent;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #716: what the server tells the client's flak turret renderer. */
class FlakTurretPresentationTest {

    private static final ShipKey SHIP = new ShipKey(3L);
    private static final BlockCell CELL = new BlockCell(4096, 135, 4094);
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    /** A hull turned a quarter turn about Y: model +z is world +x. */
    private static final ShipFrame TURNED = new ShipFrame(SPACE, new ModelPoint(4096.5, 130.5, 4096.5),
            new WorldPoint(100.0, 80.0, -40.0), Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2), 1.0);

    private static ComponentRecord mount(ComponentGrade grade, int charge) {
        WeaponExtension extension = new WeaponExtension(WeaponTypes.FLAK_MOUNT, WeaponKind.FLAK, 500,
                new WeaponState(charge, 0, 0, ThermalAlarmLevel.NOMINAL));
        return new ComponentRecord(new ComponentKey(9L), SHIP, WeaponTypes.FLAK_MOUNT, ComponentOrigin.PHYSICAL,
                new ComponentPlacement(CELL, new ModelVector(0, 1, 0)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, new ComponentRevision(1), Optional.of(extension),
                new TickStamp(1), ComponentCause.DISCOVERY, grade);
    }

    @Test
    void aShotCarriesItsCellBarrelAndTheHeadingInTheShipsOwnFrame() {
        WorldVector worldHeading = new WorldVector(300.0, 0.0, 0.0);
        FlakShotEvent event = new FlakShotEvent(new ProjectileKey(5L), SHIP, new ComponentKey(9L),
                ComponentGrade.CAPITAL, SPACE, new WorldPoint(100, 90, -40), worldHeading, 120, 2, true,
                new TickStamp(40));
        FlakTurretPackets.Shot shot = FlakTurretPresentation.shotOf(77L, CELL, event, TURNED);
        assertEquals(77L, shot.shipId());
        assertEquals(4096, shot.x());
        assertEquals(135, shot.y());
        assertEquals(4094, shot.z());
        assertEquals(ComponentGrade.CAPITAL.ordinal(), shot.grade());
        assertEquals(2, shot.barrageIndex());
        assertEquals(5L, shot.shellId(), "the tracer is matched to its class by the shell's visual id");
        // World +x is model +z on this hull: the turret is turned in the frame it is drawn in.
        assertEquals(0.0, shot.headingX(), 1e-6);
        assertEquals(0.0, shot.headingY(), 1e-6);
        assertEquals(1.0, shot.headingZ(), 1e-6);
        FlakShotEvent single = new FlakShotEvent(new ProjectileKey(6L), SHIP, new ComponentKey(9L),
                ComponentGrade.LIGHT, SPACE, new WorldPoint(100, 90, -40), worldHeading, 120, 0, false,
                new TickStamp(41));
        assertEquals(-1, FlakTurretPresentation.shotOf(77L, CELL, single, TURNED).barrageIndex(),
                "a single shot names no barrage barrel");
    }

    @Test
    void aBurstCarriesItsWorldPointClassSeedAndFuse() {
        FlakBurstEvent event = new FlakBurstEvent(new ProjectileKey(12L), SPACE, ComponentGrade.CAPITAL,
                new WorldPoint(10.5, 70.25, -3.0), FlakFuseTrigger.PROXIMITY, new TickStamp(9),
                java.util.List.of(new FlakBurstEvent.Hit(Optional.of(new ShipKey(8L)), new WorldPoint(11, 70, -3), 200,
                        false, false)), 600);
        FlakTurretPackets.Burst burst = FlakTurretPresentation.burstOf(event);
        assertEquals(12L, burst.shellId());
        assertEquals(10.5, burst.x(), 1e-9);
        assertEquals(70.25, burst.y(), 1e-9);
        assertEquals(-3.0, burst.z(), 1e-9);
        assertEquals(ComponentGrade.CAPITAL.ordinal(), burst.grade());
        assertEquals(FlakFuseTrigger.PROXIMITY.ordinal(), burst.trigger());
        assertEquals(1, burst.shipHits());
    }

    @Test
    void aTurretWithALockIsLaidOnItInShipLocalSpace() {
        ModelPoint centre = CELL.centreInModel();
        WorldPoint above = TURNED.toWorld(new ModelPoint(centre.x(), centre.y() + 50.0, centre.z()));
        FlakTurretPackets.Turret turret = FlakTurretPresentation.turretOf(mount(ComponentGrade.STANDARD, 300),
                TURNED, Optional.of(above));
        assertTrue(turret.tracking());
        assertEquals(0.0, turret.aimX(), 1e-6);
        assertEquals(1.0, turret.aimY(), 1e-6);
        assertEquals(0.0, turret.aimZ(), 1e-6);
        assertEquals(128, turret.charge(), "300 of the standard class's 600 EU");
    }

    @Test
    void aTurretWithoutALockIsIdleAndAFullCapacitorReads255() {
        FlakTurretPackets.Turret turret = FlakTurretPresentation.turretOf(mount(ComponentGrade.LIGHT, 300), TURNED,
                Optional.empty());
        assertFalse(turret.tracking());
        assertEquals(255, turret.charge());
    }

    @Test
    void aStillTargetQuantisesToTheSameLaySoNothingIsResent() {
        ModelPoint centre = CELL.centreInModel();
        WorldPoint a = TURNED.toWorld(new ModelPoint(centre.x() + 80.0, centre.y() + 60.0, centre.z() + 1.0));
        WorldPoint b = TURNED.toWorld(new ModelPoint(centre.x() + 80.0001, centre.y() + 60.0, centre.z() + 1.0));
        assertEquals(FlakTurretPresentation.turretOf(mount(ComponentGrade.CAPITAL, 900), TURNED, Optional.of(a)),
                FlakTurretPresentation.turretOf(mount(ComponentGrade.CAPITAL, 900), TURNED, Optional.of(b)));
    }
}
