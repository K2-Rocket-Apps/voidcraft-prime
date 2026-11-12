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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Applies {@code voidcraft:command.claim_console} (ADR-0132): the Captain taking, or handing back, the controls of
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
 *
 * <p><b>The ship computer's claims (ADR-0137 D1).</b> A computer role (the Computer Station) may send the same command,
 * and its claims are <i>yielding</i>: refused {@code COMPONENT_UNAVAILABLE} unless the ship's computer works, refused
 * {@code DOMAIN_CLAIMED} while any other session that is not automation sits at a console whose role holds a domain
 * the claim would take, and refused the same while automation (ENGAGE ALL, a kept course) holds one. Automation is
 * stood down only when the speaker asks, before the claim is submitted, exactly as a crew member's key press stands it
 * down. {@link ConsoleClaims} returns a yielding claim the moment a crew member is granted a lease that holds it.
 */
@CalledOn(ThreadRole.GAME)
public final class ConsoleClaimHandler implements StationCommandHandler {

    private final ConsoleClaims claims;
    private final StationPermissions permissions;
    private final MatchSides sides;
    private final StationProtocol protocol;
    private final ComputerClaimGate computer;

    /**
     * A handler for the Captain's claims alone: a computer role's claim is refused, as with no computer.
     *
     * @param claims the claims
     * @param permissions the server's station permissions
     * @param sides which ships a match owns
     */
    public ConsoleClaimHandler(ConsoleClaims claims, StationPermissions permissions, MatchSides sides) {
        this(claims, permissions, sides, null, ComputerClaimGate.NONE);
    }

    /**
     * @param claims the claims
     * @param permissions the server's station permissions
     * @param sides which ships a match owns
     * @param protocol the station protocol, whose sessions say who sits at which console; null when there is no
     *     computer gate
     * @param computer the ship computer's gate for yielding claims
     */
    public ConsoleClaimHandler(ConsoleClaims claims, StationPermissions permissions, MatchSides sides,
            StationProtocol protocol, ComputerClaimGate computer) {
        this.claims = Objects.requireNonNull(claims, "claims");
        this.permissions = Objects.requireNonNull(permissions, "permissions");
        this.sides = Objects.requireNonNull(sides, "sides");
        this.computer = Objects.requireNonNull(computer, "computer");
        if (protocol == null && computer != ComputerClaimGate.NONE) {
            throw new IllegalArgumentException("a computer gate needs the station protocol");
        }
        this.protocol = protocol;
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
        CommandPayload.ConsoleClaimPayload request = (CommandPayload.ConsoleClaimPayload) command.envelope().payload();
        boolean entitled = table.mayTakeOver(claimant) || table.claimsUnattended(claimant);
        if (!entitled || domainsFor(table, claimant, request.console()).isEmpty()) {
            return Optional.of(fault(command, StationFaultCode.NO_PERMISSION));
        }
        return Optional.empty();
    }

    @Override
    public Optional<StationFault> apply(AdmittedCommand command) {
        CommandPayload.ConsoleClaimPayload request = (CommandPayload.ConsoleClaimPayload) command.envelope().payload();
        if (!request.claim()) {
            claims.giveBack(command.envelope().ship(), command.envelope().session(), request.console(), command.tick());
            return Optional.empty();
        }
        if (sides.owns(command.envelope().ship().ship())) {
            return Optional.of(fault(command, StationFaultCode.NO_PERMISSION));
        }
        StationRole role = command.session().role();
        Set<CommandDomain> domains = domainsFor(permissions, role, request.console());
        // A takeover role's claim is preemptive whatever else the table says of it; only a role that may not take
        // over and is a computer role claims on the yielding policy.
        boolean yielding = !permissions.mayTakeOver(role) && permissions.claimsUnattended(role);
        if (yielding) {
            Optional<StationFault> refused = admitYielding(command, domains);
            if (refused.isPresent()) {
                return refused;
            }
        }
        Set<CommandDomain> taken = claims.claim(command.envelope().ship(), domains, command.lease(), request.console(),
                yielding, command.tick());
        if (!taken.isEmpty()) {
            return Optional.of(fault(command, StationFaultCode.DOMAIN_CLAIMED));
        }
        return Optional.empty();
    }

    /**
     * ADR-0137 D1's conditions on a yielding claim: the computer works, and nobody — crew or automation — sits at a
     * console holding one of the domains.
     */
    private Optional<StationFault> admitYielding(AdmittedCommand command, Set<CommandDomain> domains) {
        if (!computer.computerOperational(command.envelope().ship().ship())) {
            return Optional.of(fault(command, StationFaultCode.COMPONENT_UNAVAILABLE));
        }
        return ConsoleAttendance.attending(protocol, command.envelope().ship().ship(), command.envelope().session(),
                domains).isEmpty() ? Optional.empty()
                : Optional.of(fault(command, StationFaultCode.DOMAIN_CLAIMED));
    }

    private static StationFault fault(AdmittedCommand command, StationFaultCode code) {
        return StationFault.of(code, command.session().ship(), command.session().station());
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
        return ConsoleAttendance.claimable(table, claimant, console);
    }
}
