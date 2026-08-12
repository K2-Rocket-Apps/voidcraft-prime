package dev.voidcraft.domain.conformance;

/** What a contract check did. */
public enum CheckOutcome {

    PASSED,

    FAILED,

    /**
     * The backend cannot produce the fixture this check needs.
     *
     * <p>A skip is a reported result rather than an absence. The report carries the reason, the
     * evidence file records it, and the gate that judges a live run can insist that a named check is
     * not allowed to skip. A check that quietly disappeared on one backend would make "the same
     * suite passes on both" mean less than it looks like it means.
     */
    SKIPPED
}
