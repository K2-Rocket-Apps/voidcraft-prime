package dev.voidcraft.model.power;

/** Crew-selected policy for automatic physical electrical restoration. */
public enum EmergencyPowerMode {
    OFF, AUTO, COMBAT, MANUAL;

    public boolean automatic() {
        return this == AUTO || this == COMBAT;
    }
}
