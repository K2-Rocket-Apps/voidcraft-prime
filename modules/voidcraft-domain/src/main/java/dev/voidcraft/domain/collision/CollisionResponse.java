package dev.voidcraft.domain.collision;

import dev.voidcraft.model.space.WorldVector;

/** Admission of a resolved geometric contact against the measured normal response. */
enum CollisionResponse {
    MEASURED, NO_RESPONSE, UNEXPLAINED_RESPONSE, NON_DAMAGING_REST;

    static final double REST_SPEED = 0.35;
    static final double RESPONSE_FLOOR = 0.20;

    static CollisionResponse classify(double closing, WorldVector deltaA, WorldVector deltaB, WorldVector normal,
            boolean fixedA, boolean fixedB) {
        if (closing <= REST_SPEED) {
            return NON_DAMAGING_REST;
        }
        double a = deltaA.dot(normal);
        double b = -deltaB.dot(normal);
        double required = Math.max(RESPONSE_FLOOR, closing * 0.015);
        if ((!fixedA && a < -RESPONSE_FLOOR) || (!fixedB && b < -RESPONSE_FLOOR)) {
            return UNEXPLAINED_RESPONSE;
        }
        if ((fixedA || a > 0) && (fixedB || b > 0) && a + b >= required) {
            return MEASURED;
        }
        return NO_RESPONSE;
    }
}
