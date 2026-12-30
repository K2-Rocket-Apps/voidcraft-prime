package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.SubsystemClass;
import java.util.List;
import java.util.Objects;

/** A page of the designated Tactical analysis. The contact report alone assigns aim indices. */
public record SubsystemMapProjection(ContactToken token, List<Part> parts) {
    public static final int LIMIT = 64;

    public SubsystemMapProjection {
        Objects.requireNonNull(token, "token");
        parts = List.copyOf(parts);
        if (parts.size() > LIMIT) {
            throw new IllegalArgumentException("oversize subsystem page");
        }
    }

    public record Part(HullSilhouetteProjection.Marker marker, SubsystemClass type, int health) {
        public Part {
            Objects.requireNonNull(marker, "marker");
            Objects.requireNonNull(type, "type");
            if (health < 0 || health > 100) {
                throw new IllegalArgumentException("invalid part health");
            }
        }
    }
}
