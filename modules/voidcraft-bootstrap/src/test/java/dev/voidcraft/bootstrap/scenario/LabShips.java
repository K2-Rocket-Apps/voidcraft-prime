package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import java.util.List;
import java.util.Set;

/**
 * The 29 different ships of the game for the crash lab.
 *
 * <p>So far only their names are here. Every ship is one block of stone.
 */
public final class LabShips {

    /** The six capital ships. Every other ship counts as small. */
    public static final Set<String> CAPITAL = Set.of("bastion", "thessaly", "concordance", "aeternum", "tempest",
            "cosco");

    /** The names of all 29, the smallest ships first. */
    public static List<String> names() {
        return List.of("escape_pod", "shuttle", "tow_drone", "tow_corvette", "tow_tug", "capture_corvette",
                "survey_skiff", "fleet_corvette", "fleet_torpedo_boat", "shield_gunboat", "halcyon", "target_drone",
                "resolute", "shield_bastion", "tender", "endeavour", "endeavour2", "endeavour3", "endeavour4",
                "endeavour5", "raider", "strake", "horizon", "concordance", "aeternum", "bastion", "thessaly",
                "tempest", "cosco");
    }

    /** The names of the ships that are no capital ships. */
    public static List<String> small() {
        return names().stream().filter(name -> !CAPITAL.contains(name)).toList();
    }

    /** One ship, with what is left of the plate under her. */
    public LabHull get(String name) {
        return LabHull.box(name, LabTables.block("minecraft:stone"), 1, 1, 1);
    }
}
