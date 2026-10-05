package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Gives scenario holds their P10 actuator frame before the physics bridge can consume it.
 * The frame and every drain result still pass through the same Ship API port.
 */
public final class ScenarioPhysicsPort implements ShipPhysicsPort {

    private final ShipPhysicsPort delegate;
    private final Consumer<ActuatorFrame> beforePublish;

    public ScenarioPhysicsPort(ShipPhysicsPort delegate, Consumer<ActuatorFrame> beforePublish) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
        this.beforePublish = Objects.requireNonNull(beforePublish, "beforePublish");
    }

    @Override
    public void publish(ActuatorFrame frame) {
        beforePublish.accept(frame);
        delegate.publish(frame);
    }

    @Override
    public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
        return delegate.drainResults(ship, consumer);
    }
}
