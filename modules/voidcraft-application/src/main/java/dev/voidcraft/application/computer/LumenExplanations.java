package dev.voidcraft.application.computer;

import dev.voidcraft.model.computer.ComputerAvailability;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Plain sentences for every refusal Lumen relays (ADR-0136 D5). A model explains a refusal from these rather than
 * guessing, and they say no more than the fault code already does: a merged code stays merged, so
 * {@code TARGET_UNAVAILABLE} never tells a player whether a ship exists.
 */
public final class LumenExplanations {

    private LumenExplanations() {
    }

    /**
     * What a station fault means, for a model to relay.
     *
     * @param fault the pipeline's reason
     * @return one sentence
     */
    public static String of(StationFaultCode fault) {
        return switch (fault) {
            case NOT_AUTHENTICATED -> "The request did not come from a live seat on this ship.";
            case RATE_LIMITED -> "Too many commands from this seat at once; try again in a moment.";
            case REPLAY_OR_SEQUENCE -> "The command arrived out of order and was discarded; try again.";
            case MALFORMED -> "The ship's systems rejected the request's values as out of range.";
            case SHIP_NOT_LOADED -> "The ship is not loaded right now.";
            case LIFECYCLE_BUSY -> "The ship is changing state; try again in a moment.";
            case NO_PERMISSION -> "This station's role does not hold that control.";
            case NO_CONTROL_LEASE -> "This station does not hold control right now: someone else has it, an"
                    + " automation is flying or fighting from it, or the seat was released.";
            case WRONG_CONTEXT -> "The operator is not at the console.";
            case NOT_CREW -> "Only this ship's crew may use her stations.";
            case DOMAIN_CLAIMED -> "The Captain has claimed that control; it answers to the Captain's chair until"
                    + " handed back.";
            case TARGET_UNAVAILABLE -> "That target is not available to this station: this station's own sensors do"
                    + " not hold it, or it cannot be acted on.";
            case INSUFFICIENT_RESOURCE -> "Not enough power, charge, heat margin, ammunition or cooldown for that"
                    + " right now.";
            case COMPONENT_UNAVAILABLE -> "The equipment cannot do that now: it may be destroyed, inoperative,"
                    + " unpowered, out of arc or blocked.";
            case SUPERSEDED -> "A newer order for the same control replaced it before it ran.";
            case LIFECYCLE_INVALIDATED -> "The ship changed state before the command ran.";
        };
    }

    /**
     * Why the computer cannot answer.
     *
     * @param availability the computer's availability
     * @return one sentence
     */
    public static String of(ComputerAvailability availability) {
        return switch (availability) {
            case OPERATIONAL -> "The ship's computer is operational.";
            case UNPOWERED -> "The ship's computer core is not receiving power. Restore power to the core to bring"
                    + " the computer back; every console still works by hand.";
            case DESTROYED -> "The ship's computer core is destroyed or out of action. Repair or replace it; every"
                    + " console still works by hand.";
            case NO_CORE -> "This ship has no computer core. Fit a computer core on her power network.";
            case DISABLED -> "The server's operator has switched the ship computer off.";
            case MATCH -> "Lumen is off in Fleet Battle: a match ship is flown and fought by her crew alone. Every"
                    + " console still works by hand.";
        };
    }

    /**
     * Which stations hold any of some domains, in words.
     *
     * @param permissions the server's role table
     * @param domains the domains a tool needs
     * @return e.g. "needs NAVIGATION or FLIGHT, which a Helm or Conn station holds"
     */
    public static String needs(StationPermissions permissions, Set<CommandDomain> domains) {
        List<String> roles = new ArrayList<>();
        for (Map.Entry<StationRole, Set<CommandDomain>> entry : permissions.commandRoles().entrySet()) {
            if (entry.getValue().stream().anyMatch(domains::contains)) {
                roles.add(title(entry.getKey()));
            }
        }
        roles.sort(String::compareTo);
        List<String> names = domains.stream().map(Enum::name).sorted().toList();
        String held = roles.isEmpty() ? "which no station holds" : "which a " + String.join(" or ", roles)
                + " station holds";
        String claim = domains.contains(CommandDomain.COMMAND) ? "" : " (or a Captain who has claimed it)";
        return "needs " + String.join(" or ", names) + ", " + held + claim;
    }

    private static String title(StationRole role) {
        String words = role.path().replace('_', ' ');
        StringBuilder out = new StringBuilder();
        for (String word : words.split(" ")) {
            if (!word.isEmpty()) {
                out.append(out.length() == 0 ? "" : " ").append(word.substring(0, 1).toUpperCase(Locale.ROOT))
                        .append(word.substring(1));
            }
        }
        return out.toString();
    }
}
