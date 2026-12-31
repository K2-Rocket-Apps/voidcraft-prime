package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Every shield emitter whose name says a side covers that side: the production classifier, fitted to the hull's
 * block extent as {@code ShieldSystem} fits it, puts the emitter's centre on the named face. Names come from a
 * hull's fitted list or its named emitter cells. A hull that names no emitter is printed, not failed.
 *
 * <p>The USS Tempest is not here: she is streamed from her plan, not built from a blueprint.
 */
class ShieldLabelTest {
    /** A hull's blocks and the names it gives its fittings, by cell. */
    record Named(Blueprint ship, Map<BlockCell, String> names) {
    }

    record Hull(String name, Supplier<Named> build) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Hull> hulls() {
        Map<String, Hull> hulls = new LinkedHashMap<>();
        Map<BlockCell, String> endeavour = sides(EndeavourHull.FORWARD_EMITTER, EndeavourHull.AFT_EMITTER,
                List.of(EndeavourHull.PORT_EMITTER), List.of(EndeavourHull.STARBOARD_EMITTER),
                EndeavourHull.DORSAL_EMITTER, EndeavourHull.VENTRAL_EMITTER);
        Map<BlockCell, String> strake = sides(StrakeHull.FORWARD_EMITTER, StrakeHull.AFT_EMITTER,
                List.of(StrakeHull.PORT_EMITTER), List.of(StrakeHull.STARBOARD_EMITTER),
                StrakeHull.DORSAL_EMITTER, StrakeHull.VENTRAL_EMITTER);
        Map<BlockCell, String> halcyon = sides(HalcyonHull.FORWARD_EMITTER, HalcyonHull.AFT_EMITTER,
                List.of(HalcyonHull.PORT_EMITTER), List.of(HalcyonHull.STARBOARD_EMITTER),
                HalcyonHull.DORSAL_EMITTER, HalcyonHull.VENTRAL_EMITTER);
        Map<BlockCell, String> bastion = sides(ScenarioHulls.BASTION_FORWARD_EMITTER,
                ScenarioHulls.BASTION_AFT_EMITTER, ScenarioHulls.BASTION_PORT_EMITTERS,
                List.of(ScenarioHulls.BASTION_STARBOARD_EMITTER), ScenarioHulls.BASTION_DORSAL_EMITTER, null);
        Map<String, Map<BlockCell, String>> named = Map.of("endeavour", endeavour, "strake", strake, "halcyon",
                halcyon, "bastion", bastion);
        for (CastHull cast : CastHull.values()) {
            if (cast != CastHull.TEMPEST) {
                String id = cast.option().id();
                hulls.putIfAbsent(id, new Hull(id, () -> new Named(cast.blueprint(), named.getOrDefault(id,
                        Map.of()))));
            }
        }
        // The refits keep the Endeavour's emitter cells; the test checks each still holds an emitter.
        hulls.putIfAbsent("endeavour2", new Hull("endeavour2", () -> new Named(EndeavourTwoHull.blueprint(),
                endeavour)));
        hulls.putIfAbsent("endeavour3", new Hull("endeavour3", () -> new Named(EndeavourThreeHull.blueprint(),
                endeavour)));
        hulls.putIfAbsent("endeavour4", new Hull("endeavour4", () -> new Named(EndeavourFourHull.blueprint(),
                endeavour)));
        hulls.putIfAbsent("endeavour5", new Hull("endeavour5", () -> new Named(EndeavourFiveHull.blueprint(),
                endeavour)));
        hulls.putIfAbsent("bastion-spawned", new Hull("bastion-spawned", () -> {
            var build = BastionHull.build();
            return new Named(build.ship, Map.copyOf(build.fitted));
        }));
        hulls.putIfAbsent("horizon", new Hull("horizon", () -> new Named(HorizonHull.blueprint(), Map.of())));
        hulls.putIfAbsent("thessaly", new Hull("thessaly", () -> shipworks(ThessalyHull.build())));
        hulls.putIfAbsent("concordance", new Hull("concordance", () -> shipworks(ConcordanceHull.build())));
        hulls.putIfAbsent(AeternumFrame.NAME, new Hull(AeternumFrame.NAME,
                () -> shipworks(AeternumHull.build().hull())));
        hulls.putIfAbsent("tender", new Hull("tender", () -> new Named(TenderHull.blueprint(), Map.of())));
        return hulls.values().stream();
    }

    @ParameterizedTest
    @MethodSource("hulls")
    void everyEmitterNamedForASideCoversThatSide(Hull hull) {
        Named named = hull.build().get();
        Set<BlockCell> emitters = emitters(named.ship());
        ShieldFieldGeometry geometry = ShieldFieldGeometry.fittedTo(named.ship().asSource().bounds(),
                ShieldFieldGeometry.standard());
        List<String> wrong = new ArrayList<>();
        List<String> unsure = new ArrayList<>();
        int checked = 0;
        for (Map.Entry<BlockCell, String> entry : named.names().entrySet()) {
            BlockCell cell = entry.getKey();
            if (!isShieldEmitter(entry.getValue())) {
                continue;
            }
            if (!emitters.contains(cell)) {
                wrong.add(cell + " is named \"" + entry.getValue() + "\" but holds no shield emitter");
                continue;
            }
            Optional<ShieldRegion> side = side(entry.getValue(), cell);
            if (side.isEmpty()) {
                unsure.add(cell + " \"" + entry.getValue() + "\"");
                continue;
            }
            checked++;
            ShieldRegion actual = ShieldClassifier.classifyLocalPoint(geometry, cell.centreInModel()).orElseThrow();
            if (actual != side.get()) {
                wrong.add(cell + " \"" + entry.getValue() + "\" covers " + actual);
            }
        }
        System.out.printf("SHIELDLABEL %s emitters=%d checked=%d unnamedSide=%d%s%n", hull, emitters.size(),
                checked, unsure.size(), checked == 0 && !emitters.isEmpty() ? " NO-NAMES" : "");
        assertTrue(wrong.isEmpty(), hull + ": " + wrong);
    }

    private static Named shipworks(ShipworksBuild build) {
        return new Named(build.ship, Map.copyOf(build.fitted));
    }

    /** The shield emitters production discovery finds in {@code ship}. */
    static Set<BlockCell> emitters(Blueprint ship) {
        Set<BlockCell> out = new LinkedHashSet<>();
        ship.blocks().forEach((cell, block) -> OriginalHulls.catalog().find(block.type())
                .flatMap(entry -> entry.rule().discover(new BlockSample(cell, block.type(), true, block.facing())))
                .filter(component -> component.typeId().equals(ShieldEmitterTypes.EMITTER))
                .ifPresent(component -> out.add(cell)));
        return out;
    }

    static boolean isShieldEmitter(String name) {
        return name.toLowerCase(Locale.ROOT).replace('_', ' ').contains("shield emitter");
    }

    /** The side a fitting's name says, or empty when it says none or cannot say which (a flank on the keel). */
    static Optional<ShieldRegion> side(String name, BlockCell cell) {
        String words = " " + name.toLowerCase(Locale.ROOT).replaceAll("[^a-z]+", " ") + " ";
        if (words.contains(" forward ") || words.contains(" fore ")) {
            return Optional.of(ShieldRegion.FORWARD);
        }
        if (words.contains(" aft ")) {
            return Optional.of(ShieldRegion.AFT);
        }
        if (words.contains(" port ")) {
            return Optional.of(ShieldRegion.PORT);
        }
        if (words.contains(" starboard ") || words.contains(" stbd ")) {
            return Optional.of(ShieldRegion.STARBOARD);
        }
        if (words.contains(" dorsal ")) {
            return Optional.of(ShieldRegion.DORSAL);
        }
        if (words.contains(" ventral ")) {
            return Optional.of(ShieldRegion.VENTRAL);
        }
        if (words.contains(" flank ") && cell.x() != 0) {
            // Port is +x on every hull here (the Endeavour's port emitter is at x 8).
            return Optional.of(cell.x() > 0 ? ShieldRegion.PORT : ShieldRegion.STARBOARD);
        }
        return Optional.empty();
    }

    private static Map<BlockCell, String> sides(BlockCell forward, BlockCell aft, List<BlockCell> port,
            List<BlockCell> starboard, BlockCell dorsal, BlockCell ventral) {
        Map<BlockCell, String> out = new LinkedHashMap<>();
        out.put(forward, "shield emitter (forward)");
        out.put(aft, "shield emitter (aft)");
        port.forEach(cell -> out.put(cell, "shield emitter (port)"));
        starboard.forEach(cell -> out.put(cell, "shield emitter (starboard)"));
        out.put(dorsal, "shield emitter (dorsal)");
        if (ventral != null) {
            out.put(ventral, "shield emitter (ventral)");
        }
        return out;
    }
}
