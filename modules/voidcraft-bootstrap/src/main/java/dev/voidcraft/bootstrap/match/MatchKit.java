package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.match.KitItem;
import dev.voidcraft.application.match.MatchRole;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairRecipe;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The kit each seat is issued for a match (Issue #316, ADR-0143 D4), read from the server's own repair recipes so a kit
 * always holds the tool and the material a repair actually asks for.
 *
 * <p>Every crew member carries what keeps a ship fighting: a conduit splicer, a hull sealer and fire suppression, with
 * {@value #CREW_MATERIAL} of each one's material. Engineering, Aft Engineering and Damage Control carry every repair
 * tool, with {@value #ENGINEER_MATERIAL} of each material. Nothing else: no weapon, no block a player could build with
 * (Adventure refuses placing them in any case, ADR-0120 D8).
 */
public final class MatchKit {

    /** How much of each material a crew member carries. */
    static final int CREW_MATERIAL = 16;
    /** How much of each material an engineer or Damage Control carries. */
    static final int ENGINEER_MATERIAL = 32;

    private static final Set<RepairKind> CREW = EnumSet.of(RepairKind.CONDUIT, RepairKind.HULL_SEAL,
            RepairKind.SUPPRESS_HAZARD);
    private static final Set<MatchRole> ENGINEERS = EnumSet.of(MatchRole.ENGINEERING, MatchRole.ENGINEERING_AFT,
            MatchRole.DAMAGE_CONTROL);

    private static final List<String> CAPITAL_MATERIALS =
            List.of("voidcraft:capital_hull_plate", "voidcraft:capital_armor");

    private MatchKit() {
    }

    /**
     * @param role a seat
     * @return the kit its holder is issued, tools first, one stack each
     */
    public static List<KitItem> of(MatchRole role) {
        boolean engineer = ENGINEERS.contains(role);
        Set<RepairKind> kinds = engineer ? EnumSet.allOf(RepairKind.class) : CREW;
        int material = engineer ? ENGINEER_MATERIAL : CREW_MATERIAL;
        RepairTuning tuning = RepairTuning.defaults();
        List<String> tools = new ArrayList<>();
        List<String> materials = new ArrayList<>();
        for (RepairKind kind : kinds) {
            RepairRecipe recipe = tuning.recipes().get(kind);
            String tool = recipe.tool().namespace() + ":" + recipe.tool().path();
            String stuff = recipe.material().type().namespace() + ":" + recipe.material().type().path();
            if (!tools.contains(tool)) {
                tools.add(tool);
            }
            if (!materials.contains(stuff)) {
                materials.add(stuff);
            }
        }
        if (engineer) {
            // Design spec section 9 (Issue #780): a match ship's capital armour and capital plate are rebuilt from
            // capital materials, so the seats that rebuild everything carry them as well.
            for (String capital : CAPITAL_MATERIALS) {
                if (!materials.contains(capital)) {
                    materials.add(capital);
                }
            }
        }
        List<KitItem> kit = new ArrayList<>();
        tools.forEach(tool -> kit.add(new KitItem(tool, 1)));
        materials.forEach(stuff -> kit.add(new KitItem(stuff, material)));
        return List.copyOf(kit);
    }
}
