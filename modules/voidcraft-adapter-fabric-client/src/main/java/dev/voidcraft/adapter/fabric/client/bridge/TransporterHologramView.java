package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.client.systems.ShipSystemsClientState;
import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.bridge.ShieldImpactPalette;
import dev.voidcraft.client.schematic.DisplayTransition;
import dev.voidcraft.client.schematic.SystemsDisplayLayout.Rect;
import dev.voidcraft.client.schematic.SystemsDisplayMode;
import dev.voidcraft.client.schematic.SystemsDisplayPresentation;
import dev.voidcraft.client.schematic.hologram.HoloCamera;
import dev.voidcraft.client.schematic.hologram.HullDecks;
import dev.voidcraft.contract.systems.ShipSystemsProjection;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.transporter.TransporterHoloMode;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import org.joml.Matrix4f;

/**
 * The transporter console's focused view of a ship (ADR-0152 Amendment 6, plan section 6.1): the Master Systems
 * Display's own hologram (ADR-0084) of whichever ship the console shows, from {@link TransporterHologramCache}.
 * Technical mode is its shields emphasis; Cutaway cuts at the chosen deck; Physical draws her blocks' own textures
 * ({@link PhysicalHologram}), falling back to the schematic mesh until it is built or when she is over its caps. A
 * ship's shield faces are drawn when this client holds her systems report.
 */
public final class TransporterHologramView implements AutoCloseable {

    private static final int[] NO_CHARGES = new int[0];

    private final ShipSchematicView view = new ShipSchematicView(TransporterHologramCache::of);
    private final DisplayTransition transition = new DisplayTransition(SystemsDisplayMode.SHIELDS, 0.75);
    /** Plan section 6.8: the focused view's own camera, tilt 85 degrees either side of level, zoom 0.4 to 12, pan. */
    private final dev.voidcraft.client.transporter.HoloOrbitCamera camera =
            new dev.voidcraft.client.transporter.HoloOrbitCamera();
    private List<ShipSchematicView.ContactMark> contacts = List.of();
    private final HologramRenderer shellRenderer = new HologramRenderer();
    private HoloCamera shellCamera;
    private dev.voidcraft.model.transporter.HullAppearanceShell drawnShell;
    private long lastNanos;
    /** The ship drawn last, so another ship chosen arrives in the view rather than cutting to it. */
    private long drawnShip;

    /**
     * Gives the hologram the seat's contacts, drawn as a ring round the ship (plan section 7.1, step 1).
     *
     * @param marks the contacts, in the ship's frame
     */
    public void contacts(List<ShipSchematicView.ContactMark> marks) {
        this.contacts = List.copyOf(marks);
    }

    /**
     * @param guiX GUI x
     * @param guiY GUI y
     * @return the ring contact drawn under the point, as its bearing and its sector's width, degrees
     */
    public Optional<double[]> contactAt(double guiX, double guiY) {
        java.util.OptionalInt index = view.contactAt(guiX, guiY, 6.0);
        if (index.isEmpty() || index.getAsInt() >= contacts.size()) {
            return Optional.empty();
        }
        ShipSchematicView.ContactMark mark = contacts.get(index.getAsInt());
        return Optional.of(new double[] {mark.bearingDegrees(), Math.toDegrees(mark.spanRadians())});
    }

    /**
     * @param graphics the screen's graphics
     * @param minecraft the client
     * @param ship the ship to draw, by its Valkyrien Skies id
     * @param area where to draw it, GUI pixels
     * @param seconds the screen's clock
     * @param accessibility the viewer's accessibility settings
     * @param mode the mode
     * @param deck the Cutaway deck, lowest 0
     * @return false while the client does not hold the ship's blocks
     */
    public boolean draw(GuiGraphics graphics, Minecraft minecraft, long ship, Rect area, double seconds,
            AccessibilityConfig accessibility, TransporterHoloMode mode, int deck) {
        long now = System.nanoTime();
        double elapsed = lastNanos == 0L ? 0.0 : Math.min(0.25, (now - lastNanos) / 1.0e9);
        lastNanos = now;
        SystemsDisplayMode wanted = mode == TransporterHoloMode.TECHNICAL ? SystemsDisplayMode.SHIELDS
                : SystemsDisplayMode.OVERVIEW;
        if (transition.mode() != wanted) {
            transition.select(wanted);
        }
        transition.advance(elapsed, accessibility.motionReduced());
        if (ship != drawnShip) {
            if (drawnShip != 0L) {
                camera.arrive();
            }
            drawnShip = ship;
        }
        camera.advance(accessibility.motionReduced() ? 1.0 : elapsed);
        view.pose(new ShipSchematicView.Pose(camera.yaw(), camera.pitch(), camera.zoom(), camera.panX(),
                camera.panY()));
        Optional<ShipSystemsClientState.Received> received = ShipSystemsClientState.received(ship);
        Optional<ShipSystemsProjection> systems = received.map(ShipSystemsClientState.Received::projection);
        int[] shown = received.map(r -> SystemsDisplayPresentation.shownCharges(r.projection(), r.previous(),
                accessibility.motionReduced() ? Double.POSITIVE_INFINITY
                        : (now - r.arrivedNanos()) / 1.0e9)).orElse(NO_CHARGES);
        ShieldColour colour = systems.map(ShipSystemsProjection::shieldColour).orElse(ShieldColour.DEFAULT);
        int bubbleRgb = ShieldImpactPalette.bubbleRgb(accessibility, colour) & 0xFFFFFF;
        int cut = mode == TransporterHoloMode.CUTAWAY ? Math.max(0, deck) : -1;
        view.hullOverride(mode != TransporterHoloMode.PHYSICAL ? null : (level, camera) -> {
            PhysicalHologram physical = PhysicalHologram.of(ship);
            physical.update(level);
            BlockRegion extent = physical.extent();
            if (extent == null) {
                return false;
            }
            Matrix4f modelView = new Matrix4f().set(camera.modelView(extent.min().x(), extent.min().y(),
                    extent.min().z()));
            return physical.draw(modelView, new Matrix4f().set(camera.projection()), 1.0f, true);
        });
        ShipSchematicView.Scene scene = new ShipSchematicView.Scene(systems, shown, bubbleRgb, contacts, seconds,
                transition, accessibility, List.of(), cut, area.bottom());
        return view.draw(graphics, minecraft, ship, area, area, scene);
    }

    /**
     * Turns the view by a drag; the tilt stays within 85 degrees of level (plan section 6.8).
     *
     * @param yawRadians about the vertical
     * @param pitchRadians the tilt
     */
    /**
     * Draws a hostile contact's appearance shell in the hologram's place (ADR-0154 D3, plan section 6.6): her
     * exterior's faces as Physical mode draws an own ship, the shell's cells as blocks, turned by the operator's camera
     * and, when the server discloses it (decision D-04), by her attitude about the vertical.
     *
     * @param graphics the screen's graphics
     * @param minecraft the client
     * @param shell the shell the server sent
     * @param attitude her rotation in world space, when disclosed
     * @param area where it is drawn
     * @param accessibility the viewer's switches
     * @return whether anything was drawn yet
     */
    public boolean drawShell(GuiGraphics graphics, Minecraft minecraft,
            dev.voidcraft.model.transporter.HullAppearanceShell shell,
            Optional<dev.voidcraft.model.transporter.TransporterConsoleView.Attitude> attitude, Rect area,
            AccessibilityConfig accessibility) {
        long now = System.nanoTime();
        double elapsed = lastNanos == 0L ? 0.0 : Math.min(0.25, (now - lastNanos) / 1.0e9);
        lastNanos = now;
        camera.advance(accessibility.motionReduced() ? 1.0 : elapsed);
        if (minecraft.level == null || area.width() <= 0 || area.height() <= 0) {
            return false;
        }
        PhysicalHologram hologram = PhysicalHologram.ofShell(shell);
        hologram.update(minecraft.level);
        double sx = shell.sizeX();
        double sy = shell.sizeY();
        double sz = shell.sizeZ();
        double heading = attitude.map(TransporterHologramView::yawOf).orElse(0.0);
        HoloCamera shellView = new HoloCamera(new ModelPoint(sx / 2.0, sy / 2.0, sz / 2.0),
                Math.max(sx, sz) / 2.0 * 1.15, Math.max(1.0, sy / 2.0 * 1.15), 1.0 / Math.max(0.4, camera.zoom()),
                camera.yaw() + heading, camera.pitch(), area, area);
        shellCamera = shellView;
        drawnShell = shell;
        graphics.enableScissor(area.x(), area.y(), area.right(), area.bottom());
        shellRenderer.begin(area);
        boolean drawn;
        try {
            drawn = hologram.draw(new Matrix4f().set(shellView.modelView(0, 0, 0)),
                    new Matrix4f().set(shellView.projection()), 1.0f, true);
        } finally {
            shellRenderer.end();
            graphics.disableScissor();
        }
        return drawn;
    }

    /** A rotation's turn about the vertical, radians: how the contact is headed. */
    static double yawOf(dev.voidcraft.model.transporter.TransporterConsoleView.Attitude attitude) {
        double x = attitude.x();
        double y = attitude.y();
        double z = attitude.z();
        double w = attitude.w();
        return Math.atan2(2.0 * (w * y + x * z), 1.0 - 2.0 * (y * y + x * x));
    }

    /**
     * Where a point of the drawn contact lands, from her model space: the shell's cell is
     * {@code (point - origin) / cellSize}.
     *
     * @param x her model x
     * @param y her model y
     * @param z her model z
     * @return its GUI x, y and depth, empty when no shell is drawn
     */
    public Optional<double[]> projectOnShell(double x, double y, double z) {
        HoloCamera at = shellCamera;
        dev.voidcraft.model.transporter.HullAppearanceShell shell = drawnShell;
        if (at == null || shell == null) {
            return Optional.empty();
        }
        double cell = shell.cellSize();
        return Optional.of(at.project((x - shell.originX()) / cell, (y - shell.originY()) / cell,
                (z - shell.originZ()) / cell));
    }

    public void orbit(double yawRadians, double pitchRadians) {
        camera.orbit(yawRadians, pitchRadians);
    }

    /**
     * Pans in the view plane, within 1.5 of the ship's radii.
     *
     * @param across in the ship's radii
     * @param up in the same
     */
    public void pan(double across, double up) {
        camera.pan(across, up);
    }

    /** @param notches wheel notches, positive to come closer; the zoom eases there within 0.4 to 12 */
    public void wheel(double notches) {
        camera.wheel(notches);
    }

    /** Back to the whole ship, framed: R, Home, or a double click on empty space. */
    public void reset() {
        camera.reset();
    }

    /**
     * A double click (plan section 6.8): on the hull, centre on the point under the cursor and come in on it; on empty
     * space, back to the whole ship.
     *
     * @param guiX the click's GUI x
     * @param guiY its GUI y
     * @return whether it landed on the hull
     */
    public boolean focusAt(double guiX, double guiY) {
        HoloCamera last = view.lastCamera();
        BlockRegion extent = view.lastExtent();
        double reach = view.lastReach();
        if (last == null || extent == null || !(reach > 0)) {
            camera.reset();
            return false;
        }
        double[] ray = last.ray(guiX, guiY);
        OptionalDouble along = entry(ray, extent);
        if (along.isEmpty()) {
            camera.reset();
            return false;
        }
        double t = along.getAsDouble();
        double[] centre = last.centre();
        double[] right = last.right();
        double[] up = last.up();
        double dx = ray[0] + t * ray[3] - centre[0];
        double dy = ray[1] + t * ray[4] - centre[1];
        double dz = ray[2] + t * ray[5] - centre[2];
        double across = (dx * right[0] + dy * right[1] + dz * right[2]) / reach - camera.panX();
        double rise = (dx * up[0] + dy * up[1] + dz * up[2]) / reach - camera.panY();
        camera.focus(across, rise, Math.max(2.5, camera.zoomTarget() * 2.0));
        return true;
    }

    /** Where a ray first meets a block region's box (the slab method), as its parameter; empty when it misses. */
    static OptionalDouble entry(double[] ray, BlockRegion box) {
        double near = 0.0;
        double far = Double.POSITIVE_INFINITY;
        double[] low = {box.min().x(), box.min().y(), box.min().z()};
        double[] high = {box.max().x() + 1.0, box.max().y() + 1.0, box.max().z() + 1.0};
        for (int axis = 0; axis < 3; axis++) {
            double origin = ray[axis];
            double direction = ray[3 + axis];
            if (Math.abs(direction) < 1.0e-12) {
                if (origin < low[axis] || origin > high[axis]) {
                    return OptionalDouble.empty();
                }
                continue;
            }
            double a = (low[axis] - origin) / direction;
            double b = (high[axis] - origin) / direction;
            near = Math.max(near, Math.min(a, b));
            far = Math.min(far, Math.max(a, b));
            if (near > far) {
                return OptionalDouble.empty();
            }
        }
        return OptionalDouble.of(near);
    }

    /** @return the yaw drawn, radians */
    /** @return the drawn ship's block extent, model space, as last drawn; empty before the first draw */
    public Optional<BlockRegion> extent() {
        return Optional.ofNullable(view.lastExtent());
    }

    public double yaw() {
        return camera.yaw();
    }

    /** @return the pitch drawn, radians */
    public double pitch() {
        return camera.pitch();
    }

    /** @return the zoom drawn */
    public double zoom() {
        return camera.zoom();
    }

    /**
     * Where a ship-local point of the drawn ship landed in the last frame.
     *
     * @param x ship-local x
     * @param y ship-local y
     * @param z ship-local z
     * @return its GUI x, GUI y and depth (-1 near to 1 far), empty before the first frame
     */
    public Optional<double[]> project(double x, double y, double z) {
        HoloCamera camera = view.lastCamera();
        return camera == null ? Optional.empty() : Optional.of(camera.project(x, y, z));
    }

    /**
     * Whether a ship-local height shows on the last frame's Cutaway deck: on the deck's own floor or above it, and
     * at or under its cut. Without a cut everything shows.
     *
     * @param y a marker's feet
     * @param deck the deck chosen
     * @return whether to draw it
     */
    public boolean onDeck(double y, int deck) {
        double cut = view.lastCutY();
        BlockRegion extent = view.lastExtent();
        if (Double.isInfinite(cut) || extent == null) {
            return true;
        }
        int[] floors = view.decks().floors();
        double floor = deck >= 0 && deck < floors.length ? extent.min().y() + floors[deck] + 0.5
                : Double.NEGATIVE_INFINITY;
        return y <= cut + 0.5 && y >= floor;
    }

    /** @return how many decks the drawn ship has, 0 until surveyed */
    public int decks() {
        HullDecks decks = view.decks();
        return decks.count();
    }

    @Override
    public void close() {
        view.close();
    }
}
