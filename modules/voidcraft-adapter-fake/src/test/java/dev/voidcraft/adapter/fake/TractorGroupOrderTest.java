package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorCommandResult;
import dev.voidcraft.domain.tractor.TractorDesignations;
import dev.voidcraft.domain.tractor.TractorViews;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Tractor v2's {@code tractor.group} (plan section 6.1): Engage and Release for the seat's designated hull. At Manual
 * an engage is the master order at that hull; at Auto one lead goes, and the group calls help as she fights. Release
 * lets go of that hull only.
 */
class TractorGroupOrderTest {

    private static final int START = 70;
    private static final ObserverId SEAT = new ObserverId(7L);
    private static final BlockCell SECOND = new BlockCell(4, 0, 1);

    private static TractorCommandResult group(TractorWorld rig, TractorMode mode) {
        return rig.tractors.requestGroup(TractorCommandOrigin.SERVER, rig.handle(rig.source), mode, Optional.of(SEAT),
                Optional.empty(), rig.world.tick());
    }

    private static TractorWorld rig(TractorAutoLevel level) {
        TractorWorld rig = new TractorWorld();
        rig.installEmitter(rig.source, SECOND, TractorWorld.PLUS_X);
        rig.useDesignations((observer, source, tick) -> TractorDesignations.Resolution.of(rig.target,
                new WorldPoint(30.5, 101.0, 2.5)));
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, level);
        return rig;
    }

    private static List<TractorViews.Link> linksOn(TractorWorld rig, ShipKey target) {
        return rig.tractors.emittersOf(rig.source).stream().flatMap(e -> e.link().stream())
                .filter(link -> link.target().equals(target)).toList();
    }

    @Test
    @DisplayName("at Auto group an engage sends one lead; the second emitter stays free for the group to call")
    void atAutoOneLeadGoes() {
        TractorWorld rig = rig(TractorAutoLevel.AUTO_GROUP);
        assertTrue(group(rig, TractorMode.HOLD).isApplied());
        rig.ticks(START);
        assertEquals(1, linksOn(rig, rig.target).size(), rig.tractors.emittersOf(rig.source).toString());
        assertEquals(TractorMode.HOLD, linksOn(rig, rig.target).get(0).mode());
    }

    @Test
    @DisplayName("at Manual an engage is the master order: every emitter in position latches")
    void atManualEveryEmitterInPositionGoes() {
        TractorWorld rig = rig(TractorAutoLevel.MANUAL);
        assertTrue(group(rig, TractorMode.PULL).isApplied());
        rig.ticks(START);
        assertEquals(2, linksOn(rig, rig.target).size());
        assertTrue(linksOn(rig, rig.target).stream().allMatch(link -> link.mode() == TractorMode.PULL));
    }

    @Test
    @DisplayName("an engage on a held hull changes the group's mode; Release lets go of that hull and no other")
    void releaseLetsGoOfThatHullOnly() {
        TractorWorld rig = rig(TractorAutoLevel.MANUAL);
        ShipKey aftHull = rig.addShip(-30, TractorWorld.box(5, 2, 5), 30_000.0);
        ComponentKey aft = rig.installEmitter(rig.source, new BlockCell(0, 1, 2), new ModelVector(-1, 0, 0));
        assertTrue(group(rig, TractorMode.HOLD).isApplied());
        assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), aft,
                TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                .isApplied());
        rig.ticks(START);
        assertEquals(2, linksOn(rig, rig.target).size());
        assertEquals(1, linksOn(rig, aftHull).size());

        assertTrue(group(rig, TractorMode.PULL).isApplied());
        rig.tick();
        assertTrue(linksOn(rig, rig.target).stream().allMatch(link -> link.mode() == TractorMode.PULL));
        assertEquals(TractorMode.HOLD, linksOn(rig, aftHull).get(0).mode(), "the other hull's beam is not hers");

        assertTrue(group(rig, TractorMode.RELEASE).isApplied());
        rig.ticks(2);
        assertTrue(linksOn(rig, rig.target).isEmpty());
        assertEquals(1, linksOn(rig, aftHull).size(), "Release is for the designated hull only");
    }

    @Test
    @DisplayName("with no designation an engage is refused by name, a Release is not; a client's is never honoured")
    void noDesignationIsRefused() {
        TractorWorld rig = new TractorWorld();
        assertEquals(Optional.of(TractorFaultCode.NO_DESIGNATION), group(rig, TractorMode.HOLD).refusal());
        assertEquals(Optional.empty(), group(rig, TractorMode.RELEASE).refusal(), "there is nothing to let go");
        for (TractorMode mode : new TractorMode[] {TractorMode.HOLD, TractorMode.RELEASE}) {
            assertEquals(Optional.of(TractorFaultCode.UNAUTHORIZED_ORIGIN), rig.tractors.requestGroup(
                    TractorCommandOrigin.CLIENT, rig.handle(rig.source), mode, Optional.of(SEAT),
                    Optional.empty(), rig.world.tick()).refusal(), mode.name());
        }
    }
}
