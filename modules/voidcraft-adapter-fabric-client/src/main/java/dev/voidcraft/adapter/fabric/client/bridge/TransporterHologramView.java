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
import java.util.List;
import java.util.Optional;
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
    private double zoom = 1.0;
    private long lastNanos;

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
            return physical.draw(modelView, new Matrix4f().set(camera.projection()), 1.0f);
        });
        ShipSchematicView.Scene scene = new ShipSchematicView.Scene(systems, shown, bubbleRgb, List.of(), seconds,
                transition, accessibility, List.of(), cut, area.bottom());
        return view.draw(graphics, minecraft, ship, area, area, scene);
    }

    /**
     * Turns the view by a drag.
     *
     * @param yawRadians about the vertical
     * @param pitchRadians the tilt
     */
    public void orbit(double yawRadians, double pitchRadians) {
        transition.drag(yawRadians, pitchRadians);
    }

    /** @param factor how much nearer, above 1 closer */
    public void zoom(double factor) {
        if (factor > 0.0) {
            transition.zoom(factor);
            zoom = Math.max(DisplayTransition.MIN_ZOOM, Math.min(DisplayTransition.MAX_ZOOM, zoom * factor));
        }
    }

    /** Back to the default framing: R. */
    public void reset() {
        transition.zoom(1.0 / zoom);
        transition.drag(0.75 - transition.yaw(), -10.0);
        zoom = 1.0;
    }

    /** @return the yaw drawn, radians */
    public double yaw() {
        return transition.yaw();
    }

    /** @return the pitch drawn, radians */
    public double pitch() {
        return transition.pitch();
    }

    /** @return the zoom drawn */
    public double zoom() {
        return zoom;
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
