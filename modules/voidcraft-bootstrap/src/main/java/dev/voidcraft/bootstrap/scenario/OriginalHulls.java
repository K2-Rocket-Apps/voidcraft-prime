package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationRoles;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What ADR-0174's original hulls share once built: the stations they bind and the components discovery must author
 * before a build counts as done, read from what the generator actually placed rather than kept by hand.
 */
final class OriginalHulls {

    private static ComponentDiscoveryCatalog catalog;

    private OriginalHulls() {
    }

    /** The production discovery rules for every component family a hull fits: {@code VoidcraftBootstrap}'s own. */
    static synchronized ComponentDiscoveryCatalog catalog() {
        if (catalog == null) {
            // The server's own list: a copy kept here by hand never learned the survey instruments.
            ComponentDiscoveryCatalog c = dev.voidcraft.bootstrap.ProductionComponents.discovery();
            catalog = c;
        }
        return catalog;
    }

    private static final Map<String, Blueprint[]> SPLIT = new java.util.HashMap<>();

    /**
     * A hull's blocks less her magazines, and her magazines alone. As the Bastion's (ADR-0150 B3): discovery of a
     * streamed hull is not ordered tube before magazine, and a magazine keeps the first live tube it is associated
     * with, so the magazines are committed in one plan once every tube is discovered.
     *
     * @param build her build
     * @return {streamed hull, magazine load}
     */
    static synchronized Blueprint[] split(ShipworksBuild build) {
        return SPLIT.computeIfAbsent(build.name, ignored -> {
            Blueprint hull = new Blueprint();
            Blueprint load = new Blueprint();
            for (Map.Entry<BlockCell, Blueprint.Placement> e : build.ship.blocks().entrySet()) {
                boolean magazine = dev.voidcraft.domain.component.GradedBlocks.isVariantOf(e.getValue().type(),
                        dev.voidcraft.domain.launcher.LauncherTypes.MAGAZINE_BLOCK, ComponentGrade.all());
                Blueprint target = magazine ? load : hull;
                if (e.getValue().facing().isPresent()) {
                    target.set(e.getKey(), e.getValue().type(), e.getValue().facing().get());
                } else {
                    target.set(e.getKey(), e.getValue().type());
                }
            }
            build.ship.rooms().forEach(hull::name);
            return new Blueprint[] {hull, load};
        });
    }

    /**
     * What a finished build must hold before her magazines are loaded: everything but the magazines.
     *
     * @param build her build
     * @param grade her class
     * @return the fitted check for the streamed hull
     */
    static ScenarioBuild.Fitted withoutMagazines(ShipworksBuild build, ComponentGrade grade) {
        ScenarioBuild.Fitted all = fitted(build, grade);
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>(all.components());
        components.remove(dev.voidcraft.domain.launcher.LauncherTypes.MAGAZINE);
        return new ScenarioBuild.Fitted(components, all.stations());
    }

    /**
     * The stations every original hull binds and, per component type, how many of her fittings discovery authors.
     * Conduit is left out: it is trunk, counted by her power test, not a fitting.
     *
     * @param build her build
     * @param grade her class
     * @return what a finished build must hold
     */
    static ScenarioBuild.Fitted fitted(ShipworksBuild build, ComponentGrade grade) {
        Map<ComponentTypeId, Integer> components = new LinkedHashMap<>();
        for (BlockCell cell : build.fitted.keySet()) {
            Blueprint.Placement placement = build.ship.blocks().get(cell);
            if (placement == null) {
                continue;
            }
            catalog().find(placement.type()).ifPresent(entry -> {
                if (!entry.componentType().equals(dev.voidcraft.domain.power.PowerTypes.CONDUIT)) {
                    components.merge(entry.componentType(), 1, Integer::sum);
                }
            });
        }
        return new ScenarioBuild.Fitted(components, List.of(StationRoles.HELM, StationRoles.TACTICAL,
                StationRoles.ENGINEERING, StationRoles.SCIENCE, StationRoles.CAPTAIN, StationRoles.DAMAGE_CONTROL,
                StationRoles.VIEWSCREEN, StationRoles.OPERATIONS, StationRoles.COMPUTER, StationRoles.AUTOMATION,
                StationRoles.DEFENSE, StationRoles.TRANSPORTER));
    }
}
