package dev.voidcraft.domain.repair;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.ComponentStrike;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairStatus;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #780 / design spec section 9 through the real {@link RepairSystem}: the task's cost is its grade's cost. */
class GradeCorrectRepairCostTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(7L), new ShipEpoch(3L));
    private static final ActorKey CREW = new ActorKey(11L);
    private static final BlockTypeId PLATING = new BlockTypeId("voidcraft", "hull_plating");
    private static final BlockTypeId CAPITAL_ARMOR = new BlockTypeId("voidcraft", "capital_armor");
    private static final BlockTypeId PARTS = new BlockTypeId("voidcraft", "component_parts");
    private static final BlockTypeId CONDUIT = new BlockTypeId("voidcraft", "power_conduit");

    @Test
    @DisplayName("destroyed capital armour is owed capital armour: plating alone is refused, capital armour is spent")
    void capitalArmourCostsCapitalArmour() {
        Stock stock = new Stock();
        Fixture fixture = new Fixture(stock);
        BlockCell cell = new BlockCell(3, 0, 0);
        fixture.repairs.onDamageCommitted(plan(CAPITAL_ARMOR, cell, List.of()), new TickStamp(1L));
        RepairTask task = fixture.repairs.tasks(SHIP).get(0);
        assertEquals(List.of(new RepairMaterial(CAPITAL_ARMOR, 1)), task.recipe().materials());
        assertEquals(ComponentGrade.CAPITAL, task.recipe().grade());
        assertEquals(CAPITAL_ARMOR, task.replacement());

        stock.add(PLATING, 64);
        RepairActionKey first = new RepairActionKey(CREW, 1L);
        assertEquals(RepairFaultCode.MATERIAL_MISSING, fixture.repairs.start(
                new RepairRequest(first, task.id(), task.target()), new TickStamp(2L)).fault().orElseThrow());
        assertEquals(64, stock.count(PLATING), "a refused start moves nothing");

        stock.add(CAPITAL_ARMOR, 1);
        RepairActionKey second = new RepairActionKey(CREW, 2L);
        assertEquals(RepairStatus.STARTED, fixture.repairs.start(
                new RepairRequest(second, task.id(), task.target()), new TickStamp(3L)).status());
        assertEquals(0, stock.count(CAPITAL_ARMOR));
        assertEquals(64, stock.count(PLATING), "capital armour is never silently substituted with plating");
    }

    @Test
    @DisplayName("a destroyed CAPITAL component block costs 4 parts + 2 conduit, escrowed and refunded together")
    void capitalComponentBlockEscrowsEveryMaterial() {
        Stock stock = new Stock();
        Fixture fixture = new Fixture(stock);
        BlockCell cell = new BlockCell(5, 1, 0);
        ComponentRecord reactor = fixture.capitalStorage(cell);
        BlockTypeId block = new BlockTypeId("voidcraft", "power_storage_capital");
        fixture.repairs.onDamageCommitted(plan(block, cell, List.of(new ComponentStrike(reactor.key(), cell,
                reactor.health(), new ComponentHealth(0, reactor.health().maximum())))), new TickStamp(1L));
        RepairTask task = fixture.repairs.tasks(SHIP).stream()
                .filter(each -> each.kind() == RepairKind.HULL_SEAL).findFirst().orElseThrow();
        assertEquals(List.of(new RepairMaterial(PARTS, 4), new RepairMaterial(CONDUIT, 2)),
                task.recipe().materials());
        assertEquals(ComponentGrade.CAPITAL, task.recipe().grade());

        stock.add(PARTS, 4);
        stock.add(CONDUIT, 1);
        RepairActionKey short1 = new RepairActionKey(CREW, 1L);
        assertEquals(RepairFaultCode.MATERIAL_MISSING, fixture.repairs.start(
                new RepairRequest(short1, task.id(), task.target()), new TickStamp(2L)).fault().orElseThrow());
        assertEquals(4, stock.count(PARTS), "a partial stock is never half-spent");

        stock.add(CONDUIT, 1);
        RepairActionKey ok = new RepairActionKey(CREW, 2L);
        assertEquals(RepairStatus.STARTED, fixture.repairs.start(
                new RepairRequest(ok, task.id(), task.target()), new TickStamp(3L)).status());
        assertEquals(0, stock.count(PARTS));
        assertEquals(0, stock.count(CONDUIT));
        fixture.repairs.interruptActor(CREW, RepairFaultCode.ACTOR_UNAUTHORIZED);
        assertEquals(4, stock.count(PARTS), "interruption refunds every material once");
        assertEquals(2, stock.count(CONDUIT));
    }

    @Test
    @DisplayName("a port that only understands one material refuses a multi-material escrow instead of half-taking it")
    void singleMaterialPortRefusesMultiMaterial() {
        RepairInventoryPort single = new RepairInventoryPort() {
            @Override
            public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool,
                    RepairMaterial material) {
                return Optional.of(new RepairReservation(action));
            }

            @Override
            public void consume(RepairReservation reservation) {
            }

            @Override
            public void refund(RepairReservation reservation) {
            }
        };
        RepairActionKey action = new RepairActionKey(CREW, 1L);
        assertTrue(single.reserve(action, dev.voidcraft.model.repair.RepairTools.HULL_SEALER,
                List.of(new RepairMaterial(PARTS, 1), new RepairMaterial(CONDUIT, 1))).isEmpty());
        assertTrue(single.reserve(action, dev.voidcraft.model.repair.RepairTools.HULL_SEALER,
                List.of(new RepairMaterial(PARTS, 1))).isPresent());
    }

    @Test
    @DisplayName("every bridge console role is console work costing console parts")
    void everyConsoleIsConsoleWork() {
        for (String console : List.of("captain_console", "science_console", "damage_control_console",
                "operations_console", "defense_console", "transporter_console", "automation_console",
                "computer_station", "viewscreen_console")) {
            Fixture fixture = new Fixture(new Stock());
            fixture.repairs.onDamageCommitted(plan(new BlockTypeId("voidcraft", console), new BlockCell(1, 2, 3),
                    List.of()), new TickStamp(1L));
            RepairTask task = fixture.repairs.tasks(SHIP).get(0);
            assertEquals(RepairKind.CONSOLE, task.kind(), console);
            assertEquals(new BlockTypeId("voidcraft", "console_parts"), task.recipe().material().type(), console);
        }
    }

    /** A stock-tracking inventory that escrows every material of one action atomically. */
    static final class Stock implements RepairInventoryPort {
        private final Map<BlockTypeId, Integer> stock = new HashMap<>();
        private final Map<RepairActionKey, List<RepairMaterial>> held = new LinkedHashMap<>();

        void add(BlockTypeId type, int count) {
            stock.merge(type, count, Integer::sum);
        }

        int count(BlockTypeId type) {
            return stock.getOrDefault(type, 0);
        }

        @Override
        public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool,
                RepairMaterial material) {
            return reserve(action, tool, List.of(material));
        }

        @Override
        public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool,
                List<RepairMaterial> materials) {
            if (held.containsKey(action)) {
                return Optional.of(new RepairReservation(action));
            }
            for (RepairMaterial each : materials) {
                if (count(each.type()) < each.count()) {
                    return Optional.empty();
                }
            }
            materials.forEach(each -> stock.merge(each.type(), -each.count(), Integer::sum));
            held.put(action, List.copyOf(materials));
            return Optional.of(new RepairReservation(action));
        }

        @Override
        public void consume(RepairReservation reservation) {
            held.remove(reservation.action());
        }

        @Override
        public void refund(RepairReservation reservation) {
            List<RepairMaterial> back = held.remove(reservation.action());
            if (back != null) {
                back.forEach(each -> add(each.type(), each.count()));
            }
        }
    }

    private static final class Fixture {
        final ComponentRegistry registry;
        final RepairSystem repairs;

        Fixture(Stock stock) {
            ComponentTypeCatalog types = new ComponentTypeCatalog();
            PowerTypes.registerInto(types);
            registry = new ComponentRegistry(types);
            java.util.concurrent.atomic.AtomicLong plans = new java.util.concurrent.atomic.AtomicLong(1L);
            repairs = new RepairSystem(RepairTuning.defaults(), new RepairFixtures.TestBlocks(SHIP), registry,
                    new RepairFixtures.MutableAccess(), stock, Optional.empty(), Optional.empty(), Optional.empty(),
                    plans::getAndIncrement);
        }

        ComponentRecord capitalStorage(BlockCell cell) {
            return registry.registerGraded(SHIP.ship(), PowerTypes.STORAGE, ComponentGrade.CAPITAL,
                    new ComponentPlacement(cell, new ModelVector(0, 1, 0)), ComponentGrade.CAPITAL.freshHealth(),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new dev.voidcraft.domain.power.PowerLinkExtension(PowerTypes.STORAGE,
                            dev.voidcraft.domain.power.PowerDiscoveryRules.DEFAULT_STORAGE_CAPACITY,
                            dev.voidcraft.domain.power.PowerDiscoveryRules.DEFAULT_LINK_CAPACITY, true)),
                    ComponentCause.FIXTURE,
                    new TickStamp(1L)).orElseThrow();
        }
    }

    private static DamagePlan plan(BlockTypeId type, BlockCell cell, List<ComponentStrike> strikes) {
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                SHIP,
                7L,
                7L,
                DamageKind.RAY,
                "weapon:impact:7",
                List.of(),
                strikes,
                List.of(new BlockIntegrityChange(cell, type, 8, 8, 0)),
                List.of(),
                EnergyAccount.afterShield(1, 0, 0),
                new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                List.of(),
                List.of(),
                false);
    }
}
