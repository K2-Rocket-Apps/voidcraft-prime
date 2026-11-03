package dev.voidcraft.adapter.fabric.personal;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.FloatArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.Locale;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * {@code /voidcraftdev phaser fire <pistol|rifle> <setting> <x y z> <yaw> <pitch>} (ADR-0149): fires one real
 * handheld shot on a server with no client, from a Fabric fake player standing at the given eye position holding a
 * freshly charged phaser at the given setting. It goes through exactly the path a player's trigger does
 * ({@link PersonalWeaponServer#handle}), so the live check of personal combat (shields, hull fields, blocks, bodies)
 * needs no keyboard. Registered only behind the developer flag and permission level 4. The fake player is not an
 * online player, so a shot it fires harms players only where the server allows PvP, like a ship's automation.
 */
public final class PersonalWeaponProbe {

    private PersonalWeaponProbe() {
    }

    /**
     * Registers the command.
     *
     * @param dispatcher the server's dispatcher
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("voidcraftdev")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("phaser").then(Commands.literal("fire")
                        .then(Commands.argument("family", StringArgumentType.word())
                                .then(Commands.argument("setting", StringArgumentType.word())
                                        .then(Commands.argument("eye", Vec3Argument.vec3(false))
                                                .then(Commands.argument("yaw", FloatArgumentType.floatArg())
                                                        .then(Commands.argument("pitch",
                                                                FloatArgumentType.floatArg(-90.0f, 90.0f))
                                                                .executes(PersonalWeaponProbe::fire)))))))));
    }

    private static int fire(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        PersonalWeaponFamily family;
        PersonalFireSetting setting;
        try {
            family = PersonalWeaponFamily.valueOf(StringArgumentType.getString(context, "family")
                    .toUpperCase(Locale.ROOT));
            setting = PersonalFireSetting.valueOf(StringArgumentType.getString(context, "setting")
                    .toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException unknown) {
            source.sendFailure(Component.literal("PHASERPROBE unknown family or setting"));
            return 0;
        }
        PersonalWeaponTuning tuning = PersonalWeaponTuning.forFamily(family);
        if (tuning.shot(setting).isEmpty()) {
            source.sendFailure(Component.literal("PHASERPROBE " + family + " has no " + setting));
            return 0;
        }
        ServerLevel level = source.getLevel();
        Vec3 eye = Vec3Argument.getVec3(context, "eye");
        float yaw = FloatArgumentType.getFloat(context, "yaw");
        float pitch = FloatArgumentType.getFloat(context, "pitch");
        FakePlayer player = FakePlayer.get(level);
        player.setGameMode(GameType.SURVIVAL);
        player.moveTo(eye.x, eye.y - player.getEyeHeight(), eye.z, yaw, pitch);
        player.setYHeadRot(yaw);
        ItemStack weapon = new ItemStack(family == PersonalWeaponFamily.RIFLE
                ? PersonalCombatRegistrations.PHASER_RIFLE : PersonalCombatRegistrations.PHASER_PISTOL);
        long now = source.getServer().overworld().getGameTime();
        PersonalWeaponState state = PersonalWeaponState.factoryFresh(tuning, now).withSetting(setting);
        PersonalWeaponStacks.write(weapon, state);
        player.setItemInHand(InteractionHand.MAIN_HAND, weapon);
        PersonalWeaponServer.handle(source.getServer(), player,
                new PersonalWeaponPackets.Action(PersonalWeaponPackets.Kind.FIRE, 0, 0, yaw, pitch));
        source.sendSuccess(() -> Component.literal(String.format(Locale.ROOT,
                "PHASERPROBE fired %s %s from %.2f %.2f %.2f yaw %.1f pitch %.1f", family, setting, eye.x, eye.y,
                eye.z, yaw, pitch)), true);
        return 1;
    }
}
