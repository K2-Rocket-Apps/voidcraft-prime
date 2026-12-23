package dev.voidcraft.bootstrap.weapon;

import dev.voidcraft.adapter.fabric.weapon.FlakTurretBroadcast;
import dev.voidcraft.adapter.fabric.weapon.FlakTurretPackets;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.projectile.FlakBurstEvent;
import dev.voidcraft.domain.projectile.FlakShotEvent;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.weapon.NullstarLaunch;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.MinecraftServer;

/**
 * What the client needs to draw a flak turret (Issue #716): each shot, as the server committed it, and
 * a slow stream of where each turret is laying and how charged it is.
 *
 * <p>Presentation only. A shot packet is sent from the same {@link FlakShotEvent} the shell was
 * registered from, so a barrel recoils on the shot the server fired and never on a guess; the heading it
 * carries is the shell's own, turned into the ship's frame. The lay is toward the firing ship's guiding
 * lock, the same lock the fuse is cut from; a turret with no lock is reported idle and scans on the
 * client. Status for one ship is sent only when it changes (to 1/64 of a unit and 1/255 of the
 * capacitor) or every {@link #REFRESH_TICKS}, and at most {@link FlakTurretPackets#MAX_TURRETS} turrets.
 */
public final class FlakTurretPresentation implements ProjectileEffectHook {

    /** How often the lay is looked at, server ticks. */
    public static final int PERIOD_TICKS = 4;

    /** How often an unchanged lay is sent again, so a client that joined late catches up. */
    public static final int REFRESH_TICKS = 40;

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final ComponentRegistry registry;
    private final NullstarLaunch.LockLookup locks;
    private final Map<ShipKey, FlakTurretPackets.Status> lastSent = new HashMap<>();
    private final Map<ShipKey, Long> lastSentAt = new HashMap<>();

    /**
     * @param server the running server
     * @param ships frames and VS ids
     * @param registry where the mounts and their capacitors are
     * @param locks each firing ship's guiding lock
     */
    public FlakTurretPresentation(MinecraftServer server, ReplicatedShips ships, ComponentRegistry registry,
            NullstarLaunch.LockLookup locks) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.registry = Objects.requireNonNull(registry, "registry");
        this.locks = Objects.requireNonNull(locks, "locks");
    }

    @Override
    public void onFlakShot(FlakShotEvent event) {
        Objects.requireNonNull(event, "event");
        Optional<Long> engineId = ships.engineIdFor(event.ship());
        if (engineId.isEmpty()) {
            return;
        }
        Optional<ShipFrame> frame = frameOf(engineId.get());
        var record = registry.get(event.mount(), event.ship());
        if (frame.isEmpty() || !record.isAvailable()) {
            return;
        }
        FlakTurretPackets.Shot shot = shotOf(engineId.get(), record.orElseThrow().placement().cell(), event,
                frame.get());
        FlakTurretBroadcast.shot(server, event.dimension().namespace(), event.dimension().path(),
                event.muzzle().x(), event.muzzle().y(), event.muzzle().z(), shot);
    }

    @Override
    public void onFlakBurst(FlakBurstEvent event) {
        Objects.requireNonNull(event, "event");
        FlakTurretBroadcast.burst(server, event.dimension().namespace(), event.dimension().path(), burstOf(event));
    }

    /**
     * Looks at every ship's turrets every {@link #PERIOD_TICKS} and sends what changed.
     *
     * @param serverTick the server's tick count
     */
    public void tick(long serverTick) {
        if (serverTick % PERIOD_TICKS != 0) {
            return;
        }
        Set<ShipKey> seen = new HashSet<>();
        for (ShipHandle handle : ships.directory().activeShips()) {
            ShipKey ship = handle.ship();
            List<ComponentRecord> mounts = flakMountsOf(ship);
            if (mounts.isEmpty()) {
                continue;
            }
            seen.add(ship);
            Optional<Long> engineId = ships.engineIdFor(ship);
            var frame = ships.state().frameOf(handle);
            if (engineId.isEmpty() || !frame.isAvailable()) {
                continue;
            }
            ShipFrame live = frame.orElseThrow();
            Optional<WorldPoint> target = locks.lockFor(ship).flatMap(this::targetPointOf);
            List<FlakTurretPackets.Turret> turrets = new ArrayList<>(mounts.size());
            for (ComponentRecord mount : mounts) {
                turrets.add(turretOf(mount, live, target));
            }
            FlakTurretPackets.Status status = new FlakTurretPackets.Status(engineId.get(), turrets);
            Long at = lastSentAt.get(ship);
            if (status.equals(lastSent.get(ship)) && at != null && serverTick - at < REFRESH_TICKS) {
                continue;
            }
            lastSent.put(ship, status);
            lastSentAt.put(ship, serverTick);
            WorldPoint anchor = live.worldAnchor();
            FlakTurretBroadcast.status(server, live.dimension().namespace(), live.dimension().path(),
                    anchor.x(), anchor.y(), anchor.z(), status);
        }
        lastSent.keySet().retainAll(seen);
        lastSentAt.keySet().retainAll(seen);
    }

    private List<ComponentRecord> flakMountsOf(ShipKey ship) {
        List<ComponentRecord> mounts = new ArrayList<>();
        for (ComponentRecord record : registry.byCapability(ship, WeaponTypes.WEAPON_MOUNT)) {
            if (record.extension().orElse(null) instanceof WeaponExtension weapon
                    && weapon.kind() == WeaponKind.FLAK) {
                mounts.add(record);
                if (mounts.size() == FlakTurretPackets.MAX_TURRETS) {
                    break;
                }
            }
        }
        return mounts;
    }

    private Optional<WorldPoint> targetPointOf(TargetRef target) {
        var handle = ships.directory().resolve(target.ship());
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        var frame = ships.state().frameOf(handle.orElseThrow());
        return frame.isAvailable() ? Optional.of(frame.orElseThrow().worldAnchor()) : Optional.empty();
    }

    private Optional<ShipFrame> frameOf(long engineId) {
        Optional<ShipHandle> handle = ships.handleForEngineId(engineId);
        if (handle.isEmpty()) {
            return Optional.empty();
        }
        var frame = ships.state().frameOf(handle.get());
        return frame.isAvailable() ? Optional.of(frame.orElseThrow()) : Optional.empty();
    }

    /**
     * The shot packet for one shell: its heading turned into the firing ship's frame.
     *
     * @param shipId the firing ship's VS id
     * @param cell the mount's cell
     * @param event the shot
     * @param frame the firing ship's frame
     * @return the packet
     */
    static FlakTurretPackets.Shot shotOf(long shipId, BlockCell cell, FlakShotEvent event, ShipFrame frame) {
        ModelVector heading = unit(frame.toModel(event.velocity()));
        return new FlakTurretPackets.Shot(shipId, cell.x(), cell.y(), cell.z(), event.grade().ordinal(),
                event.barrage() ? event.barrageIndex() : -1,
                (float) heading.x(), (float) heading.y(), (float) heading.z(), event.key().value());
    }

    /**
     * The burst packet for one shell: where it went off, its class and seed.
     *
     * @param event the burst
     * @return the packet
     */
    static FlakTurretPackets.Burst burstOf(FlakBurstEvent event) {
        int ships = (int) event.hits().stream().filter(hit -> !hit.terrain()).count();
        return new FlakTurretPackets.Burst(event.key().value(), event.point().x(), event.point().y(),
                event.point().z(), event.grade().ordinal(), event.trigger().ordinal(), ships);
    }

    /**
     * One turret's lay: toward the target in the ship's frame, quantised so a still target sends nothing.
     *
     * @param mount the mount
     * @param frame its ship's frame
     * @param target the locked ship's anchor, or empty
     * @return the turret
     */
    static FlakTurretPackets.Turret turretOf(ComponentRecord mount, ShipFrame frame, Optional<WorldPoint> target) {
        BlockCell cell = mount.placement().cell();
        int charge = 0;
        if (mount.extension().orElse(null) instanceof WeaponExtension weapon) {
            int capacity = WeaponTuning.forKind(WeaponKind.FLAK, mount.grade()).capacitorCapacity();
            charge = capacity <= 0 ? 0 : (int) Math.round(255.0 * weapon.state().capacitorCharge() / capacity);
        }
        if (target.isEmpty()) {
            return new FlakTurretPackets.Turret(cell.x(), cell.y(), cell.z(), 0f, 0f, 0f, false, charge);
        }
        ModelVector aim = frame.toModel(target.get()).minus(cell.centreInModel());
        if (!(aim.length() > 1e-6)) {
            return new FlakTurretPackets.Turret(cell.x(), cell.y(), cell.z(), 0f, 0f, 0f, false, charge);
        }
        ModelVector unit = unit(aim);
        return new FlakTurretPackets.Turret(cell.x(), cell.y(), cell.z(), quantise(unit.x()), quantise(unit.y()),
                quantise(unit.z()), true, charge);
    }

    private static float quantise(double value) {
        return (float) (Math.round(value * 64.0) / 64.0);
    }

    private static ModelVector unit(ModelVector vector) {
        double length = vector.length();
        return length > 1e-9 ? vector.scaled(1.0 / length) : new ModelVector(0, 1, 0);
    }
}
