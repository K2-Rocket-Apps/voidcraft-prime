package dev.voidcraft.adapter.fabric.space;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.List;
import java.util.Optional;
import java.util.Objects;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.commands.arguments.coordinates.Vec3Argument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * {@code /voidcraftdev space ...}: the measurement and diagnostic surface for the space runtime.
 *
 * <ul>
 *   <li>{@code space go [x y z]}: puts the player who runs it in {@code voidcraft:space}, at the position given or
 *       at the default arrival in front of the Cradle ({@link SpaceTravel}); the one command here that moves anything.
 *   <li>{@code space back [x y z]}: the way home; puts the player who runs it in the overworld at the position
 *       given or at their respawn point (else the world spawn).
 *   <li>{@code space stats} and {@code space stats reset}: Issue #37's counters: observers, active
 *       sectors, the runtime's own cost per tick, the sky bytes it queued, the server's tick time and
 *       heap, and since Issue #38 the content's counts and planned-cell cache.
 *   <li>{@code space content status} and {@code space content reload}: what the content is, and
 *       re-reading the operator's {@code space-content.json}.
 *   <li>{@code space objects near [radius [limit]]}: the content objects around the executor, nearest
 *       first, with their level of detail and why each is or is not told to an observer there.
 *   <li>{@code space bodies}: every celestial body as the sky draws it, its frame, turn and level of detail, and
 *       whether its look was admitted (Issue #40);
 *   <li>{@code space objects inspect <key>}: everything the server knows about one key.
 *   <li>{@code space activity}: Issue #38 slice 2's activation: what is held and why, the caps against what is
 *       used, the placer's counters, how often each cause has happened and the last events, including every
 *       deferral and eviction with its cause.
 *   <li>{@code space objects verify <key>}: how many of one object's blocks the world holds, read only.
 *   <li>{@code space discoveries [player]}: Issue #38 slice 3's per-player discoveries, what the shared durable cap
 *       has refused, and how full it is.
 *   <li>{@code space vessels}: each declared vessel, its binding and whether the ship resolves;
 *       {@code space vessels bind <key> <ship>} binds a declared vessel to a ship that exists now (the key a resource
 *       location, the ship the number {@code ship list} prints) and {@code space vessels unbind <key>} undoes it;
 *       {@code space vessels status} lists the vessels content builds from a template (Issue #414), and
 *       {@code space vessels despawn <key>} deletes the one ship a built vessel's label finds, refusing while a
 *       player is aboard.
 * </ul>
 *
 * <p>Registered only beside the other developer commands, behind the same
 * {@code -Dvoidcraft.devCommands=true} flag and permission level 4. Every one reads except {@code go} and {@code back},
 * which move
 * the player who runs it, and {@code reload}, which re-reads one file and swaps content in only if it validates
 * (ADR-0109 D3).
 */
public final class SpaceDevCommands {

    /** How far {@code space objects near} looks when no radius is given, in metres. */
    public static final int DEFAULT_RADIUS_METRES = 500;

    /** The most {@code space objects near} may be asked to look, in metres. */
    public static final int MAX_RADIUS_METRES = 4_000;

    /** How many objects {@code space objects near} lists when no limit is given. */
    public static final int DEFAULT_LIMIT = 40;

    /** The most objects {@code space objects near} may be asked to list. */
    public static final int MAX_LIMIT = 500;

    private SpaceDevCommands() {
    }

    /**
     * @param dispatcher the command dispatcher
     * @param diagnostics the runtime's answers, empty lists when space is not running
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, SpaceDiagnostics diagnostics) {
        Objects.requireNonNull(diagnostics, "diagnostics");
        dispatcher.register(Commands.literal("voidcraftdev")
                .requires(source -> source.hasPermission(4))
                .then(Commands.literal("space")
                        .then(Commands.literal("go")
                                .executes(ctx -> SpaceTravel.go(ctx.getSource(), Optional.empty()))
                                .then(Commands.argument("position", Vec3Argument.vec3(false))
                                        .executes(ctx -> SpaceTravel.go(ctx.getSource(), Optional.of(
                                                Vec3Argument.getVec3(ctx, "position"))))))
                        .then(Commands.literal("back")
                                .executes(ctx -> SpaceTravel.back(ctx.getSource(), Optional.empty()))
                                .then(Commands.argument("position", Vec3Argument.vec3(false))
                                        .executes(ctx -> SpaceTravel.back(ctx.getSource(), Optional.of(
                                                Vec3Argument.getVec3(ctx, "position"))))))
                        .then(Commands.literal("stats")
                                .executes(ctx -> print(ctx.getSource(), diagnostics.stats()))
                                .then(Commands.literal("reset")
                                        .executes(ctx -> print(ctx.getSource(), diagnostics.resetStats()))))
                        .then(Commands.literal("content")
                                .then(Commands.literal("status")
                                        .executes(ctx -> print(ctx.getSource(), diagnostics.contentStatus())))
                                .then(Commands.literal("reload")
                                        .executes(ctx -> print(ctx.getSource(), diagnostics.contentReload()))))
                        .then(Commands.literal("bodies")
                                .executes(ctx -> bodies(ctx.getSource(), diagnostics)))
                        .then(Commands.literal("activity")
                                .executes(ctx -> print(ctx.getSource(), diagnostics.activity())))
                        .then(Commands.literal("discoveries")
                                .executes(ctx -> print(ctx.getSource(), diagnostics.discoveries("")))
                                .then(Commands.argument("player", StringArgumentType.word())
                                        .executes(ctx -> print(ctx.getSource(), diagnostics.discoveries(
                                                StringArgumentType.getString(ctx, "player"))))))
                        .then(Commands.literal("vessels")
                                .executes(ctx -> print(ctx.getSource(), diagnostics.vessels()))
                                .then(Commands.literal("bind")
                                        .then(Commands.argument("key", ResourceLocationArgument.id())
                                                .then(Commands.argument("ship", LongArgumentType.longArg(1))
                                                        .executes(ctx -> print(ctx.getSource(),
                                                                diagnostics.bindVessel(ResourceLocationArgument
                                                                        .getId(ctx, "key").toString(),
                                                                        LongArgumentType.getLong(ctx, "ship")))))))
                                .then(Commands.literal("unbind")
                                        .then(Commands.argument("key", ResourceLocationArgument.id())
                                                .executes(ctx -> print(ctx.getSource(),
                                                        diagnostics.unbindVessel(ResourceLocationArgument
                                                                .getId(ctx, "key").toString())))))
                                .then(Commands.literal("status")
                                        .executes(ctx -> print(ctx.getSource(), diagnostics.vesselSpawns())))
                                .then(Commands.literal("despawn")
                                        .then(Commands.argument("key", ResourceLocationArgument.id())
                                                .executes(ctx -> print(ctx.getSource(),
                                                        diagnostics.despawnVessel(ResourceLocationArgument
                                                                .getId(ctx, "key").toString(), 0)))
                                                .then(Commands.argument("revision",
                                                                IntegerArgumentType.integer(1, 9_999))
                                                        .executes(ctx -> print(ctx.getSource(),
                                                                diagnostics.despawnVessel(ResourceLocationArgument
                                                                        .getId(ctx, "key").toString(),
                                                                        IntegerArgumentType.getInteger(ctx,
                                                                                "revision"))))))))
                        .then(Commands.literal("objects")
                                .then(Commands.literal("near")
                                        .executes(ctx -> near(ctx.getSource(), diagnostics, DEFAULT_RADIUS_METRES,
                                                DEFAULT_LIMIT))
                                        .then(Commands.argument("radius",
                                                        IntegerArgumentType.integer(1, MAX_RADIUS_METRES))
                                                .executes(ctx -> near(ctx.getSource(), diagnostics,
                                                        IntegerArgumentType.getInteger(ctx, "radius"),
                                                        DEFAULT_LIMIT))
                                                .then(Commands.argument("limit",
                                                                IntegerArgumentType.integer(1, MAX_LIMIT))
                                                        .executes(ctx -> near(ctx.getSource(), diagnostics,
                                                                IntegerArgumentType.getInteger(ctx, "radius"),
                                                                IntegerArgumentType.getInteger(ctx, "limit"))))))
                                .then(Commands.literal("verify")
                                        .then(Commands.argument("key", StringArgumentType.greedyString())
                                                .executes(ctx -> print(ctx.getSource(), diagnostics.verify(
                                                        StringArgumentType.getString(ctx, "key").trim())))))
                                .then(Commands.literal("inspect")
                                        .then(Commands.argument("key", StringArgumentType.greedyString())
                                                .executes(ctx -> inspect(ctx.getSource(), diagnostics,
                                                        StringArgumentType.getString(ctx, "key"))))))));
    }

    private static int near(CommandSourceStack source, SpaceDiagnostics diagnostics, int radius, int limit) {
        Vec3 at = source.getPosition();
        return print(source, diagnostics.objectsNear(at.x, at.y, at.z, radius, limit,
                Optional.ofNullable(source.getPlayer()).map(ServerPlayer::getUUID)));
    }

    private static int bodies(CommandSourceStack source, SpaceDiagnostics diagnostics) {
        Vec3 at = source.getPosition();
        return print(source, diagnostics.bodies(at.x, at.y, at.z));
    }

    private static int inspect(CommandSourceStack source, SpaceDiagnostics diagnostics, String key) {
        Vec3 at = source.getPosition();
        return print(source, diagnostics.inspect(key.trim(), at.x, at.y, at.z));
    }

    private static int print(CommandSourceStack source, List<String> lines) {
        if (lines.isEmpty()) {
            source.sendFailure(Component.literal("space is not running"));
            return 0;
        }
        for (String line : lines) {
            String oneLine = oneLine(line);
            source.sendSuccess(() -> Component.literal(oneLine), false);
        }
        return lines.size();
    }

    /** A reply line is one line, whatever it was made from: a control character becomes a space. */
    private static String oneLine(String line) {
        StringBuilder safe = null;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                if (safe == null) {
                    safe = new StringBuilder(line);
                }
                safe.setCharAt(i, ' ');
            }
        }
        return safe == null ? line : safe.toString();
    }
}
