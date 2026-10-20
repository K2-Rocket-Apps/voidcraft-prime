package dev.voidcraft.model.station;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.ship.ShipKey;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Construction-time invariants of the station protocol's value types.
 */
class StationValueTest {

    private static final ShipKey SHIP = new ShipKey(3);
    private static final StationId STATION = new StationId(11);
    private static final SessionKey SESSION = new SessionKey(5, 1);
    private static final ActorKey ACTOR = new ActorKey(9);

    @Nested
    @DisplayName("role identity")
    class Roles {

        @Test
        @DisplayName("a role round-trips through its namespace:path identifier")
        void roundTrips() {
            StationRole role = StationRole.parse("voidcraft:damage_control");
            assertEquals(StationRoles.DAMAGE_CONTROL, role);
            assertEquals("voidcraft:damage_control", role.id());
        }

        @Test
        @DisplayName("an add-on may mint a role this module has never heard of")
        void extensible() {
            StationRole role = StationRole.parse("shipyard:cargo_master");
            assertEquals("shipyard", role.namespace());
            assertFalse(StationRoles.builtIn().contains(role));
        }

        @Test
        @DisplayName("uppercase, empty, and multi-colon identifiers are refused")
        void refusesMalformed() {
            assertThrows(IllegalArgumentException.class, () -> StationRole.parse("Voidcraft:helm"));
            assertThrows(IllegalArgumentException.class, () -> StationRole.parse("voidcraft:"));
            assertThrows(IllegalArgumentException.class, () -> StationRole.parse("helm"));
            assertThrows(IllegalArgumentException.class, () -> StationRole.parse("a:b:c"));
            assertThrows(IllegalArgumentException.class, () -> new StationRole("void craft", "helm"));
        }
    }

    @Nested
    @DisplayName("command kinds")
    class Kinds {

        @Test
        @DisplayName("the name-shape guard refuses outcome-shaped command names")
        void refusesOutcomeNames() {
            for (String outcome : new String[] {
                "apply_damage", "inflict_burn", "destroy_block", "breach_hull",
                "set_health", "set_hull", "remove_block", "report_hit"
            }) {
                assertThrows(
                        IllegalArgumentException.class,
                        () -> new StationCommandKind(
                                "voidcraft",
                                "weapons." + outcome,
                                CommandDomain.WEAPONS,
                                CommandDisposition.ACTION),
                        outcome + " is outcome shaped and must be refused");
            }
        }

        @Test
        @DisplayName("request-shaped names are admitted, including the throttle ADR-0002 names")
        void admitsRequestNames() {
            assertEquals(
                    "voidcraft:helm.set_intent", StationCommandKinds.HELM_SET_INTENT.id());
            assertTrue(StationCommandKinds.HELM_SET_INTENT.coalesces());
            assertFalse(StationCommandKinds.POWER_REQUEST_BREAKER.coalesces());
        }

        @Test
        @DisplayName("every registered kind is distinct and request shaped")
        void registeredKindsAreDistinct() {
            assertEquals(
                    StationCommandKinds.registered().size(),
                    Set.copyOf(StationCommandKinds.registered()).size());
        }
    }

    @Nested
    @DisplayName("sessions and leases")
    class Sessions {

        @Test
        @DisplayName("a reconnect mints the next incarnation of the same transport session")
        void reconnectMintsIncarnation() {
            SessionKey next = SESSION.reconnected();
            assertEquals(2L, next.incarnation());
            assertTrue(next.sameSession(SESSION));
            assertFalse(next.equals(SESSION));
        }

        @Test
        @DisplayName("session and lease identities refuse zero")
        void refusesZeroIdentity() {
            assertThrows(IllegalArgumentException.class, () -> new SessionKey(0, 1));
            assertThrows(IllegalArgumentException.class, () -> new SessionKey(1, 0));
            assertThrows(IllegalArgumentException.class, () -> new StationId(0));
        }

        @Test
        @DisplayName("a lease must expire after it was acquired")
        void leaseExpiryFollowsAcquire() {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new ControlLease(
                            1L, SHIP, STATION, StationRoles.HELM, SESSION, ACTOR,
                            ControlSharing.EXCLUSIVE, 40L, 40L));
        }

        @Test
        @DisplayName("renewal never shortens a lease and expiry is inclusive")
        void renewalNeverShortens() {
            ControlLease lease = new ControlLease(
                    1L, SHIP, STATION, StationRoles.HELM, SESSION, ACTOR,
                    ControlSharing.EXCLUSIVE, 40L, 140L);
            assertSame(lease, lease.renewed(10L, 100));
            assertEquals(200L, lease.renewed(100L, 100).expiresTick());
            assertTrue(lease.expiredAt(140L));
            assertFalse(lease.expiredAt(139L));
        }

        @Test
        @DisplayName("a session's last-active tick never precedes its open tick")
        void sessionTicksAreOrdered() {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new StationSession(
                            SESSION, ACTOR, SHIP, STATION, StationRoles.HELM,
                            StationAccessMode.PHYSICAL, SessionState.OPEN, 40L, 39L));
        }
    }

    @Nested
    @DisplayName("acknowledgements and faults")
    class Acknowledgements {

        @Test
        @DisplayName("a refusal must name a reason and a success must not")
        void reasonMatchesStatus() {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new CommandAcknowledgement(
                            SESSION, 1L, StationCommandKinds.HELM_SET_INTENT,
                            CommandStatus.REJECTED, Optional.empty(), 40L, 0L));
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new CommandAcknowledgement(
                            SESSION, 1L, StationCommandKinds.HELM_SET_INTENT,
                            CommandStatus.APPLIED,
                            Optional.of(StationFaultCode.NO_PERMISSION), 40L, 1L));
        }

        @Test
        @DisplayName("the fault taxonomy is ADR-0002 D5's plus Issue #314's NOT_CREW and ADR-0132's DOMAIN_CLAIMED,"
                + " with the two deliberate absences")
        void faultTaxonomyIsPinned() {
            assertEquals(
                    EnumSet.of(
                            StationFaultCode.NOT_AUTHENTICATED,
                            StationFaultCode.RATE_LIMITED,
                            StationFaultCode.REPLAY_OR_SEQUENCE,
                            StationFaultCode.MALFORMED,
                            StationFaultCode.SHIP_NOT_LOADED,
                            StationFaultCode.LIFECYCLE_BUSY,
                            StationFaultCode.NO_PERMISSION,
                            StationFaultCode.NO_CONTROL_LEASE,
                            StationFaultCode.WRONG_CONTEXT,
                            StationFaultCode.NOT_CREW,
                            StationFaultCode.DOMAIN_CLAIMED,
                            StationFaultCode.TARGET_UNAVAILABLE,
                            StationFaultCode.INSUFFICIENT_RESOURCE,
                            StationFaultCode.COMPONENT_UNAVAILABLE,
                            StationFaultCode.SUPERSEDED,
                            StationFaultCode.LIFECYCLE_INVALIDATED),
                    EnumSet.allOf(StationFaultCode.class));
        }

        @Test
        @DisplayName("a stage that resolved nothing produces a fault that names nothing")
        void earlyStagesNameNoShip() {
            StationFault fault = StationFault.of(StationFaultCode.NOT_AUTHENTICATED);
            assertTrue(fault.ship().isEmpty());
            assertTrue(fault.station().isEmpty());
            assertEquals(FaultClass.DEGRADED, fault.faultClass());
        }
    }

    @Nested
    @DisplayName("permissions and policy")
    class Policy {

        @Test
        @DisplayName("an unlisted role grants nothing and takeover grants no domain")
        void unlistedRoleGrantsNothing() {
            StationPermissions permissions = StationPermissions.standard();
            StationRole stranger = StationRole.parse("shipyard:cargo_master");
            for (CommandDomain domain : CommandDomain.values()) {
                assertFalse(permissions.allows(stranger, domain), domain + " must not be granted");
            }
            assertTrue(permissions.mayTakeOver(StationRoles.CAPTAIN));
            assertFalse(permissions.allows(StationRoles.CAPTAIN, CommandDomain.FLIGHT));
        }

        @Test
        @DisplayName("the table extends to a role this module has never heard of")
        void extendsToNewRoles() {
            StationRole stranger = StationRole.parse("shipyard:cargo_master");
            StationPermissions permissions = StationPermissions.standard()
                    .with(stranger, Set.of(CommandDomain.POWER))
                    .withTakeover(stranger);
            assertTrue(permissions.allows(stranger, CommandDomain.POWER));
            assertTrue(permissions.mayTakeOver(stranger));
            assertFalse(permissions.allows(stranger, CommandDomain.FLIGHT));
        }

        @Test
        @DisplayName("a session timeout shorter than the lease timeout is refused")
        void sessionOutlivesLease() {
            assertThrows(
                    IllegalArgumentException.class,
                    () -> new StationPolicy(100, 50, 8, 8, 16, 4, 64, Set.of()));
        }

        @Test
        @DisplayName("remote access is a policy set, never an actor property")
        void remoteIsPolicy() {
            StationPolicy standard = StationPolicy.standard();
            assertFalse(standard.allowsRemote(StationRoles.SCIENCE));
            assertTrue(standard.withRemoteRoles(Set.of(StationRoles.SCIENCE))
                    .allowsRemote(StationRoles.SCIENCE));
        }
    }
}
