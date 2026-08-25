package dev.voidcraft.model.atmosphere;

/** Engine-neutral UUID bits for one server entity. */
public record DecompressionEntityKey(long mostSignificantBits, long leastSignificantBits) {
}
