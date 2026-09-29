package dev.voidcraft.domain.tractor;

import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.tractor.TractorFaultCode;
import java.util.Objects;
import java.util.Optional;

/**
 * Where a DOCK beam may lead a craft (ADR-0081 D3): the one question the tractor system asks of whatever
 * owns a ship's dock points. A hangar bay's dock cell is the dock point the server ships
 * ({@code HangarService}), and a ship with no registered bay has none.
 *
 * <p>The answer is geometry the tractor system then holds for the life of the link — the dock point and
 * its attitude in the carrier's model space, the craft's reference point and attitude in her own — so a
 * DOCK link asks this once, when it begins, and never per tick. A refusal is named:
 * {@link TractorFaultCode#NO_DOCK_POINT} when the carrier has no dock point for any craft,
 * {@link TractorFaultCode#DOCK_UNFIT} when it has one but this hull does not fit it.
 */
@CalledOn(ThreadRole.GAME)
@FunctionalInterface
public interface TractorDocks {

    /** A server with no dock points: every DOCK is refused {@code NO_DOCK_POINT}. */
    TractorDocks NONE = (source, emitter, target) ->
            Resolution.refused(TractorFaultCode.NO_DOCK_POINT, "no dock points on this server");

    /**
     * The dock point a DOCK beam from one emitter would lead one hull to.
     *
     * @param source the carrier, the incarnation the command was admitted for
     * @param emitter the emitter's cell centre, the carrier's model space
     * @param target the hull the beam holds
     * @return the dock point, or the named refusal
     */
    Resolution resolve(ShipHandle source, ModelPoint emitter, ShipHandle target);

    /**
     * One dock point for one craft.
     *
     * @param name what the dock is called, such as a bay's name, for {@code inspect tractor}
     * @param dock where the craft's reference point comes to rest, the carrier's model space
     * @param dockForward the direction the craft's forward axis lies along when docked, carrier model axes
     * @param dockUp the direction the craft's up axis lies along when docked, carrier model axes
     * @param reference the craft's point that is brought to the dock point, her own model space
     * @param craftForward the craft's forward axis, her model axes
     * @param craftUp the craft's up axis, her model axes
     */
    record DockPoint(String name, ModelPoint dock, ModelVector dockForward, ModelVector dockUp,
            ModelPoint reference, ModelVector craftForward, ModelVector craftUp) {

        public DockPoint {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(dock, "dock");
            Objects.requireNonNull(dockForward, "dockForward");
            Objects.requireNonNull(dockUp, "dockUp");
            Objects.requireNonNull(reference, "reference");
            Objects.requireNonNull(craftForward, "craftForward");
            Objects.requireNonNull(craftUp, "craftUp");
            if (name.isBlank()) {
                throw new IllegalArgumentException("a dock point is named");
            }
            requireFrame(dockForward, dockUp, "dock");
            requireFrame(craftForward, craftUp, "craft");
        }

        private static void requireFrame(ModelVector forward, ModelVector up, String which) {
            if (!(Math.abs(forward.length() - 1.0) < 1e-6) || !(Math.abs(up.length() - 1.0) < 1e-6)
                    || !(Math.abs(forward.dot(up)) < 1e-6)) {
                throw new IllegalArgumentException("the " + which + " forward and up axes must be perpendicular"
                        + " unit vectors");
            }
        }
    }

    /**
     * A dock point, or why there is none.
     *
     * @param point the dock point
     * @param refusal the named refusal
     * @param detail the numbers behind a refusal, for diagnostics; empty for a dock point
     */
    record Resolution(Optional<DockPoint> point, Optional<TractorFaultCode> refusal, String detail) {

        public Resolution {
            Objects.requireNonNull(point, "point");
            Objects.requireNonNull(refusal, "refusal");
            Objects.requireNonNull(detail, "detail");
            if (point.isPresent() == refusal.isPresent()) {
                throw new IllegalArgumentException("a dock resolves to a point or a refusal, never both");
            }
            refusal.ifPresent(code -> {
                if (code != TractorFaultCode.NO_DOCK_POINT && code != TractorFaultCode.DOCK_UNFIT) {
                    throw new IllegalArgumentException("a dock is refused NO_DOCK_POINT or DOCK_UNFIT, not " + code);
                }
            });
        }

        /**
         * @param point the dock point
         * @return a resolution to it
         */
        public static Resolution of(DockPoint point) {
            return new Resolution(Optional.of(point), Optional.empty(), "");
        }

        /**
         * @param code {@code NO_DOCK_POINT} or {@code DOCK_UNFIT}
         * @param detail why
         * @return the refusal
         */
        public static Resolution refused(TractorFaultCode code, String detail) {
            return new Resolution(Optional.empty(), Optional.of(code), detail);
        }
    }
}
