package dev.voidcraft.contract.tactical;

/**
 * A tactical readiness payload that is not a valid report.
 *
 * <p>Carries a generic message and never the value that failed to parse, for the reason
 * {@code MalformedScienceProjectionException} gives: a peer feeding crafted bytes learns only that
 * they were wrong.
 */
public final class MalformedTacticalReadinessException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public MalformedTacticalReadinessException(String message, Throwable cause) {
        super(message, cause);
    }
}
