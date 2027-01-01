package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.client.transporter.TransporterStatusClient;
import dev.voidcraft.client.tactical.ShieldColourControl;
import dev.voidcraft.client.tactical.ShieldPowerControl;
import dev.voidcraft.client.tactical.holo.HexShell;
import dev.voidcraft.client.tactical.holo.HoloCam;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.contract.bridge.TacticalStationProjection;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.transporter.TransporterShipStatus;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.network.chat.Component;

/**
 * The Defense page (ADR-0135 Amendment 3): the seat's own ship inside her six shield faces.
 *
 * <p>The ship is her own blocks, drawn in her own frame. The shell round her is a hex-cell ellipsoid in her shield
 * colour, each face as dense as the charge this seat's bridge readout reports for it: a face that is down or
 * collapsed is drawn holed and red, a face whose charge just fell has a wave crossing it, and a face with a transport
 * window open (ADR-0152) has an aperture in it. Beside it are the shield colour and power keys, each face's charge,
 * state, overcharge keys and window key, and the window policy keys: every one a classic Tactical key under its own
 * button id.
 */
final class HoloDefensePage {

    /** The six faces' directions in the ship's frame, in {@link ShieldRegion}'s order. */
    static final double[][] AXES = {{0, 0, 1}, {0, 0, -1}, {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}};

    private static final double[] A = new double[4];
    private static final double[] B = new double[4];

    private HoloDefensePage() {
    }

    /** @return each face's charge, 0 to 1 and above when overcharged, 0 for a face down; null before a readout */
    static double[] charges(TacticalHoloFrame f) {
        Optional<TacticalStationProjection> tactical = f.readout.map(readout -> readout.tactical())
                .filter(TacticalStationProjection::present);
        if (tactical.isEmpty() || tactical.get().regions().isEmpty()) {
            return null;
        }
        double[] charge = new double[6];
        for (TacticalStationProjection.ShieldRegionRow row : tactical.get().regions()) {
            charge[row.region().ordinal()] = row.enabled() && !row.collapsed() ? row.chargePermille() / 1000.0 : 0.0;
        }
        return charge;
    }

    /** @return the ship's shield colour as this seat's readout reports it, through the viewer's palette */
    static int shieldRgb(TacticalHoloFrame f) {
        ShieldColour colour = f.readout.flatMap(readout -> readout.tactical().colour()).orElse(ShieldColour.BLUE);
        boolean safe = f.config.colorSafePalette();
        return switch (colour) {
            case BLUE -> safe ? 0x56B4E9 : 0x4FB4FF;
            case GREEN -> safe ? 0x009E73 : 0x5AFFAA;
            case AMBER -> safe ? 0xE69F00 : 0xFFBE50;
            case VIOLET -> safe ? 0xCC79A7 : 0xBE8CFF;
        };
    }

    /** @return the waves crossing the seat's own shell */
    static List<HoloSolids.Ripple> ripples(TacticalHoloFrame f) {
        return f.ownRipples;
    }

    static void render(TacticalHoloScreen screen, TacticalHoloFrame f) {
        HoloPen pen = f.pen;
        HoloLayout.Box hero = f.layout.hero();
        HoloLayout.Box beside = f.layout.beside();
        pen.panel(hero.x(), hero.y(), hero.w(), hero.h(), null, HoloPen.CYAN);
        double[] charge = charges(f);
        int shield = shieldRgb(f);
        Optional<TransporterShipStatus> status = TransporterStatusClient.status();
        int window = -1;
        if (status.isPresent()) {
            for (TransporterShipStatus.Window open : status.get().windows()) {
                window = open.region().ordinal();
            }
        }
        pen.clip(hero.x() + 1, hero.y() + 1, hero.w() - 2, hero.h() - 2);
        pen.additive();
        pen.bloom(hero.x() + hero.w() / 2.0, hero.y() + hero.h() / 2.0, hero.h() * 0.6, shield, 0.06);
        double rx = 1.3;
        double ry = 0.9;
        double rz = 1.9;
        double centreX = 0.0;
        double centreY = 0.0;
        double centreZ = 0.0;
        if (f.own.isPresent()) {
            OwnShipHull.Model model = f.own.get();
            // Round her hull as it is drawn, so no part of her stands outside her own shield.
            double[] fit = HoloSolids.enclosing(model.mesh(), HoloSolids.IDENTITY, 1.0, 0.18);
            centreX = fit[0];
            centreY = fit[1];
            centreZ = fit[2];
            rx = fit[3];
            ry = fit[4];
            rz = fit[5];
        }
        // Framed to her shield: the shell fills most of the glass whatever her size.
        HoloCam cam = camera(screen, hero, rx, ry, rz);
        f.own.ifPresent(model -> HoloSolids.mesh(pen, cam, model.mesh(), 0, 0, 0, 1.0, HoloSolids.IDENTITY,
                HoloPen.CYAN, HoloSolids.Look.holo(0.16, 1.0, 0.8)));
        if (charge != null) {
            HoloSolids.shell(pen, cam, centreX, centreY, centreZ, rx, ry, rz, HoloSolids.IDENTITY, HexShell.cells(3),
                    new HoloSolids.ShellLook(shield, 0.6, charge, window, f.ownRipples, f.nowMs, 0.6));
        }
        pen.additive();
        for (HoloSolids.Ripple ripple : f.ownRipples) {
            long age = f.nowMs - ripple.atMs();
            if (age < 400 && cam.project(ripple.dx() * 6, ripple.dy() * 6, ripple.dz() * 6, A)
                    && cam.project(centreX + ripple.dx() * rx, centreY + ripple.dy() * ry, centreZ + ripple.dz() * rz,
                            B)) {
                double k = 1 - age / 400.0;
                pen.line(A[0], A[1], B[0], B[1], HoloPen.RED, k, 1.4);
                pen.bloom(B[0], B[1], 26 * k + 4, HoloPen.WHITE, 0.9 * k);
            }
        }
        // The shell's middle and reach on the glass, so a face's label is set beyond its edge, never on it: a face
        // turned towards the camera would otherwise project inside the shell.
        double middleX = Double.NaN;
        double middleY = 0;
        double reach = 0;
        if (cam.project(centreX, centreY, centreZ, B)) {
            middleX = B[0];
            middleY = B[1];
            for (double[] axis : AXES) {
                if (cam.project(centreX + axis[0] * rx, centreY + axis[1] * ry, centreZ + axis[2] * rz, B)) {
                    reach = Math.max(reach, Math.hypot(B[0] - middleX, B[1] - middleY));
                }
            }
        }
        for (ShieldRegion region : ShieldRegion.values()) {
            double[] axis = AXES[region.ordinal()];
            // Well clear of the shell, and kept inside the glass.
            if (!cam.project(centreX + axis[0] * rx * 1.8, centreY + axis[1] * ry * 1.9, centreZ + axis[2] * rz * 1.7,
                    A)) {
                continue;
            }
            if (!Double.isNaN(middleX)) {
                double dx = A[0] - middleX;
                double dy = A[1] - middleY;
                double out = Math.hypot(dx, dy);
                double least = reach + 18;
                if (out < least) {
                    // Along its own direction from the middle; straight up for the face that points at the camera.
                    double ux = out > 1.0e-6 ? dx / out : 0.0;
                    double uy = out > 1.0e-6 ? dy / out : -1.0;
                    A[0] = middleX + ux * least;
                    A[1] = middleY + uy * least;
                }
            }
            A[0] = Math.max(hero.x() + 30, Math.min(hero.right() - 30, A[0]));
            A[1] = Math.max(hero.y() + 14, Math.min(hero.bottom() - 30, A[1]));
            double value = charge == null ? 0.0 : charge[region.ordinal()];
            boolean down = charge != null && value <= 0.0;
            // The face's name a caption over its charge, as the mock labels them: small, off the shell.
            pen.caption(Component.translatable("voidcraft.tactical.holo.face."
                    + region.name().toLowerCase(Locale.ROOT)), A[0], A[1] - 2 - pen.captionHeight(),
                    down ? HoloPen.RED : HoloPen.TEXT, HoloPen.CENTRE);
            pen.text(charge == null ? Component.translatable("voidcraft.tactical.holo.defense.unknown")
                    : down ? Component.translatable("voidcraft.tactical.holo.defense.down")
                    : Component.translatable("voidcraft.tactical.holo.percent", Math.round(value * 100)), A[0],
                    A[1] + 1, down ? HoloPen.RED : value < 0.5 ? HoloPen.AMBER : HoloPen.GREEN, HoloPen.CENTRE);
            if (window == region.ordinal()) {
                pen.caption(Component.translatable("voidcraft.tactical.holo.defense.window"), A[0],
                        A[1] + 2 + pen.lineHeight(), HoloPen.AMBER, HoloPen.CENTRE);
            }
        }
        pen.unclip();
        pen.caption(Gamepad.prompt("voidcraft.tactical.holo.defense.hint"), hero.x() + 7, hero.bottom() - 12,
                HoloPen.DIM, HoloPen.LEFT);
        panel(screen, f, beside, charge, shield, status);
    }

    private static HoloCam camera(TacticalHoloScreen screen, HoloLayout.Box hero, double rx, double ry, double rz) {
        double reach = Math.max(rx, Math.max(ry, rz));
        return HoloCam.orbit(hero.x(), hero.y(), hero.w(), hero.h(), screen.defenseYaw, screen.defensePitch,
                reach * 3.3, 0, 0, 0, 0.7);
    }

    /** What a face's charge is doing, from the console's own record of her charges on every page. */
    enum Trend { HOLDING, RECHARGING, TAKING_FIRE }

    private static Trend trend(TacticalHoloScreen screen, int face, double value, long nowMs) {
        if (nowMs - screen.faceFellAt[face] < 1_500) {
            return Trend.TAKING_FIRE;
        }
        if (value < 0.999 && nowMs - screen.faceRoseAt[face] < 2_000) {
            return Trend.RECHARGING;
        }
        return Trend.HOLDING;
    }

    private static void panel(TacticalHoloScreen screen, TacticalHoloFrame f, HoloLayout.Box box, double[] charge,
            int shield, Optional<TransporterShipStatus> status) {
        HoloPen pen = f.pen;
        pen.panel(box.x(), box.y(), box.w(), box.h(), Component.translatable("voidcraft.tactical.holo.own_shields"),
                HoloPen.CYAN);
        int left = box.x() + 7;
        int width = box.w() - 14;
        int half = (width - 3) / 2;
        int y = box.y() + 17;
        ShieldColourControl colour = ShieldColourControl.of(f.readout);
        f.key(new HoloLayout.Box(left, y, half, 18), TacticalConsolePanel.componentOf(colour.label()), shield,
                colour.offered().isPresent(), false, () -> colour.offered().ifPresent(next -> f.send.accept(
                        BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_COLOUR_BASE + next.wireId())),
                TacticalConsolePanel.componentOf(colour.tooltip()));
        ShieldPowerControl power = ShieldPowerControl.of(f.readout);
        f.key(new HoloLayout.Box(left + half + 3, y, half, 18), TacticalConsolePanel.componentOf(power.label()),
                HoloPen.CYAN, power.offered().isPresent(), false, () -> power.offered().ifPresent(raise ->
                        f.send.accept(raise ? BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_ON
                                : BridgeStationBlockEntity.BUTTON_TACTICAL_SHIELD_OFF)),
                TacticalConsolePanel.componentOf(power.tooltip()));
        y += 24;
        int rowHeight = Math.max(20, Math.min(30, (box.bottom() - 46 - y) / 6));
        Optional<TacticalStationProjection> tactical = f.readout.map(readout -> readout.tactical())
                .filter(TacticalStationProjection::present);
        for (ShieldRegion region : ShieldRegion.values()) {
            int face = region.ordinal();
            Component name = Component.translatable("voidcraft.tactical.holo.face."
                    + region.name().toLowerCase(Locale.ROOT));
            Optional<TacticalStationProjection.ShieldRegionRow> row = tactical.flatMap(found ->
                    found.regions().stream().filter(each -> each.region() == region).findFirst());
            double value = charge == null ? 0.0 : charge[face];
            boolean down = row.isPresent() && value <= 0.0;
            int rgb = row.isEmpty() ? HoloPen.DIM : down ? HoloPen.RED : value < 0.5 ? HoloPen.AMBER : shield;
            for (HoloSolids.Ripple ripple : f.ownRipples) {
                if (f.nowMs - ripple.atMs() < 400 && HexShell.faceOf(ripple.dx(), ripple.dy(), ripple.dz()) == face) {
                    pen.additive();
                    pen.rect(box.x() + 4, y - 2, box.right() - 4, y + rowHeight - 3, HoloPen.WHITE, 0.12);
                }
            }
            int keys = 3 * 15;
            pen.text(name, left, y, HoloPen.TEXT, HoloPen.LEFT);
            if (row.isPresent() && row.get().enabled() && !row.get().collapsed()) {
                Trend trend = trend(screen, face, value, f.nowMs);
                pen.text(Component.translatable("voidcraft.tactical.holo.defense.trend."
                        + trend.name().toLowerCase(Locale.ROOT)), left + 50, y, trend == Trend.TAKING_FIRE
                        ? HoloPen.RED : trend == Trend.RECHARGING ? HoloPen.AMBER : HoloPen.DIM, HoloPen.LEFT);
            }
            Component state = row.isEmpty() ? Component.translatable("voidcraft.tactical.holo.defense.unknown")
                    : !row.get().enabled() ? Component.translatable("voidcraft.tactical.holo.defense.off")
                    : row.get().collapsed() ? Component.translatable("voidcraft.tactical.holo.defense.collapsed")
                    : Component.translatable("voidcraft.tactical.holo.percent", Math.round(value * 100));
            pen.text(state, box.right() - 9 - keys, y, rgb, HoloPen.RIGHT);
            pen.bar(left, y + 10, width - keys - 4, 4, Math.min(1.0, value), rgb, 16);
            int base = BridgeStationBlockEntity.BUTTON_TACTICAL_OVERCHARGE_BASE + face * 2;
            int keyX = box.right() - 7 - keys + 2;
            f.command(new HoloLayout.Box(keyX, y, 13, 13),
                    Component.translatable("voidcraft.tactical.overcharge.nominal_short"), HoloPen.CYAN,
                    row.isPresent(), false, base,
                    Component.translatable("voidcraft.tactical.overcharge.nominal.tooltip", name));
            f.command(new HoloLayout.Box(keyX + 15, y, 13, 13),
                    Component.translatable("voidcraft.tactical.overcharge.boost_short"), HoloPen.AMBER,
                    row.isPresent(), row.map(found -> found.overchargeTargetPermille() > 1000).orElse(false),
                    base + 1, Component.translatable("voidcraft.tactical.overcharge.boost.tooltip", name));
            boolean open = status.map(found -> found.windows().stream().anyMatch(each -> each.region() == region))
                    .orElse(false);
            f.command(new HoloLayout.Box(keyX + 30, y, 13, 13),
                    Component.translatable("voidcraft.tactical.holo.key.window_short"), HoloPen.AMBER, row.isPresent(),
                    open, BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_BASE + face,
                    Component.translatable("voidcraft.tactical.holo.key.window.tooltip", name));
            y += rowHeight;
        }
        pen.captionFitted(Component.translatable("voidcraft.tactical.holo.defense.legend"), left, y + 2, width,
                HoloPen.DIM, HoloPen.LEFT);
        int third = (width - 6) / 3;
        int keyY = box.bottom() - 34;
        boolean auto = status.map(TransporterShipStatus::autoApprove).orElse(false);
        f.command(new HoloLayout.Box(left, keyY, third, 14),
                Component.translatable("voidcraft.tactical.holo.key.window_auto"), HoloPen.AMBER, true, auto,
                BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_AUTO, Component.translatable(auto
                        ? "voidcraft.tactical.window.policy_auto" : "voidcraft.tactical.window.policy_ask"));
        boolean asked = status.map(found -> !found.requests().isEmpty()).orElse(false);
        f.command(new HoloLayout.Box(left + third + 3, keyY, third, 14),
                Component.translatable("voidcraft.tactical.window.approve"), HoloPen.GREEN, asked, false,
                BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_APPROVE, null);
        f.command(new HoloLayout.Box(left + 2 * third + 6, keyY, third, 14),
                Component.translatable("voidcraft.tactical.window.deny"), HoloPen.RED, asked, false,
                BridgeStationBlockEntity.BUTTON_TACTICAL_WINDOW_DENY, null);
        Component waiting = status.filter(found -> !found.requests().isEmpty()).map(found -> {
            TransporterShipStatus.Request request = found.requests().get(0);
            return (Component) Component.translatable(request.fromOwnShip()
                    ? "voidcraft.tactical.window.request_own" : "voidcraft.tactical.window.request_friend",
                    Component.translatable("voidcraft.shields.region."
                            + request.region().name().toLowerCase(Locale.ROOT)),
                    (request.ticksLeft() + 19) / 20, found.requests().size());
        }).orElse(Component.translatable("voidcraft.tactical.window.no_request"));
        pen.fitted(TacticalHoloScreen.upper(waiting), left, box.bottom() - 14, width, asked ? HoloPen.AMBER
                : HoloPen.DIM, HoloPen.LEFT);
    }
}
