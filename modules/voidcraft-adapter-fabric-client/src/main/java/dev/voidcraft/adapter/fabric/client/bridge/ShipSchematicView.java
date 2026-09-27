package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import dev.voidcraft.adapter.vs.client.shield.VsClientShipTransforms;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsoleText;
import dev.voidcraft.client.schematic.SchematicMesh;
import dev.voidcraft.client.schematic.SchematicPalette;
import dev.voidcraft.client.schematic.SchematicProjection;
import dev.voidcraft.client.schematic.ShieldWireframe;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Air;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Layer;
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
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix4f;

/**
 * The whole-ship systems display's 3D schematic: the ship's own blocks as a turning, translucent
 * diagram, and over it every layer of the Captain's systems feed — each compartment washed in the
 * colour of its air and filled to its pressure, hull blocks that have been hit glowing by how badly,
 * breaches flashing, every installed system marked where it sits in the colour of its condition,
 * the shield bubble's wireframe lit face by face in the ship's own field colour, and the contacts of
 * the seat's own sensor picture on a ring around her.
 *
 * <p>The hull comes from the blocks the client already holds for the ship it is standing in — the
 * same cells Valkyrien Skies renders — so a block shot away is gone from the schematic too. The mesh
 * is rebuilt at most every two seconds from a bounded scan of the ship's extent; each frame only
 * projects and depth-sorts its exposed faces, which grow with the hull's surface, not its volume.
 * Every other mark is drawn from the server's projection, which is bounded by its own ceilings.
 *
 * <p>Every mark that can be pointed at is remembered for the frame with where it landed, so the
 * screen can name what is under the mouse ({@link #hoverAt}).
 */
final class ShipSchematicView {

    /** How often the mesh is rebuilt from the ship's blocks, in game ticks. */
    private static final long REBUILD_TICKS = 40;

    /** The largest extent the schematic will scan, in cells; a larger ship is not drawn. */
    static final int MAX_SCAN_CELLS = 262_144;

    /** Where the contact ring sits, as a multiple of the bubble's horizontal radius. */
    private static final double RING_INNER = 1.03;
    private static final double RING_OUTER = 1.18;

    /** How far from a mark the mouse may be and still point at it, in GUI pixels. */
    private static final double HOVER_PIXELS = 6.0;

    private static final int RING_ARGB = 0x3070B0FF;
    private static final int SWEEP_RGB = 0x60C0FF;

    private long shipId = Long.MIN_VALUE;
    private long builtAtTick = Long.MIN_VALUE;
    private BlockRegion extent;
    private List<Face> faces = List.of();
    private List<ShieldWireframe.Segment> wire = List.of();
    private final List<Mark> marks = new ArrayList<>();

    private record Face(double[][] corners, int argb) {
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
     */
    record ContactMark(double localX, double localZ, double spanRadians, double range, int argb, Component label) {
    }

    /**
     * What one frame draws.
     *
     * @param systems the Captain's systems projection, when one has arrived
     * @param shownCharges each shield face's charge as the display currently shows it, eased
     * @param bubbleRgb the ship's field colour
     * @param contacts the seat's contacts, already turned into the ship's frame
     * @param seconds the display's clock
     * @param layers the layers switched on
     * @param accessibility the viewer's accessibility settings
     */
    record Scene(Optional<ShipSystemsProjection> systems, int[] shownCharges, int bubbleRgb, List<ContactMark> contacts,
            double seconds, EnumSet<Layer> layers, AccessibilityConfig accessibility) {
    }

    /** One mark the mouse can point at: where it landed and what it names. */
    private record Mark(double x, double y, int priority, Supplier<List<Component>> lines) {
    }

    /**
     * Draws the schematic into a panel.
     *
     * @param graphics the GUI
     * @param client the client
     * @param ship the ship to draw, by its Valkyrien Skies id
     * @param x the panel's left edge
     * @param y its top edge
     * @param width its width
     * @param height its height
     * @param yaw the view's turn about the ship's vertical, radians
     * @param pitch how far above her the view is, radians
     * @param zoom how far the view is drawn in, 1 fitting the contact ring
     * @param scene what to draw
     * @return false when there was nothing to draw: the ship is not loaded, or too large to scan
     */
    boolean draw(GuiGraphics graphics, Minecraft client, long ship, int x, int y, int width, int height,
            double yaw, double pitch, double zoom, Scene scene) {
        marks.clear();
        ClientLevel level = client.level;
        if (level == null || !refresh(level, ship)) {
            return false;
        }
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(extent, ShieldFieldGeometry.standard());
        ShieldBubbleShape shape = ShieldBubbleShape.around(field);
        ModelVector radii = shape.radii();
        // The ring is a circle, so at every turn its footprint is its own diameter: halving it across
        // both horizontal axes makes the projection's rotation-proof fit hug it rather than its square.
        double ring = RING_OUTER * Math.max(radii.x(), radii.z()) / Math.sqrt(2.0);
        ModelVector fit = new ModelVector(ring / zoom, radii.y() / zoom, ring / zoom);
        SchematicProjection view = new SchematicProjection(shape.centre(), fit, x, y, width, height, yaw, pitch);
        double centreDepth = view.project(shape.centre().x(), shape.centre().y(), shape.centre().z())[2];
        Optional<ShipSystemsProjection> systems = scene.systems();

        graphics.enableScissor(x, y, x + width, y + height);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionColorShader);
        Matrix4f pose = graphics.pose().last().pose();
        try {
            if (scene.layers().contains(Layer.CONTACTS)) {
                drawRing(pose, view, shape, scene, false);
            }
            if (scene.layers().contains(Layer.SHIELDS)) {
                drawWire(pose, view, systems, scene, centreDepth, false);
            }
            if (scene.layers().contains(Layer.HULL)) {
                drawFaces(pose, view);
            }
            if (systems.isPresent()) {
                ShipSystemsProjection projection = systems.get();
                if (scene.layers().contains(Layer.ATMOSPHERE)) {
                    drawCompartments(pose, view, projection, scene);
                }
                if (scene.layers().contains(Layer.DAMAGE)) {
                    drawDamage(pose, view, projection, scene);
                }
                if (scene.layers().contains(Layer.SYSTEMS)) {
                    drawComponents(pose, view, projection, scene);
                }
            }
            if (scene.layers().contains(Layer.SHIELDS)) {
                drawWire(pose, view, systems, scene, centreDepth, true);
            }
            if (scene.layers().contains(Layer.CONTACTS)) {
                drawRing(pose, view, shape, scene, true);
            }
        } finally {
            RenderSystem.enableDepthTest();
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
            graphics.disableScissor();
        }
        return true;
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

    /** Rebuilds the mesh when the ship changes or it is due; false when there is nothing to draw. */
    private boolean refresh(ClientLevel level, long ship) {
        long now = level.getGameTime();
        if (ship == shipId && now - builtAtTick < REBUILD_TICKS && now >= builtAtTick && extent != null) {
            return true;
        }
        Optional<BlockRegion> region = VsClientShipTransforms.blockExtent(level, ship);
        if (region.isEmpty() || cells(region.get()) > MAX_SCAN_CELLS) {
            shipId = ship;
            extent = null;
            return false;
        }
        BlockRegion box = region.get();
        Map<BlockCell, SchematicPalette.Family> occupied = new HashMap<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int bx = box.min().x(); bx <= box.max().x(); bx++) {
            for (int by = box.min().y(); by <= box.max().y(); by++) {
                for (int bz = box.min().z(); bz <= box.max().z(); bz++) {
                    BlockState state = level.getBlockState(pos.set(bx, by, bz));
                    if (state.isAir()) {
                        continue;
                    }
                    ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
                    occupied.put(new BlockCell(bx, by, bz), SchematicPalette.familyOf(id.getNamespace(), id.getPath()));
                }
            }
        }
        List<Face> built = new ArrayList<>();
        for (SchematicMesh.Face face : SchematicMesh.exposedFaces(occupied.keySet())) {
            int colour = SchematicPalette.shade(occupied.get(face.cell()).argb(), face.side().stepY());
            built.add(new Face(face.corners(), colour));
        }
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(box, ShieldFieldGeometry.standard());
        wire = ShieldWireframe.build(ShieldBubbleShape.around(field), field, 6, 8, 48);
        faces = built;
        extent = box;
        shipId = ship;
        builtAtTick = now;
        return true;
    }

    private static long cells(BlockRegion box) {
        return (long) (box.max().x() - box.min().x() + 1) * (box.max().y() - box.min().y() + 1)
                * (box.max().z() - box.min().z() + 1);
    }

    /** The hull's faces, farthest first, so the translucent glass layers read correctly. */
    private void drawFaces(Matrix4f pose, SchematicProjection view) {
        int count = faces.size();
        if (count == 0) {
            return;
        }
        double[][] screen = new double[count][];
        double[] depth = new double[count];
        Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++) {
            double[][] corners = faces.get(i).corners();
            double[] projected = new double[8];
            double sum = 0.0;
            for (int c = 0; c < 4; c++) {
                double[] at = view.project(corners[c][0], corners[c][1], corners[c][2]);
                projected[c * 2] = at[0];
                projected[c * 2 + 1] = at[1];
                sum += at[2];
            }
            screen[i] = projected;
            depth[i] = sum / 4.0;
            order[i] = i;
        }
        Arrays.sort(order, (a, b) -> Double.compare(depth[a], depth[b]));
        BufferBuilder buffer = begin();
        for (Integer index : order) {
            double[] at = screen[index];
            int argb = faces.get(index).argb();
            for (int c = 0; c < 4; c++) {
                vertex(buffer, pose, at[c * 2], at[c * 2 + 1], argb);
            }
        }
        end();
    }

    /**
     * The bubble's wireframe, each piece in its face's colour and brightness: its far half before
     * the hull and its near half after.
     */
    private void drawWire(Matrix4f pose, SchematicProjection view, Optional<ShipSystemsProjection> systems,
            Scene scene, double centreDepth, boolean near) {
        Map<ShieldRegion, SystemsShieldFace> faceOf = new HashMap<>();
        Map<ShieldRegion, Integer> shown = new HashMap<>();
        systems.ifPresent(projection -> {
            for (int index = 0; index < projection.shields().size(); index++) {
                SystemsShieldFace face = projection.shields().get(index);
                faceOf.put(face.region(), face);
                shown.put(face.region(), index < scene.shownCharges().length
                        ? scene.shownCharges()[index] : face.chargePermille());
            }
        });
        BufferBuilder buffer = begin();
        for (ShieldWireframe.Segment segment : wire) {
            double[] a = view.project(segment.from().x(), segment.from().y(), segment.from().z());
            double[] b = view.project(segment.to().x(), segment.to().y(), segment.to().z());
            if ((a[2] + b[2]) / 2.0 > centreDepth != near) {
                continue;
            }
            SystemsShieldFace face = faceOf.get(segment.region());
            int argb;
            if (face == null) {
                // No bank reported: the bubble is drawn as a faint outline of where a field would be.
                argb = 0x2060A0D0;
            } else {
                double phase = (segment.from().y() + segment.to().y()) * 0.35 + segment.from().x() * 0.15;
                argb = SystemsDisplayPresentation.faceArgb(face, shown.get(segment.region()), scene.bubbleRgb(), phase,
                        scene.seconds(), scene.accessibility());
            }
            if (!near) {
                argb = (((argb >>> 24) * 2 / 5) << 24) | (argb & 0xFFFFFF);
            }
            line(buffer, pose, a[0], a[1], b[0], b[1], near ? 0.6 : 0.45, argb);
        }
        end();
    }

    /** Each room as a box of its air's colour, filled to its pressure, with a bright water line. */
    private void drawCompartments(Matrix4f pose, SchematicProjection view, ShipSystemsProjection projection,
            Scene scene) {
        List<SystemsCompartmentRow> rooms = new ArrayList<>();
        for (SystemsCompartmentRow room : projection.compartments()) {
            if (room.bounds().isPresent()) {
                rooms.add(room);
            }
        }
        if (rooms.isEmpty()) {
            return;
        }
        BufferBuilder buffer = begin();
        for (SystemsCompartmentRow room : rooms) {
            BlockRegion box = room.bounds().get();
            Air air = SystemsDisplayPresentation.airOf(room);
            int fill = SystemsDisplayPresentation.compartmentArgb(air, scene.seconds(), scene.accessibility());
            double level = Math.max(0.04, Math.min(1.0,
                    room.pressurePascals() / (double) SystemsDisplayPresentation.STANDARD_PRESSURE_PASCALS));
            double x0 = box.min().x() + 0.1;
            double y0 = box.min().y() + 0.05;
            double z0 = box.min().z() + 0.1;
            double x1 = box.max().x() + 0.9;
            double y1 = box.max().y() + 0.95;
            double z1 = box.max().z() + 0.9;
            double water = y0 + (y1 - y0) * level;
            boxFaces(buffer, pose, view, x0, y0, z0, x1, water, z1, fill);
            int outline = (Math.min(0xFF, ((fill >>> 24) * 3)) << 24) | (fill & 0xFFFFFF);
            boxEdges(buffer, pose, view, x0, y0, z0, x1, y1, z1, (outline & 0x00FFFFFF) | 0x50000000);
            int waterLine = (Math.min(0xFF, (fill >>> 24) * 4) << 24) | (fill & 0xFFFFFF);
            rectangle(buffer, pose, view, x0, water, z0, x1, z1, waterLine);
            double[] centre = view.project((x0 + x1) / 2.0, (y0 + y1) / 2.0, (z0 + z1) / 2.0);
            marks.add(new Mark(centre[0], centre[1], 0, () -> List.of(
                    Component.translatable("voidcraft.systems.tooltip.room", room.volumeCells()),
                    Component.translatable("voidcraft.systems.tooltip.air",
                            Math.round(room.pressurePascals() / 100.0) / 10.0, room.oxygenPermille() / 10),
                    Component.translatable(SystemsDisplayPresentation.keyOf("voidcraft.systems.air", air)))));
        }
        for (BlockCell breach : projection.breaches()) {
            double[] at = view.project(breach.x() + 0.5, breach.y() + 0.5, breach.z() + 0.5);
            double pulse = scene.accessibility().motionReduced() ? 0.5 : (scene.seconds() * 1.4) % 1.0;
            double radius = 2.5 + 7.0 * pulse;
            int ringArgb = ((int) Math.round(0xC0 * (1.0 - pulse)) << 24) | 0xFF3040;
            circle(buffer, pose, at[0], at[1], radius, 0.6, ringArgb);
            line(buffer, pose, at[0] - 3, at[1] - 3, at[0] + 3, at[1] + 3, 0.8, 0xFFFF3040);
            line(buffer, pose, at[0] - 3, at[1] + 3, at[0] + 3, at[1] - 3, 0.8, 0xFFFF3040);
            marks.add(new Mark(at[0], at[1], 3,
                    () -> List.of(Component.translatable("voidcraft.systems.tooltip.breach"))));
        }
        end();
    }

    /** Every hit hull block that still stands, as a square glowing by how badly it is hurt. */
    private void drawDamage(Matrix4f pose, SchematicProjection view, ShipSystemsProjection projection, Scene scene) {
        if (projection.damage().isEmpty()) {
            return;
        }
        double half = Math.max(1.2, Math.min(4.0, view.scale() * 0.45));
        BufferBuilder buffer = begin();
        for (SystemsHullDamage hit : projection.damage()) {
            double[] at = view.project(hit.cell().x() + 0.5, hit.cell().y() + 0.5, hit.cell().z() + 0.5);
            int argb = SystemsDisplayPresentation.damageArgb(hit.integrityPermille(), scene.seconds(),
                    scene.accessibility());
            quad(buffer, pose, at[0] - half, at[1] - half, at[0] + half, at[1] + half, argb);
            marks.add(new Mark(at[0], at[1], 1, () -> List.of(
                    Component.translatable("voidcraft.systems.tooltip.hull", hit.integrityPermille() / 10))));
        }
        end();
    }

    /**
     * Every installed system where it sits: a diamond in its family's colour, a halo when it is
     * healthy, a pulse when it is hurt or starved, and — for a running reactor — a glow as bright as
     * its output.
     */
    private void drawComponents(Matrix4f pose, SchematicProjection view, ShipSystemsProjection projection,
            Scene scene) {
        if (projection.components().isEmpty()) {
            return;
        }
        Map<BlockCell, SystemsReactorRow> reactors = new HashMap<>();
        for (SystemsReactorRow reactor : projection.reactors()) {
            reactors.put(reactor.cell(), reactor);
        }
        double size = Math.max(2.0, Math.min(4.5, view.scale() * 0.6));
        BufferBuilder buffer = begin();
        for (SystemsComponentRow row : projection.components()) {
            String type = projection.typeOf(row);
            SchematicPalette.Family family = SystemsDisplayPresentation.familyOfType(type);
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (SystemsDisplayPresentation.isConduit(type) && condition == Condition.NOMINAL) {
                // Healthy plumbing is already drawn by its own blocks; only a hurt conduit is marked.
                continue;
            }
            double[] at = view.project(row.cell().x() + 0.5, row.cell().y() + 0.5, row.cell().z() + 0.5);
            int argb = SystemsDisplayPresentation.markerArgb(family, condition, scene.seconds(), scene.accessibility());
            SystemsReactorRow reactor = reactors.get(row.cell());
            if (reactor != null && reactor.mode() == ReactorMode.RUNNING) {
                double beat = scene.accessibility().motionReduced() ? 1.0
                        : 0.75 + 0.25 * Math.sin(scene.seconds() * (2.0 + 4.0 * reactor.utilizedPermille() / 1000.0));
                double glow = size * (2.0 + 2.5 * reactor.utilizedPermille() / 1000.0) * beat;
                diamond(buffer, pose, at[0], at[1], glow, (0x40 << 24) | (argb & 0xFFFFFF));
            } else if (condition == Condition.NOMINAL) {
                diamond(buffer, pose, at[0], at[1], size * 1.9, (0x30 << 24) | (argb & 0xFFFFFF));
            }
            diamond(buffer, pose, at[0], at[1], size, argb);
            if (condition == Condition.DESTROYED) {
                line(buffer, pose, at[0] - size, at[1] - size, at[0] + size, at[1] + size, 0.6, argb);
                line(buffer, pose, at[0] - size, at[1] + size, at[0] + size, at[1] - size, 0.6, argb);
            }
            marks.add(new Mark(at[0], at[1], 2, () -> componentLines(projection, row, reactor)));
        }
        end();
    }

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
            lines.add(TacticalConsolePanel.componentOf(ConsoleText.of("voidcraft.systems.reactor",
                    ConsoleText.of(SystemsDisplayPresentation.keyOf("voidcraft.engineering.mode", reactor.mode())),
                    reactor.utilizedPermille() / 10, Math.min(999, reactor.heatPermille() / 10))));
        }
        return lines;
    }

    private static Component component(ConsoleText text) {
        return TacticalConsolePanel.componentOf(text);
    }

    /**
     * The contact ring: a faint horizontal ellipse around her with a turning sweep, and each contact
     * as an arc across its bearing sector at its range, its far half before the hull and its near
     * half after.
     */
    private void drawRing(Matrix4f pose, SchematicProjection view, ShieldBubbleShape shape, Scene scene,
            boolean near) {
        ModelPoint centre = shape.centre();
        double radius = Math.max(shape.radii().x(), shape.radii().z());
        double centreDepth = view.project(centre.x(), centre.y(), centre.z())[2];
        BufferBuilder buffer = begin();
        int steps = 64;
        for (double band : new double[] {RING_INNER, RING_OUTER}) {
            for (int i = 0; i < steps; i++) {
                double a0 = 2.0 * Math.PI * i / steps;
                double a1 = 2.0 * Math.PI * (i + 1) / steps;
                double[] p = view.project(centre.x() + Math.cos(a0) * radius * band, centre.y(),
                        centre.z() + Math.sin(a0) * radius * band);
                double[] q = view.project(centre.x() + Math.cos(a1) * radius * band, centre.y(),
                        centre.z() + Math.sin(a1) * radius * band);
                if ((p[2] + q[2]) / 2.0 > centreDepth == near) {
                    line(buffer, pose, p[0], p[1], q[0], q[1], 0.4, RING_ARGB);
                }
            }
        }
        if (near && !scene.accessibility().motionReduced()) {
            double sweep = scene.seconds() * 0.9;
            for (int trail = 0; trail < 10; trail++) {
                double angle = sweep - trail * 0.05;
                double[] p = view.project(centre.x() + Math.cos(angle) * radius * RING_INNER, centre.y(),
                        centre.z() + Math.sin(angle) * radius * RING_INNER);
                double[] q = view.project(centre.x() + Math.cos(angle) * radius * RING_OUTER, centre.y(),
                        centre.z() + Math.sin(angle) * radius * RING_OUTER);
                line(buffer, pose, p[0], p[1], q[0], q[1], 0.5, ((0x70 - trail * 7) << 24) | SWEEP_RGB);
            }
        }
        for (ContactMark contact : scene.contacts()) {
            double heading = Math.atan2(contact.localZ(), contact.localX());
            double reach = radius * (RING_INNER + (RING_OUTER - RING_INNER) * Math.max(0.0, Math.min(1.0,
                    contact.range())));
            double half = Math.max(0.04, contact.spanRadians() / 2.0);
            int arcSteps = Math.max(2, (int) Math.ceil(half * 2.0 / 0.08));
            for (int i = 0; i < arcSteps; i++) {
                double a0 = heading - half + 2.0 * half * i / arcSteps;
                double a1 = heading - half + 2.0 * half * (i + 1) / arcSteps;
                double[] p = view.project(centre.x() + Math.cos(a0) * reach, centre.y(),
                        centre.z() + Math.sin(a0) * reach);
                double[] q = view.project(centre.x() + Math.cos(a1) * reach, centre.y(),
                        centre.z() + Math.sin(a1) * reach);
                if ((p[2] + q[2]) / 2.0 > centreDepth == near) {
                    line(buffer, pose, p[0], p[1], q[0], q[1], 1.2, contact.argb());
                }
            }
            double[] at = view.project(centre.x() + Math.cos(heading) * reach, centre.y(),
                    centre.z() + Math.sin(heading) * reach);
            if (at[2] > centreDepth == near) {
                diamond(buffer, pose, at[0], at[1], 3.0, contact.argb());
                marks.add(new Mark(at[0], at[1], 2, () -> List.of(contact.label())));
            }
        }
        end();
    }

    private static void boxFaces(BufferBuilder buffer, Matrix4f pose, SchematicProjection view, double x0, double y0,
            double z0, double x1, double y1, double z1, int argb) {
        double[][] c = {
            view.project(x0, y0, z0), view.project(x1, y0, z0), view.project(x1, y0, z1), view.project(x0, y0, z1),
            view.project(x0, y1, z0), view.project(x1, y1, z0), view.project(x1, y1, z1), view.project(x0, y1, z1),
        };
        int[][] quads = {{0, 1, 2, 3}, {4, 5, 6, 7}, {0, 1, 5, 4}, {3, 2, 6, 7}, {0, 3, 7, 4}, {1, 2, 6, 5}};
        for (int[] q : quads) {
            for (int corner : q) {
                vertex(buffer, pose, c[corner][0], c[corner][1], argb);
            }
        }
    }

    private static void boxEdges(BufferBuilder buffer, Matrix4f pose, SchematicProjection view, double x0, double y0,
            double z0, double x1, double y1, double z1, int argb) {
        double[][] c = {
            view.project(x0, y0, z0), view.project(x1, y0, z0), view.project(x1, y0, z1), view.project(x0, y0, z1),
            view.project(x0, y1, z0), view.project(x1, y1, z0), view.project(x1, y1, z1), view.project(x0, y1, z1),
        };
        int[][] edges = {{0, 1}, {1, 2}, {2, 3}, {3, 0}, {4, 5}, {5, 6}, {6, 7}, {7, 4}, {0, 4}, {1, 5}, {2, 6}, {3,
                7}};
        for (int[] e : edges) {
            line(buffer, pose, c[e[0]][0], c[e[0]][1], c[e[1]][0], c[e[1]][1], 0.35, argb);
        }
    }

    private static void rectangle(BufferBuilder buffer, Matrix4f pose, SchematicProjection view, double x0, double y,
            double z0, double x1, double z1, int argb) {
        double[] a = view.project(x0, y, z0);
        double[] b = view.project(x1, y, z0);
        double[] c = view.project(x1, y, z1);
        double[] d = view.project(x0, y, z1);
        vertex(buffer, pose, a[0], a[1], argb);
        vertex(buffer, pose, b[0], b[1], argb);
        vertex(buffer, pose, c[0], c[1], argb);
        vertex(buffer, pose, d[0], d[1], argb);
    }

    private static void diamond(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, int argb) {
        vertex(buffer, pose, x, y - r, argb);
        vertex(buffer, pose, x - r, y, argb);
        vertex(buffer, pose, x, y + r, argb);
        vertex(buffer, pose, x + r, y, argb);
    }

    private static void quad(BufferBuilder buffer, Matrix4f pose, double x0, double y0, double x1, double y1,
            int argb) {
        vertex(buffer, pose, x0, y0, argb);
        vertex(buffer, pose, x0, y1, argb);
        vertex(buffer, pose, x1, y1, argb);
        vertex(buffer, pose, x1, y0, argb);
    }

    private static void circle(BufferBuilder buffer, Matrix4f pose, double x, double y, double r, double width,
            int argb) {
        int steps = 20;
        for (int i = 0; i < steps; i++) {
            double a0 = 2.0 * Math.PI * i / steps;
            double a1 = 2.0 * Math.PI * (i + 1) / steps;
            line(buffer, pose, x + Math.cos(a0) * r, y + Math.sin(a0) * r, x + Math.cos(a1) * r,
                    y + Math.sin(a1) * r, width, argb);
        }
    }

    private static void line(BufferBuilder buffer, Matrix4f pose, double ax, double ay, double bx, double by,
            double halfWidth, int argb) {
        double dx = bx - ax;
        double dy = by - ay;
        double length = Math.hypot(dx, dy);
        if (length < 1.0e-6) {
            return;
        }
        double nx = -dy / length * halfWidth;
        double ny = dx / length * halfWidth;
        vertex(buffer, pose, ax + nx, ay + ny, argb);
        vertex(buffer, pose, bx + nx, by + ny, argb);
        vertex(buffer, pose, bx - nx, by - ny, argb);
        vertex(buffer, pose, ax - nx, ay - ny, argb);
    }

    private static BufferBuilder begin() {
        BufferBuilder buffer = Tesselator.getInstance().getBuilder();
        buffer.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_COLOR);
        return buffer;
    }

    /** Draws what was built since {@link #begin}; a layer that built nothing issues no draw at all. */
    private static void end() {
        BufferBuilder.RenderedBuffer rendered = Tesselator.getInstance().getBuilder().endOrDiscardIfEmpty();
        if (rendered != null) {
            BufferUploader.drawWithShader(rendered);
        }
    }

    private static void vertex(BufferBuilder buffer, Matrix4f pose, double x, double y, int argb) {
        buffer.vertex(pose, (float) x, (float) y, 0.0f)
                .color((argb >> 16) & 0xFF, (argb >> 8) & 0xFF, argb & 0xFF, (argb >>> 24) & 0xFF)
                .endVertex();
    }

    /** @return the hull extent last scanned, for the screen's own layout decisions */
    Optional<BlockRegion> extent() {
        return Optional.ofNullable(extent);
    }
}
