package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.vessel.AssembledPlate;
import dev.voidcraft.domain.vessel.Labelled;
import dev.voidcraft.domain.vessel.ShipConstructionException;
import dev.voidcraft.domain.vessel.SiteReport;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The contract of ADR-0111 D4's port, stated once so the live adapter can be held to the same assertions. */
class ShipConstructionPortContractTest {

    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final BlockCell CENTRE = new BlockCell(150_000, 128, 400);
    private static final BlockRegion HULL = BlockRegion.between(new BlockCell(149_990, 120, 390),
            new BlockCell(150_010, 140, 410));
    private static final BlockRegion PLATE = BlockRegion.between(new BlockCell(149_997, 128, 397),
            new BlockCell(150_003, 128, 403));

    private FakeShipWorld world;
    private FakeVesselYard yard;

    @BeforeEach
    void setUp() {
        world = new FakeShipWorld();
        yard = new FakeVesselYard(world);
    }

    @Test
    @DisplayName("assemble makes one ship, undiscovered until the next reconcile, and says where its plate is")
    void assembleMakesOneUndiscoveredShip() throws Exception {
        AssembledPlate plate = yard.assemble(SPACE, CENTRE, "vessel-skiff-r1-aaaaaaaa");
        assertEquals(CENTRE, plate.plateCentre());
        assertEquals(1, yard.shipCount(), "at most one ship per call");
        assertEquals(Optional.empty(), yard.shipOf(plate), "nobody has discovered it yet");
        assertEquals(new Labelled(java.util.List.of(), 1), yard.shipsLabelled("vessel-skiff-r1-aaaaaaaa"));
        yard.reconcile();
        Optional<ShipKey> key = yard.shipOf(plate);
        assertTrue(key.isPresent());
        assertEquals(new Labelled(java.util.List.of(key.orElseThrow()), 0),
                yard.shipsLabelled("vessel-skiff-r1-aaaaaaaa"));
        assertEquals(CENTRE.x() + 0.5, world.frameOf(key.orElseThrow()).toWorld(
                world.frameOf(key.orElseThrow()).modelAnchor()).x(), 1e-9);
    }

    @Test
    @DisplayName("a label is found by the exact label and nothing else: not a prefix, not another case")
    void exactLabelOnly() throws Exception {
        yard.assemble(SPACE, CENTRE, "vessel-skiff-r1-aaaaaaaa");
        yard.reconcile();
        assertTrue(yard.shipsLabelled("vessel-skiff-r1").none(), "a prefix finds nothing");
        assertTrue(yard.shipsLabelled("vessel-skiff-r1-aaaaaaaaa").none(), "a longer label finds nothing");
        assertTrue(yard.shipsLabelled("VESSEL-SKIFF-R1-AAAAAAAA").none(), "a case change finds nothing");
        assertEquals(1, yard.shipsLabelled("vessel-skiff-r1-aaaaaaaa").ships().size());
    }

    @Test
    @DisplayName("a label that is not a slug is refused, as the engine's would be, and builds nothing")
    void labelMustBeASlug() {
        assertThrows(ShipConstructionException.class, () -> yard.assemble(SPACE, CENTRE, "Vessel Skiff"));
        assertThrows(ShipConstructionException.class, () -> yard.assemble(SPACE, CENTRE, ""));
        assertEquals(0, yard.shipCount());
    }

    @Test
    @DisplayName("a refusal told in advance, or a block in the plate's footprint, refuses and leaves no ship")
    void refusals() {
        yard.refuseNext("the engine said no");
        ShipConstructionException told = assertThrows(ShipConstructionException.class,
                () -> yard.assemble(SPACE, CENTRE, "vessel-a-r1-aaaaaaaa"));
        assertEquals("the engine said no", told.getMessage());
        yard.placeWorldBlock(SPACE, new BlockCell(150_002, 128, 399));
        assertThrows(ShipConstructionException.class, () -> yard.assemble(SPACE, CENTRE, "vessel-a-r1-aaaaaaaa"));
        assertEquals(0, yard.shipCount());
        assertEquals(2, yard.assembleCalls());
    }

    @Test
    @DisplayName("the site check reports the first thing wrong: unloaded, a block, a parked ship, a player; else clear")
    void inspectSite() {
        assertEquals(SiteReport.Kind.CLEAR, yard.inspectSite(SPACE, HULL, PLATE).kind());

        yard.markUnloaded(SPACE,
                BlockRegion.between(new BlockCell(150_005, 120, 395), new BlockCell(150_020, 140, 400)));
        yard.placeWorldBlock(SPACE, new BlockCell(150_001, 130, 401));
        assertEquals(SiteReport.Kind.NOT_RESIDENT, yard.inspectSite(SPACE, HULL, PLATE).kind(),
                "unloaded outranks a block");
        yard.markLoaded();
        assertEquals(SiteReport.Kind.BLOCKS_IN_VOLUME, yard.inspectSite(SPACE, HULL, PLATE).kind());

        FakeVesselYard second = new FakeVesselYard(new FakeShipWorld());
        second.parkShip(SPACE,
                BlockRegion.between(new BlockCell(150_005, 125, 405), new BlockCell(150_030, 135, 420)));
        second.placePlayer(SPACE, new BlockCell(150_000, 130, 400));
        assertEquals(SiteReport.Kind.SHIP_IN_VOLUME, second.inspectSite(SPACE, HULL, PLATE).kind(),
                "a ship outranks a player");
        FakeVesselYard third = new FakeVesselYard(new FakeShipWorld());
        third.placePlayer(SPACE, new BlockCell(150_000, 130, 400));
        assertEquals(SiteReport.Kind.ENTITY_IN_VOLUME, third.inspectSite(SPACE, HULL, PLATE).kind());
        third.removePlayers();
        assertEquals(SiteReport.Kind.CLEAR, third.inspectSite(SPACE, HULL, PLATE).kind());
        assertEquals(SiteReport.Kind.CLEAR,
                yard.inspectSite(new DimensionKey("minecraft", "overworld"), HULL, PLATE).kind(),
                "what stands in one dimension is not in another");
    }

    @Test
    @DisplayName("an assembled plate is itself a ship in the way of the next site check")
    void anAssembledPlateIsInTheWay() throws Exception {
        yard.assemble(SPACE, CENTRE, "vessel-a-r1-aaaaaaaa");
        assertEquals(SiteReport.Kind.SHIP_IN_VOLUME, yard.inspectSite(SPACE, HULL, PLATE).kind());
    }

    @Test
    @DisplayName("crewAboard follows the world's actors, and delete is true for a ship that is not there")
    void crewAndDelete() throws Exception {
        AssembledPlate plate = yard.assemble(SPACE, CENTRE, "vessel-a-r1-aaaaaaaa");
        yard.reconcile();
        ShipKey ship = yard.shipOf(plate).orElseThrow();
        assertFalse(yard.crewAboard(ship));
        world.placeActor(ship, new ActorKey(1), new BlockCell(0, 0, 0));
        assertTrue(yard.crewAboard(ship));
        world.removeActor(ship, new ActorKey(1));
        assertTrue(yard.delete(ship));
        assertTrue(yard.shipsLabelled("vessel-a-r1-aaaaaaaa").none());
        assertTrue(yard.delete(ship), "already gone is gone");
    }

    @Test
    @DisplayName("a hard stop: ships made since the last save vanish, unless the engine kept them; keys may be minted "
            + "again")
    void crashModel() throws Exception {
        AssembledPlate a = yard.assemble(SPACE, CENTRE, "vessel-a-r1-aaaaaaaa");
        yard.reconcile();
        ShipKey aKey = yard.shipOf(a).orElseThrow();
        yard.save();
        AssembledPlate b = yard.assemble(SPACE, new BlockCell(150_100, 128, 400), "vessel-b-r1-bbbbbbbb");
        yard.reconcile();
        ShipKey bKey = yard.shipOf(b).orElseThrow();

        yard.crash(true, true);
        ShipKey aAfter = yard.shipsLabelled("vessel-a-r1-aaaaaaaa").ships().get(0);
        ShipKey bAfter = yard.shipsLabelled("vessel-b-r1-bbbbbbbb").ships().get(0);
        assertNotEquals(aKey, aAfter, "every key is minted again");
        assertNotEquals(bKey, bAfter);
        assertEquals(2, yard.shipCount());

        yard.save();
        yard.assemble(SPACE, new BlockCell(150_200, 128, 400), "vessel-c-r1-cccccccc");
        yard.reconcile();
        yard.crash(false, false);
        assertEquals(aAfter, yard.shipsLabelled("vessel-a-r1-aaaaaaaa").ships().get(0), "saved ships keep their key");
        assertTrue(yard.shipsLabelled("vessel-c-r1-cccccccc").none(), "an unsaved ship is gone");
    }

    @Test
    @DisplayName("a ship made and not yet discovered survives a hard stop that keeps it, and is still undiscovered")
    void undiscoveredSurvivesACrash() throws Exception {
        yard.assemble(SPACE, CENTRE, "vessel-a-r1-aaaaaaaa");
        yard.crash(true, true);
        assertEquals(new Labelled(java.util.List.of(), 1), yard.shipsLabelled("vessel-a-r1-aaaaaaaa"));
        yard.crash(false, false);
        assertTrue(yard.shipsLabelled("vessel-a-r1-aaaaaaaa").none(), "unsaved and not kept");
    }

    @Test
    @DisplayName("a relabelled ship is no longer found by its old label, and an impostor makes the label ambiguous")
    void relabelAndImpostor() throws Exception {
        AssembledPlate plate = yard.assemble(SPACE, CENTRE, "vessel-a-r1-aaaaaaaa");
        yard.reconcile();
        ShipKey ship = yard.shipOf(plate).orElseThrow();
        yard.relabel(ship, "my-own-ship");
        assertTrue(yard.shipsLabelled("vessel-a-r1-aaaaaaaa").none());
        assertEquals(Optional.of("my-own-ship"), yard.labelOf(ship));
        yard.relabel(ship, "vessel-a-r1-aaaaaaaa");
        yard.impostor(SPACE, new BlockCell(150_500, 128, 400), "vessel-a-r1-aaaaaaaa");
        assertEquals(2, yard.shipsLabelled("vessel-a-r1-aaaaaaaa").ships().size());
    }
}
