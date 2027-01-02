package dev.voidcraft.adapter.fabric.client.bridge;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.Window;
import com.mojang.blaze3d.shaders.Uniform;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.VertexBuffer;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ConsolePalette;
import dev.voidcraft.client.bridge.ConsoleState;
import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode.Overlay;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation.Condition;
import dev.voidcraft.client.schematic.hologram.HoloCamera;
import dev.voidcraft.client.schematic.hologram.HologramLook;
import dev.voidcraft.client.schematic.hologram.LightTableLook;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.contract.systems.SystemsComponentRow;
import dev.voidcraft.contract.systems.SystemsShieldFace;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/**
 * A console's light table: a ring of light with a ship standing over it, solid and lit, that she rises out of block by
 * block when the console opens.
 *
 * <p><b>One table for every console.</b> It is handed a camera, a hull already on the GPU, and the ship's systems and
 * shield faces as the server sent them, and draws those and nothing of its own: a system no one reported is not there,
 * a face that is down looks down. {@link ShipSchematicView#standOn} puts the Master Systems Display's ship on one; a
 * console that shows another ship gives it that ship's disclosed hull instead. Only the accent is a console's own.
 *
 * <p>It draws inside {@link HologramRenderer}'s viewport and in its depth, so whatever the caller lays over the ship
 * afterwards sorts against her as it does on the first hologram. When one of its shaders did not load {@link #ready}
 * is false, and the caller keeps to that first hologram.
 *
 * <p>Render thread only.
 */
final class LightTable implements AutoCloseable {

    /** The hits the shield shows at once. */
    static final int HITS = 6;

    /** How long a hit is seen crossing the shield, seconds. */
    static final double HIT_SECONDS = 2.0;

    private static final Matrix4f IDENTITY = new Matrix4f();
    private static final String[] FACES = {"Face0", "Face1", "Face2", "Face3", "Face4", "Face5"};
    private static final String[] WAVES = {"Hit0", "Hit1", "Hit2", "Hit3", "Hit4", "Hit5"};

    /**
     * A hit crossing the shield.
     *
     * @param face the face it struck
     * @param age how long ago, seconds
     */
    record Hit(ShieldRegion face, double age) {
    }

    private final int accentRgb;
    private final VertexBuffer[] screens = new VertexBuffer[2];
    private final int[] screenRgb = {-1, -1};
    private VertexBuffer blocks;
    private ShipSystemsProjection blocksOf;
    private BlockCell blocksFrom;
    private int blockCount;

    private HoloCamera camera;
    private ModelPoint centre;
    private ModelVector radii;
    private LightTableLook.Ground ground;
    private AccessibilityConfig accessibility;
    private double seconds;
    private double risenFrom = Double.NaN;
    private double risen;
    private double height;
    private float[] eye;
    private float[] orbit;
    private float[] middle;
    private float pixel;
    private BlockCell pointed;
    private double pointedStrength;
    private int alarmRgb;
    private double alarm;
    private double alarmWanted;

    /** @param accentRgb the console's own colour, {@code 0xRRGGBB}: its ring and its light */
    LightTable(int accentRgb) {
        this.accentRgb = accentRgb;
    }

    /** @return whether every shader it needs loaded */
    boolean ready() {
        return HologramShaders.lightHull().isPresent() && HologramShaders.lightPart().isPresent()
                && HologramShaders.lightShield().isPresent() && BridgePrograms.TABLE.shader() != null
                && BridgePrograms.FIELD.shader() != null;
    }

    /** @return how far the ship has risen, 0 to 1 */
    double risen() {
        return risen;
    }

    /** @return the table under the ship this frame */
    LightTableLook.Ground ground() {
        return ground;
    }

    /** @param cell the system the mouse is on, which lights up where it is, or null */
    void point(BlockCell cell) {
        if (cell != null) {
            if (!cell.equals(pointed)) {
                pointedStrength = 0.0;
            }
            pointed = cell;
        }
        pointedStrength = Math.max(0.0, Math.min(1.0, pointedStrength + (cell != null ? 0.2 : -0.12)));
    }

    /**
     * Turns the table's light toward the ship's own alert while her condition stands.
     *
     * @param rgb the alert level's colour
     * @param strength how far, 0 for a ship with nothing wrong to 1
     */
    void alarm(int rgb, double strength) {
        if (strength > 0.0) {
            alarmRgb = rgb;
        }
        alarmWanted = strength;
    }

    /** The table's colour now: the console's own, leaning to the alert's and breathing slowly while one stands. */
    private int light() {
        if (alarm < 0.01) {
            return accentRgb;
        }
        double breath = accessibility.motionReduced() || accessibility.flashReduced() ? 0.85
                : 0.8 + 0.2 * Math.sin(seconds * 2.4);
        return BridgeGlass.blend(accentRgb, alarmRgb, alarm * breath);
    }

    /**
     * Starts a frame, inside {@link HologramRenderer#begin}.
     *
     * @param camera the camera everything in the hologram is placed with
     * @param stage where its centre lands the middle of, GUI pixels
     * @param centre the middle of the ship's shield bubble
     * @param radii the bubble's radii
     * @param extent the ship's extent
     * @param hullReady whether her hull can be drawn; she starts to rise the first time it can
     * @param seconds the display's clock
     * @param accessibility the viewer's settings
     */
    void begin(HoloCamera camera, Rect stage, ModelPoint centre, ModelVector radii, BlockRegion extent,
            boolean hullReady, double seconds, AccessibilityConfig accessibility) {
        this.camera = camera;
        this.centre = centre;
        this.radii = radii;
        this.ground = LightTableLook.ground(extent);
        this.height = extent.max().y() - extent.min().y() + 1.0;
        double passed = Math.max(0.0, Math.min(0.1, seconds - this.seconds));
        alarm += (alarmWanted - alarm) * (accessibility.motionReduced() ? 1.0 : 1.0 - Math.exp(-passed * 3.5));
        this.seconds = seconds;
        this.accessibility = accessibility;
        if (Double.isNaN(risenFrom) && hullReady) {
            risenFrom = seconds;
        }
        risen = Double.isNaN(risenFrom) ? 0.0
                : LightTableLook.risen(seconds - risenFrom, accessibility.motionReduced());

        Window window = Minecraft.getInstance().getWindow();
        pixel = (float) (1.0 / window.getGuiScale());
        middle = new float[] {stage.x() + stage.width() / 2.0f, stage.y() + stage.height() / 2.0f,
            window.getHeight() * pixel};
        double[] at = camera.ray(middle[0], middle[1]);
        eye = new float[] {(float) (at[0] - centre.x()), (float) (at[1] - centre.y()), (float) (at[2] - centre.z()),
            (float) (camera.scale() * camera.distance())};
        double[] right = camera.right();
        double[] up = camera.up();
        float cosTurn = (float) -right[0];
        float sinTurn = (float) -right[2];
        orbit = new float[] {cosTurn, sinTurn, (float) up[1], (float) (up[2] * cosTurn - up[0] * sinTurn)};
    }

    /**
     * The room the table stands in and the table itself.
     *
     * @param struck how long ago something on her last got worse, seconds: a wave runs out across the table;
     *     infinity for never
     */
    void drawGround(double struck) {
        ShaderInstance field = BridgePrograms.FIELD.shader();
        float motion = accessibility.motionReduced() || accessibility.flashReduced() ? 0.0f : 1.0f;
        float clock = (float) (seconds % 3600.0);
        double[] foot = camera.project(centre.x(), ground.floor(), centre.z());
        Rect viewport = camera.viewport();
        field.safeGetUniform("Desk").set(0.0f, 0.0f, viewport.height(), clock);
        field.safeGetUniform("Style").set(pixel, motion, 1.0f, 1.0f);
        field.safeGetUniform("Field").set((float) foot[0], middle[2] - (float) foot[1], viewport.height(), 1.0f);
        screen(field, 0, light(), GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);

        ShaderInstance table = BridgePrograms.TABLE.shader();
        table.safeGetUniform("Desk").set(0.0f, 0.0f, viewport.height(), clock);
        table.safeGetUniform("Style").set(pixel, motion, 1.0f, 1.0f);
        table.safeGetUniform("Eye").set(eye);
        table.safeGetUniform("Orbit").set(orbit);
        table.safeGetUniform("Viewport").set(middle[0], middle[1], middle[2], -1.0f);
        double wave = struck / 1.1;
        table.safeGetUniform("Table").set((float) (ground.floor() - centre.y()), (float) ground.radius(), motion,
                motion > 0.0f && wave >= 0.0 && wave < 1.0 ? (float) Math.max(0.001, wave) : -1.0f);
        screen(table, 1, light(), GlStateManager.SourceFactor.SRC_ALPHA, GlStateManager.DestFactor.ONE);
    }

    /** Fills the hologram's viewport with one program. */
    private void screen(ShaderInstance shader, int slot, int rgb, GlStateManager.SourceFactor source,
            GlStateManager.DestFactor destination) {
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        fill(shader, slot, rgb, source, destination);
        RenderSystem.enableDepthTest();
    }

    private void fill(ShaderInstance shader, int slot, int rgb, GlStateManager.SourceFactor source,
            GlStateManager.DestFactor destination) {
        if (screens[slot] == null) {
            screens[slot] = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        VertexBuffer quad = screens[slot];
        quad.bind();
        try {
            if (screenRgb[slot] != rgb) {
                BufferBuilder corners = HoloDraw.begin();
                int argb = HoloDraw.argb(1.0, rgb);
                HoloDraw.vertex(corners, -1.0, -1.0, 0.0, argb);
                HoloDraw.vertex(corners, 1.0, -1.0, 0.0, argb);
                HoloDraw.vertex(corners, 1.0, 1.0, 0.0, argb);
                HoloDraw.vertex(corners, -1.0, 1.0, 0.0, argb);
                quad.upload(corners.end());
                screenRgb[slot] = rgb;
            }
            draw(shader, quad, IDENTITY, IDENTITY, source, destination);
        } finally {
            VertexBuffer.unbind();
        }
    }

    /**
     * Draws a bound buffer. The blending is set after the program is applied: a program's own blend is skipped when
     * the game believes it is already in force, and the passes between these have changed it.
     */
    private static void draw(ShaderInstance shader, VertexBuffer buffer, Matrix4f modelView, Matrix4f projection,
            GlStateManager.SourceFactor source, GlStateManager.DestFactor destination) {
        if (shader.MODEL_VIEW_MATRIX != null) {
            shader.MODEL_VIEW_MATRIX.set(modelView);
        }
        if (shader.PROJECTION_MATRIX != null) {
            shader.PROJECTION_MATRIX.set(projection);
        }
        shader.apply();
        try {
            RenderSystem.disableCull();
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            RenderSystem.blendFunc(source, destination);
            buffer.draw();
        } finally {
            shader.clear();
        }
    }

    /**
     * The ship herself, as far as she has risen.
     *
     * @param mesh her hull's buffers
     * @param view the mode, eased
     * @param cut the deck cut's height in blocks from her lowest, or infinity for none
     * @param veil her stealth field's veil, as {@link HologramRenderer#drawHull} takes it
     * @param veilTint the veil's tint and clock
     */
    void drawHull(HologramBuffers mesh, DisplayTransition view, double cut, float[] veil, float[] veilTint) {
        if (risen <= 0.0) {
            return;
        }
        ShaderInstance shader = HologramShaders.lightHull().orElseThrow();
        boolean still = accessibility.motionReduced();
        double guiScale = 1.0 / pixel;
        BlockCell origin = mesh.origin();
        float[] modelView = camera.modelView(origin.x(), origin.y(), origin.z());
        float[] projection = camera.projection();
        float[] band = HologramLook.band(seconds, still, height, cut);
        set(shader.MODEL_VIEW_MATRIX, modelView);
        set(shader.PROJECTION_MATRIX, projection);
        families(shader, LightTableLook.hull(view));
        shader.safeGetUniform("HoloLight").set(HologramLook.light());
        float[] shade = HologramLook.shade(seconds, still, guiScale);
        shade[1] *= (float) LightTableLook.SCANLINES_KEPT;
        shader.safeGetUniform("HoloShade").set(shade);
        shader.safeGetUniform("HoloBand").set(band);
        shader.safeGetUniform("HoloCut").set(HologramLook.cap());
        shader.safeGetUniform("HoloGrid").set(HologramLook.panelLines(camera.scale() * guiScale, mesh.cellSize()));
        shader.safeGetUniform("HoloVeil").set(veil);
        shader.safeGetUniform("HoloVeilTint").set(veilTint);
        shader.safeGetUniform("LightBuild").set((float) risen, (float) height, Double.isInfinite(cut) ? 0.0f : 1.0f,
                0.0f);
        shader.safeGetUniform("LightRise").set(((accentRgb >> 16) & 0xFF) / 255.0f, ((accentRgb >> 8) & 0xFF) / 255.0f,
                (accentRgb & 0xFF) / 255.0f, 1.5f);
        if (shader.COLOR_MODULATOR != null) {
            shader.COLOR_MODULATOR.set(1.0f, 1.0f, 1.0f,
                    (float) HologramLook.flicker(seconds, still, accessibility.flashReduced()));
        }
        shader.apply();
        try {
            RenderSystem.disableCull();
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(true);
            RenderSystem.colorMask(false, false, false, false);
            RenderSystem.disableBlend();
            mesh.drawFaces();
            RenderSystem.colorMask(true, true, true, true);
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            mesh.drawFaces();
        } finally {
            RenderSystem.colorMask(true, true, true, true);
            shader.clear();
        }
        // Her edges are ruled only where she is whole, never on blocks still arriving.
        band[3] = (float) Math.min(band[3], LightTableLook.whole(risen, height));
        drawEdges(mesh, view, modelView, projection, band, veil[0]);
    }

    private void drawEdges(HologramBuffers mesh, DisplayTransition view, float[] modelView, float[] projection,
            float[] band, float veil) {
        Optional<ShaderInstance> found = HologramShaders.edge();
        if (found.isEmpty() || !mesh.hasEdges()) {
            return;
        }
        ShaderInstance shader = found.get();
        Rect viewport = camera.viewport();
        float guiScale = 1.0f / pixel;
        float[] look = HologramLook.edges(view);
        set(shader.MODEL_VIEW_MATRIX, modelView);
        set(shader.PROJECTION_MATRIX, projection);
        shader.safeGetUniform("EdgeParams").set(new float[] {0.5f * guiScale, viewport.width() * guiScale,
            viewport.height() * guiScale, 0.16f * mesh.cellSize()});
        shader.safeGetUniform("HoloBand").set(band);
        if (shader.COLOR_MODULATOR != null) {
            shader.COLOR_MODULATOR.set(look[0], look[1], look[2], (float) ((0.35 + 0.5 * look[3])
                    * (1.0 - 0.5 * veil)));
        }
        shader.apply();
        try {
            RenderSystem.enableDepthTest();
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            RenderSystem.enableBlend();
            RenderSystem.blendFunc(GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE);
            RenderSystem.blendEquation(GL14.GL_MAX);
            mesh.drawEdges();
        } finally {
            RenderSystem.blendEquation(GL14.GL_FUNC_ADD);
            shader.clear();
        }
    }

    /**
     * Every system the server reported, as a block in its family's colour and its condition's state: fainter where the
     * hull is in front of it. Healthy conduits are left to the hull's own blocks, as the first hologram leaves them.
     *
     * @param projection the ship's systems
     * @param origin the cell the blocks are measured from: her lowest corner
     * @param view the mode, eased
     * @param cut the deck cut's height in blocks from her lowest, or infinity for none
     */
    void drawParts(ShipSystemsProjection projection, BlockCell origin, DisplayTransition view, double cut) {
        if (risen <= 0.0 || view.weight(Overlay.SYSTEMS) < 0.01) {
            return;
        }
        build(projection, origin);
        if (blockCount == 0) {
            return;
        }
        ShaderInstance shader = HologramShaders.lightPart().orElseThrow();
        families(shader, LightTableLook.parts(view));
        shader.safeGetUniform("HoloLight").set(HologramLook.light());
        shader.safeGetUniform("PartLook").set((float) LightTableLook.partHalf(camera.scale()),
                (float) (seconds % 3600.0), accessibility.motionReduced() ? 0.0f : 1.0f,
                accessibility.flashReduced() ? 0.0f : 1.0f);
        shader.safeGetUniform("PartPick").set(pointed == null ? 0.0f : pointed.x() - origin.x() + 0.5f,
                pointed == null ? -1.0e6f : pointed.y() - origin.y() + 0.5f,
                pointed == null ? 0.0f : pointed.z() - origin.z() + 0.5f, (float) pointedStrength);
        Matrix4f modelView = new Matrix4f().set(camera.modelView(origin.x(), origin.y(), origin.z()));
        Matrix4f projectionMatrix = new Matrix4f().set(camera.projection());
        float top = Double.isInfinite(cut) ? 1.0e9f : (float) cut;
        RenderSystem.enableDepthTest();
        blocks.bind();
        try {
            for (int front = 0; front < 2; front++) {
                shader.safeGetUniform("PartBuild").set((float) risen, (float) height, top, front);
                RenderSystem.depthFunc(front == 0 ? GL11.GL_GREATER : GL11.GL_LEQUAL);
                RenderSystem.depthMask(front == 1);
                draw(shader, blocks, modelView, projectionMatrix, GlStateManager.SourceFactor.ONE,
                        GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA);
            }
        } finally {
            RenderSystem.depthFunc(GL11.GL_LEQUAL);
            RenderSystem.depthMask(false);
            VertexBuffer.unbind();
        }
    }

    /** Lays the systems' blocks out, once a projection: everything that moves is the program's. */
    private void build(ShipSystemsProjection projection, BlockCell origin) {
        if (projection == blocksOf && origin.equals(blocksFrom)) {
            return;
        }
        blocksOf = projection;
        blocksFrom = origin;
        blockCount = 0;
        BufferBuilder buffer = HoloDraw.begin();
        for (SystemsComponentRow row : projection.components()) {
            String type = projection.typeOf(row);
            Condition condition = SystemsDisplayPresentation.conditionOf(row);
            if (SystemsDisplayPresentation.isConduit(type) && condition == Condition.NOMINAL) {
                continue;
            }
            BlockCell cell = row.cell();
            int pulse = Math.floorMod(cell.x() * 73 + cell.y() * 151 + cell.z() * 199, 256);
            int argb = 0xFF000000 | SystemsDisplayPresentation.familyOfType(type).ordinal() << 16
                    | condition.ordinal() << 8 | pulse;
            for (int vertex = 0; vertex < 24; vertex++) {
                HoloDraw.vertex(buffer, cell.x() - origin.x() + 0.5, cell.y() - origin.y() + 0.5,
                        cell.z() - origin.z() + 0.5, argb);
            }
            blockCount++;
        }
        BufferBuilder.RenderedBuffer built = buffer.endOrDiscardIfEmpty();
        if (built == null) {
            return;
        }
        if (blocks == null) {
            blocks = new VertexBuffer(VertexBuffer.Usage.DYNAMIC);
        }
        blocks.bind();
        blocks.upload(built);
        VertexBuffer.unbind();
    }

    /**
     * Her shield, each face as the server says it is. A ship with no bank has none drawn.
     *
     * @param projection the ship's systems
     * @param shown each face's charge as the display shows it now, permille, in the projection's order
     * @param bubbleRgb her field's colour
     * @param view the mode, eased
     * @param hits the hits still crossing it, newest first
     */
    void drawShield(ShipSystemsProjection projection, int[] shown, int bubbleRgb, DisplayTransition view,
            List<Hit> hits) {
        List<SystemsShieldFace> faces = projection.shields();
        double weight = view.weight(Overlay.SHIELDS);
        if (faces.isEmpty() || risen < 1.0 || weight < 0.02 && hits.isEmpty()) {
            return;
        }
        ShaderInstance shader = HologramShaders.lightShield().orElseThrow();
        for (String name : FACES) {
            shader.safeGetUniform(name).set(0.44f, 0.47f, 0.52f, -2.0f);
        }
        for (int i = 0; i < faces.size(); i++) {
            SystemsShieldFace face = faces.get(i);
            int charge = i < shown.length ? shown[i] : face.chargePermille();
            int rgb = face.collapsed() ? ConsolePalette.stateArgb(ConsoleState.CRITICAL, accessibility)
                    : !face.enabled() ? ConsolePalette.stateArgb(ConsoleState.DISABLED, accessibility)
                            : chargedRgb(charge, bubbleRgb);
            shader.safeGetUniform(FACES[face.region().ordinal()]).set(((rgb >> 16) & 0xFF) / 255.0f,
                    ((rgb >> 8) & 0xFF) / 255.0f, (rgb & 0xFF) / 255.0f,
                    face.collapsed() ? -1.0f : !face.enabled() ? -2.0f : charge / 1_000.0f);
        }
        for (int i = 0; i < HITS; i++) {
            Uniform wave = shader.getUniform(WAVES[i]);
            if (wave == null) {
                continue;
            }
            if (i >= hits.size() || accessibility.motionReduced() || accessibility.flashReduced()) {
                wave.set(0.0f, 0.0f, 1.0f, -1.0f);
            } else {
                ModelVector axis = hits.get(i).face().outwardAxis();
                wave.set((float) axis.x(), (float) axis.y(), (float) axis.z(), (float) hits.get(i).age());
            }
        }
        float[] projected = camera.projection();
        // A collapsed face's cells switch hard on and off, so reduced flashing holds the whole bubble steady too.
        boolean steady = accessibility.motionReduced() || accessibility.flashReduced();
        shader.safeGetUniform("Style").set(pixel, steady ? 0.0f : 1.0f,
                (float) (seconds % 3600.0), (float) (0.10 + 0.34 * weight));
        shader.safeGetUniform("Eye").set(eye);
        shader.safeGetUniform("Orbit").set(orbit);
        shader.safeGetUniform("Radii").set((float) radii.x(), (float) radii.y(), (float) radii.z(), 0.0f);
        shader.safeGetUniform("Lens").set(projected[10], projected[14], 0.0f, 0.0f);
        RenderSystem.enableDepthTest();
        RenderSystem.depthFunc(GL11.GL_LEQUAL);
        RenderSystem.depthMask(false);
        for (int side = 1; side >= -1; side -= 2) {
            shader.safeGetUniform("Viewport").set(middle[0], middle[1], middle[2], side);
            fill(shader, 0, light(), GlStateManager.SourceFactor.ONE, GlStateManager.DestFactor.ONE_MINUS_SRC_COLOR);
        }
    }

    /** A face keeps her field's colour while it holds, and leans to the warning's as the console's own rows do. */
    private int chargedRgb(int charge, int bubbleRgb) {
        ConsoleState state = SystemsDisplayPresentation.chargeState(charge);
        return state == ConsoleState.NORMAL ? bubbleRgb
                : BridgeGlass.blend(bubbleRgb, ConsolePalette.stateArgb(state, accessibility) & 0xFFFFFF, 0.7);
    }

    private static void families(ShaderInstance shader, float[] table) {
        float[] low = new float[16];
        float[] high = new float[16];
        System.arraycopy(table, 0, low, 0, 16);
        System.arraycopy(table, 16, high, 0, 16);
        shader.safeGetUniform("FamilyLow").set(low);
        shader.safeGetUniform("FamilyHigh").set(high);
    }

    private static void set(Uniform uniform, float[] values) {
        if (uniform != null) {
            uniform.set(values);
        }
    }

    @Override
    public void close() {
        for (int i = 0; i < screens.length; i++) {
            if (screens[i] != null) {
                screens[i].close();
                screens[i] = null;
                screenRgb[i] = -1;
            }
        }
        if (blocks != null) {
            blocks.close();
            blocks = null;
        }
        blocksOf = null;
        blocksFrom = null;
        blockCount = 0;
    }
}
