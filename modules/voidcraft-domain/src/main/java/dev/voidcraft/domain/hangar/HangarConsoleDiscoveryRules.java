package dev.voidcraft.domain.hangar;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Optional;
import java.util.Set;

/** Registers the discovery rule for a placed hangar console (ADR-0076). */
public final class HangarConsoleDiscoveryRules {

    /** A console starts with the integrity of any other bridge fitting. */
    public static final ComponentHealth DEFAULT_HEALTH = new ComponentHealth(100, 100);

    /** A console is read by its cell, not its facing. */
    public static final ModelVector UP = new ModelVector(0, 1, 0);

    /** Only the component index cares: a console is looked up by cell when it is used. */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.COMPONENT_INDEX);

    private HangarConsoleDiscoveryRules() {
    }

    /**
     * Adds the console rule to a shared discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerInto(ComponentDiscoveryCatalog catalog) {
        catalog.register(HangarConsoleTypes.CONSOLE_BLOCK, HangarConsoleTypes.CONSOLE, TOPICS,
                sample -> Optional.of(new DiscoveredComponent(
                        HangarConsoleTypes.CONSOLE,
                        new ComponentPlacement(sample.cell(), UP),
                        DEFAULT_HEALTH,
                        ComponentOperatingState.OPERATIONAL,
                        Optional.empty())));
    }
}
