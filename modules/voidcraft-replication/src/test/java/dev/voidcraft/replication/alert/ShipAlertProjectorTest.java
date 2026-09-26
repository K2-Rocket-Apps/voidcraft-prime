package dev.voidcraft.replication.alert;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.alert.ShipAlertEntry;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.model.alert.ShipAlertBook;
import dev.voidcraft.model.alert.ShipAlertCondition;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.alert.ShipAlertSubject;
import dev.voidcraft.model.alert.ShipAlertView;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #161: station relevance routed from {@link StationPermissions}, with a negative case per
 * role, and the disclosure rule that no alert names what its observer may not see.
 */
class ShipAlertProjectorTest {

    private static final long NOW = 50L;
    private final ShipAlertProjector projector = new ShipAlertProjector();

    /** What each standard role must, and must not, receive. */
    private static final Map<StationRole, Set<ShipAlertKind>> MUST_NOT = Map.of(
            StationRoles.ENGINEERING, EnumSet.of(ShipAlertKind.TARGET_LOCK_LOST, ShipAlertKind.TORPEDO_INCOMING,
                    ShipAlertKind.POINT_DEFENSE_ENGAGING, ShipAlertKind.WEAPON_OVERHEATED, ShipAlertKind.HULL_BREACH,
                    ShipAlertKind.JAMMING_DETECTED, ShipAlertKind.DECOMPRESSION, ShipAlertKind.FIRE,
                    ShipAlertKind.SHIELDS_HIT),
            StationRoles.TACTICAL, EnumSet.of(ShipAlertKind.COOLANT_LOW, ShipAlertKind.REACTOR_WARNING,
                    ShipAlertKind.REACTOR_OFFLINE, ShipAlertKind.POWER_OVERLOAD, ShipAlertKind.HULL_BREACH,
                    ShipAlertKind.DECOMPRESSION, ShipAlertKind.FIRE, ShipAlertKind.PROPULSION_OFFLINE),
            StationRoles.HELM, EnumSet.of(ShipAlertKind.COOLANT_LOW, ShipAlertKind.TARGET_LOCK_LOST,
                    ShipAlertKind.SHIELDS_HIT, ShipAlertKind.FIRE, ShipAlertKind.WEAPON_OVERHEATED,
                    ShipAlertKind.JAMMING_DETECTED),
            StationRoles.SCIENCE, EnumSet.of(ShipAlertKind.COOLANT_LOW, ShipAlertKind.TARGET_LOCK_LOST,
                    ShipAlertKind.HULL_BREACH, ShipAlertKind.SHIELDS_HIT, ShipAlertKind.TORPEDO_INCOMING,
                    ShipAlertKind.PROPULSION_OFFLINE),
            StationRoles.DAMAGE_CONTROL, EnumSet.of(ShipAlertKind.COOLANT_LOW, ShipAlertKind.TARGET_LOCK_LOST,
                    ShipAlertKind.SHIELDS_HIT, ShipAlertKind.TORPEDO_INCOMING, ShipAlertKind.JAMMING_DETECTED,
                    ShipAlertKind.WEAPON_OVERHEATED));

    private static final Map<StationRole, Set<ShipAlertKind>> MUST = Map.of(
            StationRoles.ENGINEERING, EnumSet.of(ShipAlertKind.COOLANT_LOW, ShipAlertKind.REACTOR_WARNING,
                    ShipAlertKind.POWER_OVERLOAD, ShipAlertKind.SHIELDS_COLLAPSED),
            StationRoles.TACTICAL, EnumSet.of(ShipAlertKind.TARGET_LOCK_LOST, ShipAlertKind.TORPEDO_INCOMING,
                    ShipAlertKind.SHIELDS_HIT, ShipAlertKind.WEAPON_OVERHEATED, ShipAlertKind.JAMMING_DETECTED),
            StationRoles.HELM, EnumSet.of(ShipAlertKind.PROPULSION_OFFLINE, ShipAlertKind.TORPEDO_INCOMING),
            StationRoles.SCIENCE, EnumSet.of(ShipAlertKind.JAMMING_DETECTED),
            StationRoles.DAMAGE_CONTROL, EnumSet.of(ShipAlertKind.HULL_BREACH, ShipAlertKind.DECOMPRESSION,
                    ShipAlertKind.FIRE));

    @Test
    @DisplayName("each standard role receives its own alerts and not another station's")
    void relevanceRoutesFromThePermissionTable() {
        for (StationRole role : MUST.keySet()) {
            Set<ShipAlertKind> received = kindsFor(seated(role));
            assertTrue(received.containsAll(MUST.get(role)), role + " is missing its own alerts: " + received);
            for (ShipAlertKind forbidden : MUST_NOT.get(role)) {
                assertFalse(received.contains(forbidden), role + " must not receive " + forbidden);
            }
            for (ShipAlertKind kind : received) {
                assertTrue(ShipAlertProjector.relevant(kind, granted(role)),
                        role + " received " + kind + " with no granted domain in common");
            }
        }
    }

    @Test
    @DisplayName("every station-scope entry is relevant, and every relevant kind reaches a station")
    void everyKindReachesSomeStation() {
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            boolean reached = MUST.keySet().stream()
                    .anyMatch(role -> kindsFor(seated(role)).contains(kind));
            assertTrue(reached, kind + " is routed to no standard station");
        }
    }

    @Test
    @DisplayName("the Captain sees every alert but only the domain-free overview of each")
    void captainReceivesAnOverview() {
        ShipAlertProjector.Observer captain = seated(StationRoles.CAPTAIN);
        ShipAlertProjection projection = projector.project(everyKind(), captain, NOW);

        assertEquals(ShipAlertProjection.Scope.OVERVIEW, projection.scope());
        assertEquals(ShipAlertProjection.MAX_ENTRIES + projection.rolledUp(), ShipAlertKind.values().length);
        for (ShipAlertEntry entry : projection.entries()) {
            assertTrue(entry.subject().isEmpty(),
                    "the Captain holds COMMAND only, so " + entry.kind() + " must not name which one");
        }
    }

    @Test
    @DisplayName("a player aboard and not seated sees the top alerts, and never a subject")
    void unseatedCrewSeeTheHudScope() {
        ShipAlertProjection projection = projector.project(
                everyKind(), new ShipAlertProjector.Observer(99L, false, Set.of()), NOW);

        assertEquals(ShipAlertProjection.Scope.HUD, projection.scope());
        assertEquals(AlertLevel.CRITICAL, projection.shipLevel());
        assertEquals(ShipAlertProjection.MAX_ENTRIES, projection.entries().size());
        assertEquals(ShipAlertKind.values().length - ShipAlertProjection.MAX_ENTRIES, projection.rolledUp(),
                "the rest are rolled into a count, not dropped");
        assertEquals(ShipAlertKind.HULL_BREACH, projection.entries().get(0).kind(), "worst first");
        assertTrue(projection.entries().stream().allMatch(entry -> entry.subject().isEmpty()));
    }

    @Test
    @DisplayName("disclosure: no entry names anything its observer is not entitled to, for every seat")
    void noAlertDisclosesUnearnedInformation() {
        List<ShipAlertProjector.Observer> observers = List.of(
                seated(StationRoles.CAPTAIN), seated(StationRoles.HELM), seated(StationRoles.TACTICAL),
                seated(StationRoles.ENGINEERING), seated(StationRoles.SCIENCE), seated(StationRoles.DAMAGE_CONTROL),
                new ShipAlertProjector.Observer(99L, false, Set.of()));
        for (ShipAlertProjector.Observer observer : observers) {
            ShipAlertProjection projection = projector.project(everyKind(), observer, NOW);
            for (ShipAlertEntry entry : projection.entries()) {
                boolean relevant = ShipAlertProjector.relevant(entry.kind(), observer.granted());
                if (entry.subject().isPresent()) {
                    assertTrue(observer.seated() && relevant,
                            entry.kind() + " named " + entry.subject().get() + " to a seat not relevant to it");
                }
                if (entry.kind() == ShipAlertKind.TORPEDO_INCOMING
                        || entry.kind() == ShipAlertKind.TARGET_LOCK_LOST
                        || entry.kind() == ShipAlertKind.JAMMING_DETECTED) {
                    assertTrue(entry.subject().isEmpty(),
                            entry.kind() + " can name no shooter, target or emitter to anyone");
                }
            }
        }
    }

    @Test
    @DisplayName("an add-on role granted POWER receives exactly what Engineering does")
    void relevanceFollowsTheTableNotTheRoleName() {
        StationRole relief = new StationRole("addon", "relief_engineer");
        StationPermissions permissions = StationPermissions.standard().with(relief, Set.of(CommandDomain.POWER));
        ShipAlertProjector.Observer addOn = new ShipAlertProjector.Observer(5L, true, grantedBy(permissions, relief));

        assertEquals(kindsFor(seated(StationRoles.ENGINEERING)), kindsFor(addOn));
    }

    @Test
    @DisplayName("an expired entry the view still holds is not projected")
    void expiredEntriesAreDropped() {
        ShipAlertBook book = new ShipAlertBook();
        book.raise(ShipAlertKind.SHIELDS_HIT, Optional.empty(), AlertLevel.CAUTION, 0L);
        ShipAlertView view = ShipAlertView.of(book.live(0L));

        ShipAlertProjection later = projector.project(
                view, seated(StationRoles.TACTICAL), ShipAlertKind.SHIELDS_HIT.lifetimeTicks());

        assertTrue(later.entries().isEmpty());
    }

    /**
     * Which kinds reach an observer, projecting one kind at a time so a role relevant to more than
     * {@link ShipAlertProjection#MAX_ENTRIES} kinds is still tested on every one of them.
     */
    private Set<ShipAlertKind> kindsFor(ShipAlertProjector.Observer observer) {
        Set<ShipAlertKind> received = EnumSet.noneOf(ShipAlertKind.class);
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            if (!projector.project(viewOf(List.of(kind)), observer, NOW).entries().isEmpty()) {
                received.add(kind);
            }
        }
        return received;
    }

    /** One live alert of every kind, each naming a subject where the kind can. */
    private static ShipAlertView everyKind() {
        return viewOf(List.of(ShipAlertKind.values()));
    }

    private static ShipAlertView viewOf(List<ShipAlertKind> kinds) {
        ShipAlertBook book = new ShipAlertBook();
        List<ShipAlertCondition> held = new ArrayList<>();
        for (ShipAlertKind kind : kinds) {
            if (kind.raisable()) {
                book.raise(kind, subjectFor(kind), AlertLevel.CRITICAL, NOW);
            } else {
                held.add(new ShipAlertCondition(kind, subjectFor(kind), AlertLevel.CRITICAL));
            }
        }
        book.replaceConditions(held, NOW);
        return ShipAlertView.of(book.live(NOW));
    }

    private static Optional<ShipAlertSubject> subjectFor(ShipAlertKind kind) {
        return switch (kind.subjectType()) {
            case NONE -> Optional.empty();
            case REGION -> Optional.of(ShipAlertSubject.region(ShieldRegion.DORSAL));
            case COMPONENT -> Optional.of(ShipAlertSubject.component(new ComponentKey(41L)));
            case CELL -> Optional.of(ShipAlertSubject.cell(new BlockCell(4, 5, 6)));
            case REACTOR -> Optional.of(ShipAlertSubject.reactor(new PowerNodeId(7L)));
            case NETWORK -> Optional.of(ShipAlertSubject.network(new PowerNetworkId(8L)));
            case CONNECTION -> Optional.of(ShipAlertSubject.connection(new ConnectionId(9L)));
        };
    }

    private static ShipAlertProjector.Observer seated(StationRole role) {
        return new ShipAlertProjector.Observer(1L, true, granted(role));
    }

    private static Set<CommandDomain> granted(StationRole role) {
        return grantedBy(StationPermissions.standard(), role);
    }

    private static Set<CommandDomain> grantedBy(StationPermissions permissions, StationRole role) {
        Set<CommandDomain> granted = EnumSet.noneOf(CommandDomain.class);
        for (CommandDomain domain : CommandDomain.values()) {
            if (permissions.allows(role, domain)) {
                granted.add(domain);
            }
        }
        return granted;
    }
}
