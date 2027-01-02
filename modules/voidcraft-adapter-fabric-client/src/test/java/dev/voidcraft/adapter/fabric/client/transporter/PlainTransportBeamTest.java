package dev.voidcraft.adapter.fabric.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.joml.Vector3f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The plain beam's axes on a deck (#1114). */
class PlainTransportBeamTest {

    @Test
    @DisplayName("upright, the beam's axes are east and south as before; on a tilted deck they lie in her deck")
    void axes() {
        Vector3f across = new Vector3f();
        Vector3f along = new Vector3f();
        PlainTransportBeam.basis(new Vector3f(0, 1, 0), across, along);
        assertEquals(new Vector3f(1, 0, 0), across);
        assertEquals(new Vector3f(0, 0, 1), along);
        Vector3f tilted = new Vector3f(0, 1, 1).normalize();
        PlainTransportBeam.basis(tilted, across, along);
        assertEquals(0.0f, across.dot(tilted), 1e-6f);
        assertEquals(0.0f, along.dot(tilted), 1e-6f);
        assertEquals(0.0f, across.dot(along), 1e-6f);
        assertEquals(1.0f, across.length(), 1e-6f);
        PlainTransportBeam.basis(new Vector3f(0, 0, 1), across, along);
        assertEquals(0.0f, across.dot(new Vector3f(0, 0, 1)), 1e-6f, "a deck turned on her side");
        assertEquals(1.0f, along.length(), 1e-6f);
    }
}
