package dev.voidcraft.adapter.fabric.client.warp;

import java.util.List;
import java.util.Objects;

/**
 * ADR-0187 C9: what the Helm's chase page shows, as the server last told this seat ({@link WarpChaseClient#chase()}):
 * the ships in warp her scanner reads, for each whether and where she could be caught, and how the chase stands.
 * Handles are the seat's own; no ship key or place is in it. A row nothing has been reckoned for yet (she is still
 * forming her field, or neither ship is in her lane) has a {@link Catch} that is not possible and says nothing.
 *
 * @param rows at most eight ships, the nearest catch first
 * @param chased the handle of the one being chased, or -1
 * @param side which side was chosen
 * @param join how the chase stands
 * @param mates how many ships share her bubble, hers counted
 * @param cap how many may
 */
public record WarpChaseView(List<Row> rows, int chased, Side side, Join join, int mates, int cap) {

    /** Nothing read. */
    public static final WarpChaseView NONE = new WarpChaseView(List.of(), -1, Side.BEHIND, Join.NONE, 0, 0);

    public WarpChaseView {
        rows = List.copyOf(rows);
        Objects.requireNonNull(side, "side");
        Objects.requireNonNull(join, "join");
    }

    /** Which side of her the chaser comes out on, in wire order. */
    public enum Side { BEHIND, ABOVE, BELOW }

    /** How a chase stands, in wire order. */
    public enum Join { NONE, PURSUING, BREAKING_IN, IN_BUBBLE, FAILED }

    /**
     * One ship in warp.
     *
     * @param handle the seat's own number for her
     * @param label what the sensors call her
     * @param drive her drive, 0 Warp, 1 Transwarp, 2 Riptide, or -1 when it cannot be told
     * @param factor her warp factor, 0 when it cannot be read
     * @param top the highest her drive reaches, 0 when it is not read
     * @param lane the lane she rides, empty when not known
     * @param to where it goes, empty when not known
     * @param progressPermille how far along it she is
     * @param etaTicks how long until she is there, or -1
     * @param wakeAgeTicks how old the wake is, 0 for a ship read now
     * @param chance whether and where she can be caught
     */
    public record Row(int handle, String label, int drive, int factor, int top, String lane, String to,
            int progressPermille, int etaTicks, int wakeAgeTicks, Catch chance) {
        public Row {
            Objects.requireNonNull(label, "label");
            Objects.requireNonNull(lane, "lane");
            Objects.requireNonNull(to, "to");
            Objects.requireNonNull(chance, "chance");
        }
    }

    /**
     * The server's own reckoning of a chase.
     *
     * @param possible whether she can be caught
     * @param ticks how long until you are on her
     * @param permille where along her lane that is
     * @param yours your chase factor
     * @param hers hers
     * @param why why not, in words, empty when she can be
     * @param fix what would change that, empty when nothing would
     */
    public record Catch(boolean possible, int ticks, int permille, int yours, int hers, String why, String fix) {
        public Catch {
            Objects.requireNonNull(why, "why");
            Objects.requireNonNull(fix, "fix");
        }

        /**
         * @return whether the order may be given: she can be caught, or nothing has been reckoned for her yet, which
         *     is so of every ship until she is chased; the server decides it then
         */
        public boolean mayOrder() {
            return possible || why.isEmpty();
        }
    }
}
