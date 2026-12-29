package dev.voidcraft.bootstrap.match;

/**
 * What one whole server tick cost, from its start to the end of Voidcraft's end-of-tick work.
 *
 * <p>The three together say why a tick was long (Issue #473): near the wall time in {@code cpuNanos} is work the server
 * thread did, near it in {@code gcMillis} is the collector, and near it in neither is a thread that waited, for a chunk
 * another thread was making or for a processor other programs had.
 *
 * @param wallNanos the time that passed
 * @param cpuNanos the processor time the server thread used in it, or negative when the platform cannot say
 * @param gcMillis the time the garbage collectors reported in it
 */
public record ServerTickCost(long wallNanos, long cpuNanos, long gcMillis) {
}
