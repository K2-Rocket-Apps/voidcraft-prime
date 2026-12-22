package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.CrewReport;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Progress;
import dev.voidcraft.model.warp.Warp.State;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;

/**
 * What the crew's client shows of her warp drive (Issue #43, ADR-0171 D9), derived only from the server's progress
 * records: the HUD strip's lines and the sky's warp layer, every amount a pure function of the last record and the
 * clock. Nothing here predicts the drive: a phase begins on screen when its record arrives, a player who is no longer
 * aboard her is shown none of it from the record that says so, and a busy record not renewed for {@link #STALE_NANOS}
 * ends rather than holding a tunnel the server has stopped confirming.
 *
 * <p>Not thread safe; the client thread owns it.
 */
public final class WarpVisuals {

    /**
     * A busy record not renewed for this long ends: ten seconds of a running game, forty of the server's renewals (one
     * every {@link CrewReport#RENEW_TICKS} ticks, 250 ms). Someone who leaves the ship is told so in the tick they
     * leave ({@link CrewReport#left}), so this is only for a server that has stopped talking, and it is long because
     * one that stalls must not blink the tunnel out round the crew who are in it: single ticks of 4.67 s and 4.75 s are
     * on record round a warp ({@code verification/2026-11-23-lan-playtest/latest.log}, {@code verification/warp-crew}).
     * Time in the pause menu is not silence ({@link WarpClock}).
     */
    public static final long STALE_NANOS = 40L * CrewReport.RENEW_TICKS * 50_000_000L;
    /** Someone back aboard within this long of leaving has not heard her drive's present step end or begin. */
    public static final long RETURN_NANOS = 1_000_000_000L;
    /** How long spin-up takes on screen (the server's 60 ticks). */
    public static final long SPIN_UP_NANOS = 3_000_000_000L;
    /** How long the tunnel takes to open after the bubble forms. */
    public static final long OPEN_NANOS = 400_000_000L;
    /** How long the streaks take to collapse back into stars at drop-out. */
    public static final long COLLAPSE_NANOS = 1_200_000_000L;
    /**
     * How long the way out of a warp is on screen, from the tunnel's last record: the bore has gone by after a second
     * and a half, and the last broken block a little later ({@link WarpConductor}). Once begun it runs to its end,
     * whatever the server says next or does not say, unless its player leaves her.
     */
    public static final long EXIT_NANOS = 2_200_000_000L;
    /** How long a charge or a spin-up that was stood down takes to go. */
    public static final long LET_GO_NANOS = 800_000_000L;
    /** How long a flash takes to fade. */
    public static final long FLASH_NANOS = 700_000_000L;

    private CrewReport report = CrewReport.left(CrewReport.UNKNOWN_SHIP);
    private Progress current = Progress.idle();
    private long receivedAt;
    private long stateSince;
    private long flashAt = Long.MIN_VALUE;
    private boolean flashRed;
    private long collapseAt = Long.MIN_VALUE;
    /** Whether the drive stood down while its player was aboard, so that is news to them. */
    private boolean stoodDown;
    /** The last record before the one that said its player had left, and when that one came. */
    private CrewReport beforeLeaving = report;
    private long leftAt;

    /**
     * One record from the server (ADR-0171 Amendment 7). One about another ship than the last starts from nothing: her
     * request numbers and her phases have no part in this ship's. One that says the player is no longer aboard ends
     * everything shown from inside her at once, with no collapse, flash or shock, which are a warp ending round its
     * crew. What they see of her from outside comes to them as a {@link Warp.Event} and is not kept here.
     *
     * @param next the record
     * @param now the clock ({@link WarpClock}), nanoseconds
     * @return whether it changed what is shown: false for a record out of its ship's order, or for one saying the
     *     player has left a ship they are not shown
     */
    public boolean accept(CrewReport next, long now) {
        Objects.requireNonNull(next, "next");
        if (!next.aboard()) {
            if (!report.aboard() || next.ship() != report.ship()) {
                return false;
            }
            CrewReport last = report;
            invalidate();
            report = next;
            beforeLeaving = last;
            leftAt = now;
            return true;
        }
        boolean boarded = !report.aboard() || next.ship() != report.ship();
        if (boarded) {
            invalidate();
        } else if (next.progress().request() < current.request() && current.state() != State.IDLE) {
            return false;
        }
        report = next;
        accept(next.progress(), now);
        if (boarded) {
            stoodDown = false;
        }
        return true;
    }

    /** @return the last record shown: which ship it is about, and whether the player is aboard her */
    public CrewReport report() {
        return report;
    }

    /**
     * One record of the ship the player is aboard.
     *
     * @param progress the record
     * @param now the clock ({@link WarpClock}), nanoseconds
     */
    void accept(Progress progress, long now) {
        Objects.requireNonNull(progress, "progress");
        if (progress.request() < current.request() && current.state() != State.IDLE) {
            return;
        }
        State before = current.state();
        // A tunnel that ended because the server fell silent is off the screen: it has nothing left to collapse.
        boolean tunnelShown = before == State.TRANSIT && fresh(now);
        if (progress.state() != before || progress.request() != current.request()) {
            stateSince = now;
            stoodDown = progress.state() == State.IDLE;
            if (progress.state() == State.TRANSIT && before != State.TRANSIT) {
                flashAt = now;
                flashRed = false;
            }
            if (tunnelShown && progress.state() != State.TRANSIT) {
                collapseAt = now;
                flashAt = now;
                flashRed = progress.dropCause() != DropCause.NONE && progress.dropCause() != DropCause.ABORTED
                        || progress.state() == State.DROPPING_OUT;
            }
        }
        current = progress;
        receivedAt = now;
    }

    /** Forgets everything: a disconnect, a join, a ship left. */
    public void invalidate() {
        report = CrewReport.left(CrewReport.UNKNOWN_SHIP);
        current = Progress.idle();
        receivedAt = 0;
        stateSince = 0;
        flashAt = Long.MIN_VALUE;
        flashRed = false;
        collapseAt = Long.MIN_VALUE;
        shudderAt = Long.MIN_VALUE;
        stoodDown = false;
        beforeLeaving = report;
        leftAt = 0;
    }

    // ---------------------------------------------------------------------------------------------------------------
    // What the conductor is fed (WarpConductor): the same records and the same clock, as a stage and its seconds.

    /** The stages of what the crew see round them. */
    public enum Stage {
        /** Nothing is shown. */
        NONE,
        /** The walls are placed as the field fills. */
        CHARGE,
        /** The three seconds before the shot. */
        SPIN,
        /** The shot and the trip. */
        TRANSIT,
        /** The way out. */
        EXIT
    }

    /**
     * @param now the clock
     * @return what the crew see round them now. Not worked out yet.
     */
    public Stage stage(long now) {
        return Stage.NONE;
    }

    /**
     * What the next record's sound is a change from ({@link WarpCues}). Someone told they left and told a moment later
     * that they are aboard again, read off her for a tick on a slow connection, heard that step of her drive begin and
     * does not hear it begin twice.
     *
     * @param now the clock
     * @return the last record, or the one before a leaving less than {@link #RETURN_NANOS} ago
     */
    public CrewReport heard(long now) {
        return beforeLeaving.aboard() && now - leftAt <= RETURN_NANOS ? beforeLeaving : report;
    }

    /**
     * @param now the clock
     * @return whether the subspace hum sounds: in transit, and like the tunnel only while the server still says so
     */
    public boolean hum(long now) {
        return WarpCues.transitHum(current) && fresh(now);
    }

    /** @return the last record */
    public Progress current() {
        return current;
    }

    private boolean fresh(long now) {
        return current.state() == State.IDLE || now - receivedAt <= STALE_NANOS;
    }

    /**
     * @param now the clock
     * @param reducedMotion whether motion is reduced: no stretch, the tunnel cross-fades in
     * @return how far spin-up has stretched the stars, 0 to 1
     */
    public double stretch(long now, boolean reducedMotion) {
        if (reducedMotion || current.state() != State.ENGAGING || !fresh(now)) {
            return 0;
        }
        return clamp((now - stateSince) / (double) SPIN_UP_NANOS);
    }

    /**
     * @param now the clock
     * @return how much of the sky is the warp tunnel, 0 to 1
     */
    public double tunnel(long now) {
        if (current.state() == State.TRANSIT && fresh(now)) {
            return clamp((now - stateSince) / (double) OPEN_NANOS);
        }
        if (collapseAt != Long.MIN_VALUE && now - collapseAt < COLLAPSE_NANOS) {
            return 1 - clamp((now - collapseAt) / (double) COLLAPSE_NANOS);
        }
        return 0;
    }

    /**
     * @param now the clock
     * @param reducedFlash whether flashes are reduced: none is drawn
     * @return how bright the bubble's flash is, 0 to 1
     */
    public double flash(long now, boolean reducedFlash) {
        if (reducedFlash || flashAt == Long.MIN_VALUE || now - flashAt >= FLASH_NANOS || now < flashAt) {
            return 0;
        }
        double t = (now - flashAt) / (double) FLASH_NANOS;
        return (1 - t) * (1 - t);
    }

    /** How long the field's shudder lasts after turbulence, nanoseconds. */
    public static final long SHUDDER_NANOS = 1_600_000_000L;
    private long shudderAt = Long.MIN_VALUE;

    /**
     * Issue #43's turbulence: the crew were told the field shook.
     *
     * @param now the clock
     */
    public void shudder(long now) {
        shudderAt = now;
    }

    /**
     * @param now the clock
     * @param reducedMotion whether motion is reduced: the shudder is then only a tint, never a shake
     * @return how hard the field shudders, 0 to 1, fading over {@link #SHUDDER_NANOS}
     */
    public double shudder(long now, boolean reducedMotion) {
        if (shudderAt == Long.MIN_VALUE || now < shudderAt || now - shudderAt >= SHUDDER_NANOS) {
            return 0;
        }
        double t = (now - shudderAt) / (double) SHUDDER_NANOS;
        return (reducedMotion ? 0.5 : 1.0) * (1 - t);
    }

    /**
     * The shock thrown out of the vanishing point as the tunnel collapses, at arrival or drop-out.
     *
     * @param now the clock
     * @return 1 the moment the tunnel starts to collapse, falling to 0 as it is gone; 0 otherwise
     */
    public double exitShock(long now) {
        if (collapseAt == Long.MIN_VALUE || now < collapseAt || now - collapseAt >= COLLAPSE_NANOS) {
            return 0;
        }
        return 1 - (now - collapseAt) / (double) COLLAPSE_NANOS;
    }

    /** @return whether the drive is on an emergency warp (ADR-0171 Amendment 5): its effects burn amber and red */
    public boolean emergency() {
        return current.emergency();
    }

    /** @return whether the last flash was an emergency drop-out's, so it is drawn red */
    public boolean flashRed() {
        return flashRed;
    }

    /** @return the direction of travel in the world's horizontal plane, when a leg is in hand */
    public Optional<double[]> heading() {
        double x = current.headingX();
        double z = current.headingZ();
        double length = Math.hypot(x, z);
        return length < 0.5 ? Optional.empty() : Optional.of(new double[] {x / length, z / length});
    }

    /**
     * @param now the clock
     * @return how far along the lane the drive is, 0 to 1, for the destination star's growth
     */
    public double progress(long now) {
        return current.progressPermille() / 1000.0;
    }

    /**
     * @param now the clock
     * @return whether the HUD strip is shown
     */
    public boolean strip(long now) {
        if (!fresh(now)) {
            return false;
        }
        return current.state() != State.IDLE
                || stoodDown && current.refusal() != Warp.Refusal.NONE && now - stateSince < 8e9;
    }

    /** @return the strip's headline */
    public String headline() {
        Progress p = current;
        return switch (p.state()) {
            case IDLE -> p.refusal() == Warp.Refusal.NONE ? "WARP DRIVE IDLE" : "WARP DRIVE STOOD DOWN";
            case VALIDATING -> (p.emergency() ? "EMERGENCY WARP AUTHORIZED  " : "WARP DRIVE ARMED  ") + arrow(p);
            case CHARGING -> (p.emergency() ? p.refusal() == Warp.Refusal.NONE ? "EMERGENCY WARP FIELD CHARGING  "
                    : "EMERGENCY WARP HOLDING  " : p.refusal() == Warp.Refusal.NONE ? "CHARGING WARP FIELD  "
                    : "WARP FIELD HOLDING  ") + arrow(p);
            case READY -> (p.emergency() ? "EMERGENCY WARP READY  " : "WARP FIELD READY  ") + arrow(p);
            case ENGAGING -> (p.emergency() ? "ENGAGING EMERGENCY WARP  " : "ENGAGING  ") + arrow(p);
            case TRANSIT -> (p.emergency() ? "EMERGENCY WARP  " : "WARP  ") + arrow(p);
            case DROPPING_OUT -> "EMERGENCY DROP OUT";
            case ARRIVING -> "DROPPING OUT OF WARP";
            case COOLDOWN -> "WARP COILS VENTING";
            case RECOVERING -> "WARP DRIVE RECOVERING";
            case QUARANTINED -> "WARP DRIVE HELD FOR THE OPERATOR";
        };
    }

    /** @return the strip's detail line */
    public String detail() {
        Progress p = current;
        if (p.refusal() != Warp.Refusal.NONE && (p.state() == State.IDLE || p.state() == State.CHARGING)) {
            return p.refusal().text() + (p.refusal().fix().isEmpty() ? "" : ": " + p.refusal().fix());
        }
        return switch (p.state()) {
            case VALIDATING -> p.emergency() ? String.format(Locale.ROOT, "checking what she has left: %d of %d coils"
                    + " working", p.functionalCoils(), p.coils()) : "checking her systems";
            case CHARGING -> String.format(Locale.ROOT, "field %d%%  coils %d%%%s", p.chargePermille() / 10,
                    p.coilHeatPermille() / 10, p.etaTicks() > 0 ? "  full in " + time(p.etaTicks()) : "");
            case READY -> p.emergency() ? "Engineering confirmation overridden. ENGAGE when ready."
                    : p.confirmed() ? "Engineering confirms. ENGAGE when ready."
                    : "awaiting Engineering's confirmation";
            case ENGAGING -> "the bubble is forming";
            case TRANSIT -> String.format(Locale.ROOT, "%d%%  arrival in %s  coils %d%%", p.progressPermille() / 10,
                    time(p.etaTicks()), p.coilHeatPermille() / 10);
            case DROPPING_OUT -> String.format(Locale.ROOT, "%d%% along the lane: %s", p.progressPermille() / 10,
                    dropText(p.dropCause()));
            case ARRIVING -> "arriving at " + p.toName();
            case COOLDOWN -> String.format(Locale.ROOT, "coil heat %d%%", p.coilHeatPermille() / 10);
            default -> "";
        };
    }

    /** @return the strip's bar, 0 to 1: the field while charging, the lane in transit, coil heat while venting */
    public double bar() {
        Progress p = current;
        return switch (p.state()) {
            case CHARGING, READY, VALIDATING -> p.chargePermille() / 1000.0;
            case TRANSIT, DROPPING_OUT, ARRIVING -> p.progressPermille() / 1000.0;
            case COOLDOWN -> Math.min(1, p.coilHeatPermille() / 1000.0);
            default -> 0;
        };
    }

    private static String arrow(Progress p) {
        return p.fromName().isEmpty() ? p.toName() : p.fromName() + " → " + p.toName();
    }

    private static String dropText(DropCause cause) {
        return switch (cause) {
            case NONE -> "arrived";
            case ABORTED -> "aborted from the bridge";
            case POWER_LOST -> "the coils lost power";
            case COIL_OVERHEAT -> "the coils overheated";
            case COIL_LOST -> "a warp coil was lost";
            case CORE_LOST -> "the warp core went offline";
            case INTERDICTED -> "something pulled us out";
            case RECOVERY -> "the drive was restarted";
            case DESTINATION_LOST -> "the destination could not take us";
        };
    }

    /**
     * How one arming check reads on the warp panel: what is in order when it passes, the refusal's own words when it
     * does not. A passing "no route" read as a fault live.
     *
     * @param check the check
     * @param passes whether it passes
     * @return the line's words, lower case
     */
    public static String checkLabel(Warp.Refusal check, boolean passes) {
        if (!passes) {
            return check.text();
        }
        return switch (check) {
            case NO_ROUTE, ROUTE_STALE, ROUTE_SUPERSEDED -> "route confirmed";
            case NO_WARP_LEG, NOT_AT_LEG_START -> "on the warp leg";
            case NO_DRIVE -> "warp coils fitted";
            case COIL_DAMAGED -> "coils intact";
            case COIL_OVERHEATED -> "coil heat";
            case CORE_OFFLINE, CORE_OVERHEATED, COOLING_FAILED -> "reactor";
            case INSUFFICIENT_POWER -> "power";
            case NAVIGATION_LOST -> "navigation";
            case UNSAFE_CONDITION, DESTROYED, MISSION_KILLED -> "ship condition";
            case NO_FUNCTIONAL_COIL -> "a warp coil working";
            case DESTINATION_UNAVAILABLE -> "destination";
            case BLOCKED -> "lane clear";
            case IN_GRAVITY_WELL -> "clear of gravity wells";
            case NOT_IN_SPACE -> "in space";
            case TOO_FAST -> "speed";
            case NOT_CONFIRMED -> "Engineering confirmed";
            case NOT_CHARGED -> "field charged";
            default -> check.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        };
    }

    /**
     * @param ticks server ticks
     * @return {@code m:ss}
     */
    public static String time(long ticks) {
        long seconds = (ticks + 19) / 20;
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60);
    }

    private static double clamp(double value) {
        return Math.max(0, Math.min(1, value));
    }
}
