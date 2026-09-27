package dev.voidcraft.adapter.fabric.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Queue;

/**
 * Keeps a secondary world render from steering the main view's chunk visibility.
 *
 * <p>{@code LevelRenderer} keeps one visibility graph and one set of "where was the camera last
 * frame" fields, and {@code setupRender} drives both from whichever camera it is handed. With the
 * viewscreen's hull camera re-entering it every frame, the two cameras fought over them:
 *
 * <ul>
 *   <li>{@code prevCamX/Y/Z} — the camera's 8-block cell, {@code Math.floor(camera / 8.0)}, as 1.20.1's
 *       {@code setupRender} computes it. A camera whose cell changed since the last frame requests a full
 *       visibility rebuild, which runs asynchronously from <em>that</em> camera's position and then
 *       replaces the shared graph. Two cameras metres apart requested one every frame, each from its
 *       own position, so sections popped in and out of the player's view.</li>
 *   <li>{@code nextFullUpdateMillis} — a deferred full rebuild {@code updateRenderChunks} schedules when it
 *       meets a section whose neighbours are not loaded yet. {@code setupRender} turns an expired one into
 *       {@code needsFullRenderChunkUpdate} on the spot, so a deadline the main view set would otherwise
 *       come due inside the nested pass and start the rebuild from the hull camera.</li>
 *   <li>{@code needsFullRenderChunkUpdate} — a rebuild the main view had asked for would be consumed,
 *       and started from the hull camera.</li>
 *   <li>{@code recentlyCompiledChunks} — freshly compiled sections are folded into the graph
 *       incrementally, relative to the camera of the pass that drains the queue.</li>
 *   <li>{@code x/y/zTransparentOld} — a camera more than a block from the last translucency sort
 *       re-sorts translucent geometry (water, glass, translucent ship blocks) for itself; the shared
 *       sorted buffers were then sorted for the other camera.</li>
 *   <li>{@code prevCamRotX/Y} — the frustum is re-applied only when the rotation changes; after a
 *       secondary pass the in-frustum list, and the Valkyrien Skies ship sections appended to it, are
 *       the hull camera's.</li>
 * </ul>
 *
 * <p>So: before the nested pass, the position fields are set to the secondary camera's own values
 * (so it asks for no rebuild and no re-sort), a pending rebuild and any deferred-rebuild deadline are set
 * aside, the compiled queue is set
 * aside, and the rotation is made unequal to anything so the pass applies its own frustum. After it,
 * every field is put back, the set-aside rebuild request and deadline are honoured (a deadline the pass
 * itself set was set for the hull camera's graph walk and is dropped), the queue is restored, and the
 * rotation is again made unequal to anything, so the next main frame re-applies <em>its</em> frustum —
 * which also has Valkyrien Skies rebuild its ship section list for the main camera, without this code
 * naming any Valkyrien Skies type. The secondary pass reads the main view's graph filtered by its own
 * frustum; it never writes the graph.
 *
 * <p>Engine-free, so the save-and-restore rule is proved by a unit test against plain fields
 * ({@code SecondaryPassVisibilityTest}); the real fields are reached through the client mixin
 * accessor.
 *
 * @param <T> the compiled-section type held in the queue
 */
public final class SecondaryPassVisibility<T> {

    /** The level renderer's visibility fields, as the mixin accessor exposes them. */
    public interface Fields<T> {

        double prevCamX();

        double prevCamY();

        double prevCamZ();

        void prevCam(double x, double y, double z);

        double prevCamRotX();

        double prevCamRotY();

        void prevCamRot(double x, double y);

        boolean needsFullUpdate();

        void needsFullUpdate(boolean value);

        /** @return the deferred full-rebuild deadline, epoch milliseconds, or 0 when none is pending */
        long nextFullUpdateMillis();

        void nextFullUpdateMillis(long value);

        double transparentOldX();

        double transparentOldY();

        double transparentOldZ();

        void transparentOld(double x, double y, double z);

        Queue<T> recentlyCompiled();
    }

    private final List<T> setAside = new ArrayList<>();
    private boolean entered;
    private double prevCamX;
    private double prevCamY;
    private double prevCamZ;
    private boolean needsFullUpdate;
    private long nextFullUpdateMillis;
    private double transparentOldX;
    private double transparentOldY;
    private double transparentOldZ;

    /**
     * Prepares the fields for a nested pass from a camera at a world position.
     *
     * @param fields the level renderer's fields
     * @param cameraX the secondary camera, metres east
     * @param cameraY the secondary camera, metres up
     * @param cameraZ the secondary camera, metres south
     * @throws IllegalStateException when already entered
     */
    public void enter(Fields<T> fields, double cameraX, double cameraY, double cameraZ) {
        Objects.requireNonNull(fields, "fields");
        if (entered) {
            throw new IllegalStateException("secondary pass visibility already entered");
        }
        entered = true;
        prevCamX = fields.prevCamX();
        prevCamY = fields.prevCamY();
        prevCamZ = fields.prevCamZ();
        needsFullUpdate = fields.needsFullUpdate();
        nextFullUpdateMillis = fields.nextFullUpdateMillis();
        transparentOldX = fields.transparentOldX();
        transparentOldY = fields.transparentOldY();
        transparentOldZ = fields.transparentOldZ();
        // setupRender compares the camera's 8-block cell, Math.floor(camera / 8.0), against these
        // (read from the 1.20.1 bytecode), so the hull camera finds itself exactly in "last frame's"
        // cell and requests no rebuild of its own.
        fields.prevCam(cell(cameraX), cell(cameraY), cell(cameraZ));
        fields.needsFullUpdate(false);
        fields.nextFullUpdateMillis(0L);
        fields.transparentOld(cameraX, cameraY, cameraZ);
        fields.prevCamRot(Double.NaN, Double.NaN);
        setAside.clear();
        Queue<T> queue = fields.recentlyCompiled();
        for (T compiled = queue.poll(); compiled != null; compiled = queue.poll()) {
            setAside.add(compiled);
        }
    }

    /**
     * Restores the fields after the nested pass, whether it completed or threw.
     *
     * @param fields the level renderer's fields
     */
    public void exit(Fields<T> fields) {
        Objects.requireNonNull(fields, "fields");
        if (!entered) {
            return;
        }
        entered = false;
        fields.prevCam(prevCamX, prevCamY, prevCamZ);
        // A rebuild the main view had requested is still owed; one a legitimate change requested
        // during the pass (a render-distance change, say) is kept too.
        fields.needsFullUpdate(needsFullUpdate || fields.needsFullUpdate());
        fields.nextFullUpdateMillis(nextFullUpdateMillis);
        fields.transparentOld(transparentOldX, transparentOldY, transparentOldZ);
        // NaN is unequal to every rotation, so the next main setupRender re-applies its own frustum.
        fields.prevCamRot(Double.NaN, Double.NaN);
        Queue<T> queue = fields.recentlyCompiled();
        queue.addAll(setAside);
        setAside.clear();
    }

    /**
     * The cell {@code LevelRenderer.setupRender} keeps in {@code prevCamX/Y/Z} for one axis.
     *
     * @param coordinate a camera coordinate, metres
     * @return {@code Math.floor(coordinate / 8.0)}, exactly as vanilla computes it
     */
    public static double cell(double coordinate) {
        return Math.floor(coordinate / 8.0);
    }

    /** @return whether a nested pass is between {@link #enter} and {@link #exit} */
    public boolean entered() {
        return entered;
    }
}
