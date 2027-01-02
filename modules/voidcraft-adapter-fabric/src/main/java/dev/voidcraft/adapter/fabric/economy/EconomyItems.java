package dev.voidcraft.adapter.fabric.economy;

import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.economy.EconomyDesk;
import dev.voidcraft.model.economy.ItemBlob;
import java.util.List;
import java.util.Optional;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.nbt.TagParser;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/** Item stacks to and from the economy's value types. */
public final class EconomyItems {

    /** The most NBT a listed stack may carry, in characters. */
    public static final int MAX_NBT = 32_768;

    private EconomyItems() {
    }

    /** @return the stack's item id */
    public static String id(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    /** @return the stack as an offer to the server, its wear read from its damage */
    public static EconomyDesk.Offered offered(ItemStack stack) {
        int wear = 1000;
        if (stack.isDamageableItem() && stack.getMaxDamage() > 0) {
            wear = (int) ((long) (stack.getMaxDamage() - stack.getDamageValue()) * 1000 / stack.getMaxDamage());
        }
        return new EconomyDesk.Offered(id(stack), stack.getCount(), wear);
    }

    /**
     * A stack the server will not buy even though its item sells: a shulker box or other container that still holds
     * items (the contents would vanish), since only the box is priced.
     *
     * @return why not, if so
     */
    public static Optional<String> refusedForSale(ItemStack stack) {
        CompoundTag held = BlockItem.getBlockEntityData(stack);
        if (held != null && held.contains("Items", Tag.TAG_LIST) && !held.getList("Items", Tag.TAG_COMPOUND)
                .isEmpty()) {
            return Optional.of("empty it first: the server buys the container, not what is inside");
        }
        if (stack.hasTag() && stack.getTag().contains("Items", Tag.TAG_LIST)) {
            return Optional.of("empty it first");
        }
        return Optional.empty();
    }

    /** @return the stack as the auction house stores it */
    public static ItemBlob blob(ItemStack stack) {
        String nbt = stack.hasTag() ? stack.getTag().toString() : "";
        return new ItemBlob(id(stack), stack.getCount(), nbt);
    }

    /** @return the stored stack rebuilt exactly */
    public static ItemStack stack(ItemBlob blob) {
        Item item = BuiltInRegistries.ITEM.get(new ResourceLocation(blob.itemId()));
        ItemStack stack = new ItemStack(item, blob.count());
        if (!blob.nbt().isEmpty()) {
            try {
                stack.setTag(TagParser.parseTag(blob.nbt()));
            } catch (CommandSyntaxException bad) {
                throw new IllegalStateException("a stored stack's NBT no longer parses: " + blob.itemId(), bad);
            }
        }
        return stack;
    }

    /** @return a copy of the stack with these lines added to its tooltip, for a display slot */
    public static ItemStack withLore(ItemStack stack, List<Component> lines) {
        ItemStack copy = stack.copy();
        CompoundTag display = copy.getOrCreateTagElement("display");
        ListTag lore = display.contains("Lore", Tag.TAG_LIST) ? display.getList("Lore", Tag.TAG_STRING) : new ListTag();
        for (Component line : lines) {
            lore.add(StringTag.valueOf(Component.Serializer.toJson(line)));
        }
        display.put("Lore", lore);
        return copy;
    }

    /** @return a named display item */
    public static ItemStack named(Item item, Component name, List<Component> lines) {
        ItemStack stack = new ItemStack(item);
        stack.setHoverName(name);
        return withLore(stack, lines);
    }
}
