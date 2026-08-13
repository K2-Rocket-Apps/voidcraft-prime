package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentKey;
import java.util.Objects;

/**
 * Where a purported component mutation came from.
 *
 * <p>The server owns registry changes and health. A client-origin command is refused even when it
 * names a real {@link ComponentKey} — spoofing an id grants nothing. This type lives in domain so
 * {@code voidcraft-application} can name it from P3 without taking a replication dependency.
 */
public enum ComponentCommandOrigin {

    /** An authoritative server-side mutation. */
    SERVER,

    /** A client-submitted mutation, including a spoofed component id. */
    CLIENT
}
