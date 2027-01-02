package dev.voidcraft.adapter.fabric.client.seat.holo;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.adapter.fabric.client.bridge.SeatShipSchematic;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatClientState;
import dev.voidcraft.adapter.fabric.client.seat.SeatChaseView;
import dev.voidcraft.adapter.fabric.client.tactical.FireResultClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.seat.SeatMode;
import dev.voidcraft.client.seat.holo.HoloRigLifecycle;
import dev.voidcraft.client.seat.holo.SeatHudModel;
import dev.voidcraft.client.tactical.TargetStatus;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.contract.tactical.BankHold;
import dev.voidcraft.model.firecontrol.SalvoCount;
import dev.voidcraft.model.firecontrol.SalvoResult;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.shield.ShieldRegion;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The seated pilot's screen HUD (ADR-0131 Amendments 1 and 2): the cockpit's projections, drawn at the screen's own
 * pixels so every line is one pixel and every glyph is whole, laid out as the owner's references lay out a fighter's
 * cockpit.
 *
 * <ul>
 *   <li><b>Top:</b> the focus modes, the target bar (the designated contact's disclosed shield and hull bands), and a
 *       warning when one is owed.
 *   <li><b>Left:</b> her own ship, the Master Systems Display's hologram of her hull with its shield bubble and its
 *       damage; under it her plant, her hull and her weapons.
 *   <li><b>Right:</b> the designated target: a hologram of its class from what the seat's sensors disclosed, the target
 *       read-out every Tactical surface shows, the lock, and the contacts the seat holds.
 *   <li><b>Centre:</b> speed and throttle tapes either side of the layered look reticle, the lock being made on it, the
 *       banks' readiness round it, and the last salvo's hits.
 *   <li><b>Over the dash:</b> two cards for the focus mode; in COMBAT, the weapon banks and the torpedo launcher.
 *   <li><b>Bottom:</b> the dash ({@link CockpitDash}): Shield Status, the Tactical Map and the Sensor Radar.
 * </ul>
 *
 * <p>Every value is a field of a report this seat was sent; one that has not arrived reads NO FEED, never a zero. Every
 * motion is a change of real state: the boot ({@link HoloRigLifecycle}), a face's charge falling, a lock moving, a
 * salvo's answer, the plant failing. Reduced motion and reduced flashing are honoured throughout.
 */
final class SeatScreenHud {

    private static final SeatShipSchematic SCHEMATIC = new SeatShipSchematic();
    private static final ShieldRegion[] FACES = ShieldRegion.values();
    /** How long a struck face stays lit, ms. */
    private static final long HIT_FLASH_MS = 900;
    /** How long a salvo's answer stays on the reticle, ms. */
    private static final long SALVO_MS = 1_400;
    /** How long the lock confirmation pulses, ms. */
    private static final long LOCK_PULSE_MS = 700;

    private static final int[] lastCharge = new int[FACES.length];
    /** The hull's lost-block count last seen, and when it last rose. */
    private static int lastDestroyed = -1;
    private static long hullHitAt;
    /** How long a hull loss flashes the hologram, ms. */
    private static final long HULL_FLASH_MS = 1_200;
    private static final long[] faceHitAt = new long[FACES.length];
    private static long lastSalvoSequence = -1;
    private static long salvoAt;
    private static Optional<SalvoResult> shownSalvo = Optional.empty();
    private static LockState lastLock = LockState.RELEASED;
    private static long lockedAt;
    /** The ship and chair the reactions were last observed for, and when the HUD last drew. */
    private static Optional<Long> observedShip = Optional.empty();
    private static Optional<net.minecraft.core.BlockPos> observedChair = Optional.empty();
    private static long lastDrawnMs = Long.MIN_VALUE;
    /** Set when a frame went by without this HUD (a screen, third person, F1): the next one starts afresh. */
    private static boolean missed = true;
    /** A gap this long between drawn frames starts the reactions afresh too, for a pass that never reported one. */
    private static final long BASELINE_GAP_MS = 2_000;
    /** The viewer's palette for this frame. */
    private static AccessibilityConfig palette = AccessibilityConfig.defaults();

    private SeatScreenHud() {
    }

    /**
     * Draws the HUD.
     *
     * @param graphics the HUD's graphics
     * @param minecraft the client
     * @param scene what the world pass folded this frame
     * @param accessibility the viewer's settings
     * @param nowMs the client clock
     */
    static void render(GuiGraphics graphics, Minecraft minecraft, SeatHoloRenderer.HudScene scene,
            AccessibilityConfig accessibility, long nowMs) {
        HoloRigLifecycle.Frame look = scene.look();
        SeatPanelPainter.Inputs in = scene.painter();
        HudInk ink = new HudInk(graphics, minecraft.font, minecraft.getWindow());
        boolean still = accessibility.motionReduced();
        boolean steady = accessibility.flashReduced();
        boolean noPower = in.own().power().map(p -> p.generationWatts() == 0 && p.capacityWatts() == 0)
                .orElse(false);
        Optional<net.minecraft.core.BlockPos> chair = SeatClientState.chair();
        palette = accessibility;
        if (missed || !scene.ship().equals(observedShip) || !chair.equals(observedChair)
                || nowMs - lastDrawnMs > BASELINE_GAP_MS) {
            // A new seat, a new ship, or a return to the HUD after it was not drawn: what has already happened is
            // the baseline, never a hit, a salvo or a lock made now.
            baseline(in, scene.ship());
            observedShip = scene.ship();
            observedChair = chair;
        }
        lastDrawnMs = nowMs;
        missed = false;
        observeHits(in.systems(), nowMs);
        in.own().hull().ifPresent(hull -> {
            if (lastDestroyed >= 0 && hull.destroyedBlocks() > lastDestroyed) {
                hullHitAt = nowMs;
            }
            lastDestroyed = hull.destroyedBlocks();
        });
        observeSalvo(scene.ship(), nowMs);

        // The power failing destabilises the projection: it flickers and shudders (or, with reduced motion, simply
        // dims). It is the plant's own report that says so, not a guess.
        double unstable = 1.0;
        double shakeX = 0.0;
        if (noPower) {
            double noise = Math.sin(nowMs * 0.031) * Math.sin(nowMs * 0.0173 + 1.3);
            unstable = still || steady ? 0.45 : 0.35 + 0.35 * Math.abs(noise) + (noise > 0.85 ? 0.3 : 0.0);
            shakeX = still ? 0.0 : noise * 2.0;
        }
        double content = look.content() * unstable;
        ink.alpha = 1.0;
        graphics.pose().pushPose();
        try {
            // A shutdown folds everything to the horizon line; a power failure shudders it sideways.
            double squash = Math.max(0.02, 1.0 - look.collapse());
            graphics.pose().translate(shakeX, ink.height / 2.0 * (1.0 - squash), 0.0);
            graphics.pose().scale(1.0f, (float) squash, 1.0f);
            Layout layout = new Layout(ink.width, ink.height);
            // The hull hologram is drawn into its own viewport, which the fold and the shudder cannot move: it is
            // left out while the HUD folds, and flickers out with the rest while the plant has failed.
            boolean schematicSteady = look.collapse() <= 0.0 && (!noPower || unstable > 0.6);
            if (look.hull() > 0.05 && scene.ship().isPresent() && content > 0.05 && schematicSteady) {
                SCHEMATIC.draw(graphics, minecraft, scene.ship().get(), (int) layout.ownX0 + 4,
                        (int) layout.schematicY0, (int) (layout.ownX1 - layout.ownX0) - 8,
                        (int) (layout.schematicY1 - layout.schematicY0), nowMs / 1000.0, accessibility);
            }
            ink.begin();
            frames(ink, layout, look, noPower);
            ink.alpha = content;
            topBand(ink, layout, in, nowMs, noPower, steady);
            ownShip(ink, layout, in, nowMs, steady);
            target(ink, layout, in, nowMs, still);
            centre(ink, layout, in, nowMs, still, steady);
            focus(ink, layout, in);
            CockpitDash.draw(ink, layout.dash, in, scene.globe(), scene.worldToSeat(), faceHitAt, HIT_FLASH_MS, nowMs,
                    still,
                    look.frames(), look.brackets() * 0.9);
            targetBar(ink, layout, in);
            scanLine(ink, look);
            ink.end();
            texts(ink, layout, in, nowMs, noPower, steady);
            CockpitDash.words(ink, layout.dash, in, scene.globe(), scene.worldToSeat());
            targetBarWords(ink, layout, in);
            if (in.mode() == SeatMode.FLIGHT && SeatClientState.seated() && SeatChaseView.exteriorFpvResolved()
                    && content > 0.05 && schematicSteady) {
                SeatCameraFeed.paint(graphics, (int) (ink.width * 0.355), (int) (ink.height * 0.125),
                        (int) (ink.width * 0.29), (int) (ink.height * 0.235), true);
            }
        } finally {
            graphics.pose().popPose();
        }
    }

    /** Every region's place, from the GUI's size: built per frame from two numbers, allocating nothing large. */
    private static final class Layout {
        final double w;
        final double h;
        final double margin;
        final double ownX0;
        final double ownX1;
        final double tgtX0;
        final double tgtX1;
        final double panelY0;
        final double panelY1;
        final double schematicY0;
        final double schematicY1;
        final double cx;
        final double cy;
        final double tapeY0;
        final double tapeY1;
        final double speedX;
        final double throttleX;
        final double mfdY0;
        final double mfdY1;
        final double leftMfdX0;
        final double leftMfdX1;
        final double rightMfdX0;
        final double rightMfdX1;
        final CockpitDash.Places dash;

        Layout(double w, double h) {
            this.w = w;
            this.h = h;
            margin = w * 0.018;
            double column = w * 0.235;
            ownX0 = margin;
            ownX1 = margin + column;
            tgtX1 = w - margin;
            tgtX0 = w - margin - column;
            panelY0 = h * 0.115;
            // The glasses stop above the dash (ADR-0131 Amendment 2), which takes the bottom of the screen.
            panelY1 = h * 0.665;
            schematicY0 = panelY0 + h * 0.045;
            schematicY1 = schematicY0 + column * 0.58;
            cx = w / 2.0;
            cy = h / 2.0;
            tapeY0 = h * 0.37;
            tapeY1 = h * 0.63;
            speedX = cx - w * 0.165;
            throttleX = cx + w * 0.165;
            // The focus displays are two cards over the dash's middle, as the reference's weapon cards stand.
            mfdY0 = h * 0.6;
            mfdY1 = h * 0.7;
            leftMfdX0 = w * 0.34;
            leftMfdX1 = w * 0.495;
            rightMfdX0 = w * 0.505;
            rightMfdX1 = w * 0.66;
            dash = CockpitDash.Places.of(w, h);
        }
    }

    // ------------------------------------------------------------------ the state the HUD reacts to

    /** Tells the HUD a frame went by without it, so what changed meanwhile is not shown as happening now. */
    static void notDrawn() {
        missed = true;
    }

    /** Takes the reports as they stand as what has already happened. */
    private static void baseline(SeatPanelPainter.Inputs in, Optional<Long> ship) {
        java.util.Arrays.fill(lastCharge, 0);
        java.util.Arrays.fill(faceHitAt, 0L);
        lastDestroyed = in.own().hull().map(SeatHudModel.Hull::destroyedBlocks).orElse(-1);
        hullHitAt = 0L;
        in.systems().ifPresent(systems -> {
            for (SystemsShieldFace face : systems.shields()) {
                lastCharge[face.region().ordinal()] = face.chargePermille();
            }
        });
        lastSalvoSequence = ship.flatMap(FireResultClientState::salvo).map(SalvoResult::sequence).orElse(-1L);
        shownSalvo = Optional.empty();
        lastLock = selectedLock(in.contacts().stream().filter(SeatHudModel.ContactRow::selected).findFirst())
                .map(Readout::state).orElse(LockState.RELEASED);
        lockedAt = 0L;
    }

    /** A face whose charge fell since the last frame was struck: it lights, and an edge of the screen flashes. */
    private static void observeHits(Optional<ShipSystemsProjection> systems, long nowMs) {
        if (systems.isEmpty()) {
            return;
        }
        for (SystemsShieldFace face : systems.get().shields()) {
            int index = face.region().ordinal();
            int charge = face.chargePermille();
            if (lastCharge[index] > 0 && charge < lastCharge[index] - 15) {
                faceHitAt[index] = nowMs;
            }
            lastCharge[index] = charge;
        }
    }

    /** A new salvo answer on the fire-result channel: what the reticle shows next. */
    private static void observeSalvo(Optional<Long> ship, long nowMs) {
        Optional<SalvoResult> salvo = ship.flatMap(FireResultClientState::salvo);
        if (salvo.isPresent() && salvo.get().sequence() != lastSalvoSequence) {
            lastSalvoSequence = salvo.get().sequence();
            salvoAt = nowMs;
            shownSalvo = salvo;
        }
    }

    // ------------------------------------------------------------------ frames and the boot

    private static void frames(HudInk ink, Layout l, HoloRigLifecycle.Frame look, boolean noPower) {
        int rgb = noPower ? HudInk.DIM : HudInk.INK;
        double traced = look.frames();
        double brackets = look.brackets() * 0.9;
        double chamfer = l.w * 0.012;
        ink.alpha = Math.max(look.brackets(), look.frames());
        // The two side panes stand like canopy glass turned toward the pilot, their inner edges taller; the faint
        // glass is barely there, so the world shows through.
        double fill = look.fill() * 0.05;
        double rise = l.h * 0.03;
        ink.pane(l.ownX0, l.panelY0, l.ownX1, l.panelY1, rise, true, traced, brackets, fill, rgb);
        ink.pane(l.tgtX0, l.panelY0, l.tgtX1, l.panelY1, rise, false, traced, brackets, fill, rgb);
        ink.frame(l.leftMfdX0, l.mfdY0, l.leftMfdX1, l.mfdY1, chamfer * 0.6, traced, brackets, rgb);
        ink.frame(l.rightMfdX0, l.mfdY0, l.rightMfdX1, l.mfdY1, chamfer * 0.6, traced, brackets, rgb);
        // The top band's rule: a long line with its ends turned up, as the reference's canopy band.
        double y = l.h * 0.078;
        double a = l.w * 0.29;
        double b = l.w * 0.71;
        ink.line(a, y, b, y, rgb, 0.55 * traced);
        ink.line(a, y, a - l.w * 0.02, y - l.h * 0.03, rgb, 0.55 * traced);
        ink.line(b, y, b + l.w * 0.02, y - l.h * 0.03, rgb, 0.55 * traced);
    }

    /** The boot's scan plane, a bright line sweeping up the screen. */
    private static void scanLine(HudInk ink, HoloRigLifecycle.Frame look) {
        if (look.scan() < 0.0) {
            return;
        }
        double saved = ink.alpha;
        ink.alpha = 1.0;
        double y = ink.height * (1.0 - look.scan());
        ink.line(0, y, ink.width, y, HudInk.INK, 0.7);
        ink.rect(0, y, ink.width, y + ink.height * 0.04, HudInk.GLOW, 0.06);
        ink.alpha = saved;
    }

    // ------------------------------------------------------------------ the top band

    private static void topBand(HudInk ink, Layout l, SeatPanelPainter.Inputs in, long nowMs, boolean noPower,
            boolean steady) {
        // Tabs are text; their underline is light.
        SeatMode[] modes = SeatMode.values();
        double[] widths = new double[modes.length];
        double gap = ink.line * 1.6;
        double total = -gap;
        for (int i = 0; i < modes.length; i++) {
            widths[i] = ink.textWidth(tabLabel(modes[i]));
            total += widths[i] + gap;
        }
        double x = l.cx - total / 2.0;
        double y = l.h * 0.03 + ink.line;
        for (int i = 0; i < modes.length; i++) {
            if (modes[i] == in.mode()) {
                ink.line(x - 2, y + 1, x + widths[i] + 2, y + 1, HudInk.INK, 0.9);
            }
            x += widths[i] + gap;
        }
        if (noPower) {
            double pulse = steady ? 1.0 : 0.55 + 0.45 * Math.abs(Math.sin(nowMs * 0.006));
            ink.line(l.cx - l.w * 0.13, l.h * 0.235, l.cx + l.w * 0.13, l.h * 0.235, HudInk.RED, pulse);
        }
    }

    private static Component tabLabel(SeatMode mode) {
        return Component.literal((mode.ordinal() + 1) + " " + mode.name());
    }

    // ------------------------------------------------------------------ the target bar

    /** The top of the canopy names the target and its shield and hull, as the reference's target bar does. */
    private static final int BAR_SEGMENTS = 12;
    /** Where the target bar's frame starts, as a share of the screen's height: below the top band's rule. */
    private static final double BAR_Y = 0.088;

    private static double barX0(Layout l) {
        return l.cx - l.w * 0.155;
    }

    private static double barX1(Layout l) {
        return l.cx + l.w * 0.155;
    }

    private static void targetBar(HudInk ink, Layout l, SeatPanelPainter.Inputs in) {
        double x0 = barX0(l);
        double x1 = barX1(l);
        double y0 = l.h * BAR_Y;
        double y1 = y0 + ink.line * 3.6;
        Optional<SeatHudModel.ContactRow> selected = in.contacts().stream().filter(SeatHudModel.ContactRow::selected)
                .findFirst();
        int rgb = selected.map(row -> relationRgb(row.relation())).orElse(HudInk.DIM);
        ink.hair(x0, y0, x1, y0, rgb, 0.35);
        ink.hair(x0, y1, x1, y1, rgb, 0.35);
        ink.line(x0, y0, x0, y0 + ink.line * 0.6, rgb, 0.7);
        ink.line(x1, y0, x1, y0 + ink.line * 0.6, rgb, 0.7);
        if (selected.isEmpty()) {
            return;
        }
        double gaugeX = x0 + (x1 - x0) * 0.26;
        double gaugeW = (x1 - x0) * 0.56;
        Optional<SeatHudModel.Band> shield = dev.voidcraft.client.seat.holo.DashGeometry.shieldBand(
                ScienceClientState.current(), selected.get().token());
        int lit = shield.map(SeatScreenHud::barLit).orElse(0);
        ink.segments(gaugeX, y0 + ink.line * 1.5, gaugeW, ink.line * 0.6, BAR_SEGMENTS, lit, HudInk.GLOW);
        // No contributor discloses a hull band yet (there is no per-ship integrity aggregate): the gauge stays dark
        // until one does.
        Optional<SeatHudModel.Band> hull = dev.voidcraft.client.seat.holo.DashGeometry.hullBand(
                ScienceClientState.current(), selected.get().token());
        ink.segments(gaugeX, y0 + ink.line * 2.6, gaugeW, ink.line * 0.6, BAR_SEGMENTS, hull.map(SeatScreenHud::barLit)
                .orElse(0), hull.isPresent() ? HudInk.AMBER : HudInk.DIM);
    }

    /** How many of the target bar's segments a band lights: the top bucket lights them all. */
    private static int barLit(SeatHudModel.Band band) {
        return band.count() <= 1 ? BAR_SEGMENTS
                : (int) Math.round(BAR_SEGMENTS * (band.bucket() + 1) / (double) band.count());
    }

    private static void targetBarWords(HudInk ink, Layout l, SeatPanelPainter.Inputs in) {
        double x0 = barX0(l);
        double x1 = barX1(l);
        double y0 = l.h * BAR_Y;
        Optional<SeatHudModel.ContactRow> selected = in.contacts().stream().filter(SeatHudModel.ContactRow::selected)
                .findFirst();
        if (selected.isEmpty()) {
            String key = dev.voidcraft.adapter.fabric.client.seat.SeatInput.targetKey().map(Component::getString)
                    .orElse("Y").toUpperCase(Locale.ROOT);
            Component hint = Gamepad.active() ? Component.translatable("voidcraft.seat.reticle.pad",
                    Gamepad.hint(Action.WHEEL, ""))
                    : Component.literal("NO TARGET  -  LOOK AT A SHIP AND PRESS " + key);
            ink.textCentred(hint, l.cx,
                    y0 + ink.line * 0.3, HudInk.DIM, 0.85);
            return;
        }
        SeatHudModel.ContactRow row = selected.get();
        String relation = row.relation().map(r -> r.name()).orElse("UNKNOWN");
        String title = "TARGET: " + relation + " #" + row.token() + in.selectedSize().map(band -> "   CLASS "
                + (band.bucket() + 1) + "/" + band.count()).orElse("");
        ink.textCentred(Component.literal(title), l.cx, y0 + ink.line * 0.3, relationRgb(row.relation()), 1.0);
        double gaugeX = x0 + (x1 - x0) * 0.26;
        double gaugeEnd = x0 + (x1 - x0) * 0.82;
        Optional<SeatHudModel.Band> shield = dev.voidcraft.client.seat.holo.DashGeometry.shieldBand(
                ScienceClientState.current(), row.token());
        ink.textRight(Component.literal("SHIELD"), gaugeX - ink.line * 0.5, y0 + ink.line * 1.4, HudInk.DIM, 0.95);
        ink.text(Component.literal(shield.map(band -> (band.bucket() + 1) + "/" + band.count()).orElse("--")),
                gaugeEnd + ink.line * 0.5, y0 + ink.line * 1.4, HudInk.TEXT, 0.95);
        ink.textRight(Component.literal("HULL"), gaugeX - ink.line * 0.5, y0 + ink.line * 2.5, HudInk.DIM, 0.95);
        Optional<SeatHudModel.Band> hull = dev.voidcraft.client.seat.holo.DashGeometry.hullBand(
                ScienceClientState.current(), row.token());
        ink.text(Component.literal(hull.map(band -> (band.bucket() + 1) + "/" + band.count()).orElse("NOT SENSED")),
                gaugeEnd + ink.line * 0.5, y0 + ink.line * 2.5, hull.isPresent() ? HudInk.TEXT : HudInk.DIM, 0.8);
    }

    // ------------------------------------------------------------------ her own ship

    private static void ownShip(HudInk ink, Layout l, SeatPanelPainter.Inputs in, long nowMs, boolean steady) {
        SeatHudModel.OwnShip own = in.own();
        double x0 = l.ownX0 + l.w * 0.01;
        double x1 = l.ownX1 - l.w * 0.01;
        ink.hair(x0, l.panelY0 + ink.line * 1.7, x1, l.panelY0 + ink.line * 1.7, HudInk.INK, 0.35);
        impacts(ink, l, nowMs, steady);
        double y = l.schematicY1 + ink.line * 0.6;
        // Her six faces are the dash's Shield Status now (ADR-0131 Amendment 2); the glass keeps her plant.
        ink.hair(x0, y, x1, y, HudInk.INK, 0.25);
        y += ink.line * 0.5;
        // Plant: served against demand, storage, and the hottest core, each bar starting after the widest label.
        double barX = plantBarX(ink, x0, x1);
        if (own.power().isPresent()) {
            SeatHudModel.Power power = own.power().get();
            double served = power.demandWatts() <= 0 ? 1.0 : Math.min(1.0, power.servedWatts()
                    / (double) power.demandWatts());
            ink.bar(barX, y + ink.line * 0.45, x1 - barX, served,
                    served < 0.95 ? HudInk.AMBER : HudInk.INK);
            ink.bar(barX, y + ink.line * 1.45, x1 - barX, power.storedPermille() / 1000.0,
                    HudInk.GLOW);
        }
        if (own.plant().isPresent()) {
            SeatHudModel.Plant plant = own.plant().get();
            ink.bar(barX, y + ink.line * 2.45, x1 - barX, 1.0 - plant.hottestPermille() / 1000.0,
                    plant.hottestPermille() > 700 ? HudInk.RED : HudInk.GREEN);
        }
        y += ink.line * 4.2;
        ink.hair(x0, y, x1, y, HudInk.INK, 0.25);
        y += ink.line * 0.5;
        // Weapons: a diamond per bank, bright when it can fire, its heat under it.
        int row = 0;
        for (SeatHudModel.Bank bank : own.banks()) {
            double by = y + ink.line * 1.2 + row * ink.line * 1.35;
            if (by > l.panelY1 - ink.line * 1.4) {
                break;
            }
            boolean ready = bank.hold() == BankHold.NONE && bank.ready() > 0;
            int rgb = ready ? HudInk.INK : bank.hold() == BankHold.OVERHEATED || bank.hold() == BankHold.NO_POWER
                    ? HudInk.RED : HudInk.AMBER;
            ink.dot(x0 + ink.line * 0.4, by + ink.line * 0.4, ink.line * 0.22, rgb, ready ? 0.95 : 0.6);
            ink.bar(x0 + ink.line * 1.2, by + ink.line * 1.05, (x1 - x0) * 0.55,
                    Math.min(1000, bank.heatPermille()) / 1000.0, bank.heatPermille() > 800 ? HudInk.RED : HudInk.DIM);
            row++;
        }
    }

    /**
     * A shield face's charge falling sends a ripple out across the ship's hologram, amber, from her middle; a hull
     * loss flashes a red ring round her. Both are reactions to the systems report changing, never a timer of their own.
     */
    private static void impacts(HudInk ink, Layout l, long nowMs, boolean steady) {
        double cx = (l.ownX0 + l.ownX1) / 2.0;
        double cy = (l.schematicY0 + l.schematicY1) / 2.0;
        double rx = (l.ownX1 - l.ownX0) * 0.30;
        long newest = 0L;
        for (long at : faceHitAt) {
            newest = Math.max(newest, at);
        }
        long since = nowMs - newest;
        if (newest != 0L && since < HIT_FLASH_MS) {
            double t = since / (double) HIT_FLASH_MS;
            double grow = steady ? 1.0 : 0.7 + 0.7 * t;
            double fade = steady ? 0.45 * (1.0 - t) : 0.85 * (1.0 - t);
            ink.ellipse(cx, cy, rx * grow, rx * grow * 0.36, HudInk.AMBER, fade);
            if (!steady) {
                ink.ellipse(cx, cy, rx * grow * 0.75, rx * grow * 0.27, HudInk.AMBER, fade * 0.5);
            }
        }
        long hull = nowMs - hullHitAt;
        if (hullHitAt != 0L && hull < HULL_FLASH_MS) {
            double t = hull / (double) HULL_FLASH_MS;
            double pulse = steady ? 0.5 : 0.5 + 0.5 * Math.abs(Math.sin(t * Math.PI * 4.0));
            ink.ellipse(cx, cy, rx * 1.15, rx * 0.45, HudInk.RED, pulse * (1.0 - t));
        }
    }

    /** Where the plant's bars start: after the widest label beside them, but never leaving them less than a third. */
    private static double plantBarX(HudInk ink, double x0, double x1) {
        double label = ink.textWidth(Component.literal("PWR 8888/8888 W"));
        return Math.min(x0 + label + ink.line * 0.6, x1 - (x1 - x0) / 3.0);
    }

    // ------------------------------------------------------------------ the target

    private static void target(HudInk ink, Layout l, SeatPanelPainter.Inputs in, long nowMs, boolean still) {
        double x0 = l.tgtX0 + l.w * 0.01;
        double x1 = l.tgtX1 - l.w * 0.01;
        ink.hair(x0, l.panelY0 + ink.line * 1.7, x1, l.panelY0 + ink.line * 1.7, HudInk.INK, 0.35);
        double boxY0 = l.panelY0 + ink.line * 2.2;
        double boxY1 = boxY0 + (x1 - x0) * 0.46;
        Optional<SeatHudModel.ContactRow> selected = in.contacts().stream().filter(SeatHudModel.ContactRow::selected)
                .findFirst();
        boolean stale = ScienceClientState.ticksSinceReport() > 40;
        if (selected.isPresent()) {
            int rgb = relationRgb(selected.get().relation());
            // Sized by the disclosed size band; with none disclosed, drawn at a middling size, which claims nothing.
            double scale = in.selectedSize().map(band -> band.count() <= 1 ? 1.0
                    : 0.55 + 0.45 * band.bucket() / (double) (band.count() - 1)).orElse(0.75);
            double spin = still ? 0.6 : nowMs / 2600.0;
            // ADR-0134: the contact's own disclosed shell once it has been sent, the class shape until then.
            Optional<dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState.Shell> shell =
                    dev.voidcraft.adapter.fabric.client.sensor.HullSilhouetteClientState.shown(
                            new dev.voidcraft.model.sensor.ContactToken(selected.get().token()));
            if (shell.isPresent()) {
                SilhouetteHologram.draw(ink, (x0 + x1) / 2.0, (boxY0 + boxY1) / 2.0, (x1 - x0) * 0.42 * scale, spin,
                        rgb, stale ? 0.45 : 0.95, shell.get().outline());
            } else {
                TargetHologram.draw(ink, (x0 + x1) / 2.0, (boxY0 + boxY1) / 2.0, (x1 - x0) * 0.42 * scale, spin,
                        rgb, stale ? 0.45 : 0.95);
            }
            // A projector's cone under it, and a ground ring.
            double baseY = boxY1 - ink.line * 0.4;
            ink.arc((x0 + x1) / 2.0, baseY, (x1 - x0) * 0.22, Math.PI * 0.05, Math.PI * 0.95, rgb, 0.35);
        } else {
            // No target: an empty projector, its brackets waiting.
            double cx = (x0 + x1) / 2.0;
            double cy = (boxY0 + boxY1) / 2.0;
            double r = (x1 - x0) * 0.12;
            for (int i = 0; i < 4; i++) {
                double a0 = i * Math.PI / 2.0 + (still ? 0.0 : nowMs / 1800.0);
                ink.arc(cx, cy, r, a0, a0 + 0.6, HudInk.DIM, 0.6);
            }
        }
        ink.hair(x0, boxY1 + ink.line * 0.3, x1, boxY1 + ink.line * 0.3, HudInk.INK, 0.25);
        // The lock's bar, under the read-out.
        Optional<Readout> lock = selectedLock(selected);
        double lockY = boxY1 + ink.line * 6.6;
        if (lock.isPresent() && lock.get().state() != LockState.RELEASED) {
            boolean locked = lock.get().state() == LockState.LOCKED;
            ink.bar(x0, lockY + ink.line * 1.1, x1 - x0, locked ? 1.0 : lock.get().progressPermille() / 1000.0,
                    locked ? HudInk.RED : HudInk.AMBER);
        }
        // Contacts: a chevron per contact in the relation's colour, the designated one bracketed.
        double y = lockY + ink.line * 2.0;
        for (SeatHudModel.ContactRow row : in.contacts()) {
            if (y > l.panelY1 - ink.line * 1.2) {
                break;
            }
            int rgb = relationRgb(row.relation());
            double cx = x0 + ink.line * 0.5;
            double cy = y + ink.line * 0.4;
            double s = ink.line * 0.35;
            ink.line(cx - s, cy - s, cx + s, cy, rgb, 0.85);
            ink.line(cx + s, cy, cx - s, cy + s, rgb, 0.85);
            if (row.selected()) {
                ink.frame(x0 - 2, y - 2, x1, y + ink.line, ink.line * 0.3, 1.0, 0.0, HudInk.AMBER);
            }
            y += ink.line * 1.3;
        }
    }

    private static Optional<Readout> selectedLock(Optional<SeatHudModel.ContactRow> selected) {
        if (selected.isEmpty()) {
            return Optional.empty();
        }
        LockTracker locks = ScienceClientState.locks();
        for (int i = 0; i < locks.size(); i++) {
            Readout readout = locks.track(i).readout();
            if (readout.contact().value() == selected.get().token()) {
                return Optional.of(readout);
            }
        }
        return Optional.empty();
    }

    /** A relation's colour in the viewer's own palette (colour-safe included), the overlay's own mapping. */
    static int relationRgb(Optional<IffRelation> relation) {
        return dev.voidcraft.client.bridge.ConsolePalette.stateArgb(
                dev.voidcraft.client.hud.TacticalOverlay.colourStateOf(relation.orElse(null)), palette) & 0xFFFFFF;
    }

    // ------------------------------------------------------------------ the centre

    private static void centre(HudInk ink, Layout l, SeatPanelPainter.Inputs in, long nowMs, boolean still,
            boolean steady) {
        // Speed tape: ticks every metre a second, scrolling past a fixed pointer.
        OptionalInt throttle = in.helm().apply(SeatWords.THROTTLE);
        OptionalDouble speeds = SeatWords.speed(in.helm());
        if (throttle.isPresent() && speeds.isPresent()) {
            double speed = speeds.getAsDouble();
            double span = l.tapeY1 - l.tapeY0;
            double perUnit = span / 30.0;
            ink.hair(l.speedX, l.tapeY0, l.speedX, l.tapeY1, HudInk.INK, 0.4);
            int first = (int) Math.floor(speed - 15);
            for (int v = first; v <= first + 31; v++) {
                double y = l.cy + (speed - v) * perUnit;
                if (y < l.tapeY0 || y > l.tapeY1 || v < 0) {
                    continue;
                }
                double tick = v % 5 == 0 ? l.w * 0.012 : l.w * 0.005;
                ink.hair(l.speedX - tick, y, l.speedX, y, HudInk.INK, v % 5 == 0 ? 0.7 : 0.35);
            }
            ink.line(l.speedX + 2, l.cy, l.speedX + l.w * 0.012, l.cy - ink.line * 0.4, HudInk.INK, 0.9);
            ink.line(l.speedX + 2, l.cy, l.speedX + l.w * 0.012, l.cy + ink.line * 0.4, HudInk.INK, 0.9);
            // Throttle: a track filled from the bottom to the lever.
            double fill = throttle.getAsInt() / 1000.0;
            ink.hair(l.throttleX, l.tapeY0, l.throttleX, l.tapeY1, HudInk.INK, 0.35);
            ink.rect(l.throttleX - 1.5 * ink.px, l.tapeY1 - span * fill, l.throttleX + 1.5 * ink.px, l.tapeY1,
                    HudInk.INK, 0.8);
            for (int t = 0; t <= 10; t++) {
                double y = l.tapeY1 - span * t / 10.0;
                ink.hair(l.throttleX, y, l.throttleX + (t % 5 == 0 ? l.w * 0.012 : l.w * 0.005), y, HudInk.INK,
                        0.5);
            }
        }
        // The lock being made, on the reticle: segmented rings closing in as the acquisition runs, pinchers on lock.
        Optional<SeatHudModel.ContactRow> selected = in.contacts().stream().filter(SeatHudModel.ContactRow::selected)
                .findFirst();
        Optional<Readout> lock = selectedLock(selected);
        LockState state = lock.map(Readout::state).orElse(LockState.RELEASED);
        if (state == LockState.LOCKED && lastLock != LockState.LOCKED) {
            lockedAt = nowMs;
        }
        lastLock = state;
        double base = l.h * 0.035;
        reticle(ink, l.cx, l.cy, base, nowMs, still);
        if (state == LockState.DEGRADED) {
            // A lock losing its quality: the ring stays, amber, breathing.
            double breathe = still ? 0.7 : 0.45 + 0.35 * Math.abs(Math.sin(nowMs * 0.005));
            ink.arc(l.cx, l.cy, base, 0.0, Math.PI * 2.0, HudInk.AMBER, breathe);
        } else if (state == LockState.ACQUIRING) {
            // Two segmented rings close on the reticle, turning against each other, as the acquisition runs.
            double progress = lock.get().progressPermille() / 1000.0;
            double r = base * (2.6 - 1.6 * progress);
            double spin = still ? 0.0 : nowMs / 450.0;
            segmentedRing(ink, l.cx, l.cy, r, 6, 0.55, spin, HudInk.AMBER, 0.9);
            segmentedRing(ink, l.cx, l.cy, r * 0.82, 10, 0.4, -spin * 0.7, HudInk.AMBER, 0.55);
            pinchers(ink, l.cx, l.cy, r * 1.08, base * 0.32, HudInk.AMBER, 0.85);
        } else if (state == LockState.LOCKED) {
            // Locked: a solid red ring, four pinchers biting in, and a red ring turning outside it.
            ink.arc(l.cx, l.cy, base, 0.0, Math.PI * 2.0, HudInk.RED, 0.95);
            pinchers(ink, l.cx, l.cy, base * 1.25, base * 0.32, HudInk.RED, 0.95);
            segmentedRing(ink, l.cx, l.cy, base * 1.95, 8, 0.6, still ? 0.0 : -nowMs / 1500.0, HudInk.RED, 0.6);
            long since = nowMs - lockedAt;
            if (since < LOCK_PULSE_MS && !steady) {
                double t = since / (double) LOCK_PULSE_MS;
                ink.arc(l.cx, l.cy, base * (1.0 + t * 1.6), 0.0, Math.PI * 2.0, HudInk.RED, 0.8 * (1.0 - t));
            }
        }
        // Readiness round the reticle: an arc per bank under it, bright when it can fire.
        List<SeatHudModel.Bank> banks = in.own().banks();
        if (!banks.isEmpty()) {
            double r = base * 1.45;
            double span = Math.PI * 0.6;
            double start = Math.PI / 2.0 - span / 2.0;
            double step = span / banks.size();
            for (int i = 0; i < banks.size(); i++) {
                SeatHudModel.Bank bank = banks.get(i);
                boolean ready = bank.hold() == BankHold.NONE && bank.ready() > 0;
                double a0 = start + i * step + step * 0.12;
                ink.arc(l.cx, l.cy, r, a0, a0 + step * 0.76, ready ? HudInk.INK : HudInk.AMBER, ready ? 0.8 : 0.35);
            }
        }
        // The last salvo's answer: hit marks flaring on the reticle, fading.
        long since = nowMs - salvoAt;
        if (shownSalvo.isPresent() && since < SALVO_MS) {
            double fade = 1.0 - since / (double) SALVO_MS;
            SalvoResult salvo = shownSalvo.get();
            if (salvo.total(SalvoCount.HIT) > 0) {
                double inner = base * 0.55;
                double outer = base * (0.95 + (still ? 0.0 : 0.25 * (1.0 - fade)));
                for (int i = 0; i < 4; i++) {
                    double a = Math.PI / 4.0 + i * Math.PI / 2.0;
                    ink.line(l.cx + Math.cos(a) * inner, l.cy + Math.sin(a) * inner, l.cx + Math.cos(a) * outer,
                            l.cy + Math.sin(a) * outer, HudInk.AMBER, fade);
                }
            }
        }
    }

    /**
     * The look reticle (ADR-0131 Amendment 2), in the layered style of the owner's reference: a dashed ring turning
     * slowly, a ring of ticks, and an outer ring of four arcs turning the other way with two red accents. It marks
     * where the pilot looks, which is what Y designates; the bow's own cross is drawn where the nose points.
     */
    private static void reticle(HudInk ink, double cx, double cy, double base, long nowMs, boolean still) {
        double slow = still ? 0.0 : nowMs / 7000.0;
        segmentedRing(ink, cx, cy, base * 0.78, 16, 0.5, slow, HudInk.INK, 0.35);
        for (int deg = 0; deg < 360; deg += 10) {
            double a = Math.toRadians(deg);
            double inner = base * (deg % 30 == 0 ? 1.12 : 1.18);
            double outer = base * 1.24;
            ink.hair(cx + Math.cos(a) * inner, cy + Math.sin(a) * inner, cx + Math.cos(a) * outer,
                    cy + Math.sin(a) * outer, HudInk.INK, deg % 90 == 0 ? 0.55 : 0.25);
        }
        double turn = still ? 0.0 : -nowMs / 11000.0;
        segmentedRing(ink, cx, cy, base * 1.62, 4, 0.62, turn, HudInk.GLOW, 0.45);
        for (int i = 0; i < 2; i++) {
            double a0 = turn + Math.PI / 4.0 + i * Math.PI - 0.16;
            ink.arc(cx, cy, base * 1.74, a0, a0 + 0.32, HudInk.RED, 0.55);
        }
        double gap = base * 0.18;
        double arm = base * 0.42;
        ink.hair(cx - arm, cy, cx - gap, cy, HudInk.INK, 0.7);
        ink.hair(cx + gap, cy, cx + arm, cy, HudInk.INK, 0.7);
        ink.hair(cx, cy - arm, cx, cy - gap, HudInk.INK, 0.7);
        ink.hair(cx, cy + gap, cx, cy + arm, HudInk.INK, 0.7);
    }

    /** A ring of {@code count} arcs, each {@code fill} of its share of the circle, turned by {@code phase}. */
    private static void segmentedRing(HudInk ink, double cx, double cy, double r, int count, double fill, double phase,
            int rgb, double strength) {
        double share = Math.PI * 2.0 / count;
        for (int i = 0; i < count; i++) {
            double a0 = phase + i * share;
            ink.arc(cx, cy, r, a0, a0 + share * fill, rgb, strength);
        }
    }

    /** Four small triangles on the diagonals, pointing in. */
    private static void pinchers(HudInk ink, double cx, double cy, double r, double size, int rgb, double strength) {
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 4.0 + i * Math.PI / 2.0;
            double tipX = cx + Math.cos(a) * r;
            double tipY = cy + Math.sin(a) * r;
            double backX = cx + Math.cos(a) * (r + size);
            double backY = cy + Math.sin(a) * (r + size);
            double px = -Math.sin(a) * size * 0.6;
            double py = Math.cos(a) * size * 0.6;
            ink.line(tipX, tipY, backX + px, backY + py, rgb, strength);
            ink.line(backX + px, backY + py, backX - px, backY - py, rgb, strength);
            ink.line(backX - px, backY - py, tipX, tipY, rgb, strength);
        }
    }

    // ------------------------------------------------------------------ the focus displays

    private static void focus(HudInk ink, Layout l, SeatPanelPainter.Inputs in) {
        if (in.mode() == SeatMode.COMBAT) {
            // The weapon cards: a readiness gauge per gun bank, its mounts ready of its mounts, and a torpedo.
            double x0 = l.leftMfdX0 + l.w * 0.008;
            double x1 = l.leftMfdX1 - l.w * 0.008;
            List<SeatHudModel.Bank> guns = gunBanks(in);
            for (int row = 0; row < Math.min(CARD_ROWS, guns.size()); row++) {
                SeatHudModel.Bank bank = guns.get(row);
                double y = l.mfdY0 + ink.line * (1.75 + row * 1.25);
                boolean ready = bank.hold() == BankHold.NONE && bank.ready() > 0;
                ink.segments(x0 + (x1 - x0) * 0.6, y, (x1 - x0) * 0.4, ink.line * 0.55, Math.max(1, bank.mounts()),
                        bank.ready(), ready ? HudInk.GLOW : HudInk.AMBER);
            }
            boolean tubes = in.readiness().map(report -> !report.launchers().isEmpty()).orElse(false);
            if (!tubes) {
                return;
            }
            double tx0 = l.rightMfdX0 + l.w * 0.012;
            double ty = l.mfdY0 + ink.line * 2.4;
            double len = (l.rightMfdX1 - l.rightMfdX0) * 0.42;
            ink.line(tx0, ty, tx0 + len, ty, HudInk.GLOW, 0.85);
            ink.line(tx0 + len, ty, tx0 + len + ink.line * 0.6, ty + ink.line * 0.3, HudInk.GLOW, 0.85);
            ink.line(tx0 + len + ink.line * 0.6, ty + ink.line * 0.3, tx0 + len, ty + ink.line * 0.6, HudInk.GLOW,
                    0.85);
            ink.line(tx0 + len, ty + ink.line * 0.6, tx0, ty + ink.line * 0.6, HudInk.GLOW, 0.85);
            ink.line(tx0, ty - ink.line * 0.25, tx0, ty + ink.line * 0.85, HudInk.GLOW, 0.85);
            return;
        }
        if (in.mode() == SeatMode.POWER && in.own().pips().isPresent()) {
            SeatHudModel.Pips pips = in.own().pips().get();
            double x0 = l.leftMfdX0 + l.w * 0.035;
            double w = l.leftMfdX1 - l.w * 0.008 - x0;
            for (int family = 0; family < 3; family++) {
                double y = l.mfdY0 + ink.line * (1.8 + family * 1.2);
                ink.segments(x0, y, w, ink.line * 0.55, 8, pips.of(family), HudInk.INK);
            }
        }
    }

    /** The COMBAT cards' words: each bank's name and readiness, and the launcher's rounds. */
    /** How many gun banks a weapon card lists before it says how many more there are. */
    private static final int CARD_ROWS = 3;

    /** The ship's banks that fire beams, for the gun card: the launchers have the torpedo card of their own. */
    private static List<SeatHudModel.Bank> gunBanks(SeatPanelPainter.Inputs in) {
        List<SeatHudModel.Bank> guns = new java.util.ArrayList<>();
        for (SeatHudModel.Bank bank : in.own().banks()) {
            if (bank.bank().family() != dev.voidcraft.model.firecontrol.BankFamily.LAUNCHER) {
                guns.add(bank);
            }
        }
        return guns;
    }

    /** The COMBAT cards' words: each gun bank's family, sector and readiness, the trigger, the launcher's rounds. */
    private static void combatCards(HudInk ink, Layout l, SeatPanelPainter.Inputs in, double x0, double rx0,
            double y) {
        double cardRight = l.leftMfdX1 - l.w * 0.008;
        Component title = Component.literal("WEAPON BANKS");
        ink.text(title, x0, y, HudInk.TEXT, 1.0);
        List<dev.voidcraft.adapter.fabric.client.seat.SeatFireGroups.Group> groups =
                dev.voidcraft.adapter.fabric.client.seat.SeatFireGroups.of(in.readiness());
        String trigger = groups.get(Math.floorMod(SeatClientState.fireGroup(), groups.size())).label()
                .toUpperCase(Locale.ROOT);
        // The trigger's group beside the title, cut to the room the card has for it.
        double room = cardRight - (x0 + ink.textWidth(title) + ink.line);
        String fitted = ink.font.plainSubstrByWidth(trigger, (int) Math.max(0.0, room / ink.textScale));
        if (!fitted.isEmpty()) {
            ink.textRight(Component.literal(fitted), cardRight, y, HudInk.AMBER, 0.9);
        }
        ink.text(Component.literal("TORPEDO LAUNCHER"), rx0, y, HudInk.TEXT, 1.0);
        if (in.readiness().isEmpty()) {
            ink.text(Component.literal("NO FEED"), x0, y + ink.line * 1.4, HudInk.RED, 0.85);
            ink.text(Component.literal("NO FEED"), rx0, y + ink.line * 1.4, HudInk.RED, 0.85);
            return;
        }
        List<SeatHudModel.Bank> guns = gunBanks(in);
        int width = (int) ((cardRight - x0) * 0.57 / ink.textScale);
        for (int row = 0; row < Math.min(CARD_ROWS, guns.size()); row++) {
            SeatHudModel.Bank bank = guns.get(row);
            String family = bank.bank().family().name().substring(0, 3);
            String words = family + " " + bank.bank().sector().name() + " " + (bank.hold() == BankHold.NONE
                    ? bank.ready() + "/" + bank.mounts() : bank.hold().name().replace('_', ' '));
            ink.text(Component.literal(ink.font.plainSubstrByWidth(words, width)), x0,
                    y + ink.line * (1.4 + row * 1.25), bank.hold() == BankHold.NONE ? HudInk.TEXT : HudInk.AMBER,
                    0.85);
        }
        if (guns.isEmpty()) {
            ink.text(Component.literal("NONE FITTED"), x0, y + ink.line * 1.4, HudInk.DIM, 0.85);
        } else if (guns.size() > CARD_ROWS) {
            ink.textRight(Component.literal("+" + (guns.size() - CARD_ROWS)), cardRight,
                    y + ink.line * (1.4 + (CARD_ROWS - 1) * 1.25), HudInk.DIM, 0.85);
        }
        int rounds = 0;
        boolean counted = true;
        for (var launcher : in.readiness().get().launchers()) {
            if (launcher.magazine().isEmpty()) {
                counted = false;
            } else {
                rounds += launcher.magazine().get().rounds();
            }
        }
        int tubes = in.readiness().get().launchers().size();
        double right = l.rightMfdX1 - l.w * 0.01;
        ink.textRight(Component.literal(tubes == 0 ? "NONE" : "COUNT " + (counted ? String.format(Locale.ROOT, "%02d",
                rounds) : "--")), right, y + ink.line * 2.2, tubes == 0 ? HudInk.DIM : HudInk.TEXT, 1.0);
        ink.text(Component.literal("TUBES " + tubes + "   LOCKS " + in.lockCount()), rx0, y + ink.line * 3.6,
                HudInk.DIM, 0.85);
    }

    // ------------------------------------------------------------------ the words, after the light

    private static void texts(HudInk ink, Layout l, SeatPanelPainter.Inputs in, long nowMs, boolean noPower,
            boolean steady) {
        // Tabs.
        SeatMode[] modes = SeatMode.values();
        double gap = ink.line * 1.6;
        double total = -gap;
        for (SeatMode mode : modes) {
            total += ink.textWidth(tabLabel(mode)) + gap;
        }
        double x = l.cx - total / 2.0;
        double y = l.h * 0.03;
        for (SeatMode mode : modes) {
            Component label = tabLabel(mode);
            ink.text(label, x, y, mode == in.mode() ? HudInk.TEXT : HudInk.DIM, mode == in.mode() ? 1.0 : 0.75);
            x += ink.textWidth(label) + gap;
        }
        // A warning, centred under the band: the plant failing, else the ship's most pressing alert.
        Optional<String> warning = noPower ? Optional.of("POWER FAILURE  -  HOLOGRAMS UNSTABLE")
                : in.alerts().flatMap(frame -> frame.rows().stream().findFirst())
                        .map(row -> dev.voidcraft.adapter.fabric.client.alert.ShipAlertDrawing.rowText(row).getString()
                                .toUpperCase(Locale.ROOT));
        if (warning.isPresent()) {
            double pulse = steady ? 1.0 : 0.6 + 0.4 * Math.abs(Math.sin(nowMs * 0.006));
            ink.textCentred(Component.literal(warning.get()), l.cx, l.h * 0.205, noPower ? HudInk.RED : HudInk.AMBER,
                    pulse);
        }

        ownShipTexts(ink, l, in);
        targetTexts(ink, l, in);
        centreTexts(ink, l, in, nowMs);
        focusTexts(ink, l, in);
    }

    private static void ownShipTexts(HudInk ink, Layout l, SeatPanelPainter.Inputs in) {
        SeatHudModel.OwnShip own = in.own();
        double x0 = l.ownX0 + l.w * 0.01;
        double x1 = l.ownX1 - l.w * 0.01;
        ink.text(Component.literal("OWN SHIP"), x0, l.panelY0 + ink.line * 0.5, HudInk.TEXT, 1.0);
        own.pips().ifPresentOrElse(p -> ink.textRight(Component.literal("E" + p.engines() + " S" + p.shields() + " W"
                        + p.weapons()), x1, l.panelY0 + ink.line * 0.5, HudInk.DIM, 1.0),
                () -> ink.textRight(Component.literal(in.systems().isPresent() ? "LIVE" : "NO FEED"), x1,
                        l.panelY0 + ink.line * 0.5, in.systems().isPresent() ? HudInk.GREEN : HudInk.RED, 0.9));
        double y = l.schematicY1 + ink.line * 1.1;
        if (own.power().isPresent()) {
            SeatHudModel.Power p = own.power().get();
            ink.text(Component.literal("PWR " + p.servedWatts() + "/" + p.demandWatts() + " W"), x0, y, HudInk.TEXT,
                    0.9);
            ink.text(Component.literal("STORE " + p.storedPermille() / 10 + "%"), x0, y + ink.line, HudInk.DIM, 1.0);
        } else {
            ink.text(Component.literal("POWER  NO FEED"), x0, y, HudInk.RED, 0.8);
        }
        if (own.plant().isPresent()) {
            SeatHudModel.Plant plant = own.plant().get();
            ink.text(Component.literal("CORES " + plant.running() + "/" + plant.cores()), x0, y + ink.line * 2.0,
                    HudInk.DIM, 1.0);
        }
        if (own.hull().isPresent()) {
            SeatHudModel.Hull hull = own.hull().get();
            ink.text(Component.literal("HULL  " + hull.destroyedBlocks() + " LOST  " + hull.damagedBlocks() + " DMG  "
                    + hull.breaches() + " BREACH"), x0, y + ink.line * 3.0,
                    hull.destroyedBlocks() > 0 || hull.breaches() > 0 ? HudInk.AMBER : HudInk.DIM, 1.0);
        }
        y += ink.line * 4.2;
        ink.text(Component.literal("WEAPONS"), x0, y, HudInk.TEXT, 0.9);
        if (in.readiness().isEmpty()) {
            ink.textRight(Component.literal("NO FEED"), x1, y, HudInk.RED, 0.8);
        }
        int row = 0;
        for (SeatHudModel.Bank bank : own.banks()) {
            double by = y + ink.line * 1.2 + row * ink.line * 1.35;
            if (by > l.panelY1 - ink.line * 1.4) {
                break;
            }
            Component name = Component.translatable("voidcraft.tactical.banks.bank",
                    Component.translatable("voidcraft.tactical.banks.family."
                            + bank.bank().family().name().toLowerCase(Locale.ROOT)),
                    Component.translatable("voidcraft.tactical.banks.sector."
                            + bank.bank().sector().name().toLowerCase(Locale.ROOT)));
            boolean ready = bank.hold() == BankHold.NONE && bank.ready() > 0;
            ink.text(Component.literal(name.getString().toUpperCase(Locale.ROOT)), x0 + ink.line * 1.2, by,
                    ready ? HudInk.TEXT : HudInk.AMBER, 0.95);
            String right = bank.hold() == BankHold.NONE ? bank.ready() + "/" + bank.mounts()
                    : bank.hold().name().replace('_', ' ');
            ink.textRight(Component.literal(right), x1, by, ready ? HudInk.GREEN : HudInk.AMBER, 0.95);
            row++;
        }
    }

    private static void targetTexts(HudInk ink, Layout l, SeatPanelPainter.Inputs in) {
        double x0 = l.tgtX0 + l.w * 0.01;
        double x1 = l.tgtX1 - l.w * 0.01;
        boolean feed = in.target().source() == TargetStatus.Source.PICTURE;
        ink.text(Component.literal("TARGET"), x0, l.panelY0 + ink.line * 0.5, HudInk.TEXT, 1.0);
        ink.textRight(Component.literal(feed ? "LIVE" : "NO FEED"), x1, l.panelY0 + ink.line * 0.5,
                feed ? HudInk.GREEN : HudInk.RED, 0.9);
        double boxY0 = l.panelY0 + ink.line * 2.2;
        double boxY1 = boxY0 + (x1 - x0) * 0.46;
        Optional<SeatHudModel.ContactRow> selected = in.contacts().stream().filter(SeatHudModel.ContactRow::selected)
                .findFirst();
        if (selected.isPresent()) {
            ink.text(Component.literal(in.selectedSize().map(band -> "CLASS " + (band.bucket() + 1) + "/"
                    + band.count()).orElse("CLASS --")), x0, boxY0, HudInk.DIM, 0.9);
            ink.textRight(Component.literal("#" + selected.get().token()), x1, boxY0,
                    relationRgb(selected.get().relation()), 1.0);
        } else {
            ink.textCentred(Component.literal("NO TARGET"), (x0 + x1) / 2.0, (boxY0 + boxY1) / 2.0 + ink.line * 2.0,
                    HudInk.DIM, 0.9);
            String hint = ink.font.plainSubstrByWidth("Y DESIGNATES THE CONTACT ON THE RETICLE",
                    (int) ((x1 - x0) / ink.textScale));
            ink.textCentred(Component.literal(hint), (x0 + x1) / 2.0, (boxY0 + boxY1) / 2.0 + ink.line * 3.2,
                    HudInk.DIM, 0.6);
        }
        double y = boxY1 + ink.line * 0.8;
        int lines = 0;
        for (ConsoleText line : in.target().lines()) {
            if (lines++ >= 5) {
                break;
            }
            String text = TacticalConsolePanel.componentOf(line).getString().toUpperCase(Locale.ROOT);
            ink.text(Component.literal(ink.font.plainSubstrByWidth(text, (int) ((x1 - x0) / ink.textScale))), x0, y,
                    HudInk.TEXT, 0.9);
            y += ink.line * 1.1;
        }
        Optional<Readout> lock = selectedLock(selected);
        double lockY = boxY1 + ink.line * 6.6;
        if (lock.isPresent() && lock.get().state() != LockState.RELEASED) {
            boolean locked = lock.get().state() == LockState.LOCKED;
            ink.text(Component.literal(locked ? "LOCKED" : "ACQUIRING " + lock.get().progressPermille() / 10 + "%"), x0,
                    lockY, locked ? HudInk.RED : HudInk.AMBER, 1.0);
        } else {
            ink.text(Component.literal("NO LOCK"), x0, lockY, HudInk.DIM, 0.8);
        }
        if (ScienceClientState.current().isPresent()) {
            ink.textRight(Component.literal("CONTACTS " + in.target().contactsHeld()), x1, lockY, HudInk.DIM, 0.9);
        }
        y = lockY + ink.line * 2.0;
        for (SeatHudModel.ContactRow row : in.contacts()) {
            if (y > l.panelY1 - ink.line * 1.2) {
                break;
            }
            String relation = row.relation().map(r -> r.name()).orElse("UNKNOWN");
            String range = row.rangeMetres().isPresent() ? row.rangeMetres().getAsInt() + " M"
                    : row.rangeBand().map(b -> "BAND " + (b.bucket() + 1) + "/" + b.count()).orElse("--");
            ink.text(Component.literal("#" + row.token() + "  " + relation), x0 + ink.line * 1.4, y,
                    relationRgb(row.relation()), row.selected() ? 1.0 : 0.8);
            ink.textRight(Component.literal(range), x1, y, HudInk.TEXT, 0.8);
            y += ink.line * 1.3;
        }
    }

    private static void centreTexts(HudInk ink, Layout l, SeatPanelPainter.Inputs in, long nowMs) {
        OptionalInt throttle = in.helm().apply(SeatWords.THROTTLE);
        OptionalDouble speeds = SeatWords.speed(in.helm());
        if (throttle.isPresent() && speeds.isPresent()) {
            double speed = speeds.getAsDouble();
            ink.textRight(Component.literal("M/S"), l.speedX - 2, l.tapeY0 - ink.line * 1.3, HudInk.DIM, 1.0);
            Component value = Component.literal(String.format(Locale.ROOT, "%.1f", speed));
            ink.headline(value, l.speedX - ink.headlineWidth(value) - l.w * 0.016, l.cy - ink.line * 0.9, HudInk.TEXT,
                    1.0);
            int first = (int) Math.floor(speed - 15);
            double perUnit = (l.tapeY1 - l.tapeY0) / 30.0;
            for (int v = Math.max(0, first - first % 5); v <= first + 31; v += 5) {
                double y = l.cy + (speed - v) * perUnit;
                if (y < l.tapeY0 || y > l.tapeY1 || Math.abs(y - l.cy) < ink.line * 1.5) {
                    continue;
                }
                ink.textRight(Component.literal(Integer.toString(v)), l.speedX - l.w * 0.016, y - ink.line * 0.4,
                        HudInk.DIM, 0.8);
            }
            ink.text(Component.literal("THR"), l.throttleX + 2, l.tapeY0 - ink.line * 1.3, HudInk.DIM, 1.0);
            ink.headline(Component.literal(throttle.getAsInt() / 10 + "%"), l.throttleX + l.w * 0.016,
                    l.cy - ink.line * 0.9, HudInk.TEXT, 1.0);
            SeatWords.altitudeMetres(in.helm()).ifPresent(alt -> ink.text(Component.literal("ALT " + alt + " M"),
                    l.throttleX + l.w * 0.016, l.cy + ink.line * 1.3, HudInk.DIM, 0.9));
        } else {
            ink.textCentred(Component.literal("HELM  NO FEED"), l.cx, l.tapeY1 + ink.line, HudInk.RED, 0.8);
        }
        long since = nowMs - salvoAt;
        if (shownSalvo.isPresent() && since < SALVO_MS) {
            SalvoResult salvo = shownSalvo.get();
            double fade = 1.0 - since / (double) SALVO_MS;
            String words = salvo.refused().isPresent() ? "REFUSED  " + salvo.refused().get().name().replace('_', ' ')
                    : salvo.total(SalvoCount.HIT) > 0 ? "HIT  " + salvo.total(SalvoCount.HIT) + "/"
                            + salvo.total(SalvoCount.FIRED)
                            : salvo.total(SalvoCount.FIRED) > 0 ? "MISS" : "NOT BEARING";
            ink.textCentred(Component.literal(words), l.cx, l.cy + l.h * 0.075,
                    salvo.total(SalvoCount.HIT) > 0 ? HudInk.AMBER : HudInk.DIM, fade);
        }
    }

    private static void focusTexts(HudInk ink, Layout l, SeatPanelPainter.Inputs in) {
        double x0 = l.leftMfdX0 + l.w * 0.008;
        double y = l.mfdY0 + ink.line * 0.4;
        double rx0 = l.rightMfdX0 + l.w * 0.008;
        if (in.mode() == SeatMode.COMBAT) {
            combatCards(ink, l, in, x0, rx0, y);
            return;
        }
        ink.text(Component.literal(in.mode().name()), x0, y, HudInk.TEXT, 1.0);
        ink.text(Component.literal("DETAIL"), rx0, y, HudInk.TEXT, 1.0);
        List<String> left = new java.util.ArrayList<>();
        List<String> right = new java.util.ArrayList<>();
        switch (in.mode()) {
            case FLIGHT -> {
                OptionalInt mode = in.helm().apply(SeatWords.AUTOPILOT_MODE);
                if (mode.isEmpty()) {
                    left.add("NO FEED");
                } else {
                    OptionalDouble speed = SeatWords.speed(in.helm());
                    left.add(speed.isPresent() ? String.format(Locale.ROOT, "SPD %.1f M/S", speed.getAsDouble())
                            : "SPD NO FEED");
                    in.helm().apply(SeatWords.THROTTLE).ifPresent(t -> left.add("THR " + t / 10 + "%"));
                    SeatWords.altitudeMetres(in.helm()).ifPresent(a -> left.add("ALT " + a + " M"));
                    dev.voidcraft.model.helm.AutopilotMode[] modes = dev.voidcraft.model.helm.AutopilotMode.values();
                    int known = mode.getAsInt();
                    right.add("AUTOPILOT " + (known >= 0 && known < modes.length ? modes[known].name() : "UNKNOWN"));
                    OptionalInt toGo = SeatWords.autopilotDistanceMetres(in.helm());
                    if (toGo.isPresent() && toGo.getAsInt() > 0) {
                        right.add("TO GO " + toGo.getAsInt() + " M");
                    }
                }
            }
            case COMBAT -> {
                if (in.readiness().isEmpty()) {
                    left.add("NO FEED");
                } else {
                    int rounds = 0;
                    boolean counted = true;
                    for (var launcher : in.readiness().get().launchers()) {
                        if (launcher.magazine().isEmpty()) {
                            counted = false;
                        } else {
                            rounds += launcher.magazine().get().rounds();
                        }
                    }
                    left.add("TUBES " + in.readiness().get().launchers().size() + "  ROUNDS "
                            + (counted ? Integer.toString(rounds) : "--"));
                    left.add("PD MOUNTS " + in.readiness().get().pointDefense().size());
                    right.add(in.readiness().get().targetKnown() ? "SOLUTION READY" : "NO SOLUTION");
                    right.add("LOCKS " + in.lockCount());
                }
            }
            case POWER -> {
                if (in.own().pips().isEmpty()) {
                    left.add("NO FEED");
                } else {
                    left.add("ENG");
                    left.add("SHD");
                    left.add("WPN");
                }
                in.systems().ifPresent(systems -> {
                    for (var reactor : systems.reactors()) {
                        if (right.size() >= 3) {
                            break;
                        }
                        right.add(reactor.mode().name() + " " + reactor.utilizedPermille() / 10 + "%  HEAT "
                                + reactor.heatPermille() / 10 + "%");
                    }
                });
                if (in.systems().isEmpty()) {
                    right.add("NO FEED");
                }
            }
            case SENSORS -> {
                if (ScienceClientState.current().isEmpty()) {
                    left.add("NO FEED");
                } else {
                    left.add("CONTACTS " + in.target().contactsHeld());
                    left.add("LOCKS " + in.lockCount());
                }
                right.add(in.interference().map(i -> "EWAR " + i).orElse("NO FEED"));
            }
            case SYSTEMS -> {
                if (in.own().hull().isEmpty()) {
                    left.add("NO FEED");
                } else {
                    SeatHudModel.Hull hull = in.own().hull().get();
                    left.add("LOST " + hull.destroyedBlocks());
                    left.add("DAMAGED " + hull.damagedBlocks());
                    left.add("BREACHES " + hull.breaches());
                }
                in.own().plant().ifPresent(p -> right.add("CORES " + p.running() + "/" + p.cores()));
            }
            default -> throw new IllegalStateException(in.mode().name());
        }
        for (int i = 0; i < left.size(); i++) {
            ink.text(Component.literal(left.get(i)), x0, y + ink.line * (1.4 + i * 1.2), HudInk.TEXT, 0.85);
        }
        for (int i = 0; i < right.size(); i++) {
            ink.text(Component.literal(right.get(i)), rx0, y + ink.line * (1.4 + i * 1.2), HudInk.TEXT, 0.85);
        }
    }
}
