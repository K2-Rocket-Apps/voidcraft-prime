package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.computer.ComputerCoreTypes;
import dev.voidcraft.domain.hangar.HangarConsoleTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import java.util.List;

/**
 * The <i>Tender</i>: a small hangar carrier for {@code /voidcraftdev scenario hangar} (ADR-0076), with
 * one shuttle bay and one escape-pod bay, each docked, and a hangar console beside each.
 *
 * <p>She is a test hull, not a warship: she has no engines and no Helm, because what she proves is
 * the bays. Both bays are unpressurised on purpose. The shuttle bay's stern is open to space and
 * the pod bay opens off it, so the pod bay's launch hatch has vacuum on both sides and opens without
 * a pressure interlock, the way a hangar's outer doors must.
 *
 * <p>Coordinates are relative to the assembler plate's centre: {@code y = 0} is the deck, which
 * lies on the pad and covers the whole plate, {@code +Z} is the bow, {@code +X} port (ADR-0062),
 * {@code +Y} up.
 *
 * <ul>
 *   <li><b>Shuttle bay</b> ({@code x = -7..7, y = 1..8, z = -18..3}): open astern, the docked
 *       shuttle on the centreline with its bow toward the opening, and the bay's console against the
 *       forward wall. A capital tractor emitter on the deck against the forward wall looks straight out
 *       of the mouth, on its own capital core, with a Tactical console beside it to work it: the beam
 *       that DOCKs the shuttle back in (ADR-0081 D3), since the bay's dock cell is its dock point.
 *   <li><b>Pod bay</b>, a blister on the starboard side ({@code x = -13..-9, y = 1..6, z = -2..3}):
 *       reached from the shuttle bay through an open doorway, the docked pod facing its launch hatch
 *       — two pressure-door leaves in the outer wall — its console and a Damage Control console
 *       against the forward wall, and a light reactor core in the deck that powers the hatch.
 *   <li><b>The ship computer's core</b> (ADR-0136 D2): set into the pod bay's deck in the corner by the hatch, on
 *       the conduit that feeds it. She carries no Computer Station, because she has no bridge: her consoles stand
 *       at her bays, and the crew working them talk to the computer from there.
 * </ul>
 */
public final class TenderHull {

    static final BlockTypeId PLATING = ScenarioHulls.PLATING;
    static final BlockTypeId LIGHT = ScenarioHulls.LIGHT_STRIP;
    static final BlockTypeId CONDUIT = PowerTypes.CONDUIT_BLOCK;
    static final BlockTypeId CORE = GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.LIGHT);

    /** The main hull's outer walls, port and starboard. */
    static final int HALF_WIDTH = 8;
    /** The open stern: the shuttle bay's mouth. */
    static final int STERN = -18;
    /** The forward wall. */
    static final int FORWARD = 4;
    /** The main hull's roof. */
    static final int ROOF = 9;

    /** The pod bay blister: its outer wall, its aft wall and its roof; it shares the forward wall. */
    static final int POD_OUTER = -14;
    static final int POD_AFT = -3;
    static final int POD_ROOF = 7;
    /** The row the pod, its hatch and the doorway into it are on. */
    static final int POD_ROW = 0;

    public static final BlockCell SHUTTLE_CONSOLE = new BlockCell(4, 1, FORWARD - 1);
    public static final BlockCell POD_CONSOLE = new BlockCell(-12, 1, FORWARD - 1);
    public static final BlockCell DAMAGE_CONTROL = new BlockCell(-10, 1, FORWARD - 1);
    public static final BlockCell REACTOR = new BlockCell(-10, 0, POD_AFT + 1);
    /**
     * The ship computer's core (ADR-0136 D2), in the pod bay's deck between the hatch and the docked pod, in a cell
     * that was deck plating: the hatch's feed runs past it on two faces, so the pod bay's reactor serves it.
     */
    public static final BlockCell COMPUTER_CORE = new BlockCell(POD_OUTER + 1, 0, POD_ROW - 1);
    /**
     * The shuttle bay's tractor emitter (ADR-0081 D3): on the deck against the forward wall, on the
     * centreline, looking out of the mouth, so its boresight runs the length of the bay and out astern
     * to where a launched shuttle stands. A capital emitter, because a DOCK beam lifts: a launch stands
     * the shuttle on the ground outside the bay, a cell below the deck she docks on, so the beam must
     * carry her weight (about 1.5 MN, weighed as Valkyrien Skies weighs her) over the bay's lip. A
     * standard emitter's 1.5 MN cannot, and working flat out against it trips on heat within seconds.
     */
    public static final BlockCell BAY_TRACTOR = new BlockCell(0, 1, FORWARD - 1);
    /**
     * The capital core under it, in the deck, which it draws on directly: no conduit to overload, and
     * coolable at its whole 4,096 W, so nothing need cap it (#241). The emitter asks up to 1,440 W.
     */
    public static final BlockCell BAY_TRACTOR_CORE = new BlockCell(0, 0, FORWARD - 1);
    static final BlockTypeId BAY_CORE = GradedBlocks.variant(PowerTypes.REACTOR_CORE_BLOCK, ComponentGrade.CAPITAL);
    /** The Tactical console that works the bay's tractor emitter, beside it against the forward wall. */
    public static final BlockCell BAY_TACTICAL = new BlockCell(2, 1, FORWARD - 1);
    public static final List<BlockCell> POD_HATCH = List.of(new BlockCell(POD_OUTER, 1, POD_ROW),
            new BlockCell(POD_OUTER, 2, POD_ROW));

    /** The shuttle bay: open astern, no door. */
    public static final HangarSite SHUTTLE_BAY = new HangarSite("Shuttle Bay", HangarCraft.SHUTTLE,
            BlockRegion.between(new BlockCell(-HALF_WIDTH + 1, 1, STERN), new BlockCell(HALF_WIDTH - 1, ROOF - 1,
                    FORWARD - 1)),
            new BlockCell(0, 4, STERN), BlockFacing.NORTH, List.of(), new BlockCell(0, 1, -8));

    /** The pod bay: its launch hatch in the starboard wall. */
    public static final HangarSite POD_BAY = new HangarSite("Pod Bay", HangarCraft.ESCAPE_POD,
            BlockRegion.between(new BlockCell(POD_OUTER + 1, 1, POD_AFT + 1),
                    new BlockCell(-HALF_WIDTH - 1, POD_ROOF - 1, FORWARD - 1)),
            new BlockCell(POD_OUTER, 2, POD_ROW), BlockFacing.WEST, POD_HATCH, new BlockCell(-11, 1, POD_ROW));

    /** Every bay she carries, in console order. */
    public static final List<HangarSite> BAYS = List.of(SHUTTLE_BAY, POD_BAY);

    private TenderHull() {
    }

    /**
     * The carrier's blocks, both bays docked.
     *
     * @return the blueprint, relative to the plate centre
     */
    public static Blueprint blueprint() {
        Blueprint ship = new Blueprint();
        mainHull(ship);
        podBay(ship);
        power(ship);
        ship.set(SHUTTLE_CONSOLE, HangarConsoleTypes.CONSOLE_BLOCK, BlockFacing.NORTH);
        ship.set(POD_CONSOLE, HangarConsoleTypes.CONSOLE_BLOCK, BlockFacing.NORTH);
        ship.set(DAMAGE_CONTROL, ScenarioHulls.DAMAGE_CONTROL_CONSOLE, BlockFacing.NORTH);
        ship.set(BAY_TRACTOR_CORE, BAY_CORE);
        ship.set(BAY_TRACTOR, TractorTypes.EMITTER_CAPITAL_BLOCK, BlockFacing.NORTH);
        ship.set(BAY_TACTICAL, ScenarioHulls.TACTICAL_CONSOLE, BlockFacing.NORTH);
        for (HangarSite bay : BAYS) {
            bay.placeShell(ship);
        }
        return ship;
    }

    private static void mainHull(Blueprint ship) {
        ship.fill(new BlockCell(-HALF_WIDTH, 0, STERN), new BlockCell(HALF_WIDTH, 0, FORWARD), PLATING);
        ship.fill(new BlockCell(-HALF_WIDTH, ROOF, STERN), new BlockCell(HALF_WIDTH, ROOF, FORWARD), PLATING);
        ship.fill(new BlockCell(HALF_WIDTH, 1, STERN), new BlockCell(HALF_WIDTH, ROOF - 1, FORWARD), PLATING);
        ship.fill(new BlockCell(-HALF_WIDTH, 1, STERN), new BlockCell(-HALF_WIDTH, ROOF - 1, FORWARD), PLATING);
        ship.fill(new BlockCell(-HALF_WIDTH + 1, 1, FORWARD), new BlockCell(HALF_WIDTH - 1, ROOF - 1, FORWARD),
                PLATING);
        // The doorway from the shuttle bay into the pod bay: open, two wide and three high.
        for (int y = 1; y <= 3; y++) {
            for (int z = POD_ROW + 1; z <= POD_ROW + 2; z++) {
                ship.clear(new BlockCell(-HALF_WIDTH, y, z));
            }
        }
        // Deckhead lights down both sides of the bay.
        for (int z = STERN + 3; z < FORWARD; z += 4) {
            ship.set(new BlockCell(-4, ROOF, z), LIGHT);
            ship.set(new BlockCell(4, ROOF, z), LIGHT);
        }
    }

    private static void podBay(Blueprint ship) {
        ship.fill(new BlockCell(POD_OUTER, 0, POD_AFT), new BlockCell(-HALF_WIDTH - 1, 0, FORWARD), PLATING);
        ship.fill(new BlockCell(POD_OUTER, POD_ROOF, POD_AFT), new BlockCell(-HALF_WIDTH - 1, POD_ROOF, FORWARD),
                PLATING);
        ship.fill(new BlockCell(POD_OUTER, 1, POD_AFT), new BlockCell(POD_OUTER, POD_ROOF - 1, FORWARD), PLATING);
        ship.fill(new BlockCell(POD_OUTER + 1, 1, POD_AFT), new BlockCell(-HALF_WIDTH - 1, POD_ROOF - 1, POD_AFT),
                PLATING);
        ship.fill(new BlockCell(POD_OUTER + 1, 1, FORWARD), new BlockCell(-HALF_WIDTH - 1, POD_ROOF - 1, FORWARD),
                PLATING);
        for (BlockCell leaf : POD_HATCH) {
            ship.set(leaf, AtmosphereTypes.PRESSURE_DOOR);
        }
        ship.set(new BlockCell(-11, POD_ROOF, POD_ROW), LIGHT);
    }

    private static void power(Blueprint ship) {
        // From the reactor in the pod bay's aft deck to the outer wall, and up it beside the hatch,
        // so both leaves touch a conduit (a pressure door is powered only by one it touches).
        ship.set(REACTOR, CORE);
        for (int x = POD_OUTER; x < REACTOR.x(); x++) {
            ship.set(new BlockCell(x, 0, REACTOR.z()), CONDUIT);
        }
        for (int z = REACTOR.z() + 1; z <= POD_ROW; z++) {
            ship.set(new BlockCell(POD_OUTER, 0, z), CONDUIT);
        }
        for (int y = 1; y <= 3; y++) {
            ship.set(new BlockCell(POD_OUTER, y, POD_ROW - 1), CONDUIT);
        }
        ship.set(new BlockCell(POD_OUTER, 3, POD_ROW), CONDUIT);
        ship.set(COMPUTER_CORE, ComputerCoreTypes.CORE_BLOCK);
    }
}
