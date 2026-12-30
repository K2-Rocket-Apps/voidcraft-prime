package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.tractor.TractorGroupEvent;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorEmitterSample;
import dev.voidcraft.model.tractor.TractorGroupEventKind;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What the tractor system tells watchers of its emitters (tractor v2's wire): one sample per emitter, keyed by
 * its cell, and the group events a camera cuts on.
 */
class TractorEmitterSamplesTest {

    static int untilPhase(TractorWorld rig, TractorEmitterPhase phase, int limit) {
        for (int tick = 1; tick <= limit; tick++) {
            rig.tick();
            if (rig.tractors.emitterSamples(rig.source, rig.world.tick()).get(0).phase() == phase) {
                return tick;
            }
        }
        throw new AssertionError("never reached " + phase + " in " + limit + " ticks: "
                + rig.tractors.emitterSamples(rig.source, rig.world.tick()));
    }

    @Test
    @DisplayName("an idle ship is not published, and its emitter reads cold at its own cell")
    void idleIsCold() {
        TractorWorld rig = new TractorWorld();
        rig.tick();
        assertTrue(rig.tractors.emitterShips().isEmpty());
        List<TractorEmitterSample> samples = rig.tractors.emitterSamples(rig.source, rig.world.tick());
        assertEquals(1, samples.size());
        assertEquals(TractorWorld.EMITTER_CELL, samples.get(0).cell());
        assertEquals(TractorEmitterPhase.COLD, samples.get(0).phase());
        assertEquals(1, samples.get(0).grade(), "the fixture emitter is standard");
    }

    @Test
    @DisplayName("a held beam reads HOLDING with its mode; the group events name LATCH, then RELEASE")
    void holdThenRelease() {
        TractorWorld rig = new TractorWorld();
        List<TractorGroupEvent> heard = new ArrayList<>();
        rig.tractors.addGroupHook(heard::add);
        assertTrue(rig.command(TractorMode.HOLD).isApplied());
        untilPhase(rig, TractorEmitterPhase.HOLDING, 400);

        TractorEmitterSample held = rig.tractors.emitterSamples(rig.source, rig.world.tick()).get(0);
        assertEquals(TractorMode.HOLD, held.mode());
        assertTrue(held.groupId() > 0, "a beam is always in a group");
        assertTrue(rig.tractors.emitterShips().contains(rig.source));
        TractorGroupEvent latch = heard.stream().filter(e -> e.kind() == TractorGroupEventKind.LATCH)
                .findFirst().orElseThrow();
        assertEquals(Optional.of(rig.target), latch.target());
        assertEquals(Optional.of(TractorWorld.EMITTER_CELL), latch.lead());
        assertEquals(List.of(TractorWorld.EMITTER_CELL), latch.members());

        rig.command(TractorMode.RELEASE);
        rig.tick();
        TractorGroupEvent release = heard.get(heard.size() - 1);
        assertEquals(TractorGroupEventKind.RELEASE, release.kind());
        assertTrue(release.members().isEmpty(), "nothing holds her after a release");
        assertTrue(release.reason().isPresent());
    }

    @Test
    @DisplayName("a disabled emitter reads OFFLINE")
    void disabledIsOffline() {
        TractorWorld rig = new TractorWorld();
        var record = rig.registry.get(rig.emitter, rig.source).orElseThrow();
        rig.registry.update(record.key(), rig.source, record.revision(), record.health(),
                ComponentOperatingState.INOPERATIVE, record.extension(), ComponentCause.EXPLICIT_MUTATION,
                rig.world.tick());
        assertEquals(TractorEmitterPhase.OFFLINE,
                rig.tractors.emitterSamples(rig.source, rig.world.tick()).get(0).phase());
    }
}
