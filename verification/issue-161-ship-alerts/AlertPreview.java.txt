package dev.voidcraft.adapter.fabric.client.alert;

import dev.voidcraft.adapter.fabric.alert.ShipAlertPacket;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsolePanel;
import dev.voidcraft.adapter.fabric.client.bridge.TacticalConsoleSurface;
import dev.voidcraft.client.alert.ShipAlertBoard;
import dev.voidcraft.client.alert.ShipAlertPresentation;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleSpacing;
import dev.voidcraft.client.lock.LockCueSink;
import dev.voidcraft.client.lock.LockTracker;
import dev.voidcraft.client.tactical.TacticalConsolePresentation;
import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlert;
import dev.voidcraft.model.alert.ShipAlertBook;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.replication.alert.ShipAlertProjector;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * TEMPORARY, NEVER COMMITTED AS SOURCE. Issue #161 "Manual" verification: draws the combat HUD and
 * the console alert strip on the TITLE SCREEN, one state at a time.
 *
 * <p>The inputs are synthetic but go through every real stage after the point where a real game
 * would have raised them: a real server-side {@link ShipAlertBook} is raised and handed conditions
 * (aggregation, clamping, expiry), its live alerts become a {@link ShipAlertView}, the real
 * {@link ShipAlertProjector} routes and redacts them for the right observer (HUD: unseated; Tactical:
 * seated with {@code StationPermissions.standard()}'s Tactical domains; Engineering: likewise), the
 * projection is stamped with a transport version, encoded and decoded by the real
 * {@link ShipAlertPacket} codec, accepted by a real client {@link ShipAlertBoard}, turned into a
 * frame by the real {@link ShipAlertPresentation}, and drawn by the real {@link ShipAlertDrawing}
 * with the arguments {@code ShipAlertHud} and {@code ConsoleAlertStrip} pass. What is NOT real: the
 * occurrences are raised by this class rather than by ShipAlertFeed/ShipAlertConditions reacting to
 * a live fight; the client tick is frozen per state; the Engineering and Captain panels above their
 * strips are placeholder rectangles of the real screens' sizes (the Tactical panel is the real
 * TacticalConsolePanel with no Science report and no buttons); and the HUD/strip placement arithmetic is copied
 * from ShipAlertHud/ConsoleAlertStrip because both read the player's ship, and there is no player on
 * the title screen.
 *
 * <p>The state is read from {@code /tmp/shipalertpreview.state}; {@code capture.sh} writes it, waits
 * for the {@code drew} log line, and grabs the screen.
 */
public final class AlertPreview {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/shipalertpreview");
    private static final Path STATE_FILE = Path.of("/tmp/shipalertpreview.state");
    static final List<String> STATES = List.of("hud-single", "hud-mixed", "hud-saturating", "tactical-strip",
            "engineering-strip", "captain-strip", "colour-safe", "no-text-alternatives", "motion-flash");

    private static final long SHIP_ID = 42L;
    /** The server tick the book is read and projected at. */
    private static final long SERVER_NOW = 5_000L;
    /** The client tick a projection arrives on; 1800 % PULSE_TICKS == 0. */
    private static final long ARRIVED = 1_800L;
    /** The client tick static shots are drawn on: settled rows, header at the pulse's peak. */
    private static final long SETTLED = ARRIVED + 18L;
    /** motion-flash: arrives so that two ticks later the rows are mid-slide and the pulse at its trough. */
    private static final long MF_ARRIVED = 1_807L;
    private static final long MF_DRAWN = MF_ARRIVED + 2L;

    private static final AccessibilityConfig DEFAULTS = AccessibilityConfig.defaults();
    private static final AccessibilityConfig COLOUR_SAFE = new AccessibilityConfig(false, false, false, 1.0, true, true);
    private static final AccessibilityConfig NO_TEXT = new AccessibilityConfig(false, false, false, 1.0, false, false);
    private static final AccessibilityConfig REDUCED = new AccessibilityConfig(true, true, false, 1.0, false, true);

    private static final int MARGIN = 6;
    private static final int ENGINEERING_WIDTH = 216;
    /** EngineeringConsoleScreen: ALLOCATION_ROWS_Y + regions * ALLOCATION_ROW_HEIGHT + PANEL_PADDING. */
    private static final int ENGINEERING_HEIGHT =
            196 + ConsoleSpacing.ROW_HEIGHT + ShieldRegion.values().length * 22 + ConsoleSpacing.PANEL_PADDING;
    /** CaptainConsoleScreen's imageWidth and imageHeight. */
    private static final int CAPTAIN_WIDTH = 216;
    private static final int CAPTAIN_HEIGHT = 90;
    private static final BlockCell SHIPYARD_CELL = new BlockCell(-28669955, 128, 12290044);

    private static String current = "";
    private static long lastRead;
    private static int framesInState;
    private static Scene scene;
    private static final Set<String> LOGGED = new HashSet<>();
    private static boolean audited;

    private AlertPreview() {
    }

    public static void register() {
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen instanceof TitleScreen) {
                ScreenEvents.afterRender(screen).register((s, graphics, mx, my, delta) ->
                        draw(client, graphics, s.width, s.height));
            }
        });
    }

    /** One surface fed by one observer's projection. */
    private record Feed(String label, ShipAlertBoard board, ShipAlertPresentation presentation,
            AccessibilityConfig config, int cap, long drawTick, List<String> log) {
    }

    private enum Layout { HUD, TACTICAL, ENGINEERING, CAPTAIN, SIDE_BY_SIDE }

    private record Scene(String name, String inputs, Layout layout, List<Feed> feeds) {
    }

    // ------------------------------------------------------------------------------------ draw

    private static void draw(Minecraft client, GuiGraphics graphics, int screenWidth, int screenHeight) {
        if (!audited) {
            audited = true;
            audit(client.font);
        }
        String wanted = wantedState();
        if (!wanted.equals(current)) {
            current = wanted;
            scene = sceneOf(wanted);
            framesInState = 0;
        }
        graphics.flush();
        graphics.pose().pushPose();
        graphics.pose().translate(0f, 0f, 500f);
        graphics.fill(0, 0, screenWidth, screenHeight, 0xFF1A2026);
        List<String> drawn = new ArrayList<>();
        switch (scene.layout()) {
            case HUD -> drawn.add(drawHud(client.font, graphics, scene.feeds().get(0), screenWidth - hudWidth(graphics)
                    - MARGIN, MARGIN, hudWidth(graphics), true));
            case SIDE_BY_SIDE -> {
                int width = hudWidth(graphics);
                int right = screenWidth - width - MARGIN;
                int left = right - width - 12;
                graphics.drawString(client.font, "default settings", left, MARGIN, 0xFFB8C0C8, true);
                graphics.drawString(client.font, "reduced motion + reduced flash", right, MARGIN, 0xFFB8C0C8, true);
                drawn.add(drawHud(client.font, graphics, scene.feeds().get(0), left, MARGIN + 12, width, false));
                drawn.add(drawHud(client.font, graphics, scene.feeds().get(1), right, MARGIN + 12, width, false));
            }
            case TACTICAL -> drawn.add(drawTactical(client, graphics, screenWidth, screenHeight, scene.feeds().get(0)));
            case ENGINEERING -> drawn.add(drawPlaceholder(client.font, graphics, screenWidth, screenHeight,
                    scene.feeds().get(0), "Engineering console", ENGINEERING_WIDTH, ENGINEERING_HEIGHT, 0xFFFF8C28));
            case CAPTAIN -> drawn.add(drawPlaceholder(client.font, graphics, screenWidth, screenHeight,
                    scene.feeds().get(0), "Captain console", CAPTAIN_WIDTH, CAPTAIN_HEIGHT, 0xFF8AA0C0));
        }
        graphics.flush();
        graphics.pose().popPose();
        framesInState++;
        if (framesInState >= 5 && LOGGED.add(scene.name() + "@" + screenWidth + "x" + screenHeight)) {
            LOGGER.info("SHIPALERTPREVIEW state {} gui {}x{} scale {}", scene.name(), screenWidth, screenHeight,
                    client.getWindow().getGuiScale());
            LOGGER.info("SHIPALERTPREVIEW   inputs: {}", scene.inputs());
            for (Feed feed : scene.feeds()) {
                for (String line : feed.log()) {
                    LOGGER.info("SHIPALERTPREVIEW   [{}] {}", feed.label(), line);
                }
            }
            for (String line : drawn) {
                for (String each : line.split("\n")) {
                    LOGGER.info("SHIPALERTPREVIEW   {}", each);
                }
            }
            LOGGER.info("SHIPALERTPREVIEW drew {}", scene.name());
        }
    }

    private static int hudWidth(GuiGraphics graphics) {
        // ShipAlertHud.render: Math.min(WIDTH, graphics.guiWidth() - 2 * MARGIN)
        return Math.min(ShipAlertHud.WIDTH, graphics.guiWidth() - 2 * MARGIN);
    }

    /** ShipAlertHud.render's body after it has found the ship the player is aboard. */
    private static String drawHud(Font font, GuiGraphics graphics, Feed feed, int x, int y, int width,
            boolean caption) {
        Optional<ShipAlertBoard.Display> display = feed.board().display(SHIP_ID, feed.drawTick(), ShipAlertBoard.HUD_DISPLAY_CAP);
        if (display.isEmpty() || display.get().quiet()) {
            return "[" + feed.label() + "] HUD draws nothing (quiet)";
        }
        ShipAlertPresentation.Frame frame = feed.presentation().frame(display.get(), feed.config(), feed.drawTick());
        int height = ShipAlertDrawing.draw(graphics, font, frame, x, y, width, true);
        if (caption) {
            graphics.drawString(font, "synthetic inputs, real pipeline", x, y + height + 4, 0xFF6A7480, false);
            graphics.drawString(font, "(title screen, not in-world)", x, y + height + 14, 0xFF6A7480, false);
        }
        return describe(font, feed, display.get(), frame, x, y, width, height);
    }

    /** The real Tactical panel (no Science report, no buttons), then ConsoleAlertStrip's placement. */
    private static String drawTactical(Minecraft client, GuiGraphics graphics, int screenWidth, int screenHeight,
            Feed feed) {
        int width = TacticalConsolePanel.WIDTH;
        int height = TacticalConsolePanel.HEIGHT;
        // AbstractContainerScreen.init
        int left = (screenWidth - width) / 2;
        int top = (screenHeight - height) / 2;
        LockTracker locks = new LockTracker(LockCueSink.NONE);
        ShipAlertBoard.Display display = feed.board().display(SHIP_ID, feed.drawTick(), ShipAlertBoard.CONSOLE_DISPLAY_CAP)
                .orElseThrow();
        TacticalConsolePanel.render(new TacticalConsoleSurface(graphics, client.font), left, top,
                Component.translatable("screen.voidcraft.tactical_console.title"), true,
                display.shipLevel().ordinal(),
                TacticalConsolePresentation.viewOf(Optional.empty(), List.of(), Optional.empty(), Optional.empty()),
                locks, feed.drawTick(), feed.config());
        return strip(client.font, graphics, feed, left, top, width, height);
    }

    /** A placeholder rectangle of a console's real size (its panel is not drawn), then the real strip. */
    private static String drawPlaceholder(Font font, GuiGraphics graphics, int screenWidth, int screenHeight,
            Feed feed, String name, int width, int height, int border) {
        int left = (screenWidth - width) / 2;
        int top = (screenHeight - height) / 2;
        graphics.fill(left, top, left + width, top + height, border);
        graphics.fill(left + 1, top + 1, left + width - 1, top + height - 1, 0xFF0C0F13);
        graphics.drawString(font, name, left + 10, top + 10, 0xFFFFD080, false);
        graphics.drawString(font, "PLACEHOLDER: panel not drawn,", left + 10, top + 30, 0xFF8A94A0, false);
        graphics.drawString(font, "only its real size " + width + "x" + height, left + 10, top + 42, 0xFF8A94A0,
                false);
        return strip(font, graphics, feed, left, top, width, height);
    }

    /** ConsoleAlertStrip.draw's body after it has found the ship the player is aboard. */
    private static String strip(Font font, GuiGraphics graphics, Feed feed, int left, int top, int width, int height) {
        ShipAlertBoard.Display display = feed.board().display(SHIP_ID, feed.drawTick(), ShipAlertBoard.CONSOLE_DISPLAY_CAP)
                .orElseThrow();
        ShipAlertPresentation.Frame frame = feed.presentation().frame(display, feed.config(), feed.drawTick());
        int lines = 1 + frame.rows().size() + (frame.hidden() > 0 ? 1 : 0);
        int stripHeight = lines * ShipAlertDrawing.ROW_HEIGHT + 4;
        int below = top + height + 2;
        boolean fitsBelow = below + stripHeight <= graphics.guiHeight();
        int y = fitsBelow ? below : Math.max(0, top - stripHeight - 2);
        int drawn = ShipAlertDrawing.draw(graphics, font, frame, left, y, width, true);
        int overlap = Math.max(0, Math.min(y + drawn, top + height) - Math.max(y, top));
        String placement = String.format("panel %dx%d at (%d,%d); strip %s at y=%d h=%d; overlaps panel by %d px",
                width, height, left, top, fitsBelow ? "BELOW" : "ABOVE (no room below)", y, drawn, overlap);
        return placement + "\n" + describe(font, feed, display, frame, left, y, width, drawn);
    }

    /** What was drawn, and the client font's width of every string against the room it had. */
    private static String describe(Font font, Feed feed, ShipAlertBoard.Display display,
            ShipAlertPresentation.Frame frame, int x, int y, int width, int height) {
        StringBuilder out = new StringBuilder();
        int textWidth = width - 6;
        out.append(String.format("[%s] box x=%d y=%d w=%d h=%d text room %d px; scope %s, ship level %s, %d rows,"
                        + " hidden %d; header intensity %.2f", feed.label(), x, y, width, height, textWidth,
                display.scope(), display.shipLevel(), frame.rows().size(), frame.hidden(), frame.headerIntensity()));
        Component header = Component.translatable("voidcraft.ship_alert.header",
                Component.translatable(frame.shipLevelKey()));
        out.append("\n").append(fit("header", font, header, textWidth));
        for (ShipAlertPresentation.Row row : frame.rows()) {
            out.append("\n").append(fit(String.format("row argb=%08X slide=%dpx", row.colorArgb(), row.slidePixels()),
                    font, ShipAlertDrawing.rowText(row), textWidth - row.slidePixels()));
        }
        if (frame.hidden() > 0) {
            out.append("\n").append(fit("more", font, Component.translatable("voidcraft.ship_alert.more", frame.hidden()),
                    textWidth));
        }
        return out.toString();
    }

    private static String fit(String what, Font font, Component text, int room) {
        int w = font.width(text);
        return String.format("  %s: \"%s\" %d px of %d -> %s", what, ascii(text.getString()), w, room,
                w <= room ? "fits" : "ELLIPSIZED");
    }

    /** The client log is not written as UTF-8 here; widths are always measured on the real string. */
    private static String ascii(String text) {
        return text.replace('\u00D7', 'x').replace('\u2014', '-').replace('\u2026', '~');
    }

    // ------------------------------------------------------------------------------- font audit

    /**
     * The widest row every kind can produce — severity tag on, count at its 9 999 ceiling, the
     * longest subject the kind can name — against every surface that can receive it with a subject.
     */
    private static void audit(Font font) {
        record Surface(String name, int width, Set<CommandDomain> domains) {
        }
        StationPermissions permissions = StationPermissions.standard();
        List<Surface> surfaces = List.of(
                new Surface("HUD (no subjects)", ShipAlertHud.WIDTH, Set.of()),
                new Surface("Captain 216", 216, permissions.commandRoles().get(StationRoles.CAPTAIN)),
                new Surface("Helm 216", 216, permissions.commandRoles().get(StationRoles.HELM)),
                new Surface("Engineering 216", 216, permissions.commandRoles().get(StationRoles.ENGINEERING)),
                new Surface("DamageControl 280", 280, permissions.commandRoles().get(StationRoles.DAMAGE_CONTROL)),
                new Surface("Science 300", 300, permissions.commandRoles().get(StationRoles.SCIENCE)),
                new Surface("Tactical 476", 476, permissions.commandRoles().get(StationRoles.TACTICAL)));
        LOGGER.info("SHIPALERTPREVIEW AUDIT text room = surface width - 6; worst row = [MAX LEVEL] KIND x9999 - subject;"
                + " realistic subject = id 1234 or shipyard cell; worst subject = Long.MAX_VALUE id or Integer.MIN_VALUE cell");
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            String level = ShipAlertPresentation.levelKey(kind.maximumLevel());
            ShipAlertPresentation.Row bare = new ShipAlertPresentation.Row(kind.translationKey(), 9999, Optional.empty(),
                    level, true, 0, 0);
            Optional<ShipAlertPresentation.Label> realistic = subject(kind, false);
            Optional<ShipAlertPresentation.Label> worst = subject(kind, true);
            int bareWidth = font.width(ShipAlertDrawing.rowText(bare));
            int typicalWidth = font.width(ShipAlertDrawing.rowText(new ShipAlertPresentation.Row(kind.translationKey(),
                    12, Optional.empty(), level, true, 0, 0)));
            int realWidth = font.width(ShipAlertDrawing.rowText(withSubject(bare, realistic)));
            int worstWidth = font.width(ShipAlertDrawing.rowText(withSubject(bare, worst)));
            List<String> clipped = new ArrayList<>();
            for (Surface surface : surfaces) {
                // ShipAlertProjector's tiers: relevant (with subject), announced (to everyone, no subject),
                // overview (COMMAND receives everything, subject only where relevant).
                boolean hud = surface.domains().isEmpty();
                boolean withSubject = !hud && ShipAlertProjector.relevant(kind, surface.domains());
                boolean announced = kind.visibility() == ShipAlertKind.Visibility.ANNOUNCED;
                boolean overview = surface.domains().contains(CommandDomain.COMMAND);
                if (!withSubject && !announced && !overview) {
                    continue;
                }
                int widest = withSubject ? realWidth : bareWidth;
                if (widest > surface.width() - 6) {
                    clipped.add(surface.name() + (withSubject ? " (with subject)" : ""));
                }
            }
            if (kind.visibility() == ShipAlertKind.Visibility.ANNOUNCED && typicalWidth > ShipAlertHud.WIDTH - 6) {
                clipped.add("HUD even at x12 (" + typicalWidth + " px)");
            }
            LOGGER.info("SHIPALERTPREVIEW AUDIT {} ({}) no-subject {} px, realistic-subject {} px ({}), worst-subject {} px;"
                            + " ellipsized on: {}", kind, kind.visibility(), bareWidth, realWidth,
                    realistic.map(l -> ascii(Component.translatable(l.key(), l.args().toArray()).getString())).orElse("none"),
                    worstWidth, clipped.isEmpty() ? "nothing" : String.join(", ", clipped));
        }
        for (AlertLevel level : AlertLevel.values()) {
            Component header = Component.translatable("voidcraft.ship_alert.header",
                    Component.translatable(ShipAlertPresentation.levelKey(level)));
            LOGGER.info("SHIPALERTPREVIEW AUDIT header {} \"{}\" {} px", level, ascii(header.getString()),
                    font.width(header));
        }
    }

    private static ShipAlertPresentation.Row withSubject(ShipAlertPresentation.Row row,
            Optional<ShipAlertPresentation.Label> subject) {
        return new ShipAlertPresentation.Row(row.kindKey(), row.count(), subject, row.levelKey(), row.spellLevel(),
                row.colorArgb(), row.slidePixels());
    }

    private static Optional<ShipAlertPresentation.Label> subject(ShipAlertKind kind, boolean worst) {
        long id = worst ? Long.MAX_VALUE : 1234L;
        return switch (kind.subjectType()) {
            case NONE -> Optional.empty();
            case REGION -> Optional.of(ShipAlertPresentation.labelOf(ShipAlertSubject.region(ShieldRegion.STARBOARD)));
            case CELL -> Optional.of(ShipAlertPresentation.labelOf(ShipAlertSubject.cell(worst
                    ? new BlockCell(Integer.MIN_VALUE, -2048, Integer.MIN_VALUE) : SHIPYARD_CELL)));
            case COMPONENT -> Optional.of(ShipAlertPresentation.labelOf(ShipAlertSubject.component(new ComponentKey(id))));
            case REACTOR -> Optional.of(ShipAlertPresentation.labelOf(ShipAlertSubject.reactor(new PowerNodeId(id))));
            case NETWORK -> Optional.of(ShipAlertPresentation.labelOf(ShipAlertSubject.network(new PowerNetworkId(id))));
            case CONNECTION -> Optional.of(ShipAlertPresentation.labelOf(
                    ShipAlertSubject.connection(new ConnectionId(id))));
        };
    }

    // ---------------------------------------------------------------------------------- scenes

    private static Scene sceneOf(String name) {
        return switch (name) {
            case "hud-mixed" -> new Scene(name, MIXED, Layout.HUD,
                    List.of(feed("HUD", mixed(), hud(), DEFAULTS, ARRIVED, SETTLED)));
            case "hud-saturating" -> new Scene(name, SATURATING, Layout.HUD,
                    List.of(feed("HUD", saturating(), hud(), DEFAULTS, ARRIVED, SETTLED)));
            case "tactical-strip" -> new Scene(name, SATURATING + " | observer: seated Tactical "
                    + domains(StationRoles.TACTICAL), Layout.TACTICAL,
                    List.of(feed("Tactical strip", saturating(), seat(StationRoles.TACTICAL), DEFAULTS, ARRIVED, SETTLED)));
            case "engineering-strip" -> new Scene(name, SATURATING + " | observer: seated Engineering "
                    + domains(StationRoles.ENGINEERING), Layout.ENGINEERING,
                    List.of(feed("Engineering strip", saturating(), seat(StationRoles.ENGINEERING), DEFAULTS, ARRIVED,
                            SETTLED)));
            case "captain-strip" -> new Scene(name, SATURATING + " | observer: seated Captain "
                    + domains(StationRoles.CAPTAIN) + " (OVERVIEW scope)", Layout.CAPTAIN,
                    List.of(feed("Captain strip", saturating(), seat(StationRoles.CAPTAIN), DEFAULTS, ARRIVED, SETTLED)));
            case "colour-safe" -> new Scene(name, SATURATING + " | colorSafePalette on", Layout.HUD,
                    List.of(feed("HUD", saturating(), hud(), COLOUR_SAFE, ARRIVED, SETTLED)));
            case "no-text-alternatives" -> new Scene(name, SATURATING + " | textAlternatives off", Layout.HUD,
                    List.of(feed("HUD", saturating(), hud(), NO_TEXT, ARRIVED, SETTLED)));
            case "motion-flash" -> new Scene(name, MIXED + " | drawn 2 client ticks after the rows first appear, at the"
                    + " critical pulse's trough; left default settings, right motionReduced+flashReduced", Layout.SIDE_BY_SIDE,
                    List.of(feed("HUD default", mixed(), hud(), DEFAULTS, MF_ARRIVED, MF_DRAWN),
                            feed("HUD reduced", mixed(), hud(), REDUCED, MF_ARRIVED, MF_DRAWN)));
            default -> new Scene("hud-single", SINGLE, Layout.HUD,
                    List.of(feed("HUD", single(), hud(), DEFAULTS, ARRIVED, SETTLED)));
        };
    }

    private static final String SINGLE = "one shield hit on the FORWARD region, 30 ticks ago";
    private static final String MIXED = "12 shield hits over the last 50 ticks across FORWARD/PORT/STARBOARD, a hull"
            + " breach 10 ticks ago, 3 point-defense volleys, one torpedo launched at this hull 20 ticks ago;"
            + " conditions: reactor #3 heat alarm (WARNING), light jamming (CAUTION)";
    private static final String SATURATING = "every kind at once: breach at a shipyard cell, 3 torpedoes, AFT shields"
            + " collapsed, 40 shield hits, 6 point-defense volleys, a lost lock; conditions: decompression on path #7"
            + " (CRITICAL), reactor #3 heat alarm (CRITICAL), reactor #3 coolant low, 5 fires, propulsion offline on"
            + " thruster #88, overload on network #2, AFT shield fault, weapon #15 overheated, severe jamming, reactor #4"
            + " offline";

    private static ShipAlertBook single() {
        ShipAlertBook book = new ShipAlertBook();
        book.raise(ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.region(ShieldRegion.FORWARD)),
                AlertLevel.CAUTION, SERVER_NOW - 30);
        book.replaceConditions(List.of(), SERVER_NOW);
        return book;
    }

    private static ShipAlertBook mixed() {
        ShipAlertBook book = new ShipAlertBook();
        ShieldRegion[] regions = {ShieldRegion.FORWARD, ShieldRegion.PORT, ShieldRegion.STARBOARD};
        for (int hit = 0; hit < 12; hit++) {
            book.raise(ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.region(regions[hit % 3])),
                    AlertLevel.CAUTION, SERVER_NOW - 50 + hit * 4);
        }
        book.raise(ShipAlertKind.HULL_BREACH, Optional.of(ShipAlertSubject.cell(SHIPYARD_CELL)), AlertLevel.CRITICAL,
                SERVER_NOW - 10);
        for (int volley = 0; volley < 3; volley++) {
            book.raise(ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION,
                    SERVER_NOW - 15 + volley * 5);
        }
        book.raise(ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL, SERVER_NOW - 20);
        book.replaceConditions(List.of(
                new ShipAlertCondition(ShipAlertKind.REACTOR_WARNING, Optional.of(ShipAlertSubject.reactor(new PowerNodeId(3))),
                        AlertLevel.WARNING),
                new ShipAlertCondition(ShipAlertKind.JAMMING_DETECTED, Optional.empty(), AlertLevel.CAUTION)), SERVER_NOW);
        return book;
    }

    private static ShipAlertBook saturating() {
        ShipAlertBook book = new ShipAlertBook();
        long t = SERVER_NOW - 40;
        book.raise(ShipAlertKind.HULL_BREACH, Optional.of(ShipAlertSubject.cell(SHIPYARD_CELL)), AlertLevel.CRITICAL, t);
        for (int i = 0; i < 3; i++) {
            book.raise(ShipAlertKind.TORPEDO_INCOMING, Optional.empty(), AlertLevel.CRITICAL, t + i * 5);
        }
        book.raise(ShipAlertKind.SHIELDS_COLLAPSED, Optional.of(ShipAlertSubject.region(ShieldRegion.AFT)),
                AlertLevel.CRITICAL, t + 12);
        for (int i = 0; i < 40; i++) {
            book.raise(ShipAlertKind.SHIELDS_HIT, Optional.of(ShipAlertSubject.region(ShieldRegion.values()[i % 6])),
                    AlertLevel.CAUTION, t + i);
        }
        for (int i = 0; i < 6; i++) {
            book.raise(ShipAlertKind.POINT_DEFENSE_ENGAGING, Optional.empty(), AlertLevel.CAUTION, t + 20 + i * 3);
        }
        book.raise(ShipAlertKind.TARGET_LOCK_LOST, Optional.empty(), AlertLevel.WARNING, t + 30);
        List<ShipAlertCondition> conditions = new ArrayList<>();
        conditions.add(new ShipAlertCondition(ShipAlertKind.DECOMPRESSION,
                Optional.of(ShipAlertSubject.connection(new ConnectionId(7))), AlertLevel.CRITICAL));
        conditions.add(new ShipAlertCondition(ShipAlertKind.REACTOR_WARNING,
                Optional.of(ShipAlertSubject.reactor(new PowerNodeId(3))), AlertLevel.CRITICAL));
        conditions.add(new ShipAlertCondition(ShipAlertKind.COOLANT_LOW,
                Optional.of(ShipAlertSubject.reactor(new PowerNodeId(3))), AlertLevel.WARNING));
        for (int i = 0; i < 5; i++) {
            conditions.add(new ShipAlertCondition(ShipAlertKind.FIRE,
                    Optional.of(ShipAlertSubject.cell(new BlockCell(SHIPYARD_CELL.x() + i, 128, SHIPYARD_CELL.z()))),
                    AlertLevel.WARNING));
        }
        conditions.add(new ShipAlertCondition(ShipAlertKind.PROPULSION_OFFLINE,
                Optional.of(ShipAlertSubject.component(new ComponentKey(88))), AlertLevel.WARNING));
        conditions.add(new ShipAlertCondition(ShipAlertKind.POWER_OVERLOAD,
                Optional.of(ShipAlertSubject.network(new PowerNetworkId(2))), AlertLevel.WARNING));
        conditions.add(new ShipAlertCondition(ShipAlertKind.SHIELD_FAULT,
                Optional.of(ShipAlertSubject.region(ShieldRegion.AFT)), AlertLevel.WARNING));
        conditions.add(new ShipAlertCondition(ShipAlertKind.WEAPON_OVERHEATED,
                Optional.of(ShipAlertSubject.component(new ComponentKey(15))), AlertLevel.WARNING));
        conditions.add(new ShipAlertCondition(ShipAlertKind.JAMMING_DETECTED, Optional.empty(), AlertLevel.WARNING));
        conditions.add(new ShipAlertCondition(ShipAlertKind.REACTOR_OFFLINE,
                Optional.of(ShipAlertSubject.reactor(new PowerNodeId(4))), AlertLevel.CAUTION));
        book.replaceConditions(conditions, SERVER_NOW);
        return book;
    }

    private static ShipAlertProjector.Observer hud() {
        return new ShipAlertProjector.Observer(7L, false, Set.of());
    }

    private static ShipAlertProjector.Observer seat(StationRole role) {
        return new ShipAlertProjector.Observer(7L, true, StationPermissions.standard().commandRoles().get(role));
    }

    private static String domains(StationRole role) {
        return String.valueOf(StationPermissions.standard().commandRoles().get(role));
    }

    /** Server book -> view -> projector -> version stamp -> codec round trip -> client board. */
    private static Feed feed(String label, ShipAlertBook book, ShipAlertProjector.Observer observer,
            AccessibilityConfig config, long arrived, long drawTick) {
        List<String> log = new ArrayList<>();
        List<ShipAlert> live = book.live(SERVER_NOW);
        log.add(String.format("server book: %d occurrences raised, %d live alerts, peak %d", book.raisedOccurrences(),
                live.size(), book.peakLive()));
        for (ShipAlert alert : live) {
            log.add(String.format("  live %s %s x%d subject=%s %s", alert.kind(), alert.level(), alert.count(),
                    alert.subject().map(AlertPreview::subjectText).orElse("-"),
                    alert.held() ? "held" : "expires in " + alert.ticksRemaining(SERVER_NOW) + "t"));
        }
        ShipAlertProjection projected = new ShipAlertProjector().project(ShipAlertView.of(live), observer, SERVER_NOW)
                .withStateVersion(1L);
        ShipAlertPacket.Payload payload = ShipAlertPacket.Payload.projection(SHIP_ID, projected);
        ShipAlertProjection received = ShipAlertPacket.roundTrip(payload).projection().orElseThrow();
        log.add(String.format("projected for %s: scope %s, %d entries, rolledUp %d, %d body bytes (+%d framing);"
                        + " round trip equal: %s", observer, received.scope(), received.entries().size(),
                received.rolledUp(), ShipAlertPacket.encodedBytes(payload), ShipAlertPacket.WIRE_OVERHEAD_BYTES,
                received.equals(projected)));
        for (ShipAlertEntry entry : received.entries()) {
            log.add(String.format("  wire %s %s x%d subject=%s %s", entry.kind(), entry.level(), entry.count(),
                    entry.subject().map(AlertPreview::subjectText).orElse("-"),
                    entry.held() ? "held" : entry.remainingTicks() + "t left"));
        }
        ShipAlertBoard board = new ShipAlertBoard();
        board.accept(SHIP_ID, received, arrived);
        ShipAlertPresentation presentation = new ShipAlertPresentation();
        int cap = observer.seated() ? ShipAlertBoard.CONSOLE_DISPLAY_CAP : ShipAlertBoard.HUD_DISPLAY_CAP;
        // The frame on arrival records when each row was first shown, as the real per-frame render would.
        board.display(SHIP_ID, arrived, cap).ifPresent(display -> presentation.frame(display, config, arrived));
        log.add(String.format("client: arrived tick %d, drawn tick %d, cap %d, config %s", arrived, drawTick, cap,
                config));
        return new Feed(label, board, presentation, config, cap, drawTick, log);
    }

    private static String subjectText(ShipAlertSubject subject) {
        ShipAlertPresentation.Label label = ShipAlertPresentation.labelOf(subject);
        return ascii(Component.translatable(label.key(), label.args().toArray()).getString());
    }

    private static String wantedState() {
        long now = System.nanoTime();
        if (now - lastRead < 250_000_000L && !current.isEmpty()) {
            return current;
        }
        lastRead = now;
        try {
            String name = Files.readString(STATE_FILE, StandardCharsets.UTF_8).trim();
            return STATES.contains(name) ? name : STATES.get(0);
        } catch (Exception absent) {
            return STATES.get(0);
        }
    }
}
