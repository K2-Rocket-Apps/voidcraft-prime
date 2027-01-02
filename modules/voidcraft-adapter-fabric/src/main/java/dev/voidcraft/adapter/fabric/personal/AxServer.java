package dev.voidcraft.adapter.fabric.personal;

import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.personal.AxProfile;
import dev.voidcraft.model.personal.AxReport;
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

/** Runs on the server tick. Each ray, including a moving round's next sweep, enters the personal pipeline. */
final class AxServer {
    private record Pending(ItemStack stack, DimensionKey dimension, AxMode mode, long due, int pulse,
            AxProfile settings) { }
    private record Sweep(UUID owner, DimensionKey dimension, AxMode mode, Vec3 origin, Vec3 aim,
            PersonalShotProfile profile, double remaining, long id, AxProfile settings,
            boolean probe, boolean developer) { }

    private static final Map<UUID, Pending> ACTIVE = new HashMap<>();
    private static final Map<UUID, Long> INPUTS = new HashMap<>();
    private static final Map<Long, Sweep> IN_FLIGHT = new HashMap<>();
    private static final ArrayDeque<Sweep> NEXT = new ArrayDeque<>();
    private static final PersonalWeaponTuning RIFLE = PersonalWeaponTuning.rifle();
    private static final boolean TRACE = Boolean.getBoolean("voidcraft.axTrace");
    private static final double SPEED = 1.35;

    private AxServer() {
    }

    static void clear() {
        ACTIVE.clear();
        INPUTS.clear();
        IN_FLIGHT.clear();
        NEXT.clear();
        AxMetrics.clear();
    }

    static void configure(ServerPlayer player, AxProfile settings) {
        var stack = player.getMainHandItem();
        long now = player.serverLevel().getGameTime();
        if (!PersonalWeaponServer.canAct(player, true)
                || !stack.is(PersonalCombatRegistrations.ANNIHILATOR)
                || INPUTS.getOrDefault(player.getUUID(), -1L) == now) {
            return;
        }
        ACTIVE.remove(player.getUUID());
        AxMode old = AxMode.of(stack);
        AxSettings.save(stack, settings);
        INPUTS.put(player.getUUID(), now);
        if (old != AxMode.of(stack)) {
            send(player, AxMode.of(stack), AxEvent.Kind.SWITCH, player.getEyePosition(), player.getEyePosition(),
                    PersonalWeaponServer.nextSequence(), false);
        }
    }

    static void handle(ServerPlayer player, ItemStack stack, PersonalWeaponPackets.Action action, long now) {
        UUID owner = player.getUUID();
        if (INPUTS.getOrDefault(owner, -1L) == now) {
            return;
        }
        Vec3 eye = player.getEyePosition();
        AxMode mode = AxMode.of(stack);
        if (action.kind() == PersonalWeaponPackets.Kind.CYCLE_SETTING) {
            AxMode next = mode.step(action.step() < 0 ? -1 : 1);
            stack.getOrCreateTag().putInt(AxMode.TAG, next.ordinal());
            ACTIVE.remove(owner);
            INPUTS.put(owner, now);
            send(player, next, AxEvent.Kind.SWITCH, eye, eye, PersonalWeaponServer.nextSequence(), false);
        } else if (action.kind() == PersonalWeaponPackets.Kind.FIRE) {
            // Coalesce a packet burst within one simulation step. A new press can interrupt a sweep.
            INPUTS.put(owner, now);
            var settings = AxSettings.of(stack);
            if (stack.is(PersonalCombatRegistrations.ANNIHILATOR_PLAYER)) {
                var paid = mode.firePlayer(PersonalWeaponStacks.read(stack, RIFLE, now), now);
                PersonalWeaponStacks.write(stack, paid.next());
                if (!paid.fired()) {
                    var refusal = paid.refusal().orElseThrow();
                    if (refusal != dev.voidcraft.model.personal.PersonalEnergyMath.Refusal.CYCLING) {
                        PersonalWeaponServer.status(player, PersonalWeaponPackets.StatusKind.REFUSED,
                                refusal.ordinal());
                    }
                    return;
                }
                var dimension = PersonalWeaponServer.dimensionOf(player);
                fire(player, new Pending(stack, dimension, mode, now, 0, settings));
                ACTIVE.put(owner, new Pending(stack, dimension, mode, now + 1, 1, settings));
                return;
            }
            ACTIVE.put(owner, new Pending(stack, PersonalWeaponServer.dimensionOf(player), mode,
                    now + settings.charge(), 0, settings));
            if (settings.charge() > 0) {
                send(player, mode, AxEvent.Kind.CHARGE, eye, eye, PersonalWeaponServer.nextSequence(), false);
            }
        }
    }

    static void tick(MinecraftServer server) {
        long now = server.overworld().getGameTime();
        INPUTS.values().removeIf(tick -> now > tick);
        for (int n = NEXT.size(); n > 0; n--) {
            Sweep ray = NEXT.removeFirst();
            ServerPlayer p = server.getPlayerList().getPlayer(ray.owner);
            if (p != null && PersonalWeaponServer.canAct(p, ray.developer)
                    && PersonalWeaponServer.dimensionOf(p).equals(ray.dimension)) {
                submit(p, ray);
            }
        }
        var it = ACTIVE.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            Pending shot = entry.getValue();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            boolean developer = shot.stack.is(PersonalCombatRegistrations.ANNIHILATOR);
            if (player == null || !PersonalWeaponServer.canAct(player, developer)
                    || player.getMainHandItem() != shot.stack
                    || !PersonalWeaponServer.dimensionOf(player).equals(shot.dimension)) {
                it.remove();
                continue;
            }
            if (now < shot.due) {
                continue;
            }
            int duration = shot.mode == AxMode.SUPER_TORPEDO ? 1 : shot.settings.duration();
            if (shot.pulse >= duration) {
                send(player, shot.mode, AxEvent.Kind.COOL, player.getEyePosition(), player.getEyePosition(),
                        PersonalWeaponServer.nextSequence(), false);
                it.remove();
                continue;
            }
            // The player beam paid for three pulses up front. Never run a developer sweep on a field item.
            if (!developer && shot.mode.playerPulse(shot.pulse)) {
                fire(player, shot);
            } else if (developer && shot.pulse % AxMetrics.stride() == 0) {
                if (shot.pulse == 0) {
                    var state = PersonalWeaponStacks.read(shot.stack, RIFLE, now);
                    PersonalWeaponStacks.write(shot.stack, shot.mode.discharge(state, now));
                    if (TRACE) {
                        LoggerFactory.getLogger("voidcraft/ax07").info("AX07 discharge {} tick={} delay={} heat={}",
                                shot.mode, now, now - shot.due + shot.settings.charge(),
                                PersonalWeaponStacks.read(shot.stack, RIFLE, now).heat());
                    }
                }
                fire(player, shot);
            }
            entry.setValue(new Pending(shot.stack, shot.dimension, shot.mode, now + 1, shot.pulse + 1,
                    shot.settings));
        }
    }

    private static void fire(ServerPlayer player, Pending shot) {
        Vec3 eye = player.getEyePosition();
        Vec3 look = player.getLookAngle().normalize();
        Vec3 side = Vec3.directionFromRotation(0, player.getYRot() + 90);
        Vec3 up = look.cross(side).normalize();
        long serial = PersonalWeaponServer.nextSequence();
        if (shot.pulse == 0) {
            send(player, shot.mode, AxEvent.Kind.FIRE, eye, eye.add(look), serial, false);
        }
        boolean developer = shot.stack.is(PersonalCombatRegistrations.ANNIHILATOR);
        var rays = developer ? shot.mode.rays() : shot.mode.playerRays();
        int count = developer && shot.mode == AxMode.HEAVY_BEAM && AxMetrics.stride() == 1 ? 3 : rays.size();
        for (int i = 0; i < count; i++) {
            Vec3 direction = look;
            Vec3 origin = eye;
            if (i > 0 && shot.mode == AxMode.HEAVY_BEAM) {
                // Successive opposite samples spiral through the disc without a full cross-section scan.
                double angle = shot.pulse * 2.39996323 + (i - 1) * Math.PI;
                double r = shot.settings.width() * .05 * Math.sqrt((shot.pulse % 7 + 1) / 7.0);
                origin = eye.add(side.scale(r * Math.cos(angle))).add(up.scale(r * Math.sin(angle)));
            } else if (i > 0) {
                double angle = 2 * Math.PI * (i - 1) / (rays.size() - 1) + Math.PI / 4;
                double spread = Math.tan(Math.toRadians(shot.settings.spread()));
                direction = look.add(side.scale(spread * Math.cos(angle)))
                        .add(up.scale(spread * .65 * Math.sin(angle))).normalize();
            }
            var ray = rays.get(i % rays.size());
            // Extra hull samples never multiply personal or ordinary terrain hits.
            boolean probe = developer && (shot.pulse > 0 || i >= rays.size());
            submit(player, new Sweep(player.getUUID(), shot.dimension, shot.mode, origin, direction,
                    ray, ray.rangeMetres(), serial, shot.settings, probe, developer));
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
        // Player beams enter normal personal combat. Only a projectile needs native blast geometry.
        if (sweep.developer || sweep.mode == AxMode.SUPER_TORPEDO) {
            request = request.stress(sweep.settings, sweep.probe);
        } else {
            request = request.playerAx();
        }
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
        if (ray.probe && (ray.mode == AxMode.HEAVY_BEAM
                ? !ray.origin.equals(p.getEyePosition()) : outcome.shipEngineId().isEmpty())) {
            return true;
        }
        if (ray.mode == AxMode.SUPER_TORPEDO) {
            end = outcome.firstBody().map(AxServer::point).orElse(end);
            boolean hit = outcome.hit() || outcome.bodies() > 0;
            double remaining = ray.remaining - outcome.request().shot().rangeMetres();
            send(p, ray.mode, AxEvent.Kind.FLIGHT, ray.origin, end, ray.id, hit, ray.settings);
            if (!hit && outcome.continuationEu() > 0 && remaining > 0 && end.distanceToSqr(ray.origin) > .00001) {
                var rest = new PersonalShotProfile(outcome.continuationEu(), ray.profile.cycleTicks(),
                        ray.profile.heatPerShot(), ray.profile.rangeMetres());
                NEXT.add(new Sweep(ray.owner, ray.dimension, ray.mode, end, ray.aim, rest, remaining, ray.id,
                        ray.settings, false, ray.developer));
            } else {
                send(p, ray.mode, AxEvent.Kind.IMPACT, ray.origin, end, ray.id, hit, ray.settings);
            }
        } else {
            if (ray.probe && server.getTickCount() % 3 != 0 && ray.mode != AxMode.HEAVY_BEAM) {
                return true;
            }
            if (ray.probe && ray.mode == AxMode.HEAVY_BEAM && server.getTickCount() % 4 != 0) {
                return true;
            }
            send(p, ray.mode, AxEvent.Kind.RAY, ray.origin, end, ray.id, outcome.hit());
            if (ray.probe) {
                return true;
            }
            if (outcome.firstBody().isPresent()) {
                Vec3 contact = point(outcome.firstBody().orElseThrow());
                if (contact.distanceToSqr(end) > 0.001) {
                    send(p, ray.mode, AxEvent.Kind.IMPACT, ray.origin, contact, ray.id, true);
                    if (TRACE) {
                        LoggerFactory.getLogger("voidcraft/ax07").info("AX07 PIERCED {} at {}", ray.mode, contact);
                    }
                }
            }
            if (outcome.hit() && (!ray.developer || outcome.shipEngineId().isEmpty())) {
                send(p, ray.mode, AxEvent.Kind.IMPACT, ray.origin, end, ray.id, true);
            }
        }
        return true;
    }

    static void report(MinecraftServer server, AxReport r) {
        AxMetrics.report(r);
        ServerPlayer player = server.getPlayerList().getPlayer(r.shooter());
        if (player == null || r.refused() || !PersonalWeaponServer.dimensionOf(player).equals(r.dimension())) {
            return;
        }
        AxMode mode = AxMode.values()[r.profile().mode()];
        long id = PersonalWeaponServer.nextSequence();
        Vec3 from = point(r.entry());
        Vec3 to = point(r.last());
        if (r.shield() + r.field() > 0) {
            send(player, mode, r.collapsed() ? AxEvent.Kind.OVERLOAD : AxEvent.Kind.SHIELD,
                    player.getEyePosition(), from, id, true, r.profile());
        }
        if (r.damaged() > 0) {
            send(player, mode, mode == AxMode.SUPER_TORPEDO ? AxEvent.Kind.SCAR : AxEvent.Kind.IMPACT,
                    player.getEyePosition(), from, id, true, r.profile());
            if (r.depth() > 1) {
                send(player, mode, r.through() ? AxEvent.Kind.EXIT : AxEvent.Kind.SCAR,
                        from, to, id, true, r.profile());
            }
        }
    }

    private static Vec3 point(WorldPoint p) {
        return new Vec3(p.x(), p.y(), p.z());
    }

    private static void send(ServerPlayer shooter, AxMode mode, AxEvent.Kind kind, Vec3 from, Vec3 to,
            long serial, boolean hit) {
        send(shooter, mode, kind, from, to, serial, hit,
                AxSettings.of(shooter.getMainHandItem()).withMode(mode.ordinal()));
    }

    private static void send(ServerPlayer shooter, AxMode mode, AxEvent.Kind kind, Vec3 from, Vec3 to,
            long serial, boolean hit, AxProfile profile) {
        var event = new AxEvent(shooter.getId(), mode, kind, from, to, serial, hit, profile);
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
                AxMetrics.bytes(buf.readableBytes());
                ServerPlayNetworking.send(viewer, AxEvent.CHANNEL, buf);
            }
        }
    }
}
