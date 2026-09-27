package dev.voidcraft.contract.bridge;

/**
 * One durable hull breach on Damage Control's display: a ship-local cell the hull was opened at and
 * has not been sealed since (ADR-0064).
 *
 * <p>A breach stays on the list for as long as the topology holds its cell, whether or not air is
 * still leaving through it: a room that has finished venting is still open to space, and the old
 * list — the pressure sources active this tick — went quiet exactly then.
 *
 * @param cellX ship-local x
 * @param cellY ship-local y
 * @param cellZ ship-local z
 * @param venting whether an active pressure path is venting through this breach now
 */
public record DamageControlBreachRow(int cellX, int cellY, int cellZ, boolean venting) {
}
