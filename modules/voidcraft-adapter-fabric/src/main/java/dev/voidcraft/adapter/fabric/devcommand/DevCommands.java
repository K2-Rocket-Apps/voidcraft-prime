package dev.voidcraft.adapter.fabric.devcommand;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.LongArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import dev.voidcraft.application.devcommand.DevCommandGateway;
import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.devcommand.ScenarioRoleOption;
import dev.voidcraft.application.devcommand.ScenarioShipOption;
import dev.voidcraft.application.devcommand.ShieldShow;
import dev.voidcraft.application.devcommand.SmokeCheckLine;
import dev.voidcraft.application.devcommand.SmokeReport;
import dev.voidcraft.application.devcommand.ShipLintFinding;
import dev.voidcraft.application.devcommand.ShipLintReport;
import dev.voidcraft.application.devcommand.WarpShortForm;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.MaterialProfile;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.function.Supplier;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers the {@code /voidcraftdev} developer-only command tree.
 *
 * <p><b>This tree does not exist unless a developer opted in.</b> {@code VoidcraftBootstrap} only
 * calls {@link #register} when {@code -Dvoidcraft.devCommands=true} is set on the server JVM — the
 * same "measurement-only, off by default" gate {@code VsShipAdapter}'s diagnostic force probe
 * already uses. The root node additionally requires permission level 4 — the highest vanilla
 * operator tier — as defence in depth; Brigadier requires every ancestor's {@code requires}
 * predicate to pass before a leaf is reachable, so this one check gates the whole subtree. There is
 * no way to reach any node here as an ordinary player on a server that has not deliberately enabled
 * developer tooling.
 *
 * <p>This class lives in {@code voidcraft-adapter-fabric} rather than the composition root because
 * every reply here is a {@link Component}, and ADR-0002 Decision D1 forbids
 * {@code voidcraft-bootstrap} from naming {@code net.minecraft.network} (chat text included) —
 * exactly the rule that keeps "can reach the domain" separate from "talks to a client" meaningful.
 * It reaches the live domain state only through {@link DevCommandGateway}, installed by the
 * composition root in {@link DevCommandBridge} — the same static-seam pattern
 * {@code BridgeStationBridge} already establishes for the station protocol.
 */
public final class DevCommands {

    private static final int REQUIRED_PERMISSION_LEVEL = 4;

    /** Stable actor identity used when a dev command runs from the server console. */
    private static final ActorKey CONSOLE_ACTOR = new ActorKey(1L);

    /** Filler values {@link DevCommandGateway#resolveShip} ignores for a non-{@code "here"} token. */
    private static final DimensionKey UNUSED_DIMENSION = new DimensionKey("minecraft", "overworld");

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-dev-commands");

    private DevCommands() {
    }

    /**
     * Builds and registers the {@code /voidcraftdev} tree against a dispatcher.
     *
     * @param dispatcher the server's command dispatcher
     */
    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(root());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> root() {
        return Commands.literal("voidcraftdev")
                .requires(source -> source.hasPermission(REQUIRED_PERMISSION_LEVEL))
                .then(settingsCommands("setting"))
                .then(settingsCommands("settings"))
                .then(shipCommands())
                .then(collisionCommands())
                .then(collisionConfigCommands())
                .then(planetCommands())
                .then(navCommands())
                .then(warpCommands())
                .then(shortScenarioCommands("transwarp"))
                .then(shortScenarioCommands("riptide"))
                .then(fixtureCommands())
                .then(inspectCommands())
                .then(lintCommands())
                .then(powerCommands())
                .then(reactorCommands())
                .then(damageCommands())
                .then(shieldCommands())
                .then(propulsionCommands())
                .then(helmCommands())
                .then(fireCommands())
                .then(barrageCommands())
                .then(aimCommands())
                .then(tractorCommands())
                .then(engageCommands())
                .then(automationCommands())
                .then(defenseCommands())
                .then(surfaceCommands())
                .then(transporterCommands())
                .then(crewCommands())
                .then(statusCommands())
                .then(doorCommands())
                .then(airlockCommands())
                .then(smokeCommands())
                .then(scenarioCommands())
                .then(hangarCommands())
                .then(timescaleCommands())
                .then(stallCommands());
    }

    private static LiteralArgumentBuilder<CommandSourceStack> planetCommands() {
        return Commands.literal("planet")
                .then(Commands.argument("request", StringArgumentType.greedyString()).executes(ctx ->
                        runReporting(ctx, () -> String.join("\n", requireGateway().planet(
                                StringArgumentType.getString(ctx, "request"))))));
    }

    /**
     * {@code warp status | <here|ship> inspect|arm|confirm|engage|abort|resume|return|emergency} (Issue #43, ADR-0171;
     * {@code emergency} is Amendment 5's override), and the short form (the owner, 2026-12-29): {@code warp 7},
     * {@code warp 7 watch}, {@code warp watch [7]} and {@code warp stop} are {@code scenario warp ...} and
     * {@code scenario stop} ({@link WarpShortForm}). A number alone is a count; a number and an order is a ship.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> warpCommands() {
        return Commands.literal("warp")
                .executes(ctx -> runReporting(ctx, () -> String.join("\n", requireGateway().warp("status"))))
                .then(shortFormArgument("warp"));
    }

    /**
     * {@code transwarp|riptide [<1-7>] [watch] | stop}: {@code scenario transwarp|riptide ...} and
     * {@code scenario stop}, as {@code warp 7} is {@code scenario warp 7}.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> shortScenarioCommands(String verb) {
        return Commands.literal(verb)
                .executes(ctx -> runShortForm(ctx, verb, ""))
                .then(shortFormArgument(verb));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> shortFormArgument(String verb) {
        return Commands.argument("request", StringArgumentType.greedyString())
                .suggests((ctx, builder) -> {
                    WarpShortForm.suggestions(verb, builder.getRemaining()).forEach(builder::suggest);
                    return builder.buildFuture();
                })
                .executes(ctx -> runShortForm(ctx, verb, StringArgumentType.getString(ctx, "request")));
    }

    /** One short-form command: the scenario's own start or stop, or (for {@code warp}) the ship orders as before. */
    private static int runShortForm(CommandContext<CommandSourceStack> ctx, String verb, String request) {
        WarpShortForm.Reading reading = WarpShortForm.read(verb, request);
        if (reading instanceof WarpShortForm.Start start) {
            return runLines(ctx, () -> start.watch()
                    ? watchScenario(ctx, start.scenario(), start.ships())
                    : startScenarioHere(ctx, start.scenario(), start.ships(), Optional.empty()));
        }
        if (reading instanceof WarpShortForm.Stop) {
            return runLines(ctx, () -> requireGateway().scenarioStop());
        }
        if (reading instanceof WarpShortForm.Turbulence) {
            return runReporting(ctx, () -> {
                DevCommandGateway gateway = requireGateway();
                if (ctx.getSource().getPlayer() == null) {
                    throw new DevCommandGatewayException(
                            "From the console name the ship: /voidcraftdev warp <ship> turbulence");
                }
                ShipHandle aboard;
                try {
                    aboard = resolveHere(ctx, gateway);
                } catch (DevCommandGatewayException notAboard) {
                    throw new DevCommandGatewayException("You are not aboard a ship. Stand on her deck, or name her:"
                            + " /voidcraftdev warp <ship> turbulence");
                }
                return String.join("\n", gateway.warp(aboard.ship().value() + " turbulence"));
            });
        }
        if (reading instanceof WarpShortForm.Factor factor) {
            return runReporting(ctx, () -> {
                DevCommandGateway gateway = requireGateway();
                if (ctx.getSource().getPlayer() == null) {
                    throw new DevCommandGatewayException(
                            "From the console name the ship: /voidcraftdev warp <ship> factor <1-9>");
                }
                ShipHandle aboard;
                try {
                    aboard = resolveHere(ctx, gateway);
                } catch (DevCommandGatewayException notAboard) {
                    throw new DevCommandGatewayException("You are not aboard a ship. Stand on her deck, or name her:"
                            + " /voidcraftdev warp <ship> factor <1-9>");
                }
                return String.join("\n", gateway.warp((aboard.ship().value() + " factor " + factor.factor()).trim()));
            });
        }
        if (reading instanceof WarpShortForm.Wrong wrong) {
            return runLines(ctx, () -> {
                throw new DevCommandGatewayException(wrong.message());
            });
        }
        String order = ((WarpShortForm.Orders) reading).request();
        return runReporting(ctx, () -> {
            DevCommandGateway gateway = requireGateway();
            String[] words = order.split("\\s+");
            if (words.length > 0 && "here".equals(words[0])) {
                words[0] = Long.toString(resolveHere(ctx, gateway).ship().value());
            }
            return String.join("\n", gateway.warp(String.join(" ", words)));
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> navCommands() {
        return Commands.literal("nav")
                .executes(ctx -> runReporting(ctx, () -> String.join("\n", requireGateway().nav(""))))
                .then(Commands.argument("request", StringArgumentType.greedyString()).executes(ctx ->
                        runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            // "here" as the ship is the ship the player stands on, as every other ship argument.
                            String[] words = StringArgumentType.getString(ctx, "request").trim().split("\\s+");
                            if (words.length > 1 && "here".equals(words[1])) {
                                words[1] = Long.toString(resolveHere(ctx, gateway).ship().value());
                            }
                            return String.join("\n", gateway.nav(String.join(" ", words)));
                        })));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> collisionConfigCommands() {
        return Commands.literal("collision")
                .then(Commands.literal("config")
                        .executes(ctx -> runReporting(ctx, () ->
                                String.join("\n", requireGateway().collisionConfig(false))))
                        .then(Commands.literal("reload").executes(ctx -> runReporting(ctx, () ->
                                String.join("\n", requireGateway().collisionConfig(true))))))
                .then(Commands.literal("episodes")
                        .executes(ctx -> runReporting(ctx, () ->
                                String.join("\n", requireGateway().collisionEpisodes(false))))
                        .then(Commands.literal("trace").executes(ctx -> runReporting(ctx, () ->
                                String.join("\n", requireGateway().collisionEpisodes(true))))))
                .then(Commands.literal("stats")
                        .executes(ctx -> runReporting(ctx, () ->
                                String.join("\n", requireGateway().collisionStats(false))))
                        .then(Commands.literal("reset").executes(ctx -> runReporting(ctx, () ->
                                String.join("\n", requireGateway().collisionStats(true))))));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> collisionCommands() {
        return Commands.literal("collide")
                .then(Commands.argument("request", StringArgumentType.greedyString()).executes(ctx ->
                        runReporting(ctx, () -> {
                            ResourceLocation id = ctx.getSource().getLevel().dimension().location();
                            return String.join("\n", requireGateway().collide(
                                    StringArgumentType.getString(ctx, "request"),
                                    new DimensionKey(id.getNamespace(), id.getPath())));
                        })));
    }

    // -----------------------------------------------------------------
    // developer settings
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> settingsCommands(String name) {
        return Commands.literal(name).executes(ctx -> {
            try {
                ServerPlayer player = ctx.getSource().getPlayerOrException();
                player.openMenu(DevSettingsMenu.factory(player));
                return 1;
            } catch (CommandSyntaxException notPlayer) {
                ctx.getSource().sendFailure(Component.literal("Open developer settings in-game."));
                return 0;
            }
        });
    }

    // -----------------------------------------------------------------
    // ship
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> shipCommands() {
        return Commands.literal("ship")
                .then(Commands.literal("list").executes(ctx -> runReporting(ctx, () -> requireGateway().shipList())))
                .then(Commands.literal("here").executes(ctx -> runReporting(ctx, () ->
                        "you are on " + resolveHere(ctx, requireGateway()))))
                .then(spawnFixtureCommand())
                .then(spawnCommand())
                .then(selectCommand())
                .then(copyCommand())
                .then(spaceCommand())
                .then(overworldCommand())
                .then(jumpCommand())
                .then(Commands.literal("spawned").executes(ctx -> runLines(ctx,
                        () -> requireGateway().shipSpawned())))
                .then(Commands.literal("despawn").then(Commands.argument("which", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            builder.suggest("all");
                            return builder.buildFuture();
                        })
                        .executes(ctx -> runLines(ctx, () -> requireGateway().shipDespawn(
                                StringArgumentType.getString(ctx, "which"))))));
    }

    /**
     * {@code ship select [here|<id>]}: the ship {@code ship copy} will copy. With no argument it says what is
     * selected. The selection is the operator's own, so two operators do not take each other's.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> selectCommand() {
        return Commands.literal("select")
                .executes(ctx -> runLines(ctx, () -> requireGateway().shipSelection(actorFor(ctx))))
                .then(Commands.argument("ship", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            builder.suggest("here");
                            return builder.buildFuture();
                        })
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            return gateway.shipSelect(actorFor(ctx), resolveShipArgument(ctx, gateway, "ship"));
                        })));
    }

    /**
     * {@code ship copy [here|<id>]}: a second ship built from the blocks a ship holds now, beside her. Bare, it
     * copies the selected ship ({@code ship select}); named, it copies that one. An ordinary spawn: {@code ship
     * spawned} lists it and {@code ship despawn} takes it away. From the console it works the same, as the copy is
     * sited from the source ship, not from a player.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> copyCommand() {
        return Commands.literal("copy")
                .executes(ctx -> runLines(ctx, () -> requireGateway().shipCopy(actorFor(ctx), Optional.empty(),
                        yawOf(ctx), Optional.ofNullable(ctx.getSource().getPlayer()).map(ServerPlayer::getUUID))))
                .then(Commands.argument("ship", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            builder.suggest("here");
                            return builder.buildFuture();
                        })
                        .executes(ctx -> runLines(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            return gateway.shipCopy(actorFor(ctx), Optional.of(resolveShipArgument(ctx, gateway,
                                    "ship")), yawOf(ctx), Optional.ofNullable(ctx.getSource().getPlayer())
                                    .map(ServerPlayer::getUUID));
                        })));
    }

    /**
     * {@code ship space <here|id> [<x> <y> <z>]} (Issue #745): sends the ship, and every player standing aboard her,
     * to {@code voidcraft:space}, by default in front of the Cradle, or with her world anchor at the named point.
     * {@code ship space status} says how the last one went. A developer fixture, not a gameplay path.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> spaceCommand() {
        return Commands.literal("space")
                .then(Commands.literal("status").executes(ctx -> runLines(ctx,
                        () -> requireGateway().shipSpaceStatus())))
                .then(relocationArguments((gateway, ship, at) -> gateway.shipSpace(ship, at)));
    }

    /**
     * {@code ship overworld <here|id> [<x> <y> <z>]} (Issue #745): brings the ship, and every player standing aboard
     * her, to the Overworld: by default to where {@code ship space} took her from this run, or with her world anchor at
     * the named point. {@code ship space status} says how it went.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> overworldCommand() {
        return Commands.literal("overworld")
                .then(relocationArguments((gateway, ship, at) -> gateway.shipOverworld(ship, at)));
    }

    /**
     * {@code ship jump <here|id> <x> <y> <z>} (Issue #43): moves the ship, and every player standing aboard her, to a
     * point in her own dimension by one fenced native move: the move the warp drive makes, without the drive.
     * {@code ship space status} says how it went.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> jumpCommand() {
        return Commands.literal("jump")
                .then(relocationArguments((gateway, ship, at) -> gateway.shipJump(ship, at.orElseThrow(
                        () -> new DevCommandGatewayException("name the point: ship jump <here|id> <x> <y> <z>")))));
    }

    @FunctionalInterface
    private interface Relocation {
        List<String> move(DevCommandGateway gateway, ShipHandle ship, Optional<WorldPoint> at);
    }

    /** {@code <here|id> [<x> <y> <z>]}, shared by {@code ship space} and {@code ship overworld}. */
    private static RequiredArgumentBuilder<CommandSourceStack, String> relocationArguments(Relocation relocation) {
        return Commands.argument("ship", StringArgumentType.word())
                .suggests((ctx, builder) -> {
                    builder.suggest("here");
                    return builder.buildFuture();
                })
                .executes(ctx -> runLines(ctx, () -> {
                    DevCommandGateway gateway = requireGateway();
                    return relocation.move(gateway, resolveShipArgument(ctx, gateway, "ship"), Optional.empty());
                }))
                .then(Commands.argument("at", net.minecraft.commands.arguments.coordinates.Vec3Argument.vec3(false))
                        .executes(ctx -> runLines(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            // Relative coordinates read from where the command is run, as vanilla's /tp.
                            Vec3 at = net.minecraft.commands.arguments.coordinates.Vec3Argument.getVec3(ctx, "at");
                            return relocation.move(gateway, resolveShipArgument(ctx, gateway, "ship"),
                                    Optional.of(new WorldPoint(at.x, at.y, at.z)));
                        })));
    }

    /** Which way the command's player faces, or south from the console. */
    private static float yawOf(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player = ctx.getSource().getPlayer();
        return player == null ? 0.0f : player.getYRot();
    }

    /**
     * {@code ship spawn <kind> [<x> <y> <z>]}: a whole ship built beside the player, or beside a
     * named point from the console, without starting or stopping a scenario or touching any ship one
     * holds. {@code ship spawned} lists what it made and {@code ship despawn <number|all>} takes it
     * away.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> spawnCommand() {
        RequiredArgumentBuilder<CommandSourceStack, Integer> z =
                Commands.argument("z", IntegerArgumentType.integer())
                        .executes(ctx -> runLines(ctx, () -> requireGateway().shipSpawn(
                                StringArgumentType.getString(ctx, "kind"), dimensionOf(ctx),
                                new WorldPoint(IntegerArgumentType.getInteger(ctx, "x") + 0.5,
                                        IntegerArgumentType.getInteger(ctx, "y"),
                                        IntegerArgumentType.getInteger(ctx, "z") + 0.5),
                                0.0f, Optional.ofNullable(ctx.getSource().getPlayer()).map(ServerPlayer::getUUID))));
        return Commands.literal("spawn").then(Commands.argument("kind", StringArgumentType.word())
                .suggests((ctx, builder) -> {
                    DevCommandBridge.gateway().ifPresent(gateway -> gateway.shipSpawnKinds().forEach(builder::suggest));
                    return builder.buildFuture();
                })
                .executes(ctx -> runLines(ctx, () -> {
                    ServerPlayer player = ctx.getSource().getPlayer();
                    if (player == null) {
                        throw new DevCommandGatewayException("from the console, name where to build it: /voidcraftdev"
                                + " ship spawn " + StringArgumentType.getString(ctx, "kind") + " <x> <y> <z>");
                    }
                    Vec3 position = player.position();
                    return requireGateway().shipSpawn(StringArgumentType.getString(ctx, "kind"), dimensionOf(ctx),
                            new WorldPoint(position.x, position.y, position.z), player.getYRot(),
                            Optional.of(player.getUUID()));
                }))
                .then(Commands.argument("x", IntegerArgumentType.integer())
                        .then(Commands.argument("y", IntegerArgumentType.integer()).then(z))));
    }

    /**
     * {@code ship spawnfixture [<x> <y> <z>]}.
     *
     * <p>The bare form sites the plate from the invoking player, so it needs one. The explicit form
     * takes the plate's centre block directly and therefore works from the console — which is what
     * lets a headless dedicated server exercise the whole spawn path with no client attached.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> spawnFixtureCommand() {
        RequiredArgumentBuilder<CommandSourceStack, Integer> zArg =
                Commands.argument("z", IntegerArgumentType.integer())
                        .executes(ctx -> runReporting(ctx, () -> requireGateway().spawnShipFixtureAt(
                                dimensionOf(ctx),
                                IntegerArgumentType.getInteger(ctx, "x"),
                                IntegerArgumentType.getInteger(ctx, "y"),
                                IntegerArgumentType.getInteger(ctx, "z"))));
        RequiredArgumentBuilder<CommandSourceStack, Integer> yArg =
                Commands.argument("y", IntegerArgumentType.integer()).then(zArg);
        RequiredArgumentBuilder<CommandSourceStack, Integer> xArg =
                Commands.argument("x", IntegerArgumentType.integer()).then(yArg);
        return Commands.literal("spawnfixture")
                .executes(ctx -> runReporting(ctx, () -> spawnFixtureShip(ctx)))
                .then(xArg);
    }

    /** The dimension the command source is in; the console's is the overworld. */
    private static DimensionKey dimensionOf(CommandContext<CommandSourceStack> ctx) {
        ResourceLocation dimensionId = ctx.getSource().getLevel().dimension().location();
        return new DimensionKey(dimensionId.getNamespace(), dimensionId.getPath());
    }

    /**
     * Creates a real Valkyrien Skies ship in front of the invoking player.
     *
     * <p>Player-only, and not because of an authority rule: the plate's site is derived from where
     * the caller is standing and which way they are looking, and the console has neither. A console
     * operator passes explicit coordinates instead.
     */
    private static String spawnFixtureShip(CommandContext<CommandSourceStack> ctx) {
        ServerPlayer player;
        try {
            player = ctx.getSource().getPlayerOrException();
        } catch (CommandSyntaxException notAPlayer) {
            throw new DevCommandGatewayException(
                    "'ship spawnfixture' places the plate relative to a player; run it in-game");
        }
        Vec3 position = player.position();
        return requireGateway().spawnShipFixture(
                dimensionOf(ctx),
                new WorldPoint(position.x, position.y, position.z),
                player.getYRot());
    }

    // -----------------------------------------------------------------
    // fixture
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> fixtureCommands() {
        return Commands.literal("fixture")
                .then(Commands.literal("install").then(shipTerminal((ctx, gateway, handle) ->
                        gateway.fixtureInstall(handle.ship()))))
                .then(Commands.literal("remove").then(shipTerminal((ctx, gateway, handle) ->
                        gateway.fixtureRemove(handle.ship()))))
                .then(Commands.literal("reset").then(shipTerminal((ctx, gateway, handle) ->
                        gateway.fixtureReset(handle.ship()))))
                // Issue #107: the multi-deck hull a live-fire run is aimed at, as placed blocks.
                .then(Commands.literal("cascade").then(shipTerminal((ctx, gateway, handle) ->
                        gateway.fixtureCascade(handle))));
    }

    // -----------------------------------------------------------------
    // inspect
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> inspectCommands() {
        return Commands.literal("inspect")
                .then(inspectNode("ship"))
                .then(inspectNode("component").then(componentsOfTypeNode()))
                .then(inspectNode("atmosphere"))
                .then(inspectNode("airlock"))
                .then(inspectNode("hazard"))
                .then(inspectNode("condition"))
                .then(inspectNode("status"))
                .then(inspectNode("power"))
                .then(inspectNode("reactor"))
                .then(inspectNode("shield"))
                .then(inspectNode("environment"))
                .then(inspectNode("propulsion"))
                .then(inspectNode("helm"))
                .then(inspectNode("flight"))
                .then(inspectNode("station"))
                .then(inspectNode("lock"))
                .then(inspectNode("tractor"))
                .then(inspectNode("sensors"))
                .then(inspectNode("scan"))
                .then(inspectNode("targetset"))
                .then(inspectNode("combat"))
                .then(inspectNode("crew"))
                .then(inspectNode("automation"))
                .then(inspectNode("defense"))
                .then(inspectNode("surface"))
                .then(inspectCollisionNode())
                .then(inspectNode("transporter"))
                .then(inspectNode("survey"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> inspectCollisionNode() {
        return Commands.literal("collision").then(Commands.argument("ship", StringArgumentType.word())
                .executes(ctx -> collisionInspection(ctx, Optional.empty()))
                .then(Commands.argument("episode", StringArgumentType.word()).executes(ctx ->
                        collisionInspection(ctx, Optional.of(StringArgumentType.getString(ctx, "episode"))))));
    }

    private static int collisionInspection(CommandContext<CommandSourceStack> ctx, Optional<String> episode) {
        return runReporting(ctx, () -> {
            DevCommandGateway gateway = requireGateway();
            String token = StringArgumentType.getString(ctx, "ship");
            ShipKey ship;
            if (token.equals("here")) {
                ship = resolveHere(ctx, gateway).ship();
            } else {
                try {
                    ship = new ShipKey(Long.parseLong(token));
                } catch (IllegalArgumentException invalid) {
                    throw new DevCommandGatewayException("invalid ship key '" + token + "'");
                }
            }
            return String.join("\n", gateway.inspectCollision(ship, episode));
        });
    }

    private static LiteralArgumentBuilder<CommandSourceStack> lintCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> fixtureClass =
                Commands.argument("class", StringArgumentType.word())
                        .executes(ctx -> lintReport(ctx,
                                Optional.of(StringArgumentType.getString(ctx, "class"))));
        return Commands.literal("lint")
                .then(Commands.argument("ship", StringArgumentType.word())
                        .executes(ctx -> lintReport(ctx, Optional.empty()))
                        .then(fixtureClass));
    }

    private static int lintReport(
            CommandContext<CommandSourceStack> command, Optional<String> fixtureClass) {
        CommandSourceStack source = command.getSource();
        try {
            DevCommandGateway gateway = requireGateway();
            ShipHandle handle = resolveShipArgument(command, gateway, "ship");
            ShipLintReport report = gateway.lint(handle, fixtureClass);
            for (ShipLintFinding finding : report.findings()) {
                source.sendSuccess(() -> Component.literal(finding.humanLine()), false);
            }
            source.sendSuccess(() -> Component.literal("lint on " + handle + ": "
                    + report.passedCount() + " PASS, " + report.warningCount() + " WARN, "
                    + report.failedCount() + " FAIL, " + report.elapsedNanos() + " ns"), false);
            source.sendSuccess(() -> Component.literal("LINT_JSON " + report.toJson()), false);
            return report.noFailures() ? 1 : 0;
        } catch (DevCommandGatewayException refused) {
            source.sendFailure(Component.literal(refused.getMessage()));
            return 0;
        } catch (RuntimeException unexpected) {
            LOGGER.error("unexpected failure in a devcommand lint executor", unexpected);
            source.sendFailure(Component.literal("unexpected error: " + unexpected));
            return 0;
        }
    }

    /**
     * {@code inspect component <ship> <type>}: every live component of one type, which the plain
     * listing's 64-line registration-order cap can hide on a large hull.
     */
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack, String>
            componentsOfTypeNode() {
        return Commands.argument("ship", StringArgumentType.word())
                .then(Commands.argument("type", StringArgumentType.greedyString()).executes(ctx -> {
                    CommandSourceStack source = ctx.getSource();
                    try {
                        DevCommandGateway gateway = requireGateway();
                        ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                        List<String> lines = gateway.inspectComponentsOfType(
                                handle, StringArgumentType.getString(ctx, "type").trim());
                        for (String line : lines) {
                            source.sendSuccess(() -> Component.literal(line), false);
                        }
                        return lines.size();
                    } catch (DevCommandGatewayException refused) {
                        source.sendFailure(Component.literal(refused.getMessage()));
                        return 0;
                    } catch (RuntimeException unexpected) {
                        LOGGER.error("unexpected failure in a devcommand inspect executor", unexpected);
                        source.sendFailure(Component.literal("unexpected error: " + unexpected));
                        return 0;
                    }
                }));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> inspectNode(String kind) {
        return Commands.literal(kind).then(Commands.argument("ship", StringArgumentType.word())
                .executes(ctx -> {
                    CommandSourceStack source = ctx.getSource();
                    try {
                        DevCommandGateway gateway = requireGateway();
                        ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                        List<String> lines = gateway.inspect(kind, handle);
                        for (String line : lines) {
                            source.sendSuccess(() -> Component.literal(line), false);
                        }
                        return lines.size();
                    } catch (DevCommandGatewayException refused) {
                        source.sendFailure(Component.literal(refused.getMessage()));
                        return 0;
                    } catch (RuntimeException unexpected) {
                        LOGGER.error("unexpected failure in a devcommand inspect executor", unexpected);
                        source.sendFailure(Component.literal("unexpected error: " + unexpected));
                        return 0;
                    }
                }));
    }

    // -----------------------------------------------------------------
    // helm
    // -----------------------------------------------------------------

    /**
     * The developer counterpart of a console key, for a server with no client attached.
     *
     * <p>A Helm console is the operator surface and needs a player standing at a console block; a
     * dedicated server driven from its own terminal has neither, so without this there is no way
     * to fly a ship headlessly and no way for {@code scripts/helm-flight-smoke.sh} to watch a real
     * hull move. It bypasses the station lease and nothing else — see
     * {@code DevMutations.helmManeuver}.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> helmCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> maneuverArg =
                Commands.argument("maneuver", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.helmManeuver(
                                    handle,
                                    actorFor(ctx),
                                    StringArgumentType.getString(ctx, "maneuver"));
                        }));
        // Issue #283: the throttle lever and the autopilot, with the same grant and nothing more.
        LiteralArgumentBuilder<CommandSourceStack> throttle = Commands.literal("throttle")
                .then(Commands.argument("percent", IntegerArgumentType.integer(0, 100))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.helmThrottle(
                                    handle, actorFor(ctx), IntegerArgumentType.getInteger(ctx, "percent"));
                        })));
        // ADR-0064 Amendment 1: full-power or FINE hover, with the same grant and nothing more.
        LiteralArgumentBuilder<CommandSourceStack> vertical = Commands.literal("vertical");
        for (String mode : List.of("full", "fine")) {
            vertical.then(Commands.literal(mode).executes(ctx -> runReporting(ctx, () -> {
                DevCommandGateway gateway = requireGateway();
                ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                return gateway.helmVertical(handle, actorFor(ctx), mode);
            })));
        }
        // ADR-0098: the Helm's power distribution, with the same grant and nothing more.
        LiteralArgumentBuilder<CommandSourceStack> power = Commands.literal("power");
        for (String family : List.of("engines", "shields", "weapons")) {
            power.then(Commands.literal(family)
                    .then(Commands.argument("pips", IntegerArgumentType.integer(2, 8))
                            .executes(ctx -> runReporting(ctx, () -> {
                                DevCommandGateway gateway = requireGateway();
                                ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                                return gateway.helmPower(handle, actorFor(ctx), family,
                                        IntegerArgumentType.getInteger(ctx, "pips"));
                            }))));
        }
        power.then(Commands.literal("balance").executes(ctx -> runReporting(ctx, () -> {
            DevCommandGateway gateway = requireGateway();
            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
            return gateway.helmPower(handle, actorFor(ctx), "balance", 4);
        })));
        LiteralArgumentBuilder<CommandSourceStack> autopilot = Commands.literal("autopilot");
        for (String mode : List.of("off", "hold", "approach", "follow", "cruise")) {
            autopilot.then(Commands.literal(mode).executes(ctx -> runReporting(ctx, () -> {
                DevCommandGateway gateway = requireGateway();
                ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                return gateway.helmAutopilot(handle, actorFor(ctx), mode, Optional.empty());
            })));
        }
        autopilot.then(Commands.literal("goto")
                .then(Commands.argument("x", DoubleArgumentType.doubleArg())
                        .then(Commands.argument("y", DoubleArgumentType.doubleArg())
                                .then(Commands.argument("z", DoubleArgumentType.doubleArg())
                                        .executes(ctx -> runReporting(ctx, () -> {
                                            DevCommandGateway gateway = requireGateway();
                                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                                            return gateway.helmAutopilot(handle, actorFor(ctx), "goto",
                                                    Optional.of(new WorldPoint(
                                                            DoubleArgumentType.getDouble(ctx, "x"),
                                                            DoubleArgumentType.getDouble(ctx, "y"),
                                                            DoubleArgumentType.getDouble(ctx, "z"))));
                                        }))))));
        return Commands.literal("helm").then(Commands.argument("ship", StringArgumentType.word())
                .then(throttle)
                .then(vertical)
                .then(power)
                .then(autopilot)
                .then(maneuverArg));
    }

    // -----------------------------------------------------------------
    // fire
    // -----------------------------------------------------------------

    /**
     * {@code fire <ship> <mount> [target]}: Issue #107's live-fire verb.
     *
     * <p>Unlike {@code helm} and {@code airlock}, this does not call the subsystem. It seats the
     * invoking actor at the firing ship's own Tactical station with a server-origin seat, takes that
     * station's lease, and submits the envelope a console submits, so the production command bus and
     * handler decide it — see {@code DevCommandGateway#fire}.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> fireCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> targetArg =
                Commands.argument("target", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            ShipHandle target = resolveShipArgument(ctx, gateway, "target");
                            return gateway.fire(
                                    handle, actorFor(ctx), componentArg(ctx, "mount"), Optional.of(target));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> mountArg =
                Commands.argument("mount", LongArgumentType.longArg(1))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.fire(
                                    handle, actorFor(ctx), componentArg(ctx, "mount"), Optional.empty());
                        }))
                        .then(targetArg);
        return Commands.literal("fire").then(shipArgument("ship", mountArg));
    }

    /**
     * {@code barrage <ship> <mount> [target]}: a Capital flak cannon's Barrage (Issue #716) through the
     * same seat and pipeline {@code fire} uses, aimed at {@code target}'s centre when one is named.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> barrageCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> targetArg =
                Commands.argument("target", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            ShipHandle target = resolveShipArgument(ctx, gateway, "target");
                            return gateway.barrage(
                                    handle, actorFor(ctx), componentArg(ctx, "mount"), Optional.of(target));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> mountArg =
                Commands.argument("mount", LongArgumentType.longArg(1))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.barrage(
                                    handle, actorFor(ctx), componentArg(ctx, "mount"), Optional.empty());
                        }))
                        .then(targetArg);
        return Commands.literal("barrage").then(shipArgument("ship", mountArg));
    }

    /** {@code aim <ship> <mount> <target>}: where a flak cannon would aim at a ship, read only (Issue #716). */
    private static LiteralArgumentBuilder<CommandSourceStack> aimCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> targetArg =
                Commands.argument("target", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            ShipHandle target = resolveShipArgument(ctx, gateway, "target");
                            return gateway.aim(handle, componentArg(ctx, "mount"), target);
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> mountArg =
                Commands.argument("mount", LongArgumentType.longArg(1)).then(targetArg);
        return Commands.literal("aim").then(shipArgument("ship", mountArg));
    }

    /**
     * {@code surface <ship> demand [x y z]} and {@code surface <ship> query x y z} (Issue #661, ADR-0164): hold a hull
     * in the hull surface index, or ask it about a 16-cube box; {@code inspect surface <ship>} shows what it holds.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> surfaceCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> argumentsArg =
                Commands.argument("arguments", StringArgumentType.greedyString())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.surface(handle, StringArgumentType.getString(ctx, "verb"),
                                    StringArgumentType.getString(ctx, "arguments"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, String> verbArg =
                Commands.argument("verb", StringArgumentType.word())
                        .suggests((ctx, builder) -> builder.suggest("demand").suggest("query").buildFuture())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.surface(handle, StringArgumentType.getString(ctx, "verb"), "");
                        }))
                        .then(argumentsArg);
        return Commands.literal("surface").then(shipArgument("ship", verbArg));
    }

    /**
     * {@code defense <ship> <verb> [arguments]} (ADR-0148): one ship's hull polarization and stealth
     * field, set as her Defense Console sets them; {@code inspect defense <ship>} shows all of it.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> defenseCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> argumentsArg =
                Commands.argument("arguments", StringArgumentType.greedyString())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.defense(handle, actorFor(ctx), StringArgumentType.getString(ctx, "verb"),
                                    StringArgumentType.getString(ctx, "arguments"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, String> verbArg =
                Commands.argument("verb", StringArgumentType.word())
                        .suggests((ctx, builder) -> builder.suggest("polarize").suggest("power")
                                .suggest("stealth").suggest("strike").suggest("fields").buildFuture())
                        .then(argumentsArg);
        return Commands.literal("defense").then(shipArgument("ship", verbArg));
    }

    /**
     * {@code transporter <ship> refit <class> <ox> <oy> <oz>} (ADR-0157): the non-destructive transporter refit of a
     * ship built before her class's fit-out.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> transporterCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> argumentsArg =
                Commands.argument("arguments", StringArgumentType.greedyString())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.transporter(handle, actorFor(ctx),
                                    StringArgumentType.getString(ctx, "verb"),
                                    StringArgumentType.getString(ctx, "arguments"));
                        }));
        // A verb may stand alone: authorize, release, lock, energize, abort and stats take no arguments (or only
        // optional ones), and before this they answered "Unknown or incomplete command".
        RequiredArgumentBuilder<CommandSourceStack, String> verbArg =
                Commands.argument("verb", StringArgumentType.word())
                        .suggests((ctx, builder) -> builder.suggest("refit").suggest("window").suggest("scan")
                                .suggest("pattern").suggest("authorize").suggest("involuntary").suggest("inhibitor")
                                .suggest("release").suggest("lock").suggest("energize").suggest("abort")
                                .suggest("stats").buildFuture())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.transporter(handle, actorFor(ctx),
                                    StringArgumentType.getString(ctx, "verb"), "");
                        }))
                        .then(argumentsArg);
        return Commands.literal("transporter").then(shipArgument("ship", verbArg));
    }

    /**
     * {@code automation <ship> <verb> [arguments]} (ADR-0147): one ship's automation rules and switches, as her
     * Automation Console reads and changes them; {@code inspect automation <ship>} shows where each rule stands.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> automationCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> argumentsArg =
                Commands.argument("arguments", StringArgumentType.greedyString())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.automation(handle, actorFor(ctx), StringArgumentType.getString(ctx, "verb"),
                                    StringArgumentType.getString(ctx, "arguments"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, String> verbArg =
                Commands.argument("verb", StringArgumentType.word())
                        .suggests((ctx, builder) -> builder.suggest("list").suggest("add").suggest("enable")
                                .suggest("disable").suggest("run").suggest("delete").suggest("switch").buildFuture())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.automation(handle, actorFor(ctx), StringArgumentType.getString(ctx, "verb"),
                                    "");
                        }))
                        .then(argumentsArg);
        return Commands.literal("automation").then(shipArgument("ship", verbArg));
    }

    /**
     * {@code engage <ship> on|off [hostile|all|pursue-<ship id>]} (ADR-0087, ADR-0106): ENGAGE ALL, or PURSUE &amp;
     * DESTROY one ship, as the Tactical console's keys order them but from no seat. The automation seats itself at
     * the ship's own Helm and Tactical consoles on the next tick and fights through the station pipeline;
     * {@code inspect combat <ship>} reads it.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> engageCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> rulesArg =
                Commands.argument("rules", StringArgumentType.word())
                        .suggests((ctx, builder) -> builder.suggest("hostile").suggest("all").suggest("pursue-")
                                .buildFuture())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.engage(handle, actorFor(ctx), StringArgumentType.getString(ctx, "mode"),
                                    StringArgumentType.getString(ctx, "rules"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, String> modeArg =
                Commands.argument("mode", StringArgumentType.word())
                        .suggests((ctx, builder) -> builder.suggest("on").suggest("off").buildFuture())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.engage(handle, actorFor(ctx), StringArgumentType.getString(ctx, "mode"),
                                    "hostile");
                        }))
                        .then(rulesArg);
        return Commands.literal("engage").then(shipArgument("ship", modeArg));
    }

    /**
     * {@code crew <ship> <verb> [arguments]}: enlists, dismisses, suspends or resumes a crew actor in ADR-0112's
     * shared crew framework, or posts or cancels an order on its board. The framework decides what the crew then
     * does, through the station pipeline; {@code inspect crew} shows why.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> crewCommands() {
        return Commands.literal("crew").then(Commands.argument("ship", StringArgumentType.word())
                .then(Commands.argument("request", StringArgumentType.greedyString())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.crew(handle, StringArgumentType.getString(ctx, "request"));
                        }))));
    }

    /**
     * {@code status reset <ship>}: returns a ship's ADR-0121 combat status to a fresh, operational record.
     * {@code inspect status} reads it.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> statusCommands() {
        return Commands.literal("status").then(Commands.literal("reset").then(shipTerminal((ctx, gateway, handle) ->
                gateway.combatStatusReset(handle))));
    }

    /**
     * {@code tractor <ship> <emitter> <hold|pull|push|release|tow|dock> [boresight|designated]},
     * {@code tractor <ship> <emitter> strength <permille>} (ADR-0072) and
     * {@code tractor <ship> <emitter> length <metres>}, a TOW beam's tether (ADR-0081).
     *
     * <p>Like {@code fire}, this does not call the tractor system. It seats the invoking actor at the
     * ship's own Tactical station with a server-origin seat, takes that station's lease, and submits the
     * envelope a console would, so the production bus and {@code TractorModeHandler} decide it. The
     * aim defaults to boresight; whether an engage latched is decided a tick later and read with
     * {@code inspect tractor}.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> tractorCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> aimArg =
                Commands.argument("aim", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.tractorMode(handle, actorFor(ctx), componentArg(ctx, "emitter"),
                                    StringArgumentType.getString(ctx, "mode"),
                                    StringArgumentType.getString(ctx, "aim"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, String> modeArg =
                Commands.argument("mode", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.tractorMode(handle, actorFor(ctx), componentArg(ctx, "emitter"),
                                    StringArgumentType.getString(ctx, "mode"), "boresight");
                        }))
                        .then(aimArg);
        RequiredArgumentBuilder<CommandSourceStack, Integer> permilleArg =
                Commands.argument("permille", IntegerArgumentType.integer(100, 1000))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.tractorStrength(handle, actorFor(ctx), componentArg(ctx, "emitter"),
                                    IntegerArgumentType.getInteger(ctx, "permille"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Double> metresArg =
                Commands.argument("metres", DoubleArgumentType.doubleArg(0.1, 300.0))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.tractorLength(handle, actorFor(ctx), componentArg(ctx, "emitter"),
                                    DoubleArgumentType.getDouble(ctx, "metres"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> emitterArg =
                Commands.argument("emitter", LongArgumentType.longArg(1))
                        .then(Commands.literal("strength").then(permilleArg))
                        .then(Commands.literal("length").then(metresArg))
                        .then(modeArg);
        return Commands.literal("tractor").then(shipArgument("ship", emitterArg));
    }

    /**
     * {@code door <ship> <door> <open|close|automatic>}: the Damage Control counterpart of
     * {@code fire}, through the same server-origin seat and the shipped door handler.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> doorCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> commandArg =
                Commands.argument("command", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.door(handle, actorFor(ctx), componentArg(ctx, "door"),
                                    StringArgumentType.getString(ctx, "command"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> doorArg =
                Commands.argument("door", LongArgumentType.longArg(1)).then(commandArg);
        return Commands.literal("door").then(shipArgument("ship", doorArg));
    }

    // -----------------------------------------------------------------
    // airlock
    // -----------------------------------------------------------------

    /**
     * {@code airlock cycle <ship> <controller> <interior|exterior>} and
     * {@code airlock override <ship> <door>}.
     *
     * <p>Both call the subsystem directly rather than submitting to the station bus, so they skip
     * the whole ADR-0018 pipeline including its audit — see {@code DevCommandGateway#airlockCycle}
     * for the list. The interlock, the pump's watts, the conservation and the revision-fenced
     * commit below that boundary are the production path.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> airlockCommands() {
        RequiredArgumentBuilder<CommandSourceStack, String> sideArg =
                Commands.argument("side", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.airlockCycle(
                                    handle,
                                    componentArg(ctx, "controller"),
                                    StringArgumentType.getString(ctx, "side"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> controllerArg =
                Commands.argument("controller", LongArgumentType.longArg(1)).then(sideArg);
        LiteralArgumentBuilder<CommandSourceStack> cycle =
                Commands.literal("cycle").then(shipArgument("ship", controllerArg));

        RequiredArgumentBuilder<CommandSourceStack, Long> doorArg =
                Commands.argument("door", LongArgumentType.longArg(1))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.airlockOverride(handle, componentArg(ctx, "door"));
                        }));
        LiteralArgumentBuilder<CommandSourceStack> override =
                Commands.literal("override").then(shipArgument("ship", doorArg));

        return Commands.literal("airlock").then(cycle).then(override);
    }

    // -----------------------------------------------------------------
    // power
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> powerCommands() {
        RequiredArgumentBuilder<CommandSourceStack, Boolean> closedArg =
                Commands.argument("closed", BoolArgumentType.bool())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.setBreaker(
                                    handle,
                                    actorFor(ctx),
                                    componentArg(ctx, "component"),
                                    BoolArgumentType.getBool(ctx, "closed"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> breakerComponentArg =
                Commands.argument("component", LongArgumentType.longArg(1)).then(closedArg);
        LiteralArgumentBuilder<CommandSourceStack> breaker =
                Commands.literal("breaker").then(shipArgument("ship", breakerComponentArg));

        RequiredArgumentBuilder<CommandSourceStack, String> priorityValueArg =
                Commands.argument("priority", StringArgumentType.word())
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.setPriority(
                                    handle,
                                    actorFor(ctx),
                                    componentArg(ctx, "component"),
                                    priorityArg(ctx, "priority"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> priorityComponentArg =
                Commands.argument("component", LongArgumentType.longArg(1)).then(priorityValueArg);
        LiteralArgumentBuilder<CommandSourceStack> priority =
                Commands.literal("priority").then(shipArgument("ship", priorityComponentArg));

        return Commands.literal("power").then(breaker).then(priority);
    }

    // -----------------------------------------------------------------
    // reactor
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> reactorCommands() {
        RequiredArgumentBuilder<CommandSourceStack, Integer> wattsArg =
                Commands.argument("watts", IntegerArgumentType.integer(0))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.reactorSetTarget(
                                    handle, actorFor(ctx), componentArg(ctx, "reactor"),
                                    IntegerArgumentType.getInteger(ctx, "watts"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> settargetReactorArg =
                Commands.argument("reactor", LongArgumentType.longArg(1)).then(wattsArg);
        LiteralArgumentBuilder<CommandSourceStack> settarget =
                Commands.literal("settarget").then(shipArgument("ship", settargetReactorArg));

        RequiredArgumentBuilder<CommandSourceStack, Integer> permilleArg =
                Commands.argument("permille", IntegerArgumentType.integer(0, 1000))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.reactorInjectCoolingDamage(
                                    handle, componentArg(ctx, "reactor"),
                                    IntegerArgumentType.getInteger(ctx, "permille"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> injectReactorArg =
                Commands.argument("reactor", LongArgumentType.longArg(1)).then(permilleArg);
        LiteralArgumentBuilder<CommandSourceStack> injectCoolingDamage = Commands
                .literal("injectcoolingdamage")
                .then(shipArgument("ship", injectReactorArg));

        return Commands.literal("reactor")
                .then(reactorAction("scram"))
                .then(reactorAction("shutdown"))
                .then(reactorAction("restart"))
                .then(reactorAction("flushcoolant"))
                .then(settarget)
                .then(injectCoolingDamage);
    }

    private static LiteralArgumentBuilder<CommandSourceStack> reactorAction(String action) {
        RequiredArgumentBuilder<CommandSourceStack, Long> reactorArg =
                Commands.argument("reactor", LongArgumentType.longArg(1))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.reactorAction(
                                    action, handle, actorFor(ctx), componentArg(ctx, "reactor"));
                        }));
        return Commands.literal(action).then(shipArgument("ship", reactorArg));
    }

    // -----------------------------------------------------------------
    // damage
    // -----------------------------------------------------------------

    /**
     * {@code damage inject <ship> <x> <y> <z> <energy>} queues one server-only secondary blast.
     *
     * <p>The primary public gameplay path is still weapons and hazards. This developer stimulus
     * is useful when exercising a component's damaged-but-not-destroyed presentation behind its
     * real shield field; the application gateway submits a normal P7/P8 damage request and does
     * not accept a component identity or a health value.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> damageCommands() {
        RequiredArgumentBuilder<CommandSourceStack, Integer> energyArg =
                Commands.argument("energy", IntegerArgumentType.integer(1, MaterialProfile.MAX_ENERGY))
                        .executes(ctx -> runReporting(ctx, () -> damageInject(ctx)));
        RequiredArgumentBuilder<CommandSourceStack, Double> zArg =
                Commands.argument("z", DoubleArgumentType.doubleArg()).then(energyArg);
        RequiredArgumentBuilder<CommandSourceStack, Double> yArg =
                Commands.argument("y", DoubleArgumentType.doubleArg()).then(zArg);
        RequiredArgumentBuilder<CommandSourceStack, Double> xArg =
                Commands.argument("x", DoubleArgumentType.doubleArg()).then(yArg);
        return Commands.literal("damage")
                .then(Commands.literal("inject").then(shipArgument("ship", xArg)));
    }

    private static String damageInject(CommandContext<CommandSourceStack> ctx) {
        DevCommandGateway gateway = requireGateway();
        ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
        WorldPoint impact = new WorldPoint(
                DoubleArgumentType.getDouble(ctx, "x"),
                DoubleArgumentType.getDouble(ctx, "y"),
                DoubleArgumentType.getDouble(ctx, "z"));
        return gateway.damageHit(handle, impact, IntegerArgumentType.getInteger(ctx, "energy"));
    }

    // -----------------------------------------------------------------
    // shield
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> shieldCommands() {
        // The two trailing arguments are optional by being deeper nodes on the same branch, so
        // `shield hit <ship> <x> <y> <z>` still works and `... <energy> <frequency>` refines it.
        RequiredArgumentBuilder<CommandSourceStack, Integer> frequencyArg =
                Commands.argument("frequency", IntegerArgumentType.integer(
                                ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ,
                                ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ))
                        .executes(ctx -> runReporting(ctx, () -> shieldHit(
                                ctx,
                                OptionalInt.of(IntegerArgumentType.getInteger(ctx, "energy")),
                                OptionalInt.of(
                                        IntegerArgumentType.getInteger(ctx, "frequency")))));
        RequiredArgumentBuilder<CommandSourceStack, Integer> energyArg =
                Commands.argument("energy", IntegerArgumentType.integer(0))
                        .executes(ctx -> runReporting(ctx, () -> shieldHit(
                                ctx,
                                OptionalInt.of(IntegerArgumentType.getInteger(ctx, "energy")),
                                OptionalInt.empty())))
                        .then(frequencyArg);
        RequiredArgumentBuilder<CommandSourceStack, Double> zArg =
                Commands.argument("z", DoubleArgumentType.doubleArg())
                        .executes(ctx -> runReporting(ctx, () ->
                                shieldHit(ctx, OptionalInt.empty(), OptionalInt.empty())))
                        .then(energyArg);
        RequiredArgumentBuilder<CommandSourceStack, Double> yArg =
                Commands.argument("y", DoubleArgumentType.doubleArg()).then(zArg);
        RequiredArgumentBuilder<CommandSourceStack, Double> xArg =
                Commands.argument("x", DoubleArgumentType.doubleArg()).then(yArg);
        LiteralArgumentBuilder<CommandSourceStack> hit =
                Commands.literal("hit").then(shipArgument("ship", xArg));

        return Commands.literal("shield").then(hit).then(shieldShowCommand());
    }

    /**
     * {@code shield show [<weapon>|all] [<energy 0..1>] [<ship>]} and {@code shield show stop [<ship>]}: each
     * weapon's hit drawn on a ship's shield, on the side facing the caller, about four seconds apart, so its look
     * can be judged without flying a battle. A picture only: the real hits' packets to the real hits' audience,
     * and nothing on the server changes. With no ship, the ship whose hull is nearest the caller.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> shieldShowCommand() {
        RequiredArgumentBuilder<CommandSourceStack, String> shipArg = Commands
                .argument("ship", StringArgumentType.word())
                .suggests((ctx, builder) -> {
                    builder.suggest("here");
                    return builder.buildFuture();
                })
                .executes(ctx -> runReporting(ctx, () -> shieldShow(ctx, true, true, true)));
        RequiredArgumentBuilder<CommandSourceStack, Double> energyArg =
                Commands.argument("energy", DoubleArgumentType.doubleArg(0.0, 1.0))
                        .executes(ctx -> runReporting(ctx, () -> shieldShow(ctx, true, true, false)))
                        .then(shipArg);
        RequiredArgumentBuilder<CommandSourceStack, String> weaponArg =
                Commands.argument("weapon", StringArgumentType.word())
                        .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(ShieldShow.words().stream()
                                .filter(word -> !ShieldShow.STOP.equals(word)), builder))
                        .executes(ctx -> runReporting(ctx, () -> shieldShow(ctx, true, false, false)))
                        .then(energyArg);
        LiteralArgumentBuilder<CommandSourceStack> stop = Commands.literal(ShieldShow.STOP)
                .executes(ctx -> runReporting(ctx, () -> requireGateway().shieldShowStop(Optional.empty())))
                .then(Commands.argument("ship", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            builder.suggest("here");
                            return builder.buildFuture();
                        })
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            return gateway.shieldShowStop(Optional.of(resolveShipArgument(ctx, gateway, "ship")));
                        })));
        return Commands.literal("show")
                .executes(ctx -> runReporting(ctx, () -> shieldShow(ctx, false, false, false)))
                .then(stop)
                .then(weaponArg);
    }

    private static String shieldShow(
            CommandContext<CommandSourceStack> ctx, boolean hasWeapon, boolean hasEnergy, boolean hasShip) {
        DevCommandGateway gateway = requireGateway();
        List<ShieldShow.Step> steps = ShieldShow.stepsFor(hasWeapon
                ? Optional.of(StringArgumentType.getString(ctx, "weapon")) : Optional.empty());
        OptionalDouble energy = hasEnergy
                ? OptionalDouble.of(DoubleArgumentType.getDouble(ctx, "energy")) : OptionalDouble.empty();
        Optional<ShipHandle> ship = hasShip
                ? Optional.of(resolveShipArgument(ctx, gateway, "ship")) : Optional.empty();
        return gateway.shieldShow(ship, steps, energy, new ShowCaller(ctx.getSource()));
    }

    /**
     * The caller of a {@code shield show}: a player is followed as she moves and told each weapon on her action
     * bar; the console, or a command block, stays where it ran and is told in its own output.
     */
    private static final class ShowCaller implements ShieldShow.Caller {

        private final CommandSourceStack source;
        private final MinecraftServer server;
        private final UUID player;
        private DimensionKey dimension;
        private WorldPoint position;

        ShowCaller(CommandSourceStack source) {
            this.source = source;
            this.server = source.getServer();
            this.player = source.getEntity() instanceof ServerPlayer caller ? caller.getUUID() : null;
            Vec3 at = source.getPosition();
            // A source with no level (a harness) stands where the console's filler dimension says.
            ResourceLocation id = source.getLevel() == null ? null : source.getLevel().dimension().location();
            this.dimension = id == null ? UNUSED_DIMENSION : new DimensionKey(id.getNamespace(), id.getPath());
            this.position = new WorldPoint(at.x, at.y, at.z);
        }

        private ServerPlayer online() {
            return player == null || server == null ? null : server.getPlayerList().getPlayer(player);
        }

        private void refresh() {
            ServerPlayer now = online();
            if (now != null) {
                ResourceLocation id = now.level().dimension().location();
                dimension = new DimensionKey(id.getNamespace(), id.getPath());
                position = new WorldPoint(now.getX(), now.getY(), now.getZ());
            }
        }

        @Override
        public DimensionKey dimension() {
            refresh();
            return dimension;
        }

        @Override
        public WorldPoint position() {
            refresh();
            return position;
        }

        @Override
        public void announce(String line) {
            if (player == null) {
                source.sendSystemMessage(Component.literal(line));
                return;
            }
            ServerPlayer now = online();
            if (now != null) {
                now.displayClientMessage(Component.literal(line), true);
            }
        }
    }

    private static String shieldHit(
            CommandContext<CommandSourceStack> ctx,
            OptionalInt energy,
            OptionalInt frequency) {
        DevCommandGateway gateway = requireGateway();
        ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
        WorldPoint impact = new WorldPoint(
                DoubleArgumentType.getDouble(ctx, "x"),
                DoubleArgumentType.getDouble(ctx, "y"),
                DoubleArgumentType.getDouble(ctx, "z"));
        return gateway.shieldHit(handle, impact, energy, frequency);
    }

    // -----------------------------------------------------------------
    // propulsion
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> propulsionCommands() {
        RequiredArgumentBuilder<CommandSourceStack, Double> fractionArg =
                Commands.argument("fraction", DoubleArgumentType.doubleArg(0.0, 1.0))
                        .executes(ctx -> runReporting(ctx, () -> {
                            DevCommandGateway gateway = requireGateway();
                            ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                            return gateway.propulsionSetPowerFraction(
                                    handle.ship(), componentArg(ctx, "actuator"),
                                    DoubleArgumentType.getDouble(ctx, "fraction"));
                        }));
        RequiredArgumentBuilder<CommandSourceStack, Long> actuatorArg =
                Commands.argument("actuator", LongArgumentType.longArg(1)).then(fractionArg);
        LiteralArgumentBuilder<CommandSourceStack> setPowerFraction = Commands
                .literal("setpowerfraction")
                .then(shipArgument("ship", actuatorArg));

        return Commands.literal("propulsion").then(setPowerFraction);
    }

    // -----------------------------------------------------------------
    // smoke
    // -----------------------------------------------------------------

    private static LiteralArgumentBuilder<CommandSourceStack> smokeCommands() {
        return Commands.literal("smoke")
                .then(Commands.literal("run").then(shipTerminalRaw((ctx, gateway, handle) -> {
                    SmokeReport report = gateway.smokeRun(handle, actorFor(ctx));
                    CommandSourceStack source = ctx.getSource();
                    for (SmokeCheckLine check : report.checks()) {
                        source.sendSuccess(() -> Component.literal(check.text()), false);
                    }
                    Component summary = Component.literal("smoke run on " + handle + ": "
                            + report.passedCount() + "/" + report.checks().size() + " passed");
                    if (report.allPassed()) {
                        source.sendSuccess(() -> summary, false);
                    } else {
                        source.sendFailure(summary);
                    }
                    return report.passedCount();
                })));
    }

    // -----------------------------------------------------------------
    // scenario
    // -----------------------------------------------------------------

    /**
     * {@code scenario list|status|stop|<name> [ship <id>] [<count>]|<name> [ship <id>] <x> <y> <z> [<count>]|<name>
     * cast [<role>=<ship> ...] [at <x> <y> <z>]|<name> start|status|stop}.
     *
     * <p>A scenario that gives the player a ship to command ({@code sandbox}, {@code fleet}) asks a
     * player who names none which one is theirs, in a picker, and starts when they choose
     * (ADR-0074); {@code ship <id>} names it and skips the picker. A scenario that casts its ships in roles
     * ({@code tow}, {@code capture}, {@code dogfight}) asks which ship plays each in the cast picker instead
     * (ADR-0138), and {@code cast} names them and skips it. The console gets the defaults.
     *
     * <p>A player's {@code scenario <name>} is the one-command experience: the arena is surveyed
     * beside them and they become its observer. From the console the arena is surveyed beside the
     * named position and nobody is moved. A number after the name — {@code scenario fleet 5} — is
     * the scenario's own size, such as how many enemy ships it fields; a scenario that takes none
     * refuses it. One number alone is that size; three are a position. A staged scenario ({@code fleet})
     * waits after it is built for {@code scenario fleet start}.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> scenarioCommands() {
        RequiredArgumentBuilder<CommandSourceStack, Integer> countArg =
                Commands.argument("count", IntegerArgumentType.integer(1))
                        .executes(ctx -> runLines(ctx, () -> startScenarioAt(ctx,
                                OptionalInt.of(IntegerArgumentType.getInteger(ctx, "count")))));
        RequiredArgumentBuilder<CommandSourceStack, Integer> zArg =
                Commands.argument("z", IntegerArgumentType.integer())
                        .executes(ctx -> runLines(ctx, () -> startScenarioAt(ctx, OptionalInt.empty())))
                        .then(countArg);
        RequiredArgumentBuilder<CommandSourceStack, String> name =
                Commands.argument("name", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            DevCommandBridge.gateway().ifPresent(gateway ->
                                    gateway.scenarioNames().forEach(builder::suggest));
                            return builder.buildFuture();
                        })
                        .executes(ctx -> runLines(ctx, () -> startScenarioHere(ctx, OptionalInt.empty())))
                        // A staged scenario's own verbs: "scenario fleet start|status|stop". A literal
                        // beats the number argument beside it, so "scenario fleet 5" still stages five.
                        .then(Commands.literal("start").executes(ctx -> runLines(ctx, () -> requireGateway()
                                .scenarioStartStaged(StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("status").executes(ctx -> runLines(ctx, () -> requireGateway()
                                .scenarioStatus(StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.literal("stop").executes(ctx -> runLines(ctx, () -> requireGateway()
                                .scenarioStop(StringArgumentType.getString(ctx, "name")))))
                        .then(Commands.argument("x", IntegerArgumentType.integer())
                                // One number alone is the scenario's size: "scenario fleet 5".
                                .executes(ctx -> runLines(ctx, () -> startScenarioHere(ctx,
                                        OptionalInt.of(IntegerArgumentType.getInteger(ctx, "x")))))
                                // "scenario warp 5 watch": that many ships, seen from outside.
                                .then(Commands.literal("watch").executes(ctx -> runLines(ctx, () -> watchScenario(ctx,
                                        OptionalInt.of(IntegerArgumentType.getInteger(ctx, "x"))))))
                                .then(Commands.argument("y", IntegerArgumentType.integer()).then(zArg)))
                        // "scenario warp watch [5]": the scenario's other half, seen from outside. Any number reaches
                        // the scenario, which refuses one out of its range with a sentence of its own.
                        .then(Commands.literal("watch")
                                .executes(ctx -> runLines(ctx, () -> watchScenario(ctx, OptionalInt.empty())))
                                .then(Commands.argument("count", IntegerArgumentType.integer())
                                        .executes(ctx -> runLines(ctx, () -> watchScenario(ctx,
                                                OptionalInt.of(IntegerArgumentType.getInteger(ctx, "count")))))))
                        // ADR-0074: "scenario sandbox ship endeavour [...]" names the ship to command and
                        // skips the picker, for scripts and for a console that has nobody to ask.
                        .then(Commands.literal("ship").then(shipArgument()))
                        // ADR-0138: "scenario tow cast tower=endeavour [...] [at x y z]" names the cast and skips
                        // the cast picker; a bare "cast" is every role's default.
                        .then(Commands.literal("cast")
                                .executes(ctx -> runLines(ctx, () -> startCast(ctx, "")))
                                .then(Commands.argument("assignments", StringArgumentType.greedyString())
                                        .suggests((ctx, builder) -> castSuggestions(
                                                StringArgumentType.getString(ctx, "name"), builder))
                                        .executes(ctx -> runLines(ctx, () -> startCast(ctx,
                                                StringArgumentType.getString(ctx, "assignments"))))));
        name.then(Commands.literal("board").then(Commands.argument("number", IntegerArgumentType.integer(1, 6))
                .executes(ctx -> runLines(ctx, () -> {
                    ServerPlayer player = ctx.getSource().getPlayer();
                    if (player == null || player.isPassenger()) {
                        throw new DevCommandGatewayException("stand up first and run board as a player");
                    }
                    return requireGateway().scenarioBoard(StringArgumentType.getString(ctx, "name"),
                            player.getUUID(), IntegerArgumentType.getInteger(ctx, "number"));
                }))));
        // Tractor v2: "scenario tractor towline|pushoff|bringin [watch]", words of the tree all the way, so that the
        // client's film picker (the = key with no beam to watch) can tell from the tree it was sent who may start one.
        LiteralArgumentBuilder<CommandSourceStack> tractorFilms = Commands.literal("tractor");
        for (String film : List.of("towline", "pushoff", "bringin")) {
            tractorFilms.then(Commands.literal(film)
                    .executes(ctx -> runLines(ctx, () -> startScenarioHere(ctx, film, OptionalInt.empty(),
                            Optional.empty())))
                    .then(Commands.literal("watch").executes(ctx -> runLines(ctx, () -> watchScenario(ctx, film,
                            OptionalInt.empty())))));
        }
        // ADR-0196: "scenario halcyon-fighter dogfight" picks the flight style she starts in; 1 to 3 does as well.
        String fighter = "halcyon-fighter";
        LiteralArgumentBuilder<CommandSourceStack> fighterStyles = Commands.literal(fighter)
                .executes(ctx -> runLines(ctx, () -> startScenarioHere(ctx, fighter, OptionalInt.empty(),
                        Optional.empty())))
                .then(Commands.literal("stop").executes(ctx -> runLines(ctx,
                        () -> requireGateway().scenarioStop(fighter))))
                .then(Commands.argument("style", IntegerArgumentType.integer(1, 3)).executes(ctx -> runLines(ctx,
                        () -> startScenarioHere(ctx, fighter,
                                OptionalInt.of(IntegerArgumentType.getInteger(ctx, "style")), Optional.empty()))));
        List<String> styles = List.of("arcade", "simlite", "dogfight");
        for (int i = 0; i < styles.size(); i++) {
            OptionalInt number = OptionalInt.of(i + 1);
            fighterStyles.then(Commands.literal(styles.get(i)).executes(ctx -> runLines(ctx,
                    () -> startScenarioHere(ctx, fighter, number, Optional.empty()))));
        }
        return Commands.literal("scenario")
                .then(Commands.literal("list").executes(ctx -> runLines(ctx, () -> requireGateway().scenarioList())))
                .then(tractorFilms)
                .then(fighterStyles)
                .then(Commands.literal("status").executes(ctx -> runLines(ctx,
                        () -> requireGateway().scenarioStatus())))
                .then(Commands.literal("stop").executes(ctx -> runLines(ctx, () -> requireGateway().scenarioStop())))
                .then(name);
    }

    private static List<String> watchScenario(CommandContext<CommandSourceStack> ctx, OptionalInt size) {
        return watchScenario(ctx, StringArgumentType.getString(ctx, "name"), size);
    }

    private static List<String> watchScenario(CommandContext<CommandSourceStack> ctx, String scenario,
            OptionalInt size) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            throw new DevCommandGatewayException("only a player can watch");
        }
        return requireGateway().scenarioStart(scenario + "-watch", dimensionOf(ctx),
                new WorldPoint(player.getX(), player.getY(), player.getZ()), player.getYRot(),
                Optional.of(player.getUUID()), size);
    }

    private static List<String> startScenarioAt(CommandContext<CommandSourceStack> ctx, OptionalInt size) {
        return requireGateway().scenarioStart(StringArgumentType.getString(ctx, "name"), dimensionOf(ctx),
                new WorldPoint(IntegerArgumentType.getInteger(ctx, "x") + 0.5, IntegerArgumentType.getInteger(ctx, "y"),
                        IntegerArgumentType.getInteger(ctx, "z") + 0.5),
                0.0f, Optional.empty(), size);
    }

    /**
     * {@code ship <id> [<count>] | ship <id> <x> <y> <z> [<count>]}, after a scenario's name: the
     * same starts as without it, with the ship to command named.
     */
    private static RequiredArgumentBuilder<CommandSourceStack, String> shipArgument() {
        RequiredArgumentBuilder<CommandSourceStack, Integer> count =
                Commands.argument("shipcount", IntegerArgumentType.integer(1))
                        .executes(ctx -> runLines(ctx, () -> startShipAt(ctx,
                                OptionalInt.of(IntegerArgumentType.getInteger(ctx, "shipcount")))));
        RequiredArgumentBuilder<CommandSourceStack, Integer> z =
                Commands.argument("sz", IntegerArgumentType.integer())
                        .executes(ctx -> runLines(ctx, () -> startShipAt(ctx, OptionalInt.empty())))
                        .then(count);
        return Commands.argument("ship", StringArgumentType.word())
                .suggests((ctx, builder) -> {
                    DevCommandBridge.gateway().ifPresent(gateway -> gateway
                            .scenarioShips(StringArgumentType.getString(ctx, "name"))
                            .forEach(option -> builder.suggest(option.id())));
                    return builder.buildFuture();
                })
                .executes(ctx -> runLines(ctx, () -> startScenarioHere(ctx, OptionalInt.empty(),
                        Optional.of(StringArgumentType.getString(ctx, "ship")))))
                .then(Commands.argument("sx", IntegerArgumentType.integer())
                        .executes(ctx -> runLines(ctx, () -> startScenarioHere(ctx,
                                OptionalInt.of(IntegerArgumentType.getInteger(ctx, "sx")),
                                Optional.of(StringArgumentType.getString(ctx, "ship")))))
                        .then(Commands.argument("sy", IntegerArgumentType.integer()).then(z)));
    }

    /**
     * {@code scenario <name> cast [<role>=<ship> ...] [at <x> <y> <z>]} (ADR-0138): the start with its cast named,
     * every role left out at its default. A player stages it where they stand unless {@code at} says otherwise; the
     * console must say {@code at}.
     */
    private static List<String> startCast(CommandContext<CommandSourceStack> ctx, String assignments) {
        String scenario = StringArgumentType.getString(ctx, "name");
        ScenarioCastArguments.Parsed parsed = ScenarioCastArguments.parse(assignments);
        ServerPlayer player = ctx.getSource().getPlayer();
        DevCommandGateway gateway = requireGateway();
        if (parsed.at().isPresent()) {
            int[] at = parsed.at().orElseThrow();
            return gateway.scenarioStart(scenario, dimensionOf(ctx), new WorldPoint(at[0] + 0.5, at[1], at[2] + 0.5),
                    0.0f, Optional.ofNullable(player).map(ServerPlayer::getUUID), OptionalInt.empty(),
                    Optional.empty(), parsed.cast());
        }
        if (player == null) {
            throw new DevCommandGatewayException("from the console, name where to stage it: /voidcraftdev scenario "
                    + scenario + " cast [<role>=<ship> ...] at <x> <y> <z>");
        }
        Vec3 position = player.position();
        return gateway.scenarioStart(scenario, dimensionOf(ctx), new WorldPoint(position.x, position.y, position.z),
                player.getYRot(), Optional.of(player.getUUID()), OptionalInt.empty(), Optional.empty(),
                parsed.cast());
    }

    /**
     * Completes the token being typed after {@code cast}: {@code <role>=} for each role not yet cast, then that
     * role's {@code <role>=<ship>}, and {@code at}.
     */
    private static java.util.concurrent.CompletableFuture<com.mojang.brigadier.suggestion.Suggestions>
            castSuggestions(String scenario, com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        Optional<DevCommandGateway> gateway = DevCommandBridge.gateway();
        if (gateway.isEmpty()) {
            return builder.buildFuture();
        }
        String typed = builder.getRemaining();
        int last = typed.lastIndexOf(' ');
        String done = last < 0 ? "" : typed.substring(0, last);
        String current = last < 0 ? typed : typed.substring(last + 1);
        com.mojang.brigadier.suggestion.SuggestionsBuilder token = builder.createOffset(builder.getStart() + last + 1);
        java.util.Set<String> cast = new java.util.HashSet<>();
        for (String each : done.split("\\s+")) {
            int equals = each.indexOf('=');
            if (equals > 0) {
                cast.add(each.substring(0, equals));
            }
        }
        for (ScenarioRoleOption role : gateway.orElseThrow().scenarioRoles(scenario)) {
            if (cast.contains(role.id())) {
                continue;
            }
            String prefix = role.id() + "=";
            if (current.startsWith(prefix)) {
                for (ScenarioShipOption ship : role.options()) {
                    if ((prefix + ship.id()).startsWith(current)) {
                        token.suggest(prefix + ship.id());
                    }
                }
            } else if (prefix.startsWith(current)) {
                token.suggest(prefix);
            }
        }
        if (!done.contains("at") && "at".startsWith(current)) {
            token.suggest("at");
        }
        return token.buildFuture();
    }

    private static List<String> startShipAt(CommandContext<CommandSourceStack> ctx, OptionalInt size) {
        return requireGateway().scenarioStart(StringArgumentType.getString(ctx, "name"), dimensionOf(ctx),
                new WorldPoint(IntegerArgumentType.getInteger(ctx, "sx") + 0.5,
                        IntegerArgumentType.getInteger(ctx, "sy"), IntegerArgumentType.getInteger(ctx, "sz") + 0.5),
                0.0f, Optional.empty(), size, Optional.of(StringArgumentType.getString(ctx, "ship")));
    }

    // -----------------------------------------------------------------
    // hangar
    // -----------------------------------------------------------------

    /**
     * {@code hangar status} and {@code hangar launch|board|recover|pod <bay>} (ADR-0076).
     *
     * <p>A bay is numbered as {@code status} lists it. The command's own permission stands in for a
     * hangar console's reach; every other check a console makes — the carrier's state, the bay's, the
     * door, the launch site, the recovery preconditions — is the hangar service's. {@code board} moves
     * the player who typed it aboard once the shuttle is ready, so it refuses from the console.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> hangarCommands() {
        LiteralArgumentBuilder<CommandSourceStack> hangar = Commands.literal("hangar")
                .then(Commands.literal("status").executes(ctx -> runLines(ctx, () -> requireGateway().hangarStatus())));
        for (String action : List.of("launch", "board", "recover", "pod")) {
            hangar.then(Commands.literal(action).then(Commands.argument("bay", IntegerArgumentType.integer(1))
                    .executes(ctx -> runLines(ctx, () -> {
                        ServerPlayer player = ctx.getSource().getPlayer();
                        return requireGateway().hangarAct(IntegerArgumentType.getInteger(ctx, "bay"), action,
                                player == null ? Optional.empty() : Optional.of(player.getUUID()));
                    }))));
        }
        return hangar;
    }

    // -----------------------------------------------------------------
    // timescale
    // -----------------------------------------------------------------

    /**
     * {@code timescale [<scale>|reset]}: ADR-0059's developer slow motion. The scale is taken as a
     * word rather than a double so {@code 0.1} reaches the parser as the text typed, not as the
     * nearest binary fraction.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> timescaleCommands() {
        return Commands.literal("timescale")
                .executes(ctx -> runLines(ctx, () -> requireGateway().timescale()))
                .then(Commands.literal("reset").executes(ctx -> runLines(ctx,
                        () -> requireGateway().resetTimescale())))
                .then(Commands.argument("scale", StringArgumentType.word())
                        .suggests((ctx, builder) -> {
                            for (String value : List.of("0.1", "0.25", "0.5", "1")) {
                                builder.suggest(value);
                            }
                            return builder.buildFuture();
                        })
                        .executes(ctx -> runLines(ctx, () -> requireGateway().setTimescale(
                                StringArgumentType.getString(ctx, "scale")))));
    }

    /** The longest stall {@code stall} will hold the server thread for. */
    private static final int MAX_STALL_MILLIS = 30_000;

    /**
     * {@code stall <ms>}: Issue #599's server-lag probe. Holds the server thread asleep for that long, as a
     * chunk-generation burst, an autosave or a garbage collection would, while Valkyrien Skies' physics thread
     * (not synchronized to the game thread in its default configuration) keeps stepping every ship. It is how
     * {@code scripts/ship-launch-repro.sh} makes a hitch at a chosen moment instead of waiting for one.
     */
    private static LiteralArgumentBuilder<CommandSourceStack> stallCommands() {
        return Commands.literal("stall")
                .then(Commands.argument("millis", IntegerArgumentType.integer(1, MAX_STALL_MILLIS))
                        .executes(ctx -> runLines(ctx, () -> {
                            int millis = IntegerArgumentType.getInteger(ctx, "millis");
                            long started = System.nanoTime();
                            try {
                                Thread.sleep(millis);
                            } catch (InterruptedException interrupted) {
                                Thread.currentThread().interrupt();
                            }
                            long held = (System.nanoTime() - started) / 1_000_000L;
                            LOGGER.warn("Issue #599 stall: the server thread was held for {} ms on request", held);
                            return List.of("held the server thread for " + held + " ms");
                        })));
    }

    private static List<String> startScenarioHere(CommandContext<CommandSourceStack> ctx, OptionalInt size) {
        return startScenarioHere(ctx, size, Optional.empty());
    }

    /**
     * A player's start. When the scenario offers ships to command and the player named none, this
     * asks them which is theirs (ADR-0074) instead of starting: the picker holds the request and
     * starts it when they choose.
     */
    private static List<String> startScenarioHere(CommandContext<CommandSourceStack> ctx, OptionalInt size,
            Optional<String> ship) {
        return startScenarioHere(ctx, StringArgumentType.getString(ctx, "name"), size, ship);
    }

    private static List<String> startScenarioHere(CommandContext<CommandSourceStack> ctx, String scenario,
            OptionalInt size, Optional<String> ship) {
        ServerPlayer player = ctx.getSource().getPlayer();
        if (player == null) {
            throw new DevCommandGatewayException("from the console, name where to stage it: "
                    + "/voidcraftdev scenario " + scenario + " <x> <y> <z> [<count>]");
        }
        Vec3 position = player.position();
        WorldPoint origin = new WorldPoint(position.x, position.y, position.z);
        DevCommandGateway gateway = requireGateway();
        if (ship.isEmpty()) {
            // A scenario still going refuses before a picker opens, not after the player has chosen in it.
            Optional<String> refused = gateway.scenarioStartRefusal(scenario);
            if (refused.isPresent()) {
                throw new DevCommandGatewayException(refused.get());
            }
            // ADR-0138: a scenario that casts its ships asks which ship plays each part.
            List<ScenarioRoleOption> roles = gateway.scenarioRoles(scenario);
            if (!roles.isEmpty()) {
                List<ScenarioRoleOption> shown = roles.subList(0, Math.min(roles.size(),
                        ScenarioCastSession.MAX_ROLES)).stream()
                        .map(role -> new ScenarioRoleOption(role.id(), role.label(), role.options().subList(0,
                                Math.min(role.options().size(), ScenarioCastSession.MAX_OPTIONS))))
                        .toList();
                player.openMenu(ScenarioCastMenu.factory(new ScenarioCastSession(scenario,
                        scenario.toUpperCase(java.util.Locale.ROOT), dimensionOf(ctx), origin, player.getYRot(), size,
                        shown, player.getServer().getTickCount())));
                return List.of("Choose the ship for each part, or name them: /voidcraftdev scenario " + scenario
                        + " cast " + String.join(" ", shown.stream().map(role -> role.id() + "=<" + String.join("|",
                                role.options().stream().map(ScenarioShipOption::id).toList()) + ">").toList()));
            }
            List<ScenarioShipOption> offered = gateway.scenarioShips(scenario);
            if (!offered.isEmpty()) {
                List<ScenarioShipOption> shown = offered.subList(0,
                        Math.min(offered.size(), ScenarioPickerSession.MAX_OPTIONS));
                player.openMenu(ScenarioPickerMenu.factory(new ScenarioPickerSession(scenario,
                        scenario.toUpperCase(java.util.Locale.ROOT), dimensionOf(ctx), origin, player.getYRot(), size,
                        shown, player.getServer().getTickCount())));
                return List.of("Choose the ship you will command ("
                        + String.join(", ", shown.stream().map(ScenarioShipOption::name).toList())
                        + "), or name it: /voidcraftdev scenario " + scenario + " ship <"
                        + String.join("|", shown.stream().map(ScenarioShipOption::id).toList()) + ">");
            }
        }
        return gateway.scenarioStart(scenario, dimensionOf(ctx), origin, player.getYRot(),
                Optional.of(player.getUUID()), size, ship);
    }

    private static int runLines(CommandContext<CommandSourceStack> ctx, Supplier<List<String>> action) {
        CommandSourceStack source = ctx.getSource();
        try {
            List<String> lines = action.get();
            for (String line : lines) {
                source.sendSuccess(() -> Component.literal(line), false);
            }
            return lines.size();
        } catch (DevCommandGatewayException refused) {
            source.sendFailure(Component.literal(refused.getMessage()));
            return 0;
        } catch (RuntimeException unexpected) {
            LOGGER.error("unexpected failure in a devcommand executor", unexpected);
            source.sendFailure(Component.literal("unexpected error: " + unexpected));
            return 0;
        }
    }

    // -----------------------------------------------------------------
    // Shared argument plumbing
    // -----------------------------------------------------------------

    private interface ShipTerminalAction {
        String run(CommandContext<CommandSourceStack> ctx, DevCommandGateway gateway, ShipHandle handle);
    }

    private interface ShipTerminalRawAction {
        int run(CommandContext<CommandSourceStack> ctx, DevCommandGateway gateway, ShipHandle handle);
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> shipTerminal(ShipTerminalAction action) {
        return Commands.argument("ship", StringArgumentType.word())
                .executes(ctx -> runReporting(ctx, () -> {
                    DevCommandGateway gateway = requireGateway();
                    ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                    return action.run(ctx, gateway, handle);
                }));
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> shipTerminalRaw(ShipTerminalRawAction action) {
        return Commands.argument("ship", StringArgumentType.word())
                .executes(ctx -> {
                    CommandSourceStack source = ctx.getSource();
                    try {
                        DevCommandGateway gateway = requireGateway();
                        ShipHandle handle = resolveShipArgument(ctx, gateway, "ship");
                        return action.run(ctx, gateway, handle);
                    } catch (DevCommandGatewayException refused) {
                        source.sendFailure(Component.literal(refused.getMessage()));
                        return 0;
                    } catch (RuntimeException unexpected) {
                        LOGGER.error("unexpected failure in a devcommand executor", unexpected);
                        source.sendFailure(Component.literal("unexpected error: " + unexpected));
                        return 0;
                    }
                });
    }

    private static RequiredArgumentBuilder<CommandSourceStack, String> shipArgument(
            String argName, com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> rest) {
        return Commands.argument(argName, StringArgumentType.word()).then(rest);
    }

    private static ShipHandle resolveHere(CommandContext<CommandSourceStack> ctx, DevCommandGateway gateway) {
        ServerPlayer player;
        try {
            player = ctx.getSource().getPlayerOrException();
        } catch (CommandSyntaxException notAPlayer) {
            throw new DevCommandGatewayException(
                    "'here' requires a player source; pass an explicit ship id from console");
        }
        Vec3 position = player.position();
        ResourceLocation dimensionId = player.level().dimension().location();
        DimensionKey dimension = new DimensionKey(dimensionId.getNamespace(), dimensionId.getPath());
        return gateway.resolveShip("here", dimension, new WorldPoint(position.x, position.y, position.z));
    }

    private static ShipHandle resolveShipArgument(
            CommandContext<CommandSourceStack> ctx, DevCommandGateway gateway, String argName) {
        String token = StringArgumentType.getString(ctx, argName);
        if ("here".equals(token)) {
            return resolveHere(ctx, gateway);
        }
        return gateway.resolveShip(token, UNUSED_DIMENSION, WorldPoint.ORIGIN);
    }

    private static ComponentKey componentArg(CommandContext<CommandSourceStack> ctx, String name) {
        return new ComponentKey(LongArgumentType.getLong(ctx, name));
    }

    private static PowerPriority priorityArg(CommandContext<CommandSourceStack> ctx, String name) {
        String word = StringArgumentType.getString(ctx, name);
        try {
            return PowerPriority.valueOf(word.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException invalid) {
            throw new DevCommandGatewayException("unknown priority '" + word + "'; expected one of "
                    + List.of(PowerPriority.values()));
        }
    }

    private static ActorKey actorFor(CommandContext<CommandSourceStack> ctx) {
        if (ctx.getSource().getEntity() instanceof ServerPlayer player) {
            return ActorKeys.fromUuid(player.getUUID());
        }
        return CONSOLE_ACTOR;
    }

    private static DevCommandGateway requireGateway() {
        return DevCommandBridge.gateway().orElseThrow(() -> new DevCommandGatewayException(
                "Voidcraft runtime is not currently composed (server starting up or shutting down)"));
    }

    private static int runReporting(CommandContext<CommandSourceStack> ctx, Supplier<String> action) {
        CommandSourceStack source = ctx.getSource();
        try {
            String message = action.get();
            source.sendSuccess(() -> Component.literal(message), false);
            return 1;
        } catch (DevCommandGatewayException refused) {
            source.sendFailure(Component.literal(refused.getMessage()));
            return 0;
        } catch (RuntimeException unexpected) {
            LOGGER.error("unexpected failure in a devcommand executor", unexpected);
            source.sendFailure(Component.literal("unexpected error: " + unexpected));
            return 0;
        }
    }
}
