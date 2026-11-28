package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.model.automation.AutomationActionKind;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;

/**
 * Views the ship computer's console tools need that no bridge readout already carries, installed by the bootstrap so
 * this adapter names no domain type.
 *
 * <p>Each view is one a crew member's console already shows them: the breakers, doors and airlocks are the ones the
 * Automation Console's editor offers by cell (ADR-0147), numbered here in that order so "door 2" names the same door
 * on the screen and to Lumen.
 */
public final class ComputerViews {

    /** The most fixtures of one kind listed, as the Automation Console's picker lists them. */
    public static final int MAX_PER_KIND = 32;

    /**
     * One breaker, door or airlock aboard.
     *
     * @param kind {@link AutomationActionKind#BREAKER}, {@link AutomationActionKind#DOOR} or
     *     {@link AutomationActionKind#AIRLOCK}
     * @param cell its ship-local cell
     * @param component its component key
     */
    public record Fixture(AutomationActionKind kind, BlockCell cell, long component) {
        public Fixture {
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(cell, "cell");
            if (kind != AutomationActionKind.BREAKER && kind != AutomationActionKind.DOOR
                    && kind != AutomationActionKind.AIRLOCK) {
                throw new IllegalArgumentException("a fixture is a breaker, door or airlock, not " + kind);
            }
        }
    }

    private static volatile Function<ShipKey, List<Fixture>> fixtures = ship -> List.of();

    private ComputerViews() {
    }

    /**
     * @param installed each ship's breakers, doors and airlocks, in the Automation Console's order
     */
    public static void installFixtures(Function<ShipKey, List<Fixture>> installed) {
        fixtures = Objects.requireNonNull(installed, "installed");
    }

    /** Forgets every installed view, at server stop. */
    public static void uninstall() {
        fixtures = ship -> List.of();
    }

    /**
     * @param ship a ship
     * @return her breakers, doors and airlocks
     */
    public static List<Fixture> fixtures(ShipKey ship) {
        return List.copyOf(fixtures.apply(ship));
    }

    /**
     * @param ship a ship
     * @param kind which kind
     * @param number its number, 1 first, in the listed order
     * @return that fixture, when there is one
     */
    public static java.util.Optional<Fixture> fixture(ShipKey ship, AutomationActionKind kind, int number) {
        List<Fixture> ofKind = fixtures(ship).stream().filter(fixture -> fixture.kind() == kind).toList();
        return number < 1 || number > ofKind.size() ? java.util.Optional.empty()
                : java.util.Optional.of(ofKind.get(number - 1));
    }
}
