package dev.voidcraft.contract.sensor;

import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.KnowledgeField;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SubsystemClass;
import dev.voidcraft.model.targeting.TargetGroup.Function;
import java.util.List;
import java.util.Objects;

/** A page of the designated Tactical analysis. The version binds selections to the disclosed ordering. */
public record SubsystemMapProjection(ContactToken token, int version, List<Part> parts, long picks,
        long upper, long tail) {
    public SubsystemMapProjection(ContactToken token, int version, List<Part> parts, long picks) {
        this(token, version, parts, picks, 0, 0);
    }

    public SubsystemMapProjection(ContactToken token, int version, List<Part> parts) {
        this(token, version, parts, 0);
    }

    public static final int LIMIT = 128;

    public SubsystemMapProjection {
        Objects.requireNonNull(token, "token");
        parts = List.copyOf(parts);
        int networkVersion = 0;
        for (var part : parts) {
            if (part.network() != 0) {
                if (networkVersion != 0 && networkVersion != part.networkVersion()) {
                    throw new IllegalArgumentException("mixed survey revisions");
                }
                networkVersion = part.networkVersion();
            }
        }
        int extent = java.util.BitSet.valueOf(new long[] {picks, upper, tail}).length();
        if (extent > 0 && (parts.isEmpty() || extent > 16 + parts.size())) {
            throw new IllegalArgumentException("selection beyond survey");
        }
        if (version < 0 || version > 1023 || !parts.isEmpty() && version == 0 || parts.size() > LIMIT) {
            throw new IllegalArgumentException("oversize subsystem page");
        }
    }

    public int networkVersion() {
        for (var part : parts) {
            if (part.network() != 0) {
                return part.networkVersion();
            }
        }
        return 0;
    }

    public record Part(HullSilhouetteProjection.Marker marker, SubsystemClass type, int health, Function function,
            int network, int networkVersion) {
        public Part(HullSilhouetteProjection.Marker marker, SubsystemClass type, int health, Function function) {
            this(marker, type, health, function, 0, 0);
        }

        public Part(HullSilhouetteProjection.Marker marker, SubsystemClass type, int health) {
            this(marker, type, health, Function.STANDARD);
        }

        public Part {
            if (network < 0 || network > 8 || networkVersion < 0 || networkVersion > 0xfffff
                    || (network == 0) != (networkVersion == 0)) {
                throw new IllegalArgumentException("invalid survey network");
            }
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

    public boolean visible(ScienceProjection report) {
        return report.solution().filter(s -> s.tier() == ScanTier.DEEP && s.contact().equals(token())).isPresent()
                && report.knowledge().contacts().stream().anyMatch(c -> c.token().equals(token())
                        && c.tier() == ScanTier.DEEP && c.carries(KnowledgeField.SUBSYSTEM_INVENTORY)
                        && c.carries(KnowledgeField.SUBSYSTEM_CELLS) && c.carries(KnowledgeField.SUBSYSTEM_HEALTH));
    }
}
