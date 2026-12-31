package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.HelmConsoleMenu;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationCommandKinds;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * From an in-system jump on into the planet (the owner's 2026-11-23 request: "press warp there, warp, get out and get
 * into the planet"). When a ship's jump arrives at a body with a surface world, the orbit entry is asked for at once,
 * whether her confirmed route names an orbit or a site there or stops at the body itself (ADR-0170 A7: a pilot picks
 * Luna or Mars on the star map, not its orbit), because the body moves on. Since ADR-0181 the entry is flown: the jump
 * drops her on the body's track just outside its capture line, the accepted entry engages the Helm's INTERCEPT
 * autopilot, and the crossing happens only when the body's capture line reaches her. It is asked as the Helm asks it:
 * {@code nav.planet_transition} under the seated pilot's own session and lease, decided by the station pipeline and
 * the planet runtime like a typed {@code /helm orbit enter}. With nobody at a Helm console it asks nothing and tells
 * the crew how to.
 */
public final class WarpPlanetEntry {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp");

    private WarpPlanetEntry() {
    }

    /**
     * The orbit entry a confirmed route asks for after its in-system jump to {@code body}: present when the route
     * ends there or its next leg inserts into one of the body's orbits, with the chart target of a later descent to a
     * site, if any. Whether the body has a surface world to enter is the caller's question.
     *
     * @param legs the route's legs
     * @param body the body jumped to
     * @return the entry to ask for, or empty when the route does not jump to the body or goes on elsewhere from it
     */
    public static Optional<CommandPayload.PlanetTransitionPayload> entryAfter(List<RouteLeg> legs, CelestialKey body) {
        Objects.requireNonNull(legs, "legs");
        Objects.requireNonNull(body, "body");
        for (int i = 0; i < legs.size(); i++) {
            RouteLeg leg = legs.get(i);
            if (leg.mode() != LegMode.SYSTEM_WARP || !leg.to().equals(body)) {
                continue;
            }
            if (i + 1 < legs.size() && legs.get(i + 1).mode() != LegMode.ORBIT_INSERTION) {
                return Optional.empty();
            }
            Optional<PlanetTransition.Target> target = Optional.empty();
            for (int j = i + 1; j < legs.size(); j++) {
                if (legs.get(j).mode() == LegMode.DESCENT && legs.get(j).site().isPresent()) {
                    var site = legs.get(j).site().get();
                    target = Optional.of(new PlanetTransition.Target(site.face(), site.u(), site.v()));
                }
            }
            return Optional.of(new CommandPayload.PlanetTransitionPayload(PlanetTransition.Intent.ENTER_ORBIT, body,
                    target));
        }
        return Optional.empty();
    }

    /**
     * The arrival hook: asks for the entry through the first seated Helm pilot holding her lease.
     *
     * @param server the server
     * @param nav navigation
     * @param ship the ship that arrived
     * @param leg the jump she flew
     * @param landable whether a body is bound to a surface world
     * @param tell how her crew are told a line
     */
    public static void arrived(MinecraftServer server, NavigationService nav, ShipKey ship, WarpLeg leg,
            Predicate<CelestialKey> landable, BiConsumer<ShipKey, String> tell) {
        Optional<RoutePlanBook.Confirmed> confirmed = nav.plans().of(ship);
        if (confirmed.isEmpty()) {
            return;
        }
        Optional<CommandPayload.PlanetTransitionPayload> entry = entryAfter(confirmed.get().plan().legs(), leg.to());
        if (entry.isEmpty()) {
            return;
        }
        if (!landable.test(leg.to())) {
            LOGGER.info("WARP-PLANET-ENTRY ship={} body={} is not bound to a surface world", ship, leg.to());
            tell.accept(ship, String.format(Locale.ROOT,
                    "Out of warp beside %s. It has no surface world to enter here.", leg.toName()));
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!(player.containerMenu instanceof HelmConsoleMenu menu)) {
                continue;
            }
            Optional<BridgeStationBlockEntity> console = menu.console();
            if (console.isEmpty() || console.get().boundShip().filter(ship::equals).isEmpty()
                    || !console.get().holdsHelmLease(player)) {
                continue;
            }
            Optional<CommandAcknowledgement> ack = console.get().submitAsHelm(player,
                    StationCommandKinds.NAV_PLANET_TRANSITION, entry.get());
            LOGGER.info("WARP-PLANET-ENTRY ship={} body={} target={} pilot={} ack={}", ship, leg.to(),
                    entry.get().target().map(Object::toString).orElse("beneath"), player.getGameProfile().getName(),
                    ack.map(a -> a.status() + a.reason().map(r -> " " + r).orElse("")).orElse("no seat"));
            if (ack.isPresent() && ack.get().status() != CommandStatus.REJECTED) {
                tell.accept(ship, String.format(Locale.ROOT, "Out of warp on %s's track: flying the interception"
                        + " into orbit.", leg.toName()));
                return;
            }
        }
        LOGGER.info("WARP-PLANET-ENTRY ship={} body={} nobody at a Helm console holds her lease", ship, leg.to());
        tell.accept(ship, String.format(Locale.ROOT, "Out of warp on %s's track. Enter its orbit from the Helm (star"
                + " map: ENTER ORBIT, or /helm orbit enter): it is coming towards her and will pass.", leg.toName()));
    }
}
