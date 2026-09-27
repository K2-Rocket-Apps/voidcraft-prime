package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.pipeline.TextureTarget;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.client.viewscreen.ViewscreenRenderPlan;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;

/** Owns the two pooled exterior render targets and releases their leases deterministically. */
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
    private long zoomedCamera;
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
            long cameraKey,
            double distanceMetres,
            ViewscreenSignalState signal,
            ViewscreenPose pose) {
        submit(panelId, cameraKey, 0L, distanceMetres, signal, pose);
    }

    /**
     * Retains the nearest tile observation for one validated panel identity in this frame, with the
     * engine id of the ship the panel is on, whose bridge tactical picture its image carries.
     */
    public void submit(
            long panelId,
            long cameraKey,
            long shipId,
            double distanceMetres,
            ViewscreenSignalState signal,
            ViewscreenPose pose) {
        Candidate candidate = findCandidate(panelId);
        if (candidate.frame != frame || distanceMetres < candidate.distanceMetres) {
            candidate.set(frame, panelId, cameraKey, distanceMetres, signal, pose);
            candidate.shipId = shipId;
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
                slot.cameraKey = 0L;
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
        boolean freshLease = slot.assign(candidate.panelId, candidate.cameraKey);
        boolean scheduled = candidate.distanceMetres <= ViewscreenRenderPlan.FULL_RATE_DISTANCE_METRES
                || Math.floorMod(frame, ViewscreenRenderPlan.DISTANT_FRAME_INTERVAL) == 0L;
        // A distant panel may normally wait for the cadence boundary, but it must never draw
        // bytes left by a previous lease. Its first lease therefore renders immediately.
        if (freshLease || scheduled) {
            slot.ensureTarget();
            int zoom = zoomFor(candidate.cameraKey);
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
                        candidate.shipId);
            } finally {
                ViewscreenWorldRenderer.finish(slot.target);
            }
            slot.pose = candidate.pose;
            slot.shipId = candidate.shipId;
            slot.fovDegrees = fov;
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
     * Finds a completed image for the full-screen interaction view.
     *
     * <p>The physical tile uses {@link #textureFor(long)} and therefore can show only its own
     * eligible panel lease. A full-screen menu holds the server-selected camera key rather than a
     * client-only rectangle identity, so it may consume any currently active local panel for that
     * same camera without gaining world data or scheduling an additional pass.
     */
    public OptionalInt textureForCamera(long cameraKey) {
        for (Slot slot : slots) {
            if (slot.cameraKey == cameraKey && slot.ready && slot.target != null) {
                return OptionalInt.of(slot.target.getColorTextureId());
            }
        }
        return OptionalInt.empty();
    }

    /**
     * The pose the full-screen view's current image was rendered from, for its instrument line.
     *
     * @param cameraKey the server-selected camera
     * @return the world eye and axis of the last completed image of that camera, or empty
     */
    public Optional<ViewscreenPose> poseForCamera(long cameraKey) {
        for (Slot slot : slots) {
            if (slot.cameraKey == cameraKey && slot.ready && slot.pose != null) {
                return Optional.of(slot.pose);
            }
        }
        return Optional.empty();
    }

    /**
     * The ship whose bridge tactical picture the full-screen view's current image of a camera carries:
     * the ship the panel is on, which drew the image's overlay, not whichever ship the viewer stands on.
     *
     * @param cameraKey the server-selected camera
     * @return the engine id of the last completed image's ship, or empty
     */
    public Optional<Long> shipForCamera(long cameraKey) {
        for (Slot slot : slots) {
            if (slot.cameraKey == cameraKey && slot.ready && slot.shipId != 0L) {
                return Optional.of(slot.shipId);
            }
        }
        return Optional.empty();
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
     * The magnification the full-screen view has asked for on one camera; 1x for every other camera.
     *
     * @param cameraKey the camera
     * @return the zoom
     */
    public int zoomFor(long cameraKey) {
        return cameraKey != 0L && cameraKey == zoomedCamera ? zoom : ViewZoom.minimum();
    }

    /**
     * Zooms one camera's image while its full-screen view is open. Only this client's own images change:
     * every client renders its own panels.
     *
     * @param cameraKey the camera, or zero to put every camera back to 1x
     * @param magnification the zoom
     */
    public void zoom(long cameraKey, int magnification) {
        zoomedCamera = cameraKey;
        zoom = Math.max(ViewZoom.minimum(), Math.min(ViewZoom.maximum(), magnification));
    }

    /**
     * The field of view the full-screen view's current image of a camera was rendered with.
     *
     * @param cameraKey the server-selected camera
     * @return degrees, or empty before a completed image
     */
    public OptionalDouble fovForCamera(long cameraKey) {
        for (Slot slot : slots) {
            if (slot.cameraKey == cameraKey && slot.ready && slot.pose != null) {
                return OptionalDouble.of(slot.fovDegrees);
            }
        }
        return OptionalDouble.empty();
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
            slot.cameraKey = 0L;
            slot.pose = null;
            slot.ready = false;
        }
        lastEligibleCandidateCount = 0;
        frame = -1L;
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
        private long cameraKey;
        private long shipId;
        private double distanceMetres;
        private ViewscreenSignalState signal = ViewscreenSignalState.NO_SIGNAL;
        private ViewscreenPose pose;

        private void set(
                long nextFrame,
                long nextPanelId,
                long nextCameraKey,
                double nextDistanceMetres,
                ViewscreenSignalState nextSignal,
                ViewscreenPose nextPose) {
            frame = nextFrame;
            panelId = nextPanelId;
            cameraKey = nextCameraKey;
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
            cameraKey = 0L;
            shipId = 0L;
            distanceMetres = 0.0;
            signal = ViewscreenSignalState.NO_SIGNAL;
            pose = null;
        }
    }

    private static final class Slot {
        private long panelId;
        private long cameraKey;
        private long shipId;
        private TextureTarget target;
        private ViewscreenPose pose;
        private double fovDegrees = ViewscreenPose.VERTICAL_FOV_DEGREES;
        private boolean ready;
        private final TacticalOverlayView overlay = new TacticalOverlayView();

        /** @return true if this assignment displaced a prior panel image */
        private boolean assign(long nextPanelId, long nextCameraKey) {
            boolean changed = panelId != nextPanelId;
            if (changed) {
                ready = false;
                pose = null;
                shipId = 0L;
            }
            panelId = nextPanelId;
            cameraKey = nextCameraKey;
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
