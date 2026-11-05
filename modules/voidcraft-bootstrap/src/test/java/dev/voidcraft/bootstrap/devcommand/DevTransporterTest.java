package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.transporter.TransporterSystem;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** What {@code inspect transporter} prints for the Endeavour's alcove (ADR-0152). */
class DevTransporterTest {

    private static final ShipKey SHIP = new ShipKey(11);
    private static final TickStamp TICK = new TickStamp(1L);

    @Test
    @DisplayName("an IDLE core, its pad with the emitter over it, and an unserved buffer, each on its own line")
    void endeavourAlcove() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        TransporterTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        ComponentRecord core = add(registry, TransporterTypes.CORE, ComponentGrade.LIGHT, 6, 2, 6);
        ComponentRecord buffer = add(registry, TransporterTypes.PATTERN_BUFFER, ComponentGrade.STANDARD, 6, 2, 7);
        ComponentRecord pad = add(registry, TransporterTypes.PAD, ComponentGrade.STANDARD, 4, 1, 6);
        ComponentRecord emitter = add(registry, TransporterTypes.EMITTER, ComponentGrade.STANDARD, 4, 4, 6);
        Map<ComponentKey, Double> served = Map.of(core.key(), 20.0);
        TransporterSystem system = new TransporterSystem(registry, new TransporterSystem.PowerPort() {
            @Override
            public void reserve(ShipHandle ship, ComponentKey component, int watts) {
            }

            @Override
            public OptionalDouble served(ShipKey ship, ComponentKey component) {
                Double watts = served.get(component);
                return watts == null ? OptionalDouble.empty() : OptionalDouble.of(watts);
            }
        });
        system.declareDemand(new ShipHandle(SHIP, new ShipEpoch(1)));
        system.step(SHIP);

        List<String> lines = DevTransporter.lines(SHIP, system.installationsOf(SHIP));

        assertEquals(5, lines.size(), String.join("\n", lines));
        assertTrue(lines.get(0).endsWith("1 installation"), lines.get(0));
        assertTrue(lines.get(1).contains("LIGHT") && lines.get(1).contains("IDLE")
                && lines.get(1).contains("demand=20W served=20.0W") && lines.get(1).contains("pads=1/1"), lines.get(1));
        assertTrue(lines.get(2).contains("pad " + pad.key().value()) && lines.get(2).endsWith(
                "emitter=" + emitter.key().value()), lines.get(2));
        assertTrue(lines.get(3).contains("emitter " + emitter.key().value()), lines.get(3));
        assertTrue(lines.get(4).contains("buffer " + buffer.key().value()) && lines.get(4).endsWith("unserved"),
                lines.get(4));
    }

    private static ComponentRecord add(ComponentRegistry registry, ComponentTypeId type, ComponentGrade grade, int x,
            int y, int z) {
        return registry.registerGraded(SHIP, type, grade,
                new ComponentPlacement(new BlockCell(x, y, z), new ModelVector(-1, 0, 0)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL, Optional.empty(), ComponentCause.EXPLICIT_MUTATION, TICK)
                .orElseThrow();
    }
}
