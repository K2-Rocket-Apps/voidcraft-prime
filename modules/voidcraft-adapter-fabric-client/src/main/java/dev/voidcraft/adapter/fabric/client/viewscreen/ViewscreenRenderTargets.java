package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.pipeline.TextureTarget;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.viewscreen.ViewerHeader;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.client.viewscreen.ViewscreenRenderPlan;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;

/**
 * Owns the two pooled exterior render targets and releases their leases deterministically.
 *
 * <p>A picture is identified by its <em>view key</em> — the view and the camera cell and facing it is
 * taken from ({@code ViewscreenBlockEntity.viewKey}) — never by a component key, which the client is not
 * sent (ADR-0078 D4). Every screen on a ship shows the ship's one view, so a full-screen view or a console
 * preview can borrow whichever pooled image of that view this frame already rendered.
 */
public final class ViewscreenRenderTargets {

    /** Fixed target size from Issue #215's frame-budget contract. */
    public static final int TARGET_WIDTH = 512;

    /** Fixed target size from Issue #215's frame-budget contract. */
    public static final int TARGET_HEIGHT = 288;

    private static final int MAX_CANDIDATES = 256;
    private final Slot[] slots = {new Slot(), new Slot()};
    private final Candidate[] candidates = new Candidate[MAX_CANDIDATES];
    // Retained after a frame strictly for the package-local evidence/test seam. This reports
    // scheduler facts, not a new rendering capability or an externally observable game state.
    private int lastEligibleCandidateCount;
    // First visible distant panel renders on frame zero rather than waiting two frames for an
    // arbitrary cadence boundary.
    private long frame = -1L;
    private long zoomedView;
    private int zoom = ViewZoom.minimum();

    public ViewscreenRenderTargets() {
        for (int index = 0; index < candidates.length; index++) {
            candidates[index] = new Candidate();
        }
    }

    /** Starts a new collection window for block-entity render submissions. */
    public void beginFrame() {
        frame++;
    }

    /** Retains the nearest tile observation for one validated panel identity in this frame. */
    public void submit(
            long panelId,
            long viewKey,
            double distanceMetres,
            ViewscreenSignalState signal,
            ViewscreenPose pose) {
        submit(panelId, viewKey, 0L, distanceMetres, signal, pose, ViewZoom.minimum(), ViewerView.FWD,
                ViewerHeader.Track.OFF);
    }

    /**
     * Retains the nearest tile observation for one validated panel identity in this frame, with the
     * engine id of the ship the panel is on (whose bridge tactical picture its image carries), the ship's
     * viewer zoom, and what the header says about the view.
     */
    public void submit(
            long panelId,
            long viewKey,
            long shipId,
            double distanceMetres,
            ViewscreenSignalState signal,
            ViewscreenPose pose,
            int shipZoom,
            ViewerView view,
            ViewerHeader.Track track) {
        Candidate candidate = findCandidate(panelId);
        if (candidate.frame != frame || distanceMetres < candidate.distanceMetres) {
            candidate.set(frame, panelId, viewKey, distanceMetres, signal, pose);
            candidate.shipId = shipId;
            candidate.zoom = shipZoom;
            candidate.view = view;
            candidate.track = track;
        }
    }

    /** Renders the bounded plan after visible block entities have submitted their requests. */
    public void finishFrame(float partialTick) {
        Candidate first = null;
        Candidate second = null;
        lastEligibleCandidateCount = 0;
        for (Candidate candidate : candidates) {
            if (!candidate.eligible(frame)) {
                continue;
            }
            lastEligibleCandidateCount++;
            if (precedes(candidate, first)) {
                second = first;
                first = candidate;
            } else if (precedes(candidate, second)) {
                second = candidate;
            }
        }
        for (Slot slot : slots) {
            boolean retained = slot.panelId == panelIdOf(first) || slot.panelId == panelIdOf(second);
            if (!retained) {
                slot.panelId = 0L;
                slot.viewKey = 0L;
                slot.shipId = 0L;
                slot.pose = null;
                slot.ready = false;
            }
        }
        renderCandidate(first, partialTick);
        renderCandidate(second, partialTick);
    }

    private void renderCandidate(Candidate candidate, float partialTick) {
        if (candidate == null) {
            return;
        }
        Slot slot = slotFor(candidate.panelId);
        boolean freshLease = slot.assign(candidate.panelId, candidate.viewKey);
        boolean scheduled = candidate.distanceMetres <= ViewscreenRenderPlan.FULL_RATE_DISTANCE_METRES
                || Math.floorMod(frame, ViewscreenRenderPlan.DISTANT_FRAME_INTERVAL) == 0L;
        // A distant panel may normally wait for the cadence boundary, but it must never draw
        // bytes left by a previous lease. Its first lease therefore renders immediately.
        if (freshLease || scheduled) {
            slot.ensureTarget();
            int zoom = zoomFor(candidate.viewKey, candidate.zoom);
            double fov = ViewZoom.fovDegrees(ViewscreenPose.VERTICAL_FOV_DEGREES, zoom);
            if (!ViewscreenWorldRenderer.render(slot.target, candidate.pose, fov, partialTick)) {
                // Nothing was drawn (Fabulous graphics, or no level): the panel shows its status field
                // rather than an image left over from before.
                slot.ready = false;
                return;
            }
            try {
                // The picture's own pose and field of view: the reticle is part of the image, so it is on
                // the ship in the image wherever and however large the image is shown (ADR-0066 D3).
                ViewscreenTacticalOverlay.draw(slot.target, slot.overlay, candidate.pose, fov, zoom,
                        candidate.shipId, candidate.view, candidate.track);
            } finally {
                ViewscreenWorldRenderer.finish(slot.target);
            }
            slot.pose = candidate.pose;
            slot.shipId = candidate.shipId;
            slot.fovDegrees = fov;
            slot.zoom = zoom;
            slot.ready = true;
        }
    }

    /**
     * @param panelId selected camera/panel key
     * @return current pooled color texture, or empty before its first completed render
     */
    public OptionalInt textureFor(long panelId) {
        for (Slot slot : slots) {
            if (slot.panelId == panelId && slot.ready && slot.target != null) {
                return OptionalInt.of(slot.target.getColorTextureId());
            }
        }
        return OptionalInt.empty();
    }

    /**
     * Finds a completed image of a view for the full-screen interaction view.
     *
     * <p>The physical tile uses {@link #textureFor(long)} and therefore can show only its own eligible
     * panel lease. A full-screen menu holds the view key rather than a client-only rectangle identity, so
     * it may consume any currently active local panel for that same view without gaining world data or
     * scheduling an additional pass.
     */
    public OptionalInt textureForView(long viewKey) {
        Slot slot = readyView(viewKey);
        return slot == null ? OptionalInt.empty() : OptionalInt.of(slot.target.getColorTextureId());
    }

    /**
     * A completed image of one ship's main viewer, whichever of her screens it was rendered for: a console
     * preview's picture. Every screen on a ship shows the same view, so any of them will do.
     *
     * @param shipId the ship's engine id
     * @return the texture, empty while none of her screens has an image this frame
     */
    public OptionalInt textureForShip(long shipId) {
        for (Slot slot : slots) {
            if (shipId != 0L && slot.shipId == shipId && slot.ready && slot.target != null) {
                return OptionalInt.of(slot.target.getColorTextureId());
            }
        }
        return OptionalInt.empty();
    }

    /**
     * The pose the full-screen view's current image was rendered from, for its instrument line.
     *
     * @param viewKey the view
     * @return the world eye and axis of the last completed image of that view, or empty
     */
    public Optional<ViewscreenPose> poseForView(long viewKey) {
        Slot slot = readyView(viewKey);
        return slot == null || slot.pose == null ? Optional.empty() : Optional.of(slot.pose);
    }

    /**
     * The ship whose bridge tactical picture the full-screen view's current image of a view carries: the
     * ship the panel is on, which drew the image's overlay, not whichever ship the viewer stands on.
     *
     * @param viewKey the view
     * @return the engine id of the last completed image's ship, or empty
     */
    public Optional<Long> shipForView(long viewKey) {
        Slot slot = readyView(viewKey);
        return slot == null || slot.shipId == 0L ? Optional.empty() : Optional.of(slot.shipId);
    }

    /** @return eligible physical panels observed in the just-finished frame */
    int eligiblePanelCount() {
        return lastEligibleCandidateCount;
    }

    /** @return the number of physical panels currently holding the fixed render-target leases */
    int activeTargetCount() {
        int active = 0;
        for (Slot slot : slots) {
            if (slot.panelId != 0L) {
                active++;
            }
        }
        return active;
    }

    /**
     * The magnification a view's image is rendered at: the full-screen view's own zoom while it has one
     * on this view, otherwise the ship's viewer zoom the server holds.
     *
     * @param viewKey the view
     * @param shipZoom the ship's viewer zoom
     * @return the zoom
     */
    public int zoomFor(long viewKey, int shipZoom) {
        return viewKey != 0L && viewKey == zoomedView ? zoom : Math.max(ViewZoom.minimum(), shipZoom);
    }

    /**
     * Zooms one view's image while its full-screen view is open. Only this client's own images change:
     * every client renders its own panels.
     *
     * @param viewKey the view, or zero to hand every view back to the ship's zoom
     * @param magnification the zoom
     */
    public void zoom(long viewKey, int magnification) {
        zoomedView = viewKey;
        zoom = Math.max(ViewZoom.minimum(), Math.min(ViewZoom.maximum(), magnification));
    }

    /**
     * The field of view the full-screen view's current image of a view was rendered with.
     *
     * @param viewKey the view
     * @return degrees, or empty before a completed image
     */
    public OptionalDouble fovForView(long viewKey) {
        Slot slot = readyView(viewKey);
        return slot == null || slot.pose == null ? OptionalDouble.empty() : OptionalDouble.of(slot.fovDegrees);
    }

    /**
     * The zoom the current image of a view was rendered at.
     *
     * @param viewKey the view
     * @return the zoom, empty before a completed image
     */
    public OptionalInt renderedZoom(long viewKey) {
        Slot slot = readyView(viewKey);
        return slot == null ? OptionalInt.empty() : OptionalInt.of(slot.zoom);
    }

    /** Destroys GPU buffers at client shutdown or world reset. */
    public void close() {
        for (Candidate candidate : candidates) {
            candidate.clear();
        }
        for (Slot slot : slots) {
            if (slot.target != null) {
                slot.target.destroyBuffers();
                slot.target = null;
            }
            slot.panelId = 0L;
            slot.viewKey = 0L;
            slot.shipId = 0L;
            slot.pose = null;
            slot.ready = false;
        }
        lastEligibleCandidateCount = 0;
        frame = -1L;
    }

    private Slot readyView(long viewKey) {
        for (Slot slot : slots) {
            if (viewKey != 0L && slot.viewKey == viewKey && slot.ready && slot.target != null) {
                return slot;
            }
        }
        return null;
    }

    private Candidate findCandidate(long panelId) {
        Candidate stale = null;
        Candidate furthest = null;
        for (Candidate candidate : candidates) {
            if (candidate.panelId == panelId) {
                return candidate;
            }
            if (candidate.frame != frame && stale == null) {
                stale = candidate;
            }
            if (candidate.frame == frame && (furthest == null || precedes(furthest, candidate))) {
                furthest = candidate;
            }
        }
        if (stale != null) {
            return stale;
        }
        // A pathological number of visible panels cannot grow client memory or work. Replacing
        // only the current farthest candidate preserves the two nearest panels we can render.
        return furthest;
    }

    private static boolean precedes(Candidate left, Candidate right) {
        return left != null && (right == null
                || left.distanceMetres < right.distanceMetres
                || (left.distanceMetres == right.distanceMetres && left.panelId < right.panelId));
    }

    private static long panelIdOf(Candidate candidate) {
        return candidate == null ? 0L : candidate.panelId;
    }

    private Slot slotFor(long panelId) {
        for (Slot slot : slots) {
            if (slot.panelId == panelId) {
                return slot;
            }
        }
        for (Slot slot : slots) {
            if (slot.panelId == 0L) {
                return slot;
            }
        }
        throw new IllegalStateException("render plan exceeded its target pool");
    }

    /** Mutable render-thread scratch retained in a fixed pool across frames. */
    private static final class Candidate {
        private long frame = Long.MIN_VALUE;
        private long panelId;
        private long viewKey;
        private long shipId;
        private double distanceMetres;
        private ViewscreenSignalState signal = ViewscreenSignalState.NO_SIGNAL;
        private ViewscreenPose pose;
        private int zoom = ViewZoom.minimum();
        private ViewerView view = ViewerView.FWD;
        private ViewerHeader.Track track = ViewerHeader.Track.OFF;

        private void set(
                long nextFrame,
                long nextPanelId,
                long nextViewKey,
                double nextDistanceMetres,
                ViewscreenSignalState nextSignal,
                ViewscreenPose nextPose) {
            frame = nextFrame;
            panelId = nextPanelId;
            viewKey = nextViewKey;
            distanceMetres = nextDistanceMetres;
            signal = nextSignal;
            pose = nextPose;
        }

        private boolean eligible(long currentFrame) {
            return frame == currentFrame
                    && panelId > 0L
                    && distanceMetres <= ViewscreenRenderPlan.MAX_DISTANCE_METRES
                    && (signal == ViewscreenSignalState.LIVE || signal == ViewscreenSignalState.DEGRADED);
        }

        private void clear() {
            frame = Long.MIN_VALUE;
            panelId = 0L;
            viewKey = 0L;
            shipId = 0L;
            distanceMetres = 0.0;
            signal = ViewscreenSignalState.NO_SIGNAL;
            pose = null;
            zoom = ViewZoom.minimum();
            view = ViewerView.FWD;
            track = ViewerHeader.Track.OFF;
        }
    }

    private static final class Slot {
        private long panelId;
        private long viewKey;
        private long shipId;
        private TextureTarget target;
        private ViewscreenPose pose;
        private double fovDegrees = ViewscreenPose.VERTICAL_FOV_DEGREES;
        private int zoom = ViewZoom.minimum();
        private boolean ready;
        private final TacticalOverlayView overlay = new TacticalOverlayView();

        /** @return true if this assignment displaced a prior panel image */
        private boolean assign(long nextPanelId, long nextViewKey) {
            boolean changed = panelId != nextPanelId;
            if (changed) {
                ready = false;
                pose = null;
                shipId = 0L;
            }
            panelId = nextPanelId;
            viewKey = nextViewKey;
            return changed;
        }

        private void ensureTarget() {
            if (target == null) {
                target = new TextureTarget(TARGET_WIDTH, TARGET_HEIGHT, true, Minecraft.ON_OSX);
                target.setClearColor(0.01f, 0.02f, 0.03f, 1.0f);
            }
        }
    }
}
