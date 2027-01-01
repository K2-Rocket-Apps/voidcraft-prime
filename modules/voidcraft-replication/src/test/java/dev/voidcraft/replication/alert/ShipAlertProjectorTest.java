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
import java.util.EnumMap;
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
            Map<ShipAlertKind, ShipAlertEntry> received = entriesFor(seated(role));
            assertTrue(received.keySet().containsAll(MUST.get(role)),
                    role + " is missing its own alerts: " + received.keySet());
            for (ShipAlertKind forbidden : MUST_NOT.get(role)) {
                if (forbidden.visibility() == ShipAlertKind.Visibility.ANNOUNCED) {
                    // Announced to everyone aboard, so a seat is never shown less than a passenger —
                    // but as a passenger sees it: without what it names.
                    assertTrue(received.get(forbidden).subject().isEmpty(),
                            role + " was told what " + forbidden + " names without being relevant to it");
                } else {
                    assertFalse(received.containsKey(forbidden), role + " must not receive " + forbidden);
                }
            }
            for (Map.Entry<ShipAlertKind, ShipAlertEntry> entry : received.entrySet()) {
                boolean relevant = ShipAlertProjector.relevant(entry.getKey(), granted(role));
                assertTrue(relevant || entry.getKey().visibility() == ShipAlertKind.Visibility.ANNOUNCED,
                        role + " received " + entry.getKey() + " with no granted domain in common");
                assertEquals(relevant && names(entry.getKey()), entry.getValue().subject().isPresent(),
                        role + " subject disclosure for " + entry.getKey());
            }
        }
    }

    @Test
    @DisplayName("every station-scope entry is relevant, and every relevant kind reaches a station")
    void everyKindReachesSomeStation() {
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            boolean reached = MUST.keySet().stream()
                    .anyMatch(role -> ShipAlertProjector.relevant(kind, granted(role))
                            && entriesFor(seated(role)).containsKey(kind));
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
    @DisplayName("a player aboard and not seated sees only what the deck already shows, and never a subject")
    void unseatedCrewSeeTheHudScope() {
        ShipAlertProjection projection = projector.project(everyKind(), aboard(), NOW);

        assertEquals(ShipAlertProjection.Scope.HUD, projection.scope());
        assertEquals(AlertLevel.CRITICAL, projection.shipLevel());
        // HELD BY TRACTOR BEAM is announced too (ADR-0072 D10): a hull being hauled is felt on the deck. So is
        // a ship out of the fight or destroyed (Issue #312): there is no seat it can still be fought from. And a ship
        // outside a match arena (Issue #315): everyone aboard should know why she is about to count as out. And an
        // intruder beamed aboard (ADR-0152 Amendment 9), which takes the HUD's eighth row from point defense, and a
        // hostile transporter lock on someone aboard (ADR-0156 D5), which takes the next from SHIELDS HIT. A MAN
        // OVERBOARD in warp (Issue #43) is critical, so it takes the eighth row from HELD BY TRACTOR BEAM, a caution.
        assertEquals(List.of(ShipAlertKind.SHIP_DESTROYED, ShipAlertKind.MISSION_KILLED, ShipAlertKind.HULL_BREACH,
                ShipAlertKind.SHIELDS_COLLAPSED, ShipAlertKind.ARENA_BOUNDARY, ShipAlertKind.INTRUDER_ALERT,
                ShipAlertKind.HOSTILE_TRANSPORTER_LOCK, ShipAlertKind.MAN_OVERBOARD),
                projection.entries().stream().map(ShipAlertEntry::kind).toList(), "worst first, announced only");
        // HELD BY TRACTOR BEAM and the unlocated UNAUTHORIZED TRANSPORT SIGNATURE (ADR-0152 Amendment 15) are among the
        // four announced kinds past it. ADR-0171 Amendment 5's five announced emergency warp kinds (authorised,
        // charging, engaging and the two failures) are announced to everyone aboard and rank below these eight, so
        // they are rolled up too. Issue #685's HULL CRUSHED is announced (a crash is felt on every deck) and ranks
        // below the eight as well. HULL HEAT, RADIATION and SOLAR FLARE are announced too (ADR-0180) and rank below
        // the eight. ADR-0016 Amendment 1's LIFE SUPPORT LOCK is announced (everyone aboard should know the batteries
        // now feed only the air) and, a warning, ranks below the eight too. ADR-0187's SLIPSTREAM BREACH is announced
        // (the wall's strain and the tear are felt on every deck) and, critical but declared last, ranks below the
        // eight: fifteen in all.
        assertEquals(15, projection.rolledUp(), "the fifteen announced kinds past the cap are counted; seated-only"
                + " kinds are not");
        assertTrue(projection.entries().stream().allMatch(entry -> entry.subject().isEmpty()));
    }

    @Test
    @DisplayName("a passenger's ship level is the ship's condition the lights show, never raised by an event")
    void hudLevelFollowsTheBridgeLights() {
        ShipAlertProjection torpedo = projector.project(viewOf(List.of(ShipAlertKind.TORPEDO_INCOMING)), aboard(), NOW);
        assertEquals(AlertLevel.NOMINAL, torpedo.shipLevel(), "an undetectable torpedo must not turn the deck red");
        assertTrue(torpedo.entries().isEmpty());

        // ADR-0068: a held condition is the ship's condition wherever it is shown — the lights show it
        // to everyone aboard — but a seated-only kind still never reaches the passenger as a row.
        ShipAlertProjection seatedOnly = projector.project(viewOf(List.of(ShipAlertKind.TORPEDO_INCOMING,
                ShipAlertKind.JAMMING_DETECTED, ShipAlertKind.WEAPON_OVERHEATED)), aboard(), NOW);
        assertEquals(AlertLevel.WARNING, seatedOnly.shipLevel());
        assertTrue(seatedOnly.entries().isEmpty());

        ShipAlertBook book = new ShipAlertBook();
        book.replaceConditions(List.of(new ShipAlertCondition(ShipAlertKind.REACTOR_WARNING,
                Optional.of(ShipAlertSubject.reactor(new PowerNodeId(7L))), AlertLevel.CAUTION)), NOW);
        ShipAlertProjection lit = projector.project(ShipAlertView.of(book.live(NOW)), aboard(), NOW);
        assertEquals(AlertLevel.CAUTION, lit.shipLevel(),
                "Issue #19's lights show a thermal WARNING as CAUTION, and so does the HUD, unclamped");
        assertTrue(lit.entries().isEmpty(), "the level, never which reactor or even that it is a reactor");
    }

    @Test
    @DisplayName("disclosure: no entry names anything its observer is not entitled to, for every seat")
    void noAlertDisclosesUnearnedInformation() {
        List<ShipAlertProjector.Observer> observers = List.of(
                seated(StationRoles.CAPTAIN), seated(StationRoles.HELM), seated(StationRoles.TACTICAL),
                seated(StationRoles.ENGINEERING), seated(StationRoles.SCIENCE), seated(StationRoles.DAMAGE_CONTROL),
                aboard());
        for (ShipAlertProjector.Observer observer : observers) {
            ShipAlertProjection projection = projector.project(everyKind(), observer, NOW);
            for (ShipAlertEntry entry : projection.entries()) {
                boolean relevant = observer.seated() && ShipAlertProjector.relevant(entry.kind(), observer.granted());
                boolean announced = entry.kind().visibility() == ShipAlertKind.Visibility.ANNOUNCED;
                assertEquals(relevant && names(entry.kind()), entry.subject().isPresent(),
                        entry.kind() + " subject disclosure to " + observer.scope());
                switch (projection.scope()) {
                    case HUD -> assertTrue(announced, entry.kind() + " reached a passenger");
                    case STATION -> assertTrue(relevant || announced, entry.kind() + " reached an unrelated seat");
                    case OVERVIEW -> assertTrue(observer.granted().contains(CommandDomain.COMMAND));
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

        assertEquals(entriesFor(seated(StationRoles.ENGINEERING)), entriesFor(addOn));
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
     * What reaches an observer, projecting one kind at a time so a role relevant to more than
     * {@link ShipAlertProjection#MAX_ENTRIES} kinds is still tested on every one of them.
     */
    private Map<ShipAlertKind, ShipAlertEntry> entriesFor(ShipAlertProjector.Observer observer) {
        Map<ShipAlertKind, ShipAlertEntry> received = new EnumMap<>(ShipAlertKind.class);
        for (ShipAlertKind kind : ShipAlertKind.values()) {
            projector.project(viewOf(List.of(kind)), observer, NOW).entries()
                    .forEach(entry -> received.put(entry.kind(), entry));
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

    /** Whether the fixture gives this kind a subject: every kind that can name one. */
    private static boolean names(ShipAlertKind kind) {
        return kind.subjectType() != ShipAlertKind.SubjectType.NONE;
    }

    private static ShipAlertProjector.Observer aboard() {
        return new ShipAlertProjector.Observer(99L, false, Set.of());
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
