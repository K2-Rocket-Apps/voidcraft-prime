/**
 * The Halcyon's own fighter flight (ADR-0196): a flight model used by the fighter scenario alone.
 *
 * <p>Nothing here is read by the shared Helm, allocation or thruster code, and no other ship is ever flown by it. It
 * is pure and has no dependency, because the client flies the same numbers ahead of the server to take the delay out
 * of the nose.
 */
package dev.voidcraft.model.fighter;
