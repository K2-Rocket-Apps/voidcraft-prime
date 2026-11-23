package dev.voidcraft.adapter.fabric.drone;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.model.repair.RepairMaterial;
import java.util.List;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FabricShipCargoTest {

    @BeforeAll
    static void registries() {
        VanillaRegistries.bootstrap();
    }

    @Test
    void firstSpawnPackingHonoursItemStackLimitsAndRejectsTheEntireOversizedManifest() {
        var boxes = List.of(new SimpleContainer(2), new SimpleContainer(2));
        var pearls = new dev.voidcraft.model.repair.RepairMaterial(
                new dev.voidcraft.model.block.BlockTypeId("minecraft", "ender_pearl"), 33);
        var pick = new dev.voidcraft.model.repair.RepairMaterial(
                new dev.voidcraft.model.block.BlockTypeId("minecraft", "iron_pickaxe"), 1);
        var plan = FabricShipCargo.packStarterManifest(boxes, List.of(pearls, pick));
        assertEquals(16, plan.get(0).getItem(0).getCount());
        assertEquals(16, plan.get(0).getItem(1).getCount());
        assertEquals(1, plan.get(1).getItem(0).getCount());
        assertEquals(Items.IRON_PICKAXE, plan.get(1).getItem(1).getItem());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> FabricShipCargo.packStarterManifest(boxes, List.of(pearls, pick, pick)));
        org.junit.jupiter.api.Assertions.assertTrue(boxes.stream().allMatch(Container::isEmpty));
    }

    @Test
    @DisplayName("withdrawal takes exactly what is asked across containers and never a named or tagged stack")
    void withdraw() {
        SimpleContainer first = new SimpleContainer(3);
        first.setItem(0, new ItemStack(Items.IRON_INGOT, 5));
        ItemStack named = new ItemStack(Items.IRON_INGOT, 64);
        named.setHoverName(net.minecraft.network.chat.Component.literal("keepsake"));
        first.setItem(1, named);
        SimpleContainer second = new SimpleContainer(2);
        second.setItem(0, new ItemStack(Items.IRON_INGOT, 20));
        List<Container> hold = List.of(first, second);

        var iron = new dev.voidcraft.model.block.BlockTypeId("minecraft", "iron_ingot");
        assertEquals(List.of(new RepairMaterial(iron, 5)), FabricShipCargo.observe(hold, 2));
        assertEquals(List.of(new RepairMaterial(iron, 25)), FabricShipCargo.observe(hold, 4));
        assertEquals(16, FabricShipCargo.take(hold, Items.IRON_INGOT, 16));
        assertEquals(0, first.getItem(0).getCount());
        assertEquals(64, first.getItem(1).getCount(), "a tagged stack is somebody's, not cargo");
        assertEquals(9, second.getItem(0).getCount());
        assertEquals(9, FabricShipCargo.take(hold, Items.IRON_INGOT, 100));
        assertEquals(0, FabricShipCargo.take(hold, Items.IRON_INGOT, 1));
    }

    @Test
    @DisplayName("a deposit merges into matching stacks first-fit and reports what did not fit")
    void deposit() {
        SimpleContainer box = new SimpleContainer(2);
        box.setItem(0, new ItemStack(Items.IRON_INGOT, 60));
        box.setItem(1, new ItemStack(Items.DIRT, 1));
        assertEquals(6, FabricShipCargo.put(box, Items.IRON_INGOT, 10), "only four more fit");
        assertEquals(64, box.getItem(0).getCount());
    }
}
