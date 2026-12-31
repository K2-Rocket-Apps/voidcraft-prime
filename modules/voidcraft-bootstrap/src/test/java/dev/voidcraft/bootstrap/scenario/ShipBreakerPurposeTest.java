package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every breaker on every scenario ship does something: moving it from its as-built position, in the real power
 * system and allocator, changes what is fed (a fitting or conduit cut from generation, or a load no longer served).
 * A breaker that only ties two networks that each have their own plant changes nothing on purpose; its hull names
 * it in {@link #TIE_BREAKERS}.
 *
 * <p>The USS Tempest is not here: she is streamed from her plan, not built from a blueprint.
 */
class ShipBreakerPurposeTest {
    private static final ShipKey SHIP = new ShipKey(4401);

    /** Breakers between two networks that each have generation, by hull, named on purpose. */
    private static final Map<String, Supplier<Set<BlockCell>>> TIE_BREAKERS = ties();

    private static Map<String, Supplier<Set<BlockCell>>> ties() {
        Map<String, Supplier<Set<BlockCell>>> ties = new LinkedHashMap<>();
        // Her four buses each have their own plants; every cross-tie joins two of them.
        ties.put(AeternumFrame.NAME, () -> AeternumHull.build().power().ties().stream()
                .map(AeternumPowerGrid.CrossTie::cell).collect(Collectors.toSet()));
        // Every Resolution has an upper and a lower plant, and one breaker between them.
        for (ResolutionRefit refit : ResolutionRefit.values()) {
            ties.put(refit.option.id(), () -> Set.of(ResolutionHull.BREAKER));
        }
        return Map.copyOf(ties);
    }

    record Hull(String name, Supplier<Blueprint> blocks) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Hull> hulls() {
        Map<String, Hull> hulls = new LinkedHashMap<>();
        for (CastHull cast : CastHull.values()) {
            if (cast != CastHull.TEMPEST) {
                hulls.putIfAbsent(cast.option().id(), new Hull(cast.option().id(), cast::blueprint));
            }
        }
        hulls.putIfAbsent("endeavour2", new Hull("endeavour2", EndeavourTwoHull::blueprint));
        hulls.putIfAbsent("endeavour3", new Hull("endeavour3", EndeavourThreeHull::blueprint));
        hulls.putIfAbsent("endeavour4", new Hull("endeavour4", EndeavourFourHull::blueprint));
        hulls.putIfAbsent("endeavour5", new Hull("endeavour5", EndeavourFiveHull::blueprint));
        // The Bastion that ship spawn builds is her own hull, not the cast picker's stock plate.
        hulls.putIfAbsent("bastion-spawned", new Hull("bastion-spawned", () -> BastionHull.build().ship));
        hulls.putIfAbsent("horizon", new Hull("horizon", HorizonHull::blueprint));
        hulls.putIfAbsent("thessaly", new Hull("thessaly", () -> ThessalyHull.build().ship));
        hulls.putIfAbsent("concordance", new Hull("concordance", () -> ConcordanceHull.build().ship));
        hulls.putIfAbsent(AeternumFrame.NAME, new Hull(AeternumFrame.NAME, () -> AeternumHull.build().hull().ship));
        hulls.putIfAbsent("tender", new Hull("tender", TenderHull::blueprint));
        return hulls.values().stream();
    }

    @ParameterizedTest
    @MethodSource("hulls")
    void everyBreakerChangesWhatIsFedOrIsNamedATie(Hull hull) {
        BlueprintPowerGrid grid = new BlueprintPowerGrid(SHIP, hull.blocks().get());
        Set<BlockCell> ties = TIE_BREAKERS.getOrDefault(hull.name(), Set::of).get();
        Set<String> asBuilt = fed(grid);
        List<String> idle = new ArrayList<>();
        int breakers = 0;
        for (ComponentRecord breaker : grid.of(PowerTypes.BREAKER)) {
            breakers++;
            boolean closed = grid.power.breakerRows(SHIP).get(breaker.key()).closed();
            grid.power.setBreaker(grid.handle, breaker.key(), !closed, grid.stamp()).orElseThrow();
            Set<String> moved = fed(grid);
            grid.power.setBreaker(grid.handle, breaker.key(), closed, grid.stamp()).orElseThrow();
            // The breaker's own node leaves its network whenever it opens; that is not something it feeds.
            String itself = "node " + PowerNodeId.ofComponent(breaker.key()).value();
            Set<String> before = new HashSet<>(asBuilt);
            before.remove(itself);
            moved.remove(itself);
            boolean changes = !moved.equals(before);
            BlockCell cell = breaker.placement().cell();
            if (!changes && !ties.contains(cell)) {
                idle.add(cell + (closed ? " (closed as built)" : " (open as built)"));
            }
        }
        System.out.printf("BREAKERPURPOSE %s breakers=%d idle=%d ties=%d%n", hull, breakers, idle.size(),
                ties.size());
        assertTrue(idle.isEmpty(), hull + ": moving these breakers changes nothing that is fed, and the hull does not"
                + " name them as ties: " + idle);
    }

    /** Every power node on a generated network, and every load served when every load asks. */
    private static Set<String> fed(BlueprintPowerGrid grid) {
        PowerPublishedView view = grid.settle();
        Set<String> fed = new HashSet<>();
        view.networkOf().forEach((node, network) -> {
            var aggregate = view.aggregates().get(network);
            if (aggregate != null && aggregate.generationCapacity() > 0) {
                fed.add("node " + node.value());
            }
        });
        grid.solveAtFullDemand().attached().forEach((key, share) -> {
            if (share.served() > 0) {
                fed.add("load " + key.value());
            }
        });
        return fed;
    }
}
