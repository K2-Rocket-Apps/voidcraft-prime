package dev.voidcraft.bootstrap.cascade;

import java.util.Objects;

/**
 * The ADR-0002 tick phases {@link CascadeHarness#step} drives, in the order it drives them.
 *
 * <p>Issue #31 §9 asks for p50/p95/p99 of tick <i>phases</i>, which needs the tick divided
 * somewhere. It is divided into nine rather than {@code TickPhase}'s eleven because the cascade
 * harness composes the systems this issue's chain runs through and no others: it reconciles no
 * lifecycle transitions in a phase of its own (P0), ingests no physics results (P1), and persists
 * nothing (P9's save half). Naming those would have reported columns of zeros as though they had
 * been measured.
 *
 * <p>P8 appears once although the harness commits twice — the commit itself, and then the
 * classification of the cells those commits dirtied. Both are P8 work under ADR-0002 and the
 * harness's own comment says so; splitting them here would invent a phase the architecture does not
 * have.
 */
enum CascadePhase {

    /** Block notifications reach discovery and the compartment mirror. */
    P2_STRUCTURE("P2 structure"),

    /** Transient reservations, declared before the solve decides whether they arrive. */
    P3_DEMAND("P3 demand"),

    /** Completed bounded topology jobs are published. */
    P4_TOPOLOGY("P4 topology"),

    /** Generation, routing, allocation, heat. */
    P5_POWER("P5 power"),

    /** Systems run against the watts they actually received. */
    P6_SYSTEMS("P6 systems"),

    /** Interactions resolve into plans, committing nothing. */
    P7_RESOLVE("P7 resolve"),

    /** Plans commit, and the cells those commits dirtied are classified. */
    P8_COMMIT("P8 commit"),

    /** The committed frame replicates to whoever is entitled to it. */
    P9_REPLICATE("P9 replicate"),

    /** The physics command frame is published. */
    P10_PUBLISH("P10 publish");

    private final String label;

    CascadePhase(String label) {
        this.label = Objects.requireNonNull(label, "label");
    }

    /** A fixed-width-friendly name for an evidence line. */
    String label() {
        return label;
    }
}
