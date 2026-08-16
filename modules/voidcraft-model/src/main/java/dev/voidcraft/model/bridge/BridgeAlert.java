package dev.voidcraft.model.bridge;

import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import java.util.Objects;
import java.util.Optional;

/**
 * One causally derived bridge alert.
 *
 * <p>Every field traces to committed authoritative state: {@code causeKey} is one of a fixed,
 * bounded set of namespaced identifiers ({@code voidcraft:thermal.critical},
 * {@code voidcraft:power.network_overload}, ...) rather than free text, so presentation can
 * localize or style it without parsing a sentence a server operator wrote. Exactly one of
 * {@code reactor} or {@code network} is present, matching which system this alert traces to.
 *
 * @param level how severe this one alert is
 * @param source which subsystem it traces to
 * @param reactor the reactor node it names, present only for {@link AlertSource#POWER} or
 *     {@link AlertSource#THERMAL}
 * @param network the network it names, present only for {@link AlertSource#NETWORK_OVERLOAD}
 * @param causeKey a namespaced, bounded cause identifier
 */
public record BridgeAlert(
        AlertLevel level,
        AlertSource source,
        Optional<PowerNodeId> reactor,
        Optional<PowerNetworkId> network,
        String causeKey) {

    public BridgeAlert {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(reactor, "reactor");
        Objects.requireNonNull(network, "network");
        Objects.requireNonNull(causeKey, "causeKey");
        if (causeKey.isEmpty()) {
            throw new IllegalArgumentException("causeKey must not be empty");
        }
        boolean reactorSourced = source == AlertSource.POWER || source == AlertSource.THERMAL;
        if (reactorSourced && (reactor.isEmpty() || network.isPresent())) {
            throw new IllegalArgumentException(
                    "a " + source + " alert must name a reactor and no network");
        }
        if (!reactorSourced && (network.isEmpty() || reactor.isPresent())) {
            throw new IllegalArgumentException(
                    "a " + source + " alert must name a network and no reactor");
        }
    }
}
