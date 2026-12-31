package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.weapon.WeaponFireClientState;
import dev.voidcraft.client.tactical.holo.WeaponFamily;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.model.firecontrol.BankSector;
import dev.voidcraft.model.firecontrol.WeaponBank;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Shot traces in table coordinates, from this ship's actual weapon packets. */
final class TacticalBarrels {
    record Lamp(WeaponFamily family, double x, double y, double z, int bankIndex) {
    }

    record Beam(Lamp lamp, long at, double dx, double dy, double dz) {
    }

    private static final WeaponKind[] KINDS = WeaponKind.values();
    private final List<Lamp> lights = new ArrayList<>();
    private final List<Beam> recent = new ArrayList<>();
    private final boolean[] held = new boolean[WeaponBank.COUNT];
    private long last = -1;
    private double cx, cy, cz, metre;

    static int bankIndex(WeaponFamily family, BlockFacing facing) {
        var bank = family.bank().orElse(null);
        if (bank == null) {
            return -1;
        }
        var forward = new ModelVector(facing.stepX(), facing.stepY(), facing.stepZ());
        return new WeaponBank(bank, BankSector.of(forward)).index();
    }

    // A bank identifies a side and family, never individual slots in a mixed bank.
    void readBanks(List<BankReadiness> rows) {
        Arrays.fill(held, false);
        for (var row : rows) {
            held[row.bank().index()] = row.ready() == 0;
        }
    }

    boolean unavailable(int index) {
        return index >= 0 && held[index];
    }

    void build(OwnShipHull.Model model, BlockRegion bounds) {
        lights.clear();
        recent.clear();
        last = -1;
        metre = 2. / model.metres();
        if (bounds != null) {
            cx = (bounds.min().x() + bounds.max().x() + 1.) * .5;
            cy = (bounds.min().y() + bounds.max().y() + 1.) * .5;
            cz = (bounds.min().z() + bounds.max().z() + 1.) * .5;
        }
        for (var mount : model.mounts()) {
            var at = mount.cell();
            int bank = bankIndex(mount.family(), mount.facing());
            lights.add(bounds == null ? new Lamp(mount.family(), mount.x(), mount.y(), mount.z(), bank)
                    : new Lamp(mount.family(), (at.x() + .5 - cx) * metre,
                            (at.y() + .5 - cy) * metre, (at.z() + .5 - cz) * metre, bank));
        }
        if (bounds == null) {
            metre = 0;
        }
    }

    void defense(WeaponFamily family, double x, double y, double z) {
        lights.add(new Lamp(family, x, y, z, -1));
    }

    List<Lamp> lamps() {
        return lights;
    }

    List<Beam> shots() {
        return recent;
    }

    boolean hot(Lamp lamp, long now) {
        for (var shot : recent) {
            if (shot.lamp() == lamp && now - shot.at() < 250) {
                return true;
            }
        }
        return false;
    }

    void observe(long ship, long now) {
        recent.removeIf(shot -> now - shot.at() >= 500);
        long tick = WeaponFireClientState.tick();
        if (metre == 0 || last == tick) {
            return;
        }
        for (var beam : WeaponFireClientState.effects().tracers(tick)) {
            int kind = beam.weaponKindOrdinal();
            if (beam.shipId() != ship || beam.startTick() < last || tick - beam.startTick() >= 10
                    || kind < 0 || kind >= KINDS.length) {
                continue;
            }
            var origin = beam.origin();
            var end = beam.endpoint();
            double dx = end.x() - origin.x(), dy = end.y() - origin.y(), dz = end.z() - origin.z();
            double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (!Double.isFinite(length) || length < .01) {
                continue;
            }
            var family = WeaponFamily.of(KINDS[kind]);
            Lamp nearest = null;
            double best = 9 * metre * metre;
            for (var lamp : lights) {
                if (lamp.family() != family) {
                    continue;
                }
                double x = (origin.x() - cx) * metre - lamp.x();
                double y = (origin.y() - cy) * metre - lamp.y();
                double z = (origin.z() - cz) * metre - lamp.z();
                double distance = x * x + y * y + z * z;
                if (distance < best) {
                    best = distance;
                    nearest = lamp;
                }
            }
            if (nearest != null) {
                long at = now - 50 * (tick - beam.startTick());
                Lamp lamp = nearest;
                recent.removeIf(shot -> shot.lamp() == lamp);
                recent.add(new Beam(lamp, at, dx / length, dy / length, dz / length));
            }
        }
        last = tick;
    }
}
