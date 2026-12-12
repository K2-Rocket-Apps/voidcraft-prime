package dev.voidcraft.model.power;

/** Bounded, authoritative engineering status; no client prediction or graph mutation. */
public record EmergencyPowerStatus(EmergencyPowerMode mode, Phase phase, int operations,
        int autoClosed, int manualOverrides, int starved, int networks, int candidates) {

    public enum Phase {
        DISABLED, STABLE, WAITING_TOPOLOGY, EVALUATING, NO_PATH, RESTORING, BUDGET_LIMIT, STALE
    }

    public static final EmergencyPowerStatus OFF = new EmergencyPowerStatus(
            EmergencyPowerMode.OFF, Phase.DISABLED, 0, 0, 0, 0, 0, 0);
}
