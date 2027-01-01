package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.propulsion.ExternalWrenchSource;
import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorBehaviour;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorEmitterSwitch;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A beam that joins a group, or leaves it, never lowers what the group pulls below what the beams left would pull
 * alone (plan 3.2). A helper latches with its latch ramp still to run: shared by the full caps it would take half
 * the load at once and deliver a twentieth of it, so the lead's pull fell by up to about 40 % for half a second,
 * exactly when help was called for a lead under strain. And a beam that trips or snaps while it is solved left the
 * others pulling their old share of the load on that tick. Each case is read tick by tick from the force the
 * tractor's ledger publishes on the target. The rig is {@link TractorWorld}'s 20 t / 50 t pair, where one standard
 * beam's cap is the acceleration cap, 400 kN.
 */
class TractorGroupJoinTest {

    private static final double LEAD_CAP = TractorBehaviour.DEFAULT.maxAccelerationMetresPerSecondSquared()
            * TractorWorld.SOURCE_MASS;
    private static final BlockCell HELPER = new BlockCell(4, 0, 1);

    @Test
    @DisplayName("a player pressing a second beam onto a hull the lead holds at its cap: the pull never dips")
    void aBeamAddedByHandNeverLowersThePull() {
        TractorWorld rig = anchoredLead();
        ComponentKey helper = rig.installEmitter(rig.source, HELPER, TractorWorld.PLUS_X);
        assertTrue(hold(rig, helper));
        int latched = -1;
        double least = Double.POSITIVE_INFINITY;
        for (int tick = 0; tick < 300; tick++) {
            rig.tick();
            if (latched < 0 && rig.tractors.linkCount() == 2) {
                latched = tick;
            }
            least = Math.min(least, total(rig));
        }
        assertTrue(latched >= 0, "the helper latched: " + rig.events);
        assertTrue(least >= 0.995 * LEAD_CAP, "the pull fell to " + least + " N while the helper ramped in,"
                + " under the " + LEAD_CAP + " N the lead pulls alone");
        assertTrue(total(rig) > 1.9 * LEAD_CAP, "and the two took up twice the load: " + total(rig) + " N");
    }

    @Test
    @DisplayName("help the group calls for a straining lead: the pull never dips under the lead's alone while the"
            + " helper ramps in")
    void aCalledHelperNeverLowersThePull() {
        // Two rigs driven alike: the hull runs from the lead until its strain warns and the group calls help, then
        // is held still. In the second the helper is switched off, so the lead holds alone. Until the helper latches
        // the two are the same tick for tick; from then on the first must pull at least what the second does.
        TractorWorld helped = calling(true);
        TractorWorld alone = calling(false);
        List<TractorGroupEvent> heardHelped = new ArrayList<>();
        List<TractorGroupEvent> heardAlone = new ArrayList<>();
        helped.tractors.addGroupHook(heardHelped::add);
        alone.tractors.addGroupHook(heardAlone::add);
        int latched = -1;
        double worst = Double.POSITIVE_INFINITY;
        for (int tick = 0; tick < 400 && (latched < 0 || tick < latched + 40); tick++) {
            run(helped, heardHelped);
            run(alone, heardAlone);
            if (latched < 0 && helped.tractors.linkCount() == 2) {
                latched = tick;
            }
            if (latched >= 0 && alone.tractors.linkCount() == 1) {
                worst = Math.min(worst, total(helped) / total(alone));
            }
        }
        assertTrue(latched >= 0, "the group called the helper in: " + helped.events);
        assertEquals(1, alone.tractors.linkCount(), "the lead alone still holds: " + alone.events);
        assertTrue(worst >= 0.99, "while the called helper ramped in the pair pulled " + worst
                + " of what the lead pulled alone");
    }

    /** The rig with the lead holding at auto group, and a free helper, switched on or off. */
    private static TractorWorld calling(boolean helperOn) {
        TractorWorld rig = new TractorWorld();
        ComponentKey helper = rig.installEmitter(rig.source, HELPER, TractorWorld.PLUS_X);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.AUTO_GROUP);
        if (!helperOn) {
            rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source), Optional.of(helper),
                    TractorEmitterSwitch.POWER, false, rig.world.tick());
        }
        assertTrue(rig.press(TractorMode.HOLD).isApplied());
        return rig;
    }

    /** The hull runs from the beams at 6 m/s until the group warns of strain, then is held still; the source too. */
    private static void run(TractorWorld rig, List<TractorGroupEvent> heard) {
        boolean warned = heard.stream().anyMatch(event -> event.kind() == TractorGroupEventKind.STRAIN_WARNING);
        rig.world.setVelocities(rig.target, warned ? WorldVector.ZERO : new WorldVector(6.0, 0, 0),
                WorldVector.ZERO);
        rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
        rig.tick();
    }

    @Test
    @DisplayName("a beam released from a group that holds at its caps: the one left pulls its own cap at once")
    void aBeamReleasedLeavesTheOthersTheirPull() {
        TractorWorld rig = anchoredLead();
        ComponentKey helper = rig.installEmitter(rig.source, HELPER, TractorWorld.PLUS_X);
        assertTrue(hold(rig, helper));
        for (int tick = 0; tick < 300; tick++) {
            rig.tick();
        }
        assertTrue(total(rig) > 1.9 * LEAD_CAP, "two beams at their caps: " + total(rig));
        assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), helper,
                TractorMode.RELEASE, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                .isApplied());
        double least = Double.POSITIVE_INFINITY;
        for (int tick = 0; tick < 60; tick++) {
            rig.tick();
            least = Math.min(least, total(rig));
        }
        assertEquals(1, rig.tractors.linkCount(), "the helper let go");
        assertTrue(least >= 0.995 * LEAD_CAP, "the lead left pulled " + least + " N, under its own cap");
    }

    @Test
    @DisplayName("a beam that trips on heat while the group holds a load under its caps: on the tick it goes the"
            + " other takes up what it can")
    void aBeamTrippingLeavesTheOthersTheirPull() {
        // Two 2,000 t hulls, both free; the target is pushed off at 2.4 MN, so the beams carry the source along with
        // her, about 1.2 MN, under the pair's caps. The lead is at a tenth of its strength (150 kN), the helper at
        // full (1.5 MN), so the helper's share is 1.5 / 1.65 of the load, three quarters of its rating: it comes to the
        // hold warm from earlier work and trips within a few seconds.
        TractorWorld rig = new TractorWorld();
        heavy(rig, rig.source, new ModelPoint(2.5, 0.5, 2.5));
        heavy(rig, rig.target, new ModelPoint(2.5, 1.0, 2.5));
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        ComponentKey helper = rig.installEmitter(rig.source, HELPER, TractorWorld.PLUS_X);
        ComponentRecord record = rig.registry.get(helper, rig.source).orElseThrow();
        rig.registry.update(helper, rig.source, record.revision(), record.health(), record.operatingState(),
                Optional.of(((TractorEmitterExtension) record.extension().orElseThrow()).withHeat(500, false)),
                ComponentCause.EXPLICIT_MUTATION, rig.world.tick()).orElseThrow();
        assertTrue(rig.tractors.setStrength(TractorCommandOrigin.SERVER, rig.handle(rig.source), rig.emitter, 100,
                rig.world.tick()).isApplied());
        for (ComponentKey key : List.of(rig.emitter, helper)) {
            assertTrue(hold(rig, key));
        }
        for (int tick = 0; tick < 400 && rig.tractors.linkCount() < 2; tick++) {
            held(rig);
        }
        assertEquals(2, rig.tractors.linkCount(), "both hold her: " + rig.events);
        double leadCap = 0.1 * 1_500_000.0;
        int heard = rig.events.size();
        List<Double> totals = new ArrayList<>();
        int tripped = -1;
        for (int tick = 0; tick < 3_000 && tripped < 0; tick++) {
            // Eased in over 5 s, so the load each beam takes up keeps pace.
            double newtons = 2_400_000.0 * Math.min(1.0, tick / 100.0);
            push(rig, new WorldVector(newtons / HEAVY_KG * 0.05, 0, 0));
            totals.add(total(rig));
            boolean trip = rig.events.subList(heard, rig.events.size()).stream()
                    .anyMatch(event -> event.kind() == TractorLinkHook.Kind.ENDED
                            && event.code().orElseThrow() == TractorFaultCode.EMITTER_OVERHEATED);
            if (trip) {
                tripped = totals.size() - 1;
            }
        }
        push(rig, new WorldVector(2_400_000.0 / HEAVY_KG * 0.05, 0, 0));
        totals.add(total(rig));
        assertTrue(tripped > 100, "the helper tripped, after the group had taken the load up: " + rig.events);
        assertTrue(linked(rig, rig.emitter), "the lead still holds");
        assertTrue(totals.get(tripped - 1) > 1.5 * leadCap && totals.get(tripped - 1) < 0.95 * 1_650_000.0,
                "the pair held a load under its caps and over the lead's: " + totals.get(tripped - 1) + " N");
        // From its trip on the lead alone is asked for more than its cap: it pulls its cap, on the very tick too.
        for (int tick = tripped; tick <= tripped + 1; tick++) {
            assertTrue(totals.get(tick) >= 0.99 * leadCap, "tick " + (tick - tripped) + " of the trip: the pull"
                    + " was " + totals.get(tick) + " N, under the lead's own " + leadCap + " N");
        }
    }

    private static final double HEAVY_KG = 2_000_000.0;

    private static void heavy(TractorWorld rig, ShipKey ship, ModelPoint centre) {
        rig.world.setMass(ship, new MassProperties(HEAVY_KG, centre));
        rig.world.setMomentOfInertia(ship, new InertiaTensor(1e9, 0, 0, 0, 1e9, 0, 0, 0, 1e9));
    }

    // ------------------------------------------------------------------ helpers

    /** Both hulls anchored, the lead holding the target 20 m past its rest point at its 400 kN cap. */
    private static TractorWorld anchoredLead() {
        TractorWorld rig = new TractorWorld();
        rig.world.anchor(rig.source);
        rig.world.anchor(rig.target);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        assertTrue(rig.press(TractorMode.HOLD).isApplied());
        rig.world.reposition(rig.target, new WorldPoint(50, 100, 0), Rotation.IDENTITY);
        for (int tick = 0; tick < 1_000 && total(rig) < 0.999 * LEAD_CAP; tick++) {
            rig.tick();
        }
        assertTrue(total(rig) >= 0.999 * LEAD_CAP, "the lead took up its cap: " + total(rig));
        return rig;
    }

    private static boolean hold(TractorWorld rig, ComponentKey key) {
        return rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), key, TractorMode.HOLD,
                TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick()).isApplied();
    }

    private static boolean linked(TractorWorld rig, ComponentKey key) {
        return rig.tractors.emittersOf(rig.source).stream()
                .anyMatch(view -> view.emitter().equals(key) && view.link().isPresent());
    }

    /** The force the ledger published on the target this tick, newtons; zero when nothing was. */
    private static double total(TractorWorld rig) {
        Optional<ExternalWrenchSource.ExternalWrench> on =
                rig.tractors.ledger().externalWrench(rig.handle(rig.target), rig.world.tick());
        return on.isPresent() && on.get().tick().equals(rig.world.tick())
                ? on.get().wrench().forceNewtons().length() : 0.0;
    }

    private static void held(TractorWorld rig) {
        rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
        rig.world.setVelocities(rig.target, WorldVector.ZERO, WorldVector.ZERO);
        rig.tick();
    }

    /** The target pushed along by {@code perTick} of velocity a tick; the source is free and the beams carry it. */
    private static void push(TractorWorld rig, WorldVector perTick) {
        WorldVector now = rig.world.state().kinematicsOf(rig.handle(rig.target)).orElseThrow()
                .linearVelocityMetresPerSecond();
        rig.world.setVelocities(rig.target, now.plus(perTick), WorldVector.ZERO);
        rig.tick();
    }
}
