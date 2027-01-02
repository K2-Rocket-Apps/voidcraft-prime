package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.item.v1.FabricItem;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

/**
 * A handheld phaser (ADR-0149): the pistol or the rifle. The item itself decides nothing about a shot: the trigger is a
 * key the client sends, and the server fires from the state this stack carries ({@link PersonalWeaponStacks}).
 *
 * <p>Right-click held aims (vanilla's use action, so every other client sees the weapon raised without a packet of
 * Voidcraft's own); sneak and right-click opens the settings screen on the holder's client. A phaser never mines:
 * left-click is the trigger.
 */
public final class PhaserItem extends Item implements FabricItem {

    /** How the holder's client opens the settings screen; installed by the client, a no-op on a dedicated server. */
    private static volatile Consumer<InteractionHand> settingsOpener = hand -> { };

    private final PersonalWeaponFamily family;

    /** Resolve the same physical hand on the server, in the sight and on a remote avatar. */
    public static InteractionHand firingHand(LivingEntity player) {
        return player.getMainHandItem().getItem() instanceof ProjectorItem
                && player.getOffhandItem().getItem() instanceof PhaserItem gun
                && gun.family() == PersonalWeaponFamily.PISTOL ? InteractionHand.OFF_HAND : InteractionHand.MAIN_HAND;
    }

    public static ItemStack weapon(LivingEntity player) {
        return player.getItemInHand(firingHand(player));
    }

    public static HumanoidArm firingArm(LivingEntity player) {
        var main = player.getMainArm();
        return firingHand(player) == InteractionHand.MAIN_HAND ? main : main.getOpposite();
    }

    /**
     * @param family pistol or rifle
     * @param properties item properties
     */
    public PhaserItem(PersonalWeaponFamily family, Properties properties) {
        super(properties);
        this.family = Objects.requireNonNull(family, "family");
    }

    /** @param opener what opens the settings screen on this client */
    public static void installSettingsOpener(Consumer<InteractionHand> opener) {
        settingsOpener = Objects.requireNonNull(opener, "opener");
    }

    /** @return the family */
    public PersonalWeaponFamily family() {
        return family;
    }

    /** Read recharge and thermal state with the same values as the firing mode. */
    public PersonalWeaponTuning tuning(ItemStack stack) {
        return stack.is(PersonalCombatRegistrations.ANNIHILATOR_PLAYER)
                ? AxMode.of(stack).playerTuning() : tuning();
    }

    /** @return the family's tuning */
    public PersonalWeaponTuning tuning() {
        return PersonalWeaponTuning.forFamily(family);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            if (level.isClientSide) {
                settingsOpener.accept(hand);
            }
            return InteractionResultHolder.success(stack);
        }
        player.startUsingItem(hand);
        return InteractionResultHolder.consume(stack);
    }

    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        // Vanilla draws both arms raised along the look direction for this, on every client: the aim pose.
        return UseAnim.BOW;
    }

    @Override
    public int getUseDuration(ItemStack stack) {
        return 72_000;
    }

    @Override
    public boolean canAttackBlock(BlockState state, Level level, BlockPos pos, Player player) {
        return false;
    }

    @Override
    public boolean allowNbtUpdateAnimation(Player player, InteractionHand hand, ItemStack oldStack,
            ItemStack newStack) {
        return false;
    }

    @Override
    public boolean allowContinuingBlockBreaking(Player player, ItemStack oldStack, ItemStack newStack) {
        return true;
    }

    @Override
    public boolean isBarVisible(ItemStack stack) {
        return !stack.is(PersonalCombatRegistrations.ANNIHILATOR);
    }

    @Override
    public int getBarWidth(ItemStack stack) {
        PersonalWeaponTuning tuning = tuning(stack);
        PersonalWeaponState state = PersonalWeaponStacks.read(stack, tuning, 0L);
        double share = (double) (state.cellMilli() + state.capacitorMilli())
                / (tuning.cellCapacityMilli() + tuning.capacitorCapacityMilli());
        return Mth.clamp((int) Math.round(13.0 * share), 0, 13);
    }

    @Override
    public int getBarColor(ItemStack stack) {
        return PersonalCombatRegistrations.isAnnihilator(stack) ? AxMode.of(stack).rgb() : 0xFFC23A;
    }

    @Override
    public void appendHoverText(ItemStack stack, @Nullable Level level, List<Component> lines, TooltipFlag flag) {
        PersonalWeaponTuning tuning = tuning(stack);
        long now = level == null ? 0L : level.getGameTime();
        PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(stack, tuning, now), tuning,
                now);
        boolean ax = PersonalCombatRegistrations.isAnnihilator(stack);
        lines.add(ax ? Component.translatable("voidcraft.ax07.mode." + AxMode.of(stack).key())
                .withStyle(style -> style.withColor(AxMode.of(stack).rgb()))
                : Component.translatable("voidcraft.phaser.setting." + state.setting().key())
                        .withStyle(ChatFormatting.GOLD));
        if (stack.is(PersonalCombatRegistrations.ANNIHILATOR)) {
            lines.add(Component.translatable("voidcraft.ax07.controls").withStyle(ChatFormatting.GRAY));
            return;
        }
        lines.add(Component.translatable(state.cellInstalled() ? "voidcraft.phaser.tooltip.cell"
                : "voidcraft.phaser.tooltip.no_cell", state.cellEu(), tuning.cellCapacityEu())
                .withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable("voidcraft.phaser.tooltip.capacitor", state.capacitorEu(),
                tuning.capacitorCapacityEu()).withStyle(ChatFormatting.GRAY));
        lines.add(Component.translatable(ax ? "voidcraft.ax07.player_controls" : "voidcraft.phaser.tooltip.controls")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
