package dev.voidcraft.adapter.vs;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * A controller with a field of a class its loader cannot find, so {@code Class.getDeclaredFields()} throws
 * {@code NoClassDefFoundError}. The test that uses it loads this class through a loader that hides
 * {@link HiddenElement}. It implements the interface itself, not through {@link RecordingDragController},
 * because a class in another loader cannot extend a package-private one.
 */
final class HiddenFieldTypeController implements DragController {

    private final HiddenElement element = null;

    /** @return the field, so the class is not trimmed to nothing */
    HiddenElement element() {
        return element;
    }

    @Override
    public void enableDrag() {
    }

    @Override
    public void disableDrag() {
    }

    @Override
    public void enableLift() {
    }

    @Override
    public void disableLift() {
    }

    @Override
    public void enableRotDrag() {
    }

    @Override
    public void disableRotDrag() {
    }

    @Override
    public Vector3dc getDragForce() {
        return new Vector3d();
    }

    @Override
    public Vector3dc getLiftForce() {
        return new Vector3d();
    }

    @Override
    public void setWindDirection(double x, double y, double z, String source) {
    }

    @Override
    public void setWindSpeed(double speed, String source) {
    }

    @Override
    public void applyWindImpulse(Vector3dc direction, double magnitude) {
    }

    @Override
    public Vector3dc getWindVector() {
        return new Vector3d();
    }
}
