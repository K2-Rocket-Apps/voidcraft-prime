package dev.voidcraft.contract.warp;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.WarpFactors;
import dev.voidcraft.model.warp.WarpFieldReading;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * ADR-0187 C9: the Helm chase page, {@code voidcraft:warp_chase}: the ships in warp a crew's own warp scanner reads,
 * for each whether and where she could be caught, and how their chase stands. Built on the server from her scanner's
 * latest picture and her pursuit, so it shows nothing the scanner picture does not, and the one she chases. Ships are
 * named by the reading ship's own handles, the ones SLIPSTREAM takes; no ship key and no place is in it.
 *
 * @param rows at most {@link #MAX_ROWS}, the one chased first, then the nearest fields, then the youngest wakes
 * @param chased the handle of the one being chased, or -1 when there is no chase
 * @param side which side of her the chaser comes out on
 * @param join how the chase stands
 * @param mates how many ships share the chased ship's bubble, hers counted; 0 when there is no chase
 * @param cap how many ships one bubble may hold on this server
 */
public record WarpChaseProjection(List<Row> rows, int chased, Side side, Warp.ChaseJoin join, int mates, int cap) {

    /** The most rows one page carries. */
    public static final int MAX_ROWS = 8;

    /** No chase and nothing read. */
    public static final WarpChaseProjection NONE = new WarpChaseProjection(List.of(), -1, Side.BEHIND,
            Warp.ChaseJoin.NONE, 0, 0);

    /** Which side of her the chaser comes out on; the order SLIPSTREAM's side is sent in. New values go last. */
    public enum Side {
        /** Astern of her. */
        BEHIND,
        /** Over her. */
        ABOVE,
        /** Under her. */
        BELOW
    }

    /**
     * One ship in warp, as the reading ship's scanner tells her, or the one she chases.
     *
     * @param handle the reading ship's own number for her: a field's or a wake's handle, what SLIPSTREAM names
     * @param label what the page calls her, in sentence case
     * @param kind her drive, when it was read
     * @param factor her warp factor, 0 when it was not read
     * @param topFactor the highest her drive reaches, when her scanner read it (a field from a capital scanner up);
     *     0 when not read
     * @param fromName the system she leaves, blank when her lane is not read
     * @param toName the system at her lane's end, blank when it is not read
     * @param progressPermille how far along her lane she is, 0 until she is in it
     * @param etaTicks how long until she arrives, ticks, or -1 when it is not read
     * @param wakeAgeTicks how long ago she left the wake, ticks; 0 for a field read now
     * @param chance the server's reckoning of a chase, or empty when none can be made yet (she is still forming her
     *     field, or neither of you is in her lane)
     */
    public record Row(int handle, String label, Optional<Warp.Kind> kind, int factor, int topFactor, String fromName,
            String toName, int progressPermille, int etaTicks, int wakeAgeTicks, Optional<Catch> chance) {
        public Row {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(fromName, "fromName");
            Objects.requireNonNull(toName, "toName");
            Objects.requireNonNull(chance, "chance");
            if (handle < 1 || label.isEmpty() || label.length() > WarpFieldReading.NAME_LIMIT
                    || fromName.length() > WarpFieldReading.NAME_LIMIT
                    || toName.length() > WarpFieldReading.NAME_LIMIT || (factor != 0 && !factorOk(factor))
                    || (topFactor != 0 && (!factorOk(topFactor) || factor > topFactor))
                    || progressPermille < 0 || progressPermille > 1000 || etaTicks < -1 || wakeAgeTicks < 0
                    || wakeAgeTicks > WarpScanProjection.MAX_WAKE_AGE_TICKS) {
                throw new IllegalArgumentException("invalid warp chase row");
            }
        }

        /** A row whose top factor was not read. */
        public Row(int handle, String label, Optional<Warp.Kind> kind, int factor, String fromName, String toName,
                int progressPermille, int etaTicks, int wakeAgeTicks, Optional<Catch> chance) {
            this(handle, label, kind, factor, 0, fromName, toName, progressPermille, etaTicks, wakeAgeTicks, chance);
        }
    }

    /**
     * The server's own reckoning of a chase, from both ships' true places on her lane.
     *
     * @param why why she cannot be caught, or {@link Warp.Refusal#NONE} when she can; its {@code text()} and
     *     {@code fix()} are what a screen says
     * @param ticks how long until you are on her, ticks; 0 when she cannot be caught
     * @param permille where along her lane that is; 0 when she cannot be caught
     * @param yours your chase factor, 0 when not reckoned
     * @param hers hers, 0 when not read
     */
    public record Catch(Warp.Refusal why, int ticks, int permille, int yours, int hers) {
        public Catch {
            Objects.requireNonNull(why, "why");
            if (ticks < 0 || permille < 0 || permille > 1000 || (yours != 0 && !factorOk(yours))
                    || (hers != 0 && !factorOk(hers))) {
                throw new IllegalArgumentException("invalid warp chase reckoning");
            }
        }

        /** @return whether she can be caught */
        public boolean possible() {
            return why == Warp.Refusal.NONE;
        }
    }

    public WarpChaseProjection {
        rows = List.copyOf(Objects.requireNonNull(rows, "rows"));
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(join, "join");
        if (rows.size() > MAX_ROWS) {
            throw new IllegalArgumentException("a warp chase page carries at most " + MAX_ROWS + " rows");
        }
        if ((join == Warp.ChaseJoin.NONE) != (chased == -1) || (chased != -1 && chased < 1)) {
            throw new IllegalArgumentException("a chase names the one chased, and no chase names none");
        }
        if (mates < 0 || mates > 255 || cap < 0 || cap > 255) {
            throw new IllegalArgumentException("invalid warp chase bubble count");
        }
    }

    private static boolean factorOk(int factor) {
        return factor >= WarpFactors.MIN && factor <= WarpFactors.MAX;
    }
}
