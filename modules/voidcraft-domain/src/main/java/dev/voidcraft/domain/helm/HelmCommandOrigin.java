package dev.voidcraft.domain.helm;

/**
 * Where a purported Helm command came from.
 *
 * <p>Clients submit intent through {@link HelmCommands#submitIntent}. They never mint or revoke
 * a control token: that is the server-owned placeholder Issue #18 will replace. A CLIENT origin
 * on grant, revoke, or disconnect is refused before any session state changes.
 */
public enum HelmCommandOrigin {

    /** An authoritative server-side grant, revoke, disconnect, or test fixture. */
    SERVER,

    /** A client-submitted intent packet. */
    CLIENT
}
