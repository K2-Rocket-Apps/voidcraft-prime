package dev.voidcraft.domain.iff;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.BelievedField;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.SweepFixtures;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.ContactSource;
import dev.voidcraft.model.damage.DamageIngress;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockCycle;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.sensor.ContactCause;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.DisclosedValue;
import dev.voidcraft.model.sensor.EmissionProfile;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #224: a contact's believed relation, decided from what the observer's ship could actually
 * know and disclosed through the real sweep and reduction.
 */
class IffAssessorTest {

    private static final ShipKey US = SweepFixtures.OBSERVER_SHIP;
    private static final ShipKey THEM = SweepFixtures.TARGET_SHIP;
    private static final ShipKey BYSTANDER = SweepFixtures.ALLY_SHIP;

    /** The two assessors' shared scene: a seat on each ship, and the registries they read. */
    private static final class Board {

        final SweepFixtures.World fixture = new SweepFixtures.World();
        final LockRegistry locks = new LockRegistry(LockTuning.DEFAULT);
        final TargetDesignationRegistry designations = new TargetDesignationRegistry();
        final Map<ActorKey, String> teams = new HashMap<>();
        final ObserverContext ours = SweepFixtures.observer(1L, US, SweepFixtures.tactical());
        final ObserverContext theirs = SweepFixtures.observer(2L, THEM, SweepFixtures.tactical());
        final IffAssessor iff;

        Board(IffTuning tuning) {
            fixture.ledger.register(ours);
            fixture.ledger.register(theirs);
            iff = new IffAssessor(fixture.ledger, locks, designations, () -> Map.copyOf(teams), tuning);
            fixture.relations = iff;
        }

        Board() {
            this(IffTuning.DEFAULTS);
        }

        IffRelation assessed(long tick) {
            iff.refresh(new TickStamp(tick));
            return iff.assess(THEM, US);
        }

        void lock(LockState state, long tick) {
            TickStamp at = new TickStamp(tick);
            locks.put(new LockRecord(theirs.id(), US, new ContactToken(7L),
                    new LockCycle(state, state == LockState.LOCKED ? 1000 : 500, 0,
                            state == LockState.BROKEN ? 20 : 0),
                    0, 0, Optional.empty(), LockCause.PROGRESS, at, at, 1L));
        }

        /** Two ships in range of each other, each with a survey array, each seeing the other. */
        void inSight() {
            SweepFixtures.surveyArray(fixture.registry, US, SensorMode.ACTIVE);
            // Facing back down the line toward us: the fixture's own survey array looks north, which
            // from the other ship is away from us.
            SweepFixtures.install(fixture.registry, THEM, SensorTypes.SURVEY_ARRAY, new BlockCell(0, 0, -4),
                    new ModelVector(0, 0, 1), new ComponentHealth(100, 100),
                    Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.ACTIVE)));
            SweepFixtures.equipTarget(fixture.registry, THEM);
            fixture.shields.put(THEM, SweepFixtures.shields(THEM));
            fixture.world.at(US, new WorldPoint(0, 64, 0));
            fixture.world.at(THEM, new WorldPoint(0, 64, -200));
            fixture.world.present(SweepFixtures.candidate(US, new WorldPoint(0, 64, 0), EmissionProfile.SILENT));
            fixture.world.present(SweepFixtures.candidate(THEM, new WorldPoint(0, 64, -200), EmissionProfile.SILENT));
        }

        /** Refreshes, then sweeps, one tick at a time: the production order. */
        void run(long from, int ticks) {
            for (long tick = from; tick < from + ticks; tick++) {
                iff.refresh(new TickStamp(tick));
                fixture.sweep.tick(new TickStamp(tick));
            }
        }

        Optional<ContactRecord> ourContact() {
            return fixture.ledger.knowledgeOf(ours.id()).orElseThrow().of(THEM);
        }

        Optional<IffRelation> disclosed() {
            return disclosedIn(ourContact().orElseThrow());
        }
    }

    static Optional<IffRelation> disclosedIn(ContactRecord record) {
        for (BelievedField field : record.believed()) {
            if (field.field() == KnowledgeField.IFF_RELATION) {
                return IffRelation.of((DisclosedValue.Bucket) field.value());
            }
        }
        return Optional.empty();
    }

    static DamageRequest shot(ShipKey from, ShipKey at) {
        return new DamageRequest(
                new ShipHandle(at, ShipEpoch.INITIAL), 1L,
                WorldPoint.ORIGIN, new WorldPoint(0, 0, 1), Optional.empty(),
                10, 100, DamageKind.RAY, DamageIngress.PRIMARY, 0, 16, "iff-test", 1L,
                Optional.of(DamageProvenance.automation(new ActorKey(99L), from)));
    }

    /** A collision's secondary, the one collision damage that can be submitted as an ordinary request. */
    static DamageRequest rammed(ShipKey from, ShipKey at) {
        ContactSource contact = ContactSource.ship(new DimensionKey("minecraft", "overworld"),
                new ShipHandle(from, ShipEpoch.INITIAL), ContactSource.Responsibility.OTHER);
        return new DamageRequest(
                new ShipHandle(at, ShipEpoch.INITIAL), 1L,
                WorldPoint.ORIGIN, new WorldPoint(0, 0, 1), Optional.empty(),
                10, 100, DamageKind.SECONDARY_BLAST, DamageIngress.INTERNAL_SECONDARY, 1, 0, "iff-test", 1L,
                Optional.of(DamageProvenance.collision(contact)));
    }

    @Test
    @DisplayName("Issue #680: a ram alone is not an attack by default, and is one when the tuning says so")
    void aCollisionAloneIsNotAnAttackByDefault() {
        Board board = new Board();
        board.iff.onDamageSubmitted(rammed(THEM, US), new TickStamp(1L));
        assertEquals(0, board.iff.rememberedAttacks(), "two hulls touching is not a crew firing");
        assertEquals(IffRelation.NEUTRAL, board.assessed(1L));
        assertTrue(board.iff.attacksSince(0L).isEmpty(), "Return Fire has nothing to answer");

        Board opted = new Board(new IffTuning(1200L, 16, true));
        opted.iff.onDamageSubmitted(rammed(THEM, US), new TickStamp(1L));
        assertEquals(1, opted.iff.rememberedAttacks(), "the owner may count a ram as an attack");
        assertEquals(IffRelation.HOSTILE, opted.assessed(1L));
    }

    @Test
    @DisplayName("environmental damage creates no fabricated attacker-victim relationship")
    void environmentalDamageIsNotRememberedAsAShipAttack() {
        Board board = new Board();
        DamageRequest environmental = new DamageRequest(
                new ShipHandle(THEM, ShipEpoch.INITIAL), 1L,
                WorldPoint.ORIGIN, new WorldPoint(0, 0, 1), Optional.empty(),
                10, 100, DamageKind.BLAST, DamageIngress.PRIMARY, 1, 0,
                "minecraft:explosion", 1L, Optional.of(DamageProvenance.environment()));

        board.iff.onDamageSubmitted(environmental, new TickStamp(1L));

        assertEquals(IffRelation.NEUTRAL, board.assessed(1L));
    }

    @Nested
    @DisplayName("the assessment")
    class Assessment {

        @Test
        @DisplayName("a ship that has done nothing is neutral")
        void nothingIsNeutral() {
            assertEquals(IffRelation.NEUTRAL, new Board().assessed(1L));
        }

        @Test
        @DisplayName("a lock that can guide makes its holder's ship hostile; one still acquiring, suspect")
        void aGuidingLockIsHostile() {
            for (LockState state : new LockState[] {LockState.LOCKED, LockState.DEGRADED}) {
                Board board = new Board();
                board.lock(state, 1L);
                assertEquals(IffRelation.HOSTILE, board.assessed(1L), state + " can guide a weapon onto us");
            }
            Board acquiring = new Board();
            acquiring.lock(LockState.ACQUIRING, 1L);
            assertEquals(
                    IffRelation.SUSPECT,
                    acquiring.assessed(1L),
                    "aimed at us, not yet able to guide anything");
        }

        @Test
        @DisplayName("crews on different teams that have done nothing are neutral, not hostile")
        void differentTeamsAreNeutral() {
            Board board = new Board();
            board.teams.put(board.ours.actor(), "blue");
            board.teams.put(board.theirs.actor(), "red");
            assertEquals(IffRelation.NEUTRAL, board.assessed(1L));
        }

        @Test
        @DisplayName("a broken lock paints nothing, and the view follows the registry the next refresh")
        void aBrokenLockIsNotHostile() {
            Board board = new Board();
            board.lock(LockState.LOCKED, 1L);
            assertEquals(IffRelation.HOSTILE, board.assessed(1L));
            board.lock(LockState.BROKEN, 2L);
            assertEquals(IffRelation.NEUTRAL, board.assessed(2L));
            board.locks.remove(board.theirs.id(), US);
            assertEquals(IffRelation.NEUTRAL, board.assessed(3L));
        }

        @Test
        @DisplayName("a lock on somebody else is not a lock on us")
        void aLockIsPerVictim() {
            Board board = new Board();
            board.lock(LockState.LOCKED, 1L);
            board.iff.refresh(new TickStamp(1L));
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(THEM, BYSTANDER));
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(US, THEM), "being painted is not painting");
        }

        @Test
        @DisplayName("a hit is remembered as hostile for the attack memory, then forgotten")
        void anAttackExpires() {
            Board board = new Board(new IffTuning(100L, 16));
            board.iff.onDamageSubmitted(shot(THEM, US), new TickStamp(10L));
            assertEquals(IffRelation.HOSTILE, board.assessed(10L));
            assertEquals(IffRelation.HOSTILE, board.assessed(110L), "still inside the memory");
            assertEquals(IffRelation.NEUTRAL, board.assessed(111L), "one tick past it");
            assertEquals(0, board.iff.rememberedAttacks(), "an expired attack is dropped, not just ignored");
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(US, THEM), "the victim did not attack anyone");
        }

        @Test
        @DisplayName("a hit with no named shooter, or on one's own hull, is not remembered")
        void anonymousAndSelfHitsAreIgnored() {
            Board board = new Board();
            board.iff.onDamageSubmitted(shot(US, US), new TickStamp(1L));
            DamageRequest anonymous = new DamageRequest(
                    new ShipHandle(US, ShipEpoch.INITIAL), 1L,
                    WorldPoint.ORIGIN, new WorldPoint(0, 0, 1), Optional.empty(),
                    10, 100, DamageKind.RAY, DamageIngress.PRIMARY, 0, 16, "iff-test", 1L);
            board.iff.onDamageSubmitted(anonymous, new TickStamp(1L));
            assertEquals(0, board.iff.rememberedAttacks());
            assertEquals(IffRelation.NEUTRAL, board.assessed(1L));
        }

        @Test
        @DisplayName("attack memory is capped, and the stalest attacker is the one forgotten")
        void attackMemoryIsBounded() {
            Board board = new Board(new IffTuning(10_000L, 3));
            for (long attacker = 1; attacker <= 5; attacker++) {
                board.iff.onDamageSubmitted(shot(new ShipKey(1000L + attacker), US), new TickStamp(attacker));
            }
            assertEquals(3, board.iff.rememberedAttacks());
            board.iff.refresh(new TickStamp(6L));
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(new ShipKey(1001L), US), "forgotten first");
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(new ShipKey(1002L), US));
            assertEquals(IffRelation.HOSTILE, board.iff.assess(new ShipKey(1005L), US));
            // A renewed attack is young again, so it survives the next overflow.
            board.iff.onDamageSubmitted(shot(new ShipKey(1003L), US), new TickStamp(7L));
            board.iff.onDamageSubmitted(shot(new ShipKey(1006L), US), new TickStamp(8L));
            board.iff.refresh(new TickStamp(8L));
            assertEquals(IffRelation.HOSTILE, board.iff.assess(new ShipKey(1003L), US));
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(new ShipKey(1004L), US));
            assertEquals(3, board.iff.rememberedAttacks());
        }

        @Test
        @DisplayName("crews on one scoreboard team are friendly, and that outranks conduct")
        void aSharedTeamIsFriendly() {
            Board board = new Board();
            board.teams.put(board.ours.actor(), "blue");
            board.teams.put(board.theirs.actor(), "blue");
            board.lock(LockState.LOCKED, 1L);
            board.iff.onDamageSubmitted(shot(THEM, US), new TickStamp(1L));
            assertEquals(IffRelation.FRIENDLY, board.assessed(1L), "a stray friendly round is not a defection");
            board.teams.put(board.theirs.actor(), "red");
            assertEquals(IffRelation.HOSTILE, board.assessed(2L), "a different team is judged on conduct");
            board.teams.remove(board.theirs.actor());
            board.locks.remove(board.theirs.id(), US);
            board.iff.onDamageSubmitted(shot(BYSTANDER, THEM), new TickStamp(3L));
            assertEquals(IffRelation.HOSTILE, board.assessed(3L), "the earlier hit on us is still remembered");
        }

        @Test
        @DisplayName("an uncrewed ship has no allegiance, so it is judged on conduct alone")
        void anUncrewedShipHasNoTeam() {
            Board board = new Board();
            board.teams.put(board.ours.actor(), "blue");
            board.iff.refresh(new TickStamp(1L));
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(BYSTANDER, US));
        }
    }

    @Nested
    @DisplayName("through the real sweep and reduction")
    class Pipeline {

        /** Sweeps until the observer's contact on the other ship has classified, and returns the tick. */
        private long classify(Board board, long from) {
            for (long tick = from; tick < from + 400L; tick++) {
                board.run(tick, 1);
                if (board.ourContact().map(record -> record.tier().atLeast(ScanTier.BETTER)).orElse(false)) {
                    return tick + 1;
                }
            }
            throw new AssertionError("the contact never classified: " + board.ourContact());
        }

        @Test
        @DisplayName("the relation is withheld until the contact classifies, then disclosed as neutral")
        void withheldBelowBetter() {
            Board board = new Board();
            board.inSight();
            boolean sawShallow = false;
            for (long tick = 1L; tick < 400L; tick++) {
                board.run(tick, 1);
                Optional<ContactRecord> contact = board.ourContact();
                if (contact.isEmpty()) {
                    continue;
                }
                if (contact.get().tier().atLeast(ScanTier.BETTER)) {
                    assertEquals(Optional.of(IffRelation.NEUTRAL), board.disclosed());
                    assertTrue(sawShallow, "the contact should have been held shallow before it classified");
                    return;
                }
                sawShallow = true;
                assertEquals(Optional.empty(), board.disclosed(),
                        "a " + contact.get().tier() + " contact must not carry a relation");
            }
            throw new AssertionError("the contact never classified");
        }

        @Test
        @DisplayName("a crew that designates us reads suspect, hostile once it locks, and neutral once it lets go")
        void designateThenLock() {
            Board board = new Board();
            board.inSight();
            long tick = classify(board, 1L);
            ContactRecord theirView = board.fixture.ledger.knowledgeOf(board.theirs.id()).orElseThrow()
                    .of(US).orElseThrow(() -> new AssertionError("the other crew never saw us"));
            board.designations.designate(board.theirs.id(),
                    new TargetDesignation(theirView.token(), OptionalInt.empty(), new TickStamp(tick)));
            board.run(tick, 60);
            assertEquals(Optional.of(IffRelation.SUSPECT), board.disclosed());

            // A designation resolved against a track its crew has lost aims at nothing.
            TickStamp lostAt = new TickStamp(tick + 60);
            board.fixture.ledger.knowledgeOf(board.theirs.id()).orElseThrow()
                    .apply(US, ContactCause.TARGET_UNLOADED, lostAt);
            board.iff.refresh(lostAt);
            assertEquals(IffRelation.NEUTRAL, board.iff.assess(THEM, US));

            board.lock(LockState.LOCKED, tick + 60);
            board.run(tick + 60, 60);
            assertEquals(Optional.of(IffRelation.HOSTILE), board.disclosed());

            board.locks.remove(board.theirs.id(), US);
            board.designations.clear(board.theirs.id());
            board.run(tick + 120, 60);
            assertEquals(Optional.of(IffRelation.NEUTRAL), board.disclosed());
        }

        @Test
        @DisplayName("a crew that fired on us reads hostile; a crew on our team reads friendly")
        void attackedAndAllied() {
            Board board = new Board();
            board.inSight();
            long tick = classify(board, 1L);
            board.iff.onDamageSubmitted(shot(THEM, US), new TickStamp(tick));
            board.run(tick, 60);
            assertEquals(Optional.of(IffRelation.HOSTILE), board.disclosed());

            board.teams.put(board.ours.actor(), "blue");
            board.teams.put(board.theirs.actor(), "blue");
            board.run(tick + 60, 60);
            assertEquals(Optional.of(IffRelation.FRIENDLY), board.disclosed());
        }

        @Test
        @DisplayName("a contact held deep keeps a current relation while only a shallower array can see it")
        void aDeepHeldContactIsRefreshedOnTheSkipPath() {
            Board board = new Board();
            board.inSight();
            SweepFixtures.searchArray(board.fixture.registry, US, SensorMode.ACTIVE);
            ComponentRecord survey = board.fixture.registry.recordsOf(US).stream()
                    .filter(record -> record.typeId().equals(SensorTypes.SURVEY_ARRAY)).findFirst().orElseThrow();
            long tick = 1L;
            for (; tick < 600L; tick++) {
                board.run(tick, 1);
                if (board.ourContact().map(record -> record.tier() == ScanTier.DEEP).orElse(false)) {
                    break;
                }
            }
            assertEquals(ScanTier.DEEP, board.ourContact().orElseThrow().tier(), "the survey array analyses it");
            assertEquals(Optional.of(IffRelation.NEUTRAL), board.disclosed());
            // Only the search array can look now, and it cannot analyse: every return it earns is
            // shallower than the deep reading held, and is skipped.
            board.fixture.power.shed(survey.key());
            board.lock(LockState.LOCKED, tick);
            int skipped = 0;
            for (long step = tick + 1; step < tick + 60L; step++) {
                board.iff.refresh(new TickStamp(step));
                skipped += board.fixture.sweep.tick(new TickStamp(step)).observationsSkipped();
            }
            assertTrue(skipped > 0, "the search array's returns should have been skipped against the deep reading");
            assertEquals(ScanTier.DEEP, board.ourContact().orElseThrow().tier(), "the deep reading is kept");
            assertEquals(Optional.of(IffRelation.HOSTILE), board.disclosed(),
                    "and its relation is current, not the one it carried when the survey array last looked");
        }

        @Test
        @DisplayName("the two crews' beliefs about each other are independent")
        void beliefIsPerObserverShip() {
            Board board = new Board();
            board.inSight();
            long tick = classify(board, 1L);
            board.iff.onDamageSubmitted(shot(THEM, US), new TickStamp(tick));
            board.run(tick, 120);
            assertEquals(Optional.of(IffRelation.HOSTILE), board.disclosed());
            ContactRecord theirView = board.fixture.ledger.knowledgeOf(board.theirs.id()).orElseThrow()
                    .of(US).orElseThrow();
            assertTrue(theirView.tier().atLeast(ScanTier.BETTER), "the shooter classified us too");
            assertEquals(Optional.of(IffRelation.NEUTRAL), disclosedIn(theirView),
                    "the shooter's victim has done nothing to the shooter");
        }
    }
}
