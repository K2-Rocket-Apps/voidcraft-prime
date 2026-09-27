package dev.voidcraft.adapter.fabric.client.render;

import static org.junit.jupiter.api.Assertions.assertFalse;

import java.util.ArrayDeque;
import java.util.Queue;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Review probe: {@code LevelRenderer.setupRender} in 1.20.1 compares {@code Math.floor(camera / 8.0)}
 * (not {@code Math.floor(camera)}) against {@code prevCamX/Y/Z} — read from the mapped client jar with
 * {@code javap -c}: {@code ldc2_w 8.0d; ddiv; invokestatic Math.floor} before each {@code prevCam*}
 * comparison. {@code SecondaryPassVisibilityTest} modelled the comparison without the {@code / 8}, so it
 * could not see that {@link SecondaryPassVisibility#enter} primed the fields with the wrong values.
 */
class SecondaryPassVisibilityVanillaCellTest {

    /** The fields, with setupRender's full-rebuild decision exactly as the 1.20.1 bytecode makes it. */
    private static final class VanillaFields implements SecondaryPassVisibility.Fields<String> {
        double prevCamX = Math.floor(10.0 / 8.0);
        double prevCamY = Math.floor(64.0 / 8.0);
        double prevCamZ = Math.floor(-3.0 / 8.0);
        double prevCamRotX;
        double prevCamRotY;
        boolean needsFullUpdate;
        long nextFullUpdateMillis;
        double transparentOldX;
        double transparentOldY;
        double transparentOldZ;
        final Queue<String> compiled = new ArrayDeque<>();

        /** @return whether setupRender starts a full, asynchronous visibility rebuild from this camera */
        boolean setupRenderRequestsRebuild(double x, double y, double z) {
            double cellX = Math.floor(x / 8.0);
            double cellY = Math.floor(y / 8.0);
            double cellZ = Math.floor(z / 8.0);
            needsFullUpdate = needsFullUpdate || cellX != prevCamX || cellY != prevCamY || cellZ != prevCamZ;
            prevCamX = cellX;
            prevCamY = cellY;
            prevCamZ = cellZ;
            boolean rebuild = needsFullUpdate;
            needsFullUpdate = false;
            return rebuild;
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
    @DisplayName("the hull camera must not start a full visibility rebuild of the shared graph")
    void hullCameraRequestsNoRebuildAgainstVanillaCells() {
        VanillaFields fields = new VanillaFields();
        SecondaryPassVisibility<String> visibility = new SecondaryPassVisibility<>();
        visibility.enter(fields, 40.7, 70.2, -30.9);
        boolean rebuild = fields.setupRenderRequestsRebuild(40.7, 70.2, -30.9);
        visibility.exit(fields);
        assertFalse(rebuild, "enter() primed prevCam with floor(x) but setupRender compares floor(x / 8): "
                + "every secondary pass starts a full rebuild of the main view's graph from the hull camera");
    }
}
