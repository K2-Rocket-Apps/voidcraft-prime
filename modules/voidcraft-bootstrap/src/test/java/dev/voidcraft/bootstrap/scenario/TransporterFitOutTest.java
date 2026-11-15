package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.transporter.TransporterDiscoveryRules;
import dev.voidcraft.domain.transporter.TransporterInstallations;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The factory transporters of ADR-0157 (plan section 18.6), read from each generator's blueprint: every cell and facing
 * of the tables, discovery binding them into one installation with an emitter over every pad, and clear standing room
 * over every pad.
 */
class TransporterFitOutTest {

    private static final ShipKey SHIP = new ShipKey(1);

    @Test
    @DisplayName("the Endeavour: one LIGHT installation, one pad, its emitter three cells over it, a STANDARD buffer")
    void endeavour() {
        Blueprint ship = EndeavourHull.blueprint();
        assertPlaced(ship, EndeavourHull.TRANSPORTER_PAD, TransporterTypes.PAD_BLOCK, Optional.empty());
        assertPlaced(ship, EndeavourHull.TRANSPORTER_EMITTER, TransporterTypes.EMITTER_BLOCK,
                Optional.of(BlockFacing.DOWN));
        assertPlaced(ship, EndeavourHull.TRANSPORTER_CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE,
                Optional.of(BlockFacing.SOUTH));
        assertPlaced(ship, EndeavourHull.TRANSPORTER_CORE, TransporterTypes.CORE_LIGHT_BLOCK,
                Optional.of(BlockFacing.WEST));
        assertPlaced(ship, EndeavourHull.PATTERN_BUFFER, TransporterTypes.BUFFER_BLOCK,
                Optional.of(BlockFacing.WEST));
        for (BlockCell conduit : EndeavourHull.TRANSPORTER_CONDUITS) {
            assertEquals("power_conduit", ship.blocks().get(conduit).type().path(), conduit.toString());
        }
        TransporterInstallations.Installation installation = onlyInstallation(ship);
        assertEquals(ComponentGrade.LIGHT, installation.core().grade());
        assertEquals(1, installation.pads().size());
        assertEquals(1, installation.buffers().size());
        assertEmitterOverEveryPad(installation);
        assertStandingRoom(ship, List.of(EndeavourHull.TRANSPORTER_PAD));
        assertAir(ship, new BlockCell(4, 2, 8), "her operator's cell");
    }

    @Test
    @DisplayName("the Strake: one STANDARD installation, two pads, an emitter six cells over each")
    void strake() {
        Blueprint ship = StrakeHull.blueprint();
        for (BlockCell pad : StrakeHull.TRANSPORTER_PADS) {
            assertPlaced(ship, pad, TransporterTypes.PAD_BLOCK, Optional.empty());
        }
        for (BlockCell emitter : StrakeHull.TRANSPORTER_EMITTERS) {
            assertPlaced(ship, emitter, TransporterTypes.EMITTER_BLOCK, Optional.of(BlockFacing.DOWN));
        }
        assertPlaced(ship, StrakeHull.TRANSPORTER_CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE,
                Optional.of(BlockFacing.WEST));
        assertPlaced(ship, StrakeHull.TRANSPORTER_CORE, TransporterTypes.CORE_BLOCK, Optional.of(BlockFacing.WEST));
        assertPlaced(ship, StrakeHull.PATTERN_BUFFER, TransporterTypes.BUFFER_BLOCK, Optional.of(BlockFacing.WEST));
        TransporterInstallations.Installation installation = onlyInstallation(ship);
        assertEquals(ComponentGrade.STANDARD, installation.core().grade());
        assertEquals(2, installation.pads().size());
        assertEmitterOverEveryPad(installation);
        assertStandingRoom(ship, StrakeHull.TRANSPORTER_PADS);
        assertAir(ship, new BlockCell(2, 2, 9), "her operator's cell");
    }

    @Test
    @DisplayName("the Bastion: one CAPITAL installation, four pads, four emitters, two buffers; the lane stays open")
    void bastion() {
        Blueprint ship = BastionHull.build().ship;
        for (BlockCell pad : BastionHull.TRANSPORTER_PADS) {
            assertPlaced(ship, pad, TransporterTypes.PAD_BLOCK, Optional.empty());
        }
        for (BlockCell emitter : BastionHull.TRANSPORTER_EMITTERS) {
            assertPlaced(ship, emitter, TransporterTypes.EMITTER_BLOCK, Optional.of(BlockFacing.DOWN));
        }
        assertPlaced(ship, BastionHull.TRANSPORTER_CONSOLE, ScenarioHulls.TRANSPORTER_CONSOLE,
                Optional.of(BlockFacing.SOUTH));
        assertPlaced(ship, BastionHull.TRANSPORTER_CORE, TransporterTypes.CORE_CAPITAL_BLOCK,
                Optional.of(BlockFacing.EAST));
        for (BlockCell buffer : BastionHull.PATTERN_BUFFERS) {
            assertPlaced(ship, buffer, TransporterTypes.BUFFER_CAPITAL_BLOCK, Optional.of(BlockFacing.EAST));
        }
        TransporterInstallations.Installation installation = onlyInstallation(ship);
        assertEquals(ComponentGrade.CAPITAL, installation.core().grade());
        assertEquals(4, installation.pads().size());
        assertEquals(4, installation.emitters().size());
        assertEquals(2, installation.buffers().size());
        assertEmitterOverEveryPad(installation);
        assertStandingRoom(ship, BastionHull.TRANSPORTER_PADS);
        assertAir(ship, new BlockCell(4, 15, -20), "her operator's cell");
        for (int z = -30; z <= -20; z++) {
            for (int x = -2; x <= 1; x++) {
                for (int y = 15; y <= 17; y++) {
                    assertAir(ship, new BlockCell(x, y, z), "the through-corridor's lane");
                }
            }
        }
    }

    private static void assertPlaced(Blueprint ship, BlockCell cell, dev.voidcraft.model.block.BlockTypeId type,
            Optional<BlockFacing> facing) {
        Blueprint.Placement placed = ship.blocks().get(cell);
        assertTrue(placed != null, "nothing at " + cell);
        assertEquals(type, placed.type(), cell.toString());
        assertEquals(facing, placed.facing(), cell + " facing");
    }

    private static void assertAir(Blueprint ship, BlockCell cell, String what) {
        assertFalse(ship.blocks().containsKey(cell), what + " " + cell + " holds " + ship.blocks().get(cell));
    }

    /** Two cells of air over every pad, up to the emitter. */
    private static void assertStandingRoom(Blueprint ship, List<BlockCell> pads) {
        for (BlockCell pad : pads) {
            for (int up = 1; up <= 2; up++) {
                assertAir(ship, new BlockCell(pad.x(), pad.y() + up, pad.z()), "standing room over the pad");
            }
        }
    }

    private static void assertEmitterOverEveryPad(TransporterInstallations.Installation installation) {
        for (ComponentRecord pad : installation.pads()) {
            assertTrue(installation.emitterOver().containsKey(pad.key()), "no emitter over " + pad.placement());
        }
    }

    /** Discovers the blueprint's transporter blocks as production discovery would, and binds them. */
    private static TransporterInstallations.Installation onlyInstallation(Blueprint ship) {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        TransporterDiscoveryRules.registerInto(catalog);
        List<ComponentRecord> cores = new ArrayList<>();
        List<ComponentRecord> parts = new ArrayList<>();
        long key = 1;
        for (Map.Entry<BlockCell, Blueprint.Placement> entry : ship.blocks().entrySet()) {
            Optional<ComponentDiscoveryCatalog.Entry> rule = catalog.find(entry.getValue().type());
            if (rule.isEmpty()) {
                continue;
            }
            BlockSample sample = entry.getValue().facing()
                    .map(facing -> BlockSample.oriented(entry.getKey(), entry.getValue().type(), true, facing))
                    .orElse(new BlockSample(entry.getKey(), entry.getValue().type(), true));
            DiscoveredComponent found = rule.orElseThrow().rule().discover(sample)
                    .orElseThrow(() -> new AssertionError(entry + " authors no component"));
            ComponentRecord record = new ComponentRecord(new ComponentKey(key++), SHIP, found.typeId(),
                    ComponentOrigin.EXPLICIT, found.placement(), found.grade().freshHealth(), found.operatingState(),
                    new ComponentRevision(1L), Optional.empty(), new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION,
                    found.grade());
            if (found.typeId().equals(TransporterTypes.PROJECTOR)) {
                // A projector table binds to a console, not to a core (plan section 5.7).
                continue;
            }
            (found.typeId().equals(TransporterTypes.CORE) ? cores : parts).add(record);
        }
        List<TransporterInstallations.Installation> installations = TransporterInstallations.bind(cores, parts);
        assertEquals(1, installations.size(), "one installation");
        TransporterInstallations.Installation installation = installations.get(0);
        assertEquals(parts.size(), installation.pads().size() + installation.emitters().size()
                + installation.buffers().size(), "every transporter part is bound to the core");
        return installation;
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("the Bastion's capital table (B13) is within reach of her console, "
            + "with three clear cells above")
    void bastionProjectorTable() {
        Blueprint bastion = BastionHull.blueprint();
        Blueprint.Placement table = bastion.blocks().get(BastionHull.HOLO_PROJECTOR);
        assertEquals(TransporterTypes.PROJECTOR_CAPITAL_BLOCK, table.type());
        BlockCell console = bastion.blocks().entrySet().stream()
                .filter(entry -> entry.getValue().type().equals(ScenarioHulls.TRANSPORTER_CONSOLE))
                .map(Map.Entry::getKey).findFirst().orElseThrow();
        ComponentRecord record = new ComponentRecord(new ComponentKey(99), SHIP, TransporterTypes.PROJECTOR,
                ComponentOrigin.EXPLICIT, new dev.voidcraft.model.component.ComponentPlacement(
                        BastionHull.HOLO_PROJECTOR, new dev.voidcraft.model.space.ModelVector(0, 0, 1)),
                dev.voidcraft.model.component.ComponentGrade.CAPITAL.freshHealth(),
                dev.voidcraft.model.component.ComponentOperatingState.OPERATIONAL, new ComponentRevision(1L),
                Optional.empty(), new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION,
                dev.voidcraft.model.component.ComponentGrade.CAPITAL);
        assertEquals(Map.of(console, record), dev.voidcraft.domain.transporter.ProjectorBinding.bind(List.of(console),
                List.of(record), cell -> !bastion.blocks().containsKey(cell)), "bound to the transporter console");
    }
}
