package dev.voidcraft.model.bridge;

import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * One causally derived bridge alert.
 *
 * <p>Every field traces to committed authoritative state: {@code causeKey} is one of a fixed,
 * bounded set of namespaced identifiers ({@code voidcraft:thermal.critical},
 * {@code voidcraft:power.network_overload}, {@code voidcraft:shields.collapse}, ...) rather than
 * free text, so presentation can localize or style it without parsing a sentence a server
 * operator wrote. Exactly one of {@code reactor}, {@code network}, {@code region}, or
 * {@code atmosphereConnection} is present,
 * matching which system this alert traces to.
 *
 * @param level how severe this one alert is
 * @param source which subsystem it traces to
 * @param reactor the reactor node it names, present only for {@link AlertSource#POWER} or
 *     {@link AlertSource#THERMAL}
 * @param network the network it names, present only for {@link AlertSource#NETWORK_OVERLOAD}
 * @param region the shield region it names, present only for {@link AlertSource#SHIELDS}
 * @param atmosphereConnection the pressure path, present only for {@link AlertSource#ATMOSPHERE}
 * @param hazardCell the ship-local hazard cell, present only for {@link AlertSource#HAZARD}
 * @param causeKey a namespaced, bounded cause identifier
 */
public record BridgeAlert(
        AlertLevel level,
        AlertSource source,
        Optional<PowerNodeId> reactor,
        Optional<PowerNetworkId> network,
        Optional<ShieldRegion> region,
        Optional<ConnectionId> atmosphereConnection,
        Optional<BlockCell> hazardCell,
        String causeKey) {

    public BridgeAlert {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(reactor, "reactor");
        Objects.requireNonNull(network, "network");
        Objects.requireNonNull(region, "region");
        Objects.requireNonNull(atmosphereConnection, "atmosphereConnection");
        Objects.requireNonNull(hazardCell, "hazardCell");
        Objects.requireNonNull(causeKey, "causeKey");
        if (causeKey.isEmpty()) {
            throw new IllegalArgumentException("causeKey must not be empty");
        }
        boolean reactorSourced = source == AlertSource.POWER || source == AlertSource.THERMAL;
        boolean networkSourced = source == AlertSource.NETWORK_OVERLOAD;
        boolean shieldSourced = source == AlertSource.SHIELDS;
        boolean atmosphereSourced = source == AlertSource.ATMOSPHERE;
        boolean hazardSourced = source == AlertSource.HAZARD;
        int named = (reactor.isPresent() ? 1 : 0) + (network.isPresent() ? 1 : 0)
                + (region.isPresent() ? 1 : 0) + (atmosphereConnection.isPresent() ? 1 : 0)
                + (hazardCell.isPresent() ? 1 : 0);
        if (named != 1) {
            throw new IllegalArgumentException(
                    "a bridge alert must name exactly one source-specific target");
        }
        if (reactorSourced != reactor.isPresent()) {
            throw new IllegalArgumentException(
                    "a " + source + " alert must name a reactor if and only if it is reactor-sourced");
        }
        if (networkSourced != network.isPresent()) {
            throw new IllegalArgumentException(
                    "a " + source + " alert must name a network if and only if it is network-sourced");
        }
        if (shieldSourced != region.isPresent()) {
            throw new IllegalArgumentException(
                    "a " + source + " alert must name a region if and only if it is shield-sourced");
        }
        if (atmosphereSourced != atmosphereConnection.isPresent()) {
            throw new IllegalArgumentException(
                    "an atmosphere alert must name a connection if and only if it is atmosphere-sourced");
        }
        if (hazardSourced != hazardCell.isPresent()) {
            throw new IllegalArgumentException(
                    "a hazard alert must name a hazard cell if and only if it is hazard-sourced");
        }
    }

    /** Compatibility constructor for atmosphere alerts created before hazards existed. */
    public BridgeAlert(
            AlertLevel level,
            AlertSource source,
            Optional<PowerNodeId> reactor,
            Optional<PowerNetworkId> network,
            Optional<ShieldRegion> region,
            Optional<ConnectionId> atmosphereConnection,
            String causeKey) {
        this(level, source, reactor, network, region, atmosphereConnection, Optional.empty(), causeKey);
    }

    /** Compatibility constructor for the pre-atmosphere alert sources. */
    public BridgeAlert(
            AlertLevel level,
            AlertSource source,
            Optional<PowerNodeId> reactor,
            Optional<PowerNetworkId> network,
            Optional<ShieldRegion> region,
            String causeKey) {
        this(level, source, reactor, network, region, Optional.empty(), Optional.empty(), causeKey);
    }
}
