package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.contract.tactical.BankReadiness;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.tactical.TacticalBanksView;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HexShell;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.client.tactical.holo.ReticleMotion;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.IffRelation;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * The Battlespace page (ADR-0135 Amendment 3): a 3D holotank of what this seat's sensors hold, with the seat's own
 * ship and banks beside it, the target card and the contact stack.
 *
 * <p><b>The holotank.</b> The seat's own ship stands in the middle, drawn from her own blocks in the attitude this
 * client renders her with, on a level plane ringed in metres. A contact with a disclosed position stands at it, on a
 * stem down to the plane so its height reads at a glance, with the trail of where its own reports put it before and,
 * when a velocity was disclosed, a vector ahead of it. A contact is drawn as its disclosed shell (ADR-0134) pointed
 * along its course, since no orientation is disclosed, or as its relation's mark when no shell was. The cloud round a
 * contact is the seat's own error radius ({@link TacticalOverlay#errorRadiusMetres}). A contact with only a bearing is
 * a fan across its sector out to the rim, never a place. Colour is the disclosed relation, unknown its own colour.
 *
 * <p>Nothing here reads the world: a decoy with a contact's fields is drawn exactly as that contact is.
 */
final class HoloBattlespace {

    /** The plane's radius in metres: the smallest of these that holds every placed contact. */
    private static final double[] RANGES = {250, 500, 1_000, 2_000, 5_000, 10_000};

    private static final double[] A = new double[4];
    private static final double[] B = new double[4];
    private static final double[] V = new double[3];
    private static final double[] FAN = new double[2 * 16];
    /** When each contact was first drawn, so a new one rings out as the mock's do. */
    private static final java.util.Map<Long, Long> FIRST_SEEN = new java.util.HashMap<>();
    private static final long PING_MS = 1_100;

    private HoloBattlespace() {
    }

    static void render(TacticalHoloScreen screen, TacticalHoloFrame f) {
        HoloLayout.Box centre = f.layout.centre();
        ownPanel(f, f.layout.left());
        tank(screen.tank, f, centre, false, 0.0);
        tear(screen.tank, f, centre);
        HoloPen pen = f.pen;
        pen.additive();
        corners(pen, centre);
        double range = rangeOf(f);
        pen.caption(Component.translatable("voidcraft.tactical.holo.tank.caption", TacticalHoloFrame.range(range),
                Component.translatable("voidcraft.tactical.holo.key.camera." + screen.tank.tankMode)), centre.x() + 6,
                centre.bottom() - 11, HoloPen.DIM, HoloPen.LEFT);
        pen.caption(Gamepad.prompt("voidcraft.tactical.holo.tank.hint", Action.ZOOM_OUT, Action.ZOOM_IN),
                centre.right() - 6,
                centre.bottom() - 11, HoloPen.DIM, HoloPen.RIGHT);
        InterferenceBand band = f.contacts.jamming().band();
        if (band != InterferenceBand.NONE) {
            double pulse = f.config.flashReduced() ? 1.0 : 0.65 + 0.35 * Math.sin(f.nowMs / 125.0);
            pen.alpha *= pulse;
            pen.text(Component.translatable("voidcraft.tactical.holo.interference."
                    + band.name().toLowerCase(java.util.Locale.ROOT)), centre.x() + centre.w() / 2.0,
                    centre.y() + 6, band == InterferenceBand.SEVERE ? HoloPen.RED : HoloPen.AMBER, HoloPen.CENTRE);
            pen.alpha /= pulse;
        }
        HoloLayout.Box right = f.layout.right();
        int cardHeight = Math.min(right.h() - 70, Math.max(150, right.h() * 3 / 5));
        targetCard(screen, f, new HoloLayout.Box(right.x(), right.y(), right.w(), cardHeight));
        contactStack(f, new HoloLayout.Box(right.x(), right.y() + cardHeight + HoloLayout.GAP, right.w(),
                right.h() - cardHeight - HoloLayout.GAP));
    }

    static void corners(HoloPen pen, HoloLayout.Box box) {
        double t = 13;
        for (int sx = 0; sx < 2; sx++) {
            for (int sy = 0; sy < 2; sy++) {
                double x = sx == 0 ? box.x() : box.right();
                double y = sy == 0 ? box.y() : box.bottom();
                pen.line(x, y, x + (sx == 0 ? t : -t), y, HoloPen.CYAN, 0.8);
                pen.line(x, y, x, y + (sy == 0 ? t : -t), HoloPen.CYAN, 0.8);
            }
        }
    }

    /** @return the plane's radius, metres: the smallest scale that holds every placed contact */
    static double rangeOf(TacticalHoloFrame f) {
        double far = 0.0;
        for (OverlayContact contact : f.contacts.contacts()) {
            if (contact.positioned() && contact.drawable()) {
                far = Math.max(far, f.rangeOf(contact));
            }
        }
        for (double range : RANGES) {
            if (far <= range * 0.95) {
                return range;
            }
        }
        return RANGES[RANGES.length - 1];
    }

    /** Where a contact is believed to be now, relative to the seat's own ship: its fix carried on by its velocity. */
    static void place(TacticalHoloFrame f, OverlayContact contact, double[] out) {
        double seconds = contact.velocityKnown() && !contact.dashed()
                ? TacticalOverlay.carryTicks(contact, Math.min(f.reportHeldTicks,
                        TacticalOverlay.MAXIMUM_REPORT_HOLD_TICKS)) / 20.0 : 0.0;
        out[0] = contact.positionX() + contact.velocityX() * seconds - f.ownX;
        out[1] = contact.positionY() + contact.velocityY() * seconds - f.ownY;
        out[2] = contact.positionZ() + contact.velocityZ() * seconds - f.ownZ;
    }

    /**
     * Draws the holotank.
     *
     * @param view where
     * @param mini drawn small, with no words: the View page's corner and the console block's monitor
     * @param shift how far the whole picture is pushed sideways: a tear of interference
     */
    static void tank(HoloTank tank, TacticalHoloFrame f, HoloLayout.Box view, boolean mini,
            double shift) {
        HoloPen pen = f.pen;
        double range = rangeOf(f);
        double boot = mini ? 1.0 : f.boot;
        pen.clip(view.x(), view.y(), view.w(), view.h());
        HoloCam cam = mini
                ? HoloCam.orbit(view.x() + shift, view.y(), view.w(), view.h(), tank.tankYaw, 0.55, range * 2.7, 0,
                        0, 0, 0.7)
                : HoloCam.orbit(view.x() + shift, view.y() - 3, view.w(), view.h(), tank.tankYaw,
                        // Seen from above the disc is at its widest: stand off further so it stays in the view.
                        tank.tankPitch, range * 2.65 / tank.tankZoom
                                * (1.0 + 0.45 * Math.max(0.0, (tank.tankPitch - 0.6) / 0.9)),
                        tank.tankFocus[0], tank.tankFocus[1],
                        tank.tankFocus[2], 0.7);
        pen.additive();
        pen.bloom(view.x() + view.w() / 2.0, view.y() + view.h() * 0.55, view.w() * 0.55, HoloPen.CYAN, 0.05 * boot);
        boolean still = f.config.motionReduced();
        // The level plane, rising as the console boots.
        double grown = Math.min(1.0, boot * 1.8);
        grown = grown * grown * (3 - 2 * grown);
        double radius = range * grown;
        for (int i = 1; i <= 4; i++) {
            HoloSolids.ring(pen, cam, 0, 0, 0, radius * i / 4, HoloPen.CYAN, i == 4 ? 0.7 : 0.26,
                    i == 4 ? 0.9 : 0.6);
        }
        for (int i = 0; i < 12; i++) {
            double angle = i * Math.PI / 6;
            HoloSolids.segment(pen, cam, 0, 0, 0, Math.sin(angle) * radius, 0, Math.cos(angle) * radius,
                    HoloPen.CYAN, i % 3 == 0 ? 0.2 : 0.08, 0.5);
        }
        if (!mini) {
            for (int i = 0; i < 72; i++) {
                double angle = i * Math.PI / 36;
                double out = i % 6 == 0 ? 1.05 : 1.02;
                HoloSolids.segment(pen, cam, Math.sin(angle) * radius, 0, Math.cos(angle) * radius,
                        Math.sin(angle) * radius * out, 0, Math.cos(angle) * radius * out, HoloPen.CYAN, 0.5, 0.5);
            }
        }
        if (!still && boot >= 1.0) {
            double pulse = (f.nowMs % 3_600) / 3_600.0;
            HoloSolids.ring(pen, cam, 0, 0, 0, range * pulse, HoloPen.INK, 0.5 * (1 - pulse), 0.9);
        }
        if (!mini && boot >= 1.0) {
            // One label a ring, each where that ring comes nearest the front left of the picture, so the labels
            // fall along a diagonal and never on one another or on her.
            for (int i = 2; i <= 4; i++) {
                double best = Double.MAX_VALUE;
                double labelX = 0;
                double labelY = 0;
                for (int step = 0; step < 48; step++) {
                    double angle = step * Math.PI / 24;
                    double ring = range * i / 4;
                    if (cam.project(Math.sin(angle) * ring, 0, Math.cos(angle) * ring, A)) {
                        double score = A[0] - A[1] * 0.8;
                        if (score < best) {
                            best = score;
                            labelX = A[0];
                            labelY = A[1];
                        }
                    }
                }
                if (best < Double.MAX_VALUE) {
                    pen.caption(TacticalHoloFrame.range(range * i / 4), labelX + 4, labelY + 1, HoloPen.DIM,
                            HoloPen.LEFT);
                }
            }
            // North is -Z: the compass bearings every Tactical surface words are measured from it.
            if (cam.project(0, 0, -range * 1.09, A)) {
                pen.caption(Component.translatable("voidcraft.tactical.holo.north"), A[0], A[1] - 4, HoloPen.AMBER,
                        HoloPen.CENTRE);
            }
        }
        if (mini && boot >= 1.0 && cam.project(0, 0, -range * 1.12, A)) {
            // North, small, so a tank seen from any side still says which way the bearings run.
            pen.text(Component.translatable("voidcraft.tactical.holo.north"), A[0], A[1] - pen.lineHeight() / 2,
                    HoloPen.AMBER, HoloPen.CENTRE);
        }
        // Her heading, laid on the plane.
        HoloSolids.apply(f.ownRotation, 0, 0, 1, V);
        double level = Math.hypot(V[0], V[2]);
        if (level > 0.2) {
            HoloSolids.dashed(pen, cam, 0, 0, 0, V[0] / level * radius, 0, V[2] / level * radius, HoloPen.INK,
                    0.35, still ? 0 : f.nowMs / 40.0);
        }
        // A contact with only a bearing: a fan across its sector, out to the rim, and never a place.
        for (OverlayContact contact : f.contacts.contacts()) {
            if (contact.positioned() || !contact.bearing() || !contact.drawable()) {
                continue;
            }
            int rgb = f.relationRgb(contact.relation().orElse(null));
            double from = Math.toRadians(contact.bearingFromDegrees());
            double to = Math.toRadians(contact.bearingToDegrees());
            if (cam.project(0, 0, 0, A)) {
                int count = 1;
                FAN[0] = A[0];
                FAN[1] = A[1];
                for (int i = 0; i <= 12 && count < 15; i++) {
                    double angle = from + (to - from) * i / 12;
                    if (cam.project(Math.sin(angle) * range, 0, -Math.cos(angle) * range, B)) {
                        FAN[count * 2] = B[0];
                        FAN[count * 2 + 1] = B[1];
                        count++;
                    }
                }
                double breathe = still ? 0.0 : 0.03 * Math.sin(f.nowMs / 330.0);
                pen.polygon(FAN, count, rgb, 0.07 + breathe);
            }
            // The plane's rings are measured from +Z, the fan from north (-Z): half a turn apart.
            HoloSolids.ring(pen, cam, 0, 0, 0, range, Math.PI - to, Math.PI - from, rgb, 0.9, 1.3);
            double mid = (from + to) / 2;
            if (!mini && cam.project(Math.sin(mid) * range * 1.06, 0, -Math.cos(mid) * range * 1.06, A)) {
                Component words = Component.translatable("voidcraft.tactical.holo.bearing_only",
                        TacticalHoloFrame.tokenLabel(contact));
                double half = pen.width(words) / 2.0 + 3;
                // Kept whole inside the holotank.
                double labelX = Math.max(view.x() + half, Math.min(view.right() - half, A[0]));
                pen.text(words, labelX, A[1] - 4, rgb, HoloPen.CENTRE);
            }
        }
        ownShip(f, cam, range, boot, mini);
        contacts(tank, f, cam, range, mini, view);
        // Interference speckles the whole picture: the suite says it is degraded, not where from.
        int speckles = f.contacts.jamming().speckles() * (mini ? 1 : 2);
        if (speckles > 0) {
            long seed = still || f.config.flashReduced() ? 1 : f.nowMs / 80;
            for (int i = 0; i < speckles; i++) {
                long hash = (seed * 31 + i) * 0x9E3779B97F4A7C15L;
                double x = view.x() + ((hash >>> 20) % 1000) / 1000.0 * view.w();
                double y = view.y() + ((hash >>> 40) % 1000) / 1000.0 * view.h();
                pen.rect(x, y, x + 1.2, y + 0.8, HoloPen.INK, 0.15 + ((hash >>> 8) % 100) / 300.0);
            }
        }
        pen.unclip();
    }

    private static void ownShip(TacticalHoloFrame f, HoloCam cam, double range, double boot, boolean mini) {
        HoloPen pen = f.pen;
        double rise = Math.max(0.0, Math.min(1.0, (boot - 0.32) / 0.45));
        if (rise <= 0.0) {
            return;
        }
        double icon = range * OWN_ICON;
        if (f.own.isPresent()) {
            BoxMesh mesh = f.own.get().mesh();
            HoloSolids.Look look = HoloSolids.Look.holo(0.13, 0.95, mini ? 0.5 : 0.8);
            if (rise < 1.0) {
                double cut = mesh.lowest() + (mesh.highest() - mesh.lowest()) * rise;
                look = look.cut(cut);
                HoloSolids.apply(f.ownRotation, 0, cut * icon, 0, V);
                HoloSolids.ring(pen, cam, V[0], V[1], V[2], icon * 1.1, HoloPen.WHITE, 0.8, 0.9);
            }
            HoloSolids.mesh(pen, cam, mesh, 0, 0, 0, icon, f.ownRotation, HoloPen.CYAN, look);
        } else if (cam.project(0, 0, 0, A)) {
            // Off a ship, or before her hull has been read: a mark where she is.
            pen.additive();
            pen.ring(A[0], A[1], 4, HoloPen.CYAN, 0.9, 0.8);
            pen.bloom(A[0], A[1], 9, HoloPen.CYAN, 0.5);
            if (!mini && f.ship.isPresent()) {
                pen.text(Component.translatable("voidcraft.tactical.holo.scanning",
                        (int) Math.round(OwnShipHull.progress() * 100)), A[0], A[1] + 10, HoloPen.DIM, HoloPen.CENTRE);
            }
        }
    }

    private static void contacts(HoloTank tank, TacticalHoloFrame f, HoloCam cam, double range,
            boolean mini, HoloLayout.Box view) {
        HoloPen pen = f.pen;
        boolean still = f.config.motionReduced();
        double[] at = new double[3];
        java.util.List<double[]> labels = new java.util.ArrayList<>();
        double ownX = Double.NaN;
        if (!mini) {
            // Every hull is kept clear of the labels first, so no number is written over one: her own, drawn at the
            // middle of the tank, and every contact's.
            if (cam.project(0, 0, 0, A)) {
                ownX = A[0];
                double reach = Math.max(10, range * 0.14 * A[3]);
                labels.add(new double[] {A[0] - reach, A[1] - reach, reach * 2, reach * 2});
            }
            for (OverlayContact contact : f.contacts.contacts()) {
                if (contact.positioned() && contact.drawable()) {
                    place(f, contact, at);
                    if (cam.project(at[0], at[1], at[2], A)) {
                        double reach = Math.max(7, iconOf(f, contact, range) * A[3] * 1.15);
                        labels.add(new double[] {A[0] - reach, A[1] - reach, reach * 2, reach * 2});
                    }
                }
            }
        }
        for (OverlayContact contact : f.contacts.contacts()) {
            if (!contact.positioned() || !contact.drawable()) {
                continue;
            }
            place(f, contact, at);
            if (!cam.project(at[0], at[1], at[2], A)) {
                continue;
            }
            double sx = A[0];
            double sy = A[1];
            double pixels = A[3];
            // Only the main holotank keeps the book, so a contact first drawn in a corner still rings out here.
            long firstSeen = mini ? Long.MIN_VALUE / 2
                    : FIRST_SEEN.computeIfAbsent(contact.token().value(), token -> f.nowMs);
            long sinceSeen = f.nowMs - firstSeen;
            if (sinceSeen < PING_MS && !still && !mini) {
                // A new contact rings out from where it is: two rings, the second a beat behind.
                double k = sinceSeen / (double) PING_MS;
                pen.additive();
                pen.ring(sx, sy, 6 + k * 34, f.relationRgb(contact.relation().orElse(null)), 0.9 * (1 - k), 1.0);
                if (k > 0.25) {
                    double k2 = (k - 0.25) / 0.75;
                    pen.ring(sx, sy, 6 + k2 * 34, HoloPen.WHITE, 0.5 * (1 - k2), 0.6);
                }
            }
            IffRelation relation = contact.relation().orElse(null);
            int rgb = f.relationRgb(relation);
            boolean target = contact == f.designated;
            // An old fix fades and a failing track is drawn weaker; everything but the target steps back.
            double trust = (1.0 - 0.65 * Math.min(1.0, contact.ageTicks() / 300.0)) * (contact.dashed() ? 0.6 : 1.0);
            double strength = trust * (f.designated != null && !target ? 0.62 : 1.0);
            pen.additive();
            HoloSolids.segment(pen, cam, at[0], at[1], at[2], at[0], 0, at[2], rgb, 0.4 * strength, 0.5);
            HoloSolids.ring(pen, cam, at[0], 0, at[2], range * 0.017, rgb, 0.7 * strength, 0.7);
            if (cam.project(at[0], 0, at[2], B)) {
                pen.bloom(B[0], B[1], 5, rgb, 0.5 * strength);
            }
            double lastX = Double.NaN;
            double lastY = 0;
            for (double[] point : f.trails.of(contact.token().value())) {
                if (cam.project(point[0] - f.ownX, point[1] - f.ownY, point[2] - f.ownZ, B)) {
                    if (!Double.isNaN(lastX)) {
                        pen.hair(lastX, lastY, B[0], B[1], rgb, 0.3 * strength);
                    }
                    lastX = B[0];
                    lastY = B[1];
                }
            }
            if (!Double.isNaN(lastX)) {
                pen.hair(lastX, lastY, sx, sy, rgb, 0.3 * strength);
            }
            double yaw = 0.0;
            if (contact.velocityKnown()) {
                double vx = contact.velocityX();
                double vy = contact.velocityY();
                double vz = contact.velocityZ();
                if (Math.hypot(vx, vz) > 0.5) {
                    yaw = Math.atan2(vx, vz);
                }
                if (cam.project(at[0] + vx * 14, at[1] + vy * 14, at[2] + vz * 14, B)
                        && Math.hypot(B[0] - sx, B[1] - sy) > 3) {
                    pen.line(sx, sy, B[0], B[1], rgb, 0.8 * strength, 0.7);
                    double angle = Math.atan2(B[1] - sy, B[0] - sx);
                    pen.line(B[0], B[1], B[0] - Math.cos(angle - 0.45) * 4, B[1] - Math.sin(angle - 0.45) * 4, rgb,
                            0.8 * strength, 0.7);
                    pen.line(B[0], B[1], B[0] - Math.cos(angle + 0.45) * 4, B[1] - Math.sin(angle + 0.45) * 4, rgb,
                            0.8 * strength, 0.7);
                }
            }
            double cloud = TacticalOverlay.errorRadiusMetres(contact) * pixels;
            if (cloud > 6) {
                double breathe = still ? 0.0 : 0.05 * Math.sin(f.nowMs / 250.0);
                pen.bloom(sx, sy, cloud * 1.5, rgb, (0.16 + breathe) * strength);
                for (int i = 0; i < 14; i++) {
                    double angle = i * 2.4 + (still ? 0 : f.nowMs / 1000.0 * (0.4 + i % 3 * 0.2));
                    double out = cloud * (0.3 + (i * 53 % 10) / 14.0);
                    pen.rect(sx + Math.cos(angle) * out, sy + Math.sin(angle) * out * 0.8,
                            sx + Math.cos(angle) * out + 1, sy + Math.sin(angle) * out * 0.8 + 1, rgb, 0.5 * strength);
                }
            }
            Optional<HullSilhouetteClientState.Shell> shell =
                    HullSilhouetteClientState.shown(contact.token(), f.science);
            double icon = iconOf(f, contact, range);
            double flash = target ? Math.max(0.0, 1.0 - (f.nowMs - tank.targetStruckAt) / 250.0) : 0.0;
            if (shell.isPresent()) {
                HoloSolids.mesh(pen, cam, ContactMeshes.of(shell.get(), !mini), at[0], at[1], at[2], icon,
                        HoloSolids.rotation(yaw, 0, 0), rgb,
                        HoloSolids.Look.holo(0.1, 0.9 * strength, mini ? 0.5 : 0.7).flash(flash));
            } else {
                pen.additive();
                HoloSolids.glyph(pen, sx, sy, mini ? 3 : 5, TacticalHoloFrame.relationShape(relation), rgb, strength);
            }
            long struck = f.nowMs - tank.targetStruckAt;
            if (target && struck >= 0 && struck < 700 && !still) {
                // The fire result says the hull was struck: a burst where the contact is, sparks flying out.
                double k = struck / 700.0;
                pen.additive();
                pen.bloom(sx, sy, 6 + 30 * k, HoloPen.AMBER, 0.8 * (1 - k));
                pen.ring(sx, sy, 4 + 26 * k, HoloPen.WHITE, 0.9 * (1 - k), 1.2);
                for (int i = 0; i < 12; i++) {
                    double angle = i * 0.52 + tank.targetStruckAt % 5;
                    double out = 4 + 34 * k * (0.6 + (i % 3) * 0.2);
                    pen.line(sx + Math.cos(angle) * out * 0.7, sy + Math.sin(angle) * out * 0.7,
                            sx + Math.cos(angle) * out, sy + Math.sin(angle) * out, HoloPen.AMBER, 1 - k, 0.8);
                }
            }
            if (target && !tank.targetRipples.isEmpty()) {
                BoxMesh hull = shell.isPresent() ? ContactMeshes.of(shell.get(), !mini) : ContactMeshes.GLYPH;
                double[] fit = HoloSolids.enclosing(hull, HoloSolids.rotation(yaw, 0, 0), icon, icon * 0.1);
                HoloSolids.shell(pen, cam, at[0] + fit[0], at[1] + fit[1], at[2] + fit[2], fit[3], fit[4], fit[5],
                        HoloSolids.IDENTITY, HexShell.cells(1), new HoloSolids.ShellLook(HoloPen.CYAN, 0.15, null,
                                -1, tank.targetRipples, f.nowMs, 0.5));
            }
            if (!mini) {
                // Its number and range on one line to its right, clear of its own mark, the reticle and every label
                // already set: a label that would land on another steps down until it does not.
                Component token = TacticalHoloFrame.tokenLabel(contact);
                Component far = TacticalHoloFrame.range(f.rangeOf(contact));
                double clear = Math.max(target ? 16 : 7, icon * pixels * 1.15) + 4;
                // At the caption size, as the mock's tank tags are: small beside the hulls they name.
                double gap = pen.captionWidth(Component.literal(" "));
                double width = pen.captionWidth(token) + gap + pen.captionWidth(far);
                double height = pen.captionHeight() + 1;
                // On the side away from her own hull, so a tag reads as its contact's and not hers.
                boolean left = !Double.isNaN(ownX) && ownX > sx;
                double labelX = left ? sx - clear - width : sx + clear;
                double labelY = sy - height / 2.0;
                if (labelX + width > view.right() - 4) {
                    labelX = sx - clear - width;
                } else if (labelX < view.x() + 4) {
                    labelX = sx + clear;
                }
                double startY = labelY;
                for (int tries = 0; tries < 8 && overlaps(labels, labelX, labelY, width, height); tries++) {
                    // Down, then up, then further each way, until it is clear.
                    labelY = startY + ((tries / 2) + 1) * (height + 1) * (tries % 2 == 0 ? 1 : -1);
                }
                if (overlaps(labels, labelX, labelY, width, height)) {
                    // Nowhere clear on this side: the contact's other side, level with it, before giving up.
                    double otherX = labelX > sx ? sx - clear - width : sx + clear;
                    if (!overlaps(labels, otherX, startY, width, height) && otherX > view.x() + 4
                            && otherX + width < view.right() - 4) {
                        labelX = otherX;
                        labelY = startY;
                    }
                }
                labels.add(new double[] {labelX, labelY, width, height});
                double alphaBefore = pen.alpha;
                pen.alpha *= strength;
                pen.additive();
                pen.hair(sx + (labelX > sx ? clear * 0.6 : -clear * 0.6), sy, labelX > sx ? labelX - 1
                        : labelX + width + 1, labelY + height / 2.0, rgb, 0.5);
                pen.caption(token, labelX, labelY, rgb, HoloPen.LEFT);
                pen.caption(far, labelX + pen.captionWidth(token) + gap, labelY, HoloPen.TEXT, HoloPen.LEFT);
                pen.alpha = alphaBefore;
            }
        }
        if (FIRST_SEEN.size() > 256) {
            // Forget contacts long gone, so the book never grows past a few hundred.
            FIRST_SEEN.entrySet().removeIf(entry -> f.nowMs - entry.getValue() > 600_000L);
        }
        lock(tank, f, cam, mini, view);
    }

    /** @return the readiness report's entry for a bank row's bank, or null when the report carries none */
    private static BankReadiness readinessOf(TacticalHoloFrame f, TacticalBanksView.BankRow row) {
        if (f.readiness.isEmpty()) {
            return null;
        }
        for (BankReadiness bank : f.readiness.get().banks()) {
            if (bank.bank().equals(row.bank())) {
                return bank;
            }
        }
        return null;
    }

    /** Her own hologram's size, a share of the tank's range. */
    private static final double OWN_ICON = 0.14;

    /** How long the launch streak lasts, ms. */
    private static final long LAUNCH_MS = 1_100;

    /**
     * @return a contact's hologram size. With her own hull's length and the contact's disclosed size band both known,
     *     it is drawn at the band's middle length against hers, so a ship of her class reads as her size; otherwise it
     *     falls back to the band alone. The band says how big, never where, so this discloses nothing it did not.
     */
    private static double iconOf(TacticalHoloFrame f, OverlayContact contact, double range) {
        if (contact.sized() && f.own.isPresent() && f.own.get().metres() > 0) {
            double middle = 2.0 * contact.hullRadiusMetres();
            double bucket = contact.sizeBucket() + 0.5;
            double own = f.own.get().metres();
            // A band her own length falls in is her size: a sister ship is drawn as large as she is, not at the band's
            // middle, which may be half again longer.
            boolean hers = own >= middle * (bucket - 0.5) / bucket && own <= middle * (bucket + 0.5) / bucket;
            double ratio = hers ? 1.0 : middle / own;
            return range * OWN_ICON * Math.max(0.3, Math.min(3.0, ratio));
        }
        return range * 0.08 * (contact.sized()
                ? 0.8 + 0.6 * (contact.sizeBucket() + 0.5) / contact.sizeBucketCount() : 1.0);
    }

    private static boolean overlaps(java.util.List<double[]> labels, double x, double y, double width,
            double height) {
        for (double[] label : labels) {
            if (x < label[0] + label[2] && label[0] < x + width && y < label[1] + label[3]
                    && label[1] < y + height) {
                return true;
            }
        }
        return false;
    }

    /** The lock line from the seat's own ship, the reticle on the designated contact, and the shards of a lost one. */
    private static void lock(HoloTank tank, TacticalHoloFrame f, HoloCam cam, boolean mini,
            HoloLayout.Box view) {
        HoloPen pen = f.pen;
        ReticleMotion motion = f.motion;
        double[] at = new double[3];
        if (f.designated != null && f.designated.positioned() && f.designated.drawable()) {
            place(f, f.designated, at);
            double fly = f.config.motionReduced() ? 1.0 : motion.fly(f.nowMs);
            int rgb = f.lockRgb() == HoloPen.DIM ? HoloPen.CYAN : f.lockRgb();
            pen.additive();
            HoloSolids.dashed(pen, cam, 0, 0, 0, at[0] * fly, at[1] * fly, at[2] * fly, rgb, 0.9,
                    f.config.motionReduced() ? 0 : f.nowMs / 35.0);
            if (fly < 1.0 && cam.project(at[0] * fly, at[1] * fly, at[2] * fly, A)) {
                pen.bloom(A[0], A[1], 10, HoloPen.WHITE, 0.8);
            }
            long launched = f.nowMs - tank.launchedAt;
            if (launched >= 0 && launched < LAUNCH_MS && !f.config.motionReduced()) {
                // The fire result says a round was launched: a streak from her to the target with a fading trail,
                // the mock's torpedo, drawn as the answer and not as a track of the round itself.
                double head = Math.min(1.0, launched / (double) (LAUNCH_MS - 200));
                double tail = Math.max(0.0, head - 0.3);
                double fade = launched < LAUNCH_MS - 200 ? 1.0 : (LAUNCH_MS - launched) / 200.0;
                HoloSolids.segment(pen, cam, at[0] * tail, at[1] * tail, at[2] * tail, at[0] * head, at[1] * head,
                        at[2] * head, HoloPen.AMBER, 0.7 * fade, 1.2);
                if (cam.project(at[0] * head, at[1] * head, at[2] * head, A)) {
                    pen.bloom(A[0], A[1], 7, HoloPen.WHITE, 0.9 * fade);
                    pen.ring(A[0], A[1], 2.2, HoloPen.AMBER, fade, 1.0);
                }
            }
            long since = f.nowMs - tank.firedAt;
            if (since >= 0 && since < 300 && cam.project(0, 0, 0, A) && cam.project(at[0], at[1], at[2], B)) {
                // The fire result says this seat's shot left: the beam is that answer, not a tracer read from the
                // world.
                double k = 1 - since / 300.0;
                pen.line(A[0], A[1], B[0], B[1], HoloPen.AMBER, k, 1.6);
                pen.line(A[0], A[1], B[0], B[1], HoloPen.WHITE, k * 0.8, 0.6);
                pen.bloom(B[0], B[1], 14 * k + 3, HoloPen.AMBER, 0.7 * k);
            }
            // The intercept: where a round fired now meets the contact, from its disclosed velocity and the mount's
            // round speed (FireControlMount, as the View page's lead pip). With no velocity or speed there is none.
            double speed = FireControlMount.roundSpeed(f.readiness);
            OverlayContact target = f.designated;
            if (!mini && f.lock == LockState.LOCKED && target.velocityKnown() && speed > 0.0
                    && Double.isFinite(speed)) {
                double flight = Math.sqrt(at[0] * at[0] + at[1] * at[1] + at[2] * at[2]) / speed;
                if (cam.project(at[0] + target.velocityX() * flight, at[1] + target.velocityY() * flight,
                        at[2] + target.velocityZ() * flight, B) && cam.project(at[0], at[1], at[2], A)) {
                    pen.dashed(A[0], A[1], B[0], B[1], HoloPen.AMBER, 0.6, 3, 0);
                    double r = 4;
                    pen.line(B[0], B[1] - r, B[0] + r, B[1], HoloPen.AMBER, 1.0, 0.9);
                    pen.line(B[0] + r, B[1], B[0], B[1] + r, HoloPen.AMBER, 1.0, 0.9);
                    pen.line(B[0], B[1] + r, B[0] - r, B[1], HoloPen.AMBER, 1.0, 0.9);
                    pen.line(B[0] - r, B[1], B[0], B[1] - r, HoloPen.AMBER, 1.0, 0.9);
                    pen.text(Component.translatable("voidcraft.tactical.holo.intercept"), B[0], B[1] + 6,
                            HoloPen.AMBER, HoloPen.CENTRE);
                }
            }
            if (cam.project(at[0], at[1], at[2], A)) {
                double x = A[0];
                double y = A[1];
                if (fly < 1.0) {
                    double fromX = view.x() + view.w() / 2.0;
                    double fromY = view.y() + view.h() / 2.0;
                    OverlayContact from = byToken(f, motion.previous());
                    if (from != null && from.positioned()) {
                        double[] old = new double[3];
                        place(f, from, old);
                        if (cam.project(old[0], old[1], old[2], B)) {
                            fromX = B[0];
                            fromY = B[1];
                        }
                    }
                    x = fromX + (x - fromX) * fly;
                    y = fromY + (y - fromY) * fly;
                }
                HoloReticle.draw(pen, x, y, mini ? 5 : 9, f.lock, f.lockProgress, motion, f.nowMs, true, f.config);
            }
        }
        double shatter = motion.shatter(f.nowMs);
        OverlayContact lost = byToken(f, motion.lost());
        if (shatter >= 0 && !f.config.motionReduced() && lost != null && lost.positioned()) {
            place(f, lost, at);
            if (cam.project(at[0], at[1], at[2], A)) {
                HoloReticle.shards(pen, A[0], A[1], 9, shatter);
            }
        }
    }

    static OverlayContact byToken(TacticalHoloFrame f, long token) {
        if (token == ReticleMotion.NONE) {
            return null;
        }
        for (OverlayContact contact : f.contacts.contacts()) {
            if (contact.token().value() == token) {
                return contact;
            }
        }
        return null;
    }

    /**
     * Interference tears the holotank: for a moment a few bands of it are drawn again pushed sideways. Only the
     * hologram tears; no read-out and no key is ever made unreadable. Reduced motion or flashing leaves it whole.
     */
    private static void tear(HoloTank tank, TacticalHoloFrame f, HoloLayout.Box view) {
        InterferenceBand band = f.contacts.jamming().band();
        if (band == InterferenceBand.NONE || band == InterferenceBand.LIGHT || f.config.motionReduced()
                || f.config.flashReduced()) {
            return;
        }
        boolean severe = band == InterferenceBand.SEVERE;
        long period = severe ? 520 : 1_250;
        if (f.nowMs % period > (severe ? 160 : 120)) {
            return;
        }
        long seed = f.nowMs / 60;
        int bands = severe ? 5 : 2;
        for (int i = 0; i < bands; i++) {
            long hash = (seed * 131 + i) * 0x9E3779B97F4A7C15L;
            int height = 4 + (int) ((hash >>> 12) % 14);
            int y = view.y() + (int) ((hash >>> 24) % Math.max(1, view.h() - height));
            double shift = (((hash >>> 40) % 200) / 100.0 - 1.0) * (severe ? 22 : 10);
            HoloLayout.Box strip = new HoloLayout.Box(view.x(), y, view.w(), height);
            f.pen.clip(strip.x(), strip.y(), strip.w(), strip.h());
            f.pen.normal();
            f.pen.rect(strip.x(), strip.y(), strip.right(), strip.bottom(), 0x020810, 1.0);
            f.pen.unclip();
            // The strip's own slice of the picture, pushed sideways.
            f.pen.clip(strip.x(), strip.y(), strip.w(), strip.h());
            tank(tank, f, view, false, shift);
            f.pen.unclip();
        }
    }

    // ------------------------------------------------------------------------------------------ panels

    /** The seat's own ship: her footprint inside her four level shield faces, the other two, her heading and banks. */
    private static void ownPanel(TacticalHoloFrame f, HoloLayout.Box box) {
        HoloPen pen = f.pen;
        pen.panel(box.x(), box.y(), box.w(), box.h(), Component.translatable("voidcraft.tactical.holo.own_ship"),
                HoloPen.CYAN);
        double cx = box.x() + box.w() / 2.0;
        double cy = box.y() + 62;
        double[] charge = HoloDefensePage.charges(f);
        int shield = HoloDefensePage.shieldRgb(f);
        pen.additive();
        // Forward, aft, port and starboard as arcs round her, bow up: port is on the left.
        double[] middles = {-Math.PI / 2, Math.PI / 2, Math.PI, 0};
        for (int face = 0; face < 4; face++) {
            double value = charge == null ? 0.0 : charge[face];
            boolean down = charge != null && value <= 0.0;
            pen.arc(cx, cy, 34, middles[face] - 0.62, middles[face] + 0.62, down ? HoloPen.RED : shield,
                    charge == null ? 0.15 : down ? 0.4 : 0.25 + 0.75 * Math.min(1.0, value), 1.2 + value * 1.6);
            for (HoloSolids.Ripple ripple : HoloDefensePage.ripples(f)) {
                long age = f.nowMs - ripple.atMs();
                if (age < 500 && HexShell.faceOf(ripple.dx(), ripple.dy(), ripple.dz()) == face) {
                    // Out from the ring by a few units only, so the wave never crosses the face's name.
                    pen.arc(cx, cy, 34 + age / 100.0, middles[face] - 0.5, middles[face] + 0.5, HoloPen.WHITE,
                            1 - age / 500.0, 1.2);
                }
            }
        }
        HoloWeaponsPage.footprint(f, cx, cy, 44, 0.9, false);
        double small = pen.fineHeight();
        if (small > 0) {
            pen.fine(Component.translatable("voidcraft.tactical.holo.face.forward"), cx, cy - 41 - small, HoloPen.DIM,
                    HoloPen.CENTRE);
            pen.fine(Component.translatable("voidcraft.tactical.holo.face.aft"), cx, cy + 41, HoloPen.DIM,
                    HoloPen.CENTRE);
            pen.fine(Component.translatable("voidcraft.tactical.holo.face.port"), cx - 41, cy - small / 2,
                    HoloPen.DIM, HoloPen.RIGHT);
            pen.fine(Component.translatable("voidcraft.tactical.holo.face.starboard"), cx + 41, cy - small / 2,
                    HoloPen.DIM, HoloPen.LEFT);
        }
        int y = box.y() + 112;
        int left = box.x() + 8;
        int barLeft = box.x() + 52;
        int barWidth = box.w() - 60;
        pen.caption(Component.translatable("voidcraft.tactical.holo.face.dorsal"), left, y, HoloPen.DIM, HoloPen.LEFT);
        pen.bar(barLeft, y + 1, barWidth, 5, charge == null ? 0 : charge[4], shield, 10);
        y += 11;
        pen.caption(Component.translatable("voidcraft.tactical.holo.face.ventral"), left, y, HoloPen.DIM, HoloPen.LEFT);
        pen.bar(barLeft, y + 1, barWidth, 5, charge == null ? 0 : charge[5], shield, 10);
        y += 13;
        HoloSolids.apply(f.ownRotation, 0, 0, 1, V);
        long heading = Math.round((Math.toDegrees(Math.atan2(V[0], -V[2])) % 360 + 360) % 360) % 360;
        pen.text(Component.translatable("voidcraft.tactical.holo.heading",
                String.format(java.util.Locale.ROOT, "%03d", heading)), left, y, HoloPen.TEXT, HoloPen.LEFT);
        y += 15;
        pen.caption(Component.translatable("voidcraft.tactical.holo.banks"), left, y, HoloPen.AMBER, HoloPen.LEFT);
        y += 12;
        int shown = 0;
        for (TacticalBanksView.BankRow row : f.banks.banks()) {
            if (y + 10 > box.bottom() - 4) {
                break;
            }
            boolean live = row.fire().enabled() && f.seatDesignates();
            // As the mock's rows: an arc of the bank's charge, and one word: CHG while it charges, RDY with no
            // target, BEAR when it bears on the target, a dash when it does not. All from the seat's own report.
            BankReadiness readiness = readinessOf(f, row);
            double share = readiness == null || readiness.mounts() <= 0 ? 0.0
                    : readiness.ready() / (double) readiness.mounts();
            boolean ready = readiness != null && readiness.mounts() > 0 && readiness.ready() >= readiness.mounts();
            boolean bears = readiness != null && readiness.bearing() > 0;
            boolean target = f.designated != null;
            pen.additive();
            double arcX = left + 4;
            double arcY = y + 4;
            pen.ring(arcX, arcY, 4, HoloPen.DIM, 0.35, 0.7);
            if (share > 0.0) {
                pen.arc(arcX, arcY, 4, -Math.PI / 2, -Math.PI / 2 + 2 * Math.PI * share,
                        ready ? (target && bears ? HoloPen.AMBER : HoloPen.CYAN) : HoloPen.DIM, 1.0, 1.4);
            }
            // Fully ready: RDY, BEAR or a dash. Part ready: how many of how many, so a bank that can still fire
            // says so. None ready: why, in the report's own word for it, so a bank with no power never reads as one
            // that is only charging.
            Component word;
            int wordRgb;
            if (ready) {
                word = Component.translatable(!target ? "voidcraft.tactical.holo.bank.ready"
                        : bears ? "voidcraft.tactical.holo.bank.bearing" : "voidcraft.tactical.holo.bank.not_bearing");
                wordRgb = target && bears ? HoloPen.AMBER : HoloPen.GREEN;
            } else if (readiness != null && readiness.ready() > 0) {
                word = f.words(row.ready());
                wordRgb = target && bears ? HoloPen.AMBER : f.rgbOf(row.ready());
            } else {
                BankHold hold = readiness == null ? BankHold.OFFLINE : readiness.hold();
                word = Component.translatable("voidcraft.tactical.holo.bank.hold."
                        + hold.name().toLowerCase(java.util.Locale.ROOT));
                wordRgb = hold == BankHold.COOLING ? HoloPen.DIM : hold == BankHold.RELOADING ? HoloPen.AMBER
                        : HoloPen.RED;
            }
            pen.fitted(TacticalConsolePanel.componentOf(row.name()), left + 12, y,
                    box.w() - 32 - pen.width(word), live ? HoloPen.AMBER : HoloPen.TEXT, HoloPen.LEFT);
            pen.text(word, box.right() - 8, y, wordRgb, HoloPen.RIGHT);
            y += 11;
            shown++;
        }
        if (f.banks.banks().isEmpty()) {
            pen.fitted(TacticalConsolePanel.componentOf(f.banks.banksEmpty()), left, y, box.w() - 16, HoloPen.DIM,
                    HoloPen.LEFT);
        } else if (shown < f.banks.banks().size()) {
            pen.text(Component.translatable("voidcraft.tactical.holo.more", f.banks.banks().size() - shown),
                    box.right() - 8, box.bottom() - 12, HoloPen.DIM, HoloPen.RIGHT);
        }
    }

    /** The designated contact: its hologram, the lock, range and closing rate, and its shield and hull bands. */
    static void targetCard(TacticalHoloScreen screen, TacticalHoloFrame f, HoloLayout.Box box) {
        HoloPen pen = f.pen;
        pen.panel(box.x(), box.y(), box.w(), box.h(), Component.translatable("voidcraft.tactical.holo.target"),
                HoloPen.VIOLET);
        int holo = Math.max(50, box.h() - 104);
        HoloTargetPage.hologram(screen.tank, 0.0, f, new HoloLayout.Box(box.x() + 3, box.y() + 14, box.w() - 6, holo),
                false);
        int left = box.x() + 8;
        int y = box.y() + 16 + holo;
        var readings = f.target.readings();
        if (f.designated != null) {
            int rgb = f.relationRgb(f.designated.relation().orElse(null));
            pen.fitted(f.designatedLabel(), left, y, box.w() - 16, rgb, HoloPen.LEFT);
        }
        y += 11;
        pen.text(f.lockWord(), left, y, f.lockRgb(), HoloPen.LEFT);
        y += 10;
        pen.bar(left, y, box.w() - 16, 3, f.designated == null ? 0 : f.lock == LockState.ACQUIRING ? f.lockProgress
                : f.lock == LockState.LOCKED || f.lock == LockState.DEGRADED ? 1.0 : 0.0, f.lockRgb(), 20);
        y += 8;
        // Range and its rate side by side, large enough to read at a glance, as the artifact's card has them.
        int half = (box.w() - 16) / 2;
        pen.caption(Component.translatable("voidcraft.tactical.target_view.label.range"), left, y, HoloPen.DIM,
                HoloPen.LEFT);
        pen.caption(Component.translatable(readings.closingLabelKey()), left + half, y, HoloPen.DIM, HoloPen.LEFT);
        y += 10;
        if (f.designated == null) {
            // Nothing designated: nothing to measure, which is not the same as not knowing.
            pen.text(Component.translatable("voidcraft.tactical.holo.none"), left, y, HoloPen.DIM, HoloPen.LEFT);
            pen.text(Component.translatable("voidcraft.tactical.holo.none"), left + half, y, HoloPen.DIM, HoloPen.LEFT);
        } else {
            pen.labelFitted(f.brief(readings.range()), left, y, half - 4, f.briefRgb(readings.range()),
                    HoloPen.LEFT);
            pen.labelFitted(f.brief(readings.closing()), left + half, y, half - 4, f.briefRgb(readings.closing()),
                    HoloPen.LEFT);
        }
        y += 13;
        var shield = readings.shield();
        bandRow(f, Component.translatable("voidcraft.tactical.holo.view.shield"), shield.bandCount() > 0
                && shield.bandIndex().isPresent() ? (shield.bandIndex().getAsInt() + 1) / (double) shield.bandCount()
                : -1, HoloDefensePage.shieldRgb(f), left, y, box.w() - 16);
        y += 10;
        var hull = readings.hull();
        double hullShare = hull.count() > 0 ? hull.lit() / (double) hull.count() : -1;
        bandRow(f, Component.translatable("voidcraft.tactical.holo.view.hull"), hullShare, hullShare > 0.5
                ? HoloPen.GREEN : hullShare > 0.25 ? HoloPen.AMBER : HoloPen.RED, left, y, box.w() - 16);
    }

    /**
     * A label and a segmented bar; a band nobody has disclosed is a dim empty bar with a question mark, never a guess.
     *
     * @param share the lit share, or negative when it is not known
     */
    static void bandRow(TacticalHoloFrame f, Component label, double share, int rgb, int x, int y, int width) {
        HoloPen pen = f.pen;
        pen.caption(label, x, y + 1, HoloPen.DIM, HoloPen.LEFT);
        int barX = x + 30;
        int barWidth = width - 30 - (share < 0 ? 10 : 0);
        pen.bar(barX, y + 2, barWidth, 4, Math.max(0.0, share), share < 0 ? HoloPen.DIM : rgb, 16);
        if (share < 0) {
            pen.text(Component.translatable("voidcraft.tactical.holo.band_unknown"), x + width, y, HoloPen.DIM,
                    HoloPen.RIGHT);
        }
    }

    /** A label on the left and its value on the right of one line, the value cut short before it meets the label. */
    static void row(TacticalHoloFrame f, Component label, Component value, int rgb, int x, int y, int width) {
        f.pen.caption(label, x, y + 1, HoloPen.DIM, HoloPen.LEFT);
        int room = width - f.pen.captionWidth(label) - 6;
        f.pen.fitted(value, x + width, y, room, rgb, HoloPen.RIGHT);
    }

    /** Every contact the report holds, the designated first, each with its relation's mark, number and range. */
    private static void contactStack(TacticalHoloFrame f, HoloLayout.Box box) {
        HoloPen pen = f.pen;
        pen.panel(box.x(), box.y(), box.w(), box.h(), Component.translatable("voidcraft.tactical.holo.contacts",
                f.contacts.contacts().size()), HoloPen.CYAN);
        int y = box.y() + 18;
        int shown = 0;
        for (int pass = 0; pass < 2; pass++) {
            for (OverlayContact contact : f.contacts.contacts()) {
                if ((pass == 0) != (contact == f.designated)) {
                    continue;
                }
                if (y + 10 > box.bottom() - 3) {
                    continue;
                }
                IffRelation relation = contact.relation().orElse(null);
                int rgb = f.relationRgb(relation);
                if (contact == f.designated) {
                    pen.additive();
                    pen.rect(box.x() + 4, y - 2, box.right() - 4, y + 9, HoloPen.VIOLET, 0.14);
                }
                pen.additive();
                HoloSolids.glyph(pen, box.x() + 11, y + 3.5, 3, TacticalHoloFrame.relationShape(relation), rgb, 1.0);
                Component token = TacticalHoloFrame.tokenLabel(contact);
                pen.text(token, box.x() + 19, y, rgb, HoloPen.LEFT);
                Component kind = Component.translatable(OverlayKeys.relationKey(relation));
                Component whereFirst = contact.positioned() ? TacticalHoloFrame.range(f.rangeOf(contact))
                        : Component.translatable("voidcraft.tactical.holo.bearing_short");
                int kindX = box.x() + 19 + pen.width(token) + 5;
                pen.alpha *= 0.75;
                pen.fitted(kind, kindX, y, box.right() - 12 - pen.width(whereFirst) - kindX, rgb, HoloPen.LEFT);
                pen.alpha /= 0.75;
                Component where = contact.positioned() ? TacticalHoloFrame.range(f.rangeOf(contact))
                        : Component.translatable("voidcraft.tactical.holo.bearing_short");
                pen.text(where, box.right() - 8, y, contact == f.designated ? HoloPen.WHITE : HoloPen.DIM,
                        HoloPen.RIGHT);
                y += 11;
                shown++;
            }
        }
        if (f.contacts.contacts().isEmpty()) {
            pen.text(Component.translatable("voidcraft.tactical.holo.no_contacts"), box.x() + 8, y, HoloPen.DIM,
                    HoloPen.LEFT);
        } else if (shown < f.contacts.contacts().size()) {
            pen.text(Component.translatable("voidcraft.tactical.holo.more", f.contacts.contacts().size() - shown),
                    box.right() - 8, box.y() + 5, HoloPen.DIM, HoloPen.RIGHT);
        }
    }
}
