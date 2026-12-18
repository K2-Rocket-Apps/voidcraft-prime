package dev.voidcraft.verification.contact;

import org.joml.Vector3d;
import org.joml.Vector3dc;

/**
 * One isolated, continuously owned body at a fixed timestep. Inputs are
 * residual impulses AFTER subtracting known forces and contact. This is
 * only a forecast for the midpoint calculation. Never apply it as a force.
 */
final class LoadHistory {
    private final Vector3d[] prior = {new Vector3d(), new Vector3d(), new Vector3d()};
    private int samples;

    void reset() {
        samples = 0;
    }

    void observe(Vector3dc residual) {
        if (!residual.isFinite()) {
            reset();
            return;
        }
        prior[2].set(prior[1]);
        prior[1].set(prior[0]);
        prior[0].set(residual);
        if (samples < 3) samples++;
    }

    boolean forecast(Vector3d destination) {
        if (samples == 0) return false;
        destination.set(prior[0]);
        if (samples < 3) return true;
        // Minmod extrapolation. Never extend a reversal or a one-sample jump.
        for (int i = 0; i < 3; i++) {
            double x = prior[0].get(i);
            double d = x - prior[1].get(i);
            double previous = prior[1].get(i) - prior[2].get(i);
            if (d * previous > 0) {
                double next = x + Math.copySign(Math.min(Math.abs(previous), Math.abs(d)), d);
                if (Double.isFinite(next)) destination.setComponent(i, next);
            }
        }
        return true;
    }
}
