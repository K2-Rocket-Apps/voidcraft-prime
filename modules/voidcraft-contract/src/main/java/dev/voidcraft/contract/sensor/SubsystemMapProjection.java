package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.TargetGroup.Function;
import java.util.List;
import java.util.Objects;

/** A page of the designated Tactical analysis. The version binds selections to the disclosed ordering. */
public record SubsystemMapProjection(ContactToken token, int version, List<Part> parts, long picks) {
    public SubsystemMapProjection(ContactToken token, int version, List<Part> parts) {
        this(token, version, parts, 0);
    }

    public static final int LIMIT = 64;

    public SubsystemMapProjection {
        Objects.requireNonNull(token, "token");
        parts = List.copyOf(parts);
        if (picks != 0 && (parts.isEmpty() || parts.size() < 48 && picks >>> (16 + parts.size()) != 0)) {
            throw new IllegalArgumentException("selection beyond survey");
        }
        if (version < 0 || version > 1023 || !parts.isEmpty() && version == 0 || parts.size() > LIMIT) {
            throw new IllegalArgumentException("oversize subsystem page");
        }
    }

    public record Part(HullSilhouetteProjection.Marker marker, SubsystemClass type, int health, Function function) {
        public Part(HullSilhouetteProjection.Marker marker, SubsystemClass type, int health) {
            this(marker, type, health, Function.STANDARD);
        }

        public Part {
            Objects.requireNonNull(function, "function");
            if (function == Function.BREAKER && type != SubsystemClass.POWER
                    || function == Function.THRUST && type != SubsystemClass.PROPULSION) {
                throw new IllegalArgumentException("invalid survey function");
            }
            Objects.requireNonNull(marker, "marker");
            Objects.requireNonNull(type, "type");
            if (health < 0 || health > 100) {
                throw new IllegalArgumentException("invalid part health");
            }
        }
    }
}
