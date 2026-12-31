package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.contract.sensor.HullSilhouetteProjection;
import dev.voidcraft.contract.sensor.HullSilhouetteProjection.Marker;
import dev.voidcraft.model.targeting.AimSpec;
import dev.voidcraft.model.targeting.TargetGroup;
import java.util.ArrayList;
import java.util.List;

/** Choose a camera for the currently disclosed picks, measuring occlusion only against the scanned shell. */
final class TacticalEye {
    private static final double[] ELEVATION = {.50, .42, .36, .80, .72, .50, .55, .74};
    private double tx, ty, tz;
    double x, y, z;
    private long at = -1;
    private HullSilhouetteProjection source;

    void centre() {
        tx = ty = tz = 0;
    }

    void follow(TacticalHoloScreen screen, TacticalHoloFrame f, HullSilhouetteProjection hull,
            List<TargetDesk.Part> parts, double width, double focal, double unit, double gain) {
        if (hull == null) {
            // The own-ship pages must never inherit the enemy subsystem's look-at point.
            x = y = z = tx = ty = tz = 0;
            source = null;
            return;
        }
        if (at != screen.focusAt || source == null || !hull.contact().equals(source.contact())) {
            at = screen.focusAt;
            tx = ty = tz = 0;
            if (TargetDesk.aim(f) instanceof AimSpec.Salvo order && !order.whole()
                    && !f.config.motionReduced()) {
                choose(screen, f, order, hull, parts, width, focal, unit);
            } else {
                screen.targetZoom = 1;
                screen.panX = screen.panY = 0;
            }
        }
        if (source == null || !hull.contact().equals(source.contact())) {
            gain = 1;
        }
        source = hull;
        x += (tx - x) * gain;
        y += (ty - y) * gain;
        z += (tz - z) * gain;
    }

    private void choose(TacticalHoloScreen screen, TacticalHoloFrame f, AimSpec.Salvo order,
            HullSilhouetteProjection hull, List<TargetDesk.Part> parts, double width, double focal, double unit) {
        List<Marker> picks = new ArrayList<>();
        dev.voidcraft.model.sensor.PowerNetworkReading selectedNetwork = null;
        for (var net : TargetDesk.networks(TargetDesk.contact(f))) {
            if (net.index() == order.networkIndex() && net.version() == order.networkVersion()) {
                selectedNetwork = net;
            }
        }
        double pitch = .5;
        for (var part : parts) {
            var cell = part.cell();
            if (cell == null || part.hp() == 0 || (!part.picked(order)
                    && (selectedNetwork == null || !part.on(selectedNetwork)))) {
                continue;
            }
            if (picks.isEmpty()) {
                for (var group : TargetGroup.values()) {
                    if (group.onPanel(part.type(), part.function())) {
                        pitch = ELEVATION[group.ordinal()];
                        break;
                    }
                }
            }
            part.marker(hull).ifPresent(picks::add);
        }
        if (picks.isEmpty()) {
            return;
        }
        for (Marker pin : picks) {
            tx += pin.x() / picks.size();
            ty += pin.y() / picks.size();
            tz += pin.z() / picks.size();
        }
        double radius = 0;
        for (Marker pin : picks) {
            double dx = pin.x() - tx, dy = pin.y() - ty, dz = pin.z() - tz;
            radius = Math.max(radius, Math.sqrt(dx * dx + dy * dy + dz * dz));
        }
        double best = Double.NEGATIVE_INFINITY, want = screen.targetYaw;
        for (int i = 0; i < 16; i++) {
            double yaw = i * Math.PI / 8 + .2;
            for (int k = 0; k < 2; k++) {
                double elevation = k == 0 ? pitch : pitch > .6 ? .45 : .95;
                double score = 0;
                for (Marker pin : picks) {
                    score += visible(hull, pin, yaw, elevation);
                }
                score = score / picks.size() + .10 * Math.abs(Math.sin(yaw)) * (radius > .5 ? 1 : .3)
                        - (k == 1 ? .07 : 0) - .025 * (1 - Math.cos(yaw - want));
                if (score > best) {
                    best = score;
                    screen.targetYaw = yaw;
                    screen.targetPitch = elevation;
                }
            }
        }
        double extent = Math.max(radius, 2.4 / hull.resolution());
        double zoom = Math.min(1.9, Math.max(.84, (picks.size() == 1 ? 16 * unit : width * .19)
                * 3.5 / (extent * .975 * focal)));
        double amount = Math.max(0, Math.min(1, (zoom - .95) / .35));
        tx *= amount;
        ty *= amount;
        tz *= amount;
        screen.panX = screen.panY = 0;
        screen.targetZoom = Math.max(1, zoom * .84);
    }

    private static double visible(HullSilhouetteProjection hull, Marker pin, double yaw, double pitch) {
        double scale = .5 * hull.resolution();
        double x = pin.x() * scale + hull.sizeX() * .5, y = pin.y() * scale + hull.sizeY() * .5;
        double z = pin.z() * scale + hull.sizeZ() * .5;
        double dx = Math.sin(yaw) * Math.cos(pitch), dy = Math.sin(pitch), dz = -Math.cos(yaw) * Math.cos(pitch);
        int blocked = 0;
        for (int e = 1; e <= 26 && blocked < 6; e++) {
            double t = e * 1.01;
            if (hull.occupied((int) Math.floor(x + dx * t), (int) Math.floor(y + dy * t),
                    (int) Math.floor(z + dz * t))) {
                blocked++;
            }
        }
        return blocked == 0 ? 1 : .30 / blocked;
    }
}
