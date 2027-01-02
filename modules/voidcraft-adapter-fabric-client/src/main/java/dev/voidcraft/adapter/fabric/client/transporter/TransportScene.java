package dev.voidcraft.adapter.fabric.client.transporter;

import dev.voidcraft.model.transporter.TransportCycleEvent;
import java.util.List;
import java.util.UUID;
import org.joml.Vector3d;
import org.joml.Vector3f;

/**
 * One transport as it is this frame: what {@link TransportEffects} makes of the server's events, and all that whoever
 * draws the beam is given (#1114). It names no packet and no ship, and nothing in it is a guess: where an end cannot be
 * placed this frame its stand is left out.
 *
 * @param look how it is drawn: its tint and its pulses, never its outcome
 * @param tick where it is on the standard table (plan section 14.2), with its fraction
 * @param raw the server's own tick, with its fraction: what a pulse goes by
 * @param committed whether the server reported the passengers moved
 * @param cut the standard tick at which the server ended it with nobody moved, under 0 when it did not
 * @param since ticks since it was cut or completed, with their fraction, under 0 while it runs
 * @param stands each passenger's ends that this viewer was told of
 */
public record TransportScene(TransportCycleEvent.Look look, double tick, double raw, boolean committed, double cut,
        double since, List<Stand> stands) {

    public TransportScene {
        stands = List.copyOf(stands);
    }

    /** @return whether the server ended it with nobody moved */
    public boolean aborted() {
        return cut >= 0.0;
    }

    /**
     * One end of one passenger's beam.
     *
     * @param passenger the passenger
     * @param arriving whether this is where they arrive rather than where they leave
     * @param feet where they stand, in the world, this frame
     * @param up which way is up there, unit: the deck's own on a ship
     * @param headroom metres from the feet to what is overhead: the emitter's lens, or the ceiling; 7 when open
     * @param emitter whether an emitter hangs there
     * @param height how tall the passenger is, metres
     * @param seed sets this beam apart from the one beside it, 0 to 64
     */
    public record Stand(UUID passenger, boolean arriving, Vector3d feet, Vector3f up, double headroom,
            boolean emitter, double height, float seed) {
    }
}
