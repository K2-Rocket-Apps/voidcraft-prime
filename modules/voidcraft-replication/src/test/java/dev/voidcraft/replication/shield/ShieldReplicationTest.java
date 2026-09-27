package dev.voidcraft.replication.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.contract.shield.ShieldShipProjection;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.shield.ShieldCommandOrigin;
import dev.voidcraft.domain.shield.ShieldCommands;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldHitCause;
import dev.voidcraft.model.shield.ShieldHitPlan;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShieldReplicationTest {

    @Test
    @DisplayName("two observers see the server region; a spoofed client quadrant never reaches them")
    void twoObserversIgnoreSpoofedQuadrant() {
        ComponentRegistry registry = new ComponentRegistry(ShieldEmitterTypes.catalog());
        ShieldSystem system = new ShieldSystem(registry);
        ShipKey ship = new ShipKey(1L);
        ShipHandle handle = new ShipHandle(ship, ShipEpoch.INITIAL);
        ShipFrame frame = new ShipFrame(
                new DimensionKey("minecraft", "overworld"),
                ModelPoint.ORIGIN,
                WorldPoint.ORIGIN,
                Rotation.IDENTITY,
                1.0);
        system.install(new ShieldBankSnapshot(
                ship, 0L, ShieldFieldGeometry.unitBox(),
                ShieldBankSnapshot.charged(ship, 100).regions()));
        system.bindFrame(handle, 1L, frame);
        ShieldCommands commands = new ShieldCommands(system);

        assertTrue(commands.claimRegion(
                ShieldCommandOrigin.CLIENT, handle, ShieldRegion.AFT).fault().isPresent());

        ShieldHitPlan plan = commands.resolveImpact(
                ShieldCommandOrigin.SERVER,
                handle,
                1L,
                new WorldPoint(-1, 0, 0),
                Optional.empty(),
                Optional.empty(),
                ShieldHitCause.AUTHORITATIVE_IMPACT,
                "starboard-hit").orElseThrow();
        assertEquals(ShieldRegion.STARBOARD, plan.classification().region());
        commands.commit(ShieldCommandOrigin.SERVER, handle, plan, new TickStamp(4L)).orElseThrow();

        ShieldProjector projector = new ShieldProjector();
        ShieldShipProjection owner = projector.project(system, ship, ObserverRelation.OWNER);
        ShieldShipProjection allied = projector.project(system, ship, ObserverRelation.ALLIED);
        ShieldShipProjection enemy = projector.project(system, ship, ObserverRelation.UNAUTHORIZED);

        assertEquals(6, owner.regions().size());
        assertEquals(owner, allied);
        assertEquals(ShieldRegion.STARBOARD, owner.lastHit().orElseThrow().region());
        assertTrue(enemy.regions().isEmpty());
        assertTrue(enemy.lastHit().isEmpty());
    }
}
