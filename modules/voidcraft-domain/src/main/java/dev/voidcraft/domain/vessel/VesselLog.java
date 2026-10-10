package dev.voidcraft.domain.vessel;

/**
 * Where the spawner says what it did. The inward modules name no logging framework, so the runtime supplies the sink:
 * one {@code INFO} line per state change, one {@code WARN} per change of cause (ADR-0111 D11).
 */
public interface VesselLog {

    /** @param line a state change, already safe to log */
    void info(String line);

    /** @param line a deferral or a refusal, already safe to log */
    void warn(String line);

    /** @return a log that says nothing */
    static VesselLog silent() {
        return new VesselLog() {
            @Override
            public void info(String line) {
            }

            @Override
            public void warn(String line) {
            }
        };
    }
}
