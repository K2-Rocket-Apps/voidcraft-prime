package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.model.damage.DamageOrigin;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.DamageHit;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.telemetry.CausalConsumer;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.telemetry.CausalSeverity;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Stage 10 of the pipeline: the causal record a committed plan leaves behind. Presentation is a
 * consumer of this record, which is what makes feedback derive from a committed outcome rather
 * than from a speculative client effect.
 */
class DamageCausalTest {

    private static final WorldPoint CENTRE = new WorldPoint(0.5, 0.5, 0.5);

    @Test
    void committedJournalOutcomesRetainTypedAttackerWithoutPublishingADenial() {
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        DamageFixture.Fixture fx = DamageFixture.withJournal(journal);
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        DamageHit basic = DamageFixture.ray(
                fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 1);
        DamageProvenance provenance = DamageProvenance.automation(
                new ActorKey(41L), new ShipKey(42L));
        DamageHit attributed = new DamageHit(basic.ship(), basic.frameVersion(),
                basic.impact(), basic.incoming(), basic.energy(), basic.shieldAbsorbCap(),
                basic.bypassPermille(), basic.kind(), basic.blastRadiusCells(),
                basic.maxTravelCells(), basic.causeRef(), basic.sequence(),
                Optional.of(provenance));

        DamagePlan plan = fx.commands().resolve(DamageOrigin.SERVER, attributed).orElseThrow();
        fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(4L)).orElseThrow();

        List<CausalEntry> entries = journal.details(fx.handle().ship());
        assertEquals(Optional.of(provenance),
                ((CausalOutcome.WeaponHit) entries.get(0).outcome()).provenance());
        assertEquals(Optional.of(provenance),
                ((CausalOutcome.DamageCommit) entries.get(1).outcome()).provenance());
    }

    @Test
    @DisplayName("a commit writes WEAPON_HIT then DAMAGE_COMMIT, carrying the hit's own cause")
    void commitWritesBothEntries() {
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        DamageFixture.Fixture fx = DamageFixture.withJournal(journal);
        for (int x = 0; x < 3; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, CENTRE, new WorldVector(1, 0, 0), 3))
                .orElseThrow();
        assertTrue(journal.details(fx.handle().ship()).isEmpty(), "resolve must journal nothing");

        fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(4L)).orElseThrow();
        List<CausalEntry> entries = journal.details(fx.handle().ship());
        assertEquals(2, entries.size());
        CausalEntry weaponHit = entries.stream()
                .filter(entry -> entry.kind() == CausalKind.WEAPON_HIT)
                .findFirst().orElseThrow();
        CausalEntry damageCommit = entries.stream()
                .filter(entry -> entry.kind() == CausalKind.DAMAGE_COMMIT)
                .findFirst().orElseThrow();
        // The hit's provenance token reaches the record; it is not replaced by a synthetic label.
        assertEquals("golden-1", weaponHit.causeRef());
        assertEquals("golden-1", damageCommit.causeRef());
        assertTrue(weaponHit.sequence() < damageCommit.sequence(), "hit is recorded before commit");
        assertEquals(new TickStamp(4L), weaponHit.tick());
        assertEquals(
                Optional.of(BlockRegion.between(new BlockCell(0, 0, 0), new BlockCell(2, 0, 0))),
                damageCommit.region());

        CausalOutcome.WeaponHit hitOutcome = (CausalOutcome.WeaponHit) weaponHit.outcome();
        assertEquals(1L, hitOutcome.sequence());
        assertEquals(3, hitOutcome.incoming());
        assertEquals(3, hitOutcome.residual());
        CausalOutcome.DamageCommit commitOutcome =
                (CausalOutcome.DamageCommit) damageCommit.outcome();
        assertEquals(3, commitOutcome.mutationUnits());
        assertEquals(PartitionVerdict.CONNECTED, commitOutcome.partition());
        assertEquals(3, commitOutcome.dirtyCells());

        // Presentation and crew tasks are declared consumers, so feedback and damage-control work
        // both read a committed outcome rather than a client's guess.
        assertTrue(weaponHit.consumers().contains(CausalConsumer.PRESENTATION));
        assertTrue(weaponHit.consumers().contains(CausalConsumer.TASK));
        assertTrue(damageCommit.consumers().contains(CausalConsumer.PRESENTATION));
        assertTrue(damageCommit.consumers().contains(CausalConsumer.TASK));
    }

    @Test
    @DisplayName("a severed or inconclusive observation is recorded as a warning, not as routine")
    void severedIsAWarning() {
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        DamageFixture.Fixture fx = DamageFixture.withJournal(journal);
        for (int x = 0; x < 3; x++) {
            fx.hull().put(new BlockCell(x, 0, 0), DamageFixture.THIN);
        }
        DamagePlan plan = fx.commands().resolve(
                DamageOrigin.SERVER,
                DamageFixture.ray(fx.handle(), 1L, new WorldPoint(1.5, 0.5, 0.5), 1)).orElseThrow();
        assertEquals(PartitionVerdict.DISCONNECTED, plan.partition());
        fx.commands().commit(DamageOrigin.SERVER, plan, new TickStamp(1L)).orElseThrow();
        CausalEntry damageCommit = journal.details(fx.handle().ship()).stream()
                .filter(entry -> entry.kind() == CausalKind.DAMAGE_COMMIT)
                .findFirst().orElseThrow();
        assertEquals(CausalSeverity.WARNING, damageCommit.severity());
    }

    @Test
    @DisplayName("a refused hit leaves no causal record at all")
    void refusalsAreNotRecordedAsHits() {
        BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        DamageFixture.Fixture fx = DamageFixture.withJournal(journal);
        fx.hull().put(new BlockCell(0, 0, 0), DamageFixture.THIN);
        assertFalse(fx.commands().resolve(
                DamageOrigin.CLIENT, DamageFixture.ray(fx.handle(), 1L, CENTRE, 4)).isAvailable());
        assertTrue(journal.details(fx.handle().ship()).isEmpty());
        assertEquals(0L, journal.droppedFacts());
    }
}
