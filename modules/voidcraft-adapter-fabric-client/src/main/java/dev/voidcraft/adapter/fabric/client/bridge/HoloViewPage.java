package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.gamepad.Gamepad;
import dev.voidcraft.client.gamepad.Pad.Action;

import dev.voidcraft.adapter.fabric.client.hud.CameraViewPose;
import dev.voidcraft.adapter.fabric.client.hud.OverlayLineOfSight;
import dev.voidcraft.adapter.fabric.client.sensor.ScienceClientState;
import dev.voidcraft.adapter.fabric.client.shield.ShieldImpactHud;
import dev.voidcraft.adapter.fabric.client.viewscreen.ViewscreenRenderer;
import dev.voidcraft.client.hud.FireControlMount;
import dev.voidcraft.client.hud.OverlayContact;
import dev.voidcraft.client.hud.OverlayFrame;
import dev.voidcraft.client.hud.OverlayKeys;
import dev.voidcraft.client.hud.OverlayMark;
import dev.voidcraft.client.hud.TacticalOverlay;
import dev.voidcraft.client.hud.ViewPose;
import dev.voidcraft.client.tactical.TargetPageModel;
import dev.voidcraft.client.tactical.holo.HoloLayout;
import dev.voidcraft.model.lock.LockState;
import java.util.Locale;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * The View page (ADR-0135 Amendment 3): the view out from the seat, undimmed, with the reticle on the designated
 * contact.
 *
 * <p>What is marked, where, how large and how sure is decided by {@link TacticalOverlay#compute}, exactly as for the
 * classic console's overlay view, the seat HUD and the main viewscreen (Issue #216): the believed position carried
 * forward, the size from the disclosed size band, the lead from the disclosed velocity, a strobe for a bearing with no
 * position, a chevron for what is off the view, a ghost for what is behind the hull. This page only draws those marks
 * differently. The designated contact carries the reticle ({@link HoloReticle}), which flies to it from the contact
 * designated before, and a card on a leader line; every other contact is a small mark by its disclosed relation, so
 * the view is not a wall of boxes. Dragging turns the player's own head and the wheel zooms, as before.
 */
final class HoloViewPage {

    private static final OverlayFrame MARKS = new OverlayFrame();
    private static final OverlayLineOfSight SIGHT = new OverlayLineOfSight();
    /** Where an edge arrow may not stand this frame, in the marks' own coordinates: the corner battlespace, ladder. */
    private static double keepOutLeft;
    private static double keepOutTop;
    private static double ladderRight;
    private static double glassRight;

    private HoloViewPage() {
    }

    static void render(TacticalHoloScreen screen, TacticalHoloFrame f, Minecraft minecraft) {
        HoloPen pen = f.pen;
        int width = f.layout.width();
        int height = f.layout.height();
        // Her own exterior cameras when the viewer's rules give one; the operator's own eyes when they do not.
        HoloExteriorView.Shown outside = HoloExteriorView.prepare(minecraft, f, screen.getMenu()::status);
        if (outside.source() == HoloExteriorView.Source.EYES) {
            // The operator's own eyes glide onto a new target as the mock's view does.
            HoloExteriorView.followWithEyes(minecraft, f, HoloExteriorView.followShare(f));
        }
        boolean exterior = outside.picture().isPresent() && outside.pose().isPresent();
        int[] box = HoloExteriorView.pictureBox(f);
        Optional<ViewPose> view = exterior ? outside.pose() : CameraViewPose.of(minecraft, width, height);
        if (outside.source() != HoloExteriorView.Source.EYES && !exterior) {
            // Asked for and allowed, but the first picture is not taken yet: say so over a dark glass.
            pen.normal();
            pen.rect(0, 0, width, height, 0x02070D, 1.0);
            pen.text(Component.translatable("voidcraft.tactical.holo.view.acquiring"), width / 2.0, height / 2.0,
                    HoloPen.CYAN, HoloPen.CENTRE);
            caption(f, outside.source(), false);
            return;
        }
        if (view.isEmpty()) {
            return;
        }
        ViewPose pose = view.get();
        if (exterior) {
            pen.flush();
            ViewscreenRenderer.drawPicture(pen.graphics, box[0], box[1], box[2], box[3], outside.picture().get());
            SIGHT.from(outside.eye(), f.ship);
        } else {
            SIGHT.from(minecraft.gameRenderer.getMainCamera().getPosition(), f.ship);
        }
        TacticalOverlay.compute(pose, f.contacts, f.config, FireControlMount.roundSpeed(f.readiness),
                ScienceClientState.tick(), f.reportHeldTicks, SIGHT, MARKS);
        int top = HoloLayout.BAR + 4;
        int bottom = f.layout.commands().y() - 4;
        boolean still = f.config.motionReduced();
        pen.additive();
        ladder(f, top + 40, bottom - 40);
        heading(f, pose, top);
        caption(f, outside.source(), exterior);
        // A shield hit's words under the camera's name: the HUD's status line, stepped aside off the reticle.
        ShieldImpactHud.status().ifPresent(hit -> pen.text(TacticalHoloScreen.upper(hit.text()), 44,
                HoloLayout.BAR + 48, hit.rgb(), HoloPen.LEFT));
        // The battlespace in the corner, so the picture all round her is never out of sight.
        int corner = Math.min(132, width / 5);
        HoloLayout.Box mini = new HoloLayout.Box(width - corner - HoloLayout.GAP, bottom - corner + 12, corner,
                corner - 16);
        pen.panel(mini.x(), mini.y(), mini.w(), mini.h(), null, HoloPen.CYAN);
        HoloBattlespace.tank(screen.tank, f, mini.inset(2), true, 0.0);
        // The marks are placed in the picture's own box, which covers the window and may overhang it.
        int offsetX = exterior ? box[0] : 0;
        int offsetY = exterior ? box[1] : 0;
        keepOutLeft = mini.x() - offsetX - 6;
        keepOutTop = mini.y() - offsetY - 6;
        ladderRight = 46 - offsetX;
        glassRight = width - offsetX - 4;
        pen.shift(offsetX, offsetY);
        OverlayMark selected = null;
        OverlayMark previous = null;
        for (int index = 0; index < MARKS.size(); index++) {
            OverlayMark mark = MARKS.mark(index);
            if (mark.emphasis() == OverlayMark.Emphasis.SELECTED) {
                selected = mark;
            }
            if (mark.token().value() == f.motion.previous()) {
                previous = mark;
            }
        }
        if (selected == null && f.shipTarget && !f.foreignTarget) {
            // Following the ship's target: this seat's own mark for the same hull carries the reticle.
            for (int index = 0; index < MARKS.size(); index++) {
                OverlayMark mark = MARKS.mark(index);
                if (mark.token().equals(f.designated.token()) && mark.kind() == OverlayMark.Kind.BRACKET) {
                    selected = mark;
                }
            }
        }
        for (int index = 0; index < MARKS.size(); index++) {
            OverlayMark mark = MARKS.mark(index);
            if (mark != selected) {
                mark(f, mark, still);
            }
        }
        if (selected != null) {
            selected(f, selected, previous, top - offsetY, bottom - offsetY, still, exterior ? box[2] : width,
                    mini.x() - offsetX, mini.y() - offsetY);
        }
        double shatter = f.motion.shatter(f.nowMs);
        if (shatter >= 0 && !still) {
            for (int index = 0; index < MARKS.size(); index++) {
                OverlayMark mark = MARKS.mark(index);
                if (mark.token().value() == f.motion.lost() && mark.kind() == OverlayMark.Kind.BRACKET) {
                    HoloReticle.shards(pen, mark.x(), mark.y(), Math.max(12, mark.halfSize()), shatter);
                }
            }
        }
        pen.shift(-offsetX, -offsetY);
        // Interference speckles the whole view: the suite says the picture is degraded, not where from.
        if (MARKS.speckles() > 0) {
            pen.additive();
            for (int i = 0; i < MARKS.speckles() * 2; i++) {
                double x = TacticalOverlay.speckle(MARKS.noiseSeed(), i, 0, width);
                double y = top + TacticalOverlay.speckle(MARKS.noiseSeed(), i, 1, Math.max(1, bottom - top));
                pen.rect(x, y, x + 1.2, y + 0.8, HoloPen.INK, 0.3);
            }
        }
        pen.caption(Gamepad.prompt(switch (HoloExteriorView.showing()) {
            case EYES -> "voidcraft.tactical.holo.view.hint";
            case CHASE -> "voidcraft.tactical.holo.view.hint.chase";
            default -> "voidcraft.tactical.holo.view.hint.camera";
        }, Action.ZOOM_OUT, Action.ZOOM_IN, Action.TACTICAL_WHEEL),
                width / 2.0, bottom - 10, HoloPen.DIM, HoloPen.CENTRE);
        if (hasGhost()) {
            pen.caption(Component.translatable(OverlayKeys.THROUGH_HULL), width / 2.0, bottom - 21, HoloPen.DIM,
                    HoloPen.CENTRE);
        }
    }

    /** Which camera the glass is looking through, top left under the bar: never left for the operator to guess. */
    private static void caption(TacticalHoloFrame f, HoloExteriorView.Source source, boolean exterior) {
        HoloPen pen = f.pen;
        HoloExteriorView.Source showing = exterior ? source : HoloExteriorView.Source.EYES;
        Component name = Component.translatable(showing.nameKey());
        int width = pen.width(name) + 22;
        double x = 44;
        double y = HoloLayout.BAR + 30;
        pen.normal();
        pen.rect(x, y, x + width, y + 13, HoloPen.GLASS, 0.7);
        pen.additive();
        boolean live = showing != HoloExteriorView.Source.EYES;
        double blink = f.config.flashReduced() ? 1.0 : 0.6 + 0.4 * Math.sin(f.nowMs / 300.0);
        pen.rect(x + 4, y + 4, x + 9, y + 9, live ? HoloPen.RED : HoloPen.DIM, live ? blink : 0.8);
        pen.text(name, x + 14, y + 3, live ? HoloPen.INK : HoloPen.DIM, HoloPen.LEFT);
        if (live && showing != HoloExteriorView.Source.CHASE) {
            pen.caption(Component.translatable("voidcraft.tactical.holo.view.gimbal",
                    (int) Math.round(HoloExteriorView.offAxis()),
                    (int) dev.voidcraft.client.viewscreen.ViewscreenPose.TRACK_GIMBAL_DEGREES), x + width + 6, y + 3,
                    HoloPen.DIM, HoloPen.LEFT);
        }
        if (live && HoloExteriorView.tracking() && f.designated != null) {
            pen.caption(Component.translatable("voidcraft.tactical.holo.view.tracking"), x + width + 6, y + 4,
                    HoloPen.VIOLET, HoloPen.LEFT);
        }
        if (!exterior && HoloExteriorView.wanted() != HoloExteriorView.Source.EYES) {
            pen.caption(Component.translatable(HoloExteriorView.blocked() ? "voidcraft.tactical.holo.view.blocked"
                    : "voidcraft.tactical.holo.view.no_camera", Component.translatable(
                            HoloExteriorView.wanted().nameKey())), x + width + 6, y + 3, HoloPen.AMBER, HoloPen.LEFT);
        }
    }

    private static boolean hasGhost() {
        for (int index = 0; index < MARKS.size(); index++) {
            if (MARKS.mark(index).occluded()) {
                return true;
            }
        }
        return false;
    }

    /** A contact that is not the designated one: a small mark by its relation, a strobe, or an edge arrow. */
    private static void mark(TacticalHoloFrame f, OverlayMark mark, boolean still) {
        HoloPen pen = f.pen;
        int rgb = mark.argb() & 0xFFFFFF;
        double strength = mark.drawnOpacity();
        pen.additive();
        switch (mark.kind()) {
            case BRACKET -> {
                int shape = TacticalHoloFrame.relationShape(mark.relationOrNull());
                HoloSolids.glyph(pen, mark.x(), mark.y(), 5.5, shape, rgb, strength);
                if (mark.fuzzy() || mark.dashed()) {
                    // A shaky or failing fix: the box the seat believes it is in, as a broken ring.
                    double radius = Math.max(9, mark.halfSize());
                    for (int i = 0; i < 12; i++) {
                        double from = i * Math.PI / 6;
                        pen.arc(mark.x(), mark.y(), radius, from, from + 0.26, rgb, 0.6 * strength, 0.6);
                    }
                }
                lockArc(f, mark, 9);
                pip(f, mark, rgb, strength);
            }
            case STROBE -> {
                if (mark.fromEdgeVisible()) {
                    pen.dashed(mark.fromX1(), mark.fromY1(), mark.fromX2(), mark.fromY2(), rgb, 0.7 * strength, 2, 0);
                }
                if (mark.toEdgeVisible()) {
                    pen.dashed(mark.toX1(), mark.toY1(), mark.toX2(), mark.toY2(), rgb, 0.7 * strength, 2, 0);
                }
            }
            case CHEVRON -> arrow(f, mark, rgb, strength, false);
            default -> throw new IllegalStateException("unhandled mark kind " + mark.kind());
        }
        if (mark.worded() && mark.kind() != OverlayMark.Kind.STROBE) {
            double alphaBefore = pen.alpha;
            pen.alpha *= strength;
            Component tag = Component.empty().append(Component.translatable("voidcraft.tactical.holo.token",
                    mark.token().value())).append(" ").append(rangeOf(mark));
            if (mark.kind() == OverlayMark.Kind.CHEVRON) {
                // Inward of its arrow by its own half width and height, so the words never run under the arrow.
                double half = pen.width(tag) / 2.0 + 2;
                double lineHeight = pen.labelHeight();
                double ax = arrowX(mark) - Math.cos(mark.chevronAngle()) * (half + 12);
                double labelY = arrowY(mark) - Math.sin(mark.chevronAngle()) * (lineHeight / 2.0 + 12)
                        - lineHeight / 2.0;
                // Kept whole on the glass: never under the ladder, the corner battlespace or the window's edge.
                double right = labelY + lineHeight > keepOutTop ? keepOutLeft : glassRight;
                ax = Math.max(ladderRight + half, Math.min(right - half, ax));
                pen.text(tag, ax, labelY, rgb, HoloPen.CENTRE);
            } else {
                pen.text(tag, mark.x() + 9, mark.y() - 4, rgb, HoloPen.LEFT);
            }
            pen.alpha = alphaBefore;
        }
    }

    private static Component rangeOf(OverlayMark mark) {
        return switch (mark.range()) {
            case METRES -> TacticalHoloFrame.range(mark.rangeMetres());
            case BAND -> Component.translatable("voidcraft.overlay.tag.range.band", mark.rangeBucket() + 1,
                    mark.rangeBucketCount());
            default -> Component.empty();
        };
    }

    /** The edge arrow for a contact off the view: solid for a place, hollow for a bearing, ringed when behind. */
    private static void arrow(TacticalHoloFrame f, OverlayMark mark, int rgb, double strength, boolean target) {
        HoloPen pen = f.pen;
        double ux = Math.cos(mark.chevronAngle());
        double uy = Math.sin(mark.chevronAngle());
        double size = target ? 8 : 5.5;
        double x = arrowX(mark);
        double y = arrowY(mark);
        pen.line(x + ux * size, y + uy * size, x - ux * size * 0.5 - uy * size * 0.8,
                y - uy * size * 0.5 + ux * size * 0.8, rgb, strength, 1.2);
        pen.line(x + ux * size, y + uy * size, x - ux * size * 0.5 + uy * size * 0.8,
                y - uy * size * 0.5 - ux * size * 0.8, rgb, strength, 1.2);
        if (mark.chevronPositional()) {
            pen.line(x - ux * size * 0.5 - uy * size * 0.8, y - uy * size * 0.5 + ux * size * 0.8,
                    x - ux * size * 0.5 + uy * size * 0.8, y - uy * size * 0.5 - ux * size * 0.8, rgb, strength, 1.2);
        }
        if (mark.chevronBehind()) {
            pen.ring(x, y, size * 1.6, rgb, 0.5 * strength, 0.6);
        }
    }

    /** An edge arrow's place, moved off the range ladder and out of the corner battlespace. */
    private static double arrowX(OverlayMark mark) {
        double x = Math.max(ladderRight + 14, mark.x());
        return x > keepOutLeft && mark.y() > keepOutTop ? keepOutLeft - 12 : x;
    }

    private static double arrowY(OverlayMark mark) {
        return mark.y();
    }

    private static void lockArc(TacticalHoloFrame f, OverlayMark mark, double radius) {
        LockState lock = mark.lockOrNull();
        if (lock == null || lock == LockState.UNLOCKED || lock == LockState.RELEASED) {
            return;
        }
        int rgb = lock == LockState.LOCKED ? HoloPen.VIOLET : lock == LockState.ACQUIRING ? HoloPen.CYAN
                : HoloPen.AMBER;
        double share = lock == LockState.ACQUIRING ? mark.lockProgressPermille() / 1000.0 : 1.0;
        f.pen.arc(mark.x(), mark.y(), radius, -Math.PI / 2, -Math.PI / 2 + 2 * Math.PI * share, rgb,
                mark.drawnOpacity(), 0.8);
    }

    private static void pip(TacticalHoloFrame f, OverlayMark mark, int rgb, double strength) {
        if (!mark.pip()) {
            return;
        }
        HoloPen pen = f.pen;
        pen.line(mark.x(), mark.y(), mark.pipX(), mark.pipY(), HoloPen.AMBER, 0.5 * strength, 0.6);
        double r = 4.5;
        pen.line(mark.pipX(), mark.pipY() - r, mark.pipX() + r, mark.pipY(), HoloPen.AMBER, strength, 1.0);
        pen.line(mark.pipX() + r, mark.pipY(), mark.pipX(), mark.pipY() + r, HoloPen.AMBER, strength, 1.0);
        pen.line(mark.pipX(), mark.pipY() + r, mark.pipX() - r, mark.pipY(), HoloPen.AMBER, strength, 1.0);
        pen.line(mark.pipX() - r, mark.pipY(), mark.pipX(), mark.pipY() - r, HoloPen.AMBER, strength, 1.0);
    }

    /** The designated contact: the reticle, or its edge arrow when it is off the view, and its card on a leader. */
    private static void selected(TacticalHoloFrame f, OverlayMark mark, OverlayMark previous, int top, int bottom,
            boolean still, int width, double avoidLeft, double avoidTop) {
        HoloPen pen = f.pen;
        double x = mark.x();
        double y = mark.y();
        double radius = 10;
        pen.additive();
        if (mark.kind() == OverlayMark.Kind.BRACKET) {
            // Hugging the hull as the mock's does: from the size band's believed half-size, not its upper edge.
            radius = Math.max(12, Math.min(64, mark.halfSize() * 0.45));
            double fly = still ? 1.0 : f.motion.fly(f.nowMs);
            if (fly < 1.0) {
                double fromX = previous != null ? previous.x() : width / 2.0;
                double fromY = previous != null ? previous.y() : (top + bottom) / 2.0;
                pen.line(fromX, fromY, x, y, HoloPen.CYAN, 0.5 * (1 - fly), 0.6);
                x = fromX + (x - fromX) * fly;
                y = fromY + (y - fromY) * fly;
            }
            if (mark.occluded()) {
                // Seen through her own hull: where the contact is believed to be, not a contact in plain sight.
                double alphaBefore = pen.alpha;
                pen.alpha *= 0.4;
                HoloReticle.draw(pen, x, y, radius, f.lock, f.lockProgress, f.motion, f.nowMs, true, f.config);
                pen.alpha = alphaBefore;
                return;
            }
            HoloReticle.draw(pen, x, y, radius, f.lock, f.lockProgress, f.motion, f.nowMs, false, f.config);
            // Under the reticle, but never down into the hint line at the foot of the view.
            pen.text(f.lockWord(), x, Math.min(y + radius * 1.45 + 6, bottom - 34), f.lockRgb(), HoloPen.CENTRE);
            pip(f, mark, HoloPen.AMBER, 1.0);
        } else if (mark.kind() == OverlayMark.Kind.CHEVRON) {
            arrow(f, mark, f.lockRgb() == HoloPen.DIM ? HoloPen.CYAN : f.lockRgb(), 1.0, true);
        } else {
            mark(f, mark, still);
            return;
        }
        // The card: who it is, how far, how fast it closes, the lock, and its shield and hull bands.
        double shown = still ? 1.0 : Math.max(0.0, Math.min(1.0, (f.motion.sinceDesignated(f.nowMs) - 250) / 300.0));
        if (shown <= 0.0 || f.designated == null) {
            return;
        }
        int cardWidth = 118;
        int cardHeight = 62;
        double cardX = x + radius * 2.0 + 26;
        if (cardX + cardWidth > width - 8) {
            cardX = x - radius * 2.0 - 26 - cardWidth;
        }
        cardX = Math.max(8, Math.min(width - 8 - cardWidth, cardX));
        double cardY = Math.max(top + 14, Math.min(bottom - cardHeight - 30, y - radius * 1.4 - cardHeight));
        // Never under the corner's battlespace: a card that would reach it goes to the other side of the reticle.
        if (cardX + cardWidth > avoidLeft && cardY + cardHeight > avoidTop) {
            cardX = Math.max(8, x - radius * 2.0 - 26 - cardWidth);
            if (cardX + cardWidth > avoidLeft) {
                cardY = Math.max(top + 14, avoidTop - cardHeight - 6);
            }
        }
        double anchorX = cardX < x ? cardX + cardWidth : cardX;
        double angle = Math.atan2(cardY + cardHeight - y, anchorX - x);
        pen.additive();
        pen.line(x + Math.cos(angle) * radius * 1.7, y + Math.sin(angle) * radius * 1.7,
                x + (anchorX - x) * shown, y + (cardY + cardHeight - y) * shown, HoloPen.VIOLET, 0.8, 0.7);
        double before = pen.alpha;
        pen.alpha *= shown;
        pen.panel(cardX, cardY, cardWidth, cardHeight, null, HoloPen.VIOLET);
        OverlayContact contact = f.designated;
        int rgb = f.relationRgb(contact.relation().orElse(null));
        int textX = (int) cardX + 7;
        int textY = (int) cardY + 5;
        pen.text(f.designatedLabel(), textX, textY, rgb, HoloPen.LEFT);
        TargetPageModel.Readings readings = f.target.readings();
        pen.fitted(Component.empty().append(f.words(readings.range())).append("  ")
                .append(f.words(readings.closing())), textX, textY + 11, cardWidth - 14, HoloPen.TEXT, HoloPen.LEFT);
        pen.text(f.lockWord(), textX, textY + 22, f.lockRgb(), HoloPen.LEFT);
        TargetPageModel.Shield shield = readings.shield();
        pen.caption(Component.translatable("voidcraft.tactical.holo.view.shield"), textX, textY + 34, HoloPen.DIM,
                HoloPen.LEFT);
        pen.bar(textX + 28, textY + 35, cardWidth - 42, 4, shield.bandCount() > 0 && shield.bandIndex().isPresent()
                ? (shield.bandIndex().getAsInt() + 1) / (double) shield.bandCount() : 0, HoloPen.CYAN, 12);
        TargetPageModel.Band hull = readings.hull();
        double hullShare = hull.count() > 0 ? hull.lit() / (double) hull.count() : 0;
        pen.caption(Component.translatable("voidcraft.tactical.holo.view.hull"), textX, textY + 44, HoloPen.DIM,
                HoloPen.LEFT);
        pen.bar(textX + 28, textY + 45, cardWidth - 42, 4, hullShare, hullShare > 0.5 ? HoloPen.GREEN
                : hullShare > 0.25 ? HoloPen.AMBER : HoloPen.RED, 12);
        pen.alpha = before;
    }

    /** The range ladder down the left: 50 m to 10 km on a logarithmic scale, a tick for every believed range. */
    private static void ladder(TacticalHoloFrame f, int top, int bottom) {
        HoloPen pen = f.pen;
        double x = 26;
        pen.line(x, top, x, bottom, HoloPen.CYAN, 0.5, 0.6);
        for (int metres : new int[] {100, 300, 1_000, 3_000, 10_000}) {
            double y = ladderY(metres, top, bottom);
            pen.line(x, y, x + 5, y, HoloPen.CYAN, 0.7, 0.6);
            String ladder = metres >= 1_000 ? OverlayKeys.LADDER_KILOMETRES : OverlayKeys.LADDER_METRES;
            pen.caption(Component.translatable(ladder, metres >= 1_000 ? metres / 1_000 : metres), x - 3, y - 4,
                    HoloPen.DIM, HoloPen.RIGHT);
        }
        for (int index = 0; index < MARKS.size(); index++) {
            OverlayMark mark = MARKS.mark(index);
            if (mark.range() != OverlayMark.Range.METRES) {
                continue;
            }
            boolean target = mark.emphasis() == OverlayMark.Emphasis.SELECTED;
            double y = ladderY(mark.rangeMetres(), top, bottom);
            pen.line(x + 5, y, x + (target ? 16 : 10), y, target ? HoloPen.VIOLET : mark.argb() & 0xFFFFFF,
                    mark.drawnOpacity(), target ? 1.4 : 0.8);
        }
    }

    private static double ladderY(double metres, int top, int bottom) {
        double clamped = Math.max(50.0, Math.min(10_000.0, metres));
        return bottom - (bottom - top) * Math.log10(clamped / 50.0) / Math.log10(200.0);
    }

    /** The heading tape across the top: the way the view looks, in compass degrees. */
    private static void heading(TacticalHoloFrame f, ViewPose pose, int top) {
        HoloPen pen = f.pen;
        double centre = f.layout.width() / 2.0;
        double heading = (Math.toDegrees(Math.atan2(pose.forwardX(), -pose.forwardZ())) % 360 + 360) % 360;
        for (int offset = -40; offset <= 40; offset += 5) {
            int value = (int) (Math.round((heading + offset) / 5.0) * 5);
            double x = centre + (value - heading) * 4.5;
            if (Math.abs(x - centre) > 165) {
                continue;
            }
            pen.line(x, top + 4, x, top + (value % 15 == 0 ? 10 : 7), HoloPen.CYAN, 0.6, 0.6);
            if (value % 15 == 0) {
                pen.caption(Component.translatable("voidcraft.tactical.holo.bearing",
                        String.format(Locale.ROOT, "%03d", ((value % 360) + 360) % 360)), x, top + 13, HoloPen.DIM,
                        HoloPen.CENTRE);
            }
        }
        pen.line(centre - 3, top, centre, top + 4, HoloPen.AMBER, 1.0, 0.9);
        pen.line(centre + 3, top, centre, top + 4, HoloPen.AMBER, 1.0, 0.9);
    }

    /** @return how many marks the last frame drew, for the live harness */
    static int marks() {
        return MARKS.size();
    }
}
