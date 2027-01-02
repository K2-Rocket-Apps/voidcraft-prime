package dev.voidcraft.adapter.fabric.client.personal;

import dev.voidcraft.adapter.fabric.client.gravity.CrewGravityAvatar;
import dev.voidcraft.client.gravity.ShipSpaceMotion;

import com.mojang.blaze3d.platform.InputConstants;
import dev.voidcraft.adapter.fabric.client.audio.CombatAudioClient;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatRegistrations;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponPackets;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.adapter.fabric.personal.PhaserItem;
import dev.voidcraft.client.audio.CombatAudio;
import dev.voidcraft.client.personal.PersonalBeamStyles;
import dev.voidcraft.client.personal.PersonalSight;
import dev.voidcraft.client.personal.PhaserHold;
import dev.voidcraft.model.audio.CombatCue;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalFireSetting;
import dev.voidcraft.model.personal.PersonalShotOutcome;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponState;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BlockEntityRendererRegistry;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import dev.voidcraft.adapter.fabric.client.render.PlayerViewFov;
import net.minecraft.client.Camera;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.MenuScreens;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.HumanoidArm;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.lwjgl.glfw.GLFW;

/**
 * The client half of a handheld phaser (ADR-0149): the trigger and the keys, the beams and impacts the server says
 * happened, the cues, and the clocks the animation reads.
 *
 * <p>Nothing here decides an outcome. The trigger sends intent; a beam is drawn, a sound played and a spark thrown
 * only for a shot the server resolved, to where the server said it ended. The holder's own HUD reads the weapon's
 * state from the stack the server keeps current.
 */
public final class PersonalWeaponClient {

    /** The key category. */
    public static final String CATEGORY = "key.categories.voidcraft.personal";

    /** Ticks between keep-alives while a cutting beam is held. */
    private static final int CUT_KEEPALIVE_EVERY = 4;

    /** Particles one tick's impacts may spawn, whatever arrives. */
    private static final int PARTICLES_PER_TICK = 48;

    private static KeyMapping swapCell;
    private static KeyMapping nextSetting;
    private static KeyMapping previousSetting;
    private static KeyMapping openSettings;
    private static boolean cutting;
    private static int sinceKeepAlive;
    private static ItemStack lastHeld = ItemStack.EMPTY;
    private static boolean lowWarned;
    private static int particlesThisTick;
    private static final Map<Integer, double[]> BLENDS = new HashMap<>();

    private PersonalWeaponClient() {
    }

    /** Registers everything client-side, once. */
    public static void registerAll() {
        // Defaults no other Voidcraft binding and no vanilla one uses (VoidcraftKeyDefaultsTest); all rebindable.
        swapCell = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.phaser.swap_cell",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_GRAVE_ACCENT, CATEGORY));
        nextSetting = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.phaser.next_setting",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_APOSTROPHE, CATEGORY));
        previousSetting = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.voidcraft.phaser.previous_setting", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_SEMICOLON,
                CATEGORY));
        // Unbound by default: sneak and use opens the same screen.
        openSettings = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.voidcraft.phaser.settings",
                InputConstants.Type.KEYSYM, InputConstants.UNKNOWN.getValue(), CATEGORY));
        PhaserItem.installSettingsOpener(hand -> {
            var client = Minecraft.getInstance();
            if (client.player != null && PhaserItem.weapon(client.player)
                    .is(PersonalCombatRegistrations.ANNIHILATOR_PLAYER)) {
                send(PersonalWeaponPackets.Kind.CYCLE_SETTING, 0, 1, client.player);
            } else if (PersonalWeaponAnimation.axInHand()) {
                if (client.player.hasPermissions(2)) {
                    client.setScreen(new AxSettingsScreen(PhaserItem.weapon(client.player)));
                }
            } else {
                client.setScreen(new PersonalWeaponScreen());
            }
        });
        ClientPlayNetworking.registerGlobalReceiver(PersonalWeaponPackets.SHOT_CHANNEL,
                (client, handler, buf, sender) -> PersonalWeaponPackets.readShot(buf)
                        .ifPresent(shot -> client.execute(() -> onShot(client, shot))));
        ClientPlayNetworking.registerGlobalReceiver(PersonalWeaponPackets.STATUS_CHANNEL,
                (client, handler, buf, sender) -> PersonalWeaponPackets.readStatus(buf)
                        .ifPresent(status -> client.execute(() -> onStatus(client, status))));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(
                PersonalWeaponClient::reset));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(
                PersonalWeaponClient::reset));
        ClientTickEvents.END_CLIENT_TICK.register(PersonalWeaponClient::tick);
        MenuScreens.register(PersonalCombatRegistrations.rackMenuType(), ArmoryRackScreen::new);
        BlockEntityRendererRegistry.register(PersonalCombatRegistrations.rackBlockEntityType(),
                ArmoryRackRenderer::new);
        PersonalBeamRenderer.registerAll();
        PhaserMeshRenderer.registerAll();
        Aegis.register();
        AnnihilatorRenderer.register();
        PersonalSightHud.registerAll();
        PersonalWeaponHud.registerAll();
    }

    private static void reset() {
        PersonalWeaponClientState.reset();
        cutting = false;
        lastHeld = ItemStack.EMPTY;
        lowWarned = false;
        BLENDS.clear();
    }

    /**
     * The attack key was pressed: if the holder carries a phaser, it is a trigger, not a swing.
     *
     * @param client the client
     * @return true when the press was taken as a trigger
     */
    public static boolean onAttackPressed(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || client.screen != null || !holdsPhaser(client)) {
            return false;
        }
        if (PersonalCombatRegistrations.stunned(player)) {
            return true;
        }
        ItemStack stack = PhaserItem.weapon(player);
        PhaserItem phaser = (PhaserItem) stack.getItem();
        PersonalWeaponState state = PersonalWeaponStacks.read(stack, phaser.tuning(), 0L);
        if (!AnnihilatorRenderer.matches(stack) && state.setting().sustained()) {
            cutting = true;
            sinceKeepAlive = 0;
            send(PersonalWeaponPackets.Kind.CUT_HOLD, 0, 0, player);
        } else {
            send(PersonalWeaponPackets.Kind.FIRE, 0, 0, player);
        }
        return true;
    }

    /**
     * Called at the head of vanilla's key handling: while the holder aims (uses) a phaser, vanilla would drain the
     * attack presses unseen, so they are taken here as trigger pulls.
     *
     * @param client the client
     */
    public static void beforeKeybinds(Minecraft client) {
        LocalPlayer player = client.player;
        if (player == null || client.screen != null || !holdsPhaser(client)
                || !player.isUsingItem()) {
            return;
        }
        while (client.options.keyAttack.consumeClick()) {
            onAttackPressed(client);
        }
    }

    /**
     * Whether the holder's phaser takes over the attack key, so vanilla neither swings nor mines.
     *
     * @param client the client
     * @return true while a phaser is in the firing hand and the holder is not seated at a station (where the
     *         chair's own keys own the attack key)
     */
    public static boolean holdsPhaser(Minecraft client) {
        return client.player != null && !SeatClientState.seated()
                && PhaserItem.weapon(client.player).getItem() instanceof PhaserItem;
    }

    /**
     * The aim, sprint and crouch blends this client keeps for a player, as of the last tick.
     *
     * @param entityId the player
     * @return {aim, sprint, crouch}, each 0..1
     */
    public static double[] blends(int entityId) {
        double[] blend = BLENDS.get(entityId);
        return blend == null ? new double[3] : new double[] {blend[0], blend[1], blend[2]};
    }

    /**
     * The aim, sprint and crouch blends between the last two ticks, so a pose eases every frame rather than in
     * four steps a second.
     *
     * @param entityId the player
     * @param partialTick the frame's partial tick
     * @return {aim, sprint, crouch}, each 0..1
     */
    public static double[] blends(int entityId, float partialTick) {
        double[] blend = BLENDS.get(entityId);
        if (blend == null) {
            return new double[3];
        }
        double t = Math.max(0.0, Math.min(1.0, partialTick));
        return new double[] {blend[3] + (blend[0] - blend[3]) * t, blend[4] + (blend[1] - blend[4]) * t,
                blend[5] + (blend[2] - blend[5]) * t};
    }

    /**
     * Selects a setting from the settings screen.
     *
     * @param setting the setting
     */
    static void select(PersonalFireSetting setting) {
        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            send(PersonalWeaponPackets.Kind.SET_SETTING, setting.wireCode(), 0, player);
        }
    }

    private static void tick(Minecraft client) {
        PersonalWeaponClientState.tick();
        particlesThisTick = 0;
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return;
        }
        updateBlends(client.level, player);
        ItemStack held = PhaserItem.weapon(player);
        boolean holding = held.getItem() instanceof PhaserItem;
        if (holding && !(lastHeld.getItem() instanceof PhaserItem && lastHeld.getItem() == held.getItem())) {
            PersonalWeaponClientState.equipped();
            PhaserItem phaser = (PhaserItem) held.getItem();
            play(client.level, CombatCue.PHASER_EQUIP, 1.0,
                    phaser.family() == PersonalWeaponFamily.RIFLE ? 0.9f : 1.15f, player.getEyePosition());
        }
        lastHeld = held;
        if (!holding || SeatClientState.seated()) {
            if (cutting) {
                cutting = false;
            }
            consumeAll();
            return;
        }
        PhaserItem phaser = (PhaserItem) held.getItem();
        if (cutting) {
            if (client.options.keyAttack.isDown() && client.screen == null) {
                if (++sinceKeepAlive >= CUT_KEEPALIVE_EVERY) {
                    sinceKeepAlive = 0;
                    send(PersonalWeaponPackets.Kind.CUT_HOLD, 0, 0, player);
                }
            } else {
                cutting = false;
                send(PersonalWeaponPackets.Kind.CUT_RELEASE, 0, 0, player);
            }
        }
        while (swapCell.consumeClick()) {
            if (!held.is(PersonalCombatRegistrations.ANNIHILATOR)) {
                send(PersonalWeaponPackets.Kind.SWAP_CELL, 0, 0, player);
            }
        }
        while (nextSetting.consumeClick()) {
            send(PersonalWeaponPackets.Kind.CYCLE_SETTING, 0, 1, player);
        }
        while (previousSetting.consumeClick()) {
            send(PersonalWeaponPackets.Kind.CYCLE_SETTING, 0, -1, player);
        }
        while (openSettings.consumeClick()) {
            if (held.is(PersonalCombatRegistrations.ANNIHILATOR_PLAYER)) {
                send(PersonalWeaponPackets.Kind.CYCLE_SETTING, 0, 1, player);
            } else if (held.is(PersonalCombatRegistrations.ANNIHILATOR)) {
                if (player.hasPermissions(2)) {
                    client.setScreen(new AxSettingsScreen(held));
                }
            } else {
                client.setScreen(new PersonalWeaponScreen());
            }
        }
        if (held.is(PersonalCombatRegistrations.ANNIHILATOR)) {
            lowWarned = false;
            return;
        }
        PersonalWeaponTuning tuning = phaser.tuning(held);
        long now = client.level.getGameTime();
        PersonalWeaponState state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(held, tuning, now), tuning,
                now);
        long total = state.cellMilli() + state.capacitorMilli();
        boolean low = total < (tuning.cellCapacityMilli() + tuning.capacitorCapacityMilli()) / 5;
        if (low && !lowWarned) {
            play(client.level, CombatCue.PHASER_LOW_ENERGY, 1.0, 1.0f, player.getEyePosition());
            PersonalWeaponClientState.showStatus(Component.translatable("voidcraft.phaser.status.low"),
                    0xFFFFB347, 40);
        }
        lowWarned = low;
    }

    private static void consumeAll() {
        while (swapCell.consumeClick()) {
            // Not holding a phaser: the key does nothing.
        }
        while (nextSetting.consumeClick()) {
            // Nothing to cycle.
        }
        while (previousSetting.consumeClick()) {
            // Nothing to cycle.
        }
        while (openSettings.consumeClick()) {
            // Nothing to open.
        }
    }

    private static void updateBlends(ClientLevel level, LocalPlayer self) {
        BLENDS.keySet().removeIf(id -> level.getEntity(id) == null);
        for (Player player : level.players()) {
            if (player.distanceToSqr(self) > 96 * 96) {
                continue;
            }
            AxPoses.tick(player);
            double[] blend = BLENDS.computeIfAbsent(player.getId(), ignored -> new double[6]);
            System.arraycopy(blend, 0, blend, 3, 3);
            boolean aiming = player.isUsingItem() && player.getUseItem().getItem() instanceof PhaserItem;
            blend[0] = approach(blend[0], aiming ? 1.0 : 0.0, 0.25);
            blend[1] = approach(blend[1], player.isSprinting() ? 1.0 : 0.0, 0.2);
            blend[2] = approach(blend[2], player.isCrouching() ? 1.0 : 0.0, 0.25);
        }
    }

    private static double approach(double from, double to, double step) {
        return from < to ? Math.min(to, from + step) : Math.max(to, from - step);
    }

    private static void onShot(Minecraft client, PersonalWeaponPackets.Shot shot) {
        ClientLevel level = client.level;
        if (level == null) {
            return;
        }
        Vec3 origin = new Vec3(shot.fromX(), shot.fromY(), shot.fromZ());
        Vec3 end = new Vec3(shot.toX(), shot.toY(), shot.toZ());
        PersonalWeaponClientState.addBeam(new PersonalWeaponClientState.Beam(shot.shooterEntityId(), shot.family(),
                shot.setting(), shot.end(), origin, end, PersonalWeaponClientState.now()));
        int energy = PersonalWeaponTuning.forFamily(shot.family()).shot(shot.setting())
                .map(profile -> profile.energyEu()).orElse(6);
        PersonalWeaponClientState.noteShot(shot.shooterEntityId(), energy);
        Vec3 muzzle = muzzleOf(level, shot.shooterEntityId(), shot.family(), 1.0f).orElse(origin);
        discharge(level, shot, muzzle);
        impact(level, shot, end);
        LocalPlayer player = client.player;
        if (player != null && player.getId() == shot.shooterEntityId()
                && shot.end() == PersonalShotOutcome.End.PERSONNEL) {
            PersonalWeaponClientState.hitMarker();
        }
    }

    private static void discharge(ClientLevel level, PersonalWeaponPackets.Shot shot, Vec3 muzzle) {
        boolean rifle = shot.family() == PersonalWeaponFamily.RIFLE;
        switch (shot.setting()) {
            case STUN -> play(level, CombatCue.PHASER_STUN_DISCHARGE, 1.0, rifle ? 0.92f : 1.1f, muzzle);
            case CUTTING -> play(level, CombatCue.PHASER_CUTTING, 1.0, 1.0f, muzzle);
            case LOW -> play(level, rifle ? CombatCue.PHASER_RIFLE_DISCHARGE : CombatCue.PHASER_PISTOL_DISCHARGE,
                    0.7, 1.18f, muzzle);
            case STANDARD -> play(level, rifle ? CombatCue.PHASER_RIFLE_DISCHARGE
                    : CombatCue.PHASER_PISTOL_DISCHARGE, 0.85, 1.0f, muzzle);
            case MAXIMUM -> play(level, rifle ? CombatCue.PHASER_RIFLE_DISCHARGE
                    : CombatCue.PHASER_PISTOL_DISCHARGE, 1.0, 0.82f, muzzle);
        }
    }

    private static void impact(ClientLevel level, PersonalWeaponPackets.Shot shot, Vec3 end) {
        RandomSource random = level.getRandom();
        int sparks = PersonalBeamStyles.of(shot.family(), shot.setting()).impactSparkCount();
        boolean stun = shot.setting() == PersonalFireSetting.STUN;
        switch (shot.end()) {
            case MISS -> {
                return;
            }
            case PERSONNEL -> {
                play(level, stun ? CombatCue.PHASER_IMPACT_STUN : CombatCue.PHASER_IMPACT_BODY, 1.0, 1.0f, end);
                burst(level, random, end, stun ? ParticleTypes.ELECTRIC_SPARK : ParticleTypes.CRIT, sparks, 0.08);
            }
            case SHIELD -> {
                // The shield's own ripple and cue come from the committed shield impact; this is the beam's flare.
                play(level, CombatCue.PHASER_IMPACT_SURFACE, 0.6, 1.3f, end);
                burst(level, random, end, ParticleTypes.ELECTRIC_SPARK, sparks / 2, 0.12);
            }
            case HULL -> {
                play(level, CombatCue.PHASER_IMPACT_SURFACE, 1.0, 1.0f, end);
                burst(level, random, end, stun ? ParticleTypes.ELECTRIC_SPARK : ParticleTypes.LAVA,
                        Math.max(1, sparks / 2), 0.1);
                burst(level, random, end, ParticleTypes.ELECTRIC_SPARK, sparks, 0.14);
                burst(level, random, end, ParticleTypes.SMOKE, Math.max(1, sparks / 3), 0.03);
            }
            case TERRAIN -> {
                play(level, CombatCue.PHASER_IMPACT_SURFACE, 0.9, 0.85f, end);
                BlockPos pos = BlockPos.containing(end.x, end.y, end.z);
                BlockState state = level.getBlockState(pos);
                if (state.isAir()) {
                    Vec3 back = end.subtract(new Vec3(shot.fromX(), shot.fromY(), shot.fromZ())).normalize()
                            .scale(0.05);
                    state = level.getBlockState(BlockPos.containing(end.x + back.x, end.y + back.y, end.z + back.z));
                }
                if (!state.isAir()) {
                    burst(level, random, end, new BlockParticleOption(ParticleTypes.BLOCK, state), sparks, 0.12);
                }
                burst(level, random, end, stun ? ParticleTypes.ELECTRIC_SPARK : ParticleTypes.LAVA,
                        Math.max(1, sparks / 3), 0.08);
            }
        }
    }

    private static void burst(ClientLevel level, RandomSource random, Vec3 at, ParticleOptions particle, int count,
            double speed) {
        for (int i = 0; i < count && particlesThisTick < PARTICLES_PER_TICK; i++, particlesThisTick++) {
            level.addParticle(particle, at.x, at.y, at.z, (random.nextDouble() * 2 - 1) * speed,
                    (random.nextDouble() * 2 - 1) * speed, (random.nextDouble() * 2 - 1) * speed);
        }
    }

    private static void onStatus(Minecraft client, PersonalWeaponPackets.Status status) {
        LocalPlayer player = client.player;
        if (player == null || client.level == null) {
            return;
        }
        Vec3 at = player.getEyePosition();
        switch (status.kind()) {
            case REFUSED -> {
                PersonalEnergyMath.Refusal[] refusals = PersonalEnergyMath.Refusal.values();
                if (status.detail() >= refusals.length) {
                    return;
                }
                PersonalEnergyMath.Refusal refusal = refusals[status.detail()];
                String key = "voidcraft.phaser.refusal." + refusal.name().toLowerCase(java.util.Locale.ROOT);
                boolean heat = refusal == PersonalEnergyMath.Refusal.OVERHEATED;
                PersonalWeaponClientState.showStatus(Component.translatable(key), heat ? 0xFFFF5A3A : 0xFFFFB347,
                        30);
                play(client.level, heat ? CombatCue.PHASER_OVERHEAT : CombatCue.PHASER_EMPTY, 1.0, 1.0f, at);
            }
            case CELL_SWAPPED -> {
                PersonalWeaponClientState.swapped();
                PersonalWeaponClientState.showStatus(Component.translatable("voidcraft.phaser.status.cell"),
                        0xFF4FD8FF, 30);
                play(client.level, CombatCue.PHASER_CELL_SWAP, 1.0, 1.0f, at);
            }
            case NO_BETTER_CELL -> PersonalWeaponClientState.showStatus(
                    Component.translatable("voidcraft.phaser.status.no_cell"), 0xFFFFB347, 30);
            case STUNNED -> PersonalWeaponClientState.showStatus(
                    Component.translatable("voidcraft.phaser.status.stunned"), 0xFF4FD8FF, 20);
            case SETTING -> {
                PersonalWeaponClientState.settingChanged();
                PersonalFireSetting setting = PersonalFireSetting.fromWireCode(status.detail());
                PersonalWeaponClientState.showStatus(Component.translatable("voidcraft.phaser.setting."
                        + setting.key()), 0xFFFFC23A, 30);
                play(client.level, CombatCue.PHASER_SETTING, 1.0, 0.7f + 0.15f * setting.wireCode(), at);
            }
            case RESOLVED -> {
                if (status.detail() == PersonalShotOutcome.End.PERSONNEL.wireCode()) {
                    PersonalWeaponClientState.hitMarker();
                }
            }
        }
    }

    /**
     * Where a holder's emitter is this frame, world space, from the same {@link PhaserHold} placement the weapon is
     * drawn with (ADR-0149 Amendment 2), so the beam leaves the lens the player sees.
     *
     * <p>In first person the weapon is drawn by the hand pass, at its own 70-degree field of view after the world;
     * the emitter is carried to the world point that lands on the same pixel at the same depth, so it stays on the
     * lens at any field of view, under water and through the scope's zoom. Everyone else's (and the holder's own in a
     * third-person view) is the model's emitter through the entity renderer's own transform.
     *
     * @param level the level
     * @param shooterEntityId the shooter
     * @param family the weapon family
     * @param partialTick the frame's partial tick
     * @return the muzzle, empty when the shooter is not loaded here or not holding that weapon
     */
    static Optional<Vec3> muzzleOf(ClientLevel level, int shooterEntityId, PersonalWeaponFamily family,
            float partialTick) {
        Entity entity = level.getEntity(shooterEntityId);
        if (!(entity instanceof LivingEntity body) || !(PhaserItem.weapon(body).getItem() instanceof PhaserItem held)
                || held.family() != family) {
            return Optional.empty();
        }
        Minecraft client = Minecraft.getInstance();
        boolean leftHanded = PhaserItem.firingArm(body) == HumanoidArm.LEFT;
        if (body == client.player && client.options.getCameraType().isFirstPerson()
                && client.getCameraEntity() == body) {
            PhaserHold.FirstPerson hold = PersonalWeaponAnimation.firstPersonHold(client.player, partialTick);
            Camera camera = client.gameRenderer.getMainCamera();
            if (hold == null || !camera.isInitialized()) {
                return Optional.empty();
            }
            PhaserHold.Vec muzzle = AnnihilatorRenderer.matches(PhaserItem.weapon(body))
                    ? hold.view(AnnihilatorRenderer.tip(body, partialTick)) : hold.muzzle();
            if (leftHanded) {
                muzzle = new PhaserHold.Vec(-muzzle.x(), muzzle.y(), muzzle.z());
            }
            LocalPlayer self = client.player;
            // The hand pass turns the hands by a tenth of how far the view has swung ahead of them.
            double swayPitch = (self.getViewXRot(partialTick) - Mth.lerp(partialTick, self.xBobO, self.xBob)) * 0.1;
            double swayYaw = (self.getViewYRot(partialTick) - Mth.lerp(partialTick, self.yBobO, self.yBob)) * 0.1;
            if (!AnnihilatorRenderer.matches(PhaserItem.weapon(body))) {
                muzzle = PhaserHold.Rot.aboutX(Math.toRadians(swayPitch))
                        .times(PhaserHold.Rot.aboutY(Math.toRadians(swayYaw))).apply(muzzle);
            }
            double worldFov = PlayerViewFov.lastWorldFovDegrees();
            if (!(worldFov > 0.0 && worldFov < 180.0)) {
                worldFov = client.options.fov().get();
            }
            double k = PersonalSight.handToWorld(worldFov, PersonalOptics.handFovDegrees());
            Vector3f look = camera.getLookVector();
            Vector3f up = camera.getUpVector();
            Vector3f left = camera.getLeftVector();
            Vec3 eye = camera.getPosition();
            double x = muzzle.x() * k;
            double y = muzzle.y() * k;
            double depth = -muzzle.z();
            return Optional.of(new Vec3(eye.x - left.x() * x + up.x() * y + look.x() * depth,
                    eye.y - left.y() * x + up.y() * y + look.y() * depth,
                    eye.z - left.z() * x + up.z() * y + look.z() * depth));
        }
        PhaserHold.ThirdPerson hold = PersonalWeaponAnimation.thirdPersonHold(body, partialTick);
        if (hold == null) {
            return Optional.empty();
        }
        PhaserHold.Vec model = AnnihilatorRenderer.matches(PhaserItem.weapon(body))
                ? hold.model(AnnihilatorRenderer.tip(body, partialTick)) : hold.muzzle();
        double mx = (leftHanded ? -model.x() : model.x()) / 16.0;
        var deck = CrewGravityAvatar.pose(body, partialTick);
        if (deck.isPresent()) {
            var pose = deck.get();
            Vector3d muzzle = ShipSpaceMotion.playerModelPoint(pose.feet(), pose.rotation(), pose.yaw(),
                    new Vector3d(mx, model.y() / 16.0, model.z() / 16.0), body.isCrouching() ? -0.125 : 0);
            return Optional.of(new Vec3(muzzle.x, muzzle.y, muzzle.z));
        }
        double my = model.y() / 16.0 - 1.501;
        double mz = model.z() / 16.0;
        // LivingEntityRenderer: scale(-1, -1, 1), the player's 0.9375, then the body's yaw (YP, 180 - yaw).
        double scale = body instanceof Player ? 0.9375 : 1.0;
        double px = -mx * scale;
        double py = -my * scale;
        double pz = mz * scale;
        double yaw = Math.toRadians(180.0 - PersonalWeaponAnimation.renderedBodyYaw(body, partialTick));
        double wx = px * Math.cos(yaw) + pz * Math.sin(yaw);
        double wz = -px * Math.sin(yaw) + pz * Math.cos(yaw);
        Vec3 at = body.getPosition(partialTick);
        double crouch = body instanceof Player && body.isCrouching() ? -0.125 : 0.0;
        return Optional.of(new Vec3(at.x + wx, at.y + py + crouch, at.z + wz));
    }

    private static void play(ClientLevel level, CombatCue cue, double weight, float pitch, Vec3 at) {
        CombatAudioClient.play(level, CombatAudio.personal(cue, weight, pitch, AccessibilityHolder.get()),
                new Vector3d(at.x, at.y, at.z));
    }

    private static void send(PersonalWeaponPackets.Kind kind, int setting, int step, LocalPlayer player) {
        if (!ClientPlayNetworking.canSend(PersonalWeaponPackets.ACTION_CHANNEL)) {
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        PersonalWeaponPackets.write(buf, new PersonalWeaponPackets.Action(kind, setting, step, player.getYRot(),
                player.getXRot()));
        ClientPlayNetworking.send(PersonalWeaponPackets.ACTION_CHANNEL, buf);
    }
}
