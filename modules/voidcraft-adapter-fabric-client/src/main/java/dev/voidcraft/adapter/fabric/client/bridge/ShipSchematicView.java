package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.Tesselator;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.CalloutLayout;
import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.PowerFlowNetwork;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.ShieldWireframe;
import dev.voidcraft.client.schematic.SystemsDisplayCallouts;
import dev.voidcraft.client.schematic.SystemsDisplayChanges;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Air;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.client.schematic.hologram.HoloCamera;
import dev.voidcraft.client.schematic.hologram.HullDecks;
import dev.voidcraft.client.schematic.hologram.HullScan;
import dev.voidcraft.client.schematic.hologram.LightTableLook;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.client.schematic.HullDefensePresentation;
import dev.voidcraft.contract.systems.SystemsHullDamage;
import dev.voidcraft.contract.systems.SystemsHullDefense;
import dev.voidcraft.model.hullfield.BreachFieldPhase;
import dev.voidcraft.model.hullfield.StealthMode;
import dev.voidcraft.model.hullfield.StealthPhase;
import dev.voidcraft.contract.systems.SystemsReactorRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import org.joml.Matrix4f;

/**
 * The Master Systems Display's hologram: the ship's own blocks as a lit, depth-tested hologram turning
 * over a projector ring, with every overlay of the Captain's systems feed drawn onto it where it happens —
 * the shield field face by face in the crew's colour, power running out from every live source down
 * every conduit, reactors turning with their output, each mount's bearing, rooms filled to their
 * pressure and venting where they are breached, hit blocks glowing by how badly, contacts on a sensor
 * ring — and the alerts that matter pinned to the places they are about. How strongly each overlay is
 * drawn is the mode's ({@link DisplayTransition}); what it says is always the server's.
 *
 * <p><b>One camera for everything (ADR-0084).</b> The hull is the client's blocks at one-block detail,
 * greedy-meshed off the render thread into vertex buffers ({@link ShipHologram}) and drawn by the GPU
 * with one slight-perspective camera ({@link HoloCamera}): turning, tipping and zooming it is a matrix
 * change, and nothing about the hull is projected on the CPU. Every overlay is placed with that same
 * camera, carrying its depth, and drawn depth-tested against the hull ({@link HologramRenderer}) — in
 * full where nothing is in front of it and dimmed where the hull is — so the marks stay registered on the
 * hull as it turns and read as inside or behind it. An interior cutaway, when the Captain opens one,
 * removes everything above a deck from the hull and from the rooms drawn on it.
 *
 * <p><b>Its cost is bounded per frame.</b> The render thread's hull work is a bounded read of the
 * client's blocks and a bounded upload ({@link ShipHologram}); the draw is a few calls per mesh region.
 * Every overlay is bounded by the projection's own ceilings, the power walk by its link cap, and each
 * frame's marks are placed from a fixed pool of points that allocates none.
 *
 * <p>Every mark that can be pointed at is remembered for the frame with where it landed, so the screen
 * can name what is under the mouse ({@link #hoverAt}).
 */
final class ShipSchematicView implements AutoCloseable {

    /** How long a change lights up the hologram, seconds. */
    static final double FLASH_SECONDS = 1.6;

    /** The most changes lit at once. */
    static final int MAX_LIVE_FLASHES = 48;

    /** Where the sensor ring sits, as a multiple of the bubble's horizontal radius. */
    private static final double RING_INNER = 1.03;
    private static final double RING_OUTER = 1.18;

    /**
     * The projected points each draw pass reuses instead of allocating: named slots in one pool that
     * lives as long as the view. A slot's contents are only good until the next projection into it.
     */
    private static final int P = 0;
    private static final int Q = 1;
    private static final int R = 2;
    private static final int S = 3;
    private static final int AT = 4;
    private static final int PARTICLE = 5;
    private static final int CORNER = 6;
    private static final int RECT = 14;
    private static final int FAN = 18;
    private static final int BOW = 19;
    private static final int BOW_LEFT = 20;
    private static final int BOW_RIGHT = 21;
    private static final int SCRATCH_SLOTS = 22;

    /** The rays a ship rises out of a light table on. */
    private static final int RISING_RAYS = 72;

    private static final double[] PROJECTOR_BANDS = {0.35, 0.62, 0.9};
    private static final int[][] BOX_QUADS = {{0, 1, 2, 3}, {4, 5, 6, 7}, {0, 1, 5, 4}, {3, 2, 6, 7}, {0, 3, 7, 4},
        {1, 2, 6, 5}};
    private static final int[][] BOX_EDGES = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4},
        {1, 5}, {2, 6}, {3, 7}};

    /** How far from a mark the mouse may be and still point at it, in GUI pixels. */
    private static final double HOVER_PIXELS = 6.0;

    private static final int RING_RGB = 0x70B0FF;
    private static final int SWEEP_RGB = 0x60C0FF;
    private static final int GRID_RGB = 0x3C78B0;
    private static final int FLOW_RGB = 0xFFB050;
    private static final int FLOW_PULSE_RGB = 0xFFE8B0;
    private static final int DARK_RGB = 0xA03828;
    private static final int BREACH_RGB = 0xFF3040;
    private static final int VENT_RGB = 0xFFA080;
    private static final int READY_RGB = 0xFF5868;
    private static final int OFFLINE_RGB = 0x707884;
    private static final int DEGRADED_RGB = 0xFFB030;
    private static final int SENSOR_RGB = 0xB080FF;
    private static final int CORE_RGB = 0xFFB040;
    private static final int WARM_RGB = 0xFF8A20;
    private static final int HOT_RGB = 0xFF3030;
    private static final int LABEL_BACK = 0xC8060A12;

    /** How the hull shown stands against the blocks. */
    enum Status {
        /** Drawn from every block. */
        READY,
        /** Not read yet; the overlays are drawn without it. */
        SCANNING,
        /** Drawn from coarser cells to stay inside the budget. */
        COARSE,
        /** Larger than the display reads; the overlays are drawn without it. */
        TOO_LARGE
    }

    private final HologramRenderer renderer = new HologramRenderer();
    private ShipHologram hologram;
    private final java.util.function.LongFunction<ShipHologram> holograms;
    private HullOverride hullOverride;

    /** Draws the hull in place of the schematic mesh: the transporter's Physical mode (ADR-0152 Amendment 7). */
    @FunctionalInterface
    interface HullOverride {
        /**
         * @param level the client level
         * @param camera the frame's camera
         * @return whether it drew the hull; false falls back to the schematic mesh
         */
        boolean draw(ClientLevel level, HoloCamera camera);
    }

    private LightTable table;

    /**
     * Stands the ship on a console's light table: its room, hull, systems and shield in place of this view's own
     * backdrop, projector, hull, marks and wireframe. Every other overlay, and what the mouse finds, is the same.
     *
     * @param table the console's table, or null for the hologram as the Master Systems Display first drew it
     */
    void standOn(LightTable table) {
        this.table = table;
    }

    /** The last frame's camera and cut, for a caller that draws marks of its own (ADR-0152 Amendment 7). */
    private HoloCamera lastCamera;
    private double lastReach;
    private Pose pose;

    /**
     * A camera the caller drives in place of the display transition's (plan section 6.8): the transporter's focused
     * view, with its own tilt either side of level, zoom and pan.
     *
     * @param yaw the turn, radians
     * @param pitch the tilt, radians, positive above her
     * @param zoom how much nearer than the fitted framing
     * @param panX the pan across, in the bubble's horizontal radii
     * @param panY the pan up, in the same
     */
    record Pose(double yaw, double pitch, double zoom, double panX, double panY) {
    }

    /** @param drive the caller's camera, or null for the display transition's */
    void pose(Pose drive) {
        this.pose = drive;
    }

    /** @return the bubble's horizontal radius in the last frame, blocks */
    double lastReach() {
        return lastReach;
    }
    private BlockRegion lastExtent;
    private double lastCutY = Double.POSITIVE_INFINITY;

    /** @return the camera the last frame was drawn with, null before the first */
    HoloCamera lastCamera() {
        return lastCamera;
    }

    /** @return the extent the last frame was drawn from, null before the first */
    BlockRegion lastExtent() {
        return lastExtent;
    }

    /** @return the ship-local height above which the last frame's cutaway hid the hull, infinity for none */
    double lastCutY() {
        return lastCutY;
    }

    /** @param override what draws the hull instead of the schematic mesh, or null for the mesh */
    void hullOverride(HullOverride override) {
        this.hullOverride = override;
    }

    /** The Master Systems Display's view: its one kept ship ({@link ShipHologram#of}). */
    ShipSchematicView() {
        this(ShipHologram::of);
    }

    /**
     * @param holograms where each ship's hologram comes from: the transporter's own cache (ADR-0152 Amendment 6)
     */
    ShipSchematicView(java.util.function.LongFunction<ShipHologram> holograms) {
        this.holograms = java.util.Objects.requireNonNull(holograms, "holograms");
    }
    private BlockRegion wireExtent;
    private List<ShieldWireframe.Segment> wire = List.of();
    private ShipSystemsProjection indexed;
    private Map<BlockCell, SystemsComponentRow> componentAt = Map.of();
    private Map<BlockCell, SystemsReactorRow> reactorAt = Map.of();

    private final ArrayDeque<LiveFlash> flashes = new ArrayDeque<>();
    private final List<Mark> marks = new ArrayList<>();
    /** Where each contact of the last frame landed, GUI pixels, by its index in the scene's contacts. */
    private final List<double[]> contactPoints = new ArrayList<>();
    private final List<int[]> tags = new ArrayList<>();
    /** How large the labels on the ship are written, against the game's own font: 1 is the font's own size. */
    private double ink = 1.0;
    /** Whether the pinned alerts may take two fifths of the stage a side, so the longest is written whole. */
    private boolean roomy;

    /** How much of the stage's top the console keeps for its own words, GUI pixels. */
    private int head;
    private final double[][] scratch = new double[SCRATCH_SLOTS][3];
    private final double[][] capCorners = new double[4][3];
    private final double[] capFacing = new double[4];
    /** ADR-0158: the stealth veil the hull is drawn under this frame, and its tint and clock; reused. */
    private final float[] veilUniform = new float[4];
    private final float[] veilTint = new float[4];
    /** The plating's box this frame, low and high corners, and a point on one of its faces; reused. */
    private final double[] platingLo = new double[3];
    private final double[] platingHi = new double[3];
    private final double[] facePoint = new double[3];

    private record LiveFlash(SystemsDisplayChanges.Flash flash, double started) {
    }

    /** One mark the mouse can point at: where it landed and what it names. */
    private record Mark(double x, double y, int priority, Supplier<List<Component>> lines, BlockCell cell) {

        Mark(double x, double y, int priority, Supplier<List<Component>> lines) {
            this(x, y, priority, lines, null);
        }
    }

    /** A callout's label, placed before any tag so the tags keep clear of it. */
    private record CalloutBox(Component text, int x, int y, int width, int colour, boolean left, double[] at) {
    }

    /**
     * One contact to place on the ring.
     *
     * @param localX the contact's bearing as a ship-local horizontal direction, x
     * @param localZ and z; need not be normalised
     * @param spanRadians how wide the bearing sector is
     * @param range where it lies across the ring, 0 inner to 1 outer
     * @param argb its colour, already faded by age
     * @param label what the mouse names it
     * @param bearingDegrees its bearing, for its label on the plan
     */
    record ContactMark(double localX, double localZ, double spanRadians, double range, int argb, Component label,
            long bearingDegrees) {
    }

    /**
     * What one frame draws.
     *
     * @param systems the Captain's systems projection, when one has arrived
     * @param shownCharges each shield face's charge as the display currently shows it, eased
     * @param bubbleRgb the ship's field colour
     * @param contacts the seat's contacts, already turned into the ship's frame
     * @param seconds the display's clock
     * @param view the mode, camera and overlay weights this frame
     * @param accessibility the viewer's accessibility settings
     * @param callouts the alerts to pin to the ship
     * @param cutDeck the deck the interior cutaway shows, lowest 0, or -1 for the whole hull
     * @param reserveTop the highest pixel row of the stage kept for the footer's words: no label is drawn
     *     below it
     */
    record Scene(Optional<ShipSystemsProjection> systems, int[] shownCharges, int bubbleRgb, List<ContactMark> contacts,
            double seconds, DisplayTransition view, AccessibilityConfig accessibility,
            List<SystemsDisplayCallouts.Callout> callouts, int cutDeck, int reserveTop) {
    }

    /** What one frame draws with: the camera, the bubble, and the scene. */
    private record Frame(Matrix4f pose, HoloCamera camera, ShieldBubbleShape shape, double reach, Scene scene,
            Rect stage, double[][] scratch, BlockRegion extent, double cutY) {

        /** One of the view's reused points; see {@link #SCRATCH_SLOTS}. */
        double[] slot(int index) {
            return scratch[index];
        }

        double weight(Overlay overlay) {
            return scene.view().weight(overlay);
        }

        boolean still() {
            return scene.accessibility().motionReduced();
        }

        boolean steady() {
            return scene.accessibility().flashReduced();
        }

        double seconds() {
            return scene.seconds();
        }

        /** @return whether a ship-local height is above the cutaway, and so not drawn */
        boolean cutAway(double y) {
            return y > cutY;
        }
    }

    /**
     * Draws the hologram into a panel.
     *
     * @param graphics the GUI
     * @param client the client
     * @param ship the ship to draw, by its Valkyrien Skies id
     * @param viewport where the hologram may draw
     * @param stage where it is fitted
     * @param scene what to draw
     * @return false when there was nothing to draw: the client does not hold the ship at all
     */
    boolean draw(GuiGraphics graphics, Minecraft client, long ship, Rect viewport, Rect stage, Scene scene) {
        marks.clear();
        contactPoints.clear();
        tags.clear();
        ClientLevel level = client.level;
        if (level == null || stage.width() <= 0 || stage.height() <= 0) {
            return false;
        }
        hologram = holograms.apply(ship);
        hologram.update(level);
        BlockRegion extent = hologram.extent();
        if (extent == null) {
            return false;
        }
        useExtent(extent);
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(extent, ShieldFieldGeometry.standard());
        ShieldBubbleShape shape = ShieldBubbleShape.around(field);
        ModelVector radii = shape.radii();
        double reach = Math.max(radii.x(), radii.z());
        HoloCamera camera;
        if (pose == null) {
            camera = new HoloCamera(shape.centre(), reach, radii.y(), scene.view().fitRadius(),
                    scene.view().yaw(), scene.view().pitch(), viewport, stage);
        } else {
            // The pan moves the point at the stage's centre along the view's own right and up.
            double cy = Math.cos(pose.yaw());
            double sy = Math.sin(pose.yaw());
            double cp = Math.cos(pose.pitch());
            double sp = Math.sin(pose.pitch());
            double px = pose.panX() * reach;
            double py = pose.panY() * reach;
            ModelPoint centre = shape.centre();
            ModelPoint panned = new ModelPoint(centre.x() + px * cy - py * sp * sy, centre.y() - py * cp,
                    centre.z() - px * sy - py * sp * cy);
            camera = new HoloCamera(panned, reach, radii.y(), scene.view().fitRadius() / Math.max(1.0e-3,
                    pose.zoom()), pose.yaw(), pose.pitch(), viewport, stage);
        }
        lastReach = reach;
        double cut = cutHeight(scene.cutDeck(), extent);
        lastCamera = camera;
        lastExtent = extent;
        lastCutY = extent.min().y() + cut;
        Frame frame = new Frame(graphics.pose().last().pose(), camera, shape, reach, scene, stage, scratch, extent,
                extent.min().y() + cut);
        index(scene.systems());
        pruneFlashes(scene.seconds());
        if (scene.reserveTop() < stage.bottom()) {
            tags.add(new int[] {stage.x(), scene.reserveTop(), stage.right(), stage.bottom()});
        }
        if (head > 0) {
            tags.add(new int[] {stage.x(), stage.y(), stage.right(), stage.y() + head});
        }

        graphics.enableScissor(viewport.x(), viewport.y(), viewport.right(), viewport.bottom());
        try {
            LightTable lit = table != null && hullOverride == null && table.ready() ? table : null;
            HoloDraw.additive();
            if (lit == null) {
                drawBackdrop(frame, viewport);
            }
            renderer.begin(viewport);
            try {
                if (lit != null) {
                    lit.begin(camera, stage, shape.centre(), radii, extent, hologram.mesh().isPresent(),
                            scene.seconds(), scene.accessibility());
                    lit.drawGround(sinceStruck(scene.seconds()));
                }
                int height = extent.max().y() - extent.min().y() + 1;
                Optional<SystemsHullDefense> defense = scene.systems().flatMap(ShipSystemsProjection::defense);
                float[] veil = veilOf(frame, defense);
                if (lit != null) {
                    hologram.mesh().ifPresent(mesh -> lit.drawHull(mesh, scene.view(), cut, veil, veilTint));
                    scene.systems().ifPresent(projection ->
                            lit.drawParts(projection, extent.min(), scene.view(), cut));
                } else if (hullOverride == null || !hullOverride.draw(level, camera)) {
                    hologram.mesh().ifPresent(mesh -> renderer.drawHull(mesh, camera, scene.view(),
                            scene.accessibility(), scene.seconds(), height, cut, veil, veilTint));
                }
                BufferBuilder fields = HoloDraw.beginDepth();
                if (lit == null) {
                    drawProjector(frame, fields);
                } else {
                    drawRise(frame, lit, fields);
                }
                drawRing(frame, fields);
                if (scene.systems().isPresent()) {
                    ShipSystemsProjection projection = scene.systems().get();
                    if (lit == null) {
                        drawShields(frame, projection, fields);
                    } else {
                        drawCaps(frame, projection, fields);
                    }
                    drawFlow(frame, projection, fields);
                    drawRooms(frame, projection, fields);
                    drawAims(frame, fields);
                }
                if (defense.isPresent()) {
                    drawPlating(frame, defense.get(), fields);
                    drawReach(frame, defense.get(), fields);
                    drawSignature(frame, defense.get(), fields);
                }
                renderer.drawOverlay(finish(), false, camera, scene.view());
                BufferBuilder points = HoloDraw.beginDepth();
                drawContacts(frame, points);
                if (scene.systems().isPresent()) {
                    ShipSystemsProjection projection = scene.systems().get();
                    drawDamage(frame, projection, points);
                    drawComponents(frame, projection, points, lit != null);
                    drawReactors(frame, projection, points);
                    drawBreaches(frame, projection, points);
                }
                if (defense.isPresent()) {
                    drawBreachFields(frame, defense.get(), points);
                    drawEmitters(frame, defense.get(), points);
                    drawDevices(frame, defense.get(), points);
                }
                drawFlashes(frame, scene.systems(), points);
                renderer.drawOverlay(finish(), true, camera, scene.view());
                if (lit != null) {
                    scene.systems().ifPresent(projection -> lit.drawShield(projection, scene.shownCharges(),
                            scene.bubbleRgb(), scene.view(), shieldHits(scene.seconds())));
                }
            } finally {
                renderer.end();
            }
            HoloDraw.normal();
            Font font = client.font;
            List<CalloutBox> callouts = layoutCallouts(font, frame);
            scene.systems().ifPresent(projection -> drawLabels(graphics, font, frame, projection));
            scene.systems().flatMap(ShipSystemsProjection::defense)
                    .ifPresent(defense -> drawDefenseLabels(graphics, font, frame, defense));
            drawContactLabels(graphics, font, frame);
            drawCallouts(graphics, font, frame, callouts);
        } finally {
            HoloDraw.restore();
            graphics.disableScissor();
        }
        return true;
    }

    private static BufferBuilder.RenderedBuffer finish() {
        return Tesselator.getInstance().getBuilder().endOrDiscardIfEmpty();
    }

    /** Forgets every mark, for a frame on which the hologram is not drawn. */
    void clear() {
        marks.clear();
        contactPoints.clear();
    }

    /**
     * @param x GUI x
     * @param y GUI y
     * @param radius how near, GUI pixels
     * @return the index in the last frame's contacts of the one drawn nearest the point within the radius
     */
    java.util.OptionalInt contactAt(double x, double y, double radius) {
        int best = -1;
        double bestDistance = radius * radius;
        for (double[] point : contactPoints) {
            double dx = point[0] - x;
            double dy = point[1] - y;
            double distance = dx * dx + dy * dy;
            if (distance <= bestDistance) {
                bestDistance = distance;
                best = (int) point[2];
            }
        }
        return best < 0 ? java.util.OptionalInt.empty() : java.util.OptionalInt.of(best);
    }

    /** Releases the view's own GPU buffers; the ship's hologram is kept for the next time it is opened. */
    @Override
    public void close() {
        renderer.close();
    }

    /**
     * Lights up what just got worse.
     *
     * @param changes the places, from {@link SystemsDisplayChanges}
     * @param seconds the display's clock
     */
    void flash(List<SystemsDisplayChanges.Flash> changes, double seconds) {
        for (SystemsDisplayChanges.Flash change : changes) {
            if (flashes.size() >= MAX_LIVE_FLASHES) {
                flashes.pollFirst();
            }
            flashes.addLast(new LiveFlash(change, seconds));
        }
    }

    /** @return how far the hull shown is from the blocks */
    Status status() {
        if (hologram == null) {
            return Status.SCANNING;
        }
        return switch (hologram.status()) {
            case READY -> Status.READY;
            case SCANNING -> Status.SCANNING;
            case COARSE -> Status.COARSE;
            case TOO_LARGE -> Status.TOO_LARGE;
        };
    }

    /** @return the edge of the cells the hull is drawn from, 1 when every block has its own faces */
    int cellSize() {
        return hologram == null ? 1 : hologram.cellSize();
    }

    /** @return the hull's decks, lowest first; none until the hull has been read and surveyed */
    HullDecks decks() {
        return hologram == null || hologram.status() == ShipHologram.Status.TOO_LARGE ? HullDecks.NONE
                : hologram.decks();
    }

    /** The cut's height in blocks from the extent's lowest layer, or infinity for the whole hull. */
    private double cutHeight(int deck, BlockRegion extent) {
        HullDecks decks = decks();
        if (deck < 0 || deck >= decks.count()) {
            return Double.POSITIVE_INFINITY;
        }
        return decks.cutAbove(deck, extent.max().y() - extent.min().y() + 1);
    }

    /**
     * What the mouse is pointing at, when it points at a mark drawn this frame.
     *
     * @param mouseX the mouse's GUI x
     * @param mouseY its GUI y
     * @return the lines naming the nearest mark, most important marks first when two are equally near
     */
    Optional<List<Component>> hoverAt(double mouseX, double mouseY) {
        return markAt(mouseX, mouseY).map(mark -> mark.lines().get());
    }

    /**
     * @param mouseX the mouse's GUI x
     * @param mouseY its GUI y
     * @return the system the mouse is on, in the last frame, for the light table to light where it is
     */
    Optional<BlockCell> systemAt(double mouseX, double mouseY) {
        return markAt(mouseX, mouseY).map(Mark::cell);
    }

    private Optional<Mark> markAt(double mouseX, double mouseY) {
        Mark best = null;
        double bestScore = Double.MAX_VALUE;
        for (Mark mark : marks) {
            double distance = Math.hypot(mark.x() - mouseX, mark.y() - mouseY);
            if (distance > HOVER_PIXELS) {
                continue;
            }
            double score = distance - mark.priority() * 2.0;
            if (score < bestScore) {
                bestScore = score;
                best = mark;
            }
        }
        return Optional.ofNullable(best);
    }

    private void useExtent(BlockRegion box) {
        if (!box.equals(wireExtent)) {
            ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(box, ShieldFieldGeometry.standard());
            wire = ShieldWireframe.build(ShieldBubbleShape.around(field), field, 6, 8, 48);
            wireExtent = box;
        }
    }

    /** Looks components and reactors up by cell, once per projection. */
    private void index(Optional<ShipSystemsProjection> systems) {
        ShipSystemsProjection projection = systems.orElse(null);
        if (projection == indexed) {
            return;
        }
        indexed = projection;
        if (projection == null) {
            componentAt = Map.of();
            reactorAt = Map.of();
            return;
        }
        Map<BlockCell, SystemsComponentRow> components = new HashMap<>();
        for (SystemsComponentRow row : projection.components()) {
            components.putIfAbsent(row.cell(), row);
        }
        Map<BlockCell, SystemsReactorRow> reactors = new HashMap<>();
        for (SystemsReactorRow reactor : projection.reactors()) {
            reactors.put(reactor.cell(), reactor);
        }
        componentAt = components;
        reactorAt = reactors;
    }

    private void pruneFlashes(double seconds) {
        while (!flashes.isEmpty() && (seconds - flashes.peekFirst().started() > FLASH_SECONDS
                || seconds < flashes.peekFirst().started())) {
            flashes.pollFirst();
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The passes. The first two batches' order is free: each adds its light.

    /** A faint grid over the whole viewport, the display's glass, drawn flat behind everything. */
    private void drawBackdrop(Frame frame, Rect viewport) {
        BufferBuilder buffer = HoloDraw.begin();
        int line = HoloDraw.argb(0.05, GRID_RGB);
        for (int x = viewport.x() + 8; x < viewport.right(); x += 16) {
            HoloDraw.quad(buffer, frame.pose(), x, viewport.y(), x + 1, viewport.bottom(), line);
        }
        for (int y = viewport.y() + 8; y < viewport.bottom(); y += 16) {
            HoloDraw.quad(buffer, frame.pose(), viewport.x(), y, viewport.right(), y + 1, line);
        }
        HoloDraw.end();
    }

    /** The projector the hologram stands on: glowing rings under the hull, and beams rising from them. */
    private void drawProjector(Frame frame, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.HULL);
        if (weight < 0.01) {
            return;
        }
        ModelPoint centre = frame.shape().centre();
        double floor = frame.extent().min().y() - 1.5;
        int rgb = frame.scene().view().hullRgb();
        double turn = frame.still() ? 0.0 : frame.seconds() * 0.12;
        int steps = 64;
        double[] fan = project(frame, centre.x(), floor, centre.z(), frame.slot(FAN));
        for (int i = 0; i < steps; i++) {
            double a0 = 2.0 * Math.PI * i / steps;
            double a1 = 2.0 * Math.PI * (i + 1) / steps;
            double[] p = project(frame, centre.x() + Math.cos(a0) * frame.reach() * 0.9, floor,
                    centre.z() + Math.sin(a0) * frame.reach() * 0.9, frame.slot(P));
            double[] q = project(frame, centre.x() + Math.cos(a1) * frame.reach() * 0.9, floor,
                    centre.z() + Math.sin(a1) * frame.reach() * 0.9, frame.slot(Q));
            HoloDraw.vertex(buffer, fan, HoloDraw.argb(0.16 * weight, rgb));
            HoloDraw.vertex(buffer, fan, HoloDraw.argb(0.16 * weight, rgb));
            HoloDraw.vertex(buffer, p, HoloDraw.argb(0.0, rgb));
            HoloDraw.vertex(buffer, q, HoloDraw.argb(0.0, rgb));
        }
        for (double band : PROJECTOR_BANDS) {
            ellipse(buffer, frame, centre.x(), floor, centre.z(), frame.reach() * band, 0.5,
                    HoloDraw.argb(0.3 * weight, rgb), steps);
        }
        for (int tick = 0; tick < 24; tick++) {
            double angle = turn + 2.0 * Math.PI * tick / 24;
            double inner = tick % 6 == 0 ? 0.78 : 0.84;
            double[] p = project(frame, centre.x() + Math.cos(angle) * frame.reach() * inner, floor,
                    centre.z() + Math.sin(angle) * frame.reach() * inner, frame.slot(P));
            double[] q = project(frame, centre.x() + Math.cos(angle) * frame.reach() * 0.9, floor,
                    centre.z() + Math.sin(angle) * frame.reach() * 0.9, frame.slot(Q));
            HoloDraw.line(buffer, p, q, 0.5, HoloDraw.argb(0.45 * weight, rgb));
        }
        // Light rising off the projector into the hull.
        double top = frame.extent().max().y() + 1.0;
        for (int beam = 0; beam < 8; beam++) {
            double angle = -turn * 0.5 + 2.0 * Math.PI * beam / 8;
            double x = centre.x() + Math.cos(angle) * frame.reach() * 0.62;
            double z = centre.z() + Math.sin(angle) * frame.reach() * 0.62;
            double[] p = project(frame, x, floor, z, frame.slot(P));
            double[] q = project(frame, x, (floor + top) / 2.0, z, frame.slot(Q));
            HoloDraw.line(buffer, p, q, 0.6, HoloDraw.argb(0.22 * weight, rgb), HoloDraw.argb(0.0, rgb));
        }
    }

    /**
     * The shield field: the bubble's wireframe lit face by face in the crew's colour, as bright as each
     * face is charged, and in the shields mode each face as a lit cap. A hull with no bank has no
     * bubble drawn at all.
     */
    private void drawShields(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer) {
        if (projection.shields().isEmpty()) {
            return;
        }
        double wireWeight = frame.weight(Overlay.SHIELDS);
        double capWeight = frame.weight(Overlay.SHIELD_LABELS);
        if (wireWeight < 0.01 && capWeight < 0.01) {
            return;
        }
        Map<ShieldRegion, Integer> indexOf = new EnumMap<>(ShieldRegion.class);
        for (int index = 0; index < projection.shields().size(); index++) {
            indexOf.put(projection.shields().get(index).region(), index);
        }
        ShieldBubbleShape shape = frame.shape();
        ModelPoint centre = shape.centre();
        ModelVector radii = shape.radii();
        if (wireWeight >= 0.01) {
            for (ShieldWireframe.Segment segment : wire) {
                Integer index = indexOf.get(segment.region());
                if (index == null) {
                    continue;
                }
                SystemsShieldFace face = projection.shields().get(index);
                double phase = (segment.from().y() + segment.to().y()) * 0.35 + segment.from().x() * 0.15;
                int argb = SystemsDisplayPresentation.faceArgb(face, shownOf(frame, projection, index),
                        frame.scene().bubbleRgb(), phase, frame.seconds(), frame.scene().accessibility());
                double nx = (segment.from().x() - centre.x()) / (radii.x() * radii.x());
                double ny = (segment.from().y() - centre.y()) / (radii.y() * radii.y());
                double nz = (segment.from().z() - centre.z()) / (radii.z() * radii.z());
                double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
                double facing = frame.camera().facing(nx / length, ny / length, nz / length);
                double[] a = project(frame, segment.from().x(), segment.from().y(), segment.from().z(), frame.slot(P));
                double[] b = project(frame, segment.to().x(), segment.to().y(), segment.to().z(), frame.slot(Q));
                HoloDraw.line(buffer, a, b, 0.55, HoloDraw.fade(argb, wireWeight * (facing >= 0.0 ? 0.85 : 0.4)));
            }
        }
        if (capWeight >= 0.01) {
            drawCaps(frame, projection, buffer);
        }
    }

    /** In the shields mode, each face of the bubble as a lit cap. */
    private void drawCaps(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.SHIELD_LABELS);
        if (weight < 0.01) {
            return;
        }
        for (int index = 0; index < projection.shields().size(); index++) {
            SystemsShieldFace face = projection.shields().get(index);
            int argb = SystemsDisplayPresentation.faceArgb(face, shownOf(frame, projection, index),
                    frame.scene().bubbleRgb(), index, frame.seconds(), frame.scene().accessibility());
            cap(buffer, frame, face.region(), HoloDraw.fade(argb, 0.22 * weight));
        }
    }

    /** The light a ship rises out of her table on: fine rays from the ring to the blocks arriving. */
    private void drawRise(Frame frame, LightTable lit, BufferBuilder buffer) {
        double risen = lit.risen();
        if (risen <= 0.0 || risen >= 1.0) {
            return;
        }
        BlockRegion extent = frame.extent();
        double floor = lit.ground().floor();
        double height = extent.max().y() - extent.min().y() + 1.0;
        double across = extent.max().x() - extent.min().x() + 1.0;
        double along = extent.max().z() - extent.min().z() + 1.0;
        int rgb = frame.scene().view().mode().accentRgb();
        double light = Math.sin(Math.PI * Math.min(1.0, risen * 1.15));
        for (int ray = 0; ray < RISING_RAYS; ray++) {
            // The golden ratio's steps: spread over her plan with no two in a line.
            double u = (ray * 0.6180339887) % 1.0;
            double v = (ray * 0.7548776662) % 1.0;
            double late = (ray * 0.5698402910) % 1.0;
            double top = Math.min(height, LightTableLook.front(risen, height, late));
            if (top <= 0.0) {
                continue;
            }
            double x = extent.min().x() + across * u;
            double z = extent.min().z() + along * v;
            double[] p = project(frame, x, floor, z, frame.slot(P));
            double[] q = project(frame, x, extent.min().y() + top, z, frame.slot(Q));
            HoloDraw.line(buffer, p, q, 0.5, HoloDraw.argb(0.05 * light, rgb), HoloDraw.argb(0.6 * light, rgb));
        }
    }

    /** How long ago something aboard last got worse, seconds; infinity for not lately. */
    private double sinceStruck(double seconds) {
        LiveFlash last = flashes.peekLast();
        return last == null ? Double.POSITIVE_INFINITY : seconds - last.started();
    }

    /** The shield faces the server has just shown losing charge, newest first. */
    private List<LightTable.Hit> shieldHits(double seconds) {
        List<LightTable.Hit> hits = new ArrayList<>();
        for (var each = flashes.descendingIterator(); each.hasNext() && hits.size() < LightTable.HITS;) {
            LiveFlash live = each.next();
            if (live.flash().face().isPresent() && !live.flash().plating()) {
                hits.add(new LightTable.Hit(live.flash().face().get(), Math.max(0.0, seconds - live.started())));
            }
        }
        return hits;
    }

    /** One face of the bubble as a lit cap: the part of the ellipsoid within 50 degrees of its axis. */
    private void cap(BufferBuilder buffer, Frame frame, ShieldRegion region, int argb) {
        ModelVector axis = region.outwardAxis();
        ModelVector u = Math.abs(axis.y()) > 0.5 ? new ModelVector(1, 0, 0) : new ModelVector(0, 1, 0);
        ModelVector v = new ModelVector(axis.y() * u.z() - axis.z() * u.y(), axis.z() * u.x() - axis.x() * u.z(),
                axis.x() * u.y() - axis.y() * u.x());
        int rings = 5;
        int segments = 16;
        double spread = Math.toRadians(50.0);
        double[][] a = capCorners;
        double[] facing = capFacing;
        ModelPoint centre = frame.shape().centre();
        ModelVector radii = frame.shape().radii();
        for (int ring = 0; ring < rings; ring++) {
            for (int segment = 0; segment < segments; segment++) {
                for (int corner = 0; corner < 4; corner++) {
                    double theta = spread * (ring + (corner == 1 || corner == 2 ? 1 : 0)) / rings;
                    double phi = 2.0 * Math.PI * (segment + (corner >= 2 ? 1 : 0)) / segments;
                    double dx = axis.x() * Math.cos(theta) + (u.x() * Math.cos(phi) + v.x() * Math.sin(phi))
                            * Math.sin(theta);
                    double dy = axis.y() * Math.cos(theta) + (u.y() * Math.cos(phi) + v.y() * Math.sin(phi))
                            * Math.sin(theta);
                    double dz = axis.z() * Math.cos(theta) + (u.z() * Math.cos(phi) + v.z() * Math.sin(phi))
                            * Math.sin(theta);
                    facing[corner] = frame.camera().facing(dx, dy, dz);
                    project(frame, centre.x() + dx * radii.x(), centre.y() + dy * radii.y(),
                            centre.z() + dz * radii.z(), a[corner]);
                }
                for (int corner = 0; corner < 4; corner++) {
                    // A face turned toward the viewer glows; the far side of the bubble is a ghost of it,
                    // with its rim bright, as light seen through a lens.
                    double light = facing[corner] >= 0.0 ? 0.55 + 0.45 * (1.0 - facing[corner]) : 0.3;
                    HoloDraw.vertex(buffer, a[corner], HoloDraw.fade(argb, light));
                }
            }
        }
    }

    /** Power running out from every live source, pulse after pulse, and dark where none reaches. */
    private void drawFlow(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.POWER_FLOW);
        if (weight < 0.01) {
            return;
        }
        PowerFlowNetwork network = hologram.flowOf(projection);
        if (network.links().isEmpty() && network.dark().isEmpty()) {
            return;
        }
        double capacity = Math.max(1.0, projection.power().generationCapacityWatts());
        double utilisation = projection.power().available() ? projection.power().generationWatts() / capacity : 0.0;
        double speed = 1.4 + 3.5 * utilisation;
        for (PowerFlowNetwork.Link link : network.links()) {
            if (frame.cutAway(Math.min(link.from().y(), link.to().y()) + 0.5)) {
                continue;
            }
            double[] a = project(frame, link.from().x() + 0.5, link.from().y() + 0.5, link.from().z() + 0.5,
                    frame.slot(P));
            double[] b = project(frame, link.to().x() + 0.5, link.to().y() + 0.5, link.to().z() + 0.5, frame.slot(Q));
            double pulse;
            if (link.doubtful()) {
                pulse = 0.0;
            } else if (frame.still()) {
                pulse = 0.35;
            } else {
                double wave = Math.cos(link.depth() * 0.55 - frame.seconds() * speed);
                pulse = Math.pow(Math.max(0.0, wave), 8.0);
            }
            HoloDraw.line(buffer, a, b, 0.7,
                    HoloDraw.argb((link.doubtful() ? 0.1 : 0.22 + 0.2 * utilisation) * weight, FLOW_RGB));
            if (pulse > 0.02) {
                HoloDraw.line(buffer, a, b, 1.3, HoloDraw.argb(0.85 * pulse * weight, FLOW_PULSE_RGB));
            }
        }
        double size = Math.max(0.8, Math.min(2.5, frame.camera().scale() * 0.3));
        for (BlockCell cell : network.dark()) {
            if (frame.cutAway(cell.y() + 0.5)) {
                continue;
            }
            double[] at = project(frame, cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5, frame.slot(AT));
            HoloDraw.quad(buffer, at[0] - size, at[1] - size, at[0] + size, at[1] + size, at[2],
                    HoloDraw.argb(0.3 * weight, DARK_RGB));
        }
    }

    /** Each room as a volume of its air's colour, filled to its pressure, with a bright surface. */
    private void drawRooms(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.ROOMS);
        if (weight < 0.01) {
            return;
        }
        for (SystemsCompartmentRow room : projection.compartments()) {
            if (room.bounds().isEmpty() || frame.cutAway(room.bounds().get().min().y())) {
                continue;
            }
            BlockRegion box = room.bounds().get();
            Air air = SystemsDisplayPresentation.airOf(room);
            // Additive and six faces deep: kept soft, or a large room washes the whole hull out.
            int fill = HoloDraw.fade(SystemsDisplayPresentation.compartmentArgb(air, frame.seconds(),
                    frame.scene().accessibility()), weight * 0.38);
            double level = Math.max(0.04, Math.min(1.0,
                    room.pressurePascals() / (double) SystemsDisplayPresentation.STANDARD_PRESSURE_PASCALS));
            double x0 = box.min().x() + 0.1;
            double y0 = box.min().y() + 0.05;
            double z0 = box.min().z() + 0.1;
            double x1 = box.max().x() + 0.9;
            double y1 = Math.min(box.max().y() + 0.95, frame.cutY());
            double z1 = box.max().z() + 0.9;
            double water = y0 + (y1 - y0) * level;
            boxFaces(buffer, frame, x0, y0, z0, x1, water, z1, fill);
            boxEdges(buffer, frame, x0, y0, z0, x1, y1, z1, HoloDraw.fade(fill | 0xFF000000, 0.45 * weight));
            rectangle(buffer, frame, x0, water, z0, x1, z1, HoloDraw.fade(fill | 0xFF000000, 0.22 * weight));
            double[] centre = project(frame, (x0 + x1) / 2.0, (y0 + y1) / 2.0, (z0 + z1) / 2.0, frame.slot(AT));
            marks.add(new Mark(centre[0], centre[1], 0, () -> List.of(
                    Component.translatable("voidcraft.systems.tooltip.room", room.volumeCells()),
                    Component.translatable("voidcraft.systems.tooltip.air",
                            Math.round(room.pressurePascals() / 100.0) / 10.0, room.oxygenPermille() / 10),
                    Component.translatable(SystemsDisplayPresentation.keyOf("voidcraft.systems.air", air)))));
        }
    }

    /**
     * Every breach, whatever else is drawn: a red cross, a ring, and air streaming out of the hull.
     * Breaches are drawn from their own cells, not from any room's box, so a breach in a room too large
     * to measure is still where it is.
     */
    private void drawBreaches(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer) {
        if (projection.breaches().isEmpty()) {
            return;
        }
        double weight = Math.max(0.55, Math.max(frame.weight(Overlay.ROOMS), frame.weight(Overlay.DAMAGE)));
        ModelPoint centre = frame.shape().centre();
        for (BlockCell breach : projection.breaches()) {
            double bx = breach.x() + 0.5;
            double by = breach.y() + 0.5;
            double bz = breach.z() + 0.5;
            double[] at = project(frame, bx, by, bz, frame.slot(AT));
            double pulse = frame.steady() || frame.still() ? 0.4 : (frame.seconds() * 1.4) % 1.0;
            HoloDraw.circle(buffer, at, 2.5 + 7.0 * pulse, 0.6,
                    HoloDraw.argb(0.8 * (1.0 - pulse) * weight, BREACH_RGB));
            int cross = HoloDraw.argb(weight, BREACH_RGB);
            HoloDraw.line(buffer, at[0] - 3, at[1] - 3, at[2], at[0] + 3, at[1] + 3, at[2], 0.8, cross, cross);
            HoloDraw.line(buffer, at[0] - 3, at[1] + 3, at[2], at[0] + 3, at[1] - 3, at[2], 0.8, cross, cross);
            if (!frame.still()) {
                double dx = bx - centre.x();
                double dy = by - centre.y();
                double dz = bz - centre.z();
                double length = Math.max(1.0e-6, Math.sqrt(dx * dx + dy * dy + dz * dz));
                double seed = (breach.x() * 7 + breach.y() * 13 + breach.z() * 31) * 0.1;
                for (int particle = 0; particle < 6; particle++) {
                    double phase = (frame.seconds() * 0.9 + particle / 6.0 + seed) % 1.0;
                    double reach = 0.6 + phase * frame.reach() * 0.22;
                    double spread = Math.sin(seed + particle * 2.1) * phase * 1.2;
                    double[] p = project(frame, bx + dx / length * reach + spread, by + dy / length * reach,
                            bz + dz / length * reach - spread, frame.slot(PARTICLE));
                    double s = 0.8 + phase * 1.2;
                    HoloDraw.quad(buffer, p[0] - s, p[1] - s, p[0] + s, p[1] + s, p[2],
                            HoloDraw.argb(0.75 * (1.0 - phase) * weight, VENT_RGB));
                }
            }
            marks.add(new Mark(at[0], at[1], 3,
                    () -> List.of(Component.translatable("voidcraft.systems.tooltip.breach"))));
        }
    }

    /** Every hit hull block that still stands, as a glow as hot as it is hurt. */
    private void drawDamage(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.DAMAGE);
        if (projection.damage().isEmpty() || weight < 0.01) {
            return;
        }
        double size = Math.max(2.0, Math.min(7.0, frame.camera().scale() * 0.9));
        for (SystemsHullDamage hit : projection.damage()) {
            double[] at = project(frame, hit.cell().x() + 0.5, hit.cell().y() + 0.5, hit.cell().z() + 0.5,
                    frame.slot(AT));
            int argb = SystemsDisplayPresentation.damageArgb(hit.integrityPermille(), frame.seconds(),
                    frame.scene().accessibility());
            double hurt = 1.0 - hit.integrityPermille() / 1_000.0;
            HoloDraw.glow(buffer, at, size * (0.9 + 1.2 * hurt), HoloDraw.fade(argb, weight), HoloDraw.fade(argb, 0.0));
            marks.add(new Mark(at[0], at[1], 1, () -> List.of(
                    Component.translatable("voidcraft.systems.tooltip.hull", hit.integrityPermille() / 10))));
        }
    }

    /** Where each mount points, as a fan along its bearing, and each sensor array's look. */
    private void drawAims(Frame frame, BufferBuilder buffer) {
        double weapons = frame.weight(Overlay.WEAPONS);
        double sensors = frame.weight(Overlay.CONTACTS) * frame.weight(Overlay.CONTACTS)
                * frame.scene().view().emphasis(SchematicPalette.Family.SENSORS);
        List<HullScan.Aim> aims = hologram.aims();
        if (aims.isEmpty() || weapons < 0.01 && sensors < 0.01) {
            return;
        }
        double length = frame.reach() * 0.55;
        double spread = Math.tan(Math.toRadians(11.0));
        for (HullScan.Aim aim : aims) {
            boolean weapon = aim.family() == SchematicPalette.Family.WEAPONS;
            double weight = weapon ? weapons : sensors;
            if (weight < 0.01 || frame.cutAway(aim.cell().y() + 0.5)) {
                continue;
            }
            int rgb;
            double strength;
            SystemsComponentRow row = componentAt.get(aim.cell());
            Condition condition = row == null ? null : SystemsDisplayPresentation.conditionOf(row);
            if (!weapon) {
                // An array the server did not describe is not drawn healthy: grey, as a weapon is.
                rgb = condition == null ? OFFLINE_RGB : SENSOR_RGB;
                strength = condition == Condition.NOMINAL ? 0.8 : 0.3;
            } else if (condition == null) {
                rgb = OFFLINE_RGB;
                strength = 0.35;
            } else {
                switch (condition) {
                    case NOMINAL -> {
                        rgb = READY_RGB;
                        strength = 1.0;
                    }
                    case DEGRADED -> {
                        rgb = DEGRADED_RGB;
                        strength = 0.8;
                    }
                    case UNFED -> {
                        rgb = READY_RGB;
                        strength = 0.35;
                    }
                    default -> {
                        rgb = OFFLINE_RGB;
                        strength = 0.25;
                    }
                }
            }
            BlockFacing facing = aim.facing();
            double ox = aim.cell().x() + 0.5 + facing.stepX() * 0.5;
            double oy = aim.cell().y() + 0.5 + facing.stepY() * 0.5;
            double oz = aim.cell().z() + 0.5 + facing.stepZ() * 0.5;
            double px = facing.stepY() != 0 ? 1.0 : -facing.stepZ();
            double pz = facing.stepY() != 0 ? 0.0 : facing.stepX();
            double tx = ox + facing.stepX() * length;
            double ty = oy + facing.stepY() * length;
            double tz = oz + facing.stepZ() * length;
            double[] origin = project(frame, ox, oy, oz, frame.slot(P));
            double[] left = project(frame, tx + px * length * spread, ty, tz + pz * length * spread, frame.slot(Q));
            double[] right = project(frame, tx - px * length * spread, ty, tz - pz * length * spread, frame.slot(R));
            double[] tip = project(frame, tx, ty, tz, frame.slot(S));
            int root = HoloDraw.argb(0.5 * strength * weight, rgb);
            int edge = HoloDraw.argb(0.0, rgb);
            HoloDraw.vertex(buffer, origin, root);
            HoloDraw.vertex(buffer, origin, root);
            HoloDraw.vertex(buffer, left, edge);
            HoloDraw.vertex(buffer, right, edge);
            HoloDraw.line(buffer, origin, tip, 0.6, HoloDraw.argb(0.95 * strength * weight, rgb), edge);
            if (weapon && condition == Condition.NOMINAL && !frame.still()) {
                // A charge running out along the bearing: this mount is ready.
                double phase = (frame.seconds() * 0.8 + (aim.cell().x() + aim.cell().z()) * 0.13) % 1.0;
                double x = origin[0] + (tip[0] - origin[0]) * phase;
                double y = origin[1] + (tip[1] - origin[1]) * phase;
                double z = origin[2] + (tip[2] - origin[2]) * phase;
                HoloDraw.diamond(buffer, x, y, z, 1.6, HoloDraw.argb(0.9 * (1.0 - phase) * weight, rgb));
            }
        }
    }

    /**
     * Every installed system where it sits: a diamond in its system's colour with a halo when it is
     * healthy, pulsing when it is hurt or starved, crossed when it is destroyed. Systems the mode is
     * not about recede; a system in trouble never recedes below half.
     */
    private void drawComponents(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer,
            boolean asBlocks) {
        double weight = frame.weight(Overlay.SYSTEMS);
        if (projection.components().isEmpty() || weight < 0.01) {
            return;
        }
        boolean damageMode = frame.scene().view().mode() == SystemsDisplayMode.DAMAGE;
        double size = Math.max(2.0, Math.min(5.0, frame.camera().scale() * 0.6));
        for (SystemsComponentRow row : projection.components()) {
            String type = projection.typeOf(row);
            SchematicPalette.Family family = SystemsDisplayPresentation.familyOfType(type);
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (SystemsDisplayPresentation.isConduit(type) && condition == Condition.NOMINAL) {
                // Healthy plumbing is already drawn by its own blocks; only a hurt conduit is marked.
                continue;
            }
            if (reactorAt.containsKey(row.cell())) {
                continue;
            }
            double emphasis = frame.scene().view().emphasis(family);
            if (condition != Condition.NOMINAL) {
                emphasis = Math.max(emphasis, damageMode ? 1.0 : 0.6);
            }
            double strength = weight * emphasis;
            if (strength < 0.02) {
                continue;
            }
            double[] at = project(frame, row.cell().x() + 0.5, row.cell().y() + 0.5, row.cell().z() + 0.5,
                    frame.slot(AT));
            if (asBlocks) {
                // The light table has drawn the block itself; only what the mouse finds there is left to say.
                if (!frame.cutAway(row.cell().y() + 0.5)) {
                    marks.add(new Mark(at[0], at[1], 2, () -> componentLines(projection, row, null), row.cell()));
                }
                continue;
            }
            int argb = HoloDraw.fade(SystemsDisplayPresentation.markerArgb(family, condition, frame.seconds(),
                    frame.scene().accessibility()), strength);
            if (condition == Condition.NOMINAL) {
                HoloDraw.glow(buffer, at, size * 2.4, HoloDraw.fade(argb, 0.35), HoloDraw.fade(argb, 0.0));
            } else {
                HoloDraw.circle(buffer, at, size * 1.9, 0.5, HoloDraw.fade(argb, 0.8));
            }
            HoloDraw.diamond(buffer, at, size, argb);
            if (condition == Condition.DESTROYED) {
                double s = size * 1.4;
                HoloDraw.line(buffer, at[0] - s, at[1] - s, at[2], at[0] + s, at[1] + s, at[2], 0.6, argb, argb);
                HoloDraw.line(buffer, at[0] - s, at[1] + s, at[2], at[0] + s, at[1] - s, at[2], 0.6, argb, argb);
            }
            marks.add(new Mark(at[0], at[1], 2, () -> componentLines(projection, row, null)));
        }
    }

    /** Each reactor: a core as bright as its output, rings turning as fast as it works, heat around it. */
    private void drawReactors(Frame frame, ShipSystemsProjection projection, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.REACTORS);
        if (projection.reactors().isEmpty() || weight < 0.01) {
            return;
        }
        double size = Math.max(2.5, Math.min(6.0, frame.camera().scale() * 0.7));
        for (SystemsReactorRow reactor : projection.reactors()) {
            double[] at = project(frame, reactor.cell().x() + 0.5, reactor.cell().y() + 0.5,
                    reactor.cell().z() + 0.5, frame.slot(AT));
            double output = reactor.utilizedPermille() / 1_000.0;
            double heat = Math.min(1.0, reactor.heatPermille() / 1_000.0);
            int rgb = reactor.heatPermille() >= 900 ? HOT_RGB : reactor.heatPermille() >= 650 ? WARM_RGB : CORE_RGB;
            if (reactor.mode() == ReactorMode.RUNNING) {
                double beat = frame.still() ? 1.0 : 0.85 + 0.15 * Math.sin(frame.seconds() * (2.0 + 5.0 * output));
                HoloDraw.glow(buffer, at, size * (2.0 + 2.2 * output) * beat, HoloDraw.argb(0.42 * weight, rgb),
                        HoloDraw.argb(0.0, rgb));
                double spin = frame.still() ? 0.0 : frame.seconds() * (0.6 + 2.8 * output);
                HoloDraw.arc(buffer, at, size * 2.0, spin, spin + 4.2, 0.55, HoloDraw.argb(0.8 * weight, rgb));
                HoloDraw.arc(buffer, at, size * 2.7, -spin * 1.3, -spin * 1.3 + 2.8, 0.5,
                        HoloDraw.argb(0.6 * weight, rgb));
                HoloDraw.arc(buffer, at, size * 3.4, spin * 0.7, spin * 0.7 + 1.6, 0.45,
                        HoloDraw.argb(0.45 * weight, rgb));
            } else {
                int dead = reactor.mode() == ReactorMode.SCRAMMED ? HOT_RGB : OFFLINE_RGB;
                double flash = reactor.mode() != ReactorMode.SCRAMMED || frame.steady() || frame.still() ? 1.0
                        : 0.5 + 0.5 * Math.sin(frame.seconds() * 7.0);
                HoloDraw.circle(buffer, at, size * 2.0, 0.6, HoloDraw.argb(0.8 * flash * weight, dead));
                int cross = HoloDraw.argb(0.9 * flash * weight, dead);
                double s = size * 1.3;
                HoloDraw.line(buffer, at[0] - s, at[1] - s, at[2], at[0] + s, at[1] + s, at[2], 0.6, cross, cross);
                HoloDraw.line(buffer, at[0] - s, at[1] + s, at[2], at[0] + s, at[1] - s, at[2], 0.6, cross, cross);
            }
            // Heat as a gauge round the core: the arc closes as the core nears its limit.
            HoloDraw.arc(buffer, at, size * 4.1, -Math.PI / 2.0, -Math.PI / 2.0 + 2.0 * Math.PI * heat, 0.7,
                    HoloDraw.argb(0.55 * weight, rgb));
            HoloDraw.diamond(buffer, at, size * 0.9, HoloDraw.argb(weight, rgb));
            SystemsComponentRow row = componentAt.get(reactor.cell());
            marks.add(new Mark(at[0], at[1], 3, () -> row == null ? reactorLines(reactor)
                    : componentLines(projection, row, reactor)));
        }
    }

    /** What just got worse: a shockwave where it happened, or a face lit in the colour of the news. */
    private void drawFlashes(Frame frame, Optional<ShipSystemsProjection> systems, BufferBuilder buffer) {
        if (flashes.isEmpty()) {
            return;
        }
        for (LiveFlash live : flashes) {
            double t = Math.max(0.0, Math.min(1.0, (frame.seconds() - live.started()) / FLASH_SECONDS));
            double fade = (1.0 - t) * (1.0 - t);
            SystemsDisplayChanges.Flash flash = live.flash();
            int rgb = ConsolePalette.stateArgb(flash.state(), frame.scene().accessibility()) & 0xFFFFFF;
            if (flash.face().isPresent() && flash.plating()) {
                // A section of plating lights its own side of the hull, not the bubble.
                platingBox(frame);
                platingFill(buffer, frame, flash.face().get(), HoloDraw.argb(0.5 * fade, rgb));
                continue;
            }
            if (flash.face().isPresent()) {
                if (systems.isPresent() && !systems.get().shields().isEmpty()) {
                    cap(buffer, frame, flash.face().get(), HoloDraw.argb(0.4 * fade, rgb));
                }
                continue;
            }
            double[] at = project(frame, flash.x(), flash.y(), flash.z(), frame.slot(AT));
            double grow = frame.still() || frame.steady() ? 0.4 : t;
            HoloDraw.glow(buffer, at, 6.0 + 10.0 * grow, HoloDraw.argb(0.7 * fade, rgb), HoloDraw.argb(0.0, rgb));
            HoloDraw.circle(buffer, at, 4.0 + 26.0 * grow, 0.9, HoloDraw.argb(0.9 * fade, rgb));
        }
    }

    /**
     * The sensor ring: range bands round the ship, bearing ticks, the bow marked, a turning sweep, and
     * each contact as an arc across its bearing sector at its range band.
     */
    private void drawRing(Frame frame, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.CONTACTS);
        if (weight < 0.01) {
            return;
        }
        ModelPoint centre = frame.shape().centre();
        double radius = frame.reach();
        double y = centre.y();
        int bands = frame.scene().view().mode() == SystemsDisplayMode.SENSORS ? 4 : 2;
        for (int band = 0; band < bands; band++) {
            double at = RING_INNER + (RING_OUTER - RING_INNER) * band / (bands - 1);
            ellipse(buffer, frame, centre.x(), y, centre.z(), radius * at, band == bands - 1 ? 0.55 : 0.4,
                    HoloDraw.argb((band == bands - 1 ? 0.4 : 0.22) * weight, RING_RGB), 72);
        }
        for (int tick = 0; tick < 36; tick++) {
            double angle = 2.0 * Math.PI * tick / 36;
            double inner = tick % 3 == 0 ? RING_OUTER - 0.04 : RING_OUTER - 0.02;
            double[] p = project(frame, centre.x() + Math.cos(angle) * radius * inner, y,
                    centre.z() + Math.sin(angle) * radius * inner, frame.slot(P));
            double[] q = project(frame, centre.x() + Math.cos(angle) * radius * RING_OUTER, y,
                    centre.z() + Math.sin(angle) * radius * RING_OUTER, frame.slot(Q));
            HoloDraw.line(buffer, p, q, 0.45, HoloDraw.argb((tick % 3 == 0 ? 0.55 : 0.3) * weight, RING_RGB));
        }
        // The bow: a chevron just outside the ring on +Z, so a plan view always says which way is ahead.
        double[] bow = project(frame, centre.x(), y, centre.z() + radius * (RING_OUTER + 0.08), frame.slot(BOW));
        double[] bowLeft = project(frame, centre.x() - radius * 0.04, y, centre.z() + radius * (RING_OUTER + 0.02),
                frame.slot(BOW_LEFT));
        double[] bowRight = project(frame, centre.x() + radius * 0.04, y, centre.z() + radius * (RING_OUTER + 0.02),
                frame.slot(BOW_RIGHT));
        HoloDraw.line(buffer, bowLeft, bow, 0.7, HoloDraw.argb(0.8 * weight, RING_RGB));
        HoloDraw.line(buffer, bowRight, bow, 0.7, HoloDraw.argb(0.8 * weight, RING_RGB));
        if (!frame.still()) {
            double sweep = frame.seconds() * 0.9;
            int trail = 18;
            for (int step = 0; step < trail; step++) {
                double a0 = sweep - step * 0.035;
                double a1 = sweep - (step + 1) * 0.035;
                double[] p0 = project(frame, centre.x() + Math.cos(a0) * radius * 0.25, y,
                        centre.z() + Math.sin(a0) * radius * 0.25, frame.slot(P));
                double[] q0 = project(frame, centre.x() + Math.cos(a0) * radius * RING_OUTER, y,
                        centre.z() + Math.sin(a0) * radius * RING_OUTER, frame.slot(Q));
                double[] p1 = project(frame, centre.x() + Math.cos(a1) * radius * 0.25, y,
                        centre.z() + Math.sin(a1) * radius * 0.25, frame.slot(R));
                double[] q1 = project(frame, centre.x() + Math.cos(a1) * radius * RING_OUTER, y,
                        centre.z() + Math.sin(a1) * radius * RING_OUTER, frame.slot(S));
                int near = HoloDraw.argb(0.16 * weight * (1.0 - step / (double) trail), SWEEP_RGB);
                int far = HoloDraw.argb(0.16 * weight * (1.0 - (step + 1) / (double) trail), SWEEP_RGB);
                HoloDraw.vertex(buffer, p0, near);
                HoloDraw.vertex(buffer, q0, near);
                HoloDraw.vertex(buffer, q1, far);
                HoloDraw.vertex(buffer, p1, far);
            }
        }
        for (ContactMark contact : frame.scene().contacts()) {
            double heading = Math.atan2(contact.localZ(), contact.localX());
            double reach = contactReach(frame, contact);
            double half = Math.max(0.04, contact.spanRadians() / 2.0);
            int arcSteps = Math.max(2, (int) Math.ceil(half * 2.0 / 0.08));
            int argb = HoloDraw.fade(contact.argb(), weight);
            for (int i = 0; i < arcSteps; i++) {
                double a0 = heading - half + 2.0 * half * i / arcSteps;
                double a1 = heading - half + 2.0 * half * (i + 1) / arcSteps;
                double[] p = project(frame, centre.x() + Math.cos(a0) * reach, y, centre.z() + Math.sin(a0) * reach,
                        frame.slot(P));
                double[] q = project(frame, centre.x() + Math.cos(a1) * reach, y, centre.z() + Math.sin(a1) * reach,
                        frame.slot(Q));
                HoloDraw.line(buffer, p, q, 1.2, argb);
            }
        }
    }

    /** Each contact's glow and diamond on the ring, with the mark the mouse can point at. */
    private void drawContacts(Frame frame, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.CONTACTS);
        if (weight < 0.01) {
            return;
        }
        ModelPoint centre = frame.shape().centre();
        List<ContactMark> contacts = frame.scene().contacts();
        for (int index = 0; index < contacts.size(); index++) {
            ContactMark contact = contacts.get(index);
            double heading = Math.atan2(contact.localZ(), contact.localX());
            double reach = contactReach(frame, contact);
            int argb = HoloDraw.fade(contact.argb(), weight);
            double[] at = project(frame, centre.x() + Math.cos(heading) * reach, centre.y(),
                    centre.z() + Math.sin(heading) * reach, frame.slot(AT));
            contactPoints.add(new double[] {at[0], at[1], index});
            double beat = frame.still() ? 1.0 : 0.7 + 0.3 * Math.sin(frame.seconds() * 4.0 + heading);
            HoloDraw.glow(buffer, at, 7.0 * beat, HoloDraw.fade(argb, 0.6), HoloDraw.fade(argb, 0.0));
            HoloDraw.diamond(buffer, at, 3.0, argb);
            marks.add(new Mark(at[0], at[1], 2, () -> List.of(contact.label())));
        }
    }

    private static double contactReach(Frame frame, ContactMark contact) {
        return frame.reach() * (RING_INNER + (RING_OUTER - RING_INNER) * Math.max(0.0, Math.min(1.0,
                contact.range())));
    }

    // ---------------------------------------------------------------------------------------------
    // The hull's defenses (ADR-0158): the plating, the emitters, the breach fields, the cloaking devices,
    // the signature ring and the veil over the hull.

    /**
     * How the stealth field veils the hull this frame, in the hull shader's terms: in full on the Defense mode, faintly
     * on every other, so a Captain never mistakes a hiding ship for one in plain sight.
     */
    private float[] veilOf(Frame frame, Optional<SystemsHullDefense> defense) {
        HullDefensePresentation.Veil veil = HullDefensePresentation.veilOf(defense, frame.scene().accessibility())
                .scaled(0.4 + 0.6 * frame.weight(Overlay.STEALTH));
        veilUniform[0] = (float) veil.amount();
        veilUniform[1] = veil.mode() == StealthMode.CLOAK ? 1.0f : 0.0f;
        veilUniform[2] = frame.still() ? 0.0f : (float) veil.ripple();
        veilUniform[3] = (float) veil.glitch();
        veilTint[0] = ((HullDefensePresentation.CAMO_RGB >> 16) & 0xFF) / 255.0f;
        veilTint[1] = ((HullDefensePresentation.CAMO_RGB >> 8) & 0xFF) / 255.0f;
        veilTint[2] = (HullDefensePresentation.CAMO_RGB & 0xFF) / 255.0f;
        veilTint[3] = frame.still() ? 0.0f : (float) (frame.seconds() % 3600.0);
        return veilUniform;
    }

    /** The plating's box: her extent a little proud of her skin, and no higher than the cutaway. */
    private void platingBox(Frame frame) {
        BlockRegion extent = frame.extent();
        double pad = 0.35;
        platingLo[0] = extent.min().x() - pad;
        platingLo[1] = extent.min().y() - pad;
        platingLo[2] = extent.min().z() - pad;
        platingHi[0] = extent.max().x() + 1 + pad;
        platingHi[1] = Math.min(extent.max().y() + 1 + pad, frame.cutY());
        platingHi[2] = extent.max().z() + 1 + pad;
    }

    /** The axis a section's side of the box faces along: 0 for x, 1 for y, 2 for z. */
    private static int axisOf(ShieldRegion region) {
        ModelVector axis = region.outwardAxis();
        return Math.abs(axis.x()) > 0.5 ? 0 : Math.abs(axis.y()) > 0.5 ? 1 : 2;
    }

    private static boolean outward(ShieldRegion region) {
        ModelVector axis = region.outwardAxis();
        return axis.x() + axis.y() + axis.z() > 0.0;
    }

    /** Whether a section's side is drawn at all this frame: the top is gone under an open cutaway. */
    private boolean platingShown(Frame frame, ShieldRegion region) {
        return !(axisOf(region) == 1 && outward(region) && frame.cutY() < frame.extent().max().y() + 1);
    }

    /** Projects a point on one side of the plating box, given by its two in-plane coordinates. */
    private double[] onFace(Frame frame, ShieldRegion region, double a, double b, double[] out) {
        int n = axisOf(region);
        int u = (n + 1) % 3;
        int v = (n + 2) % 3;
        facePoint[n] = outward(region) ? platingHi[n] : platingLo[n];
        facePoint[u] = a;
        facePoint[v] = b;
        return project(frame, facePoint[0], facePoint[1], facePoint[2], out);
    }

    /** One side of the plating box as a lit sheet. */
    private void platingFill(BufferBuilder buffer, Frame frame, ShieldRegion region, int argb) {
        if (!platingShown(frame, region)) {
            return;
        }
        int n = axisOf(region);
        int u = (n + 1) % 3;
        int v = (n + 2) % 3;
        HoloDraw.vertex(buffer, onFace(frame, region, platingLo[u], platingLo[v], frame.slot(RECT)), argb);
        HoloDraw.vertex(buffer, onFace(frame, region, platingHi[u], platingLo[v], frame.slot(RECT + 1)), argb);
        HoloDraw.vertex(buffer, onFace(frame, region, platingHi[u], platingHi[v], frame.slot(RECT + 2)), argb);
        HoloDraw.vertex(buffer, onFace(frame, region, platingLo[u], platingHi[v], frame.slot(RECT + 3)), argb);
    }

    /** Where a section's callout points: the middle of its side of the hull. */
    private double[] platingAnchor(Frame frame, ShieldRegion region) {
        platingBox(frame);
        int n = axisOf(region);
        int u = (n + 1) % 3;
        int v = (n + 2) % 3;
        return onFace(frame, region, (platingLo[u] + platingHi[u]) / 2.0, (platingLo[v] + platingHi[v]) / 2.0,
                new double[3]);
    }

    /**
     * The polarized plating: each section of the hull as a woven lattice of light hugging her side, as bright as the
     * section is charged; a sweep while the emitters spread over it, an amber beat while a hit holds its restoring, a
     * broken red when it has nothing left. A section switched off is not drawn.
     */
    private void drawPlating(Frame frame, SystemsHullDefense defense, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.POLARIZATION);
        if (weight < 0.01) {
            return;
        }
        platingBox(frame);
        AccessibilityConfig accessibility = frame.scene().accessibility();
        for (SystemsHullDefense.Section section : defense.sections()) {
            ShieldRegion region = section.region();
            if (!HullDefensePresentation.lit(section) || !platingShown(frame, region)) {
                continue;
            }
            ModelVector axis = region.outwardAxis();
            double facing = frame.camera().facing(axis.x(), axis.y(), axis.z());
            double light = facing >= 0.0 ? 0.6 + 0.4 * (1.0 - facing) : 0.32;
            int n = axisOf(region);
            int u = (n + 1) % 3;
            int v = (n + 2) % 3;
            double u0 = platingLo[u];
            double v0 = platingLo[v];
            double spanU = platingHi[u] - u0;
            double spanV = platingHi[v] - v0;
            if (spanU <= 0.0 || spanV <= 0.0) {
                continue;
            }
            int sheet = HullDefensePresentation.platingArgb(section, 0.0, frame.seconds(), accessibility);
            platingFill(buffer, frame, region, HoloDraw.fade(sheet, 0.14 * weight * light));
            // Two families of diagonals: a woven lattice, whose step keeps a large hull from turning to a solid sheet.
            double step = Math.max(1.5, Math.max(spanU, spanV) / 14.0);
            double scroll = frame.still() || section.state() != dev.voidcraft.model.hullfield.SectionState.SPREADING
                    ? 0.0 : (frame.seconds() * 2.0) % step;
            for (double c = -spanV + scroll; c < spanU; c += step) {
                double from = Math.max(0.0, -c);
                double to = Math.min(spanV, spanU - c);
                if (from >= to) {
                    continue;
                }
                int argb = HullDefensePresentation.platingArgb(section, c / step, frame.seconds(), accessibility);
                double[] p = onFace(frame, region, u0 + c + from, v0 + from, frame.slot(P));
                double[] q = onFace(frame, region, u0 + c + to, v0 + to, frame.slot(Q));
                HoloDraw.line(buffer, p, q, 0.4, HoloDraw.fade(argb, weight * light));
            }
            for (double c = scroll; c < spanU + spanV; c += step) {
                double from = Math.max(0.0, c - spanU);
                double to = Math.min(spanV, c);
                if (from >= to) {
                    continue;
                }
                int argb = HullDefensePresentation.platingArgb(section, c / step + 0.5, frame.seconds(),
                        accessibility);
                double[] p = onFace(frame, region, u0 + c - from, v0 + from, frame.slot(P));
                double[] q = onFace(frame, region, u0 + c - to, v0 + to, frame.slot(Q));
                HoloDraw.line(buffer, p, q, 0.4, HoloDraw.fade(argb, weight * light));
            }
            // Its rim, so each section reads as its own plate.
            int rim = HoloDraw.fade(sheet | 0xFF000000, 0.55 * weight * light);
            double[] a = onFace(frame, region, u0, v0, frame.slot(RECT));
            double[] b = onFace(frame, region, u0 + spanU, v0, frame.slot(RECT + 1));
            double[] c = onFace(frame, region, u0 + spanU, v0 + spanV, frame.slot(RECT + 2));
            double[] d = onFace(frame, region, u0, v0 + spanV, frame.slot(RECT + 3));
            HoloDraw.line(buffer, a, b, 0.5, rim);
            HoloDraw.line(buffer, b, c, 0.5, rim);
            HoloDraw.line(buffer, c, d, 0.5, rim);
            HoloDraw.line(buffer, d, a, 0.5, rim);
            double[] centre = onFace(frame, region, u0 + spanU / 2.0, v0 + spanV / 2.0, frame.slot(AT));
            marks.add(new Mark(centre[0], centre[1], 1, () -> List.of(
                    TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.tooltip.plating",
                            HullDefensePresentation.sectionName(region), section.chargePermille() / 10)),
                    TacticalConsolePanel.componentOf(ConsoleText.of(SystemsDisplayPresentation.keyOf(
                            "voidcraft.systems.defense.section_state", section.state()))))));
        }
    }

    /** Each working emitter's reach: a ring round it as wide as it reaches, and a pulse running out to it. */
    private void drawReach(Frame frame, SystemsHullDefense defense, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.HULL_FIELDS) * frame.weight(Overlay.POLARIZATION);
        if (weight < 0.01) {
            return;
        }
        int index = 0;
        for (SystemsHullDefense.Emitter emitter : defense.emitters()) {
            index++;
            if (!emitter.online() || emitter.reach() <= 0 || frame.cutAway(emitter.cell().y() + 0.5)) {
                continue;
            }
            double x = emitter.cell().x() + 0.5;
            double y = emitter.cell().y() + 0.5;
            double z = emitter.cell().z() + 0.5;
            ellipse(buffer, frame, x, y, z, emitter.reach(), 0.35,
                    HoloDraw.argb(0.22 * weight, HullDefensePresentation.EMITTER_RGB), 48);
            if (!frame.still() && defense.polarized()) {
                double phase = (frame.seconds() * 0.45 + index * 0.37) % 1.0;
                ellipse(buffer, frame, x, y, z, emitter.reach() * phase, 0.6,
                        HoloDraw.argb(0.5 * (1.0 - phase) * weight, HullDefensePresentation.EMITTER_RGB), 40);
            }
        }
    }

    /**
     * The stealth field's signature ring on the projector's floor: the concealment it buys as an arc closing round her,
     * the engines' load on it against the devices' rating on an outer ring (half way round is the rating), its
     * stability in lit segments, and while it engages or drops, the field's ripple washing out across the floor.
     */
    private void drawSignature(Frame frame, SystemsHullDefense defense, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.STEALTH);
        if (weight < 0.01 || defense.devices().isEmpty() && defense.omittedDevices() == 0) {
            return;
        }
        SystemsHullDefense.Stealth stealth = defense.stealth();
        AccessibilityConfig accessibility = frame.scene().accessibility();
        ModelPoint centre = frame.shape().centre();
        double floor = frame.extent().min().y() - 1.5;
        double radius = frame.reach();
        int rgb = stealth.mode() == StealthMode.CAMOUFLAGE ? HullDefensePresentation.CAMO_RGB
                : HullDefensePresentation.STEALTH_RGB;
        double bow = Math.PI / 2.0;
        ellipse(buffer, frame, centre.x(), floor, centre.z(), radius * 1.04, 0.4, HoloDraw.argb(0.25 * weight, rgb),
                72);
        if (stealth.engaged()) {
            double conceal = stealth.concealmentPermille() / 1_000.0;
            groundArc(buffer, frame, centre.x(), floor, centre.z(), radius * 1.04, bow, bow + 2.0 * Math.PI * conceal,
                    1.4, HoloDraw.argb(0.85 * weight, rgb));
            // Load against the rating: the outer ring, its rating at the half-way tick.
            double load = Math.min(2.0, stealth.loadPermille() / 1_000.0);
            int loadRgb = ConsolePalette.stateArgb(HullDefensePresentation.loadState(stealth.loadPermille()),
                    accessibility) & 0xFFFFFF;
            ellipse(buffer, frame, centre.x(), floor, centre.z(), radius * 1.13, 0.3,
                    HoloDraw.argb(0.18 * weight, loadRgb), 72);
            groundArc(buffer, frame, centre.x(), floor, centre.z(), radius * 1.13, bow, bow + Math.PI * load, 0.9,
                    HoloDraw.argb(0.75 * weight, loadRgb));
            double[] p = project(frame, centre.x() + Math.cos(bow + Math.PI) * radius * 1.09, floor,
                    centre.z() + Math.sin(bow + Math.PI) * radius * 1.09, frame.slot(P));
            double[] q = project(frame, centre.x() + Math.cos(bow + Math.PI) * radius * 1.17, floor,
                    centre.z() + Math.sin(bow + Math.PI) * radius * 1.17, frame.slot(Q));
            HoloDraw.line(buffer, p, q, 0.7, HoloDraw.argb(0.8 * weight, 0xFFFFFF));
            // Stability as lit segments just inside the concealment arc.
            int segments = 24;
            int lit = (int) Math.round(segments * stealth.stabilityPermille() / 1_000.0);
            int stabilityRgb = ConsolePalette.stateArgb(HullDefensePresentation.stabilityState(
                    stealth.stabilityPermille()), accessibility) & 0xFFFFFF;
            for (int segment = 0; segment < segments; segment++) {
                double a0 = bow + 2.0 * Math.PI * segment / segments + 0.03;
                double a1 = bow + 2.0 * Math.PI * (segment + 1) / segments - 0.03;
                groundArc(buffer, frame, centre.x(), floor, centre.z(), radius * 0.97, a0, a1, 0.8,
                        HoloDraw.argb((segment < lit ? 0.7 : 0.08) * weight, stabilityRgb));
            }
        }
        boolean moving = stealth.phase() == StealthPhase.ENGAGING || stealth.phase() == StealthPhase.DISENGAGING
                || stealth.phase() == StealthPhase.SHIELDS_DROPPING;
        if (moving && !frame.still()) {
            for (int wave = 0; wave < 3; wave++) {
                double phase = (frame.seconds() * 0.7 + wave / 3.0) % 1.0;
                double r = radius * (stealth.phase() == StealthPhase.DISENGAGING ? 1.2 - phase : 0.2 + phase);
                ellipse(buffer, frame, centre.x(), centre.y(), centre.z(), Math.max(0.5, r), 0.6,
                        HoloDraw.argb(0.45 * (1.0 - phase) * weight, rgb), 64);
            }
        }
    }

    /** Every breach field: a glowing pane over the hole it holds, as bright as it is whole; red when shot down. */
    private void drawBreachFields(Frame frame, SystemsHullDefense defense, BufferBuilder buffer) {
        double weight = frame.weight(Overlay.HULL_FIELDS);
        if (weight < 0.01) {
            return;
        }
        AccessibilityConfig accessibility = frame.scene().accessibility();
        for (SystemsHullDefense.Field field : defense.fields()) {
            if (field.bounds().isEmpty() || frame.cutAway(field.bounds().get().min().y())) {
                continue;
            }
            BlockRegion box = field.bounds().get();
            int argb = HullDefensePresentation.fieldArgb(field, frame.seconds(), accessibility);
            double inset = -0.08;
            double x0 = box.min().x() + inset;
            double y0 = box.min().y() + inset;
            double z0 = box.min().z() + inset;
            double x1 = box.max().x() + 1 - inset;
            double y1 = Math.min(box.max().y() + 1 - inset, frame.cutY());
            double z1 = box.max().z() + 1 - inset;
            if (field.phase() != BreachFieldPhase.COLLAPSED) {
                boxFaces(buffer, frame, x0, y0, z0, x1, y1, z1, HoloDraw.fade(argb, 0.3 * weight));
            }
            boxEdges(buffer, frame, x0, y0, z0, x1, y1, z1, HoloDraw.fade(argb | 0xFF000000, 0.9 * weight));
            double[] at = project(frame, (x0 + x1) / 2.0, (y0 + y1) / 2.0, (z0 + z1) / 2.0, frame.slot(AT));
            if (field.phase() != BreachFieldPhase.COLLAPSED) {
                double beat = frame.still() ? 1.0 : 0.8 + 0.2 * Math.sin(frame.seconds() * 4.0 + field.id());
                HoloDraw.glow(buffer, at, 6.0 * beat, HoloDraw.fade(argb, 0.5 * weight), HoloDraw.fade(argb, 0.0));
            }
            marks.add(new Mark(at[0], at[1], 3, () -> List.of(
                    TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.tooltip.field", field.id(),
                            HullDefensePresentation.fieldPhaseName(field.phase()), field.cells())),
                    TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.tooltip.field_integrity",
                            field.integrityPermille() / 10)))));
        }
    }

    /** Each emitter: a bright core with rings turning round it, heat closing a gauge, red and crossed when tripped. */
    private void drawEmitters(Frame frame, SystemsHullDefense defense, BufferBuilder buffer) {
        double weight = Math.max(frame.weight(Overlay.HULL_FIELDS), 0.0);
        if (weight < 0.01) {
            return;
        }
        AccessibilityConfig accessibility = frame.scene().accessibility();
        double size = Math.max(2.5, Math.min(6.0, frame.camera().scale() * 0.7));
        for (SystemsHullDefense.Emitter emitter : defense.emitters()) {
            if (frame.cutAway(emitter.cell().y() + 0.5)) {
                continue;
            }
            double[] at = project(frame, emitter.cell().x() + 0.5, emitter.cell().y() + 0.5,
                    emitter.cell().z() + 0.5, frame.slot(AT));
            ConsoleState state = HullDefensePresentation.emitterState(emitter);
            int rgb = state == ConsoleState.NORMAL ? HullDefensePresentation.EMITTER_RGB
                    : ConsolePalette.stateArgb(state, accessibility) & 0xFFFFFF;
            double heat = Math.min(1.0, emitter.heatPermille() / 1_000.0);
            if (emitter.online()) {
                double spin = frame.still() ? 0.0 : frame.seconds() * (defense.polarized() ? 2.4 : 0.8);
                HoloDraw.glow(buffer, at, size * 2.6, HoloDraw.argb(0.45 * weight, rgb), HoloDraw.argb(0.0, rgb));
                HoloDraw.arc(buffer, at, size * 1.9, spin, spin + 2.2, 0.55, HoloDraw.argb(0.85 * weight, rgb));
                HoloDraw.arc(buffer, at, size * 1.9, spin + Math.PI, spin + Math.PI + 2.2, 0.55,
                        HoloDraw.argb(0.85 * weight, rgb));
                HoloDraw.arc(buffer, at, size * 2.7, -spin * 0.7, -spin * 0.7 + 1.2, 0.45,
                        HoloDraw.argb(0.55 * weight, rgb));
            } else {
                double flash = !emitter.tripped() || frame.steady() || frame.still() ? 1.0
                        : 0.5 + 0.5 * Math.sin(frame.seconds() * 7.0);
                HoloDraw.circle(buffer, at, size * 1.9, 0.6, HoloDraw.argb(0.8 * flash * weight, rgb));
                if (emitter.tripped()) {
                    int cross = HoloDraw.argb(0.9 * flash * weight, rgb);
                    double s = size * 1.2;
                    HoloDraw.line(buffer, at[0] - s, at[1] - s, at[2], at[0] + s, at[1] + s, at[2], 0.6, cross,
                            cross);
                    HoloDraw.line(buffer, at[0] - s, at[1] + s, at[2], at[0] + s, at[1] - s, at[2], 0.6, cross,
                            cross);
                }
            }
            if (heat > 0.0) {
                HoloDraw.arc(buffer, at, size * 3.4, -Math.PI / 2.0, -Math.PI / 2.0 + 2.0 * Math.PI * heat, 0.6,
                        HoloDraw.argb(0.6 * weight, heat >= 0.6 ? 0xFFB030 : rgb));
            }
            HoloDraw.diamond(buffer, at, size * 0.9, HoloDraw.argb(weight, rgb));
            marks.add(new Mark(at[0], at[1], 3, () -> List.of(
                    TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.tooltip.emitter",
                            HullDefensePresentation.gradeName(emitter.grade()))),
                    TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.tooltip.emitter_state",
                            HullDefensePresentation.emitterWord(emitter), Math.min(999, emitter.heatPermille() / 10),
                            emitter.reach(), emitter.fields())))));
        }
    }

    /** Each cloaking device: a violet core whose halo opens out while the field hides her. */
    private void drawDevices(Frame frame, SystemsHullDefense defense, BufferBuilder buffer) {
        double weight = Math.max(frame.weight(Overlay.HULL_FIELDS), frame.weight(Overlay.STEALTH));
        if (weight < 0.01) {
            return;
        }
        AccessibilityConfig accessibility = frame.scene().accessibility();
        SystemsHullDefense.Stealth stealth = defense.stealth();
        double size = Math.max(2.5, Math.min(6.0, frame.camera().scale() * 0.7));
        for (SystemsHullDefense.Device device : defense.devices()) {
            if (frame.cutAway(device.cell().y() + 0.5)) {
                continue;
            }
            double[] at = project(frame, device.cell().x() + 0.5, device.cell().y() + 0.5, device.cell().z() + 0.5,
                    frame.slot(AT));
            int rgb = device.tripped() ? ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility) & 0xFFFFFF
                    : !device.online() ? 0x707884
                    : stealth.mode() == StealthMode.CAMOUFLAGE ? HullDefensePresentation.CAMO_RGB
                    : HullDefensePresentation.STEALTH_RGB;
            double spin = frame.still() ? 0.0 : frame.seconds() * (stealth.engaged() ? 3.0 : 0.6);
            if (device.online() && stealth.engaged()) {
                double breathe = frame.still() ? 1.0 : 0.8 + 0.2 * Math.sin(frame.seconds() * 2.5);
                HoloDraw.glow(buffer, at, size * 4.2 * breathe, HoloDraw.argb(0.4 * weight, rgb),
                        HoloDraw.argb(0.0, rgb));
            }
            for (int dash = 0; dash < 3; dash++) {
                double a = spin + dash * 2.0 * Math.PI / 3.0;
                HoloDraw.arc(buffer, at, size * 2.0, a, a + 1.2, 0.5, HoloDraw.argb(0.8 * weight, rgb));
                HoloDraw.arc(buffer, at, size * 2.8, -a, -a + 0.6, 0.4, HoloDraw.argb(0.5 * weight, rgb));
            }
            HoloDraw.diamond(buffer, at, size * 0.9, HoloDraw.argb(weight, rgb));
            marks.add(new Mark(at[0], at[1], 3, () -> List.of(
                    TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.tooltip.device",
                            HullDefensePresentation.gradeName(device.grade()))),
                    TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.tooltip.device_state",
                            ConsoleText.of(device.tripped() ? "screen.voidcraft.defense.emitter.tripped"
                                    : device.online() ? "screen.voidcraft.defense.emitter.online"
                                            : "screen.voidcraft.defense.emitter.offline"),
                            Math.min(999, device.heatPermille() / 10))))));
        }
    }

    /** An arc on a horizontal circle, from one angle to another, in segments. */
    private static void groundArc(BufferBuilder buffer, Frame frame, double cx, double y, double cz, double radius,
            double from, double to, double halfWidth, int argb) {
        if (to <= from) {
            return;
        }
        int steps = Math.max(2, (int) Math.ceil((to - from) / 0.08));
        double[] p = frame.slot(P);
        double[] q = frame.slot(Q);
        for (int i = 0; i < steps; i++) {
            double a0 = from + (to - from) * i / steps;
            double a1 = from + (to - from) * (i + 1) / steps;
            project(frame, cx + Math.cos(a0) * radius, y, cz + Math.sin(a0) * radius, p);
            project(frame, cx + Math.cos(a1) * radius, y, cz + Math.sin(a1) * radius, q);
            HoloDraw.line(buffer, p, q, halfWidth, argb);
        }
    }

    /** Each section's charge on its side, a downed field's countdown by it, and the signature ring's reading. */
    private void drawDefenseLabels(GuiGraphics graphics, Font font, Frame frame, SystemsHullDefense defense) {
        AccessibilityConfig accessibility = frame.scene().accessibility();
        double plating = frame.weight(Overlay.POLARIZATION);
        if (plating > 0.5) {
            platingBox(frame);
            for (SystemsHullDefense.Section section : defense.sections()) {
                if (!HullDefensePresentation.lit(section) || !platingShown(frame, section.region())
                        || platingCalledOut(frame, section.region())) {
                    continue;
                }
                double[] at = platingAnchor(frame, section.region());
                ConsoleState state = HullDefensePresentation.sectionState(section);
                int colour = state == ConsoleState.NORMAL ? 0xFF000000 | HullDefensePresentation.PLATING_RGB
                        : ConsolePalette.stateArgb(state, accessibility);
                tag(graphics, font, TacticalConsolePanel.componentOf(ConsoleText.of(
                        "voidcraft.systems.defense.section_label", HullDefensePresentation.sectionName(
                                section.region()), section.chargePermille() / 10)), at[0], at[1], colour,
                        (plating - 0.5) / 0.5, frame);
            }
        }
        double fields = frame.weight(Overlay.HULL_FIELDS);
        if (fields > 0.5) {
            for (SystemsHullDefense.Field field : defense.fields()) {
                if (field.phase() != BreachFieldPhase.COLLAPSED || field.recoverSeconds() <= 0
                        || field.bounds().isEmpty()) {
                    continue;
                }
                BlockRegion box = field.bounds().get();
                double[] at = project(frame, (box.min().x() + box.max().x() + 1) / 2.0, box.max().y() + 1.5,
                        (box.min().z() + box.max().z() + 1) / 2.0, frame.slot(AT));
                tag(graphics, font, Component.translatable("voidcraft.systems.defense.field_back",
                        field.recoverSeconds()), at[0], at[1] - 10.0,
                        ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility), (fields - 0.5) / 0.5, frame);
            }
        }
        double stealth = frame.weight(Overlay.STEALTH);
        if (stealth > 0.6 && (!defense.devices().isEmpty() || defense.omittedDevices() > 0)) {
            ModelPoint centre = frame.shape().centre();
            double[] at = project(frame, centre.x(), frame.extent().min().y() - 1.5,
                    centre.z() - frame.reach() * 1.24, frame.slot(AT));
            SystemsHullDefense.Stealth field = defense.stealth();
            Component text = field.engaged()
                    ? TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.defense.ring",
                            HullDefensePresentation.modeName(field.mode()), field.concealmentPermille() / 10,
                            field.stabilityPermille() / 10))
                    : TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.defense.ring_idle"));
            int colour = field.engaged() && HullDefensePresentation.stealthState(field) != ConsoleState.NORMAL
                    ? ConsolePalette.stateArgb(HullDefensePresentation.stealthState(field), accessibility)
                    : 0xFF000000 | (field.mode() == StealthMode.CAMOUFLAGE ? HullDefensePresentation.CAMO_RGB
                            : HullDefensePresentation.STEALTH_RGB);
            tag(graphics, font, text, at[0], at[1], colour, (stealth - 0.6) / 0.4, frame);
        }
    }

    private static boolean platingCalledOut(Frame frame, ShieldRegion region) {
        for (SystemsDisplayCallouts.Callout callout : frame.scene().callouts()) {
            if (callout.face().isPresent() && callout.face().get() == region
                    && SystemsDisplayCallouts.isPlating(callout.kind())) {
                return true;
            }
        }
        return false;
    }

    // ---------------------------------------------------------------------------------------------
    // Words on the hologram, in ordinary blending and no depth.

    /** Each face's charge on the face, each room's pressure in the room, each core's output by it. */
    private void drawLabels(GuiGraphics graphics, Font font, Frame frame, ShipSystemsProjection projection) {
        double faces = frame.weight(Overlay.SHIELD_LABELS);
        if (faces > 0.05) {
            for (int index = 0; index < projection.shields().size(); index++) {
                SystemsShieldFace face = projection.shields().get(index);
                if (calledOut(frame, face.region())) {
                    // Its callout already names it, with a line to it; one label a face.
                    continue;
                }
                double[] at = anchorOf(frame, face.region());
                ConsoleText region = ConsoleText.of(SystemsDisplayPresentation.regionKey(face.region()));
                int shown = shownOf(frame, projection, index);
                ConsoleText text = face.collapsed() ? ConsoleText.of("voidcraft.systems.face.down", region)
                        : !face.enabled() ? ConsoleText.of("voidcraft.systems.face.off", region)
                        : ConsoleText.of("voidcraft.systems.face", region, shown / 10);
                ConsoleState state = face.collapsed() ? ConsoleState.CRITICAL : !face.enabled() ? ConsoleState.DISABLED
                        : SystemsDisplayPresentation.chargeState(shown);
                int colour = state == ConsoleState.NORMAL ? 0xFF000000 | frame.scene().bubbleRgb()
                        : ConsolePalette.stateArgb(state, frame.scene().accessibility());
                tag(graphics, font, TacticalConsolePanel.componentOf(text), at[0], at[1], colour, faces, frame);
            }
        }
        double rooms = frame.weight(Overlay.ROOM_LABELS);
        if (rooms > 0.05) {
            int shown = 0;
            for (SystemsCompartmentRow room : projection.compartments()) {
                if (room.bounds().isEmpty() || shown >= 8 || frame.cutAway(room.bounds().get().min().y())) {
                    continue;
                }
                shown++;
                BlockRegion box = room.bounds().get();
                double[] at = project(frame, (box.min().x() + box.max().x() + 1) / 2.0,
                        (box.min().y() + Math.min(box.max().y() + 1, frame.cutY())) / 2.0,
                        (box.min().z() + box.max().z() + 1) / 2.0, frame.slot(AT));
                Air air = SystemsDisplayPresentation.airOf(room);
                int colour = air == Air.BREATHABLE ? ConsolePalette.TEXT_PRIMARY
                        : ConsolePalette.stateArgb(SystemsDisplayPresentation.airState(air),
                                frame.scene().accessibility());
                tag(graphics, font, Component.translatable("voidcraft.systems.room_label",
                        Math.round(room.pressurePascals() / 100.0) / 10.0), at[0], at[1], colour, rooms, frame);
            }
        }
        double cores = frame.weight(Overlay.POWER_FLOW) * frame.weight(Overlay.REACTORS);
        if (cores > 0.5) {
            for (SystemsReactorRow reactor : projection.reactors()) {
                double[] at = project(frame, reactor.cell().x() + 0.5, reactor.cell().y() + 0.5,
                        reactor.cell().z() + 0.5, frame.slot(AT));
                Component text = reactor.mode() == ReactorMode.RUNNING
                        ? Component.translatable("voidcraft.systems.reactor_label", reactor.utilizedPermille() / 10)
                        : Component.translatable(SystemsDisplayPresentation.keyOf("voidcraft.engineering.mode",
                                reactor.mode()));
                tag(graphics, font, text, at[0], at[1] + 22.0, ConsolePalette.TEXT_PRIMARY, cores, frame);
            }
        }
    }

    /** Each contact's bearing beside it on the plan. */
    private void drawContactLabels(GuiGraphics graphics, Font font, Frame frame) {
        double weight = frame.weight(Overlay.CONTACTS);
        if (weight < 0.7 || frame.scene().contacts().isEmpty()) {
            return;
        }
        ModelPoint centre = frame.shape().centre();
        double radius = frame.reach();
        for (ContactMark contact : frame.scene().contacts()) {
            double heading = Math.atan2(contact.localZ(), contact.localX());
            double reach = radius * (RING_OUTER + 0.12);
            double[] at = project(frame, centre.x() + Math.cos(heading) * reach, centre.y(),
                    centre.z() + Math.sin(heading) * reach, frame.slot(AT));
            tag(graphics, font, Component.translatable("voidcraft.systems.bearing", contact.bearingDegrees()), at[0],
                    at[1], contact.argb() | 0xFF000000, (weight - 0.7) / 0.3, frame);
        }
        double[] bow = project(frame, centre.x(), centre.y(), centre.z() + radius * (RING_OUTER + 0.2),
                frame.slot(BOW));
        tag(graphics, font, Component.translatable("voidcraft.systems.bow"), bow[0], bow[1], 0xFF000000 | RING_RGB,
                (weight - 0.7) / 0.3, frame);
    }

    private static boolean calledOut(Frame frame, ShieldRegion region) {
        for (SystemsDisplayCallouts.Callout callout : frame.scene().callouts()) {
            if (callout.face().isPresent() && callout.face().get() == region
                    && !SystemsDisplayCallouts.isPlating(callout.kind())) {
                return true;
            }
        }
        return false;
    }

    /**
     * A small label centred on a point, on a dark back so it reads over the hologram. A label that would
     * overlap one already drawn this frame — or a callout's label, or the footer's words — is left out:
     * the first drawn, most important, wins.
     */
    private void tag(GuiGraphics graphics, Font font, Component text, double x, double y, int colour,
            double strength, Frame frame) {
        double clamped = Math.max(0.0, Math.min(1.0, strength));
        int alpha = (int) Math.round(255 * clamped);
        // The font treats an alpha below four as opaque; a label that faint is simply not drawn.
        if (alpha < 16) {
            return;
        }
        int width = inked(font.width(text));
        int left = (int) Math.round(x - width / 2.0);
        int top = (int) Math.round(y - 4.0 * ink);
        Rect stage = frame.stage();
        left = Math.max(stage.x() + 1, Math.min(stage.right() - width - 1, left));
        top = Math.max(stage.y() + 1, Math.min(stage.bottom() - inked(10), top));
        int[] box = {left - 2, top - 1, left + width + 2, top + inked(9)};
        for (int[] other : tags) {
            if (box[0] < other[2] && other[0] < box[2] && box[1] < other[3] && other[1] < box[3]) {
                return;
            }
        }
        tags.add(box);
        graphics.fill(box[0], box[1], box[2], box[3], HoloDraw.fade(LABEL_BACK, clamped));
        write(graphics, font, text, left, top, (alpha << 24) | (colour & 0xFFFFFF));
    }

    /**
     * Writes the labels on the ship at a size of the console's own, for one that keeps its size when the game's GUI
     * scale changes, and gives the pinned alerts room for the longest of them.
     *
     * @param size the size against the game's font, 1 for the font's own
     */
    void writeLabelsAt(double size) {
        ink = size;
        roomy = true;
    }

    /**
     * Keeps the top of the stage clear of the ship's labels and pinned alerts, for a console that writes there.
     *
     * @param pixels how much of it, GUI pixels, 0 for none
     */
    void keepTop(int pixels) {
        head = Math.max(0, pixels);
    }

    /** @return that many of the font's own pixels at the size the labels are written */
    private int inked(int pixels) {
        return (int) Math.ceil(pixels * ink);
    }

    private void write(GuiGraphics graphics, Font font, Component text, int x, int y, int argb) {
        if (ink == 1.0) {
            graphics.drawString(font, text, x, y, argb, false);
            return;
        }
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0.0f);
        graphics.pose().scale((float) ink, (float) ink, 1.0f);
        graphics.drawString(font, text, 0, 0, argb, false);
        graphics.pose().popPose();
    }

    /**
     * Where the alerts pinned to the ship go: a label in each margin of the stage above the footer, each
     * kept as a box the other labels must stay clear of.
     */
    private List<CalloutBox> layoutCallouts(Font font, Frame frame) {
        List<SystemsDisplayCallouts.Callout> callouts = frame.scene().callouts();
        if (callouts.isEmpty()) {
            return List.of();
        }
        Rect stage = frame.stage();
        List<CalloutLayout.Anchor> anchors = new ArrayList<>();
        List<double[]> points = new ArrayList<>();
        for (SystemsDisplayCallouts.Callout callout : callouts) {
            double[] at = callout.face().isPresent()
                    ? SystemsDisplayCallouts.isPlating(callout.kind()) ? platingAnchor(frame, callout.face().get())
                            : anchorOf(frame, callout.face().get())
                    : project(frame, callout.x(), callout.y(), callout.z(), new double[3]);
            points.add(at);
            anchors.add(new CalloutLayout.Anchor(at[0], at[1]));
        }
        int row = inked(12);
        int bottom = Math.min(stage.bottom() - 4, frame.scene().reserveTop() - 2);
        List<CalloutLayout.Placed> placed = CalloutLayout.place(anchors, stage.x() + stage.width() / 2.0,
                stage.y() + 4 + head, bottom, row);
        int maxWidth = roomy ? Math.max(60, stage.width() * 2 / 5) : Math.max(60, Math.min(150, stage.width() / 3));
        List<CalloutBox> boxes = new ArrayList<>();
        for (CalloutLayout.Placed place : placed) {
            SystemsDisplayCallouts.Callout callout = callouts.get(place.index());
            Component text = fit(font, TacticalConsolePanel.componentOf(callout.text()),
                    (int) (maxWidth / ink) - 10);
            int width = inked(font.width(text) + 10);
            int x = place.left() ? stage.x() + 4 : stage.right() - 4 - width;
            int colour = ConsolePalette.stateArgb(callout.state(), frame.scene().accessibility());
            boxes.add(new CalloutBox(text, x, place.y(), width, colour, place.left(), points.get(place.index())));
            tags.add(new int[] {x, place.y(), x + width, place.y() + row});
        }
        return boxes;
    }

    /**
     * The alerts pinned to the ship: a label in each margin of the stage, a leader line from it to the
     * place it names, and a ring there pulsing in the alert's colour.
     */
    private void drawCallouts(GuiGraphics graphics, Font font, Frame frame, List<CalloutBox> boxes) {
        if (boxes.isEmpty()) {
            return;
        }
        int row = inked(12);
        HoloDraw.normal();
        BufferBuilder buffer = HoloDraw.begin();
        for (CalloutBox box : boxes) {
            double[] at = box.at();
            int colour = box.colour();
            double edgeX = box.left() ? box.x() + box.width() : box.x();
            double elbowX = box.left() ? edgeX + 8 : edgeX - 8;
            double midY = box.y() + row / 2.0;
            HoloDraw.line(buffer, frame.pose(), edgeX, midY, elbowX, midY, 0.5, HoloDraw.fade(colour, 0.85));
            HoloDraw.line(buffer, frame.pose(), elbowX, midY, at[0], at[1], 0.5, HoloDraw.fade(colour, 0.85),
                    HoloDraw.fade(colour, 0.5));
            double pulse = frame.still() || frame.steady() ? 0.5 : (frame.seconds() * 1.2) % 1.0;
            HoloDraw.circle(buffer, frame.pose(), at[0], at[1], 3.0 + 3.0 * pulse, 0.5,
                    HoloDraw.fade(colour, 1.0 - pulse * 0.8));
            HoloDraw.diamond(buffer, frame.pose(), at[0], at[1], 1.6, colour);
            HoloDraw.quad(buffer, frame.pose(), box.x(), box.y(), box.x() + box.width(), box.y() + row, LABEL_BACK);
            HoloDraw.quad(buffer, frame.pose(), box.left() ? box.x() : box.x() + box.width() - 2, box.y(),
                    box.left() ? box.x() + 2 : box.x() + box.width(), box.y() + row, colour);
        }
        HoloDraw.end();
        for (CalloutBox box : boxes) {
            write(graphics, font, box.text(), box.x() + inked(5), box.y() + inked(2), ConsolePalette.TEXT_PRIMARY);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Geometry helpers.

    private static double[] project(Frame frame, double x, double y, double z, double[] out) {
        frame.camera().project(x, y, z, out, 0);
        return out;
    }

    private static double[] anchorOf(Frame frame, ShieldRegion region) {
        ModelVector axis = region.outwardAxis();
        ModelPoint centre = frame.shape().centre();
        ModelVector radii = frame.shape().radii();
        return project(frame, centre.x() + axis.x() * radii.x(), centre.y() + axis.y() * radii.y(),
                centre.z() + axis.z() * radii.z(), new double[3]);
    }

    private static int shownOf(Frame frame, ShipSystemsProjection projection, int index) {
        int[] shown = frame.scene().shownCharges();
        return shown != null && index < shown.length ? shown[index] : projection.shields().get(index).chargePermille();
    }

    private static void ellipse(BufferBuilder buffer, Frame frame, double cx, double y, double cz, double radius,
            double halfWidth, int argb, int steps) {
        double[] p = frame.slot(P);
        double[] q = frame.slot(Q);
        for (int i = 0; i < steps; i++) {
            double a0 = 2.0 * Math.PI * i / steps;
            double a1 = 2.0 * Math.PI * (i + 1) / steps;
            project(frame, cx + Math.cos(a0) * radius, y, cz + Math.sin(a0) * radius, p);
            project(frame, cx + Math.cos(a1) * radius, y, cz + Math.sin(a1) * radius, q);
            HoloDraw.line(buffer, p, q, halfWidth, argb);
        }
    }

    private static void boxFaces(BufferBuilder buffer, Frame frame, double x0, double y0, double z0, double x1,
            double y1, double z1, int argb) {
        corners(frame, x0, y0, z0, x1, y1, z1);
        for (int[] q : BOX_QUADS) {
            for (int corner : q) {
                HoloDraw.vertex(buffer, frame.slot(CORNER + corner), argb);
            }
        }
    }

    private static void boxEdges(BufferBuilder buffer, Frame frame, double x0, double y0, double z0, double x1,
            double y1, double z1, int argb) {
        corners(frame, x0, y0, z0, x1, y1, z1);
        for (int[] e : BOX_EDGES) {
            HoloDraw.line(buffer, frame.slot(CORNER + e[0]), frame.slot(CORNER + e[1]), 0.35, argb);
        }
    }

    /** Projects a box's eight corners into the frame's corner slots. */
    private static void corners(Frame frame, double x0, double y0, double z0, double x1, double y1, double z1) {
        project(frame, x0, y0, z0, frame.slot(CORNER));
        project(frame, x1, y0, z0, frame.slot(CORNER + 1));
        project(frame, x1, y0, z1, frame.slot(CORNER + 2));
        project(frame, x0, y0, z1, frame.slot(CORNER + 3));
        project(frame, x0, y1, z0, frame.slot(CORNER + 4));
        project(frame, x1, y1, z0, frame.slot(CORNER + 5));
        project(frame, x1, y1, z1, frame.slot(CORNER + 6));
        project(frame, x0, y1, z1, frame.slot(CORNER + 7));
    }

    private static void rectangle(BufferBuilder buffer, Frame frame, double x0, double y, double z0, double x1,
            double z1, int argb) {
        HoloDraw.vertex(buffer, project(frame, x0, y, z0, frame.slot(RECT)), argb);
        HoloDraw.vertex(buffer, project(frame, x1, y, z0, frame.slot(RECT + 1)), argb);
        HoloDraw.vertex(buffer, project(frame, x1, y, z1, frame.slot(RECT + 2)), argb);
        HoloDraw.vertex(buffer, project(frame, x0, y, z1, frame.slot(RECT + 3)), argb);
    }

    // ---------------------------------------------------------------------------------------------
    // Tooltips.

    private static List<Component> componentLines(
            ShipSystemsProjection projection, SystemsComponentRow row, SystemsReactorRow reactor) {
        List<Component> lines = new ArrayList<>();
        Condition condition = SystemsDisplayPresentation.conditionOf(row);
        lines.add(Component.translatable(SystemsDisplayPresentation.typeKey(projection.typeOf(row))));
        lines.add(Component.translatable("voidcraft.systems.tooltip.health", row.healthPermille() / 10)
                .append(" ").append(Component.translatable(condition.key())));
        row.power().ifPresent(feed -> lines.add(feed.fed()
                ? Component.translatable("voidcraft.systems.tooltip.power", feed.servedPermille() / 10,
                        component(SystemsDisplayPresentation.watts(feed.demandWatts())))
                : Component.translatable("voidcraft.systems.tooltip.shed", feed.servedPermille() / 10,
                        component(SystemsDisplayPresentation.watts(feed.demandWatts())),
                        Component.translatable(SystemsDisplayPresentation.keyOf("voidcraft.systems.shed",
                                feed.shed())))));
        if (reactor != null) {
            lines.addAll(reactorLines(reactor));
        }
        return lines;
    }

    private static List<Component> reactorLines(SystemsReactorRow reactor) {
        return List.of(TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.reactor",
                ConsoleText.of(SystemsDisplayPresentation.keyOf("voidcraft.engineering.mode", reactor.mode())),
                reactor.utilizedPermille() / 10, Math.min(999, reactor.heatPermille() / 10))));
    }

    private static Component component(ConsoleText text) {
        return TacticalConsolePanel.componentOf(text);
    }

    /** The text cut to a width, with an ellipsis where it was cut. */
    static Component fit(Font font, Component text, int width) {
        if (font.width(text) <= width) {
            return text;
        }
        String ellipsis = "…";
        FormattedText head = font.substrByWidth(text, Math.max(0, width - font.width(ellipsis)));
        return Component.literal(head.getString() + ellipsis);
    }
}
