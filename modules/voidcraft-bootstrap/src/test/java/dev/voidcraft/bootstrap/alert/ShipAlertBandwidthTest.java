package dev.voidcraft.bootstrap.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.alert.ShipAlertPacket;
import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.model.alert.ShipAlertBook;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.alert.ShipAlertCoordinator;
import dev.voidcraft.replication.alert.ShipAlertProjector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161's bandwidth measurement: one ship with every alert source firing every tick for a
 * minute, delivered through the real {@link ShipAlertCoordinator} and encoded as real
 * {@link ShipAlertPacket}s, held to ADR-0003 D5's per-observer budgets.
 *
 * <p>The saturation run is deliberately worse than any engagement: every raisable kind is raised
 * several times a tick with changing subjects and levels, and every condition kind is replaced
 * every four ticks with a subject set that grows past {@link ShipAlertBook#MAX_HELD_SUBJECTS} and
 * shrinks again, so every consideration sees a changed count and the interval gate is the only
 * thing limiting deliveries. Bytes are counted as the Fabric play channel frames them —
 * {@link #FRAME_OVERHEAD_BYTES} on top of the payload — before compression and encryption, which
 * only shrink or preserve them.
 *
 * <p>The run also checks the disclosure rule end to end on the decoded wire form: a seat only
 * receives kinds relevant to its role's domains in {@link StationPermissions#standard()}, and an
 * unseated observer never receives a subject.
 */
class ShipAlertBandwidthTest {

    private static final int TICKS_PER_SECOND = 20;
    private static final int SECONDS = 60;
    private static final int TICKS = TICKS_PER_SECOND * SECONDS;
    private static final int RAISES_PER_KIND_PER_TICK = 9;
    private static final int CONDITION_PERIOD_TICKS = 4;
    private static final int MAX_DELIVERIES_PER_SECOND =
            TICKS_PER_SECOND / BridgeReadoutCadence.MIN_PUBLISH_INTERVAL_TICKS;
    private static final ShipKey SHIP = new ShipKey(7L);

    /**
     * What one delivery costs beyond its payload on a vanilla 1.20.1 play connection: a frame
     * length varint (at most three bytes for anything under 2 MiB), the compression header's
     * data-length varint (one byte, zero, for a packet under the threshold), the custom-payload
     * packet id varint (one byte) and the channel identifier as a string.
     */
    private static final int FRAME_OVERHEAD_BYTES = ShipAlertPacket.WIRE_OVERHEAD_BYTES;

    /** ADR-0003 D5's per-observer budgets, bytes; alerts are held to the strictest tier. */
    private record Tier(String id, int meanPerSecond, int p95PerSecond, int tickCeiling) {
    }

    private static final List<Tier> TIERS = List.of(
            new Tier("s-patrol", 8 * 1024, 24 * 1024, 16 * 1024),
            new Tier("l-capital", 24 * 1024, 64 * 1024, 16 * 1024));

    /**
     * Seated-only kinds Engineering is not relevant to. Point defense firing is also not Engineering's,
     * but it is announced to everyone aboard, so it may arrive — without a subject, which the
     * relevance check below asserts for every irrelevant entry.
     */
    private static final Set<ShipAlertKind> NOT_FOR_ENGINEERING = EnumSet.of(ShipAlertKind.TARGET_LOCK_LOST,
            ShipAlertKind.TORPEDO_INCOMING, ShipAlertKind.WEAPON_OVERHEATED, ShipAlertKind.JAMMING_DETECTED);
    private static final Set<ShipAlertKind> NOT_FOR_TACTICAL =
            EnumSet.of(ShipAlertKind.COOLANT_LOW, ShipAlertKind.REACTOR_WARNING);

    @Test
    @DisplayName("a minute of every alert source firing every tick stays inside ADR-0003's per-observer budgets")
    void saturationStaysInsideTheBudgets() {
        List<Seat> seats = crew();
        Recorder recorder = new Recorder(seats);
        ShipAlertSystem system = new ShipAlertSystem();
        ShipAlertCoordinator coordinator = new ShipAlertCoordinator();
        Map<ShipKey, List<ShipAlertProjector.Observer>> frame = frame(seats);

        for (int tick = 1; tick <= TICKS; tick++) {
            TickStamp stamp = new TickStamp(tick);
            burst(system, tick, stamp);
            if (tick % CONDITION_PERIOD_TICKS == 0) {
                system.replaceConditions(SHIP, conditions(tick), stamp);
            }
            recorder.tick = tick;
            coordinator.publish(ship -> system.view(ship, stamp), frame, tick, recorder);
        }

        long entriesDelivered = 0L;
        long deliveries = 0L;
        int worstTick = 0;
        for (int index = 0; index < seats.size(); index++) {
            Seat seat = seats.get(index);
            int[] perSecond = new int[SECONDS];
            int[] sendsPerSecond = new int[SECONDS];
            long total = 0L;
            for (int tick = 1; tick <= TICKS; tick++) {
                int bytes = recorder.bytes[index][tick];
                perSecond[(tick - 1) / TICKS_PER_SECOND] += bytes;
                sendsPerSecond[(tick - 1) / TICKS_PER_SECOND] += recorder.sends[index][tick];
                total += bytes;
                worstTick = Math.max(worstTick, bytes);
            }
            int mean = (int) (total / SECONDS);
            int p95 = percentile95(perSecond);
            int maxSends = Arrays.stream(sendsPerSecond).max().orElse(0);
            int observerDeliveries = Arrays.stream(sendsPerSecond).sum();
            deliveries += observerDeliveries;
            entriesDelivered += recorder.entries[index];
            System.out.println(String.format(Locale.ROOT,
                    "issue-161 alert observer=%s scope=%s deliveries=%d maxDeliveriesPerSecond=%d"
                            + " meanBytesPerSecond=%d p95BytesPerSecond=%d maxDeliveryBytes=%d entriesDelivered=%d",
                    seat.name(), seat.observer().scope(), observerDeliveries, maxSends, mean, p95,
                    recorder.maxDelivery[index], recorder.entries[index]));
            assertTrue(maxSends <= MAX_DELIVERIES_PER_SECOND,
                    seat.name() + " received " + maxSends + " deliveries in one second");
            assertTrue(observerDeliveries > 0, seat.name() + " was never delivered anything");
            for (Tier tier : TIERS) {
                assertTrue(mean < tier.meanPerSecond(), tier.id() + ": " + seat.name() + " mean is " + mean + " B/s");
                assertTrue(p95 < tier.p95PerSecond(), tier.id() + ": " + seat.name() + " p95 is " + p95 + " B/s");
            }
        }
        System.out.println(String.format(Locale.ROOT,
                "issue-161 alert saturation ticks=%d observers=%d frameOverheadBytes=%d worstTickBytes=%d"
                        + " tickCeiling=%d peakLive=%d maxLiveAlerts=%d raisedOccurrences=%d heldOverflow=%d"
                        + " deliveries=%d entriesDelivered=%d maxRolledUp=%d maxCountSeen=%d clears=%d",
                TICKS, seats.size(), FRAME_OVERHEAD_BYTES, worstTick, TIERS.get(0).tickCeiling(), system.peakLive(),
                ShipAlertBook.MAX_LIVE_ALERTS, system.raisedOccurrences(), system.heldOverflow(), deliveries,
                entriesDelivered, recorder.maxRolledUp, recorder.maxCount, recorder.clears));
        for (Tier tier : TIERS) {
            assertTrue(worstTick < tier.tickCeiling(), tier.id() + ": worst single tick is " + worstTick + " B");
        }
        assertTrue(worstTick <= ShipAlertPacket.MAX_ENCODED_BYTES + FRAME_OVERHEAD_BYTES);
        assertTrue(system.peakLive() <= ShipAlertBook.MAX_LIVE_ALERTS, "peak live " + system.peakLive());
        assertEquals((long) TICKS * RAISABLE.size() * RAISES_PER_KIND_PER_TICK, system.raisedOccurrences());
        assertTrue(entriesDelivered < system.raisedOccurrences(), "aggregation folds occurrences into entries");
        assertTrue(system.heldOverflow() > 0L, "the run drives condition subjects past the per-kind cap");
        assertTrue(recorder.maxRolledUp > 0, "the Captain and the HUD are routed more than one projection holds");
        assertEquals(0, recorder.clears, "a frame that never changes never clears anyone");
    }

    @Test
    @DisplayName("steady conditions deliver once, then nothing, until a reconnect re-delivers the current picture")
    void steadyConditionsAreChangeOnly() {
        List<Seat> seats = crew();
        Recorder recorder = new Recorder(seats);
        ShipAlertSystem system = new ShipAlertSystem();
        ShipAlertCoordinator coordinator = new ShipAlertCoordinator();
        Map<ShipKey, List<ShipAlertProjector.Observer>> frame = frame(seats);
        List<ShipAlertCondition> steady = conditions(CONDITION_PERIOD_TICKS);

        int first = 0;
        int later = 0;
        for (int tick = 1; tick <= 401; tick++) {
            TickStamp stamp = new TickStamp(tick);
            system.replaceConditions(SHIP, steady, stamp);
            recorder.tick = tick;
            int sent = coordinator.publish(ship -> system.view(ship, stamp), frame, tick, recorder);
            if (tick == 1) {
                first = sent;
            } else {
                later += sent;
            }
        }
        System.out.println(String.format(Locale.ROOT,
                "issue-161 alert steady firstTickDeliveries=%d deliveriesOverNext400Ticks=%d", first, later));
        assertEquals(seats.size(), first, "every observer receives the current picture at once");
        assertEquals(0, later, "held conditions that do not change are never re-sent");

        long reconnecting = seats.get(2).observer().id();
        coordinator.disconnect(reconnecting);
        TickStamp next = new TickStamp(402);
        system.replaceConditions(SHIP, steady, next);
        recorder.tick = 402;
        int afterReconnect = coordinator.publish(ship -> system.view(ship, next), frame, 402, recorder);
        assertEquals(1, afterReconnect, "only the reconnected observer is sent anything");
        assertEquals(1, recorder.sends[2][402]);
        assertEquals(1L, recorder.lastVersion[2], "a reconnect starts a fresh version sequence");
        assertEquals(0, recorder.clears);
    }

    // -------------------------------------------------------------------------------- driving

    private static final List<ShipAlertKind> RAISABLE =
            Arrays.stream(ShipAlertKind.values()).filter(ShipAlertKind::raisable).toList();

    /** Every raisable kind, several times, with subjects and levels that move every tick. */
    private static void burst(ShipAlertSystem system, int tick, TickStamp stamp) {
        for (ShipAlertKind kind : RAISABLE) {
            for (int each = 0; each < RAISES_PER_KIND_PER_TICK; each++) {
                AlertLevel level = AlertLevel.values()[1 + (tick + each) % 3];
                system.raise(SHIP, kind, subject(kind, tick * RAISES_PER_KIND_PER_TICK + each), level, stamp);
            }
        }
    }

    /** Every kind as a condition, with a subject set that grows past the held cap and shrinks. */
    private static List<ShipAlertCondition> conditions(int tick) {
        List<ShipAlertCondition> conditions = new ArrayList<>();
        int phase = tick / CONDITION_PERIOD_TICKS;
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            int subjects = kind.subjectType() == ShipAlertKind.SubjectType.NONE
                    ? 1
                    : 1 + (phase + kind.ordinal()) % (ShipAlertBook.MAX_HELD_SUBJECTS + 8);
            AlertLevel level = AlertLevel.values()[1 + (phase / 5 + kind.ordinal()) % 3];
            for (int each = 0; each < subjects; each++) {
                conditions.add(new ShipAlertCondition(kind, subject(kind, phase + each), level));
            }
        }
        return conditions;
    }

    private static Optional<ShipAlertSubject> subject(ShipAlertKind kind, int n) {
        return switch (kind.subjectType()) {
            case NONE -> Optional.empty();
            case REGION -> Optional.of(
                    ShipAlertSubject.region(ShieldRegion.values()[n % ShieldRegion.values().length]));
            case COMPONENT -> Optional.of(ShipAlertSubject.component(new ComponentKey(1L + n)));
            case CELL -> Optional.of(ShipAlertSubject.cell(new BlockCell(n, -n, n % 7)));
            case REACTOR -> Optional.of(ShipAlertSubject.reactor(new PowerNodeId(1L + n)));
            case NETWORK -> Optional.of(ShipAlertSubject.network(new PowerNetworkId(1L + n)));
            case CONNECTION -> Optional.of(ShipAlertSubject.connection(new ConnectionId(1L + n)));
        };
    }

    // ----------------------------------------------------------------------------------- crew

    private record Seat(String name, ShipAlertProjector.Observer observer) {
    }

    /** One seat per standard role, domains read from the standard table, plus two crew standing. */
    private static List<Seat> crew() {
        StationPermissions permissions = StationPermissions.standard();
        List<StationRole> roles = List.of(StationRoles.CAPTAIN, StationRoles.HELM, StationRoles.TACTICAL,
                StationRoles.ENGINEERING, StationRoles.SCIENCE, StationRoles.DAMAGE_CONTROL);
        List<Seat> seats = new ArrayList<>();
        long id = 1L;
        for (StationRole role : roles) {
            Set<CommandDomain> granted = EnumSet.noneOf(CommandDomain.class);
            for (CommandDomain domain : CommandDomain.values()) {
                if (permissions.allows(role, domain)) {
                    granted.add(domain);
                }
            }
            seats.add(new Seat(role.id(), new ShipAlertProjector.Observer(id++, true, granted)));
        }
        seats.add(new Seat("aboard-1", new ShipAlertProjector.Observer(id++, false, Set.of())));
        seats.add(new Seat("aboard-2", new ShipAlertProjector.Observer(id, false, Set.of())));
        return seats;
    }

    private static Map<ShipKey, List<ShipAlertProjector.Observer>> frame(List<Seat> seats) {
        Map<ShipKey, List<ShipAlertProjector.Observer>> frame = new LinkedHashMap<>();
        frame.put(SHIP, seats.stream().map(Seat::observer).toList());
        return frame;
    }

    // ------------------------------------------------------------------------------ recording

    /** Encodes every delivery, decodes it back, and checks what each seat was sent. */
    private static final class Recorder implements ShipAlertCoordinator.Sink {

        private final List<Seat> seats;
        private final int[][] bytes;
        private final int[][] sends;
        private final long[] entries;
        private final int[] maxDelivery;
        private final long[] lastVersion;
        private int tick;
        private int maxRolledUp;
        private int maxCount;
        private int clears;

        Recorder(List<Seat> seats) {
            this.seats = seats;
            this.bytes = new int[seats.size()][TICKS + 2];
            this.sends = new int[seats.size()][TICKS + 2];
            this.entries = new long[seats.size()];
            this.maxDelivery = new int[seats.size()];
            this.lastVersion = new long[seats.size()];
        }

        @Override
        public boolean send(long observerId, ShipKey ship, ShipAlertProjection projection) {
            int index = indexOf(observerId);
            ShipAlertPacket.Payload payload = ShipAlertPacket.Payload.projection(ship.value(), projection);
            int size = ShipAlertPacket.encodedBytes(payload) + FRAME_OVERHEAD_BYTES;
            ShipAlertProjection decoded = ShipAlertPacket.roundTrip(payload).projection().orElseThrow();
            assertEquals(projection, decoded, "the wire form equals what the coordinator sent");
            check(seats.get(index), decoded);
            bytes[index][tick] += size;
            sends[index][tick]++;
            entries[index] += decoded.entries().size();
            maxDelivery[index] = Math.max(maxDelivery[index], size);
            lastVersion[index] = decoded.stateVersion();
            maxRolledUp = Math.max(maxRolledUp, decoded.rolledUp());
            for (ShipAlertEntry entry : decoded.entries()) {
                maxCount = Math.max(maxCount, entry.count());
            }
            return true;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            bytes[indexOf(observerId)][tick] +=
                    ShipAlertPacket.encodedBytes(ShipAlertPacket.Payload.clear(ship.value())) + FRAME_OVERHEAD_BYTES;
            clears++;
            return true;
        }

        private int indexOf(long observerId) {
            for (int index = 0; index < seats.size(); index++) {
                if (seats.get(index).observer().id() == observerId) {
                    return index;
                }
            }
            throw new AssertionError("delivery to an observer outside the frame: " + observerId);
        }
    }

    /** Station relevance and the HUD's no-subject rule, on what actually crossed the wire. */
    private static void check(Seat seat, ShipAlertProjection decoded) {
        ShipAlertProjector.Observer observer = seat.observer();
        assertEquals(observer.scope(), decoded.scope(), seat.name() + " scope");
        for (ShipAlertEntry entry : decoded.entries()) {
            boolean relevant = observer.seated() && ShipAlertProjector.relevant(entry.kind(), observer.granted());
            boolean announced = entry.kind().visibility() == ShipAlertKind.Visibility.ANNOUNCED;
            if (!observer.seated()) {
                assertTrue(entry.subject().isEmpty(), seat.name() + " was sent a subject for " + entry.kind());
                assertTrue(announced, seat.name() + " was sent seated-only " + entry.kind());
            }
            if (decoded.scope() == ShipAlertProjection.Scope.STATION) {
                assertTrue(relevant || announced, seat.name() + " was sent irrelevant " + entry.kind());
            }
            if (!relevant) {
                assertTrue(entry.subject().isEmpty(), seat.name() + " was sent the subject of " + entry.kind());
            }
            if (observer.granted().equals(Set.of(CommandDomain.POWER))) {
                assertFalse(NOT_FOR_ENGINEERING.contains(entry.kind()), "Engineering was sent " + entry.kind());
            }
            if (observer.granted().equals(Set.of(CommandDomain.SHIELDS, CommandDomain.WEAPONS))) {
                assertFalse(NOT_FOR_TACTICAL.contains(entry.kind()), "Tactical was sent " + entry.kind());
            }
        }
    }

    private static int percentile95(int[] windows) {
        int[] sorted = windows.clone();
        Arrays.sort(sorted);
        int rank = (int) Math.ceil(0.95 * sorted.length) - 1;
        return sorted[Math.max(0, rank)];
    }
}
