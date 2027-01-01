package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import dev.voidcraft.client.tactical.TacticalReading;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.TargetViewportCaption;
import dev.voidcraft.client.tactical.holo.BoxMesh;
import dev.voidcraft.client.tactical.holo.HexShell;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.contract.sensor.ScienceProjection;
import dev.voidcraft.model.lock.LockState;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * The Target page (ADR-0135 Amendment 3): the designated contact as a solid hologram in its shield shell, beside its
 * lock, range and closing rate in large type and the readings the classic Target page lists.
 *
 * <p>Every value is {@link TargetPageModel}'s, folded from this seat's own report. The hologram is the contact's
 * disclosed shell (ADR-0134) once the server has sent it and the class glyph until then, coloured by the disclosed
 * relation. It turns slowly, and a drag turns it, because no orientation is disclosed. The shell round it is drawn
 * while {@code SHIELD_PRESENCE} says shields are raised, as bright as the disclosed strength band; a wave crosses it
 * when a fire result says this seat's shot struck that shield, across the face the result names; the hull flashes
 * when one says the shot struck hull. The ring under it is the disclosed hull integrity band.
 */
final class HoloTargetPage {

    private static final double[] A = new double[4];
    private static long shapeToken = Long.MIN_VALUE;
    private static boolean shapeShown;
    private static long shapeAt;

    private HoloTargetPage() {
    }

    static void render(TacticalHoloScreen screen, TacticalHoloFrame f, Minecraft minecraft) {
        HoloPen pen = f.pen;
        HoloLayout.Box hero = f.layout.hero();
        HoloLayout.Box beside = f.layout.beside();
        pen.panel(hero.x(), hero.y(), hero.w(), hero.h(), null, HoloPen.CYAN);
        hologram(screen.tank, screen.targetYaw, f, hero.inset(2), true);
        aimStrip(f, hero);
        int camHeight = Math.min(beside.h() / 2 - 10, (beside.w() - 12) * 9 / 16 + 22);
        HoloLayout.Box camera = new HoloLayout.Box(beside.x(), beside.y(), beside.w(), camHeight);
        trackCamera(screen, f, minecraft, camera);
        HoloLayout.Box readout = new HoloLayout.Box(beside.x(), camera.bottom() + HoloLayout.GAP, beside.w(),
                beside.bottom() - camera.bottom() - HoloLayout.GAP);
        pen.panel(readout.x(), readout.y(), readout.w(), readout.h(), null, HoloPen.VIOLET);
        TargetPageModel.Readings readings = f.target.readings();
        int left = readout.x() + 10;
        int width = readout.w() - 20;
        int y = readout.y() + 9;
        pen.caption(Component.translatable("voidcraft.tactical.target_view.label.lock"), left, y, HoloPen.DIM,
                HoloPen.LEFT);
        readings.lockDetail().ifPresent(detail ->
                pen.fitted(TacticalHoloScreen.upper(f.words(detail)), readout.right() - 10, readout.y() + 9,
                        width - 40, f.rgbOf(detail), HoloPen.RIGHT));
        y += 11;
        big(f, f.lockWord(), left, y, width, f.lockRgb());
        y += 20;
        pen.bar(left, y, width, 4, f.designated == null ? 0 : f.lock == LockState.ACQUIRING ? f.lockProgress
                : f.lock == LockState.LOCKED || f.lock == LockState.DEGRADED ? 1.0 : 0.0, f.lockRgb(), 28);
        y += 10;
        int half = width / 2;
        pen.caption(Component.translatable("voidcraft.tactical.target_view.label.range"), left, y, HoloPen.DIM,
                HoloPen.LEFT);
        pen.caption(Component.translatable(readings.closingLabelKey()), left + half + 4, y, HoloPen.DIM, HoloPen.LEFT);
        y += 10;
        big(f, f.words(readings.range()), left, y, half, f.rgbOf(readings.range()));
        big(f, f.words(readings.closing()), left + half + 4, y, half - 4, f.rgbOf(readings.closing()));
        y += 22;
        TargetPageModel.Shield shield = readings.shield();
        line(f, "voidcraft.tactical.target_view.label.shields", shield.reading(), left, y, width);
        if (!(shield.reading() instanceof TacticalReading.Unknown)) {
            HoloBattlespace.bandRow(f, Component.empty(), shield.bandCount() > 0 && shield.bandIndex().isPresent()
                    ? (shield.bandIndex().getAsInt() + 1) / (double) shield.bandCount() : -1,
                    HoloDefensePage.shieldRgb(f), left + 82, y, width - 82);
        }
        y += 11;
        TargetPageModel.Band hull = readings.hull();
        double hullShare = hull.count() > 0 && hull.index().isPresent() ? hull.lit() / (double) hull.count() : -1;
        line(f, "voidcraft.tactical.target_view.label.hull", hull.reading(), left, y, width);
        if (!(hull.reading() instanceof TacticalReading.Unknown)) {
            HoloBattlespace.bandRow(f, Component.empty(), hullShare, hullShare > 0.5 ? HoloPen.GREEN
                    : hullShare > 0.25 ? HoloPen.AMBER : HoloPen.RED, left + 82, y, width - 82);
        }
        y += 13;
        TargetPageModel.Damage damage = readings.damage();
        if (shield.faces().isPresent() && y + 10 < readout.bottom()) {
            row(f, "voidcraft.tactical.target_view.label.faces", shield.faces().get(), left, y, width);
            y += 11;
        }
        if (y + 10 < readout.bottom()) {
            row(f, "voidcraft.tactical.target_view.label.weak_points", damage.weakPoints(), left, y, width);
            y += 11;
        }
        if (y + 10 < readout.bottom()) {
            row(f, "voidcraft.tactical.target_view.label.mounts", damage.mounts(), left, y, width);
            y += 11;
        }
        if (y + 10 < readout.bottom()) {
            row(f, "voidcraft.tactical.target_view.label.subsystems", damage.subsystems(), left, y, width);
        }
    }

    /**
     * The aim strip along the foot of the hologram (plan 3.1): the hull's centre, a system, Science's mark, a sixth of
     * the hull, or a part this seat was told of. Every key sends a button id; the server decides what it aims at from
     * this seat's own analysis, and the lit key is the aim it reports it solved.
     */
    static void aimStrip(TacticalHoloFrame f, HoloLayout.Box hero) {
        TargetAimStrip strip = TargetAimStrip.of(f.seatDesignates(),
                f.science.flatMap(dev.voidcraft.contract.sensor.ScienceProjection::solution));
        int keyHeight = 15;
        int rows = strip.rows().size();
        int stripHeight = rows * keyHeight + (rows - 1) * 2;
        int left = hero.x() + 8;
        int width = hero.w() - 16;
        int top = hero.bottom() - 8 - stripHeight;
        Component readout = Component.translatable(strip.readoutKey(), strip.readoutArgument().orElse(""));
        f.pen.caption(Component.translatable("voidcraft.tactical.aim.label"), left, top - 12, HoloPen.DIM,
                HoloPen.LEFT);
        f.pen.fitted(TacticalHoloScreen.upper(readout), left + 30, top - 13, width - 30,
                f.seatDesignates() ? HoloPen.AMBER : HoloPen.DIM, HoloPen.LEFT);
        for (int row = 0; row < rows; row++) {
            List<TargetAimStrip.Key> keys = strip.rows().get(row);
            int y = top + row * (keyHeight + 2);
            int each = (width - (keys.size() - 1) * 2) / keys.size();
            for (int index = 0; index < keys.size(); index++) {
                TargetAimStrip.Key key = keys.get(index);
                HoloLayout.Box box = new HoloLayout.Box(left + index * (each + 2), y, each, keyHeight);
                f.command(box, Component.translatable(key.labelKey()), row == 0 ? HoloPen.AMBER : HoloPen.CYAN,
                        key.enabled(), key.lit(), key.buttonId(), Component.translatable(key.tooltipKey()));
            }
        }
    }

    /** A label, then its value as a short word, before a bar drawn beside it. */
    private static void line(TacticalHoloFrame f, String label, TacticalReading reading, int x, int y, int width) {
        f.pen.caption(Component.translatable(label), x, y + 1, HoloPen.DIM, HoloPen.LEFT);
        // The bar beside it carries a known value; an unknown one is said in words, with no bar.
        if (reading instanceof TacticalReading.Unknown) {
            f.pen.caption(f.brief(reading), x + width, y + 1, HoloPen.DIM, HoloPen.RIGHT);
        }
    }

    private static void row(TacticalHoloFrame f, String label, TacticalReading reading, int x, int y, int width) {
        if (reading instanceof TacticalReading.Unknown) {
            // What the seat does not know recedes: a dim caption, never louder than the values it does know.
            Component name = Component.translatable(label);
            f.pen.caption(name, x, y + 1, HoloPen.DIM, HoloPen.LEFT);
            f.pen.captionFitted(f.brief(reading), x + width, y + 1, width - f.pen.captionWidth(name) - 6, HoloPen.DIM,
                    HoloPen.RIGHT);
            return;
        }
        HoloBattlespace.row(f, Component.translatable(label), f.brief(reading), f.briefRgb(reading), x, y, width);
    }

    /**
     * The track camera: her chase camera turned on the designated contact, a live picture with a crosshair where the
     * contact is believed to be. With no working exterior camera, or no contact with a place, it says which.
     */
    static void trackCamera(TacticalHoloScreen screen, TacticalHoloFrame f, Minecraft minecraft,
            HoloLayout.Box box) {
        HoloPen pen = f.pen;
        pen.panel(box.x(), box.y(), box.w(), box.h(), Component.translatable("voidcraft.tactical.holo.track_cam"),
                HoloPen.CYAN);
        // The panel is filled: the picture is drawn over the smallest 16:9 frame that covers it, and cut to it.
        HoloLayout.Box picture = new HoloLayout.Box(box.x() + 6, box.y() + 17, box.w() - 12, box.h() - 22);
        int frameW = picture.w();
        int frameH = (int) Math.ceil(frameW * 9 / 16.0);
        if (frameH < picture.h()) {
            frameH = picture.h();
            frameW = (int) Math.ceil(frameH * 16 / 9.0);
        }
        HoloLayout.Box frame = new HoloLayout.Box(picture.x() + (picture.w() - frameW) / 2,
                picture.y() + (picture.h() - frameH) / 2, frameW, frameH);
        HoloExteriorView.Shown shown = HoloExteriorView.prepareTrack(minecraft, f, screen.getMenu()::status,
                frame);
        pen.normal();
        pen.rect(picture.x(), picture.y(), picture.right(), picture.bottom(), 0x01050A, 1.0);
        if (shown.picture().isPresent() && shown.pose().isPresent()) {
            pen.clip(picture.x(), picture.y(), picture.w(), picture.h());
            ViewscreenRenderer.drawPicture(pen.graphics, frame.x(), frame.y(), frame.w(), frame.h(),
                    shown.picture().get());
            pen.unclip();
            pen.normal();
            // A camera's picture: a scanline on every other row and a slow bright band rolling down it.
            for (double row = picture.y(); row < picture.bottom(); row += 2 * pen.px) {
                pen.rect(picture.x(), row, picture.right(), row + pen.px, 0x000000, 0.18);
            }
            pen.additive();
            if (!f.config.motionReduced()) {
                double roll = picture.y() + (f.nowMs % 4_000) / 4_000.0 * picture.h();
                pen.rect(picture.x(), roll, picture.right(), Math.min(picture.bottom(), roll + 6), HoloPen.INK,
                        0.06);
            }
            double blink = f.config.flashReduced() ? 1.0 : 0.6 + 0.4 * Math.sin(f.nowMs / 300.0);
            pen.rect(picture.x() + 4, picture.y() + 4, picture.x() + 8, picture.y() + 8, HoloPen.RED, blink);
            pen.caption(Component.translatable("voidcraft.tactical.holo.track_cam.live"), picture.x() + 11,
                    picture.y() + 2, HoloPen.RED, HoloPen.LEFT);
            if (f.designated != null) {
                pen.text(f.designatedLabel(), picture.right() - 4, picture.y() + 2,
                        f.relationRgb(f.designated.relation().orElse(null)), HoloPen.RIGHT);
                if (HoloExteriorView.project(shown.pose().get(), f.designated.positionX(), f.designated.positionY(),
                        f.designated.positionZ(), A)) {
                    double x = frame.x() + A[0];
                    double y = frame.y() + A[1];
                    if (picture.holds((int) x, (int) y)) {
                        double r = 11;
                        pen.ring(x, y, r, f.lockRgb() == HoloPen.DIM ? HoloPen.CYAN : f.lockRgb(), 0.8, 0.7);
                        pen.line(x - r - 6, y, x - r + 2, y, HoloPen.INK, 0.8);
                        pen.line(x + r - 2, y, x + r + 6, y, HoloPen.INK, 0.8);
                        pen.line(x, y - r - 6, x, y - r + 2, HoloPen.INK, 0.8);
                        pen.line(x, y + r - 2, x, y + r + 6, HoloPen.INK, 0.8);
                    }
                }
            }
        } else {
            String key = f.designated == null ? "voidcraft.tactical.holo.track_cam.no_target"
                    : !f.designated.positioned() ? "voidcraft.tactical.holo.track_cam.no_fix"
                    : shown.source() == HoloExteriorView.Source.CHASE ? "voidcraft.tactical.holo.view.acquiring"
                    : HoloExteriorView.refusedNow() ? "voidcraft.tactical.holo.track_cam.blocked"
                    : "voidcraft.tactical.holo.view.no_camera";
            pen.fitted(Component.translatable(key), picture.x() + picture.w() / 2.0, picture.y() + picture.h() / 2.0
                    - 4, picture.w() - 8, HoloPen.DIM, HoloPen.CENTRE);
        }
        pen.additive();
        pen.outline(new double[] {picture.x(), picture.y(), picture.right(), picture.y(), picture.right(),
                picture.bottom(), picture.x(), picture.bottom()}, 4, HoloPen.CYAN, 0.35, 0.5);
    }

    /** Words at twice the font's size, or at its own size when they would not fit. */
    private static void big(TacticalHoloFrame f, Component text, int x, int y, int width, int rgb) {
        Component upper = TacticalHoloScreen.upper(text);
        if (f.pen.heroWidth(upper) <= width) {
            f.pen.hero(upper, x, y, rgb, HoloPen.LEFT);
        } else {
            f.pen.labelFitted(upper, x, y + 4, width, rgb, HoloPen.LEFT);
        }
    }

    /**
     * The designated contact as a hologram.
     *
     * @param big the Target page's own, with its caption and sparks; small on the target card
     */
    static void hologram(HoloTank tank, double dragYaw, TacticalHoloFrame f, HoloLayout.Box box, boolean big) {
        hologram(tank, dragYaw, f, box, big, !f.foreignTarget);
    }

    /**
     * @param shells whether the contact's disclosed hull may be looked up by its number: false for a picture whose
     *     numbers are another seat's (a contact token resolves only against the seat that minted it), which is drawn
     *     as its class glyph
     */
    static void hologram(HoloTank tank, double dragYaw, TacticalHoloFrame f, HoloLayout.Box box, boolean big,
            boolean shells) {
        hologram(tank, dragYaw, f, box, big, shells, null);
    }

    static void hologram(HoloTank tank, double dragYaw, TacticalHoloFrame f, HoloLayout.Box box, boolean big,
            boolean shells, TacticalHoloScreen desk) {
        HoloPen pen = f.pen;
        boolean still = f.config.motionReduced();
        pen.clip(box.x(), box.y(), box.w(), box.h());
        pen.additive();
        pen.bloom(box.x() + box.w() / 2.0, box.y() + box.h() * 0.92, box.w() * 0.5, HoloPen.CYAN, 0.12);
        double turn = (still ? 0.6 : f.nowMs / 1000.0 * 0.28) + (big ? dragYaw : 0.0);
        double approach = still ? 1.0 : Math.min(1.0, f.boot * 1.15);
        double zoom = desk == null ? 1 : desk.targetZoom * (1 - 0.3 * Math.pow(1 - approach, 3));
        HoloCam cam = desk == null
                ? HoloCam.orbit(box.x(), box.y(), box.w(), box.h(), turn, 0.32, 5.4, 0, -0.05, 0, 0.7)
                : HoloCam.orbit(box.x() + desk.panX, box.y() + desk.panY, box.w(), box.h(),
                        dragYaw, desk.targetPitch, 5.4, 0, -0.05, 0, 0.7 / zoom);
        if (desk != null) {
            pen.program(f, BridgePrograms.TABLE);
            TargetDesk.grid(pen, cam);
        }
        Optional<ScienceProjection> report = f.science;
        Optional<HullSilhouetteClientState.Shell> shell = f.designated == null || !shells ? Optional.empty()
                : HullSilhouetteClientState.shown(f.designated.token(), report);
        TargetViewportCaption caption = TargetViewportCaption.of(report.isPresent() || f.shipTarget,
                report.flatMap(ScienceProjection::solution).isPresent(), f.designated != null, shell.isPresent());
        TargetPageModel.Readings readings = f.target.readings();
        // The ring she stands on: the disclosed hull integrity band, a plain ring when none was disclosed.
        TargetPageModel.Band hull = readings.hull();
        if (hull.count() > 0 && hull.index().isPresent()) {
            double share = hull.lit() / (double) hull.count();
            int rgb = share > 0.5 ? HoloPen.GREEN : share > 0.25 ? HoloPen.AMBER : HoloPen.RED;
            for (int i = 0; i < hull.count(); i++) {
                double from = i * 2 * Math.PI / hull.count();
                HoloSolids.ring(pen, cam, 0, -0.85, 0, 1.62, from, from + 2 * Math.PI / hull.count() * 0.78,
                        i < hull.lit() ? rgb : HoloPen.DIM, i < hull.lit() ? 0.9 : 0.2, big ? 1.6 : 1.0);
            }
        } else {
            HoloSolids.ring(pen, cam, 0, -0.85, 0, 1.62, HoloPen.CYAN, 0.3, 0.7);
        }
        HoloSolids.ring(pen, cam, 0, -0.85, 0, 1.45, HoloPen.CYAN, 0.2, 0.5);
        if (caption.drawsContact() && f.designated != null) {
            long token = f.designated.token().value();
            if (token != shapeToken || shell.isPresent() != shapeShown) {
                shapeToken = token;
                shapeShown = shell.isPresent();
                shapeAt = f.nowMs;
            }
            int rgb = f.relationRgb(f.designated.relation().orElse(null));
            // The whole disclosed hull on every target picture, the Battlespace's card and Science's included: the
            // 12-cell miniature merged her into a few boxes there. Only the tanks' tiny icons keep the miniature.
            BoxMesh mesh = shell.map(found -> ContactMeshes.of(found, true)).orElse(ContactMeshes.GLYPH);
            double strength = f.reportHeldTicks > 40 ? 0.55 : 1.0;
            double flash = Math.max(0.0, 1.0 - (f.nowMs - tank.targetStruckAt) / 300.0);
            HoloSolids.Look look = HoloSolids.Look.holo(shell.isPresent() ? 0.2 : 0.05, strength, big ? 1.0 : 0.6)
                    .flash(flash);
            double assembled = (f.nowMs - shapeAt) / (desk == null ? 700.0 : 1500.0);
            if (assembled < 1.0 && !still) {
                double cut = mesh.lowest() + (mesh.highest() - mesh.lowest()) * Math.max(0.0, assembled);
                look = look.cut(cut);
                HoloSolids.ring(pen, cam, 0, cut, 0, 1.3, HoloPen.WHITE, 0.9, 0.9);
            }
            if (desk != null && desk.cut < 1 && (still || desk.cut < assembled)) {
                look = look.cut(mesh.lowest() + desk.cut * (mesh.highest() - mesh.lowest()));
            }
            if (desk != null && shell.isPresent()) {
                rgb = 0x3C8FB4;
            }
            double scale = shell.isPresent() ? 1.0 : 0.8;
            double[] rotation = shell.isPresent() ? HoloSolids.IDENTITY : HoloSolids.rotation(0, 0.3, 0.3);
            if (desk != null) {
                pen.program(f, BridgePrograms.HULL);
            }
            HoloSolids.mesh(pen, cam, mesh, 0, 0, 0, scale, rotation, rgb, look);
            if (desk != null) {
                pen.program(f, BridgePrograms.SCAN);
            }
            // A scan line runs down through her every few seconds.
            if (!still && !f.config.flashReduced()) {
                double phase = (f.nowMs % 3_600) / 1_300.0;
                if (phase < 1.0) {
                    HoloSolids.ring(pen, cam, 0, 0.8 - 1.6 * phase, 0, 1.25, HoloPen.INK,
                            0.55 * (1 - Math.abs(phase - 0.5) * 1.6), 0.9);
                }
            }
            TargetPageModel.Shield shield = readings.shield();
            if (shield.drawsShell()) {
                double band = shield.bandCount() > 0 && shield.bandIndex().isPresent()
                        ? (shield.bandIndex().getAsInt() + 1) / (double) shield.bandCount() : 0.0;
                // Round the hull as it is drawn, so every part of it is inside its shield.
                if (desk != null) {
                    pen.program(f, BridgePrograms.SHIELD);
                }
                double[] fit = HoloSolids.enclosing(mesh, rotation, scale, 0.12);
                HoloSolids.shell(pen, cam, fit[0], fit[1], fit[2], fit[3], fit[4], fit[5], HoloSolids.IDENTITY,
                        HexShell.cells(big ? 2 : 1), new HoloSolids.ShellLook(HoloPen.CYAN,
                                (0.16 + 0.5 * band) * strength, null, -1, tank.targetRipples, f.nowMs,
                                big ? 0.7 : 0.5));
            }
            if (desk != null && shell.isPresent() && f.seatDesignates()) {
                double level = still ? desk.cut : Math.min(desk.cut, assembled);
                double high = mesh.lowest() + level * (mesh.highest() - mesh.lowest());
                pen.program(f, BridgePrograms.PARTS);
                f.tableMesh = mesh;
                f.tableCamera = cam;
                f.cutHeight = high;
                TargetDesk.markers(desk, f, cam, box, shell.get().silhouette(), high, f.nowMs - shapeAt);
            }
            if (flash > 0 && big && !still && cam.project(0, 0, 0, A)) {
                pen.additive();
                for (int i = 0; i < 12; i++) {
                    double angle = i * 2.1 + tank.targetStruckAt % 7;
                    double out = (1 - flash) * 80 + 6;
                    pen.line(A[0] + Math.cos(angle) * out * 0.6, A[1] + Math.sin(angle) * out * 0.6,
                            A[0] + Math.cos(angle) * out, A[1] + Math.sin(angle) * out, HoloPen.AMBER, flash, 1.0);
                }
            }
        }
        pen.unclip();
        if (desk != null) {
            pen.program(f, BridgePrograms.GLASS);
        }
        if (desk == null && (big || !caption.drawsContact())) {
            Component words = Component.translatable(caption.key());
            if (big) {
                pen.text(words, box.x() + 8, box.y() + 7, caption == TargetViewportCaption.SHAPE ? HoloPen.CYAN
                        : HoloPen.AMBER, HoloPen.LEFT);
                if (f.designated != null) {
                    pen.text(f.designatedLabel(), box.right() - 8, box.y() + 7,
                            f.relationRgb(f.designated.relation().orElse(null)), HoloPen.RIGHT);
                }
                pen.caption(Gamepad.prompt("voidcraft.tactical.holo.target.hint"), box.x() + 8,
                        box.bottom() - 12, HoloPen.DIM, HoloPen.LEFT);
            } else {
                pen.fitted(words, box.x() + box.w() / 2.0, box.y() + box.h() / 2.0 - 4, box.w() - 8, HoloPen.DIM,
                        HoloPen.CENTRE);
            }
        }
    }
}
