package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.engine.ShipEngines;
import dev.voidcraft.model.propulsion.ThrusterRatings;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** Estimate from the same block-mass table the ship engine is given, which the hull tests also read. */
final class AeternumMass {
    static final double GRAVITY = 9.81;
    static final double TARGET_G = 2.5;
    private static final Map<String, Double> MASSES = masses();

    private AeternumMass() {
    }

    private static Map<String, Double> masses() {
        Map<String, Double> result = new HashMap<>();
        try (InputStream in = ShipEngines.selected().blockMassTable("voidcraft_five_class")) {
            if (in == null) {
                throw new IllegalStateException("Missing five-class block mass table");
            }
            var matcher = Pattern.compile("\"block\": \"([^\"]+)\",\\s*\"mass\": ([0-9.]+)")
                    .matcher(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            while (matcher.find()) {
                result.put(matcher.group(1), Double.parseDouble(matcher.group(2)));
            }
        } catch (IOException e) {
            throw new IllegalStateException("Could not read five-class block mass table", e);
        }
        return Map.copyOf(result);
    }

    static double kilograms(ShipworksBuild b) {
        return b.ship.blocks().values().stream()
                .mapToDouble(p -> MASSES.getOrDefault(p.type().toString(), 1000.0)).sum();
    }

    static double thrust() {
        return ThrusterRatings.maxThrustNewtons(ThrusterRatings.Family.LIFT_ENGINE, AeternumFrame.GRADE);
    }

    static int liftsPerBus(ShipworksBuild b) {
        // Reserve mass for added conduits and equipment; final assembled mass is checked separately.
        double reserved = kilograms(b) * 1.15;
        return (int) Math.ceil(reserved * GRAVITY * TARGET_G / (3 * thrust()));
    }
}
