package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.adapter.fabric.audio.CombatSounds;
import dev.voidcraft.model.audio.CombatCue;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

/**
 * The personal scrambler (plan section 5.11, decision D-22): a belt-clip disc with a crystalline core. Used, it turns
 * on or off; while on and held in the off-hand it draws its cell (10 minutes in all) and crackles faintly, and any
 * pattern lock on its holder by an installation of another side is weakened to 0.4 of its quality, which keeps it below
 * a stable lock (ADR-0155). It makes its holder easier to find, not harder: a deep scan tracks them even under a
 * polarized hull section. The server reads it from the holder's off-hand ({@link #active}); the client only draws its
 * glint.
 */
public final class ScramblerItem extends Item {

    /** Its cell, ticks of use: 10 minutes. */
    public static final int CELL_TICKS = 12_000;
    /** How often it crackles while on, ticks. */
    public static final int CRACKLE_TICKS = 40;
    /** The tag holding whether it is on. */
    public static final String TAG = "VoidcraftScrambler";

    /** @param properties the item's properties; its durability is set to the cell here */
    public ScramblerItem(Properties properties) {
        super(properties.stacksTo(1).durability(CELL_TICKS));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!level.isClientSide()) {
            boolean on = !on(stack) && charged(stack);
            stack.getOrCreateTagElement(TAG).putBoolean("on", on);
            player.displayClientMessage(Component.translatable(on ? "voidcraft.transporter.scrambler.on"
                    : charged(stack) ? "voidcraft.transporter.scrambler.off"
                            : "voidcraft.transporter.scrambler.depleted"), true);
            if (on) {
                level.playSound(null, player.getX(), player.getY(), player.getZ(),
                        CombatSounds.event(CombatCue.TRANSPORTER_INTERFERENCE), SoundSource.PLAYERS, 0.5f, 1.2f);
            }
            player.getCooldowns().addCooldown(this, 10);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
    }

    @Override
    public void inventoryTick(ItemStack stack, Level level, Entity entity, int slot, boolean selected) {
        if (level.isClientSide() || !on(stack) || !(entity instanceof Player player)
                || player.getOffhandItem() != stack) {
            return;
        }
        if (!charged(stack)) {
            stack.getOrCreateTagElement(TAG).putBoolean("on", false);
            return;
        }
        stack.setDamageValue(stack.getDamageValue() + 1);
        if (level.getGameTime() % CRACKLE_TICKS == 0) {
            level.playSound(null, player.getX(), player.getY(), player.getZ(),
                    CombatSounds.event(CombatCue.TRANSPORTER_INTERFERENCE), SoundSource.PLAYERS, 0.25f, 1.0f);
        }
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return on(stack) && charged(stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        int percent = (int) Math.round(100.0 * (CELL_TICKS - stack.getDamageValue()) / CELL_TICKS);
        lines.add(Component.translatable(on(stack) ? "tooltip.voidcraft.personal_scrambler.on"
                : "tooltip.voidcraft.personal_scrambler.off", percent));
        lines.add(Component.translatable("tooltip.voidcraft.personal_scrambler.use"));
    }

    /**
     * @param player a player
     * @return whether they hold a charged scrambler that is on in their off-hand
     */
    public static boolean active(ServerPlayer player) {
        ItemStack held = player.getOffhandItem();
        return held.getItem() instanceof ScramblerItem && on(held) && charged(held);
    }

    private static boolean on(ItemStack stack) {
        CompoundTag tag = stack.getTagElement(TAG);
        return tag != null && tag.getBoolean("on");
    }

    private static boolean charged(ItemStack stack) {
        return stack.getDamageValue() < CELL_TICKS - 1;
    }
}
