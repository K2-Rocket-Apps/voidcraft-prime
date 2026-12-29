package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.personal.PersonalEnergyMath;
import dev.voidcraft.model.personal.PersonalShotOutcome;
import dev.voidcraft.model.personal.PersonalShotProfile;
import dev.voidcraft.model.personal.PersonalShotRequest;
import dev.voidcraft.model.personal.PersonalWeaponFamily;
import dev.voidcraft.model.personal.PersonalWeaponTuning;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import org.slf4j.LoggerFactory;

/** Runs on the server tick. Each paid ray, including a moving round's next sweep, enters the personal pipeline. */
final class AxServer {
    private record Pending(ItemStack stack, DimensionKey dimension, AxMode mode, long due, int pulse) { }
    private record Sweep(UUID owner, DimensionKey dimension, AxMode mode, Vec3 origin, Vec3 aim,
            PersonalShotProfile profile, double remaining, long id) { }

    private static final Map<UUID, Pending> CHARGES = new HashMap<>();
    private static final Map<UUID, Long> SWITCHES = new HashMap<>();
    private static final Map<Long, Sweep> IN_FLIGHT = new HashMap<>();
    private static final ArrayDeque<Sweep> NEXT = new ArrayDeque<>();
    private static final PersonalWeaponTuning RIFLE = PersonalWeaponTuning.rifle();
    private static final boolean TRACE = Boolean.getBoolean("voidcraft.axTrace");
    private static final double SPEED = 1.35;

    private AxServer() {
    }

    static void clear() {
        CHARGES.clear();
        SWITCHES.clear();
        IN_FLIGHT.clear();
        NEXT.clear();
    }

    static void handle(ServerPlayer player, ItemStack stack, PersonalWeaponPackets.Action action, long now) {
        UUID owner = player.getUUID();
        if (CHARGES.containsKey(owner) || SWITCHES.getOrDefault(owner, 0L) > now) {
            return;
        }
        Vec3 eye = player.getEyePosition();
        AxMode mode = AxMode.of(stack);
        if (action.kind() == PersonalWeaponPackets.Kind.CYCLE_SETTING) {
            AxMode next = mode.step(action.step() < 0 ? -1 : 1);
            stack.getOrCreateTag().putInt(AxMode.TAG, next.ordinal());
            SWITCHES.put(owner, now + 8);
            send(player, next, AxEvent.Kind.SWITCH, eye, eye, PersonalWeaponServer.nextSequence(), false);
        } else if (action.kind() == PersonalWeaponPackets.Kind.FIRE) {
            var state = PersonalWeaponStacks.read(stack, RIFLE, now).withSetting(mode.setting());
            var check = PersonalEnergyMath.fire(state, RIFLE, now);
            if (!check.fired()) {
                PersonalWeaponServer.status(player, PersonalWeaponPackets.StatusKind.REFUSED,
                        check.refusal().orElseThrow().ordinal());
                return;
            }
            int ticks = mode.chargeTicks();
            CHARGES.put(owner, new Pending(stack, PersonalWeaponServer.dimensionOf(player), mode, now + ticks, 0));
            send(player, mode, AxEvent.Kind.CHARGE, eye, eye, PersonalWeaponServer.nextSequence(), false);
        }
    }

    static void tick(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        SWITCHES.values().removeIf(until -> now >= until);
        for (int n = NEXT.size(); n > 0; n--) {
            Sweep ray = NEXT.removeFirst();
            ServerPlayer p = server.getPlayerList().getPlayer(ray.owner);
            if (p != null && PersonalWeaponServer.dimensionOf(p).equals(ray.dimension)) {
                submit(p, ray);
            }
        }
        var it = CHARGES.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Pending shot = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null || !PersonalWeaponServer.canAct(player) || player.getMainHandItem() != shot.stack
                    || !PersonalWeaponServer.dimensionOf(player).equals(shot.dimension)) {
                it.remove();
                continue;
            }
            if (now < shot.due) {
                continue;
            }
            var state = PersonalWeaponStacks.read(shot.stack, RIFLE, now).withSetting(shot.mode.setting());
            var fire = PersonalEnergyMath.fire(state, RIFLE, now);
            if (!fire.fired()) {
                it.remove();
                continue;
            }
            PersonalWeaponStacks.write(shot.stack, fire.next());
            fire(player, shot, fire.shot().orElseThrow());
            if (shot.mode == AxMode.HEAVY_BEAM && shot.pulse < 2) {
                entry.setValue(new Pending(shot.stack, shot.dimension, shot.mode, fire.next().cooldownUntilTick(),
                        shot.pulse + 1));
            } else {
                it.remove();
            }
        }
    }

    private static void fire(ServerPlayer player, Pending shot, PersonalShotProfile paid) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 side = Vec3.directionFromRotation(0, player.getYRot() + 90);
        Vec3 up = look.cross(side).normalize();
        long serial = PersonalWeaponServer.nextSequence();
        if (shot.pulse == 0) {
            send(player, shot.mode, AxEvent.Kind.FIRE, eye, eye.add(look), serial, false);
        }
        var rays = shot.mode.rays();
        for (int i = 0; i < rays.size(); i++) {
            Vec3 direction = look;
            if (i > 0) {
                double angle = 2 * Math.PI * (i - 1) / (rays.size() - 1) + Math.PI / 4;
                direction = look.add(side.scale(0.195 * Math.cos(angle)))
                        .add(up.scale(0.127 * Math.sin(angle))).normalize();
            }
            var ray = rays.get(i);
            submit(player, new Sweep(player.getUUID(), shot.dimension, shot.mode, eye, direction,
                    ray, ray.rangeMetres(), serial));
        }
        if (TRACE) {
            LoggerFactory.getLogger("voidcraft/ax07").info("AX07 paid {} EU {} pulse {}", paid.energyEu(),
                    shot.mode, shot.pulse);
        }
    }

    private static void submit(ServerPlayer player, Sweep sweep) {
        if (IN_FLIGHT.size() >= 1024) {
            return;
        }
        Vec3 from = sweep.origin;
        Vec3 aim = sweep.aim;
        var profile = sweep.profile;
        if (sweep.mode == AxMode.SUPER_TORPEDO) {
            profile = new PersonalShotProfile(profile.energyEu(), profile.cycleTicks(), profile.heatPerShot(),
                    Math.min(SPEED, sweep.remaining));
        }
        var request = new PersonalShotRequest(sweep.owner, player.getId(),
                Optional.of(new DamageProvenance(ActorKeys.fromUuid(sweep.owner), Optional.empty(), Optional.empty())),
                sweep.dimension, new WorldPoint(from.x, from.y, from.z), new WorldVector(aim.x, aim.y, aim.z),
                PersonalWeaponFamily.RIFLE, sweep.mode.setting(), profile, PersonalWeaponServer.nextSequence());
        if (PersonalWeaponServer.submitAx(request)) {
            IN_FLIGHT.put(request.sequence(), sweep);
        }
    }

    static boolean resolved(MinecraftServer server, PersonalShotOutcome outcome) {
        Sweep ray = IN_FLIGHT.remove(outcome.request().sequence());
        if (ray == null) {
            return false;
        }
        ServerPlayer p = server.getPlayerList().getPlayer(ray.owner);
        if (p == null || !PersonalWeaponServer.dimensionOf(p).equals(ray.dimension)) {
            return true;
        }
        Vec3 end = point(outcome.endpoint());
        if (ray.mode == AxMode.SUPER_TORPEDO) {
            end = outcome.firstBody().map(AxServer::point).orElse(end);
            boolean hit = outcome.hit() || outcome.bodies() > 0;
            double remaining = ray.remaining - outcome.request().shot().rangeMetres();
            send(p, ray.mode, AxEvent.Kind.FLIGHT, ray.origin, end, ray.id, hit);
            if (!hit && remaining > 0 && end.distanceToSqr(ray.origin) > 0.00001) {
                NEXT.add(new Sweep(ray.owner, ray.dimension, ray.mode, end, ray.aim, ray.profile, remaining, ray.id));
            } else {
                send(p, ray.mode, AxEvent.Kind.IMPACT, ray.origin, end, ray.id, hit);
            }
        } else {
            send(p, ray.mode, AxEvent.Kind.RAY, ray.origin, end, ray.id, outcome.hit());
            if (outcome.firstBody().isPresent()) {
                Vec3 contact = point(outcome.firstBody().orElseThrow());
                if (contact.distanceToSqr(end) > 0.001) {
                    send(p, ray.mode, AxEvent.Kind.IMPACT, ray.origin, contact, ray.id, true);
                    if (TRACE) {
                        LoggerFactory.getLogger("voidcraft/ax07").info("AX07 PIERCED {} at {}", ray.mode, contact);
                    }
                }
            }
            if (outcome.hit()) {
                send(p, ray.mode, AxEvent.Kind.IMPACT, ray.origin, end, ray.id, true);
            }
        }
        return true;
    }

    private static Vec3 point(WorldPoint p) {
        return new Vec3(p.x(), p.y(), p.z());
    }

    private static void send(ServerPlayer shooter, AxMode mode, AxEvent.Kind kind, Vec3 from, Vec3 to,
            long serial, boolean hit) {
        var event = new AxEvent(shooter.getId(), mode, kind, from, to, serial, hit);
        if (TRACE) {
            LoggerFactory.getLogger("voidcraft/ax07").info("AX07 {} {} {} {} hit={}", mode, kind, serial, to, hit);
        }
        double range = PersonalWeaponServer.BROADCAST_RADIUS_METRES;
        for (ServerPlayer viewer : shooter.serverLevel().players()) {
            if (Math.min(viewer.distanceToSqr(from), viewer.distanceToSqr(to)) <= range * range
                    && PersonalWeaponServer.visible(viewer, shooter)
                    && ServerPlayNetworking.canSend(viewer, AxEvent.CHANNEL)) {
                var buf = PacketByteBufs.create();
                event.write(buf);
                ServerPlayNetworking.send(viewer, AxEvent.CHANNEL, buf);
            }
        }
    }
}
