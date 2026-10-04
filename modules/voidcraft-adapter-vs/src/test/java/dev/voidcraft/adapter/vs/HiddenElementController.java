package dev.voidcraft.adapter.vs;

import java.util.concurrent.ConcurrentLinkedQueue;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.DragController;

/**
 * A controller whose queue's element type, in its generic signature, is a class its loader cannot find, so
 * {@code Field.getGenericType()} throws {@code TypeNotPresentException}. The test that uses it loads this
 * class through a loader that hides {@link HiddenElement}. It implements the interface itself, not through
 * {@link RecordingDragController}, because a class in another loader cannot extend a package-private one.
 */
final class HiddenElementController implements DragController {

    private final ConcurrentLinkedQueue<HiddenElement> events = new ConcurrentLinkedQueue<>();

    /** @return the queue, so the class is not trimmed to nothing */
    ConcurrentLinkedQueue<HiddenElement> events() {
        return events;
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
