package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.vertex.BufferBuilder;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.CalloutLayout;
import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.PowerFlowNetwork;
import dev.voidcraft.client.schematic.SchematicMesh;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.SchematicProjection;
import dev.voidcraft.client.schematic.SchematicVoxels;
import dev.voidcraft.client.schematic.ShieldWireframe;
import dev.voidcraft.client.schematic.SystemsDisplayCallouts;
import dev.voidcraft.client.schematic.SystemsDisplayChanges;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Air;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsCompartmentRow;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsHullDamage;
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
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import org.joml.Matrix4f;

/**
 * The Master Systems Display's hologram: the ship's own blocks as projected light, turning over a
 * projector ring, with every overlay of the Captain's systems feed drawn onto it where it happens —
 * the shield field face by face in the crew's colour, power running out from every live source down
 * every conduit, reactors turning with their output, each mount's bearing, rooms filled to their
 * pressure and venting where they are breached, hit blocks glowing by how badly, contacts on a sensor
 * ring — and the alerts that matter pinned to the places they are about. How strongly each overlay is
 * drawn is the mode's ({@link DisplayTransition}); what it says is always the server's.
 *
 * <p><b>Its cost is bounded, not merely its scan.</b> The hull is read from the blocks the client
 * already holds for the ship, a bounded number of cells a frame ({@link #SCAN_BUDGET}) so a large hull
 * never costs one frame a hitch, into a dense grid ({@link SchematicVoxels}), and its skin is built
 * with at most {@link SchematicMesh#MAX_FACES} faces, from coarser cells when the blocks' own faces
 * would be more. Each frame projects those faces without allocating and draws them additively, which
 * needs no depth sort. Every other mark is bounded by the projection's own ceilings.
 *
 * <p>Every mark that can be pointed at is remembered for the frame with where it landed, so the screen
 * can name what is under the mouse ({@link #hoverAt}).
 */
final class ShipSchematicView {

    /** Cells of the hull read from the world per frame. */
    static final int SCAN_BUDGET = 16_384;

    /** A hull this small is read in one frame the first time it is seen. */
    static final int FIRST_SCAN_CELLS = 65_536;

    /** How often the hull is read again, in game ticks. */
    static final long RESCAN_TICKS = 40;

    /** How long a change lights up the hologram, seconds. */
    static final double FLASH_SECONDS = 1.6;

    /** The most mounts and arrays whose bearing is drawn. */
    static final int MAX_AIMS = 256;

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

    private static final BlockFacing[] SIDES = BlockFacing.values();
    private static final SchematicPalette.Family[] FAMILIES = SchematicPalette.Family.values();

    /** Which system each block is, remembered per block type: the render thread asks it every scan. */
    private static final Map<Block, SchematicPalette.Family> FAMILY_OF = new IdentityHashMap<>();

    /** How far the hull shown is from the blocks. */
    enum Status {
        /** Drawn from every block. */
        READY,
        /** Not read yet; the overlays are drawn without it. */
        SCANNING,
        /** Drawn from coarser cells to stay inside the face budget. */
        COARSE,
        /** Larger than the scan reads; the overlays are drawn without it. */
        TOO_LARGE
    }

    private long shipId = Long.MIN_VALUE;
    private BlockRegion extent;
    private SchematicMesh.Hull hull;
    private List<ShieldWireframe.Segment> wire = List.of();
    private List<Aim> aims = List.of();
    private Set<BlockCell> powerCells = Set.of();
    private long scannedAtTick = Long.MIN_VALUE;
    private boolean tooLarge;

    private SchematicVoxels scanning;
    private SchematicVoxels scanned;
    private int scanIndex;
    private List<Aim> scanAims;
    private Set<BlockCell> scanPower;
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();

    private PowerFlowNetwork flow = PowerFlowNetwork.EMPTY;
    private SchematicMesh.Hull flowHull;
    private ShipSystemsProjection flowProjection;
    private ShipSystemsProjection indexed;
    private Map<BlockCell, SystemsComponentRow> componentAt = Map.of();
    private Map<BlockCell, SystemsReactorRow> reactorAt = Map.of();

    private final ArrayDeque<LiveFlash> flashes = new ArrayDeque<>();
    private final List<Mark> marks = new ArrayList<>();
    private final List<int[]> tags = new ArrayList<>();
    private final double[] point = new double[3];
    private final double[][] scratch = new double[SCRATCH_SLOTS][3];
    private final double[][] capCorners = new double[4][3];
    private final double[] capFacing = new double[4];

    /** A mount or array and the way it faces. */
    private record Aim(BlockCell cell, BlockFacing facing, SchematicPalette.Family family) {
    }

    private record LiveFlash(SystemsDisplayChanges.Flash flash, double started) {
    }

    /** One mark the mouse can point at: where it landed and what it names. */
    private record Mark(double x, double y, int priority, Supplier<List<Component>> lines) {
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
     */
    record Scene(Optional<ShipSystemsProjection> systems, int[] shownCharges, int bubbleRgb, List<ContactMark> contacts,
            double seconds, DisplayTransition view, AccessibilityConfig accessibility,
            List<SystemsDisplayCallouts.Callout> callouts) {
    }

    /** What one frame draws with: the projection, the bubble, and the scene. */
    private record Frame(Matrix4f pose, SchematicProjection view, ShieldBubbleShape shape, double reach, Scene scene,
            Rect stage, double[][] scratch) {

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
        tags.clear();
        ClientLevel level = client.level;
        if (level == null || stage.width() <= 0 || stage.height() <= 0) {
            return false;
        }
        advanceScan(level, ship);
        if (extent == null) {
            return false;
        }
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(extent, ShieldFieldGeometry.standard());
        ShieldBubbleShape shape = ShieldBubbleShape.around(field);
        ModelVector radii = shape.radii();
        double reach = Math.max(radii.x(), radii.z());
        double fit = scene.view().fitRadius();
        // The bubble is round in plan at every turn, so the rotation-proof fit hugs its circle rather
        // than the square around it.
        ModelVector half = new ModelVector(reach * fit / Math.sqrt(2.0), radii.y() * Math.min(1.0, fit),
                reach * fit / Math.sqrt(2.0));
        SchematicProjection view = new SchematicProjection(shape.centre(), half, stage.x(), stage.y(), stage.width(),
                stage.height(), scene.view().yaw(), scene.view().pitch());
        Frame frame = new Frame(graphics.pose().last().pose(), view, shape, reach, scene, stage, scratch);
        index(scene.systems());
        pruneFlashes(scene.seconds());

        graphics.enableScissor(viewport.x(), viewport.y(), viewport.right(), viewport.bottom());
        try {
            HoloDraw.additive();
            drawBackdrop(frame, viewport);
            drawProjector(frame);
            drawRing(frame);
            scene.systems().ifPresent(projection -> drawShields(frame, projection));
            drawHull(frame);
            if (scene.systems().isPresent()) {
                ShipSystemsProjection projection = scene.systems().get();
                drawFlow(frame, projection);
                drawRooms(frame, projection);
                drawDamage(frame, projection);
                drawAims(frame);
                drawComponents(frame, projection);
                drawReactors(frame, projection);
                drawBreaches(frame, projection);
            }
            drawFlashes(frame, scene.systems());
            HoloDraw.normal();
            Font font = client.font;
            scene.systems().ifPresent(projection -> drawLabels(graphics, font, frame, projection));
            drawContactLabels(graphics, font, frame);
            drawCallouts(graphics, font, frame);
        } finally {
            HoloDraw.restore();
            graphics.disableScissor();
        }
        return true;
    }

    /** Forgets every mark, for a frame on which the hologram is not drawn. */
    void clear() {
        marks.clear();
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
        if (tooLarge) {
            return Status.TOO_LARGE;
        }
        if (hull == null) {
            return Status.SCANNING;
        }
        return hull.cellSize() > 1 ? Status.COARSE : Status.READY;
    }

    /** @return the edge of the cells the hull is drawn from, 1 when every block has its own faces */
    int cellSize() {
        return hull == null ? 1 : hull.cellSize();
    }

    /**
     * What the mouse is pointing at, when it points at a mark drawn this frame.
     *
     * @param mouseX the mouse's GUI x
     * @param mouseY its GUI y
     * @return the lines naming the nearest mark, most important marks first when two are equally near
     */
    Optional<List<Component>> hoverAt(double mouseX, double mouseY) {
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
        return best == null ? Optional.empty() : Optional.of(best.lines().get());
    }

    // ---------------------------------------------------------------------------------------------
    // The hull, read from the world a bounded number of cells a frame.

    private void advanceScan(ClientLevel level, long ship) {
        long now = level.getGameTime();
        if (ship != shipId) {
            shipId = ship;
            extent = null;
            hull = null;
            wire = List.of();
            aims = List.of();
            powerCells = Set.of();
            scanning = null;
            scanned = null;
            tooLarge = false;
            scannedAtTick = Long.MIN_VALUE;
            flashes.clear();
        }
        if (scanning == null) {
            boolean due = scannedAtTick == Long.MIN_VALUE || now - scannedAtTick >= RESCAN_TICKS || now < scannedAtTick;
            if (!due) {
                return;
            }
            scannedAtTick = now;
            Optional<BlockRegion> region = VsClientShipTransforms.blockExtent(level, ship);
            if (region.isEmpty()) {
                extent = null;
                forgetHull();
                return;
            }
            if (SchematicVoxels.volumeOf(region.get()) > SchematicVoxels.MAX_CELLS) {
                // Too large to read, but not to describe: the bubble, the systems and the contacts are
                // all drawn from the extent and the projection alone. Nothing read from a smaller hull
                // this one used to be may stay on screen.
                useExtent(region.get());
                tooLarge = true;
                forgetHull();
                return;
            }
            tooLarge = false;
            scanning = new SchematicVoxels(region.get());
            scanIndex = 0;
            scanAims = new ArrayList<>();
            scanPower = new HashSet<>();
            if (extent == null) {
                useExtent(region.get());
            }
        }
        int budget = hull == null && scanning.volume() <= FIRST_SCAN_CELLS ? scanning.volume() : SCAN_BUDGET;
        BlockRegion box = scanning.extent();
        int sizeY = scanning.sizeY();
        int sizeZ = scanning.sizeZ();
        int end = Math.min(scanning.volume(), scanIndex + budget);
        for (int index = scanIndex; index < end; index++) {
            int gx = index / (sizeY * sizeZ);
            int rest = index - gx * sizeY * sizeZ;
            int gy = rest / sizeZ;
            int gz = rest - gy * sizeZ;
            BlockState state = level.getBlockState(cursor.set(box.min().x() + gx, box.min().y() + gy,
                    box.min().z() + gz));
            if (state.isAir()) {
                continue;
            }
            SchematicPalette.Family family = familyOf(state.getBlock());
            scanning.set(index, family);
            if (family == SchematicPalette.Family.POWER) {
                scanPower.add(new BlockCell(cursor.getX(), cursor.getY(), cursor.getZ()));
            } else if ((family == SchematicPalette.Family.WEAPONS || family == SchematicPalette.Family.SENSORS)
                    && scanAims.size() < MAX_AIMS && state.hasProperty(BlockStateProperties.FACING)) {
                scanAims.add(new Aim(new BlockCell(cursor.getX(), cursor.getY(), cursor.getZ()),
                        facingOf(state.getValue(BlockStateProperties.FACING)), family));
            }
        }
        scanIndex = end;
        if (scanIndex >= scanning.volume()) {
            // A rescan of an unchanged hull rebuilds nothing: the mesh and the power walk are kept, so
            // they are redone only when a block, its system or a mount's facing actually changed.
            boolean unchanged = hull != null && scanning.sameAs(scanned) && scanAims.equals(aims)
                    && scanPower.equals(powerCells);
            if (!unchanged) {
                hull = SchematicMesh.build(scanning, SchematicMesh.MAX_FACES);
                aims = List.copyOf(scanAims);
                powerCells = Set.copyOf(scanPower);
                scanned = scanning;
            }
            useExtent(scanning.extent());
            scanning = null;
            scanAims = null;
            scanPower = null;
        }
    }

    /** Drops everything read from the hull's blocks: the mesh, the mounts' bearings and the power runs. */
    private void forgetHull() {
        hull = null;
        scanned = null;
        aims = List.of();
        powerCells = Set.of();
    }

    private void useExtent(BlockRegion box) {
        if (!box.equals(extent)) {
            ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(box, ShieldFieldGeometry.standard());
            wire = ShieldWireframe.build(ShieldBubbleShape.around(field), field, 6, 8, 48);
        }
        extent = box;
    }

    private static SchematicPalette.Family familyOf(Block block) {
        return FAMILY_OF.computeIfAbsent(block, key -> {
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(key);
            return SchematicPalette.familyOf(id.getNamespace(), id.getPath());
        });
    }

    private static BlockFacing facingOf(Direction direction) {
        return switch (direction) {
            case DOWN -> BlockFacing.DOWN;
            case UP -> BlockFacing.UP;
            case NORTH -> BlockFacing.NORTH;
            case SOUTH -> BlockFacing.SOUTH;
            case WEST -> BlockFacing.WEST;
            case EAST -> BlockFacing.EAST;
        };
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
    // The passes, back to front in meaning; additive blending makes their order free.

    /** A faint grid over the whole viewport, the display's glass. */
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
    private void drawProjector(Frame frame) {
        double weight = frame.weight(Overlay.HULL);
        if (weight < 0.01) {
            return;
        }
        ModelPoint centre = frame.shape().centre();
        double floor = extent.min().y() - 1.5;
        int rgb = frame.scene().view().hullRgb();
        double turn = frame.still() ? 0.0 : frame.seconds() * 0.12;
        BufferBuilder buffer = HoloDraw.begin();
        int steps = 64;
        double[] fan = project(frame, centre.x(), floor, centre.z(), frame.slot(FAN));
        for (int i = 0; i < steps; i++) {
            double a0 = 2.0 * Math.PI * i / steps;
            double a1 = 2.0 * Math.PI * (i + 1) / steps;
            double[] p = project(frame, centre.x() + Math.cos(a0) * frame.reach() * 0.9, floor,
                    centre.z() + Math.sin(a0) * frame.reach() * 0.9, frame.slot(P));
            double[] q = project(frame, centre.x() + Math.cos(a1) * frame.reach() * 0.9, floor,
                    centre.z() + Math.sin(a1) * frame.reach() * 0.9, frame.slot(Q));
            HoloDraw.vertex(buffer, frame.pose(), fan[0], fan[1], HoloDraw.argb(0.16 * weight, rgb));
            HoloDraw.vertex(buffer, frame.pose(), fan[0], fan[1], HoloDraw.argb(0.16 * weight, rgb));
            HoloDraw.vertex(buffer, frame.pose(), p[0], p[1], HoloDraw.argb(0.0, rgb));
            HoloDraw.vertex(buffer, frame.pose(), q[0], q[1], HoloDraw.argb(0.0, rgb));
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
            HoloDraw.line(buffer, frame.pose(), p[0], p[1], q[0], q[1], 0.5, HoloDraw.argb(0.45 * weight, rgb));
        }
        // Light rising off the projector into the hull.
        double top = extent.max().y() + 1.0;
        for (int beam = 0; beam < 8; beam++) {
            double angle = -turn * 0.5 + 2.0 * Math.PI * beam / 8;
            double x = centre.x() + Math.cos(angle) * frame.reach() * 0.62;
            double z = centre.z() + Math.sin(angle) * frame.reach() * 0.62;
            double[] p = project(frame, x, floor, z, frame.slot(P));
            double[] q = project(frame, x, (floor + top) / 2.0, z, frame.slot(Q));
            HoloDraw.line(buffer, frame.pose(), p[0], p[1], q[0], q[1], 0.6, HoloDraw.argb(0.22 * weight, rgb),
                    HoloDraw.argb(0.0, rgb));
        }
        HoloDraw.end();
    }

    /**
     * The hull: every exposed face as a pane of light in its system's colour, brighter where it is
     * seen edge-on so the silhouette and the decks read, with a scan band sweeping up through it.
     */
    private void drawHull(Frame frame) {
        SchematicMesh.Hull skin = hull;
        double weight = frame.weight(Overlay.HULL);
        if (skin == null || skin.faces() == 0 || weight < 0.01) {
            return;
        }
        double[] rim = new double[SIDES.length];
        for (BlockFacing side : SIDES) {
            double facing = frame.view().facing(side.stepX(), side.stepY(), side.stepZ());
            rim[side.ordinal()] = (0.45 + 0.95 * (1.0 - Math.abs(facing))) * (facing < 0.0 ? 0.6 : 1.0);
        }
        double flicker = frame.still() ? 1.0 : 0.95 + 0.05 * Math.sin(frame.seconds() * 17.0);
        int[] rgb = new int[FAMILIES.length];
        double[] alpha = new double[FAMILIES.length];
        for (SchematicPalette.Family family : FAMILIES) {
            boolean plain = family == SchematicPalette.Family.HULL;
            rgb[family.ordinal()] = plain ? frame.scene().view().hullRgb() : family.argb() & 0xFFFFFF;
            alpha[family.ordinal()] = (plain ? 0.085 : 0.22) * frame.scene().view().emphasis(family) * weight * flicker;
        }
        double ox = extent.min().x();
        double oy = extent.min().y();
        double oz = extent.min().z();
        double height = extent.max().y() - extent.min().y() + 1.0;
        double band = frame.still() ? Double.NaN : oy - 1.0 + ((frame.seconds() * 0.2) % 1.0) * (height + 2.0);
        float[] corners = skin.corners();
        byte[] sides = skin.sides();
        byte[] families = skin.families();
        BufferBuilder buffer = HoloDraw.begin();
        for (int face = 0; face < skin.faces(); face++) {
            int base = face * 12;
            double a = alpha[families[face]] * rim[sides[face]];
            if (!Double.isNaN(band)) {
                double y = oy + (corners[base + 1] + corners[base + 4] + corners[base + 7] + corners[base + 10]) / 4.0;
                double off = Math.abs(y - band);
                if (off < 1.4) {
                    a += 0.2 * (1.0 - off / 1.4) * weight;
                }
            }
            if (a < 0.004) {
                continue;
            }
            int argb = HoloDraw.argb(a, rgb[families[face]]);
            for (int corner = 0; corner < 4; corner++) {
                int c = base + corner * 3;
                frame.view().projectInto(ox + corners[c], oy + corners[c + 1], oz + corners[c + 2], point, 0);
                HoloDraw.vertex(buffer, frame.pose(), point[0], point[1], argb);
            }
        }
        HoloDraw.end();
    }

    /**
     * The shield field: the bubble's wireframe lit face by face in the crew's colour, as bright as each
     * face is charged, and in the shields mode each face as a lit cap. A hull with no bank has no
     * bubble drawn at all.
     */
    private void drawShields(Frame frame, ShipSystemsProjection projection) {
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
        BufferBuilder buffer = HoloDraw.begin();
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
                double facing = frame.view().facing(nx / length, ny / length, nz / length);
                double[] a = project(frame, segment.from().x(), segment.from().y(), segment.from().z(), frame.slot(P));
                double[] b = project(frame, segment.to().x(), segment.to().y(), segment.to().z(), frame.slot(Q));
                HoloDraw.line(buffer, frame.pose(), a[0], a[1], b[0], b[1], 0.55,
                        HoloDraw.fade(argb, wireWeight * (facing >= 0.0 ? 0.85 : 0.4)));
            }
        }
        if (capWeight >= 0.01) {
            for (int index = 0; index < projection.shields().size(); index++) {
                SystemsShieldFace face = projection.shields().get(index);
                int argb = SystemsDisplayPresentation.faceArgb(face, shownOf(frame, projection, index),
                        frame.scene().bubbleRgb(), index, frame.seconds(), frame.scene().accessibility());
                cap(buffer, frame, face.region(), HoloDraw.fade(argb, 0.22 * capWeight));
            }
        }
        HoloDraw.end();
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
                    facing[corner] = frame.view().facing(dx, dy, dz);
                    ModelPoint centre = frame.shape().centre();
                    ModelVector radii = frame.shape().radii();
                    project(frame, centre.x() + dx * radii.x(), centre.y() + dy * radii.y(),
                            centre.z() + dz * radii.z(), a[corner]);
                }
                for (int corner = 0; corner < 4; corner++) {
                    // A face turned toward the viewer glows; the far side of the bubble is a ghost of it,
                    // with its rim bright, as light seen through a lens.
                    double light = facing[corner] >= 0.0 ? 0.55 + 0.45 * (1.0 - facing[corner]) : 0.3;
                    HoloDraw.vertex(buffer, frame.pose(), a[corner][0], a[corner][1], HoloDraw.fade(argb, light));
                }
            }
        }
    }

    /** Power running out from every live source, pulse after pulse, and dark where none reaches. */
    private void drawFlow(Frame frame, ShipSystemsProjection projection) {
        double weight = frame.weight(Overlay.POWER_FLOW);
        if (weight < 0.01) {
            return;
        }
        PowerFlowNetwork network = flowOf(projection);
        if (network.links().isEmpty() && network.dark().isEmpty()) {
            return;
        }
        double capacity = Math.max(1.0, projection.power().generationCapacityWatts());
        double utilisation = projection.power().available() ? projection.power().generationWatts() / capacity : 0.0;
        double speed = 1.4 + 3.5 * utilisation;
        BufferBuilder buffer = HoloDraw.begin();
        for (PowerFlowNetwork.Link link : network.links()) {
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
            HoloDraw.line(buffer, frame.pose(), a[0], a[1], b[0], b[1], 0.7,
                    HoloDraw.argb((link.doubtful() ? 0.1 : 0.22 + 0.2 * utilisation) * weight, FLOW_RGB));
            if (pulse > 0.02) {
                HoloDraw.line(buffer, frame.pose(), a[0], a[1], b[0], b[1], 1.3,
                        HoloDraw.argb(0.85 * pulse * weight, FLOW_PULSE_RGB));
            }
        }
        double size = Math.max(0.8, Math.min(2.5, frame.view().scale() * 0.3));
        for (BlockCell cell : network.dark()) {
            double[] at = project(frame, cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5, frame.slot(AT));
            HoloDraw.quad(buffer, frame.pose(), at[0] - size, at[1] - size, at[0] + size, at[1] + size,
                    HoloDraw.argb(0.3 * weight, DARK_RGB));
        }
        HoloDraw.end();
    }

    /** The walk from the live sources, redone only when the hull or the projection changes. */
    private PowerFlowNetwork flowOf(ShipSystemsProjection projection) {
        if (projection == flowProjection && hull == flowHull) {
            return flow;
        }
        flowProjection = projection;
        flowHull = hull;
        if (hull == null) {
            // Without the hull's blocks the conduits are unknown, and a walk over the projection's
            // listed parts alone would draw every run it cannot see as unpowered.
            flow = PowerFlowNetwork.EMPTY;
            return flow;
        }
        Set<BlockCell> conductors = new HashSet<>(powerCells);
        List<BlockCell> sources = new ArrayList<>();
        List<BlockCell> broken = new ArrayList<>();
        for (SystemsReactorRow reactor : projection.reactors()) {
            if (reactor.mode() == ReactorMode.RUNNING) {
                sources.add(reactor.cell());
            }
            conductors.add(reactor.cell());
        }
        for (SystemsComponentRow row : projection.components()) {
            String type = projection.typeOf(row);
            if (SystemsDisplayPresentation.familyOfType(type) != SchematicPalette.Family.POWER) {
                continue;
            }
            conductors.add(row.cell());
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (condition == Condition.DESTROYED || condition == Condition.OFFLINE) {
                broken.add(row.cell());
            } else if (SystemsDisplayPresentation.typeKey(type).equals("voidcraft.systems.type.power.generator")
                    && !reactorAt.containsKey(row.cell())) {
                sources.add(row.cell());
            }
        }
        // Past the component list's ceiling a conduit's condition is not the server's to have said:
        // power reaching beyond one is the blocks' shape, drawn in doubt rather than as fact.
        Set<BlockCell> unknown = new HashSet<>();
        if (projection.omittedComponents() > 0) {
            for (BlockCell cell : powerCells) {
                if (!componentAt.containsKey(cell) && !reactorAt.containsKey(cell)) {
                    unknown.add(cell);
                }
            }
        }
        flow = PowerFlowNetwork.of(conductors, sources, broken, unknown);
        return flow;
    }

    /** Each room as a volume of its air's colour, filled to its pressure, with a bright surface. */
    private void drawRooms(Frame frame, ShipSystemsProjection projection) {
        double weight = frame.weight(Overlay.ROOMS);
        if (weight < 0.01) {
            return;
        }
        BufferBuilder buffer = HoloDraw.begin();
        for (SystemsCompartmentRow room : projection.compartments()) {
            if (room.bounds().isEmpty()) {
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
            double y1 = box.max().y() + 0.95;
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
        HoloDraw.end();
    }

    /**
     * Every breach, whatever else is drawn: a red cross, a ring, and air streaming out of the hull.
     * Breaches are drawn from their own cells, not from any room's box, so a breach in a room too large
     * to measure is still where it is.
     */
    private void drawBreaches(Frame frame, ShipSystemsProjection projection) {
        if (projection.breaches().isEmpty()) {
            return;
        }
        double weight = Math.max(0.55, Math.max(frame.weight(Overlay.ROOMS), frame.weight(Overlay.DAMAGE)));
        ModelPoint centre = frame.shape().centre();
        BufferBuilder buffer = HoloDraw.begin();
        for (BlockCell breach : projection.breaches()) {
            double bx = breach.x() + 0.5;
            double by = breach.y() + 0.5;
            double bz = breach.z() + 0.5;
            double[] at = project(frame, bx, by, bz, frame.slot(AT));
            double pulse = frame.steady() || frame.still() ? 0.4 : (frame.seconds() * 1.4) % 1.0;
            HoloDraw.circle(buffer, frame.pose(), at[0], at[1], 2.5 + 7.0 * pulse, 0.6,
                    HoloDraw.argb(0.8 * (1.0 - pulse) * weight, BREACH_RGB));
            HoloDraw.line(buffer, frame.pose(), at[0] - 3, at[1] - 3, at[0] + 3, at[1] + 3, 0.8,
                    HoloDraw.argb(weight, BREACH_RGB));
            HoloDraw.line(buffer, frame.pose(), at[0] - 3, at[1] + 3, at[0] + 3, at[1] - 3, 0.8,
                    HoloDraw.argb(weight, BREACH_RGB));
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
                    HoloDraw.quad(buffer, frame.pose(), p[0] - s, p[1] - s, p[0] + s, p[1] + s,
                            HoloDraw.argb(0.75 * (1.0 - phase) * weight, VENT_RGB));
                }
            }
            marks.add(new Mark(at[0], at[1], 3,
                    () -> List.of(Component.translatable("voidcraft.systems.tooltip.breach"))));
        }
        HoloDraw.end();
    }

    /** Every hit hull block that still stands, as a glow as hot as it is hurt. */
    private void drawDamage(Frame frame, ShipSystemsProjection projection) {
        double weight = frame.weight(Overlay.DAMAGE);
        if (projection.damage().isEmpty() || weight < 0.01) {
            return;
        }
        double size = Math.max(2.0, Math.min(7.0, frame.view().scale() * 0.9));
        BufferBuilder buffer = HoloDraw.begin();
        for (SystemsHullDamage hit : projection.damage()) {
            double[] at = project(frame, hit.cell().x() + 0.5, hit.cell().y() + 0.5, hit.cell().z() + 0.5,
                    frame.slot(AT));
            int argb = SystemsDisplayPresentation.damageArgb(hit.integrityPermille(), frame.seconds(),
                    frame.scene().accessibility());
            double hurt = 1.0 - hit.integrityPermille() / 1_000.0;
            HoloDraw.glow(buffer, frame.pose(), at[0], at[1], size * (0.9 + 1.2 * hurt), HoloDraw.fade(argb, weight),
                    HoloDraw.fade(argb, 0.0));
            marks.add(new Mark(at[0], at[1], 1, () -> List.of(
                    Component.translatable("voidcraft.systems.tooltip.hull", hit.integrityPermille() / 10))));
        }
        HoloDraw.end();
    }

    /** Where each mount points, as a fan along its bearing, and each sensor array's look. */
    private void drawAims(Frame frame) {
        double weapons = frame.weight(Overlay.WEAPONS);
        double sensors = frame.weight(Overlay.CONTACTS) * frame.weight(Overlay.CONTACTS)
                * frame.scene().view().emphasis(SchematicPalette.Family.SENSORS);
        if (aims.isEmpty() || weapons < 0.01 && sensors < 0.01) {
            return;
        }
        BufferBuilder buffer = HoloDraw.begin();
        double length = frame.reach() * 0.55;
        double spread = Math.tan(Math.toRadians(11.0));
        for (Aim aim : aims) {
            boolean weapon = aim.family() == SchematicPalette.Family.WEAPONS;
            double weight = weapon ? weapons : sensors;
            if (weight < 0.01) {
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
            HoloDraw.vertex(buffer, frame.pose(), origin[0], origin[1], root);
            HoloDraw.vertex(buffer, frame.pose(), origin[0], origin[1], root);
            HoloDraw.vertex(buffer, frame.pose(), left[0], left[1], edge);
            HoloDraw.vertex(buffer, frame.pose(), right[0], right[1], edge);
            HoloDraw.line(buffer, frame.pose(), origin[0], origin[1], tip[0], tip[1], 0.6,
                    HoloDraw.argb(0.95 * strength * weight, rgb), edge);
            if (weapon && condition == Condition.NOMINAL && !frame.still()) {
                // A charge running out along the bearing: this mount is ready.
                double phase = (frame.seconds() * 0.8 + (aim.cell().x() + aim.cell().z()) * 0.13) % 1.0;
                double x = origin[0] + (tip[0] - origin[0]) * phase;
                double y = origin[1] + (tip[1] - origin[1]) * phase;
                HoloDraw.diamond(buffer, frame.pose(), x, y, 1.6, HoloDraw.argb(0.9 * (1.0 - phase) * weight, rgb));
            }
        }
        HoloDraw.end();
    }

    /**
     * Every installed system where it sits: a diamond in its system's colour with a halo when it is
     * healthy, pulsing when it is hurt or starved, crossed when it is destroyed. Systems the mode is
     * not about recede; a system in trouble never recedes below half.
     */
    private void drawComponents(Frame frame, ShipSystemsProjection projection) {
        double weight = frame.weight(Overlay.SYSTEMS);
        if (projection.components().isEmpty() || weight < 0.01) {
            return;
        }
        boolean damageMode = frame.scene().view().mode() == SystemsDisplayMode.DAMAGE;
        double size = Math.max(2.0, Math.min(5.0, frame.view().scale() * 0.6));
        BufferBuilder buffer = HoloDraw.begin();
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
            int argb = HoloDraw.fade(SystemsDisplayPresentation.markerArgb(family, condition, frame.seconds(),
                    frame.scene().accessibility()), strength);
            if (condition == Condition.NOMINAL) {
                HoloDraw.glow(buffer, frame.pose(), at[0], at[1], size * 2.4, HoloDraw.fade(argb, 0.35),
                        HoloDraw.fade(argb, 0.0));
            } else {
                HoloDraw.circle(buffer, frame.pose(), at[0], at[1], size * 1.9, 0.5, HoloDraw.fade(argb, 0.8));
            }
            HoloDraw.diamond(buffer, frame.pose(), at[0], at[1], size, argb);
            if (condition == Condition.DESTROYED) {
                HoloDraw.line(buffer, frame.pose(), at[0] - size * 1.4, at[1] - size * 1.4, at[0] + size * 1.4,
                        at[1] + size * 1.4, 0.6, argb);
                HoloDraw.line(buffer, frame.pose(), at[0] - size * 1.4, at[1] + size * 1.4, at[0] + size * 1.4,
                        at[1] - size * 1.4, 0.6, argb);
            }
            marks.add(new Mark(at[0], at[1], 2, () -> componentLines(projection, row, null)));
        }
        HoloDraw.end();
    }

    /** Each reactor: a core as bright as its output, rings turning as fast as it works, heat around it. */
    private void drawReactors(Frame frame, ShipSystemsProjection projection) {
        double weight = frame.weight(Overlay.REACTORS);
        if (projection.reactors().isEmpty() || weight < 0.01) {
            return;
        }
        double size = Math.max(2.5, Math.min(6.0, frame.view().scale() * 0.7));
        BufferBuilder buffer = HoloDraw.begin();
        for (SystemsReactorRow reactor : projection.reactors()) {
            double[] at = project(frame, reactor.cell().x() + 0.5, reactor.cell().y() + 0.5,
                    reactor.cell().z() + 0.5, frame.slot(AT));
            double output = reactor.utilizedPermille() / 1_000.0;
            double heat = Math.min(1.0, reactor.heatPermille() / 1_000.0);
            int rgb = reactor.heatPermille() >= 900 ? HOT_RGB : reactor.heatPermille() >= 650 ? WARM_RGB : CORE_RGB;
            if (reactor.mode() == ReactorMode.RUNNING) {
                double beat = frame.still() ? 1.0 : 0.85 + 0.15 * Math.sin(frame.seconds() * (2.0 + 5.0 * output));
                HoloDraw.glow(buffer, frame.pose(), at[0], at[1], size * (2.0 + 2.2 * output) * beat,
                        HoloDraw.argb(0.42 * weight, rgb), HoloDraw.argb(0.0, rgb));
                double spin = frame.still() ? 0.0 : frame.seconds() * (0.6 + 2.8 * output);
                HoloDraw.arc(buffer, frame.pose(), at[0], at[1], size * 2.0, spin, spin + 4.2, 0.55,
                        HoloDraw.argb(0.8 * weight, rgb));
                HoloDraw.arc(buffer, frame.pose(), at[0], at[1], size * 2.7, -spin * 1.3, -spin * 1.3 + 2.8, 0.5,
                        HoloDraw.argb(0.6 * weight, rgb));
                HoloDraw.arc(buffer, frame.pose(), at[0], at[1], size * 3.4, spin * 0.7, spin * 0.7 + 1.6, 0.45,
                        HoloDraw.argb(0.45 * weight, rgb));
            } else {
                int dead = reactor.mode() == ReactorMode.SCRAMMED ? HOT_RGB : OFFLINE_RGB;
                double flash = reactor.mode() != ReactorMode.SCRAMMED || frame.steady() || frame.still() ? 1.0
                        : 0.5 + 0.5 * Math.sin(frame.seconds() * 7.0);
                HoloDraw.circle(buffer, frame.pose(), at[0], at[1], size * 2.0, 0.6, HoloDraw.argb(0.8 * flash * weight,
                        dead));
                HoloDraw.line(buffer, frame.pose(), at[0] - size * 1.3, at[1] - size * 1.3, at[0] + size * 1.3,
                        at[1] + size * 1.3, 0.6, HoloDraw.argb(0.9 * flash * weight, dead));
                HoloDraw.line(buffer, frame.pose(), at[0] - size * 1.3, at[1] + size * 1.3, at[0] + size * 1.3,
                        at[1] - size * 1.3, 0.6, HoloDraw.argb(0.9 * flash * weight, dead));
            }
            // Heat as a gauge round the core: the arc closes as the core nears its limit.
            HoloDraw.arc(buffer, frame.pose(), at[0], at[1], size * 4.1, -Math.PI / 2.0,
                    -Math.PI / 2.0 + 2.0 * Math.PI * heat, 0.7, HoloDraw.argb(0.55 * weight, rgb));
            HoloDraw.diamond(buffer, frame.pose(), at[0], at[1], size * 0.9, HoloDraw.argb(weight, rgb));
            SystemsComponentRow row = componentAt.get(reactor.cell());
            marks.add(new Mark(at[0], at[1], 3, () -> row == null ? reactorLines(reactor)
                    : componentLines(projection, row, reactor)));
        }
        HoloDraw.end();
    }

    /** What just got worse: a shockwave where it happened, or a face lit in the colour of the news. */
    private void drawFlashes(Frame frame, Optional<ShipSystemsProjection> systems) {
        if (flashes.isEmpty()) {
            return;
        }
        BufferBuilder buffer = HoloDraw.begin();
        for (LiveFlash live : flashes) {
            double t = Math.max(0.0, Math.min(1.0, (frame.seconds() - live.started()) / FLASH_SECONDS));
            double fade = (1.0 - t) * (1.0 - t);
            SystemsDisplayChanges.Flash flash = live.flash();
            int rgb = ConsolePalette.stateArgb(flash.state(), frame.scene().accessibility()) & 0xFFFFFF;
            if (flash.face().isPresent()) {
                if (systems.isPresent() && !systems.get().shields().isEmpty()) {
                    cap(buffer, frame, flash.face().get(), HoloDraw.argb(0.4 * fade, rgb));
                }
                continue;
            }
            double[] at = project(frame, flash.x(), flash.y(), flash.z(), frame.slot(AT));
            double grow = frame.still() || frame.steady() ? 0.4 : t;
            HoloDraw.glow(buffer, frame.pose(), at[0], at[1], 6.0 + 10.0 * grow, HoloDraw.argb(0.7 * fade, rgb),
                    HoloDraw.argb(0.0, rgb));
            HoloDraw.circle(buffer, frame.pose(), at[0], at[1], 4.0 + 26.0 * grow, 0.9, HoloDraw.argb(0.9 * fade, rgb));
        }
        HoloDraw.end();
    }

    /**
     * The sensor ring: range bands round the ship, bearing ticks, the bow marked, a turning sweep, and
     * each contact as an arc across its bearing sector at its range band.
     */
    private void drawRing(Frame frame) {
        double weight = frame.weight(Overlay.CONTACTS);
        if (weight < 0.01) {
            return;
        }
        ModelPoint centre = frame.shape().centre();
        double radius = frame.reach();
        double y = centre.y();
        BufferBuilder buffer = HoloDraw.begin();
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
            HoloDraw.line(buffer, frame.pose(), p[0], p[1], q[0], q[1], 0.45,
                    HoloDraw.argb((tick % 3 == 0 ? 0.55 : 0.3) * weight, RING_RGB));
        }
        // The bow: a chevron just outside the ring on +Z, so a plan view always says which way is ahead.
        double[] bow = project(frame, centre.x(), y, centre.z() + radius * (RING_OUTER + 0.08), frame.slot(BOW));
        double[] bowLeft = project(frame, centre.x() - radius * 0.04, y, centre.z() + radius * (RING_OUTER + 0.02),
                frame.slot(BOW_LEFT));
        double[] bowRight = project(frame, centre.x() + radius * 0.04, y, centre.z() + radius * (RING_OUTER + 0.02),
                frame.slot(BOW_RIGHT));
        HoloDraw.line(buffer, frame.pose(), bowLeft[0], bowLeft[1], bow[0], bow[1], 0.7,
                HoloDraw.argb(0.8 * weight, RING_RGB));
        HoloDraw.line(buffer, frame.pose(), bowRight[0], bowRight[1], bow[0], bow[1], 0.7,
                HoloDraw.argb(0.8 * weight, RING_RGB));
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
                HoloDraw.vertex(buffer, frame.pose(), p0[0], p0[1], near);
                HoloDraw.vertex(buffer, frame.pose(), q0[0], q0[1], near);
                HoloDraw.vertex(buffer, frame.pose(), q1[0], q1[1], far);
                HoloDraw.vertex(buffer, frame.pose(), p1[0], p1[1], far);
            }
        }
        for (ContactMark contact : frame.scene().contacts()) {
            double heading = Math.atan2(contact.localZ(), contact.localX());
            double reach = radius * (RING_INNER + (RING_OUTER - RING_INNER) * Math.max(0.0, Math.min(1.0,
                    contact.range())));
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
                HoloDraw.line(buffer, frame.pose(), p[0], p[1], q[0], q[1], 1.2, argb);
            }
            double[] at = project(frame, centre.x() + Math.cos(heading) * reach, y,
                    centre.z() + Math.sin(heading) * reach, frame.slot(AT));
            double beat = frame.still() ? 1.0 : 0.7 + 0.3 * Math.sin(frame.seconds() * 4.0 + heading);
            HoloDraw.glow(buffer, frame.pose(), at[0], at[1], 7.0 * beat, HoloDraw.fade(argb, 0.6),
                    HoloDraw.fade(argb, 0.0));
            HoloDraw.diamond(buffer, frame.pose(), at[0], at[1], 3.0, argb);
            marks.add(new Mark(at[0], at[1], 2, () -> List.of(contact.label())));
        }
        HoloDraw.end();
    }

    // ---------------------------------------------------------------------------------------------
    // Words on the hologram, in ordinary blending.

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
                if (room.bounds().isEmpty() || shown >= 8) {
                    continue;
                }
                shown++;
                BlockRegion box = room.bounds().get();
                double[] at = project(frame, (box.min().x() + box.max().x() + 1) / 2.0,
                        (box.min().y() + box.max().y() + 1) / 2.0, (box.min().z() + box.max().z() + 1) / 2.0,
                        frame.slot(AT));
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
            if (callout.face().isPresent() && callout.face().get() == region) {
                return true;
            }
        }
        return false;
    }

    /**
     * A small label centred on a point, on a dark back so it reads over the hologram. A label that would
     * overlap one already drawn this frame is left out: the first drawn, most important, wins.
     */
    private void tag(GuiGraphics graphics, Font font, Component text, double x, double y, int colour,
            double strength, Frame frame) {
        double clamped = Math.max(0.0, Math.min(1.0, strength));
        int alpha = (int) Math.round(255 * clamped);
        // The font treats an alpha below four as opaque; a label that faint is simply not drawn.
        if (alpha < 16) {
            return;
        }
        int width = font.width(text);
        int left = (int) Math.round(x - width / 2.0);
        int top = (int) Math.round(y - 4.0);
        Rect stage = frame.stage();
        left = Math.max(stage.x() + 1, Math.min(stage.right() - width - 1, left));
        top = Math.max(stage.y() + 1, Math.min(stage.bottom() - 10, top));
        int[] box = {left - 2, top - 1, left + width + 2, top + 9};
        for (int[] other : tags) {
            if (box[0] < other[2] && other[0] < box[2] && box[1] < other[3] && other[1] < box[3]) {
                return;
            }
        }
        tags.add(box);
        graphics.fill(left - 2, top - 1, left + width + 2, top + 9, HoloDraw.fade(LABEL_BACK, clamped));
        graphics.drawString(font, text, left, top, (alpha << 24) | (colour & 0xFFFFFF), false);
    }

    /**
     * The alerts pinned to the ship: a label in each margin of the stage, a leader line from it to the
     * place it names, and a ring there pulsing in the alert's colour.
     */
    private void drawCallouts(GuiGraphics graphics, Font font, Frame frame) {
        List<SystemsDisplayCallouts.Callout> callouts = frame.scene().callouts();
        if (callouts.isEmpty()) {
            return;
        }
        Rect stage = frame.stage();
        List<CalloutLayout.Anchor> anchors = new ArrayList<>();
        List<double[]> points = new ArrayList<>();
        for (SystemsDisplayCallouts.Callout callout : callouts) {
            double[] at = callout.face().isPresent() ? anchorOf(frame, callout.face().get())
                    : project(frame, callout.x(), callout.y(), callout.z(), new double[3]);
            points.add(at);
            anchors.add(new CalloutLayout.Anchor(at[0], at[1]));
        }
        int row = 12;
        List<CalloutLayout.Placed> placed = CalloutLayout.place(anchors, stage.x() + stage.width() / 2.0,
                stage.y() + 4, stage.bottom() - 4, row);
        int maxWidth = Math.max(60, Math.min(150, stage.width() / 3));
        List<Component> texts = new ArrayList<>();
        List<int[]> boxes = new ArrayList<>();
        HoloDraw.normal();
        BufferBuilder buffer = HoloDraw.begin();
        for (CalloutLayout.Placed place : placed) {
            SystemsDisplayCallouts.Callout callout = callouts.get(place.index());
            Component text = fit(font, TacticalConsolePanel.componentOf(callout.text()), maxWidth - 10);
            int width = font.width(text) + 10;
            int x = place.left() ? stage.x() + 4 : stage.right() - 4 - width;
            int y = place.y();
            double[] at = points.get(place.index());
            int colour = ConsolePalette.stateArgb(callout.state(), frame.scene().accessibility());
            double edgeX = place.left() ? x + width : x;
            double elbowX = place.left() ? edgeX + 8 : edgeX - 8;
            double midY = y + row / 2.0;
            HoloDraw.line(buffer, frame.pose(), edgeX, midY, elbowX, midY, 0.5, HoloDraw.fade(colour, 0.85));
            HoloDraw.line(buffer, frame.pose(), elbowX, midY, at[0], at[1], 0.5, HoloDraw.fade(colour, 0.85),
                    HoloDraw.fade(colour, 0.5));
            double pulse = frame.still() || frame.steady() ? 0.5 : (frame.seconds() * 1.2) % 1.0;
            HoloDraw.circle(buffer, frame.pose(), at[0], at[1], 3.0 + 3.0 * pulse, 0.5,
                    HoloDraw.fade(colour, 1.0 - pulse * 0.8));
            HoloDraw.diamond(buffer, frame.pose(), at[0], at[1], 1.6, colour);
            HoloDraw.quad(buffer, frame.pose(), x, y, x + width, y + row, LABEL_BACK);
            HoloDraw.quad(buffer, frame.pose(), place.left() ? x : x + width - 2, y, place.left() ? x + 2 : x + width,
                    y + row, colour);
            texts.add(text);
            boxes.add(new int[] {x + 5, y + 2, colour});
        }
        HoloDraw.end();
        for (int index = 0; index < texts.size(); index++) {
            int[] box = boxes.get(index);
            graphics.drawString(font, texts.get(index), box[0], box[1], ConsolePalette.TEXT_PRIMARY, false);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Geometry helpers.

    private static double[] project(Frame frame, double x, double y, double z, double[] out) {
        frame.view().projectInto(x, y, z, out, 0);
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
            HoloDraw.line(buffer, frame.pose(), p[0], p[1], q[0], q[1], halfWidth, argb);
        }
    }

    private static void boxFaces(BufferBuilder buffer, Frame frame, double x0, double y0, double z0, double x1,
            double y1, double z1, int argb) {
        corners(frame, x0, y0, z0, x1, y1, z1);
        for (int[] q : BOX_QUADS) {
            for (int corner : q) {
                double[] c = frame.slot(CORNER + corner);
                HoloDraw.vertex(buffer, frame.pose(), c[0], c[1], argb);
            }
        }
    }

    private static void boxEdges(BufferBuilder buffer, Frame frame, double x0, double y0, double z0, double x1,
            double y1, double z1, int argb) {
        corners(frame, x0, y0, z0, x1, y1, z1);
        for (int[] e : BOX_EDGES) {
            double[] a = frame.slot(CORNER + e[0]);
            double[] b = frame.slot(CORNER + e[1]);
            HoloDraw.line(buffer, frame.pose(), a[0], a[1], b[0], b[1], 0.35, argb);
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
        double[] a = project(frame, x0, y, z0, frame.slot(RECT));
        double[] b = project(frame, x1, y, z0, frame.slot(RECT + 1));
        double[] c = project(frame, x1, y, z1, frame.slot(RECT + 2));
        double[] d = project(frame, x0, y, z1, frame.slot(RECT + 3));
        HoloDraw.vertex(buffer, frame.pose(), a[0], a[1], argb);
        HoloDraw.vertex(buffer, frame.pose(), b[0], b[1], argb);
        HoloDraw.vertex(buffer, frame.pose(), c[0], c[1], argb);
        HoloDraw.vertex(buffer, frame.pose(), d[0], d[1], argb);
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
