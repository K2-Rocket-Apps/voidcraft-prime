package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.space.SkyProjectionClientState;
import dev.voidcraft.client.seat.holo.DashGeometry;
import dev.voidcraft.client.seat.holo.RadarGlobe;
import dev.voidcraft.client.seat.holo.SeatHudModel;
import dev.voidcraft.client.space.SkyPalette;
import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * The cockpit's dash (ADR-0131 Amendment 2), laid out as the owner's reference lays out a fighter's: a Shield Status
 * fan on the left, a Tactical Map grid in the middle and a Sensor Radar disc on the right, along the bottom of the
 * screen. Each draws only what the seat's own reports carry: the faces from the systems report, the map and the radar
 * from the radar globe's picture (the seat's own disclosed contacts; {@link DashGeometry} says how nothing is placed at
 * a range it was not told), the Sun and planets from the sky projection. A feed that has not arrived reads NO FEED.
 *
 * <p>Light is drawn first ({@link #draw}), inside the HUD's additive batch; the words after it ({@link #words}).
 */
final class CockpitDash {

    /** The four faces round the fan, in the order they are drawn: fore, starboard, aft, port. */
    private static final int[] FAN_FACES = {0, 3, 1, 2};
    private static final String[] FAN_NAMES = {"FWD", "STBD", "AFT", "PORT"};
    /** Where each fan face's arc is centred, radians clockwise from screen right. */
    private static final double[] FAN_ANGLES = {-Math.PI / 2.0, 0.0, Math.PI / 2.0, Math.PI};
    private static final int FAN_SEGMENTS = 5;
    private static final double FAN_SPAN = Math.PI * 0.42;
    /** The most bodies of the sky the radar names: the Sun and the planets a pilot steers by, never a field of them. */
    private static final int MAX_BODIES = 6;

    private CockpitDash() {
    }

    /** Where the three dash panels stand, from the screen's size. */
    record Places(double y0, double y1, double shieldX0, double shieldX1, double mapX0, double mapX1, double radarX0,
            double radarX1) {

        static Places of(double w, double h) {
            return new Places(h * 0.715, h * 0.975, w * 0.03, w * 0.255, w * 0.34, w * 0.66, w * 0.745, w * 0.97);
        }
    }

    // ------------------------------------------------------------------ light

    static void draw(HudInk ink, Places p, SeatPanelPainter.Inputs in, RadarGlobe.Picture globe, double[] worldToSeat,
            long[] faceHitAt, long hitFlashMs, long nowMs, boolean still, double traced, double brackets) {
        double chamfer = ink.width * 0.008;
        ink.frame(p.shieldX0(), p.y0(), p.shieldX1(), p.y1(), chamfer, traced, brackets, HudInk.INK);
        ink.frame(p.mapX0(), p.y0(), p.mapX1(), p.y1(), chamfer, traced, brackets, HudInk.INK);
        ink.frame(p.radarX0(), p.y0(), p.radarX1(), p.y1(), chamfer, traced, brackets, HudInk.INK);
        double header = p.y0() + ink.line * 1.5;
        ink.hair(p.shieldX0() + ink.line * 0.5, header, p.shieldX1() - ink.line * 0.5, header, HudInk.INK, 0.3);
        ink.hair(p.mapX0() + ink.line * 0.5, header, p.mapX1() - ink.line * 0.5, header, HudInk.INK, 0.3);
        ink.hair(p.radarX0() + ink.line * 0.5, header, p.radarX1() - ink.line * 0.5, header, HudInk.INK, 0.3);
        shieldFan(ink, p, in.own(), faceHitAt, hitFlashMs, nowMs);
        boolean feed = ScienceClientState.current().isPresent();
        tacticalMap(ink, p, globe, feed, nowMs, still);
        sensorRadar(ink, p, globe, feed, nowMs, still);
        bodies(ink, p, worldToSeat, in.accessibility().colorSafePalette(), false);
    }

    /** A top-down hull with an arc of segments off each side, lit by that face's charge. */
    private static void shieldFan(HudInk ink, Places p, SeatHudModel.OwnShip own, long[] faceHitAt, long hitFlashMs,
            long nowMs) {
        double cx = fanX(p);
        double cy = fanY(ink, p);
        double r = fanRadius(ink, p);
        // Her hull, seen from above, nose up: a dart.
        double s = r * 0.42;
        ink.line(cx, cy - s, cx + s * 0.55, cy + s * 0.8, HudInk.INK, 0.8);
        ink.line(cx + s * 0.55, cy + s * 0.8, cx, cy + s * 0.45, HudInk.INK, 0.8);
        ink.line(cx, cy + s * 0.45, cx - s * 0.55, cy + s * 0.8, HudInk.INK, 0.8);
        ink.line(cx - s * 0.55, cy + s * 0.8, cx, cy - s, HudInk.INK, 0.8);
        for (int i = 0; i < FAN_FACES.length; i++) {
            int index = FAN_FACES[i];
            Optional<SeatHudModel.Face> face = own.faces().size() > index ? Optional.of(own.faces().get(index))
                    : Optional.empty();
            boolean struck = faceHitAt[index] != 0 && nowMs - faceHitAt[index] < hitFlashMs;
            int rgb = face.map(CockpitDash::faceRgb).orElse(HudInk.DIM);
            int lit = face.map(f -> f.fitted() && f.enabled() && !f.collapsed()
                    ? DashGeometry.lit(f.chargePermille(), FAN_SEGMENTS) : 0).orElse(0);
            double step = FAN_SPAN / FAN_SEGMENTS;
            double start = FAN_ANGLES[i] - FAN_SPAN / 2.0;
            for (int segment = 0; segment < FAN_SEGMENTS; segment++) {
                double a0 = start + segment * step + step * 0.12;
                double a1 = a0 + step * 0.76;
                boolean on = segment < lit;
                int colour = struck ? HudInk.AMBER : rgb;
                for (int band = 0; band < 3; band++) {
                    ink.arc(cx, cy, r * (0.92 + band * 0.07), a0, a1, colour, on ? 0.9 - band * 0.15 : 0.12);
                }
            }
        }
    }

    private static double fanX(Places p) {
        return (p.shieldX0() + p.shieldX1()) / 2.0;
    }

    private static double fanY(HudInk ink, Places p) {
        return (p.y0() + ink.line * 1.5 + p.y1() - ink.line * 1.4) / 2.0;
    }

    private static double fanRadius(HudInk ink, Places p) {
        return Math.min((p.shieldX1() - p.shieldX0()) * 0.2, (p.y1() - p.y0() - ink.line * 6.0) * 0.5);
    }

    private static int faceRgb(SeatHudModel.Face face) {
        if (!face.fitted()) {
            return HudInk.DIM;
        }
        if (face.collapsed()) {
            return HudInk.RED;
        }
        return face.chargePermille() < 300 ? HudInk.AMBER : HudInk.GLOW;
    }

    /**
     * A grid, nose up, zoomed to the positioned contacts (DashGeometry#mapRange): the close picture, every contact an
     * icon in its relation's shape, at one scale on both axes so a bearing on the map is the bearing out there. A
     * contact past the map's reach stands on its rim with an outward chevron; a bearing-only one is a strobe on the
     * rim.
     */
    private static void tacticalMap(HudInk ink, Places p, RadarGlobe.Picture globe, boolean feed, long nowMs,
            boolean still) {
        double x0 = p.mapX0() + ink.line * 0.6;
        double x1 = p.mapX1() - ink.line * 0.6;
        double y0 = p.y0() + ink.line * 2.0;
        double y1 = p.y1() - ink.line * 0.6;
        double cx = (x0 + x1) / 2.0;
        double cy = (y0 + y1) / 2.0;
        double half = Math.min(x1 - x0, y1 - y0) / 2.0;
        // The grid: square cells, three to the map's half height, centred on her.
        double cell = half / 3.0;
        if (cell > 1.0) {
            for (double gx = cx - Math.floor((cx - x0) / cell) * cell; gx <= x1 + 0.5; gx += cell) {
                ink.hair(gx, y0, gx, y1, HudInk.INK, Math.abs(gx - cx) < 0.5 ? 0.3 : 0.12);
            }
            for (double gy = cy - Math.floor((cy - y0) / cell) * cell; gy <= y1 + 0.5; gy += cell) {
                ink.hair(x0, gy, x1, gy, HudInk.INK, Math.abs(gy - cy) < 0.5 ? 0.3 : 0.12);
            }
        }
        ink.arc(cx, cy, half, 0.0, Math.PI * 2.0, HudInk.INK, 0.25);
        // Her own icon: a chevron pointing up, the way the chair faces.
        double s = ink.line * 0.55;
        ink.line(cx, cy - s, cx + s * 0.7, cy + s * 0.7, HudInk.TEXT, 0.95);
        ink.line(cx + s * 0.7, cy + s * 0.7, cx, cy + s * 0.25, HudInk.TEXT, 0.95);
        ink.line(cx, cy + s * 0.25, cx - s * 0.7, cy + s * 0.7, HudInk.TEXT, 0.95);
        ink.line(cx - s * 0.7, cy + s * 0.7, cx, cy - s, HudInk.TEXT, 0.95);
        if (!feed) {
            return;
        }
        double mapRange = DashGeometry.mapRange(globe);
        for (RadarGlobe.Blip blip : globe.blips()) {
            int rgb = SeatScreenHud.relationRgb(blip.relation());
            if (blip.kind() == RadarGlobe.Kind.BEARING) {
                strobe(ink, cx, cy, half, DashGeometry.bearing(blip), rgb);
                continue;
            }
            DashGeometry.Flat flat = DashGeometry.place(blip, globe.rangeMetres(), mapRange);
            double bx = cx + flat.x() * half;
            double by = cy + flat.y() * half;
            icon(ink, bx, by, ink.line * 0.7, blip.relation(), rgb, 0.95);
            if (flat.clipped()) {
                outward(ink, bx, by, flat.x(), flat.y(), ink.line * 0.5, rgb);
            }
            if (blip.selected()) {
                corners(ink, bx, by, ink.line * 1.05, ink.line * 0.35, HudInk.AMBER, 0.95);
            }
            if (blip.locked()) {
                double spin = still ? 0.0 : nowMs / 500.0;
                for (int i = 0; i < 3; i++) {
                    double a0 = spin + i * Math.PI * 2.0 / 3.0;
                    ink.arc(bx, by, ink.line * 1.3, a0, a0 + 1.2, HudInk.RED, 0.9);
                }
            }
        }
    }

    /** A disc, nose up, at the globe's own range: the wide picture, with a sweep. */
    private static void sensorRadar(HudInk ink, Places p, RadarGlobe.Picture globe, boolean feed, long nowMs,
            boolean still) {
        double cx = radarX(p);
        double cy = radarY(ink, p);
        double r = radarRadius(ink, p);
        for (int ring = 1; ring <= 4; ring++) {
            ink.arc(cx, cy, r * ring / 4.0, 0.0, Math.PI * 2.0, HudInk.INK, ring == 4 ? 0.55 : 0.2);
        }
        // Tick marks every 10 degrees on the rim, longer every 30.
        for (int deg = 0; deg < 360; deg += 10) {
            double a = Math.toRadians(deg);
            double inner = r * (deg % 30 == 0 ? 0.92 : 0.96);
            ink.hair(cx + Math.cos(a) * inner, cy + Math.sin(a) * inner, cx + Math.cos(a) * r, cy + Math.sin(a) * r,
                    HudInk.INK, 0.4);
        }
        ink.hair(cx - r, cy, cx + r, cy, HudInk.INK, 0.15);
        ink.hair(cx, cy - r, cx, cy + r, HudInk.INK, 0.15);
        ink.dot(cx, cy, ink.line * 0.18, HudInk.TEXT, 0.95);
        if (!feed) {
            return;
        }
        // The sweep: a bright arm and a fading wake behind it. With reduced motion it stands still, pointing ahead.
        double sweep = still ? -Math.PI / 2.0 : (nowMs % 4000L) / 4000.0 * Math.PI * 2.0 - Math.PI / 2.0;
        ink.line(cx, cy, cx + Math.cos(sweep) * r, cy + Math.sin(sweep) * r, HudInk.GLOW, 0.75);
        for (int i = 1; i <= 6; i++) {
            double a = sweep - i * 0.07;
            ink.hair(cx, cy, cx + Math.cos(a) * r, cy + Math.sin(a) * r, HudInk.GLOW, 0.35 * (1.0 - i / 7.0));
        }
        double range = DashGeometry.radarRange(globe);
        for (RadarGlobe.Blip blip : globe.blips()) {
            int rgb = SeatScreenHud.relationRgb(blip.relation());
            if (blip.kind() == RadarGlobe.Kind.BEARING) {
                strobe(ink, cx, cy, r, DashGeometry.bearing(blip), rgb);
                continue;
            }
            DashGeometry.Flat flat = DashGeometry.place(blip, globe.rangeMetres(), range);
            double bx = cx + flat.x() * r;
            double by = cy + flat.y() * r;
            // Its relation's shape; above her a tick rises from it, below one falls (only a disclosed height).
            icon(ink, bx, by, ink.line * 0.5, blip.relation(), rgb, 0.95);
            if (flat.clipped()) {
                outward(ink, bx, by, flat.x(), flat.y(), ink.line * 0.4, rgb);
            } else if (Math.abs(flat.height()) > 0.02) {
                double stalk = Math.max(-r * 0.25, Math.min(r * 0.25, -flat.height() * r));
                ink.hair(bx, by, bx, by + stalk, rgb, 0.6);
            }
            if (blip.selected()) {
                ink.arc(bx, by, ink.line * 0.85, 0.0, Math.PI * 2.0, HudInk.AMBER, 0.9);
            }
        }
    }

    private static double radarX(Places p) {
        return (p.radarX0() + p.radarX1()) / 2.0;
    }

    private static double radarY(HudInk ink, Places p) {
        return (p.y0() + ink.line * 1.5 + p.y1()) / 2.0;
    }

    private static double radarRadius(HudInk ink, Places p) {
        return Math.min(p.radarX1() - p.radarX0(), p.y1() - p.y0() - ink.line * 2.0) * 0.4;
    }

    /** A bearing with no distance: a short radial strobe on the rim, in the relation's colour. */
    private static void strobe(HudInk ink, double cx, double cy, double r, double[] direction, int rgb) {
        double inner = r * 0.84;
        ink.line(cx + direction[0] * inner, cy + direction[1] * inner, cx + direction[0] * r, cy + direction[1] * r,
                rgb, 0.9);
        ink.hair(cx, cy, cx + direction[0] * inner, cy + direction[1] * inner, rgb, 0.12);
    }

    /** A small chevron pointing out from the display's centre: further than the display reaches. */
    private static void outward(HudInk ink, double x, double y, double dx, double dy, double size, int rgb) {
        double length = Math.hypot(dx, dy);
        if (length < 1e-9) {
            return;
        }
        double ux = dx / length;
        double uy = dy / length;
        double tipX = x + ux * size * 1.8;
        double tipY = y + uy * size * 1.8;
        ink.line(tipX, tipY, tipX - ux * size - uy * size * 0.6, tipY - uy * size + ux * size * 0.6, rgb, 0.9);
        ink.line(tipX, tipY, tipX - ux * size + uy * size * 0.6, tipY - uy * size - ux * size * 0.6, rgb, 0.9);
    }

    /** A contact's icon in the shape of its disclosed relation, so colour is never the only cue. */
    private static void icon(HudInk ink, double x, double y, double s, Optional<IffRelation> relation, int rgb,
            double strength) {
        IffRelation known = relation.orElse(null);
        if (known == IffRelation.HOSTILE) {
            ink.line(x, y - s, x + s, y + s * 0.8, rgb, strength);
            ink.line(x + s, y + s * 0.8, x - s, y + s * 0.8, rgb, strength);
            ink.line(x - s, y + s * 0.8, x, y - s, rgb, strength);
        } else if (known == IffRelation.FRIENDLY) {
            ink.line(x - s, y - s, x + s, y - s, rgb, strength);
            ink.line(x + s, y - s, x + s, y + s, rgb, strength);
            ink.line(x + s, y + s, x - s, y + s, rgb, strength);
            ink.line(x - s, y + s, x - s, y - s, rgb, strength);
        } else if (known != null) {
            ink.line(x, y - s, x + s, y, rgb, strength);
            ink.line(x + s, y, x, y + s, rgb, strength);
            ink.line(x, y + s, x - s, y, rgb, strength);
            ink.line(x - s, y, x, y - s, rgb, strength);
        } else {
            ink.arc(x, y, s * 0.8, 0.0, Math.PI * 2.0, rgb, strength);
        }
    }

    private static void corners(HudInk ink, double x, double y, double b, double t, int rgb, double strength) {
        ink.line(x - b, y - b, x - b + t, y - b, rgb, strength);
        ink.line(x - b, y - b, x - b, y - b + t, rgb, strength);
        ink.line(x + b, y - b, x + b - t, y - b, rgb, strength);
        ink.line(x + b, y - b, x + b, y - b + t, rgb, strength);
        ink.line(x - b, y + b, x - b + t, y + b, rgb, strength);
        ink.line(x - b, y + b, x - b, y + b - t, rgb, strength);
        ink.line(x + b, y + b, x + b - t, y + b, rgb, strength);
        ink.line(x + b, y + b, x + b, y + b - t, rgb, strength);
    }

    // ------------------------------------------------------------------ the sky's bodies

    /**
     * The Sun and the planets on a ring outside the Sensor Radar's range ring, at their true bearing from the seat. The
     * sky tells a direction and an apparent size, never a range (ADR-0025 D8's sky projection, drawn by ADR-0126), so
     * they stand outside the disc's range, not inside it. Each is a disc as wide as it looks, in its sky colour, and
     * named where the name does not run into another's.
     */
    private static void bodies(HudInk ink, Places p, double[] worldToSeat, boolean colorSafe, boolean words) {
        SkyProjection sky = SkyProjectionClientState.current();
        if (!sky.available()) {
            return;
        }
        double cx = radarX(p);
        double cy = radarY(ink, p);
        double r = radarRadius(ink, p) * 1.16;
        double top = p.y0() + ink.line * 1.7;
        java.util.List<double[]> taken = words ? new java.util.ArrayList<>() : null;
        int shown = 0;
        for (CelestialProjection body : sky.bodies()) {
            if (body.kind() != CelestialKind.STAR && body.kind() != CelestialKind.PLANET) {
                continue;
            }
            if (shown++ >= MAX_BODIES) {
                break;
            }
            double wx = body.direction().x();
            double wy = body.direction().y();
            double wz = body.direction().z();
            double sx = worldToSeat[0] * wx + worldToSeat[1] * wy + worldToSeat[2] * wz;
            double sz = worldToSeat[6] * wx + worldToSeat[7] * wy + worldToSeat[8] * wz;
            double flat = Math.hypot(sx, sz);
            if (flat < 0.05) {
                // Nearly overhead or underfoot: no steady bearing to put it at.
                continue;
            }
            double ox = sx / flat;
            double oy = -sz / flat;
            double bx = cx + ox * r;
            double by = Math.max(top, cy + oy * r);
            int rgb = SkyPalette.rgbOf(body.appearance(), colorSafe) & 0xFFFFFF;
            double size = Math.max(ink.line * 0.25, Math.min(ink.line * 0.7,
                    Math.toDegrees(body.angularRadiusRadians()) * ink.line * 0.1));
            if (!words) {
                ink.rect(bx - size * 0.7, by - size * 0.7, bx + size * 0.7, by + size * 0.7, rgb, 0.55);
                ink.arc(bx, by, size, 0.0, Math.PI * 2.0, rgb, 0.95);
                continue;
            }
            String path = body.key().path();
            Component name = Component.literal(path.substring(path.lastIndexOf('/') + 1).toUpperCase(Locale.ROOT));
            double width = ink.textWidth(name);
            double tx = ox < 0 ? bx - size - ink.line * 0.3 - width : bx + size + ink.line * 0.3;
            double ty = Math.max(top, by - ink.line * 0.45);
            double[] box = {tx, ty, tx + width, ty + ink.line};
            boolean clear = true;
            for (double[] other : taken) {
                if (box[0] < other[2] && other[0] < box[2] && box[1] < other[3] && other[1] < box[3]) {
                    clear = false;
                    break;
                }
            }
            if (clear) {
                taken.add(box);
                ink.text(name, tx, ty, rgb, 0.85);
            }
        }
    }

    // ------------------------------------------------------------------ words

    static void words(HudInk ink, Places p, SeatPanelPainter.Inputs in, RadarGlobe.Picture globe,
            double[] worldToSeat) {
        bodies(ink, p, worldToSeat, in.accessibility().colorSafePalette(), true);
        double ty = p.y0() + ink.line * 0.35;
        ink.text(Component.literal("SHIELD STATUS"), p.shieldX0() + ink.line * 0.6, ty, HudInk.TEXT, 0.95);
        ink.text(Component.literal("TACTICAL MAP"), p.mapX0() + ink.line * 0.6, ty, HudInk.TEXT, 0.95);
        ink.text(Component.literal("SENSOR RADAR"), p.radarX0() + ink.line * 0.6, ty, HudInk.TEXT, 0.95);
        if (ScienceClientState.current().isEmpty()) {
            // No report: an empty grid would read as an empty sky, so it says so instead.
            ink.textCentred(Component.literal("NO FEED"), (p.mapX0() + p.mapX1()) / 2.0, (p.y0() + p.y1()) / 2.0,
                    HudInk.RED, 0.9);
            ink.textCentred(Component.literal("NO FEED"), radarX(p), radarY(ink, p) + ink.line * 0.8, HudInk.RED,
                    0.9);
        } else {
            ink.textRight(Component.literal(rangeWords(DashGeometry.mapRange(globe))), p.mapX1() - ink.line * 0.6,
                    ty, HudInk.DIM, 0.9);
            ink.textRight(Component.literal(rangeWords(DashGeometry.radarRange(globe))), p.radarX1() - ink.line * 0.6,
                    ty, HudInk.DIM, 0.9);
        }
        SeatHudModel.OwnShip own = in.own();
        if (own.faces().isEmpty()) {
            ink.textRight(Component.literal("NO FEED"), p.shieldX1() - ink.line * 0.6, p.y0() + ink.line * 2.0,
                    HudInk.RED, 0.9);
            return;
        }
        // Each face is named beside its own arc, as the reference's fan is labelled.
        double cx = fanX(p);
        double cy = fanY(ink, p);
        double r = fanRadius(ink, p);
        for (int i = 0; i < FAN_FACES.length; i++) {
            Optional<SeatHudModel.Face> face = own.faces().size() > FAN_FACES[i]
                    ? Optional.of(own.faces().get(FAN_FACES[i])) : Optional.empty();
            String words = FAN_NAMES[i] + " " + face.map(CockpitDash::faceWords).orElse("--");
            int rgb = face.map(CockpitDash::faceRgb).orElse(HudInk.DIM);
            int tone = rgb == HudInk.GLOW ? HudInk.TEXT : rgb;
            Component label = Component.literal(words);
            double out = r * 1.18;
            switch (i) {
                case 0 -> ink.textCentred(label, cx, cy - out - ink.line * 0.9, tone, 0.95);
                case 1 -> ink.text(label, cx + out + ink.line * 0.2, cy - ink.line * 0.4, tone, 0.95);
                case 2 -> ink.textCentred(label, cx, cy + out + ink.line * 0.05, tone, 0.95);
                default -> ink.textRight(label, cx - out - ink.line * 0.2, cy - ink.line * 0.4, tone, 0.95);
            }
        }
        List<SeatHudModel.Face> faces = own.faces();
        // Dorsal and ventral have no place on a flat fan: they are named under it.
        String dv = "DORS " + (faces.size() > 4 ? faceWords(faces.get(4)) : "--") + "   VENT "
                + (faces.size() > 5 ? faceWords(faces.get(5)) : "--");
        ink.text(Component.literal(dv), p.shieldX0() + ink.line * 0.6, p.y1() - ink.line * 1.3, HudInk.DIM, 0.9);
    }

    private static String faceWords(SeatHudModel.Face face) {
        if (!face.fitted()) {
            return "NONE";
        }
        if (face.collapsed()) {
            return "DOWN";
        }
        if (!face.enabled()) {
            return "OFF";
        }
        return face.chargePermille() / 10 + "%";
    }

    private static String rangeWords(double metres) {
        return metres >= 1000.0 ? String.format(Locale.ROOT, "RNG %.0f KM", metres / 1000.0)
                : String.format(Locale.ROOT, "RNG %.0f M", metres);
    }
}
