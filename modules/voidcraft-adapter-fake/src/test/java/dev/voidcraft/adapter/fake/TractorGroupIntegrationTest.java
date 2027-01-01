package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorCommandOrigin;
import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.domain.tractor.TractorLinkHook;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.tractor.TractorAim;
import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorEmitterExtension;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Tractor v2's groups (plan section 3) driven through the real system on two fake ships 30 m apart. */
class TractorGroupIntegrationTest {

    /** Two more emitters beside the fixture one, all facing the hull. */
    private static List<ComponentKey> helpers(TractorWorld rig) {
        return List.of(rig.installEmitter(rig.source, new BlockCell(4, 0, 1), TractorWorld.PLUS_X),
                rig.installEmitter(rig.source, new BlockCell(4, 0, 3), TractorWorld.PLUS_X));
    }

    private static TractorEmitterSample sampleAt(TractorWorld rig, BlockCell cell) {
        return rig.tractors.emitterSamples(rig.source, rig.world.tick()).stream()
                .filter(sample -> sample.cell().equals(cell)).findFirst().orElseThrow();
    }

    /** The tick each emitter's link latched, by component key. */
    private static Map<Long, Long> latchTicks(TractorWorld rig, int from) {
        Map<Long, Long> ticks = new TreeMap<>();
        for (TractorLinkHook.Event event : rig.events.subList(from, rig.events.size())) {
            if (event.kind() == TractorLinkHook.Kind.LATCHED) {
                ticks.putIfAbsent(event.emitter().value(), event.tick().tick());
            }
        }
        return ticks;
    }

    /**
     * The hull runs from the beams until the group's strain passes the call line, then stops; when a helper joins, she
     * runs again until the larger group warns. Two beams pull twice what one does (plan 3.2), so a load that made one
     * beam call for help is held by two: to need a third she has to pull harder after the second joins. The source is
     * held still.
     */
    private static final class Runner {
        private int beams = -1;
        private int warnedFrom;

        void step(TractorWorld rig, List<TractorGroupEvent> heard) {
            int now = rig.tractors.linkCount();
            if (now != beams) {
                beams = now;
                warnedFrom = heard.size();
            }
            boolean warned = heard.subList(warnedFrom, heard.size()).stream()
                    .anyMatch(event -> event.kind() == TractorGroupEventKind.STRAIN_WARNING);
            rig.world.setVelocities(rig.target, warned ? WorldVector.ZERO : new WorldVector(6.0, 0, 0),
                    WorldVector.ZERO);
            rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
            rig.tick();
        }
    }

    /**
     * Pulls the hull away while the lead holds, until its strain passes the call line, then lets it be. The source is
     * held still: the 50 t hull would otherwise drag the 20 t one along and never strain.
     */
    private static void strainUntilWarning(TractorWorld rig, List<TractorGroupEvent> heard) {
        for (int tick = 0; tick < 200; tick++) {
            boolean warned = heard.stream().anyMatch(event -> event.kind() == TractorGroupEventKind.STRAIN_WARNING);
            rig.world.setVelocities(rig.target, warned ? WorldVector.ZERO : new WorldVector(6.0, 0, 0),
                    WorldVector.ZERO);
            rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
            rig.tick();
            if (warned) {
                return;
            }
        }
        throw new AssertionError("no strain warning: " + heard);
    }

    @Test
    @DisplayName("a straining lead calls the free emitters in as the need grows: each charges quick and joins")
    void strainCallsHelp() {
        TractorWorld rig = new TractorWorld();
        List<ComponentKey> helpers = helpers(rig);
        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        rig.press(TractorMode.HOLD);
        assertEquals(1, rig.tractors.linkCount(), "the lead holds the hull");
        int from = rig.events.size();
        boolean quick = false;
        boolean called = false;
        Runner runner = new Runner();
        for (int tick = 0; tick < 400 && rig.tractors.linkCount() < 3; tick++) {
            runner.step(rig, heard);
            for (BlockCell cell : List.of(new BlockCell(4, 0, 1), new BlockCell(4, 0, 3))) {
                TractorEmitterSample helper = sampleAt(rig, cell);
                quick |= (helper.flags() & TractorEmitterSample.QUICK) != 0;
                called |= (helper.flags() & TractorEmitterSample.CALLED) != 0;
            }
        }
        assertEquals(3, rig.tractors.linkCount(), "help came in until the hull was held: " + rig.events);
        assertTrue(called, "a called helper says so");
        assertTrue(quick, "the ship holds the hull, so a helper charges quick");
        Map<Long, Long> latched = latchTicks(rig, from);
        assertEquals(Set.of(helpers.get(0).value(), helpers.get(1).value()), latched.keySet(),
                "the free emitters were called, nobody pressed them");
        assertTrue(heard.stream().noneMatch(event -> event.kind() == TractorGroupEventKind.SNAP),
                "the help came before the beam broke: " + heard);
        int group = sampleAt(rig, TractorWorld.EMITTER_CELL).groupId();
        assertTrue(group > 0, "the beams are a group");
        assertEquals(group, sampleAt(rig, new BlockCell(4, 0, 1)).groupId());
        assertEquals(group, sampleAt(rig, new BlockCell(4, 0, 3)).groupId());
        assertTrue((sampleAt(rig, TractorWorld.EMITTER_CELL).flags() & TractorEmitterSample.LEAD) != 0);
        assertEquals(0, sampleAt(rig, new BlockCell(4, 0, 1)).flags() & TractorEmitterSample.LEAD,
                "only the first beam leads");
    }

    @Test
    @DisplayName("at Manual the crew's beam strains alone: nobody is called")
    void manualCallsNobody() {
        TractorWorld rig = new TractorWorld();
        helpers(rig);
        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        assertEquals(TractorAutoLevel.MANUAL, rig.tractors.autoLevelOf(rig.source));
        rig.press(TractorMode.HOLD);
        strainUntilWarning(rig, heard);
        rig.ticks(60);
        assertEquals(1, rig.tractors.linkCount(), rig.events.toString());
        assertFalse(heard.stream().anyMatch(event -> event.kind() == TractorGroupEventKind.SYNC_LATCH));
    }

    @Test
    @DisplayName("a lead torn off waits WARM for the help it called, and they re-latch on one tick")
    void leadSnapsThenAllLockTogether() {
        TractorWorld rig = new TractorWorld();
        helpers(rig);
        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        rig.press(TractorMode.HOLD);
        ShipFrame start = rig.world.frameOf(rig.target);
        ShipFrame home = rig.world.frameOf(rig.source);
        int from = rig.events.size();
        boolean snapped = false;
        for (int tick = 0; tick < 300 && (!snapped || rig.tractors.linkCount() < 2); tick++) {
            snapped |= rig.events.subList(from, rig.events.size()).stream()
                    .anyMatch(event -> event.kind() == TractorLinkHook.Kind.ENDED);
            if (snapped) {
                // Torn free once, both hulls are put back and held still: the group comes back for her.
                if (rig.tractors.linkCount() == 0) {
                    rig.world.reposition(rig.target, start.worldAnchor(), start.rotation());
                    rig.world.reposition(rig.source, home.worldAnchor(), home.rotation());
                }
                rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
                rig.world.setVelocities(rig.target, WorldVector.ZERO, WorldVector.ZERO);
            } else {
                rig.world.setVelocities(rig.target, new WorldVector(40.0, 0, 0), WorldVector.ZERO);
            }
            rig.tick();
        }
        assertTrue(snapped, "the lead was torn off");
        List<TractorLinkHook.Event> after = new ArrayList<>();
        long snap = -1;
        for (TractorLinkHook.Event event : rig.events.subList(from, rig.events.size())) {
            if (event.kind() == TractorLinkHook.Kind.ENDED && snap < 0) {
                snap = event.tick().tick();
            } else if (snap >= 0 && event.kind() == TractorLinkHook.Kind.LATCHED) {
                after.add(event);
            }
        }
        assertTrue(after.size() >= 2, "the lead and its help latched after the snap: " + rig.events);
        assertTrue(after.stream().anyMatch(event -> event.emitter().equals(rig.emitter)), "the lead came back");
        assertEquals(1, after.stream().map(event -> event.tick().tick()).distinct().count(),
                "the lead waited for the help it called; they latched on one tick: " + after);
        TractorGroupEvent sync = heard.stream().filter(event -> event.kind() == TractorGroupEventKind.SYNC_LATCH)
                .findFirst().orElseThrow(() -> new AssertionError("no SYNC_LATCH: " + heard));
        assertEquals(after.size(), sync.called().size(), "the event names every beam that fired together");
        assertEquals(sampleAt(rig, TractorWorld.EMITTER_CELL).groupId(), sync.groupId(),
                "the event names the group the samples do");
    }

    @Test
    @DisplayName("help first called after the lead snapped is another emitter, not the lead: the armed one and the warm"
            + " lead latch on one tick")
    void helpCalledAfterTheSnapIsNotTheLeadItself() {
        TractorWorld rig = new TractorWorld();
        ComponentKey helper = rig.installEmitter(rig.source, new BlockCell(4, 0, 1), TractorWorld.PLUS_X);
        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        // The tow line film's crew: Manual, the helper armed and waiting, the lead's auto re-latch off.
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        assertTrue(rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source), Optional.of(helper),
                dev.voidcraft.model.tractor.TractorEmitterSwitch.ARM, true, rig.world.tick()).isApplied());
        assertTrue(rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                Optional.of(rig.emitter), dev.voidcraft.model.tractor.TractorEmitterSwitch.AUTO_RELATCH, false,
                rig.world.tick()).isApplied());
        rig.press(TractorMode.HOLD);
        ShipFrame start = rig.world.frameOf(rig.target);
        ShipFrame home = rig.world.frameOf(rig.source);
        int from = rig.events.size();
        boolean snapped = false;
        for (int tick = 0; tick < 300 && !snapped; tick++) {
            rig.world.setVelocities(rig.target, new WorldVector(40.0, 0, 0), WorldVector.ZERO);
            rig.tick();
            snapped = rig.events.subList(from, rig.events.size()).stream()
                    .anyMatch(event -> event.kind() == TractorLinkHook.Kind.ENDED);
        }
        assertTrue(snapped, "the lead was torn off");
        assertTrue(heard.stream().noneMatch(event -> event.kind() == TractorGroupEventKind.SYNC_LATCH),
                "nothing was called at Manual: " + heard);
        rig.world.reposition(rig.target, start.worldAnchor(), start.rotation());
        rig.world.reposition(rig.source, home.worldAnchor(), home.rotation());
        // At the snap the gunner sets Auto group, then the lead's auto re-latch on.
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.AUTO_GROUP);
        assertTrue(rig.tractors.setSwitch(TractorCommandOrigin.SERVER, rig.handle(rig.source),
                Optional.of(rig.emitter), dev.voidcraft.model.tractor.TractorEmitterSwitch.AUTO_RELATCH, true,
                rig.world.tick()).isApplied());
        int after = rig.events.size();
        for (int tick = 0; tick < 120 && rig.tractors.linkCount() < 2; tick++) {
            rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
            rig.world.setVelocities(rig.target, WorldVector.ZERO, WorldVector.ZERO);
            rig.tick();
        }
        Map<Long, Long> latched = latchTicks(rig, after);
        assertEquals(Set.of(rig.emitter.value(), helper.value()), latched.keySet(),
                "the lead and the armed helper both came: " + rig.events.subList(after, rig.events.size()));
        assertEquals(1, latched.values().stream().distinct().count(), "on one tick: " + latched);
        assertTrue(heard.stream().anyMatch(event -> event.kind() == TractorGroupEventKind.SYNC_LATCH),
                "told as a sync latch: " + heard);
    }

    @Test
    @DisplayName("a beam past 600 heat hands its share to a fresh emitter: both hold 20 ticks, then HANDOVER")
    void hotBeamHandsOver() {
        TractorWorld rig = new TractorWorld();
        ComponentKey fresh = rig.installEmitter(rig.source, new BlockCell(4, 0, 1), TractorWorld.PLUS_X);
        ComponentRecord record = rig.registry.get(rig.emitter, rig.source).orElseThrow();
        TractorEmitterExtension hot =
                ((TractorEmitterExtension) record.extension().orElseThrow()).withHeat(700, false);
        rig.registry.update(record.key(), rig.source, record.revision(), record.health(), record.operatingState(),
                Optional.of(hot), ComponentCause.EXPLICIT_MUTATION, rig.world.tick()).orElseThrow();
        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        rig.press(TractorMode.HOLD);
        assertEquals(1, rig.tractors.linkCount(), rig.events.toString());
        long both = -1;
        for (int tick = 0; tick < 120; tick++) {
            rig.tick();
            if (both < 0 && rig.tractors.linkCount() == 2) {
                both = rig.world.tick().tick();
            }
            if (both >= 0 && rig.tractors.linkCount() == 1) {
                break;
            }
        }
        assertTrue(both >= 0, "the fresh emitter came in: " + rig.events);
        TractorLinkHook.Event ended = rig.events.stream().filter(event -> event.kind() == TractorLinkHook.Kind.ENDED)
                .findFirst().orElseThrow(() -> new AssertionError("the hot beam never let go: " + rig.events));
        assertEquals(rig.emitter, ended.emitter(), "the hot one let go");
        assertEquals(Optional.of(TractorFaultCode.HANDOVER), ended.code());
        long overlap = ended.tick().tick() - both;
        assertTrue(overlap >= 19 && overlap <= 21, "both held about 20 ticks, held " + overlap);
        assertTrue(rig.tractors.emittersOf(rig.source).stream()
                .anyMatch(e -> e.emitter().equals(fresh) && e.link().isPresent()), "the fresh one holds her");
        assertTrue(heard.stream().anyMatch(event -> event.kind() == TractorGroupEventKind.HANDOVER));
    }

    @Test
    @DisplayName("a hull pulling at half the cap gets a standby: one free emitter opens and waits READY")
    void fightingHullGetsAStandby() {
        TractorWorld rig = new TractorWorld();
        helpers(rig);
        rig.press(TractorMode.HOLD);
        rig.ticks(10);
        assertEquals(0, standbys(rig), "a still hull needs no standby (owner's question 1)");
        boolean stood = false;
        for (int tick = 0; tick < 250 && !stood; tick++) {
            rig.world.setVelocities(rig.target, new WorldVector(4.0, 0, 0), WorldVector.ZERO);
            rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
            rig.tick();
            stood = standbys(rig) == 1;
        }
        assertTrue(stood, "one standby: " + rig.tractors.emitterSamples(rig.source, rig.world.tick()));
    }

    private static long standbys(TractorWorld rig) {
        return rig.tractors.emitterSamples(rig.source, rig.world.tick()).stream()
                .filter(sample -> (sample.flags() & TractorEmitterSample.STANDBY) != 0).count();
    }

    @Test
    @DisplayName("one ship holds twelve beams at once (the cap was eight)")
    void twelveBeams() {
        TractorWorld rig = new TractorWorld();
        rig.tractors.setAutoLevel(TractorCommandOrigin.SERVER, rig.source, TractorAutoLevel.MANUAL);
        List<ComponentKey> all = new ArrayList<>();
        for (BlockCell cell : TractorFaultTest.capCells(12)) {
            all.add(cell.equals(TractorWorld.EMITTER_CELL) ? rig.emitter
                    : rig.installEmitter(rig.source, cell, TractorWorld.PLUS_X));
        }
        for (ComponentKey emitter : all) {
            assertTrue(rig.tractors.requestMode(TractorCommandOrigin.SERVER, rig.handle(rig.source), emitter,
                    TractorMode.HOLD, TractorAim.BORESIGHT, Optional.empty(), Optional.empty(), rig.world.tick())
                    .isApplied());
        }
        rig.ticks(80);
        assertEquals(12, rig.tractors.linkCount(), rig.events.toString());
    }

    @Test
    @DisplayName("the group row says what its beams pull, what holding her takes, and how long until the help fires")
    void theGroupRowCountsItsBeamsAndItsSync() {
        TractorWorld rig = new TractorWorld();
        helpers(rig);
        rig.press(TractorMode.HOLD);
        // The beam's cap is known once it has been solved: the tick after it latched.
        rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
        rig.world.setVelocities(rig.target, WorldVector.ZERO, WorldVector.ZERO);
        rig.tick();
        List<dev.voidcraft.domain.tractor.TractorViews.Group> one =
                rig.tractors.groupsOf(rig.source, rig.world.tick());
        assertEquals(1, one.size(), "one hull held is one group");
        dev.voidcraft.domain.tractor.TractorViews.Group lead = one.get(0);
        assertEquals(sampleAt(rig, TractorWorld.EMITTER_CELL).groupId(), lead.id(), "the number its emitters carry");
        assertEquals(rig.target, lead.target());
        assertEquals(TractorMode.HOLD, lead.mode());
        assertTrue(lead.forceNewtons() > 0.0, "one latched beam pulls");
        assertEquals(0, lead.syncTicks(), "no help called yet");
        assertTrue(rig.tractors.groupsOf(rig.target, rig.world.tick()).isEmpty(), "the held hull runs no group");

        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        List<Integer> syncs = new ArrayList<>();
        double need = 0.0;
        Runner runner = new Runner();
        for (int tick = 0; tick < 400 && rig.tractors.linkCount() < 3; tick++) {
            runner.step(rig, heard);
            dev.voidcraft.domain.tractor.TractorViews.Group now =
                    rig.tractors.groupsOf(rig.source, rig.world.tick()).get(0);
            need = Math.max(need, now.needNewtons());
            if (now.syncTicks() > 0) {
                syncs.add(now.syncTicks());
            }
        }
        assertEquals(3, rig.tractors.linkCount(), "help came in: " + rig.events);
        rig.world.setVelocities(rig.source, WorldVector.ZERO, WorldVector.ZERO);
        rig.world.setVelocities(rig.target, WorldVector.ZERO, WorldVector.ZERO);
        rig.tick();
        assertTrue(need > 0.0, "holding a hull that pulls away takes force");
        assertFalse(syncs.isEmpty(), "while called help charged, the row said how long until it fires");
        for (int i = 1; i < syncs.size(); i++) {
            // Each call opens its own sync: it counts down to its last tick, and only then may the next one open.
            assertTrue(syncs.get(i) == syncs.get(i - 1) - 1 || syncs.get(i - 1) == 1,
                    "each sync counts down a tick a tick: " + syncs);
        }
        dev.voidcraft.domain.tractor.TractorViews.Group three = rig.tractors.groupsOf(rig.source, rig.world.tick())
                .get(0);
        assertEquals(0, three.syncTicks(), "they fired: no sync is open");
        assertTrue(three.forceNewtons() > 2.5 * lead.forceNewtons(), "three beams pull about three times one: "
                + three.forceNewtons() + " against " + lead.forceNewtons());
    }
}
