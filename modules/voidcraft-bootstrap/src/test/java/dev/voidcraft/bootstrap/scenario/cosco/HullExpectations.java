package dev.voidcraft.bootstrap.scenario.cosco;

import dev.voidcraft.model.space.BlockFacing;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * What the static capital-hull tests expect of each {@link HullProfile}: the numbers that depend on a
 * hull's size, in one place, beside the reason each differs. A property every hull of the family keeps — a
 * tube fed by exactly two magazines, four emitters on every face of the field, a player who can walk to
 * every room — is asserted identically for both and is not here; only a count that scales with the hull is.
 *
 * <p>The Cosco's are the numbers her tests always held. The Tempest's are measured from her generated hull
 * (Issue #337) and are floors a regression would fall below, never targets her plan was bent to meet.
 *
 * @param blocksLow fewest blocks she may emit
 * @param blocksHigh most blocks she may emit
 * @param minDecks fewest decks
 * @param tubes torpedo tubes (each has two magazines)
 * @param minShieldEmitters fewest shield emitters in all
 * @param minZones fewest pressure zones
 * @param minWeaponMounts fewest weapon mounts discovery authors from her blocks
 * @param reactorCores capital reactor cores in all: the plants' and the warp core's forty
 * @param minConduits her grid has more conduits than this
 * @param minDoors more doors than this are fed
 * @param minLiftEngines more lift engines than this are fed
 * @param maxUnrepaired the most loads her plan names as ones it cannot keep fed through a loss
 * @param minPlants fewest reactor plants, the warp core counted
 * @param beamFacings her beam mounts' facings, forward ones first: the Cosco has two at each end
 * @param tractorFacings her tractor emitters' facings, forward ones first
 * @param minWalkableCells cells a player can stand in aboard her, more than this
 * @param mainScreenWidth the main bridge's viewscreen width in tiles
 * @param mainScreenHeight the main bridge's viewscreen height in tiles
 * @param battleScreenWidth the battle bridge's viewscreen width in tiles
 * @param battleScreenHeight the battle bridge's viewscreen height in tiles
 * @param omissions exactly what her plan reports leaving out at her design length: empty for the Cosco
 * @param unplacedRooms rooms of her plan that no site took, by the start of the name the layout reports: the
 *     Cosco's Shield Generator Room 5 (her anchor lies outside the room, a fault she has always had), none for
 *     the Tempest
 * @param adaptations exactly what her plan moved or trimmed to fit: nothing for the Cosco
 * @param unpoweredLeaves door leaves her power pass names as ones no conduit can reach, as
 *     {@code atmosphere/door at cell(x, y, z)}: none for the Cosco
 * @param liftlessDecks decks her plan names as having no turbolift pad: none for the Cosco
 * @param registryOnStern whether her registry is painted on her stern beside the airlock
 * @param minPlainKeel plain stretches of her keel, where no belt runs
 * @param minArmouredKeel belted stretches of her keel
 * @param refusedSites exterior sites the plan asked for and no candidate cell took, by label: the Cosco's
 *     dorsal sensor array, and the Tempest's third stern phaser array
 * @param bareRooms rooms whose kind has furniture templates and no template fits, by room kind
 */
record HullExpectations(long blocksLow, long blocksHigh, int minDecks, int tubes, int minShieldEmitters,
        int minZones, int minWeaponMounts, int reactorCores, int minConduits, int minDoors, int minLiftEngines,
        int maxUnrepaired, int minPlants, List<BlockFacing> beamFacings, List<BlockFacing> tractorFacings,
        int minWalkableCells, int mainScreenWidth, int mainScreenHeight, int battleScreenWidth,
        int battleScreenHeight, Set<String> omissions, Set<String> unplacedRooms, Set<String> adaptations,
        Set<String> unpoweredLeaves, Set<Integer> liftlessDecks,
        boolean registryOnStern, int minPlainKeel, int minArmouredKeel, Set<String> refusedSites,
        Map<String, Integer> bareRooms) {

    /** Two forward and two aft: the Cosco's beams and her tractor emitters. */
    private static final List<BlockFacing> FOUR = List.of(BlockFacing.SOUTH, BlockFacing.SOUTH, BlockFacing.NORTH,
            BlockFacing.NORTH);

    private static final HullExpectations COSCO = new HullExpectations(CoscoSpec.BLOCKS_LOW, CoscoSpec.BLOCKS_HIGH,
            20, 14, 30, 20, 90, 80, 5_000, 2_000, 500, 2, 7, FOUR, FOUR, 100_000, 16, 8, 12, 4, Set.of(),
            Set.of("Shield Generator Room 5 [SECONDARY@32@z1i1c3]"), Set.of(), Set.of(), Set.of(), true, 50, 20,
            Set.of("Dorsal sensor array"),
            Map.ofEntries(Map.entry("CREW_QUARTERS", 4), Map.entry("DAMAGE_CONTROL", 8), Map.entry("ENGINE_ROOM", 20),
                    Map.entry("GYMNASIUM", 14), Map.entry("KEEL_ENGINE_ROOM", 6), Map.entry("LOUNGE", 1),
                    Map.entry("OFFICE", 2), Map.entry("OFFICER_QUARTERS", 6), Map.entry("SCIENCE_LAB", 15),
                    Map.entry("SPARE_PARTS", 21), Map.entry("STORAGE", 6), Map.entry("TRANSPORTER_ROOM", 4)));

    /** The Tempest's: blocks inside the owner's 200,000-250,000 window, the rest measured. */
    private static final HullExpectations TEMPEST = new HullExpectations(200_000L, 250_000L, 12, 14, 24, 15, 60, 80,
            1_000, 200, 100, 2, 5, FOUR, FOUR, 20_000, 14, 7, 12, 4,
            Set.of("secondary hull frame 3 has no stairwell: main engineering fills the frame, and the stairs of the"
                            + " frames either side serve every deck",
                    "secondary hull frame 5 has no pressure zone of its own: its decks belong to the frames whose"
                            + " stairs reach them",
                    "secondary hull frame 5 has no stairwell: the battle bridge stands in its place, and the other"
                            + " frames' stairs serve every deck",
                    "zone 22 (secondary hull frame 3) has no bus B gravity generator: no clear floor cell against a"
                            + " wall within its rooms",
                    "the registry is not painted on the stern: her nacelles stand behind the rim on either side of"
                            + " the airlock, and the rim above it carries her name"),
            Set.of(),
            Set.of("the main shuttle bay is one deck tall: her stern is too low to stand the aft torpedo room over"
                            + " a taller one",
                    "Computer Core has 2 of its 3 decks: the saucer's hull is too thin for the lowest",
                    "Shield Generator Room 1 moved from SAUCER b4s0h1i0 to b4s0h0i0: a merged room stands there",
                    "Shield Generator Room 3 moved from SAUCER b4s4h1i0 to b4s4h0i0: a merged room stands there",
                    "Shield Generator Room 5 moved from SECONDARY z1i1c3 to z1i1c0: its anchor cell(17, 18, -10) lies"
                            + " outside the secondary hull",
                    "Shield Generator Room 6 moved from SECONDARY z4i2c3 to z4i1c1: frame 5 has no room 2",
                    "Escape Pod Bay moved from SECONDARY z2i1c2 to z1i0c0: its anchor cell(-18, 18, 13) lies outside"
                            + " the secondary hull",
                    "Escape Pod Bay moved from SECONDARY z2i1c3 to z1i0c1: its anchor cell(17, 18, 13) lies outside"
                            + " the secondary hull",
                    "Escape Pod Bay moved from SECONDARY z3i2c2 to z3i1c0: frame 4 has no room 2",
                    "Escape Pod Bay moved from SECONDARY z3i2c3 to z3i1c1: frame 4 has no room 2"),
            Set.of("atmosphere/door at cell(0, 29, -29)"), Set.of(), false, 15, 8,
            Set.of("Stern phaser array 3a"),
            Map.ofEntries(Map.entry("BRIEFING", 3), Map.entry("CARGO_HOLD", 1), Map.entry("CREW_QUARTERS", 13),
                    Map.entry("DAMAGE_CONTROL", 1), Map.entry("ENGINE_ROOM", 4), Map.entry("KEEL_ENGINE_ROOM", 2),
                    Map.entry("LOUNGE", 2), Map.entry("MESS_HALL", 1), Map.entry("OFFICE", 2),
                    Map.entry("OFFICER_QUARTERS", 8), Map.entry("SHIELD_GENERATOR", 1), Map.entry("SPARE_PARTS", 2),
                    Map.entry("STORAGE", 1), Map.entry("TRANSPORTER_ROOM", 1)));

    static HullExpectations of(HullProfile profile) {
        return switch (profile) {
            case COSCO -> COSCO;
            case TEMPEST -> TEMPEST;
        };
    }
}
