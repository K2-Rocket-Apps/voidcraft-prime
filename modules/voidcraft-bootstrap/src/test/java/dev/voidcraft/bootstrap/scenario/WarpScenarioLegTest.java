package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * One start of {@code scenario warp} is one jump (2026-12-28): the owner's Endeavour turned round and left again by
 * herself, and he took it for a bug. Her drive here is a small stand-in that does what the production drive's states
 * do when it is ordered, or refuses. Every test runs for each way she can go: {@code scenario transwarp} and
 * {@code scenario riptide} are the same leg, with the way ordered first.
 */
class WarpScenarioLegTest {

    private static final ShipKey SHIP = new ShipKey(7);

    /**
     * A drive that goes where it is ordered, after a while in each state. As the production drive, an order is a
     * station command applied on the next server tick, not at once, and only the last given in a tick; an arm it
     * refuses goes IDLE, VALIDATING, IDLE with the refusal; its checklist shows CORE_OFFLINE while its reactor is over
     * its warning line ({@code coolFor} ticks), which it may only cross after a while ({@code warmFor} ticks, or
     * {@link #CROSSES_WHEN_ARMED}: a core still heating reads fine until it is over).
     */
    static final class Drive implements WarpScenario.Orders {
        private final boolean refuses;
        private int coolFor;
        private int warmFor;
        Warp.State state = Warp.State.IDLE;
        /** Why her last transit ended early, as the production drive reports it. */
        Warp.DropCause dropCause = Warp.DropCause.NONE;
        Warp.Kind kind = Warp.Kind.NORMAL;
        private Warp.Refusal refusal = Warp.Refusal.NONE;
        private boolean confirmed;
        /** The Captain's emergency override (ADR-0171 Amendment 5): READY engages on it without a sign-off. */
        private boolean emergency;
        private boolean refusedArm;
        private int inState;
        private long tick;
        final List<String> orders = new ArrayList<>();
        private final List<String> pending = new ArrayList<>();
        private final List<Long> armedAt = new ArrayList<>();
        /** When each engage was applied. */
        final List<Long> engagedAt = new ArrayList<>();
        /** How long her field takes to charge, ticks. */
        int chargeFor = 200;
        /** How long she is in transit, ticks. */
        int transitFor = 600;
        private int refusals;

        Drive(boolean refuses) {
            this(refuses, 0);
        }

        Drive(boolean refuses, int coolFor) {
            this(refuses, coolFor, 0);
        }

        Drive(boolean refuses, int coolFor, int warmFor) {
            this.refuses = refuses;
            this.coolFor = coolFor;
            this.warmFor = warmFor;
        }

        /** A {@code warmFor} for a core that crosses its line on the tick her arm is applied. */
        static final int CROSSES_WHEN_ARMED = Integer.MAX_VALUE;

        private boolean overItsLine() {
            return warmFor == 0 && coolFor > 0;
        }

        @Override
        public List<String> navigation(String request) {
            return List.of("route planned");
        }

        @Override
        public List<String> drive(String request) {
            String order = request.substring(request.indexOf(' ') + 1);
            orders.add(order);
            // As the station pipeline: a second order in the same tick takes the first one's place.
            pending.clear();
            pending.add(order);
            return refuses ? List.of("REFUSED: the reactor is cooling") : List.of("OK");
        }

        private void apply(String order) {
            switch (order) {
                case "arm" -> {
                    armedAt.add(tick);
                    if (state.busy()) {
                        return;
                    }
                    if (warmFor == CROSSES_WHEN_ARMED) {
                        warmFor = 0;
                    }
                    refusedArm = refuses || overItsLine();
                    go(Warp.State.VALIDATING);
                }
                case "confirm" -> confirmed = state == Warp.State.READY;
                // As the production drive: a warp being prepared is switched into emergency mode, and kept.
                case "emergency" -> emergency = state == Warp.State.CHARGING || state == Warp.State.READY;
                case "engage" -> {
                    engagedAt.add(tick);
                    if (state == Warp.State.READY && (confirmed || emergency)) {
                        go(Warp.State.ENGAGING);
                    }
                }
                // As the production drive: an abort in transit drops her out (ADR-0171), and before it calls it off.
                case "abort" -> go(state == Warp.State.TRANSIT ? Warp.State.ARRIVING : Warp.State.IDLE);
                case "normal", "transwarp", "riptide" -> {
                    // As the production drive: the way may be changed until she is in warp.
                    if (!state.inWarp() && !refuses) {
                        kind = Warp.Kind.valueOf(order.toUpperCase(Locale.ROOT));
                    }
                }
                default -> { }
            }
        }

        /**
         * Her field falls short of its charge now, as the production drive's does when it holds: back to CHARGING,
         * its sign-off lost, READY again once it is full.
         */
        void holdBack() {
            if (state == Warp.State.READY) {
                go(Warp.State.CHARGING);
            }
        }

        /** She drops out of warp now: as a guest does when her host does (ADR-0187 D5). */
        void dropOut() {
            if (state == Warp.State.TRANSIT) {
                go(Warp.State.ARRIVING);
            }
        }

        private void go(Warp.State to) {
            state = to;
            inState = 0;
            if (to != Warp.State.READY) {
                confirmed = false;
            }
            if (to != Warp.State.CHARGING && to != Warp.State.READY) {
                emergency = false;
            }
        }

        /** One server tick of the drive: the orders given last tick are applied, then it goes on by itself. */
        void tick() {
            tick++;
            if (warmFor > 0 && warmFor != CROSSES_WHEN_ARMED) {
                warmFor--;
            } else {
                coolFor = Math.max(0, coolFor - 1);
            }
            inState++;
            if (state == Warp.State.VALIDATING) {
                if (refusedArm) {
                    refusals++;
                    refusal = Warp.Refusal.CORE_OFFLINE;
                    go(Warp.State.IDLE);
                } else {
                    refusal = Warp.Refusal.NONE;
                    go(Warp.State.CHARGING);
                }
            }
            List<String> now = List.copyOf(pending);
            pending.clear();
            now.forEach(this::apply);
            switch (state) {
                case CHARGING -> next(chargeFor, Warp.State.READY);
                case ENGAGING -> next(100, Warp.State.TRANSIT);
                case TRANSIT -> next(transitFor, Warp.State.ARRIVING);
                case ARRIVING -> next(40, Warp.State.COOLDOWN);
                case COOLDOWN -> next(400, Warp.State.IDLE);
                default -> { }
            }
        }

        private void next(int after, Warp.State to) {
            if (inState >= after) {
                go(to);
            }
        }

        @Override
        public Warp.Progress progress(ShipKey ship) {
            return progress(List.of());
        }

        @Override
        public Warp.Progress readiness(ShipKey ship) {
            return progress(List.of(new Warp.Check(Warp.Refusal.NO_ROUTE, true),
                    new Warp.Check(Warp.Refusal.CORE_OFFLINE, !overItsLine())));
        }

        private Warp.Progress progress(List<Warp.Check> checks) {
            return new Warp.Progress(1, state, refusal, dropCause, "", "", 0, 0, 0, 0,
                    confirmed && state == Warp.State.READY, 0f, 0f, checks, emergency, 0, 0, Warp.Refusal.NONE,
                    List.of(), 0, kind);
        }

        @Override
        public Optional<WorldPoint> arrival(ShipKey ship) {
            return Optional.empty();
        }

        long count(String order) {
            return orders.stream().filter(order::equals).count();
        }
    }

    private final List<String> beats = new ArrayList<>();

    private void run(Drive drive, WarpScenario.Leg leg, long from, long ticks) {
        for (long now = from; now < from + ticks; now++) {
            drive.tick();
            leg.tick(SHIP, drive.progress(SHIP), now, beats::add, note -> { });
        }
    }

    private static String way(Warp.Kind kind) {
        return kind.name().toLowerCase(Locale.ROOT);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void oneStartIsOneJumpAndThePlayerIsToldSheIsTheirs(Warp.Kind kind) {
        Drive drive = new Drive(false);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, kind);
        run(drive, leg, 0, 12_000);
        assertEquals(kind, drive.kind, "she went the scenario's way");
        assertEquals(kind == Warp.Kind.NORMAL ? 0 : 1, drive.count(way(kind)), drive.orders::toString);
        assertEquals(1, drive.count("arm"), drive.orders::toString);
        assertEquals(1, drive.count("engage"), drive.orders::toString);
        assertEquals(Warp.State.IDLE, drive.state, "she arrived, cooled and was left alone");
        assertTrue(leg.over());
        String arrived = beats.get(beats.size() - 1);
        assertTrue(arrived.startsWith("She is out of warp at " + WarpScenario.Leg.FAR), arrived);
        assertTrue(arrived.contains("yours") && arrived.contains(WarpScenario.AGAIN), arrived);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aWarpCalledOffStaysOff(Warp.Kind kind) {
        Drive drive = new Drive(false);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, kind);
        run(drive, leg, 0, 100);
        assertEquals(Warp.State.CHARGING, drive.state);
        drive.drive(SHIP.value() + " abort");
        run(drive, leg, 100, 10_000);
        assertEquals(1, drive.count("arm"), "the player's abort is never armed over: " + drive.orders);
        assertEquals(0, drive.count("engage"));
        assertTrue(beats.get(beats.size() - 1).startsWith("The warp was called off, and it stays off"));
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aRefusingDriveIsTriedABoundedNumberOfTimesAndTheReasonIsSaid(Warp.Kind kind) {
        Drive drive = new Drive(true);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, kind);
        run(drive, leg, 0, 10_000);
        // A drive that will not take the way is given it ten times and no more, and is never armed the wrong way.
        boolean normal = kind == Warp.Kind.NORMAL;
        assertEquals(normal ? 0 : WarpAutopilot.MAX_TRIES, drive.count(way(kind)), drive.orders::toString);
        assertEquals(normal ? WarpAutopilot.MAX_TRIES : 0, drive.count("arm"), drive.orders::toString);
        assertTrue(leg.over());
        String gaveUp = beats.get(beats.size() - 1);
        assertTrue(gaveUp.contains("the reactor is cooling") && gaveUp.contains(WarpScenario.AGAIN), gaveUp);
    }

    @ParameterizedTest
    @EnumSource(value = Warp.Kind.class, names = {"TRANSWARP", "RIPTIDE"})
    void aWayKeptChangedBackIsGivenUpAndThePlayerIsToldWhy(Warp.Kind kind) {
        Drive drive = new Drive(false);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, kind);
        for (long now = 0; now < 10_000 && !leg.over(); now++) {
            drive.tick();
            leg.tick(SHIP, drive.progress(SHIP), now, beats::add, note -> { });
            // Someone at her Helm keeps putting her back to an ordinary warp.
            drive.drive(SHIP.value() + " normal");
        }
        assertTrue(leg.over());
        assertEquals(0, drive.count("arm"), drive.orders::toString);
        assertEquals(WarpAutopilot.MAX_TRIES, drive.count(way(kind)), drive.orders::toString);
        String gaveUp = beats.get(beats.size() - 1);
        assertTrue(gaveUp.startsWith("Her drive stayed set to an ordinary warp, not " + way(kind)), gaveUp);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aReactorAlreadyOverItsLineIsWaitedForAndNeverArmedIntoARefusal(Warp.Kind kind) {
        // Seen live (2026-12-28): a reactor over its line was armed into CORE_OFFLINE every other tick, ten refusals in
        // a second, and the start was given up. Here the checklist shows it from the first look. That is not what a
        // scenario start looks like (bugs8.log): there the first look passes and a core still heating crosses its line
        // a tick later, which this leg cannot see coming; WarpScenarioStartTest is the start, with her real cores.
        Drive drive = new Drive(false, 300);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, kind);
        List<String> notes = new ArrayList<>();
        for (long now = 0; now < 12_000; now++) {
            drive.tick();
            leg.tick(SHIP, drive.progress(SHIP), now, beats::add, notes::add);
        }
        assertEquals(0, drive.refusals, drive.orders::toString);
        assertEquals(1, drive.count("arm"), drive.orders::toString);
        assertTrue(drive.armedAt.get(0) > 300, "armed once it had cooled: " + drive.armedAt);
        assertEquals(Warp.State.IDLE, drive.state, "she arrived, cooled and was left alone");
        assertTrue(beats.get(beats.size() - 1).startsWith("She is out of warp at"), beats::toString);
        assertEquals(1, notes.stream().filter(n -> n.equals("waiting, not armed: her checklist shows CORE_OFFLINE"))
                .count(), notes::toString);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aCoreThatCrossesItsLineAfterAPassingLookCostsOneRefusalAndIsThenWaitedFor(Warp.Kind kind) {
        // What the live start did before her engineer's cap was waited for (bugs8.log): the look passes, the core
        // crosses its line on the next tick, the drive refuses, and the leg waits for the core and arms once more.
        Drive drive = new Drive(false, 60, Drive.CROSSES_WHEN_ARMED);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, kind);
        List<String> notes = new ArrayList<>();
        for (long now = 0; now < 12_000; now++) {
            drive.tick();
            leg.tick(SHIP, drive.progress(SHIP), now, beats::add, notes::add);
        }
        assertEquals(1, drive.refusals, drive.orders::toString);
        assertEquals(2, drive.count("arm"), drive.orders::toString);
        assertTrue(beats.get(beats.size() - 1).startsWith("She is out of warp at"), beats::toString);
    }

    @ParameterizedTest
    @EnumSource(Warp.Kind.class)
    void aReactorThatNeverCoolsIsWaitedForHalfAMinuteAndThePlayerIsToldWhy(Warp.Kind kind) {
        Drive drive = new Drive(false, Integer.MAX_VALUE);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, kind);
        long gaveUpAt = -1;
        for (long now = 0; now < 5_000 && gaveUpAt < 0; now++) {
            drive.tick();
            leg.tick(SHIP, drive.progress(SHIP), now, beats::add, note -> { });
            gaveUpAt = leg.over() ? now : -1;
        }
        assertEquals(0, drive.count("arm"), drive.orders::toString);
        assertTrue(gaveUpAt >= WarpAutopilot.HOLD_TICKS && gaveUpAt <= WarpAutopilot.HOLD_TICKS + 10,
                "given up after half a minute, at " + gaveUpAt);
        String gaveUp = beats.get(beats.size() - 1);
        assertTrue(gaveUp.startsWith("Her drive was not ready to arm for half a minute (CORE_OFFLINE)"), gaveUp);
    }

    @Test
    void aRefusedArmIsTriedAgainNoSoonerThanAnOrdersWaitSoTheTriesLastHalfAMinute() {
        // Its own echo, IDLE then VALIDATING then IDLE, used to let the next arm through two ticks later.
        Drive drive = new Drive(true);
        WarpScenario.Leg leg = new WarpScenario.Leg(drive, false, Warp.Kind.NORMAL);
        run(drive, leg, 0, 10_000);
        List<Long> at = drive.armedAt;
        assertEquals(WarpAutopilot.MAX_TRIES, at.size(), at::toString);
        for (int i = 1; i < at.size(); i++) {
            assertTrue(at.get(i) - at.get(i - 1) >= WarpAutopilot.ORDER_TICKS, at::toString);
        }
        assertTrue(at.get(at.size() - 1) - at.get(0) >= (WarpAutopilot.MAX_TRIES - 1L) * WarpAutopilot.ORDER_TICKS,
                at::toString);
        assertEquals(WarpAutopilot.MAX_TRIES, drive.refusals);
    }
}
