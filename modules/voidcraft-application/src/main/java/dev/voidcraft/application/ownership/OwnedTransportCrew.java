package dev.voidcraft.application.ownership;

import dev.voidcraft.domain.ownership.AccessAnswer;
import dev.voidcraft.domain.ownership.OwnershipBook;
import dev.voidcraft.domain.ownership.ShipPermission;
import dev.voidcraft.domain.transporter.TransportCrew;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.UUID;
import java.util.function.LongFunction;
import java.util.function.Predicate;

/**
 * Crew checks for an owned ship. A match, a system ship, and an unknown ship keep the crew rule they already had.
 */
public final class OwnedTransportCrew implements TransportCrew {

    private final OwnershipBook book;
    private final ShipPermission permission;
    private final TransportCrew legacy;
    private final LongFunction<Long> engineId;
    private final Predicate<ShipKey> matchOwns;

    /**
     * @param book the ownership book
     * @param permission the permission this check is
     * @param legacy the rule for ships that are not owned
     * @param engineId the live engine id of a ship, or {@code -1} when it is not known
     * @param matchOwns whether a live match owns the ship
     */
    public OwnedTransportCrew(OwnershipBook book, ShipPermission permission, TransportCrew legacy,
            LongFunction<Long> engineId, Predicate<ShipKey> matchOwns) {
        this.book = Objects.requireNonNull(book, "book");
        this.permission = Objects.requireNonNull(permission, "permission");
        this.legacy = Objects.requireNonNull(legacy, "legacy");
        this.engineId = Objects.requireNonNull(engineId, "engineId");
        this.matchOwns = Objects.requireNonNull(matchOwns, "matchOwns");
    }

    @Override
    public boolean crew(UUID player, ShipKey ship) {
        long engine = engineId.apply(ship.value());
        AccessAnswer answer = book.access(ship, player, permission, engine, matchOwns.test(ship));
        return switch (answer.kind()) {
            case ALLOW -> true;
            case DENY -> false;
            case MATCH, LEGACY -> legacy.crew(player, ship);
        };
    }

    @Override
    public boolean namedCrew(UUID player, ShipKey ship) {
        long engine = engineId.apply(ship.value());
        AccessAnswer answer = book.access(ship, player, permission, engine, matchOwns.test(ship));
        return switch (answer.kind()) {
            case ALLOW -> true;
            case DENY -> false;
            case MATCH, LEGACY -> legacy.namedCrew(player, ship);
        };
    }
}
