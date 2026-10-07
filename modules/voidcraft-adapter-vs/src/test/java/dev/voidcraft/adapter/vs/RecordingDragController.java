package dev.voidcraft.adapter.vs;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.valkyrienskies.core.api.ships.DragController;

/** A drag controller that does nothing and records which switches were thrown, for adapter tests. */
class RecordingDragController implements DragController {

    final List<String> calls = new ArrayList<>();

    /** Run as the last switch is thrown, to play the engine's physics callback firing while it is. */
    Runnable whileSwitchingOff = () -> { };

    @Override
    public void enableDrag() {
        calls.add("enableDrag");
    }

    @Override
    public void disableDrag() {
        calls.add("disableDrag");
    }

    @Override
    public void enableLift() {
        calls.add("enableLift");
    }

    @Override
    public void disableLift() {
        calls.add("disableLift");
    }

    @Override
    public void enableRotDrag() {
        calls.add("enableRotDrag");
    }

    @Override
    public void disableRotDrag() {
        calls.add("disableRotDrag");
        whileSwitchingOff.run();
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
        calls.add("setWindDirection");
    }

    @Override
    public void setWindSpeed(double speed, String source) {
        calls.add("setWindSpeed");
    }

    @Override
    public void applyWindImpulse(Vector3dc direction, double magnitude) {
        calls.add("applyWindImpulse");
    }

    @Override
    public Vector3dc getWindVector() {
        return new Vector3d();
    }
}
