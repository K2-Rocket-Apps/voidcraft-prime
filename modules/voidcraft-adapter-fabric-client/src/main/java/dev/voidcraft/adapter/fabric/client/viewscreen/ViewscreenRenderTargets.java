package dev.voidcraft.adapter.fabric.client.viewscreen;

import com.mojang.blaze3d.pipeline.RenderTarget;
import dev.voidcraft.adapter.fabric.client.graphics.RecoverableRenderTarget;
import dev.voidcraft.adapter.fabric.client.hud.TacticalOverlayView;
import dev.voidcraft.client.hud.ViewZoom;
import dev.voidcraft.client.viewscreen.ViewerHeader;
import dev.voidcraft.client.viewscreen.ViewscreenImage;
import dev.voidcraft.client.viewscreen.ViewscreenAllocationPolicy;
import dev.voidcraft.client.viewscreen.ViewscreenPassScheduler;
import dev.voidcraft.client.viewscreen.ViewscreenPassTimings;
import dev.voidcraft.client.viewscreen.ViewscreenPose;
import dev.voidcraft.client.viewscreen.ViewscreenRenderPlan;
import dev.voidcraft.client.viewscreen.ViewscreenTargetSize;
import dev.voidcraft.model.viewscreen.ViewerView;
import dev.voidcraft.model.viewscreen.ViewscreenSignalState;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalInt;
import net.minecraft.client.Minecraft;
import net.minecraft.util.profiling.ProfilerFiller;
import org.lwjgl.opengl.GL11;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Owns the two pooled exterior render targets and releases their leases deterministically.
 *
 * <p>A picture is identified by its <em>view key</em> — the view and the camera cell and facing it is
 * taken from ({@code ViewscreenBlockEntity.viewKey}) — never by a component key, which the client is not
 * sent (ADR-0078 D4). Every screen on a ship shows the ship's one view, so a full-screen view or a console
 * preview can borrow whichever pooled image of that view this frame already rendered.
 *
 * <p>ADR-0083:
 *
 * <ul>
 *   <li><b>D1, a bounded pass.</b> {@link ViewscreenPassScheduler}: a leased picture refreshes at most 20
 *       times a second near and 8 beyond 16 m, at most one pass runs in a frame — the two slots
 *       alternate — and the rate is slowed only as far as keeps every picture's passes together under a
 *       tenth of the time (ADR-0092), down to 2 a second.
 *       Each pass is timed ({@link #passTimings()}); a change of rate, and every ten seconds of passes, is
 *       logged on {@code voidcraft/viewscreen} at {@code DEBUG}, or {@code INFO} with
 *       {@code -Dvoidcraft.bridgeDiagnostics=true}. {@code -Dvoidcraft.viewscreen.pass=off} turns the pass
 *       off altogether, so a frame-time problem can be put on it or cleared of it: every panel then shows
 *       its status field.</li>
 *   <li><b>D3, allocated once and reused.</b> A slot's framebuffer is created the first time the slot is
 *       leased and retained until it must grow or the selected cap falls. A replacement is rendered before the
 *       old target is released; a failed allocation or pass retains the last valid picture. The smaller picture
 *       rectangle uses the lower-left corner of the target, so distance changes do not themselves reallocate.</li>
 * </ul>
 */
public final class ViewscreenRenderTargets {

    /** Issue #215's picture width: the smallest picture, and still every small panel's. */
    public static final int TARGET_WIDTH = ViewscreenImage.SMALLEST.width();

    /** Issue #215's picture height. */
    public static final int TARGET_HEIGHT = ViewscreenImage.SMALLEST.height();

    /** The system property that turns the exterior pass off: {@code -Dvoidcraft.viewscreen.pass=off}. */
    public static final String PASS_PROPERTY = "voidcraft.viewscreen.pass";

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/viewscreen");
    private static final boolean VERBOSE = Boolean.getBoolean("voidcraft.bridgeDiagnostics");
    private static final long SUMMARY_INTERVAL_NANOS = 10_000_000_000L;

    private static final int MAX_CANDIDATES = 256;
    private final Slot[] slots;
    private final java.util.function.BooleanSupplier supported;
    private final Candidate[] candidates = new Candidate[MAX_CANDIDATES];
    // The local observer shares one pool entry. The flight seat resets on every unseated tick.
    private boolean tactical;
    private final ViewscreenPassScheduler scheduler = new ViewscreenPassScheduler();
    private final ViewscreenPassTimings timings = new ViewscreenPassTimings();
    private final ViewscreenPassBreakdown breakdown = new ViewscreenPassBreakdown(LOGGER, VERBOSE);
    // Retained after a frame strictly for the package-local evidence/test seam. This reports
    // scheduler facts, not a new rendering capability or an externally observable game state.
    private int lastEligibleCandidateCount;
    // First visible distant panel renders on frame zero rather than waiting two frames for an
    // arbitrary cadence boundary.
    private long frame = -1L;
    private long demandView;
    private long demandShip;
    private double demandPixels;
    private long demandFrame = Long.MIN_VALUE;
    private long resourceGeneration;
    private long zoomedView;
    private int zoom = ViewZoom.minimum();
    private boolean passesEnabled = !"off".equalsIgnoreCase(System.getProperty(PASS_PROPERTY, "on"));
    private boolean syncTiming;
    private long allocations;
    private int passesThisFrame;
    private long lastSummaryNanos = Long.MIN_VALUE;

    public ViewscreenRenderTargets() {
        this(RecoverableRenderTarget::create, ViewscreenWorldRenderer::supported);
    }

    ViewscreenRenderTargets(java.util.function.BiFunction<Integer, Integer, RenderTarget> allocator) {
        this(allocator, () -> true);
    }

    ViewscreenRenderTargets(java.util.function.BiFunction<Integer, Integer, RenderTarget> allocator,
            java.util.function.BooleanSupplier supported) {
        this.supported = supported;
        slots = new Slot[] {new Slot(allocator), new Slot(allocator)};
        for (int index = 0; index < candidates.length; index++) {
            candidates[index] = new Candidate();
        }
    }

    /**
     * A finished picture: the texture and the part of it the picture fills, from its lower-left corner.
     *
     * @param texture the colour texture
     * @param uMax the picture's right edge in texture coordinates
     * @param vMax the picture's top edge in texture coordinates
     * @param width the picture's width in pixels
     * @param height the picture's height in pixels
     */
    public record Picture(int texture, float uMax, float vMax, int width, int height) {
    }

    /** Measured state, including real resident capacity and allocation fallback; no GL queries per frame. */
    public record TargetStatus(long panelId, int targetWidth, int targetHeight, int pictureWidth,
            int pictureHeight, int allocationLimit, boolean ready) { }

    public java.util.List<TargetStatus> status() {
        return java.util.Arrays.stream(slots).map(slot -> new TargetStatus(slot.panelId,
                slot.target == null ? 0 : slot.target.width, slot.target == null ? 0 : slot.target.height,
                slot.ready ? slot.image.width() : 0, slot.ready ? slot.image.height() : 0,
                slot.policy.limit(), slot.ready)).toList();
    }

    /** A GUI may increase demand only for a currently eligible, already authorized local panel. */
    public void requestView(long viewKey, double pixels) {
        request(viewKey, 0, pixels);
    }

    public void requestShip(long shipId, double pixels) {
        request(0, shipId, pixels);
    }

    private void request(long viewKey, long shipId, double pixels) {
        if ((viewKey == 0 && shipId == 0) || !Double.isFinite(pixels) || pixels <= 0) return;
        if (demandFrame != frame || pixels > demandPixels) {
            demandView = viewKey;
            demandShip = shipId;
            demandPixels = pixels;
        }
        demandFrame = frame;
    }

    /** Resource reload is an explicit retry boundary; level/disconnect closes all resources. */
    public void resourcesReloaded() {
        resourceGeneration++;
    }

    /** Starts a new collection window for block-entity render submissions. */
    public void beginFrame() {
        frame++;
        passesThisFrame = 0;
    }

    /**
     * Offers the occupant's one local exterior image to the same bounded pool.
     *
     * @param pixels the real pixels it covers on screen, as {@link ViewscreenImage#guiCoverage} measures them; 0 keeps
     *     the smallest preset
     */
    public void submitVisual(ViewscreenPose pose, double pixels) {
        submitLocal(pose, pixels, false);
    }

    void submitTactical(ViewscreenPose pose, double pixels) {
        submitLocal(pose, pixels, true);
    }

    boolean tacticalOwner() {
        return tactical;
    }

    private void submitLocal(ViewscreenPose pose, double pixels, boolean fromTactical) {
        if (fromTactical != tactical) {
            clearVisual();
            tactical = fromTactical;
        }
        submit(Long.MAX_VALUE, 0L, 0.0, ViewscreenSignalState.NO_SIGNAL, Objects.requireNonNull(pose, "pose"));
        Candidate candidate = findCandidate(Long.MAX_VALUE);
        candidate.visual = true;
        if (Double.isFinite(pixels) && pixels > 0) {
            // As sharp as the screen it covers needs, within the player's viewscreen cap, as a demanded view is.
            var cap = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective();
            ViewscreenImage wanted = ViewscreenImage.forCoverage(1, 1, cap.viewscreenWidth(), cap.viewscreenHeight(),
                    pixels);
            if (wanted.width() > candidate.seenImage.width()) {
                candidate.seenImage = wanted;
            }
        }
    }

    /** @return the picture the local seat view is drawn at, while it has one; tests only */
    ViewscreenImage visualImage() {
        for (Candidate candidate : candidates) {
            if (candidate.panelId == Long.MAX_VALUE) {
                return candidate.seenImage;
            }
        }
        return null;
    }

    void clearSeat() {
        if (!tactical) {
            clearVisual();
        }
    }

    void clearTactical() {
        if (tactical) {
            clearVisual();
        }
    }

    /** Invalidates the local image at angle, chair and connection boundaries. */
    public void clearVisual() {
        tactical = false;
        for (Candidate candidate : candidates) {
            if (candidate.visual) {
                candidate.clear();
            }
        }
        for (Slot slot : slots) {
            if (slot.panelId == Long.MAX_VALUE) {
                releaseSlot(slot);
            }
        }
    }

    /** Retains the nearest tile observation for one validated panel identity in this frame. */
    public void submit(
            long panelId,
            long viewKey,
            double distanceMetres,
            ViewscreenSignalState signal,
            ViewscreenPose pose) {
        submit(panelId, viewKey, 0L, distanceMetres, signal, pose, ViewZoom.minimum(), ViewerView.FWD,
                ViewerHeader.Track.OFF, ViewscreenImage.SMALLEST, ViewscreenImage.SMALLEST);
    }

    /**
     * Retains one panel's observation in this frame: which ship it is on (whose bridge tactical picture its
     * image carries), the ship's viewer zoom, what the header says about the view, the picture its panel
     * needs and the picture it needs as it is being seen.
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
            ViewerHeader.Track track,
            ViewscreenImage panelImage,
            ViewscreenImage seenImage) {
        Candidate candidate = findCandidate(panelId);
        if (candidate.frame != frame || distanceMetres < candidate.distanceMetres) {
            candidate.set(frame, panelId, viewKey, distanceMetres, signal, pose);
            candidate.shipId = shipId;
            candidate.zoom = shipZoom;
            candidate.view = view;
            candidate.track = track;
            candidate.panelImage = Objects.requireNonNull(panelImage, "panelImage");
            candidate.seenImage = Objects.requireNonNull(seenImage, "seenImage");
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
            candidate.demanded = frame - demandFrame >= 0 && frame - demandFrame <= 1
                    && (demandView != 0 && candidate.viewKey == demandView
                    || demandShip != 0 && candidate.shipId == demandShip);
            if (candidate.demanded) {
                var cap = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective();
                ViewscreenImage gui = ViewscreenImage.forCoverage(1, candidate.panelImage.layout().tallestPanel(),
                        cap.viewscreenWidth(), cap.viewscreenHeight(), demandPixels);
                if (gui.width() > candidate.seenImage.width()) candidate.seenImage = gui;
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
                releaseSlot(slot);
            }
        }
        lease(first);
        lease(second);
        var cap = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective();
        for (Slot each : slots) {
            each.policy.configure(cap.viewscreenWidth(), resourceGeneration);
            if (each.target != null
                    && (each.target.width > cap.viewscreenWidth() || each.target.height > cap.viewscreenHeight())) {
                RecoverableRenderTarget.destroy(each.target);
                each.target = null;
                each.ready = false;
            }
        }
        if (!passesEnabled || !supported.getAsBoolean()) {
            for (Slot each : slots) each.ready = false;
            return;
        }
        // At most one pass this frame, at the scheduler's rate (ADR-0083 D1); under warp, each picture every frame.
        long now = System.nanoTime();
        Candidate zero = candidateIn(0, first, second);
        Candidate one = candidateIn(1, first, second);
        scheduler.setSharePercent(dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective()
                .workSharePercent());
        boolean live = dev.voidcraft.adapter.fabric.client.warp.WarpClient.moving(now);
        scheduler.setLive(live);
        int slot = scheduler.pick(frame, now, zero != null, zero == null ? 0.0 : zero.distanceMetres,
                one != null, one == null ? 0.0 : one.distanceMetres);
        if (slot != ViewscreenPassScheduler.NONE) {
            renderCandidate(slot, slot == 0 ? zero : one, partialTick, now);
            if (live && zero != null && one != null
                    && scheduler.pick(frame, now, true, zero.distanceMetres, true, one.distanceMetres) == 1 - slot) {
                renderCandidate(1 - slot, slot == 0 ? one : zero, partialTick, now);
            }
        }
    }

    private void releaseSlot(Slot slot) {
        dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.viewReloads()
                .removed(slot == slots[0] ? 0 : 1);
        slot.release();
    }

    /** Binds a slot to a candidate; a slot bound to a new panel has no picture and is due at once. */
    private void lease(Candidate candidate) {
        if (candidate == null) {
            return;
        }
        Slot slot = slotFor(candidate.panelId);
        if (slot.assign(candidate.panelId, candidate.viewKey)) {
            scheduler.leased(slot == slots[0] ? 0 : 1);
        }
    }

    /** @return the candidate leased to a slot this frame, or null */
    private Candidate candidateIn(int index, Candidate first, Candidate second) {
        long panelId = slots[index].panelId;
        if (panelId == 0L || slots[index].policy.limit() < 512) {
            return null;
        }
        if (first != null && first.panelId == panelId) {
            return first;
        }
        return second != null && second.panelId == panelId ? second : null;
    }

    private void renderCandidate(int index, Candidate candidate, float partialTick, long now) {
        Slot slot = slots[index];
        ViewscreenImage image = candidate.seenImage;
        if (slot.policy.limit() < 512) return;
        image = image.within(slot.policy.limit(), slot.policy.limit() / 16 * 9);
        RenderTarget previous = slot.target;
        var graphics = dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.effective();
        RenderTarget working = slot.prepareTarget(image, graphics.viewscreenWidth());
        if (slot.policy.limit() < graphics.viewscreenWidth()) {
            dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.viewReloads().failed(index);
        }
        if (working == null) {
            return;
        }
        boolean replacement = working != previous;
        if (replacement) {
            allocations++;
        }
        if (image.width() > working.width || image.height() > working.height) {
            image = image.within(working.width, working.height);
        }
        int zoom = zoomFor(candidate.viewKey, candidate.zoom);
        double fov = ViewZoom.fovDegrees(ViewscreenPose.VERTICAL_FOV_DEGREES, zoom);
        // The picture fills the target's lower-left corner; bindWrite(true) sets the viewport from these.
        working.viewWidth = image.width();
        working.viewHeight = image.height();
        if (syncTiming) {
            GL11.glFinish();
        }
        long start = System.nanoTime();
        passesThisFrame++;
        long passNanos = 0L;
        breakdown.begin(now);
        ProfilerFiller profiler = Minecraft.getInstance().getProfiler();
        profiler.push(ViewscreenPassBreakdown.SECTION);
        boolean completed = false;
        try {
            if (!ViewscreenWorldRenderer.render(working, candidate.pose, fov, partialTick)) {
                // Nothing was drawn (Fabulous graphics, or no level): the panel shows its status field rather
                // than an image left over from before. The attempt still counts, so it is not retried every
                // frame.
                slot.ready = false;
                scheduler.rendered(index, frame, now, 0L);
                return;
            }
            // The warp's pull is on what the camera sees, and never on the marks laid over it.
            dev.voidcraft.adapter.fabric.client.warp.WarpLight.screen(working,
                    axis(candidate.pose.forward()), axis(candidate.pose.up()), fov);
            try {
                // The picture's own pose and field of view: the reticle is part of the image, so it is on the
                // ship in the image wherever and however large the image is shown (ADR-0066 D3).
                profiler.push("overlay");
                if (!candidate.visual) {
                    ViewscreenTacticalOverlay.draw(working, slot.overlay, slot.reticle, candidate.pose, fov, zoom,
                            candidate.shipId, candidate.view, candidate.track, image);
                }
            } finally {
                profiler.popPush("finish");
                ViewscreenWorldRenderer.finish(working);
                if (syncTiming) {
                    GL11.glFinish();
                }
                profiler.pop();
            }
            passNanos = System.nanoTime() - start;
            completed = true;
        } catch (RuntimeException | OutOfMemoryError failure) {
            slot.failedPass(replacement, image.width());
            dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.viewReloads().failed(index);
            LOGGER.warn("viewscreen pass failed at {}x{}; next supported ceiling is {} pixels",
                    image.width(), image.height(), slot.policy.limit(), failure);
            scheduler.rendered(index, frame, now, 0L);
            return;
        } finally {
            profiler.pop();
            breakdown.end(passNanos);
            if (replacement) {
                if (completed) {
                    slot.target = working;
                    if (previous != null) {
                        RecoverableRenderTarget.destroy(previous);
                    }
                } else {
                    RecoverableRenderTarget.destroy(working);
                }
            }
        }
        if (slot.policy.limit() >= graphics.viewscreenWidth()) {
            dev.voidcraft.adapter.fabric.client.graphics.GraphicsSettingsHolder.viewReloads().applied(index);
        }
        timings.record(passNanos);
        if (scheduler.rendered(index, frame, now, passNanos)
                || lastSummaryNanos == Long.MIN_VALUE || now - lastSummaryNanos >= SUMMARY_INTERVAL_NANOS) {
            report(now, image);
        }
        slot.pose = candidate.pose;
        slot.shipId = candidate.shipId;
        slot.fovDegrees = fov;
        slot.zoom = zoom;
        boolean changedSize = !slot.ready || slot.image.width() != image.width();
        slot.image = image;
        slot.ready = true;
        if (changedSize && VERBOSE) {
            LOGGER.info("viewscreen target slot={} actual={}x{} picture={}x{} selectedCap={}x{} allocationLimit={}"
                            + " estimatedResidentBytes={}", index, working.width, working.height,
                    image.width(), image.height(),
                    graphics.viewscreenWidth(), graphics.viewscreenHeight(), slot.policy.limit(),
                    (long) working.width * working.height * 8);
        }
    }

    private static double[] axis(dev.voidcraft.model.space.WorldVector v) {
        return new double[] {v.x(), v.y(), v.z()};
    }

    private void report(long now, ViewscreenImage image) {
        lastSummaryNanos = now;
        String message = "viewscreen pass rate {} Hz near and {} Hz beyond 16 m: the last window's passes took"
                + " mean {} ms, p50 {} ms, p95 {} ms, targeting {}% of the time; this picture {}x{}";
        Object[] args = {
            String.format(Locale.ROOT, "%.1f", scheduler.nearHz()),
            String.format(Locale.ROOT, "%.1f", scheduler.distantHz()),
            String.format(Locale.ROOT, "%.2f", scheduler.lastMeanMs()),
            String.format(Locale.ROOT, "%.2f", scheduler.lastP50Ms()),
            String.format(Locale.ROOT, "%.2f", scheduler.lastP95Ms()),
            scheduler.sharePercent(),
            image.width(),
            image.height(),
        };
        if (VERBOSE) {
            LOGGER.info(message, args);
        } else {
            LOGGER.debug(message, args);
        }
    }

    /**
     * @param panelId selected camera/panel key
     * @return the current pooled picture, or empty before its first completed render
     */
    public Optional<Picture> pictureFor(long panelId) {
        for (Slot slot : slots) {
            if (slot.panelId == panelId && slot.ready && slot.target != null) {
                return Optional.of(slot.picture());
            }
        }
        return Optional.empty();
    }

    /** @return the texture of {@link #pictureFor}, for callers that sample the whole of it */
    public OptionalInt textureFor(long panelId) {
        return pictureFor(panelId).map(picture -> OptionalInt.of(picture.texture())).orElse(OptionalInt.empty());
    }

    /**
     * Finds a completed image of a view for the full-screen interaction view.
     *
     * <p>The physical tile uses {@link #pictureFor(long)} and therefore can show only its own eligible
     * panel lease. A full-screen menu holds the view key rather than a client-only rectangle identity, so
     * it may consume any currently active local panel for that same view without gaining world data or
     * scheduling an additional pass.
     */
    public Optional<Picture> pictureForView(long viewKey) {
        Slot slot = readyView(viewKey);
        return slot == null ? Optional.empty() : Optional.of(slot.picture());
    }

    /**
     * A completed image of one ship's main viewer, whichever of her screens it was rendered for: a console
     * preview's picture. Every screen on a ship shows the same view, so any of them will do.
     *
     * @param shipId the ship's engine id
     * @return the picture, empty while none of her screens has an image this frame
     */
    public Optional<Picture> pictureForShip(long shipId) {
        for (Slot slot : slots) {
            if (shipId != 0L && slot.shipId == shipId && slot.ready && slot.target != null) {
                return Optional.of(slot.picture());
            }
        }
        return Optional.empty();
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

    /** The completed local observer's pose; it has no authoritative viewer identity. */
    public Optional<ViewscreenPose> visualPose() {
        for (Slot slot : slots) {
            if (slot.panelId == Long.MAX_VALUE && slot.ready && slot.target != null) {
                return Optional.ofNullable(slot.pose);
            }
        }
        return Optional.empty();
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

    /** @return every exterior pass's cost since the level was entered */
    ViewscreenPassTimings passTimings() {
        return timings;
    }

    /** @return the pass scheduler, for the capture harness's rate */
    ViewscreenPassScheduler scheduler() {
        return scheduler;
    }

    /** @return how many framebuffers have been created or grown since the level was entered */
    long allocations() {
        return allocations;
    }

    /** @return how many exterior passes ran in the last frame: never more than one */
    int passesThisFrame() {
        return passesThisFrame;
    }

    /** @return the pixels each slot's framebuffer holds, then the picture last rendered into it: {w, h, pw, ph} */
    int[][] slotSizes() {
        int[][] sizes = new int[slots.length][];
        for (int index = 0; index < slots.length; index++) {
            Slot slot = slots[index];
            sizes[index] = slot.target == null
                    ? new int[] {0, 0, 0, 0}
                    : new int[] {slot.target.width, slot.target.height, slot.image.width(), slot.image.height()};
        }
        return sizes;
    }

    /** Turns the exterior pass on or off, as {@code -Dvoidcraft.viewscreen.pass=off} does at start-up. */
    void passesEnabled(boolean enabled) {
        passesEnabled = enabled;
    }

    /** @return whether the exterior pass runs */
    boolean passesEnabled() {
        return passesEnabled;
    }

    /** Makes each timed pass wait for the GPU on both sides, so its time includes the GPU's work. */
    void syncTiming(boolean sync) {
        syncTiming = sync;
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
        tactical = false;
        for (Candidate candidate : candidates) {
            candidate.clear();
        }
        for (Slot slot : slots) {
            if (slot.target != null) {
                RecoverableRenderTarget.destroy(slot.target);
                slot.target = null;
            }
            releaseSlot(slot);
        }
        lastEligibleCandidateCount = 0;
        frame = -1L;
        demandFrame = Long.MIN_VALUE;
        demandView = 0;
        demandShip = 0;
        resourceGeneration++;
        scheduler.reset();
        timings.clear();
        allocations = 0L;
        lastSummaryNanos = Long.MIN_VALUE;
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
        if (left != null && right != null && left.demanded != right.demanded) return left.demanded;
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
        private boolean visual;
        private boolean demanded;
        private double distanceMetres;
        private ViewscreenSignalState signal = ViewscreenSignalState.NO_SIGNAL;
        private ViewscreenPose pose;
        private int zoom = ViewZoom.minimum();
        private ViewerView view = ViewerView.FWD;
        private ViewerHeader.Track track = ViewerHeader.Track.OFF;
        private ViewscreenImage panelImage = ViewscreenImage.SMALLEST;
        private ViewscreenImage seenImage = ViewscreenImage.SMALLEST;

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
            visual = false;
            demanded = false;
        }

        private boolean eligible(long currentFrame) {
            return frame == currentFrame
                    && panelId > 0L
                    && distanceMetres <= ViewscreenRenderPlan.MAX_DISTANCE_METRES
                    && (visual || signal == ViewscreenSignalState.LIVE || signal == ViewscreenSignalState.DEGRADED);
        }

        private void clear() {
            frame = Long.MIN_VALUE;
            panelId = 0L;
            viewKey = 0L;
            shipId = 0L;
            visual = false;
            demanded = false;
            distanceMetres = 0.0;
            signal = ViewscreenSignalState.NO_SIGNAL;
            pose = null;
            zoom = ViewZoom.minimum();
            view = ViewerView.FWD;
            track = ViewerHeader.Track.OFF;
            panelImage = ViewscreenImage.SMALLEST;
            seenImage = ViewscreenImage.SMALLEST;
        }
    }

    static final class Slot {
        private final java.util.function.BiFunction<Integer, Integer, RenderTarget> allocator;

        Slot(java.util.function.BiFunction<Integer, Integer, RenderTarget> allocator) {
            this.allocator = allocator;
        }

        private long panelId;
        private long viewKey;
        private long shipId;
        RenderTarget target;
        final ViewscreenAllocationPolicy policy = new ViewscreenAllocationPolicy();
        private ViewscreenPose pose;
        private double fovDegrees = ViewscreenPose.VERTICAL_FOV_DEGREES;
        private int zoom = ViewZoom.minimum();
        boolean ready;
        private ViewscreenImage image = ViewscreenImage.SMALLEST;
        private final TacticalOverlayView overlay = new TacticalOverlayView();
        /** The console's target reticle on this panel's own picture (Issue #505). */
        private final dev.voidcraft.adapter.fabric.client.bridge.HoloTargetReticle reticle =
                new dev.voidcraft.adapter.fabric.client.bridge.HoloTargetReticle();

        /** @return true if this assignment displaced a prior panel image: a different panel starts again */
        private boolean assign(long nextPanelId, long nextViewKey) {
            boolean changed = panelId != nextPanelId || viewKey != nextViewKey;
            if (changed) {
                ready = false;
                pose = null;
                shipId = 0L;
            }
            panelId = nextPanelId;
            viewKey = nextViewKey;
            return changed;
        }

        private void release() {
            panelId = 0L;
            viewKey = 0L;
            shipId = 0L;
            pose = null;
            ready = false;
        }

        void failedPass(boolean replacement, int width) {
            policy.failed(width);
            if (!replacement) ready = false;
        }

        /** Builds a replacement without discarding the last completed picture. */
        RenderTarget prepareTarget(ViewscreenImage wanted, int selectedCap) {
            while (policy.limit() >= 512) {
                int cap = policy.limit();
                ViewscreenImage image = wanted.within(cap, cap / 16 * 9);
                ViewscreenTargetSize size = ViewscreenTargetSize.choose(target == null ? 0 : target.width,
                        target == null ? 0 : target.height, image.width(), image.height(), cap, cap / 16 * 9);
                if (target != null && target.width == size.width() && target.height == size.height()) return target;
                RenderTarget next = null;
                try {
                    next = allocator.apply(size.width(), size.height());
                    next.setClearColor(0.01f, 0.02f, 0.03f, 1.0f);
                    return next;
                } catch (RuntimeException | OutOfMemoryError failed) {
                    if (next != null) RecoverableRenderTarget.destroy(next);
                    policy.failed(size.width());
                    LOGGER.warn("viewscreen allocation failed {}x{} (cap {}); falling back to {} pixels",
                            size.width(), size.height(), selectedCap, policy.limit(), failed);
                }
            }
            return null;
        }

        private Picture picture() {
            return new Picture(target.getColorTextureId(), extent(image.width(), target.width),
                    extent(image.height(), target.height), image.width(), image.height());
        }

        /**
         * How far across the texture a picture reaches. A picture narrower than its target stops half a texel
         * short of its edge, so nearest sampling never reads the texel beyond it.
         */
        private static float extent(int picture, int target) {
            return picture >= target ? 1.0f : (picture - 0.5f) / target;
        }
    }
}
