package dev.voidcraft.replication.systems;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.power.PowerDegradeReason;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0061: the Captain's systems display is built from committed state, bounded, and quantised. */
class ShipSystemsProjectorTest {

    private final ShipSystemsFixture fixture = new ShipSystemsFixture();
    private final ShipSystemsProjector projector = new ShipSystemsProjector();

    @Test
    @DisplayName("the crew status's lean path agrees with reducing the Captain's projection (ADR-0127 Amendment 3)")
    void crewStatusAgreesWithTheReduction() {
        ShipKey ship = fixture.admit(7);
        fixture.register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64);
        fixture.register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 0);
        fixture.register(ship, PowerTypes.CONSUMER, new BlockCell(2, 0, 0), 8);
        assertEquals(dev.voidcraft.contract.systems.CrewStatusProjection.of(
                        projector.project(fixture.sources(), ship, fixture.clock())),
                projector.crewStatus(fixture.sources(), ship));
    }

    @Test
    @DisplayName("systems come before conduits, and the type table names each type once in first-use order")
    void systemsBeforeConduits() {
        ShipKey ship = fixture.admit(1);
        fixture.register(ship, PowerTypes.CONDUIT, new BlockCell(1, 0, 0), 0);
        fixture.register(ship, PowerTypes.CONDUIT, new BlockCell(2, 0, 0), 0);
        fixture.register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64);
        fixture.register(ship, PowerTypes.CONSUMER, new BlockCell(3, 0, 0), 8);

        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());

        assertEquals(List.of("voidcraft:power/generator", "voidcraft:power/consumer", "voidcraft:power/conduit"),
                projection.types());
        assertEquals(List.of(new BlockCell(0, 0, 0), new BlockCell(3, 0, 0), new BlockCell(1, 0, 0),
                new BlockCell(2, 0, 0)), projection.components().stream().map(SystemsComponentRow::cell).toList());
        assertEquals(0, projection.omittedComponents());
    }

    @Test
    @DisplayName("health is the registry's, in display steps; a destroyed component reads zero")
    void healthIsTheRegistrys() {
        ShipKey ship = fixture.admit(2);
        ComponentRecord consumer = fixture.register(ship, PowerTypes.CONSUMER, new BlockCell(0, 0, 0), 8);
        assertEquals(1_000, row(projector.project(fixture.sources(), ship, fixture.clock()),
                consumer).healthPermille());

        fixture.hurt(consumer, 37, ComponentOperatingState.DEGRADED);
        SystemsComponentRow hurt = row(projector.project(fixture.sources(), ship, fixture.clock()), consumer);
        assertEquals(370, hurt.healthPermille());
        assertEquals(ComponentOperatingState.DEGRADED, hurt.state());

        fixture.hurt(consumer, 0, ComponentOperatingState.DESTROYED);
        SystemsComponentRow destroyed = row(projector.project(fixture.sources(), ship, fixture.clock()), consumer);
        assertEquals(0, destroyed.healthPermille());
        assertEquals(ComponentOperatingState.DESTROYED, destroyed.state());
    }

    @Test
    @DisplayName("a consumer's feed and the hull's budget are the committed allocation's; a generator carries no feed")
    void powerIsTheCommittedAllocation() {
        ShipKey ship = fixture.admit(3);
        ComponentRecord generator = fixture.register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64);
        ComponentRecord consumer = fixture.register(ship, PowerTypes.CONSUMER, new BlockCell(1, 0, 0), 8);
        fixture.solvePower(ship);

        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());
        assertTrue(row(projection, generator).power().isEmpty(), "a generator has no consumer share");
        var feed = row(projection, consumer).power().orElseThrow();
        assertEquals(8, feed.demandWatts());
        assertTrue(feed.fed());
        assertTrue(projection.power().available());
        assertEquals(1, projection.power().networks());
        assertEquals(64, projection.power().generationCapacityWatts());
        assertEquals(8, projection.power().demandWatts());
        assertEquals(8, projection.power().servedWatts());
    }

    @Test
    @DisplayName("an adjacent load's share is read by its component key, and a shed share keeps its reason")
    void attachedLoadIsReadByComponentKey() {
        ShipKey ship = fixture.admit(4);
        ComponentRecord mount = fixture.register(ship, PowerTypes.CONSUMER, new BlockCell(0, 0, 0), 8);
        PowerConsumerShare shed = new PowerConsumerShare(
                120_000, 33_000, PowerPriority.values()[0], PowerShedReason.values()[1]);
        fixture.allocationOverride = hull -> Optional.of(new PowerAllocationView(
                hull, 0L, PowerDegradeReason.values()[0], Map.of(), Map.of(), Map.of(mount.key(), shed), Map.of(),
                0));

        var feed = row(projector.project(fixture.sources(), ship, fixture.clock()), mount).power().orElseThrow();
        assertEquals(120_000, feed.demandWatts());
        assertEquals(280, feed.servedPermille(), "33 kW of 120 kW is 275 permille, to the nearest display step");
        assertEquals(PowerShedReason.values()[1], feed.shed());
        assertFalse(feed.fed());
    }

    @Test
    @DisplayName("a hull larger than the component ceiling reports the excess instead of growing the packet")
    void oversizedHullReportsOmissions() {
        ShipKey ship = fixture.admit(5);
        int total = ShipSystemsProjection.MAXIMUM_COMPONENTS + 9;
        for (int i = 0; i < total; i++) {
            fixture.register(ship, PowerTypes.CONDUIT, new BlockCell(i * 2, 0, 0), 0);
        }
        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());
        assertEquals(ShipSystemsProjection.MAXIMUM_COMPONENTS, projection.components().size());
        assertEquals(9, projection.omittedComponents());
    }

    @Test
    @DisplayName("shield faces and colour are the bank's own snapshot: charge against capacity, raised, collapsed")
    void shieldFacesAreTheBanks() {
        ShipKey ship = fixture.admit(6);
        assertTrue(projector.project(fixture.sources(), ship, fixture.clock()).shields().isEmpty(),
                "no bank, no faces");
        Map<ShieldRegion, ShieldRegionState> regions = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            regions.put(region, new ShieldRegionState(region, 400.0, region.ordinal() == 0 ? 130.0 : 400.0,
                    true, region.ordinal() == 1, 5.0, List.of()));
        }
        assertEquals(ShieldColour.DEFAULT, projector.project(fixture.sources(), ship, fixture.clock()).shieldColour());
        fixture.shields.install(
                new ShieldBankSnapshot(ship, 0L, ShieldFieldGeometry.standard(), regions, ShieldColour.GREEN));

        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());
        assertEquals(ShieldColour.GREEN, projection.shieldColour(), "the display draws the colour the crew set");
        List<SystemsShieldFace> faces = projection.shields();
        assertEquals(ShieldRegion.values().length, faces.size());
        assertEquals(320, faces.get(0).chargePermille(), "130 of 400 is 325 permille, to the nearest display step");
        assertEquals(400, faces.get(0).capacity());
        assertTrue(faces.get(1).collapsed());
        assertFalse(faces.get(1).holding());
        assertTrue(faces.get(2).holding());
    }

    @Test
    @DisplayName("hull damage is the most damaged of the damage state's entries, in cell order, with the total kept")
    void hullDamageIsTheMostDamaged() {
        ShipKey ship = fixture.admit(7);
        List<BlockCell> cells = new ArrayList<>();
        List<Integer> remaining = new ArrayList<>();
        int total = ShipSystemsProjection.MAXIMUM_DAMAGE + 4;
        for (int i = 0; i < total; i++) {
            cells.add(new BlockCell(i, 0, 0));
            // The four highest cells are the least damaged, so they are the four left out.
            remaining.add(i < ShipSystemsProjection.MAXIMUM_DAMAGE ? 10 + i % 50 : 99);
        }
        fixture.damage(ship, cells, remaining);

        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());
        assertEquals(total, projection.damagedBlocks());
        assertEquals(ShipSystemsProjection.MAXIMUM_DAMAGE, projection.damage().size());
        assertTrue(projection.damage().stream()
                .noneMatch(row -> row.cell().x() >= ShipSystemsProjection.MAXIMUM_DAMAGE));
        List<SystemsHullDamage> sorted = new ArrayList<>(projection.damage());
        sorted.sort(Comparator.comparingInt((SystemsHullDamage row) -> row.cell().x()));
        assertEquals(sorted, projection.damage(), "rows are in cell order so an unchanged hull compares equal");
        assertEquals(100, projection.damage().get(0).integrityPermille());
    }

    @Test
    @DisplayName("breach cells are the topology's durable ones, capped, with the excess counted")
    void breachesAreCapped() {
        ShipKey ship = fixture.admit(8);
        List<BlockCell> breaches = new ArrayList<>();
        for (int i = 0; i < ShipSystemsProjection.MAXIMUM_BREACHES + 6; i++) {
            breaches.add(new BlockCell(i, 3, 0));
        }
        fixture.breaches.put(ship, breaches);
        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());
        assertEquals(breaches.subList(0, ShipSystemsProjection.MAXIMUM_BREACHES), projection.breaches());
        assertEquals(6, projection.omittedBreaches());
    }

    @Test
    @DisplayName("a sealed room is reported with its air and the box its cells fill")
    void sealedRoomHasItsBox() {
        ShipKey ship = new ShipKey(9);
        fixture.sealedBox(ship, new BlockCell(0, 0, 0), 6, 5, 4);

        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());
        assertEquals(1, projection.compartments().size(), projection.compartments().toString());
        SystemsCompartmentRow room = projection.compartments().get(0);
        assertEquals(4 * 3 * 2, room.volumeCells());
        assertEquals(Optional.of(BlockRegion.between(new BlockCell(1, 1, 1), new BlockCell(4, 3, 2))), room.bounds());
        assertFalse(room.breached());
        assertEquals(1, projector.retainedMeasurements());
        projector.retain(java.util.Set.of());
        assertEquals(0, projector.retainedMeasurements(), "a hull no longer published keeps no measurement");
    }

    @Test
    @DisplayName("stored energy counts only stores still on a network: a destroyed battery's charge is not shown")
    void storedEnergyCountsOnlyLiveStores() {
        ShipKey ship = fixture.admit(10);
        fixture.register(ship, PowerTypes.GENERATOR, new BlockCell(0, 0, 0), 64);
        ComponentRecord kept = fixture.register(ship, PowerTypes.STORAGE, new BlockCell(1, 0, 0), 1_000);
        ComponentRecord lost = fixture.register(ship, PowerTypes.STORAGE, new BlockCell(0, 1, 0), 1_000);
        fixture.solvePower(ship);
        fixture.hurt(lost, 0, ComponentOperatingState.DESTROYED);
        fixture.solvePower(ship);
        PowerNodeId keptNode = PowerNodeId.ofComponent(kept.key());
        PowerNodeId lostNode = PowerNodeId.ofComponent(lost.key());
        assertTrue(fixture.power.published(ship).orElseThrow().isolated().containsKey(lostNode),
                "the destroyed store is cut off, as it is in a fight");
        PowerAllocationView solved = fixture.allocation.last(ship).orElseThrow();
        fixture.allocationOverride = hull -> Optional.of(new PowerAllocationView(
                hull, solved.topologyVersion(), solved.degrade(), solved.flows(), solved.consumers(), solved.attached(),
                Map.of(keptNode, 500, lostNode, 1_000), solved.isolatedDemand()));

        var power = projector.project(fixture.sources(), ship, fixture.clock()).power();
        assertEquals(1_000, power.storageCapacity());
        assertEquals(500, power.storedPermille(), "half of the one live store, not full");
    }

    @Test
    @DisplayName("a hit block since mined out or replaced is neither shown nor counted")
    void staleDamageIsNotShown() {
        ShipKey ship = fixture.admit(11);
        BlockCell standing = new BlockCell(0, 0, 0);
        BlockCell mined = new BlockCell(1, 0, 0);
        BlockCell replaced = new BlockCell(2, 0, 0);
        fixture.damage(ship, List.of(standing, mined, replaced), List.of(40, 40, 40));
        fixture.blocks.put(standing, ShipSystemsFixture.PLATING);
        fixture.blocks.put(mined, BlockTypeId.AIR);
        fixture.blocks.put(replaced, new BlockTypeId("minecraft", "stone"));

        ShipSystemsProjection projection = projector.project(fixture.sources(), ship, fixture.clock());
        assertEquals(List.of(standing), projection.damage().stream().map(SystemsHullDamage::cell).toList());
        assertEquals(1, projection.damagedBlocks(), "the damage state still holds three entries; one is real");
    }

    @Test
    @DisplayName("display steps: a positive part never reads as nothing, a partial one never as whole")
    void displaySteps() {
        assertEquals(0, ShipSystemsProjector.permille(0, 100, 20));
        assertEquals(20, ShipSystemsProjector.permille(0.001, 100, 20));
        assertEquals(980, ShipSystemsProjector.permille(99.99, 100, 20));
        assertEquals(1_000, ShipSystemsProjector.permille(100, 100, 20));
        assertEquals(500, ShipSystemsProjector.permille(50, 100, 20));
        assertEquals(0, ShipSystemsProjector.permille(5, 0, 20), "no whole is nothing, not a division by zero");
        assertEquals(0, ShipSystemsProjector.significant(0));
        assertEquals(999, ShipSystemsProjector.significant(999));
        assertEquals(12_300, ShipSystemsProjector.significant(12_345));
        assertEquals(1_000_000, ShipSystemsProjector.significant(999_999));
        assertEquals(Integer.MAX_VALUE, ShipSystemsProjector.significant(Long.MAX_VALUE / 4));
        assertEquals(500, ShipSystemsProjector.steps(120.0, 500, 1_000_000), "a trace of air is not a hard vacuum");
        assertEquals(0, ShipSystemsProjector.steps(0.0, 500, 1_000_000));
        assertEquals(2_000, ShipSystemsProjector.steps(9_999.0, 20, 2_000), "capped at the field's maximum");
    }

    private static SystemsComponentRow row(ShipSystemsProjection projection, ComponentRecord record) {
        return projection.components().stream()
                .filter(row -> row.cell().equals(record.placement().cell()))
                .findFirst()
                .orElseThrow();
    }
}
