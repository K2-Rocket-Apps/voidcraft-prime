package dev.voidcraft.domain.space;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.SpaceFault;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * What happened when a persisted registry was loaded (ADR-0025 D5).
 *
 * <p>Load is the one path where invalid references are expected rather than refused outright: a
 * content update can remove a body that another body's orbit named, and refusing the whole file
 * would take a working save down over one dangling key. Such a body is <b>quarantined</b> — kept,
 * excluded from every query, and reported here — so an operator can repair the reference and a
 * later boot can re-admit it. Dropping it silently would lose data; failing the boot would lose
 * the world.
 *
 * @param systemsAccepted how many systems were admitted
 * @param bodiesAccepted how many bodies were admitted
 * @param quarantined the bodies that were not admitted, each with the reason
 */
public record RegistryLoadReport(
        int systemsAccepted, int bodiesAccepted, Map<CelestialKey, SpaceFault> quarantined) {

    public RegistryLoadReport {
        Objects.requireNonNull(quarantined, "quarantined");
        quarantined = Map.copyOf(quarantined);
        if (systemsAccepted < 0 || bodiesAccepted < 0) {
            throw new IllegalArgumentException("counts must not be negative");
        }
    }

    /** @return true when every system and body in the file was admitted */
    public boolean isClean() {
        return quarantined.isEmpty();
    }

    /** @return the quarantined keys, sorted, so a log line is stable */
    public List<CelestialKey> quarantinedKeys() {
        return quarantined.keySet().stream()
                .sorted((left, right) -> left.toString().compareTo(right.toString()))
                .toList();
    }
}
