package dev.voidcraft.adapter.fabric.appearance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.appearance.AppearanceRequest;
import dev.voidcraft.contract.appearance.AppearanceRequestCodec;
import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.PlacedBlock;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AppearanceWorldsTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey OTHER = new DimensionKey("voidcraft", "space");

    @Test
    void aClickCannotFollowThePlayerToTheSameCellOfAnotherWorld() {
        UUID player = UUID.randomUUID();
        AppearanceWorlds worlds = new AppearanceWorlds();
        BlockCell cell = new BlockCell(0, 62, -12);
        worlds.enter(player, OVERWORLD);
        var click = worlds.capture(player, cell).orElseThrow();
        assertEquals(PlacedBlock.host(OVERWORLD, cell), click.block());
        assertTrue(worlds.current(player, click));
        worlds.enter(player, OTHER);
        assertFalse(worlds.current(player, click));
        worlds.enter(player, OVERWORLD);
        assertFalse(worlds.current(player, click));
        var after = worlds.capture(player, cell).orElseThrow();
        worlds.leave(player);
        assertFalse(worlds.current(player, after));
        assertTrue(worlds.capture(player, cell).isEmpty());
    }

    @Test
    void anEditInFlightCannotBeAddressedToTheNewVisitOnReceipt() {
        var worlds = new AppearanceWorlds();
        var player = UUID.randomUUID();
        var codec = new AppearanceRequestCodec();
        var selection = AppearanceSelection.single(new BlockCell(2, 60, 3));
        var request = new AppearanceRequest(AppearanceOperation.RESTORE, "", selection, AppearanceFilter.ANY, 0);
        worlds.enter(player, OVERWORLD);
        byte[] sent = codec.encode(request);
        assertTrue(worlds.capture(player, codec.decode(sent).orElseThrow().selection().anchor()).isPresent());
        worlds.enter(player, OTHER);
        assertTrue(worlds.capture(player, codec.decode(sent).orElseThrow().selection().anchor()).isEmpty());
        worlds.enter(player, OVERWORLD);
        assertTrue(worlds.capture(player, codec.decode(sent).orElseThrow().selection().anchor()).isEmpty());
    }

    @Test
    void anUnaddressedHullSelectionCannotTouchTheHostEvenAcrossTheBoundary() {
        int origin = ShipBand.ORIGIN_XZ;
        BlockCell aboard = new BlockCell(origin, ShipBand.MIN_Y, origin);
        BlockCell below = new BlockCell(origin, ShipBand.MIN_Y - 1, origin);
        assertTrue(AppearanceWorlds.supports(AppearanceSelection.single(below)));
        assertFalse(AppearanceWorlds.supports(AppearanceSelection.single(aboard)));
        assertFalse(AppearanceWorlds.supports(AppearanceSelection.corners(below, aboard)));
    }
}
