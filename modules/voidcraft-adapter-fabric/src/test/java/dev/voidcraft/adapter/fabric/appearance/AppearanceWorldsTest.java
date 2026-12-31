package dev.voidcraft.adapter.fabric.appearance;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.appearance.AppearanceEdit;
import dev.voidcraft.contract.appearance.AppearanceRequest;
import dev.voidcraft.contract.appearance.AppearanceRequestCodec;
import dev.voidcraft.model.appearance.AppearanceFilter;
import dev.voidcraft.model.appearance.AppearanceOperation;
import dev.voidcraft.model.appearance.AppearanceSelection;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.PlacedBlock;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;

class AppearanceWorldsTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey OTHER = new DimensionKey("voidcraft", "space");

    @Test
    void aClickCannotFollowThePlayerToTheSameCellOfAnotherWorld() {
        UUID player = UUID.randomUUID();
        AppearanceWorlds worlds = new AppearanceWorlds();
        BlockCell cell = new BlockCell(0, 62, -12);
        long first = worlds.enter(player, OVERWORLD);
        var restore = new AppearanceRequest(AppearanceOperation.RESTORE, "",
                AppearanceSelection.single(cell), AppearanceFilter.ANY, 0);
        var click = worlds.capture(player, new AppearanceEdit(first, restore)).orElseThrow();
        assertEquals(PlacedBlock.host(OVERWORLD, cell), click.block());
        assertTrue(worlds.current(player, click));
        worlds.enter(player, OTHER);
        assertFalse(worlds.current(player, click));
        long last = worlds.enter(player, OVERWORLD);
        assertFalse(worlds.current(player, click));
        var edit = new AppearanceEdit(last, restore);
        var after = worlds.capture(player, edit).orElseThrow();
        worlds.leave(player);
        assertFalse(worlds.current(player, after));
        assertTrue(worlds.capture(player, edit).isEmpty());
    }

    @Test
    void anEditInFlightCannotBeAddressedToTheNewVisitOnReceipt() {
        var worlds = new AppearanceWorlds();
        var player = UUID.randomUUID();
        var selection = AppearanceSelection.single(new BlockCell(2, 60, 3));
        var request = new AppearanceRequest(AppearanceOperation.RESTORE, "", selection, AppearanceFilter.ANY, 0);
        long visit = worlds.enter(player, OVERWORLD);
        byte[] sent = new AppearanceEdit(visit, request).encode();
        assertEquals(request, AppearanceEdit.decode(sent).orElseThrow().request());
        assertTrue(AppearanceEdit.decode(new AppearanceRequestCodec().encode(request)).isEmpty());
        assertTrue(AppearanceEdit.decode(new byte[AppearanceEdit.MAX_BYTES + 1]).isEmpty());
        assertTrue(AppearanceEdit.decode(new byte[Long.BYTES]).isEmpty());
        assertTrue(worlds.capture(player, AppearanceEdit.decode(sent).orElseThrow()).isPresent());
        worlds.enter(player, OTHER);
        assertTrue(worlds.capture(player, AppearanceEdit.decode(sent).orElseThrow()).isEmpty());
        worlds.enter(player, OVERWORLD);
        assertTrue(worlds.capture(player, AppearanceEdit.decode(sent).orElseThrow()).isEmpty());
    }

    @Test
    void theHitIsCheckedBeforeEitherSingleBlockShortcut() throws IOException {
        String name = "dev/voidcraft/adapter/fabric/appearance/AppearanceRegistrations";
        var node = new ClassNode();
        try (var in = getClass().getClassLoader().getResourceAsStream(name + ".class")) {
            new ClassReader(Objects.requireNonNull(in)).accept(node, 0);
        }
        var use = node.methods.stream().filter(method -> method.name.equals("use")).findFirst().orElseThrow();
        var calls = new ArrayList<String>();
        for (var instruction : use.instructions) {
            if (instruction instanceof MethodInsnNode call) {
                calls.add(call.name);
            }
        }
        assertTrue(calls.contains("storage"), "resolve the level of the hit first");
        assertTrue(calls.indexOf("storage") < calls.indexOf("displayClientMessage"));
        for (String action : List.of("isShiftKeyDown", "getOffhandItem", "openFor")) {
            assertTrue(calls.indexOf("displayClientMessage") < calls.indexOf(action), action);
        }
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
