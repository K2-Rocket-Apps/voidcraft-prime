package dev.voidcraft.adapter.fabric.client.personal;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.math.Axis;
import dev.voidcraft.adapter.fabric.client.bridge.AccessibilityHolder;
import dev.voidcraft.adapter.fabric.personal.AxEvent;
import dev.voidcraft.adapter.fabric.personal.AxMode;
import dev.voidcraft.adapter.fabric.personal.PersonalCombatIds;
import dev.voidcraft.model.personal.AxProfile;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import dev.voidcraft.adapter.fabric.personal.PersonalWeaponStacks;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.phys.Vec3;

/** Player motion and short-lived presentation state, populated only by server events. */
public final class AxEffects {
    record Motion(AxMode mode, AxMode previous, AxEvent.Kind kind, long start, AxProfile profile) {
        int charge() {
            return Math.max(1, profile.charge());
        }

        int duration() {
            return mode == AxMode.SUPER_TORPEDO ? 1 : profile.duration();
        }

        float age(float delta) {
            return PersonalWeaponClientState.now() - start + delta;
        }
    }

    record Effect(AxEvent event, long start, int type, int life) {
        float age(float delta) {
            return PersonalWeaponClientState.now() - start + delta;
        }
    }

    private static final Map<Integer, Motion> MOTION = new HashMap<>();
    private static final Map<String, Long> SOUNDS = new HashMap<>();
    private static final ArrayList<Effect> LIVE = new ArrayList<>();

    private static final PersonalWeaponTuning RIFLE = PersonalWeaponTuning.rifle();
    private static double impulse;
    private static long detonation = -100;

    static float heat(net.minecraft.world.entity.LivingEntity entity) {
        if (entity == null || !AnnihilatorRenderer.matches(entity.getMainHandItem())) {
            return 0;
        }
        long now = entity.level().getGameTime();
        var state = PersonalEnergyMath.advance(PersonalWeaponStacks.read(entity.getMainHandItem(), RIFLE, now),
                RIFLE, now);
        return Math.min(1f, state.heat() / (float) RIFLE.tripHeat());
    }

    static void heatSpill(net.minecraft.world.entity.LivingEntity entity) {
        if (heat(entity) < .7f) {
            return;
        }
        var held = entity.getMainHandItem();
        Vec3 eye = entity.getEyePosition();
        add(new AxEvent(entity.getId(), AxMode.of(held), AxEvent.Kind.COOL, eye, eye, 0, false,
                dev.voidcraft.adapter.fabric.personal.AxSettings.of(held)), 12, 1, 0);
    }

    private AxEffects() {
    }

    static Motion motion(int id) {
        return MOTION.get(id);
    }

    static void register() {
        ClientPlayNetworking.registerGlobalReceiver(AxEvent.CHANNEL, (client, handler, buf, sender) ->
                AxEvent.read(buf).ifPresent(event -> client.execute(() -> {
                    if (client.level != null && handler == client.getConnection()) {
                        receive(client, event);
                    }
                })));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            LIVE.clear();
            detonation = -100;
            SOUNDS.clear();
            MOTION.clear();
            AxLightPass.release();
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            LIVE.removeIf(e -> e.age(0) >= e.life);
            MOTION.values().removeIf(m -> m.age(0) > (m.kind == AxEvent.Kind.CHARGE ? m.charge() + 5 : 180));
        });
        AxLightPass.register();
        WorldRenderEvents.AFTER_TRANSLUCENT.register(ctx -> {
            if (!LIVE.isEmpty() || PersonalWeaponClientState.hasBeams()) {
                AxLightPass.draw(ctx, LIVE);
            }
        });
    }

    static Vec3 muzzle(AxEvent e, float partial) {
        return PersonalWeaponClient.muzzleOf(Minecraft.getInstance().level, e.shooter(), PersonalWeaponFamily.RIFLE,
                partial).orElse(e.from());
    }

    // Both batches iterate backwards. An older active beam must survive a cascade of fresh scars.
    static int priority(int type) {
        return switch (type) {
            case 6, 12 -> 0;
            case 8, 9, 10 -> 1;
            default -> 2;
        };
    }

    private static void add(AxEvent e, int type, int life, int delay) {
        int at = LIVE.size();
        while (at > 0 && priority(LIVE.get(at - 1).type) > priority(type)) {
            at--;
        }
        LIVE.add(at, new Effect(e, PersonalWeaponClientState.now() + delay, type, life));
        if (LIVE.size() > 96) {
            LIVE.remove(0);
        }
    }

    private static void receive(Minecraft client, AxEvent e) {
        long tick = PersonalWeaponClientState.now();
        boolean heavy = e.mode() == AxMode.HEAVY_BEAM;
        boolean torpedo = e.mode() == AxMode.SUPER_TORPEDO;
        switch (e.kind()) {
            case SWITCH, CHARGE, FIRE, RELOAD -> {
                LIVE.removeIf(x -> x.event.shooter() == e.shooter() && x.type == 8);
                var old = MOTION.get(e.shooter());
                AxMode previous = old == null ? e.mode().step(-1) : old.mode;
                if (e.kind() == AxEvent.Kind.SWITCH && client.level.getEntity(e.shooter())
                        instanceof net.minecraft.world.entity.LivingEntity body) {
                    AxMode held = AxMode.of(body.getMainHandItem());
                    if (held != e.mode()) {
                        previous = held;
                    }
                }
                var motion = new Motion(e.mode(), previous, e.kind(), tick, e.profile());
                MOTION.put(e.shooter(), motion);
                if (e.kind() == AxEvent.Kind.RELOAD) {
                    WeaponHandling.reloading(e.shooter());
                    return;
                }
                if (e.kind() == AxEvent.Kind.SWITCH) {
                    WeaponHandling.selected(e.shooter());
                }
                if (e.kind() == AxEvent.Kind.FIRE) {
                    WeaponHandling.fired(e.shooter(), kick(e.mode()), false);
                    add(e, 5, e.mode() == AxMode.SCATTER ? 7 : 5, 0);
                    if (torpedo) {
                        add(e, 11, 7, 0);
                    }
                } else if (e.kind() == AxEvent.Kind.CHARGE) {
                    add(e, 8, motion.charge(), 0);
                }
            }
            case COOL -> {
                var m = MOTION.get(e.shooter());
                if (m != null && m.kind() == AxEvent.Kind.FIRE && m.age(0) < m.duration()) {
                    int[] values = m.profile.encode();
                    values[7] = Math.max(1, (int) m.age(0));
                    MOTION.put(e.shooter(), new Motion(m.mode, m.previous, m.kind, m.start, AxProfile.decode(values)));
                }
                add(e, 8, 14, 0);
            }
            case SHIELD, OVERLOAD -> {
                add(e, e.kind() == AxEvent.Kind.OVERLOAD ? 10 : 9, 13, 0);
                return;
            }
            case SCAR, EXIT -> {
                add(e, 6, 39, 0);
                return;
            }
            case RAY -> {
                if (heavy) {
                    LIVE.removeIf(x -> x.type == 3 && x.event.shooter() == e.shooter());
                }
                add(e, e.mode().ordinal() + 1, heavy ? 17 : 7, 0);
            }
            case IMPACT -> {
                if (e.hit()) {
                    add(e, 6, 44, 0);
                }
                if (torpedo) {
                    add(e, 7, 24, 0);
                    detonation = tick;
                    impulse = Math.max(0, 1 - client.player.distanceToSqr(e.to()) / 1600)
                            * e.profile().shake() / 100;
                }
            }
            case FLIGHT -> {
                LIVE.removeIf(x -> x.type == 4 && x.event.serial() == e.serial());
                add(e, 4, 3, 0);
                return;
            }
            default -> { return; }
        }
        if (e.kind() == AxEvent.Kind.RAY) {
            return;
        }
        String cue = e.mode().key() + "." + e.kind().name().toLowerCase(java.util.Locale.ROOT);
        if (tick - SOUNDS.getOrDefault(cue, -100L) < 4) {
            return;
        }
        SOUNDS.put(cue, tick);
        boolean impact = e.kind() == AxEvent.Kind.IMPACT;
        Vec3 pos = impact ? e.to() : muzzle(e, 1);
        var sound = BuiltInRegistries.SOUND_EVENT.get(PersonalCombatIds.id("ax07." + cue));
        if (sound != null) {
            client.level.playLocalSound(pos.x, pos.y, pos.z, sound, SoundSource.PLAYERS,
                    e.kind() == AxEvent.Kind.FIRE ? .66f : .48f, 1, false);
            if (Boolean.getBoolean("voidcraft.axTrace")) {
                org.slf4j.LoggerFactory.getLogger("voidcraft/ax07").info("AXSOUND {} {}", client.player.tickCount, cue);
            }
        }
    }

    /** How hard each mode strikes the shoulder. */
    private static double kick(AxMode mode) {
        return switch (mode) {
            case PENETRATOR -> .74;
            case SCATTER -> .94;
            case HEAVY_BEAM -> .52;
            case SUPER_TORPEDO -> 1.28;
        };
    }

    /** Applies the local impulse to the camera only. */
    public static void shake(PoseStack poses, float delta) {
        var mc = Minecraft.getInstance();
        if (mc.player == null || mc.getCameraEntity() != mc.player || AccessibilityHolder.get().motionReduced()) {
            return;
        }
        Motion m = motion(mc.player.getId());
        double wave = PersonalWeaponClientState.now() + delta - detonation;
        if (wave >= 0 && wave < 12) {
            double strength = impulse * mc.options.damageTiltStrength().get()
                    * (AccessibilityHolder.get().shakeReduced() ? .25 : 1);
            poses.mulPose(Axis.XP.rotationDegrees((float) (strength * Math.sin(2 * wave) * Math.exp(-.32 * wave))));
        }
        if (m == null || !AnnihilatorRenderer.matches(mc.player.getMainHandItem())) {
            return;
        }
        // The head goes with the weapon: the same blow, the same recovery.
        var pose = WeaponHandling.first(mc.player, delta);
        double beam = pose.rumble() * (.5 + .1 * Math.sin(1.9 * pose.time()));
        float k = (float) ((1.35 * pose.climb() + beam) * mc.options.damageTiltStrength().get());
        float roll = (float) (.7 * pose.twist() * mc.options.damageTiltStrength().get());
        float strength = m.profile.shake() / 100f * (AccessibilityHolder.get().shakeReduced() ? .25f : 1);
        poses.mulPose(Axis.XP.rotationDegrees(k * strength));
        poses.mulPose(Axis.ZP.rotationDegrees(roll * strength));
    }
}
