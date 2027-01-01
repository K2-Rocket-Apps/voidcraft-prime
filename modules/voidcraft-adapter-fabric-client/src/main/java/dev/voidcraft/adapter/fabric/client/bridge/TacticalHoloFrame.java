package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayContacts;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.FireFeedbackPresentation;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.client.tactical.TacticalConsoleView;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.client.tactical.holo.ContactTrails;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.ReticleMotion;
import dev.voidcraft.client.tactical.holo.WeaponsBoard;
import dev.voidcraft.contract.bridge.BridgeReadoutProjection;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.contract.tactical.TacticalReadinessProjection;
import dev.voidcraft.model.firecontrol.FireResult;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import net.minecraft.network.chat.Component;

/**
 * One frame of the Tactical holo console (ADR-0135 Amendment 3): everything its pages draw from, gathered once.
 *
 * <p>Every value is this seat's own: its Science report and the contacts decoded from it, its locks, its bridge
 * readout and readiness report for the ship it stands in, its fire results, and the presentations the classic
 * console already folds from them ({@link TargetStatus}, {@link TargetPageModel}, {@link TacticalBanksView},
 * {@link TacticalConsoleView}). The pages decide nothing; they place and animate.
 */
final class TacticalHoloFrame {

    /** A key drawn this frame: where it is, what a press does, and what it says when pointed at. */
    record Key(HoloLayout.Box box, Runnable press, Component tooltip) {
    }

    HoloPen pen;
    dev.voidcraft.client.tactical.holo.HoloCam tableCamera;
    dev.voidcraft.client.tactical.holo.BoxMesh tableMesh;
    double cutHeight;
    double lensYaw, lensPitch;
    final HoloLayout.Box[] partBoxes = new HoloLayout.Box[144];
    HoloLayout layout;
    long nowMs;
    AccessibilityConfig config;
    double mouseX;
    double mouseY;
    /** How far the console has booted, 0 to 1. */
    double boot;

    Optional<ScienceProjection> science = Optional.empty();
    OverlayContacts contacts = OverlayContacts.EMPTY;
    LockTracker locks;
    List<Readout> readouts = List.of();
    int reportHeldTicks;
    TargetStatus status = TargetStatus.NO_PICTURE;
    TargetPageModel target;
    TacticalConsoleView combat;
    Optional<TacticalReadinessProjection> readiness = Optional.empty();
    Optional<BridgeReadoutProjection> readout = Optional.empty();
    TacticalBanksView banks;
    WeaponsBoard board;
    FireFeedbackPresentation.Line feedback;
    Optional<FireResult> latest = Optional.empty();

    /** The seat's own ship, when it stands in one. */
    Optional<Long> ship = Optional.empty();
    Optional<OwnShipHull.Model> own = Optional.empty();
    /** Her rotation, ship to world, row by row; the identity off a ship. */
    double[] ownRotation = HoloSolids.IDENTITY;
    /** Where her middle is in the world; the player's eye off a ship. */
    double ownX;
    double ownY;
    double ownZ;

    /** The seat's designated contact, or null. */
    OverlayContact designated;
    /**
     * Whether {@link #designated} is the ship's Tactical seat's target (ENGAGE ALL's or a crewmate's), followed because
     * this seat designates nothing (ADR-0135 Amendment 3 B9).
     */
    boolean shipTarget;
    /**
     * Whether this seat holds no contact at the ship target's place: its number is then another seat's, so it is named
     * by its relation alone and its hull is not looked up.
     */
    boolean foreignTarget;
    LockState lock = LockState.UNLOCKED;
    double lockProgress;

    ReticleMotion motion;
    ContactTrails trails;
    final List<Key> keys = new ArrayList<>();
    /** The waves crossing the seat's own shield shell. */
    List<HoloSolids.Ripple> ownRipples = List.of();
    Consumer<Integer> send;

    /** @return whether the pointer is over a box */
    boolean over(HoloLayout.Box box) {
        return box.holds(mouseX, mouseY);
    }

    /**
     * Draws a key and registers it for the pointer.
     *
     * @param box where
     * @param label what it says
     * @param rgb its colour
     * @param enabled whether it can be pressed; a greyed key still says why in its tooltip
     * @param lit whether it is drawn as on
     * @param press what a press does
     * @param tooltip what it says when pointed at, or null
     */
    void key(HoloLayout.Box box, Component label, int rgb, boolean enabled, boolean lit, Runnable press,
            Component tooltip) {
        boolean hot = enabled && over(box);
        double c = 4.0;
        double x = box.x();
        double y = box.y();
        double w = box.w();
        double h = box.h();
        double[] shape = {x + c, y, x + w, y, x + w, y + h - c, x + w - c, y + h, x, y + h, x, y + c};
        pen.normal();
        pen.polygon(shape, 6, HoloPen.GLASS, 0.86);
        pen.additive();
        if (lit || hot) {
            pen.polygon(shape, 6, rgb, lit ? 0.3 : 0.2);
        }
        pen.outline(shape, 6, enabled ? rgb : HoloPen.DIM, enabled ? (hot ? 1.0 : 0.7) : 0.25, hot ? 1.0 : 0.7);
        pen.keyFitted(label, x + w / 2.0, y + (h - pen.keyHeight()) / 2.0 + 0.5, (int) w - 4,
                enabled ? (hot || lit ? HoloPen.WHITE : HoloPen.TEXT) : HoloPen.DIM, HoloPen.CENTRE);
        keys.add(new Key(box, enabled ? press : null, tooltip));
    }

    /**
     * The key's own keyboard key, small in its top right corner, as the console's keys are labelled.
     *
     * @param box the key
     * @param hint the keyboard key's name, a suffix of {@code voidcraft.tactical.holo.hint.}
     */
    void hint(HoloLayout.Box box, String hint) {
        String key = "voidcraft.tactical.holo.hint." + hint;
        Component text = Component.translatable(key);
        if (Gamepad.active()) {
            Action action = switch (key) {
                case "voidcraft.tactical.holo.hint.escape" -> Action.BACK;
                case "voidcraft.tactical.holo.hint.space" -> Action.TACTICAL_FIRE;
                default -> Action.ACCEPT;
            };
            text = Component.literal(Gamepad.hint(action, ""));
        }
        double height = pen.fineHeight();
        if (height <= 0.0) {
            return;
        }
        pen.fine(text, box.right() - 3, box.y() + 1.5, HoloPen.DIM, HoloPen.RIGHT);
    }

    /** A key that sends one button id through the station pipeline, as every classic Tactical key does. */
    void command(HoloLayout.Box box, Component label, int rgb, boolean enabled, boolean lit, int buttonId,
            Component tooltip) {
        key(box, label, rgb, enabled, lit, () -> send.accept(buttonId), tooltip);
    }

    /**
     * @param relation a contact's disclosed relation, or null when none was disclosed
     * @return its colour, through the viewer's palette: unknown is its own colour, never a side's
     */
    int relationRgb(IffRelation relation) {
        ConsoleState state = relation == null ? ConsoleState.UNKNOWN_AFFILIATION
                : TacticalOverlay.colourStateOf(relation);
        return ConsolePalette.stateArgb(state, config) & 0xFFFFFF;
    }

    /** @return the mark a relation is drawn as: 0 triangle, 1 square, 2 diamond, 3 circle */
    static int relationShape(IffRelation relation) {
        if (relation == null) {
            return 3;
        }
        return switch (relation) {
            case HOSTILE, SUSPECT -> 0;
            case FRIENDLY -> 1;
            case NEUTRAL -> 2;
        };
    }

    /** @return a contact's number as every Tactical surface prints it */
    static Component tokenLabel(OverlayContact contact) {
        return Component.translatable("voidcraft.tactical.holo.token", contact.token().value());
    }

    /** What the reticle's motion and the cameras' follow are given for a target whose number is another seat's. */
    static final long FOREIGN_TOKEN = Long.MIN_VALUE + 1;

    /**
     * @return the designated contact's number as this seat may use it: {@link ReticleMotion#NONE} with none, and a
     *     reserved value for the ship's target when this seat holds no contact at its place, so another seat's number
     *     is never looked up among this seat's own contacts
     */
    long designatedToken() {
        return designated == null ? ReticleMotion.NONE : foreignTarget ? FOREIGN_TOKEN : designated.token().value();
    }

    /** @return whether this seat designates a target of its own: the keys that act on its designation need one */
    boolean seatDesignates() {
        return designated != null && !shipTarget;
    }

    /** @return the designated contact's name: its number (never another seat's) and relation, and whose target it is */
    Component designatedLabel() {
        Component relation = Component.translatable(OverlayKeys.relationKey(designated.relation().orElse(null)));
        Component name = foreignTarget ? relation : Component.empty().append(tokenLabel(designated)).append(" ")
                .append(relation);
        return shipTarget ? Component.translatable("voidcraft.tactical.holo.ship_target", name) : name;
    }

    /** @return a range in metres or kilometres, as the overlay's tags word it */
    static Component range(double metres) {
        return Component.translatable(OverlayKeys.tagRangeKey(metres), OverlayKeys.rangeValue(metres));
    }

    /** @return a reading as its words, with its state's cue when the viewer asks for one */
    Component words(TacticalReading reading) {
        return TacticalConsolePanel.valueOf(reading, config);
    }

    /**
     * A reading as a short word: an unknown one is the word NOT RESOLVED, its reason left to the classic console's
     * longer line, so a list of unknowns reads as one fact and not as a column of codes.
     */
    Component brief(TacticalReading reading) {
        if (reading instanceof TacticalReading.Unknown) {
            return Component.translatable("voidcraft.tactical.holo.unresolved");
        }
        return words(reading);
    }

    /** @return a reading's colour, an unknown one dim */
    int briefRgb(TacticalReading reading) {
        return reading instanceof TacticalReading.Unknown ? HoloPen.DIM : rgbOf(reading);
    }

    /** @return a reading's colour */
    int rgbOf(TacticalReading reading) {
        return ConsolePalette.stateArgb(reading.state(), config) & 0xFFFFFF;
    }

    /**
     * @return the lock's colour, the reticle's own (through the colour-safe palette when it is chosen), so the words
     *     and the rings never differ; dim with no lock
     */
    int lockRgb() {
        return switch (lock) {
            case LOCKED, DEGRADED, ACQUIRING, BROKEN -> HoloReticle.lockRgb(lock, config);
            default -> HoloPen.DIM;
        };
    }

    /** @return the lock in a word or two */
    Component lockWord() {
        if (designated == null) {
            return Component.translatable("voidcraft.tactical.holo.lock.no_target");
        }
        if (lock == LockState.ACQUIRING) {
            return Component.translatable("voidcraft.tactical.holo.lock.acquiring",
                    (int) Math.round(lockProgress * 100));
        }
        return Component.translatable(OverlayKeys.cardLockKey(lock));
    }

    /**
     * @param contact a positioned contact
     * @return its range from the seat's own ship, metres
     */
    double rangeOf(OverlayContact contact) {
        double dx = contact.positionX() - ownX;
        double dy = contact.positionY() - ownY;
        double dz = contact.positionZ() - ownZ;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }
}
