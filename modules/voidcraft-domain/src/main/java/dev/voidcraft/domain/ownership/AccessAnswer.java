package dev.voidcraft.domain.ownership;

/**
 * What {@link ShipAccessPolicy} tells a caller to do. {@link Kind#MATCH} and {@link Kind#LEGACY} mean "use the rule
 * you already had". They are not grants.
 *
 * @param kind which rule applies
 * @param reason a stable token when {@code kind} is {@link Kind#DENY}, otherwise empty
 */
public record AccessAnswer(Kind kind, String reason) {

    /** How the caller should treat the question. */
    public enum Kind {
        /** A live match owns this ship. Do not read Survival membership. */
        MATCH,
        /** The member has this permission. */
        ALLOW,
        /** The ship is owned and this player does not have the permission. */
        DENY,
        /** System, unknown, or a match row the match is not using. Today's behaviour. */
        LEGACY
    }

    public AccessAnswer {
        if (kind == null) {
            throw new IllegalArgumentException("kind");
        }
        reason = reason == null ? "" : reason;
    }

    /** @return an allow */
    public static AccessAnswer allow() {
        return new AccessAnswer(Kind.ALLOW, "");
    }

    /** @return match authority */
    public static AccessAnswer match() {
        return new AccessAnswer(Kind.MATCH, "");
    }

    /** @return the pre-ownership rule */
    public static AccessAnswer legacy() {
        return new AccessAnswer(Kind.LEGACY, "");
    }

    /**
     * @param reason a stable token
     * @return a denial
     */
    public static AccessAnswer deny(String reason) {
        return new AccessAnswer(Kind.DENY, reason);
    }
}
