package dev.voidcraft.adapter.fake;

import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * A physics port that remembers what P10 handed it, then hands it on unchanged.
 *
 * <p>Asserting on the fake world's resulting velocity proves that <i>something</i> moved the ship;
 * asserting on the frame proves <i>what was published</i>, which is the only thing the real
 * Valkyrien Skies adapter ever sees. The two fail differently — a demand that never reached P10
 * and a wrench P10 zeroed on a tick-stamp mismatch both show up as "the ship did not move" and
 * only one of them shows up here — so a flight regression wants both.
 *
 * <p>A decorator rather than a replacement, so the wrapped world still integrates the wrench and
 * the velocity assertions in the same test stay meaningful.
 */
final class RecordingPhysicsPort implements ShipPhysicsPort {

    private final ShipPhysicsPort delegate;
    private final List<ActuatorFrame> published = new ArrayList<>();

    RecordingPhysicsPort(ShipPhysicsPort delegate) {
        this.delegate = Objects.requireNonNull(delegate, "delegate");
    }

    @Override
    public void publish(ActuatorFrame frame) {
        published.add(Objects.requireNonNull(frame, "frame"));
        delegate.publish(frame);
    }

    @Override
    public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
        return delegate.drainResults(ship, consumer);
    }

    /** The most recently published frame, empty when P10 has published nothing. */
    Optional<ActuatorFrame> last() {
        return published.isEmpty()
                ? Optional.empty()
                : Optional.of(published.get(published.size() - 1));
    }

    /** Every frame published so far, oldest first. */
    List<ActuatorFrame> all() {
        return List.copyOf(published);
    }
}
