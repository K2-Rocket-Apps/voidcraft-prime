package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.appearance.AppearanceStates;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;

/**
 * Every block the panel offers as an appearance: each registered block that has its own item and is drawn as a
 * baked model, whichever mod registered it, grouped and filtered for the panel's tabs and search.
 */
final class AppearanceCatalog {

    /** The panel's tabs. */
    enum Tab {
        ALL, VOIDCRAFT, MINECRAFT, MODS, CARRIED
    }

    private static List<Block> all;

    private AppearanceCatalog() {
    }

    /** @return every block that can be worn, Voidcraft's first, then vanilla's, then other mods', each by id */
    static List<Block> all() {
        if (all == null) {
            List<Block> blocks = new ArrayList<>();
            for (Block block : BuiltInRegistries.BLOCK) {
                if (block.asItem() instanceof BlockItem item && item.getBlock() == block
                        && AppearanceStates.canWear(block.defaultBlockState())) {
                    blocks.add(block);
                }
            }
            blocks.sort(Comparator.comparingInt(AppearanceCatalog::group)
                    .thenComparing(block -> BuiltInRegistries.BLOCK.getKey(block).toString()));
            all = List.copyOf(blocks);
        }
        return all;
    }

    private static int group(Block block) {
        String namespace = BuiltInRegistries.BLOCK.getKey(block).getNamespace();
        return switch (namespace) {
            case "voidcraft" -> 0;
            case "minecraft" -> 1;
            default -> 2;
        };
    }

    /**
     * @param tab the tab
     * @param query what the player typed, matched against the block's name and id
     * @param inventory the player's inventory, for the carried tab
     * @return the blocks to show
     */
    static List<Block> filtered(Tab tab, String query, Inventory inventory) {
        String needle = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        List<Block> source = tab == Tab.CARRIED ? carried(inventory) : all();
        List<Block> result = new ArrayList<>();
        for (Block block : source) {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(block);
            boolean inTab = switch (tab) {
                case ALL, CARRIED -> true;
                case VOIDCRAFT -> "voidcraft".equals(id.getNamespace());
                case MINECRAFT -> "minecraft".equals(id.getNamespace());
                case MODS -> !"voidcraft".equals(id.getNamespace()) && !"minecraft".equals(id.getNamespace());
            };
            if (inTab && (needle.isEmpty() || id.toString().contains(needle)
                    || block.getName().getString().toLowerCase(Locale.ROOT).contains(needle))) {
                result.add(block);
            }
        }
        return result;
    }

    private static List<Block> carried(Inventory inventory) {
        Set<Block> blocks = new LinkedHashSet<>();
        if (inventory != null) {
            for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
                ItemStack stack = inventory.getItem(slot);
                if (stack.getItem() instanceof BlockItem item
                        && AppearanceStates.canWear(item.getBlock().defaultBlockState())) {
                    blocks.add(item.getBlock());
                }
            }
        }
        return new ArrayList<>(blocks);
    }
}
