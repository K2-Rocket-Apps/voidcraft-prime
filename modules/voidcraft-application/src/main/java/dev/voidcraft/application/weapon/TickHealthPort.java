package dev.voidcraft.application.weapon;

/**
 * How hard the server tick is working, for the Nullstar wave's adaptive break budget
 * (design A10.2: halve above {@code ADAPTIVE_HALVE_MS}, restore below {@code ADAPTIVE_RESTORE_MS}).
 */
@FunctionalInterface
public interface TickHealthPort {

    /** @return recent average server tick wall time, milliseconds */
    double averageTickMillis();

    /** @return a port that always reports {@code millis} */
    static TickHealthPort constant(double millis) {
        return () -> millis;
    }
}
