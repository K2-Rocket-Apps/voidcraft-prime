package dev.voidcraft.bootstrap.mixin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import dev.voidcraft.adapter.fabric.appearance.VanillaRegistries;
import dev.voidcraft.adapter.fabric.gravity.CrewGravityServerMoves;
import dev.voidcraft.adapter.fabric.gravity.CrewMovementPackets;
import dev.voidcraft.adapter.fabric.gravity.CrewTravel;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import org.joml.Quaterniond;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The few lines between Minecraft and what is done for the crew an artificial gravity field holds, and for a hull that
 * is crossing (ADR-0079 Amendment 8): each hook is where it has to be, passes on what it is given, and does what it is
 * told. The classes behind them have tests of their own, which pass without these lines.
 */
class HeldCrewWiringTest {

    private static final String VS = "dev.voidcraft.adapter.vs.";
    private static final String FABRIC = "dev.voidcraft.adapter.fabric.gravity.";
    private static final String VS_CONFIG = "voidcraft.mixins.json";
    private static final String GRAVITY_CONFIG = "voidcraft.gravity.mixins.json";
    private static final Map<String, Class<?>> STAND_INS = Map.of(
            VS + "VsHeldCrew", StandIns.HeldCrew.class,
            VS + "VsCrossingHold", StandIns.CrossingHold.class,
            VS + "VsShipObstruction", StandIns.ShipObstruction.class,
            FABRIC + "HeldCrewTravel", StandIns.HeldTravel.class,
            FABRIC + "DeckFrame", StandIns.Frame.class);

    static {
        VanillaRegistries.bootstrap();
    }

    @BeforeEach
    void nothingCalledYet() {
        StandIns.CALLS.clear();
        StandIns.answer = false;
    }

    @AfterEach
    void nobodyCarried() {
        CrewTravel.carriedBy(player -> Optional.empty());
        CrewGravityServerMoves.clear();
    }

    private static MixinStage stage(String mixin, Class<?> on) {
        return new MixinStage(mixin, on, STAND_INS);
    }

    @Test
    void whatTheCrewDropIsHandedOver() {
        String hook = "voidcraft$carryWhatTheyDrop";
        MixinStage stage = stage(VS + "mixin.PlayerHeldCrewDropMixin", ServerPlayer.class);
        assertEquals("Player.drop RETURN", stage.placed(hook, VS_CONFIG));
        ItemEntity item = MixinStage.unmade(ItemEntity.class);
        stage.run(hook, null, false, false, stage.returning(hook, item));
        assertEquals(List.of(List.of("dropped", stage.self(), item)), StandIns.CALLS);
    }

    @Test
    void whatTheyShootIsHandedOverBeforeItsFirstTickOnTheServer() {
        String hook = "voidcraft$launchFromTheShip";
        ServerPlayer archer = MixinStage.unmade(ServerPlayer.class);
        // firstTick starts over when an in-flight projectile is loaded. Vanilla saves hasBeenShot.
        for (boolean[] when : new boolean[][] {
                {true, false, false}, {false, false, false}, {true, true, false}, {true, false, true}}) {
            StandIns.CALLS.clear();
            Level level = MixinStage.unmade(Level.class);
            MixinStage.set(level, "isClientSide", when[1]);
            MixinStage stage = stage(VS + "mixin.ProjectileHeldCrewMixin", Projectile.class)
                    .with("firstTick", when[0]).with("hasBeenShot", when[2])
                    .with("level", level).with("cachedOwner", archer);
            assertEquals("Projectile.tick HEAD", stage.placed(hook, VS_CONFIG));
            stage.run(hook, stage.callback(hook));
            assertEquals(when[0] && !when[1] && !when[2]
                    ? List.of(List.of("launched", archer, stage.self())) : List.of(), StandIns.CALLS,
                    "first tick " + when[0] + ", on a client " + when[1] + ", already shot " + when[2]);
        }
    }

    @Test
    void theCrewArePutWhereTheirShipIsOnceTheShipsHaveMoved() {
        String hook = "voidcraft$shipsMoved";
        MixinStage stage = stage(VS + "mixin.MinecraftServerShipsMovedMixin", MinecraftServer.class);
        assertEquals("MinecraftServer.tickServer TAIL", stage.placed(hook, VS_CONFIG));
        stage.run(hook, null, stage.callback(hook));
        assertEquals(List.of(List.of("shipsMoved", stage.self())), StandIns.CALLS);
    }

    @Test
    void theirPlaceOnDeckIsSavedAndLoaded() {
        MixinStage stage = stage(VS + "mixin.ServerPlayerDeckPositionMixin", ServerPlayer.class);
        CompoundTag tag = new CompoundTag();
        String saved = "voidcraft$saveTheirPlaceOnDeck";
        String loaded = "voidcraft$standThemOnDeckAgain";
        assertEquals("ServerPlayer.addAdditionalSaveData RETURN", stage.placed(saved, VS_CONFIG));
        assertEquals("ServerPlayer.readAdditionalSaveData RETURN", stage.placed(loaded, VS_CONFIG));
        stage.run(saved, tag, stage.callback(saved));
        stage.run(loaded, tag, stage.callback(loaded));
        assertEquals(List.of(List.of("save", stage.self(), tag), List.of("load", stage.self(), tag)), StandIns.CALLS);
    }

    @Test
    void aBlockIsNotPutWhereSomebodyAboardIs() {
        for (boolean inTheWay : new boolean[] {false, true}) {
            StandIns.answer = inTheWay;
            StandIns.CALLS.clear();
            MixinStage stage = stage(VS + "mixin.LevelShipObstructionMixin", Level.class);
            ServerPlayer placing = MixinStage.unmade(ServerPlayer.class);
            assertEquals(!inTheWay, stage.run("isUnobstructed", placing, Shapes.empty()));
            assertEquals(List.of(List.of("obstructed", stage.self(), placing, Shapes.empty())), StandIns.CALLS);
        }
    }

    @Test
    void aCrossingHullIsNeitherBuiltOnNorBroken() {
        BlockPos at = new BlockPos(28_000_001, 64, 12_000_000);
        for (boolean crossing : new boolean[] {false, true}) {
            StandIns.answer = crossing;
            StandIns.CALLS.clear();
            MixinStage stage = stage(VS + "mixin.LevelBlockChangeMixin", Level.class);
            String built = "voidcraft$keepACrossingHullWhole";
            assertEquals("Level.setBlock HEAD", stage.placed(built, VS_CONFIG));
            refused(crossing, stage.returning(built, null), callback -> stage.run(built, at, null, 3, 512, callback));
            String broken = "voidcraft$breakNothingOnACrossingHull";
            assertEquals("Level.destroyBlock HEAD", stage.placed(broken, VS_CONFIG));
            refused(crossing, stage.returning(broken, null),
                    callback -> stage.run(broken, at, true, null, 512, callback));
            assertEquals(List.of(List.of("holds", stage.self(), at), List.of("holds", stage.self(), at)),
                    StandIns.CALLS);
        }
    }

    @Test
    void nothingTicksOnACrossingHull() {
        for (boolean crossing : new boolean[] {false, true}) {
            StandIns.answer = crossing;
            StandIns.CALLS.clear();
            MixinStage stage = stage(VS + "mixin.ServerLevelCrossingHoldMixin", ServerLevel.class);
            for (String[] hook : new String[][] {
                    {"voidcraft$waitForTheCrossing", "ServerLevel.shouldTickBlocksAt HEAD"},
                    {"voidcraft$holdScheduledTicks", "ServerLevel.isPositionTickingWithEntitiesLoaded HEAD"}}) {
                assertEquals(hook[1], stage.placed(hook[0], VS_CONFIG));
                refused(crossing, stage.returning(hook[0], null), callback -> stage.run(hook[0], 77L, callback));
            }
            assertEquals(List.of(List.of("holds", stage.self(), 77L), List.of("holds", stage.self(), 77L)),
                    StandIns.CALLS);
        }
    }

    private static void refused(boolean expected, CallbackInfoReturnable<Object> callback,
            java.util.function.Consumer<CallbackInfoReturnable<Object>> hook) {
        hook.accept(callback);
        assertEquals(expected, callback.isCancelled());
        if (expected) {
            assertEquals(false, callback.getReturnValue());
        }
    }

    @Test
    void hungerCountsTheStepsTheyTookOnDeck() throws ReflectiveOperationException {
        String hook = "voidcraft$countOnlyTheirOwnSteps";
        MixinStage stage = stage(FABRIC + "mixin.ServerGamePacketListenerGravityMixin",
                Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl"))
                .with("voidcraft$travel", new CrewTravel());
        assertEquals("ServerGamePacketListenerImpl.handleMovePlayer INVOKE checkMovementStatistics",
                stage.placed(hook, GRAVITY_CONFIG));
        ServerPlayer walker = MixinStage.unmade(ServerPlayer.class);
        Vec3[] feet = {new Vec3(28_000_000.5, 65, 0.5)};
        CrewTravel.carriedBy(player -> player == walker
                ? Optional.of(new CrewTravel.Deck(7, Optional.of(feet[0]), new Quaterniond(), 0)) : Optional.empty());
        List<List<Object>> counted = new ArrayList<>();
        Operation<Void> check = arguments -> {
            counted.add(Arrays.asList(arguments));
            return null;
        };
        // Thirty metres a second under them, and a quarter of a block of their own.
        stage.run(hook, walker, 1.5, 0.0, 0.0, check);
        feet[0] = feet[0].add(0, 0, 0.25);
        stage.run(hook, walker, 1.5, 0.0, 0.25, check);
        assertEquals(List.of(walker, 0.0, 0.0, 0.25), counted.get(1));
    }

    @Test
    void aCorrectionSendsThemToWhereTheirShipHasThemNow() throws ReflectiveOperationException {
        ServerPlayer player = MixinStage.unmade(ServerPlayer.class);
        MinecraftServer server = MixinStage.unmade(MinecraftServer.class);
        MixinStage.set(server, "serverThread", Thread.currentThread());
        MixinStage.set(player, "server", server);
        // Half a second of flight at 30 m/s since the packet the server is answering was sent.
        Vec3 then = new Vec3(150_136, 110.5, 4_200);
        Vec3 now = new Vec3(150_151, 110.5, 4_200);
        List<Vec3> sent = new ArrayList<>();
        Operation<Void> teleport = arguments -> {
            sent.add(new Vec3((double) arguments[0], (double) arguments[1], (double) arguments[2]));
            return null;
        };
        MixinStage stage = stage(FABRIC + "mixin.ServerGamePacketListenerGravityMixin",
                Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl")).with("player", player);
        Runnable move = () -> stage.call("teleport(DDDFF)V", GRAVITY_CONFIG, teleport, then.x, then.y, then.z, 90.0F,
                0.0F);
        // Until the client has loaded her, Valkyrien Skies answers every movement packet with a move back to where the
        // packet before it had them, and so does vanilla one it does not believe.
        Operation<Void> answered = arguments -> {
            move.run();
            return null;
        };
        CrewGravityServerMoves.standingAt(one -> one == player ? Optional.of(now) : Optional.empty());
        stage.call("handleMovePlayer", GRAVITY_CONFIG, answered, (Object) null);
        assertEquals(List.of(now), sent, "carried by a ship");
        move.run();
        assertEquals(List.of(now, then), sent, "a command, a moment later: where it says");
        CrewGravityServerMoves.standingAt(one -> Optional.empty());
        stage.call("handleMovePlayer", GRAVITY_CONFIG, answered, (Object) null);
        assertEquals(List.of(now, then, then), sent, "on their own feet in the world");
    }

    @Test
    void aPositionSentToCorrectAMovementPacketIsNotACommand() throws ReflectiveOperationException {
        ServerPlayer player = MixinStage.unmade(ServerPlayer.class);
        MinecraftServer server = MixinStage.unmade(net.minecraft.server.dedicated.DedicatedServer.class);
        MixinStage.set(server, "serverThread", Thread.currentThread());
        MixinStage.set(player, "server", server);
        MixinStage stage = stage(FABRIC + "mixin.ServerGamePacketListenerGravityMixin",
                Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl")).with("player", player);
        List<Boolean> corrections = new ArrayList<>();
        CrewGravityServerMoves.listen((who, correction) -> {
            assertSame(player, who);
            corrections.add(correction);
        });
        Runnable send = () -> stage.run("voidcraft$serverMovedThePlayer", CrewMovementPackets.teleport(), null,
                new CallbackInfo("send", false));
        Operation<Void> answer = arguments -> {
            send.run();
            return null;
        };
        stage.call("handleMovePlayer", GRAVITY_CONFIG, answer, (Object) null);
        send.run();
        assertEquals(List.of(true, false), corrections);
    }

    /**
     * Vanilla's own pass over the blocks around the server's copy, with the client's answer to the move, tells a step
     * by where the copy was a tick ago. Seen live: a lift into a berry bush pricked whoever it put there.
     */
    @Test
    void whoeverTheServerMovesAboardHasTakenNoStep() throws ReflectiveOperationException {
        ServerPlayer player = MixinStage.unmade(ServerPlayer.class);
        MinecraftServer server = MixinStage.unmade(MinecraftServer.class);
        MixinStage.set(player, "server", server);
        Vec3 there = new Vec3(150_403.5, 105, 4_200.5);
        Operation<Void> teleport = arguments -> {
            MixinStage.set(player, "position", there);
            return null;
        };
        MixinStage stage = stage(FABRIC + "mixin.ServerGamePacketListenerGravityMixin",
                Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl")).with("player", player);
        for (boolean held : new boolean[] {false, true}) {
            player.xOld = 150_400.5;
            CrewGravityServerMoves.heldBy(one -> held);
            stage.call("teleport(DDDFF)V", GRAVITY_CONFIG, teleport, there.x, there.y, there.z, 0.0F, 0.0F);
            assertEquals(held ? there.x : 150_400.5, player.xOld, "held: " + held);
        }
    }

    @Test
    void aPositionPacketFromAnyTeleportOverloadResetsTheirStep() throws ReflectiveOperationException {
        ServerPlayer player = MixinStage.unmade(ServerPlayer.class);
        Vec3 there = new Vec3(150_403.5, 105, 4_200.5);
        MixinStage.set(player, "position", there);
        MixinStage stage = stage(FABRIC + "mixin.ServerGamePacketListenerGravityMixin",
                Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl")).with("player", player);
        CrewGravityServerMoves.heldBy(one -> true);
        stage.run("voidcraft$serverMovedThePlayer", MixinStage.unmade(ClientboundPlayerPositionPacket.class),
                null, new CallbackInfo("send", false));
        assertEquals(there, new Vec3(player.xOld, player.yOld, player.zOld));
    }

    @Test
    void theServersCopyOfAHeldPlayerDoesNotMoveByItself() {
        String hook = "voidcraft$heldCrewStandOnTheirDeck";
        for (boolean held : new boolean[] {false, true}) {
            StandIns.answer = held;
            StandIns.CALLS.clear();
            MixinStage stage = stage(FABRIC + "mixin.PlayerHeldCrewTravelMixin", ServerPlayer.class)
                    .with("voidcraft$heldTravel", new StandIns.HeldTravel());
            assertEquals("Player.travel HEAD", stage.placed(hook, GRAVITY_CONFIG));
            CallbackInfo callback = stage.callback(hook);
            stage.run(hook, Vec3.ZERO, callback);
            assertEquals(held, callback.isCancelled());
            assertEquals(List.of(List.of("travel", stage.self())), StandIns.CALLS);
        }
        StandIns.CALLS.clear();
        MixinStage client = stage(FABRIC + "mixin.PlayerHeldCrewTravelMixin", Player.class)
                .with("voidcraft$heldTravel", new StandIns.HeldTravel());
        CallbackInfo callback = client.callback(hook);
        client.run(hook, Vec3.ZERO, callback);
        assertFalse(callback.isCancelled(), "a client's own player");
        assertEquals(List.of(), StandIns.CALLS);
    }

    @Test
    void leavingTheGroundOnAnInvertedDeckIsJudgedBeforeVanillaTestsWorldHeight()
            throws ReflectiveOperationException {
        String hook = "voidcraft$leavingTheDeck";
        MixinStage stage = stage(FABRIC + "mixin.ServerGamePacketListenerGravityMixin",
                Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl"));
        assertEquals("ServerGamePacketListenerImpl.handleMovePlayer INVOKE onGround",
                stage.placed(hook, GRAVITY_CONFIG));
        ServerPlayer player = MixinStage.unmade(ServerPlayer.class);
        MixinStage.set(player, "position", new Vec3(4, 20, 8));
        Operation<Boolean> grounded = arguments -> true;
        Object down = CrewMovementPackets.position(4, 19.5, 8, false);
        StandIns.answer = true;
        assertEquals(false, stage.run(hook, player, grounded, down), "the deck already judged this jump");
        assertEquals(List.of(List.of("takeOff", player, new Vec3(0, -0.5, 0))), StandIns.CALLS);
        StandIns.answer = false;
        assertEquals(true, stage.run(hook, player, grounded, down), "a free player keeps vanilla's decision");
        StandIns.CALLS.clear();
        assertEquals(true, stage.run(hook, player, grounded, CrewMovementPackets.position(4, 20, 8, true)));
        assertEquals(false, stage.run(hook, player, (Operation<Boolean>) arguments -> false, down));
        assertEquals(List.of(), StandIns.CALLS);
    }

    @Test
    void theirJumpIsTurnedToTheirDeck() throws ReflectiveOperationException {
        String hook = "voidcraft$jumpOffTheirDeck";
        MixinStage stage = stage(FABRIC + "mixin.ServerGamePacketListenerGravityMixin",
                Class.forName("net.minecraft.server.network.ServerGamePacketListenerImpl"));
        assertEquals("ServerGamePacketListenerImpl.handleMovePlayer INVOKE jumpFromGround",
                stage.placed(hook, GRAVITY_CONFIG));
        ServerPlayer jumping = MixinStage.unmade(ServerPlayer.class);
        List<List<Object>> vanilla = new ArrayList<>();
        Operation<Void> jump = arguments -> {
            vanilla.add(Arrays.asList(arguments));
            return null;
        };
        stage.run(hook, jumping, jump);
        assertEquals(List.of(List.of("jump", jumping)), StandIns.CALLS);
        assertEquals(List.of(List.of(jumping)), vanilla);
    }

    @Test
    void aPlayerIsHurtWhereTheyAreInTheWorld() {
        String hook = "voidcraft$hurtWhereTheyAre";
        MixinStage stage = stage(FABRIC + "mixin.ServerPlayerDeckHurtMixin", ServerPlayer.class);
        assertEquals("ServerPlayer.hurt", stage.placed(hook, GRAVITY_CONFIG));
        List<Object> hurt = new ArrayList<>();
        Operation<Boolean> vanilla = arguments -> {
            hurt.addAll(Arrays.asList(arguments));
            hurt.add(StandIns.CALLS.size());
            return true;
        };
        assertEquals(true, stage.run(hook, null, 2.0F, vanilla));
        assertEquals(Arrays.asList(null, 2.0F, 1), hurt, "vanilla's, from inside the frame");
        assertEquals(List.of(List.of("outside", stage.self())), StandIns.CALLS);
    }

    @Test
    void aShotAsksTheShipsAboutItsWay() throws ReflectiveOperationException {
        String hook = "voidcraft$meetHerWalls";
        Map<String, Class<?>> path = Map.of(VS + "VsShotPath", StandIns.ShotPath.class);
        Level level = MixinStage.unmade(Level.class);
        BlockHitResult answer = BlockHitResult.miss(Vec3.ZERO, Direction.UP, BlockPos.ZERO);
        List<List<Object>> asked = new ArrayList<>();
        Operation<BlockHitResult> clip = arguments -> {
            asked.add(Arrays.asList(arguments));
            return answer;
        };

        MixinStage arrow = new MixinStage(VS + "mixin.AbstractArrowShotPathMixin", AbstractArrow.class, path);
        assertEquals("AbstractArrow.tick INVOKE clip", arrow.placed(hook, VS_CONFIG));
        assertSame(answer, arrow.run(hook, level, null, clip));
        assertEquals(List.of(Arrays.asList("clip", level, null, arrow.self())), StandIns.CALLS);
        StandIns.CALLS.clear();

        MixinStage thrown = new MixinStage(VS + "mixin.ProjectileUtilShotPathMixin", Object.class, path);
        assertEquals("ProjectileUtil.getHitResult INVOKE clip", thrown.placed(hook, VS_CONFIG));
        Projectile pearl = MixinStage.unmade(Projectile.class);
        assertSame(answer, thrown.run(hook, level, null, clip, Vec3.ZERO, pearl, null, Vec3.ZERO, level));
        assertEquals(List.of(Arrays.asList("clip", level, null, pearl)), StandIns.CALLS);
        assertEquals(List.of(Arrays.asList(level, null), Arrays.asList(level, null)), asked);
        assertTrue(dev.voidcraft.adapter.vs.VsShotPath.Shot.class.isAssignableFrom(
                stage(VS + "mixin.ProjectileHeldCrewMixin", Projectile.class).self().getClass()), "it remembers");
    }
}
