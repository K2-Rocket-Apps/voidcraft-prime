package dev.voidcraft.application.automation;

import dev.voidcraft.domain.warp.SlipstreamSolve;
import dev.voidcraft.model.automation.WarpFollowMode;
import dev.voidcraft.model.automation.WarpFollowStage;
import dev.voidcraft.model.automation.WarpFollowWhy;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFactors;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One engagement's follow of its target through warp (ADR-0187 D18): what its Helm server seat presses, with the same
 * keys a crew's Helm has, when the target goes to warp, decided only from what her own warp scanner reads of the target
 * and from her own drive, and the words it says to her crew.
 *
 * <p><b>What it follows by.</b> A forming field of the target's in her own scanner's latest picture, by the handle her
 * crew were shown, or the target's departed wake there. Nothing else: no route, destination or order of the target's is
 * read, and the words never name one.
 *
 * <p><b>The order.</b> SLIPSTREAM when her chase factor beats the target's (her own factor first raised to her top),
 * else INTERCEPT to the end of the field's lane. A wake alone is followed by SLIPSTREAM, which arms her for the end of
 * the wake's lane: a target that cannot be caught is then met there as INTERCEPT would. CONFIRM is pressed from the
 * Helm, which the drive allows only with nobody at Engineering or in the Captain's chair; otherwise it waits for their
 * sign-off, as a crew's Helm does. ENGAGE is pressed only once she has gone: her field no longer forms and her sensors
 * no longer hold her, or her departed wake is read. A field that collapses while her sensors still hold her
 * {@value #STAYED_TICKS} ticks is a warp she did not make: the chase is called off and the drive stood down.
 *
 * <p><b>After.</b> Out of warp the target is held {@value #ARRIVAL_WAIT_TICKS} ticks while her sensors look for her at
 * the end of her lane; once they hold her the follow is over and the fight goes on.
 *
 * <p>Pure and the server thread's: one press a step at most, never sooner than {@value #PRESS_EVERY_TICKS} ticks after
 * the last.
 */
@CalledOn(ThreadRole.GAME)
public final class WarpPursuit {

    /** The least time between two presses. */
    public static final int PRESS_EVERY_TICKS = 20;
    /** How long her field may be gone while her sensors still hold her before it is a warp she did not make. */
    public static final int STAYED_TICKS = 200;
    /** How long she is looked for at the end of her lane after the follow's own warp. */
    public static final int ARRIVAL_WAIT_TICKS = 1_200;
    /** How often one press may be answered with a passing refusal before the follow gives up. */
    public static final int MAX_PRESSES = 30;

    /** Her own warp scanner, as its latest pass found it. */
    public enum Scanner { NONE, READING, DESTROYED, DAMAGED, UNPOWERED, HOT }

    /**
     * The target's forming field, as her own scanner's latest picture shows it.
     *
     * @param handle the handle her crew were shown
     * @param laneRead whether her class reads its lane
     * @param factor the target's set factor, 0 when not read
     * @param kind the target's drive, when read
     */
    public record Field(int handle, boolean laneRead, int factor, Optional<Warp.Kind> kind) {
        public Field {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /**
     * The target's departed wake, as her own scanner's latest picture shows it.
     *
     * @param handle the handle her crew were shown
     * @param factor the factor the target went at, 0 when not known
     * @param kind the target's drive
     */
    public record Wake(int handle, int factor, Warp.Kind kind) {
        public Wake {
            Objects.requireNonNull(kind, "kind");
        }
    }

    /**
     * Her own drive.
     *
     * @param state where it is
     * @param confirmed whether it is confirmed
     * @param factor the factor she has set
     * @param topFactor her top factor
     * @param kind her drive
     * @param chase how her pursuit stands
     * @param chaseWhy why her pursuit failed, when it did
     * @param lastAnswer the drive's answer to the last order given her
     * @param holding what holds her drive now (its checklist)
     */
    public record Drive(Warp.State state, boolean confirmed, int factor, int topFactor, Warp.Kind kind,
            Warp.ChaseJoin chase, Warp.Refusal chaseWhy, Warp.Refusal lastAnswer, Warp.Refusal holding) {
        public Drive {
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(chase, "chase");
            Objects.requireNonNull(chaseWhy, "chaseWhy");
            Objects.requireNonNull(lastAnswer, "lastAnswer");
            Objects.requireNonNull(holding, "holding");
        }

        /** A ship with no warp runtime. */
        public static final Drive NONE = new Drive(Warp.State.IDLE, false, 1, 1, Warp.Kind.NORMAL,
                Warp.ChaseJoin.NONE, Warp.Refusal.NONE, Warp.Refusal.NONE, Warp.Refusal.NONE);
    }

    /**
     * What one look shows.
     *
     * @param scanner her own warp scanner
     * @param field the target's forming field in its latest picture
     * @param wake the target's departed wake in its latest picture
     * @param drive her own drive
     */
    public record Sight(Scanner scanner, Optional<Field> field, Optional<Wake> wake, Drive drive) {
        public Sight {
            Objects.requireNonNull(scanner, "scanner");
            Objects.requireNonNull(field, "field");
            Objects.requireNonNull(wake, "wake");
            Objects.requireNonNull(drive, "drive");
        }

        /** Nothing read and no drive: a server with no warp. */
        public static final Sight NONE = new Sight(Scanner.NONE, Optional.empty(), Optional.empty(), Drive.NONE);
    }

    /**
     * One key of the Helm's.
     *
     * @param kind which
     * @param value the handle for SLIPSTREAM and INTERCEPT, the factor for FACTOR, else 0
     */
    public record Press(Kind kind, int value) {
        /** The keys. */
        public enum Kind { FACTOR, SLIPSTREAM, INTERCEPT, CONFIRM, ENGAGE, CANCEL, ABORT }

        public Press {
            Objects.requireNonNull(kind, "kind");
        }
    }

    private WarpFollowStage stage = WarpFollowStage.NONE;
    private WarpFollowMode mode = WarpFollowMode.NONE;
    private WarpFollowWhy why = WarpFollowWhy.NONE;
    private Warp.Refusal refusal = Warp.Refusal.NONE;
    private int handle;
    private boolean byWake;
    private boolean factorAsked;
    private boolean taken;
    private boolean engineering;
    private boolean found;
    private long lastPress = Long.MIN_VALUE / 2;
    private long stayedSince = -1;
    private long arrivedAt;
    private Press.Kind refused;
    private final Map<Press.Kind, Integer> tries = new EnumMap<>(Press.Kind.class);
    private final ArrayDeque<Press> standDown = new ArrayDeque<>();
    private String told = "";

    /**
     * One look, once a tick.
     *
     * @param sight what her scanner reads of the target, and her own drive
     * @param switchedOn whether her crew have following switched on for this kind of engagement
     * @param fleetBattle whether a Fleet Battle holds her
     * @param targetSeen whether her sensors hold the target now
     * @param now the tick
     * @return the key to press now, if any
     */
    public Optional<Press> step(Sight sight, boolean switchedOn, boolean fleetBattle, boolean targetSeen, long now) {
        Objects.requireNonNull(sight, "sight");
        Drive drive = sight.drive();
        if (!standDown.isEmpty()) {
            return now - lastPress >= PRESS_EVERY_TICKS ? press(standDown.removeFirst(), now) : Optional.empty();
        }
        switch (stage) {
            case ENDED:
                return Optional.empty();
            case NONE:
                return found ? Optional.empty() : start(sight, switchedOn, fleetBattle, now);
            case IN_WARP:
            case IN_HER_BUBBLE:
                if (!drive.state().inWarp()) {
                    stage = WarpFollowStage.ARRIVED;
                    arrivedAt = now;
                } else if (drive.chase() == Warp.ChaseJoin.IN_BUBBLE) {
                    stage = WarpFollowStage.IN_HER_BUBBLE;
                } else if (drive.chase() == Warp.ChaseJoin.FAILED) {
                    why = WarpFollowWhy.CHASE_FAILED;
                    refusal = drive.chaseWhy();
                }
                return Optional.empty();
            case ARRIVED:
                if (targetSeen) {
                    stage = WarpFollowStage.NONE;
                    why = WarpFollowWhy.NONE;
                    found = true;
                } else if (now - arrivedAt > ARRIVAL_WAIT_TICKS) {
                    end(WarpFollowWhy.NOT_FOUND, Warp.Refusal.NONE);
                }
                return Optional.empty();
            default:
                return prepare(sight, targetSeen, now);
        }
    }

    private Optional<Press> start(Sight sight, boolean switchedOn, boolean fleetBattle, long now) {
        Optional<Field> field = sight.field();
        Optional<Wake> wake = sight.wake();
        if (field.isEmpty() && wake.isEmpty()) {
            return Optional.empty();
        }
        if (!switchedOn) {
            end(WarpFollowWhy.SWITCHED_OFF, Warp.Refusal.NONE);
            return Optional.empty();
        }
        if (fleetBattle) {
            end(WarpFollowWhy.FLEET_BATTLE, Warp.Refusal.NONE);
            return Optional.empty();
        }
        Drive drive = sight.drive();
        if (drive.state().busy()) {
            end(WarpFollowWhy.BUSY, Warp.Refusal.NONE);
            return Optional.empty();
        }
        boolean lane = field.filter(Field::laneRead).isPresent();
        if (!lane && wake.isEmpty()) {
            end(WarpFollowWhy.LANE_NOT_READ, Warp.Refusal.NONE);
            return Optional.empty();
        }
        int hers = lane ? field.get().factor() : wake.get().factor();
        Optional<Warp.Kind> herKind = lane ? field.get().kind() : Optional.of(wake.get().kind());
        boolean caught = hers < WarpFactors.MIN || herKind.isEmpty()
                || chase(drive.topFactor(), drive.kind()) > SlipstreamSolve.chaseFactor(hers, herKind.get());
        byWake = !lane;
        handle = lane ? field.get().handle() : wake.get().handle();
        mode = caught || byWake ? WarpFollowMode.SLIPSTREAM : WarpFollowMode.INTERCEPT;
        why = caught ? WarpFollowWhy.NONE : WarpFollowWhy.NOT_FASTER;
        stage = WarpFollowStage.ORDERED;
        return prepare(sight, true, now);
    }

    /** From the order to ENGAGE. */
    private Optional<Press> prepare(Sight sight, boolean targetSeen, long now) {
        Drive drive = sight.drive();
        if (refused != null) {
            Press.Kind kind = refused;
            refused = null;
            Optional<Press> answered = answered(kind, drive.lastAnswer());
            if (stage == WarpFollowStage.ENDED) {
                return answered;
            }
        }
        if (drive.state().inWarp()) {
            stage = WarpFollowStage.IN_WARP;
            return step(sight, true, false, targetSeen, now);
        }
        boolean fieldNow = sight.field().isPresent();
        boolean gone = !fieldNow && (sight.wake().isPresent() || !targetSeen);
        if (!fieldNow && sight.wake().isEmpty() && targetSeen) {
            stayedSince = stayedSince < 0 ? now : stayedSince;
            if (now - stayedSince >= STAYED_TICKS) {
                if (mode == WarpFollowMode.SLIPSTREAM) {
                    standDown.add(new Press(Press.Kind.CANCEL, 0));
                }
                standDown.add(new Press(Press.Kind.ABORT, 0));
                end(WarpFollowWhy.SHE_STAYED, Warp.Refusal.NONE);
                return press(standDown.removeFirst(), now);
            }
        } else {
            stayedSince = -1;
        }
        if (drive.state().busy()) {
            taken = true;
        } else if (taken) {
            // Her drive was taken for the follow and is at rest again, and not by the follow's own press.
            end(drive.holding() != Warp.Refusal.NONE ? whyOf(drive.holding()) : WarpFollowWhy.STOOD_DOWN,
                    drive.holding());
            return Optional.empty();
        }
        if (now - lastPress < PRESS_EVERY_TICKS) {
            return Optional.empty();
        }
        switch (drive.state()) {
            case IDLE:
                if (mode == WarpFollowMode.SLIPSTREAM && !factorAsked && drive.factor() < drive.topFactor()) {
                    factorAsked = true;
                    return press(new Press(Press.Kind.FACTOR, drive.topFactor()), now);
                }
                return press(new Press(mode == WarpFollowMode.SLIPSTREAM ? Press.Kind.SLIPSTREAM
                        : Press.Kind.INTERCEPT, handle), now);
            case READY:
                if (!drive.confirmed()) {
                    stage = WarpFollowStage.CONFIRMING;
                    return press(new Press(Press.Kind.CONFIRM, 0), now);
                }
                stage = WarpFollowStage.READY;
                return gone ? press(new Press(Press.Kind.ENGAGE, 0), now) : Optional.empty();
            default:
                return Optional.empty();
        }
    }

    /** A press of the follow's was refused; what the drive answered is read on the next look. */
    public void refused(Press press, long now) {
        Objects.requireNonNull(press, "press");
        refused = press.kind();
    }

    private Optional<Press> answered(Press.Kind kind, Warp.Refusal answer) {
        if (kind == Press.Kind.FACTOR || kind == Press.Kind.CANCEL || kind == Press.Kind.ABORT
                || answer == Warp.Refusal.NONE) {
            return Optional.empty();
        }
        if (kind == Press.Kind.CONFIRM && answer == Warp.Refusal.NOT_AUTHORISED) {
            // Somebody is at Engineering or in the Captain's chair: theirs is the sign-off.
            engineering = true;
            stage = WarpFollowStage.CONFIRMING;
            return Optional.empty();
        }
        boolean passing = switch (kind) {
            case SLIPSTREAM, INTERCEPT -> answer == Warp.Refusal.COOLDOWN || answer == Warp.Refusal.NO_WARP_READING
                    || answer == Warp.Refusal.UNAVAILABLE;
            case ENGAGE -> answer == Warp.Refusal.TOO_FAST || answer == Warp.Refusal.NOT_LINED_UP
                    || answer == Warp.Refusal.NOT_CHARGED || answer == Warp.Refusal.NOT_CONFIRMED;
            case CONFIRM -> answer == Warp.Refusal.NOT_CHARGED;
            default -> false;
        };
        if (!passing || tries.merge(kind, 1, Integer::sum) > MAX_PRESSES) {
            end(whyOf(answer), answer);
        }
        return Optional.empty();
    }

    private Optional<Press> press(Press press, long now) {
        lastPress = now;
        return Optional.of(press);
    }

    private void end(WarpFollowWhy cause, Warp.Refusal answer) {
        stage = WarpFollowStage.ENDED;
        why = cause;
        refusal = answer;
    }

    private static int chase(int factor, Warp.Kind kind) {
        return SlipstreamSolve.chaseFactor(Math.max(WarpFactors.MIN, Math.min(WarpFactors.MAX, factor)), kind);
    }

    private static WarpFollowWhy whyOf(Warp.Refusal answer) {
        return switch (answer) {
            case POLICY -> WarpFollowWhy.FLEET_BATTLE;
            case INSUFFICIENT_POWER, CORE_OFFLINE, NO_DRIVE_CORE, NOT_CHARGED, CORE_OVERHEATED, COOLING_FAILED ->
                    WarpFollowWhy.NO_CHARGE;
            case LANE_NOT_READ -> WarpFollowWhy.LANE_NOT_READ;
            case BUSY -> WarpFollowWhy.BUSY;
            default -> WarpFollowWhy.DRIVE_REFUSED;
        };
    }

    /**
     * Why a target her sensors lost cannot be followed, when her own scanner reads nothing that could tell.
     *
     * @param scanner her own warp scanner
     * @return the words' cause, empty while it reads
     */
    public static Optional<WarpFollowWhy> unseen(Scanner scanner) {
        return switch (Objects.requireNonNull(scanner, "scanner")) {
            case READING -> Optional.empty();
            case NONE -> Optional.of(WarpFollowWhy.NO_SCANNER);
            case DESTROYED -> Optional.of(WarpFollowWhy.SCANNER_DESTROYED);
            case DAMAGED -> Optional.of(WarpFollowWhy.SCANNER_DAMAGED);
            case UNPOWERED -> Optional.of(WarpFollowWhy.SCANNER_UNPOWERED);
            case HOT -> Optional.of(WarpFollowWhy.SCANNER_HOT);
        };
    }

    // -----------------------------------------------------------------

    /** @return where it stands */
    public WarpFollowStage stage() {
        return stage;
    }

    /** @return how it goes after her */
    public WarpFollowMode mode() {
        return mode;
    }

    /** @return why it was not made, or what it found */
    public WarpFollowWhy why() {
        return why;
    }

    /** @return the drive's own answer behind {@link #why()}, {@link Warp.Refusal#NONE} without one */
    public Warp.Refusal refusal() {
        return refusal;
    }

    /** @return whether the target is held for it: not dropped, not counted lost, not fired at while unseen */
    public boolean holds() {
        return stage.holds();
    }

    /** @return whether it is over: refused or ended, or done with her held again; a new warp of hers is a new follow */
    public boolean over() {
        return stage == WarpFollowStage.ENDED || (stage == WarpFollowStage.NONE && found);
    }

    /** @return whether it ever ordered her drive */
    public boolean ordered() {
        return mode != WarpFollowMode.NONE;
    }

    /** @return what it is doing, or why it does not, in the console's words; empty before anything */
    public String words() {
        String lane = "the end of her lane";
        return switch (stage) {
            case NONE -> found ? "WARP FOLLOW over: her sensors hold her again at the end of her lane" : "";
            case ORDERED -> mode == WarpFollowMode.INTERCEPT
                    ? "WARP FOLLOW: she is going to warp and " + WarpFollowWhy.NOT_FASTER.text()
                            + ": INTERCEPT ordered, charging for " + lane
                    : byWake && why == WarpFollowWhy.NOT_FASTER
                            ? "WARP FOLLOW: her wake is read and " + WarpFollowWhy.NOT_FASTER.text()
                                    + ": following her wake to " + lane
                            : "WARP FOLLOW: she is going to warp: SLIPSTREAM ordered, charging to follow her";
            case CONFIRMING -> engineering ? "WARP FOLLOW: drive ready: waiting for Engineering to confirm"
                    : "WARP FOLLOW: drive ready: confirming";
            case READY -> "WARP FOLLOW: drive ready and confirmed: going when she goes";
            case IN_WARP -> why == WarpFollowWhy.CHASE_FAILED
                    ? "WARP FOLLOW: in warp to " + lane + ": " + WarpFollowWhy.CHASE_FAILED.text() + ": "
                            + refusal.text()
                    : mode == WarpFollowMode.SLIPSTREAM && why != WarpFollowWhy.NOT_FASTER
                            ? "WARP FOLLOW: in warp after her: SLIPSTREAM, closing on her bubble"
                            : "WARP FOLLOW: in warp to " + lane;
            case IN_HER_BUBBLE -> "WARP FOLLOW: in her bubble: the fight goes on";
            case ARRIVED -> "WARP FOLLOW: out of warp at " + lane + ": looking for her";
            case ENDED -> "NOT FOLLOWING her through warp: " + why.text()
                    + (refusal == Warp.Refusal.NONE ? "" : ": " + refusal.text());
        };
    }

    /** @return its words when they changed since last asked, for the crew to be told once */
    public Optional<String> news() {
        String now = words();
        if (now.equals(told)) {
            return Optional.empty();
        }
        told = now;
        return now.isEmpty() ? Optional.empty() : Optional.of(now);
    }
}
