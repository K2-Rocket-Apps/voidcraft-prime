package dev.voidcraft.domain.station;

import dev.voidcraft.domain.match.MatchSides;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFault;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.EnumSet;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Applies {@code voidcraft:command.claim_console} (ADR-0128): the Captain taking, or handing back, the controls of
 * one console's role on their own ship.
 *
 * <p><b>Who may.</b> The command is in the COMMAND domain, so stage 6 has already refused every role but one that
 * holds it. {@link #authorize} then asks two more things of the envelope alone: the claimant's role must be one the
 * table lets take over (the Captain), and the console named must hold at least one domain the claimant lacks. A
 * console with nothing to give is refused rather than recorded as an empty claim.
 *
 * <p><b>What it takes.</b> Every domain that console's role holds and the claimant's does not, all or none. A domain
 * another session already claims refuses the whole claim with {@code DOMAIN_CLAIMED}; the Helm's flight token moves
 * with a FLIGHT claim ({@link ConsoleClaims.FlightHandover}).
 *
 * <p><b>Not in a match.</b> ADR-0120 Amendment 1 A5, which would let a Captain claim consoles on a match ship, is
 * Proposed, not Accepted. Until it is, a claim on a ship a match owns is refused with {@code NO_PERMISSION}; handing
 * one back is always allowed.
 */
@CalledOn(ThreadRole.GAME)
public final class ConsoleClaimHandler implements StationCommandHandler {

    private final ConsoleClaims claims;
    private final StationPermissions permissions;
    private final MatchSides sides;

    /**
     * @param claims the claims
     * @param permissions the server's station permissions
     * @param sides which ships a match owns
     */
    public ConsoleClaimHandler(ConsoleClaims claims, StationPermissions permissions, MatchSides sides) {
        this.claims = Objects.requireNonNull(claims, "claims");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.sides = Objects.requireNonNull(sides, "sides");
    }

    @Override
    public StationCommandKind kind() {
        return StationCommandKinds.COMMAND_CLAIM_CONSOLE;
    }

    @Override
    public boolean accepts(CommandPayload payload, CommandTarget target) {
        return payload instanceof CommandPayload.ConsoleClaimPayload && target instanceof CommandTarget.None;
    }

    @Override
    public Optional<StationFault> authorize(AdmittedCommand command, StationPermissions table) {
        StationRole claimant = command.session().role();
        CommandPayload.ConsoleClaimPayload payload = (CommandPayload.ConsoleClaimPayload) command.envelope().payload();
        if (!table.mayTakeOver(claimant) || domainsFor(table, claimant, payload.console()).isEmpty()) {
            return Optional.of(StationFault.of(StationFaultCode.NO_PERMISSION, command.session().ship(),
                    command.session().station()));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.ConsoleClaimPayload payload = (CommandPayload.ConsoleClaimPayload) command.envelope().payload();
        if (!payload.claim()) {
            claims.giveBack(command.envelope().ship(), command.envelope().session(), payload.console(), command.tick());
            return Optional.empty();
        }
        if (sides.owns(command.envelope().ship().ship())) {
            return Optional.of(StationFault.of(StationFaultCode.NO_PERMISSION, command.session().ship(),
                    command.session().station()));
        }
        Set<CommandDomain> domains = domainsFor(permissions, command.session().role(), payload.console());
        Set<CommandDomain> taken = claims.claim(command.envelope().ship(), domains, command.lease(), payload.console(),
                command.tick());
        if (!taken.isEmpty()) {
            return Optional.of(StationFault.of(StationFaultCode.DOMAIN_CLAIMED, command.session().ship(),
                    command.session().station()));
        }
        return Optional.empty();
    }

    /**
     * The domains a claim on a console takes: the console role's, less the claimant role's own.
     *
     * @param table the permissions
     * @param claimant the claiming role
     * @param console the console role
     * @return the domains, empty when there is nothing to claim
     */
    static Set<CommandDomain> domainsFor(StationPermissions table, StationRole claimant, StationRole console) {
        Set<CommandDomain> domains = EnumSet.noneOf(CommandDomain.class);
        for (CommandDomain domain : table.commandRoles().getOrDefault(console, Set.of())) {
            if (!table.allows(claimant, domain)) {
                domains.add(domain);
            }
        }
        return domains;
    }
}
