package dev.voidcraft.adapter.fabric.devcommand;

import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * What follows {@code /voidcraftdev scenario <name> cast} (ADR-0136): {@code <role>=<ship>} pairs in any order, and
 * {@code at <x> <y> <z>} to stage it at a position, which the server console must name. Only the shape is checked
 * here; which roles and ships a scenario offers is the scenario manager's to say.
 */
final class ScenarioCastArguments {

    private static final Pattern WORD = Pattern.compile("[a-z][a-z0-9_]*");

    /**
     * The parsed assignments.
     *
     * @param cast the ship named for each role, by role id, in the order typed
     * @param at where to stage it, when {@code at} was given
     */
    record Parsed(Map<String, String> cast, Optional<int[]> at) {
        Parsed {
            cast = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(cast));
        }
    }

    private ScenarioCastArguments() {
    }

    /**
     * @param text everything after {@code cast}, possibly empty
     * @return the assignments
     * @throws DevCommandGatewayException naming the first token that is not one
     */
    static Parsed parse(String text) {
        String[] tokens = text.isBlank() ? new String[0] : text.trim().split("\\s+");
        Map<String, String> cast = new LinkedHashMap<>();
        Optional<int[]> at = Optional.empty();
        for (int i = 0; i < tokens.length; i++) {
            String token = tokens[i];
            if (token.equals("at")) {
                if (at.isPresent()) {
                    throw new DevCommandGatewayException("'at' is given twice");
                }
                if (i + 3 >= tokens.length) {
                    throw new DevCommandGatewayException("'at' needs <x> <y> <z>");
                }
                int[] position = new int[3];
                for (int axis = 0; axis < 3; axis++) {
                    try {
                        position[axis] = Integer.parseInt(tokens[i + 1 + axis]);
                    } catch (NumberFormatException notANumber) {
                        throw new DevCommandGatewayException("'at' needs whole-number <x> <y> <z>, got '"
                                + tokens[i + 1 + axis] + "'");
                    }
                }
                at = Optional.of(position);
                i += 3;
                continue;
            }
            int equals = token.indexOf('=');
            String role = equals < 0 ? token : token.substring(0, equals);
            String ship = equals < 0 ? "" : token.substring(equals + 1);
            if (equals < 0 || !WORD.matcher(role).matches() || !WORD.matcher(ship).matches()) {
                throw new DevCommandGatewayException("'" + token + "' is not <role>=<ship>, such as tower=endeavour");
            }
            if (cast.putIfAbsent(role, ship) != null) {
                throw new DevCommandGatewayException("role " + role + " is cast twice");
            }
        }
        return new Parsed(cast, at);
    }
}
