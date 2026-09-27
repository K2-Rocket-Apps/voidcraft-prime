package dev.voidcraft.adapter.fabric.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0065 D3: a secondary pass reads the main view's visibility graph and leaves every field it touched
 * as the main view had it — except the rotation, which is left unequal to anything so the main view
 * re-applies its own frustum on its next frame.
 */
class SecondaryPassVisibilityTest {

    /** Plain fields standing in for LevelRenderer's, with what setupRender would do to them. */
    private static final class Fields implements SecondaryPassVisibility.Fields<String> {
        // Cells of a main camera at (10.2, 64.5, -3.1): setupRender keeps floor(camera / 8), not blocks.
        double prevCamX = 1.0;
        double prevCamY = 8.0;
        double prevCamZ = -1.0;
        double prevCamRotX = 7.0;
        double prevCamRotY = -44.0;
        boolean needsFullUpdate;
        long nextFullUpdateMillis;
        long now = 1_000L;
        double transparentOldX = 10.2;
        double transparentOldY = 64.5;
        double transparentOldZ = -3.1;
        final Queue<String> compiled = new ArrayDeque<>();

        /**
         * What LevelRenderer.setupRender decides for a camera, as the 1.20.1 bytecode makes it: whether it
         * asks for a full rebuild (its 8-block cell, {@code floor(camera / 8)}, differs from "last frame's",
         * or a deferred-rebuild deadline has expired) and whether it re-sorts translucency (moved a block
         * from the last sort); it drains the compiled queue and re-applies its frustum on any rotation
         * change.
         */
        boolean[] setupRender(double cameraX, double cameraY, double cameraZ, double rotX, double rotY) {
            double cellX = Math.floor(cameraX / 8.0);
            double cellY = Math.floor(cameraY / 8.0);
            double cellZ = Math.floor(cameraZ / 8.0);
            needsFullUpdate = needsFullUpdate || cellX != prevCamX || cellY != prevCamY || cellZ != prevCamZ;
            if (nextFullUpdateMillis > 0L && now > nextFullUpdateMillis) {
                needsFullUpdate = true;
                nextFullUpdateMillis = 0L;
            }
            prevCamX = cellX;
            prevCamY = cellY;
            prevCamZ = cellZ;
            boolean rebuild = needsFullUpdate;
            needsFullUpdate = false;
            compiled.clear();
            boolean applied = rotX != prevCamRotX || rotY != prevCamRotY;
            prevCamRotX = rotX;
            prevCamRotY = rotY;
            double dx = cameraX - transparentOldX;
            double dy = cameraY - transparentOldY;
            double dz = cameraZ - transparentOldZ;
            boolean resort = dx * dx + dy * dy + dz * dz > 1.0;
            return new boolean[] {rebuild, applied, resort};
        }

        @Override
        public double prevCamX() {
            return prevCamX;
        }

        @Override
        public double prevCamY() {
            return prevCamY;
        }

        @Override
        public double prevCamZ() {
            return prevCamZ;
        }

        @Override
        public void prevCam(double x, double y, double z) {
            prevCamX = x;
            prevCamY = y;
            prevCamZ = z;
        }

        @Override
        public double prevCamRotX() {
            return prevCamRotX;
        }

        @Override
        public double prevCamRotY() {
            return prevCamRotY;
        }

        @Override
        public void prevCamRot(double x, double y) {
            prevCamRotX = x;
            prevCamRotY = y;
        }

        @Override
        public boolean needsFullUpdate() {
            return needsFullUpdate;
        }

        @Override
        public void needsFullUpdate(boolean value) {
            needsFullUpdate = value;
        }

        @Override
        public long nextFullUpdateMillis() {
            return nextFullUpdateMillis;
        }

        @Override
        public void nextFullUpdateMillis(long value) {
            nextFullUpdateMillis = value;
        }

        @Override
        public double transparentOldX() {
            return transparentOldX;
        }

        @Override
        public double transparentOldY() {
            return transparentOldY;
        }

        @Override
        public double transparentOldZ() {
            return transparentOldZ;
        }

        @Override
        public void transparentOld(double x, double y, double z) {
            transparentOldX = x;
            transparentOldY = y;
            transparentOldZ = z;
        }

        @Override
        public Queue<String> recentlyCompiled() {
            return compiled;
        }
    }

    @Test
    @DisplayName("the hull camera asks for no rebuild and no re-sort, and applies its own frustum")
    void theSecondaryCameraChangesNothingShared() {
        Fields fields = new Fields();
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.enter(fields, 40.7, 70.2, -30.9);
        boolean[] decided = fields.setupRender(40.7, 70.2, -30.9, 7.0, -44.0);
        assertFalse(decided[0], "no full visibility rebuild from the hull camera's position");
        assertTrue(decided[1], "the frustum is re-applied for the hull camera even at the main view's rotation");
        assertFalse(decided[2], "no translucency re-sort for the hull camera");
        visibility.exit(fields);
    }

    @Test
    @DisplayName("afterwards every main-view field is back, and the main view re-applies its frustum")
    void theMainViewGetsItsStateBack() {
        Fields fields = new Fields();
        fields.compiled.add("section-a");
        fields.compiled.add("section-b");
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.enter(fields, 40.7, 70.2, -30.9);
        fields.setupRender(40.7, 70.2, -30.9, 12.0, 3.0);
        visibility.exit(fields);

        assertEquals(1.0, fields.prevCamX);
        assertEquals(8.0, fields.prevCamY);
        assertEquals(-1.0, fields.prevCamZ);
        assertEquals(10.2, fields.transparentOldX);
        assertEquals(64.5, fields.transparentOldY);
        assertEquals(-3.1, fields.transparentOldZ);
        assertEquals(List.of("section-a", "section-b"), List.copyOf(fields.compiled),
                "freshly compiled sections are left for the main view to fold in");
        boolean[] main = fields.setupRender(10.4, 64.9, -2.5, 7.0, -44.0);
        assertFalse(main[0], "the main view does not see a camera move it never made");
        assertTrue(main[1], "the main view re-applies its own frustum, so the in-frustum list is its own again");
        assertFalse(main[2], "and does not re-sort translucency it had already sorted");
    }

    @Test
    @DisplayName("a rebuild the main view had asked for is still owed after the pass")
    void aPendingRebuildSurvives() {
        Fields fields = new Fields();
        fields.needsFullUpdate = true;
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.enter(fields, 40.7, 70.2, -30.9);
        assertFalse(fields.setupRender(40.7, 70.2, -30.9, 1.0, 1.0)[0], "not started from the hull camera");
        visibility.exit(fields);
        assertTrue(fields.needsFullUpdate, "still owed to the main view");
    }

    @Test
    @DisplayName("the hull camera is primed with vanilla's 8-block cell, not its block")
    void primedWithTheVanillaCell() {
        Fields fields = new Fields();
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.enter(fields, 40.7, 70.2, -30.9);
        assertEquals(5.0, fields.prevCamX);
        assertEquals(8.0, fields.prevCamY);
        assertEquals(-4.0, fields.prevCamZ);
        visibility.exit(fields);
    }

    @Test
    @DisplayName("a deferred-rebuild deadline that expires during the pass is not spent on the hull camera")
    void anExpiredDeadlineIsNotSpentOnTheHullCamera() {
        Fields fields = new Fields();
        fields.nextFullUpdateMillis = 900L;
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.enter(fields, 40.7, 70.2, -30.9);
        assertFalse(fields.setupRender(40.7, 70.2, -30.9, 1.0, 1.0)[0],
                "an expired deadline must not start a rebuild from the hull camera");
        visibility.exit(fields);
        assertEquals(900L, fields.nextFullUpdateMillis, "the main view's deadline is still pending");
        assertTrue(fields.setupRender(10.4, 64.9, -2.5, 7.0, -44.0)[0],
                "and the main view's next frame spends it on its own camera");
    }

    @Test
    @DisplayName("a deadline the nested pass set for its own graph walk is dropped")
    void aDeadlineSetDuringThePassIsDropped() {
        Fields fields = new Fields();
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.enter(fields, 40.7, 70.2, -30.9);
        fields.nextFullUpdateMillis = 1_500L;
        visibility.exit(fields);
        assertEquals(0L, fields.nextFullUpdateMillis);
    }

    @Test
    @DisplayName("a pass that threw still restores, entering twice is refused, and exit without enter is harmless")
    void lifecycle() {
        Fields fields = new Fields();
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.exit(fields);
        assertEquals(1.0, fields.prevCamX);
        visibility.enter(fields, 0.0, 0.0, 0.0);
        assertThrows(IllegalStateException.class, () -> visibility.enter(fields, 1.0, 1.0, 1.0));
        visibility.exit(fields);
        assertFalse(visibility.entered());
        assertEquals(1.0, fields.prevCamX);
    }
}
