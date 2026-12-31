package dev.voidcraft.model.station;

import dev.voidcraft.model.atmosphere.AirlockSide;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.helm.AutopilotOrder;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmThrottle;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.pointdefense.PointDefenseMode;
import dev.voidcraft.model.power.PowerDistribution;
import dev.voidcraft.model.power.PowerFamily;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.transporter.InhibitorMode;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The arguments of one command, one variant per registered kind.
 *
 * <p>The interface is sealed and each variant validates its own ranges at construction, so stage
 * 2's payload-shape check is a type test plus an already-enforced invariant rather than a second
 * hand-written validator that can drift from the first. A variant is added only with a registered
 * kind and real application logic: AGENTS.md prohibits declaring a surface whose only purpose is
 * to look finished, and ADR-0002 Decision D5 records that boundary.
 */
public sealed interface CommandPayload {

    /**
     * Helm stick, assists, and emergency stop. Already range-checked by {@link HelmIntent}.
     *
     * @param intent the validated intent
     */
    record HelmIntentPayload(HelmIntent intent) implements CommandPayload {
        public HelmIntentPayload {
            Objects.requireNonNull(intent, "intent");
        }
    }

    /**
     * A consumer's shedding band. The consumer is named by the envelope's target, not here, so
     * stage 9 has one place to resolve it.
     *
     * @param priority the commanded band
     */
    record PowerPriorityPayload(PowerPriority priority) implements CommandPayload {
        public PowerPriorityPayload {
            Objects.requireNonNull(priority, "priority");
        }
    }

    /**
     * A breaker's commanded switch position.
     *
     * @param closed true to close the breaker
     */
    record EmergencyPowerModePayload(dev.voidcraft.model.power.EmergencyPowerMode mode) implements CommandPayload {
        public EmergencyPowerModePayload {
            Objects.requireNonNull(mode, "mode");
        }
    }

    record BreakerPayload(boolean closed) implements CommandPayload {
    }

    /**
     * A pressure or blast door control request. The door is named by the envelope target.
     *
     * @param command manual open, manual close, or automatic bulkhead policy
     */
    record DoorControlPayload(DoorControlCommand command) implements CommandPayload {
        public DoorControlPayload {
            Objects.requireNonNull(command, "command");
        }
    }

    /**
     * A request to cycle one airlock toward one of its two sides. The controller is named by the
     * envelope target.
     *
     * <p>The side is in the payload rather than in two kinds, because it is an argument and not a
     * different authority: the same crew member, at the same station, holding the same lease, is
     * deciding which way the lock runs. What <em>is</em> a different authority — opening the hull
     * to space at all — is answered from this field at stage 6, which is why the field is here and
     * not behind a target resolution.
     *
     * @param side which door the cycle should work toward
     */
    record AirlockCyclePayload(AirlockSide side) implements CommandPayload {
        public AirlockCyclePayload {
            Objects.requireNonNull(side, "side");
        }
    }

    /**
     * A request to hand-crank one door past the pressure interlock. The door is named by the
     * envelope target.
     *
     * <p>No arguments, deliberately. An override has exactly one meaning — open this door across
     * whatever differential it has — and a parameter on it would be a second way to say the same
     * thing at a surface whose whole risk is that it is easy to reach.
     */
    record AirlockOverridePayload() implements CommandPayload {
    }

    /** Turns the life support lock off until power returns. No arguments: it has one meaning. */
    record LifeSupportLockReleasePayload() implements CommandPayload {
    }

    /**
     * Emergency reactor shutdown: output drops to zero at once.
     */
    record ReactorScramPayload() implements CommandPayload {
    }

    /**
     * Orderly reactor shutdown: output ramps to zero, then the reactor parks.
     */
    record ReactorShutdownPayload() implements CommandPayload {
    }

    /**
     * Restart sequence for a parked reactor.
     */
    record ReactorRestartPayload() implements CommandPayload {
    }

    /**
     * Coolant flush request for an overheating reactor.
     */
    record ReactorFlushCoolantPayload() implements CommandPayload {
    }

    /**
     * A reactor's commanded output target.
     *
     * @param targetWatts the commanded watts, or {@link dev.voidcraft.model.power.ReactorState#TARGET_AUTO}
     */
    record ReactorSetTargetPayload(int targetWatts) implements CommandPayload {
        public ReactorSetTargetPayload {
            if (targetWatts < dev.voidcraft.model.power.ReactorState.TARGET_AUTO) {
                throw new IllegalArgumentException(
                        "target must be AUTO or non-negative, got " + targetWatts);
            }
        }
    }

    /**
     * One shield region's commanded overcharge ceiling, of nominal capacity. The region is named
     * by the envelope's target. The shape bound here is sanity, not balance: the server's
     * configured maximum is enforced at application with a named refusal.
     *
     * @param targetPermille the commanded ceiling; 1000 commands no overcharge
     */
    record ShieldOverchargePayload(int targetPermille) implements CommandPayload {
        public ShieldOverchargePayload {
            if (targetPermille < 1000 || targetPermille > 1_000_000) {
                throw new IllegalArgumentException(
                        "overcharge target permille must be in [1000, 1000000], got "
                                + targetPermille);
            }
        }
    }

    /**
     * One shield region's commanded allocation band. The region is named by the envelope's
     * target.
     *
     * @param priority the commanded band
     */
    record ShieldAllocationPayload(PowerPriority priority) implements CommandPayload {
        public ShieldAllocationPayload {
            Objects.requireNonNull(priority, "priority");
        }
    }

    /**
     * One shield region's commanded Issue #22 frequency target. The region is named by the
     * envelope's target. The shape bound here is the fixed design range; application never
     * refuses this shape, only the CLIENT-origin gate.
     *
     * @param targetDeciGhz the commanded target, tenths of a GHz
     */
    record ShieldFrequencyPayload(int targetDeciGhz) implements CommandPayload {
        public ShieldFrequencyPayload {
            if (targetDeciGhz < dev.voidcraft.model.shield.ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                    || targetDeciGhz > dev.voidcraft.model.shield.ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) {
                throw new IllegalArgumentException(
                        "frequency target must be "
                                + dev.voidcraft.model.shield.ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                                + ".."
                                + dev.voidcraft.model.shield.ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ
                                + " deci-GHz, got " + targetDeciGhz);
            }
        }
    }

    /**
     * One shield region's commanded Issue #22 reinforcement level. The region is named by the
     * envelope's target. The shape bound here is sanity, not balance: the server's configured
     * maximum is enforced at application with a named refusal.
     *
     * @param permille the commanded level, 0..1000
     */
    record ShieldReinforcementPayload(int permille) implements CommandPayload {
        public ShieldReinforcementPayload {
            if (permille < 0 || permille > 1000) {
                throw new IllegalArgumentException(
                        "reinforcement permille must be 0..1000, got " + permille);
            }
        }
    }

    /**
     * The colour the crew wants the ship's shield bubble drawn in. The ship is the envelope's own;
     * the target is {@link CommandTarget#NONE}. Every constant is a legal request, so the shape
     * check is only that one is named.
     *
     * @param colour the commanded colour
     */
    record ShieldColourPayload(dev.voidcraft.model.shield.ShieldColour colour) implements CommandPayload {
        public ShieldColourPayload {
            Objects.requireNonNull(colour, "colour");
        }
    }

    /**
     * Whether the crew wants the ship's shield raised. The ship is the envelope's own; the target is
     * {@link CommandTarget#NONE}. Both values are legal requests.
     *
     * @param enabled {@code true} to raise every region, {@code false} to stand them all down
     */
    record ShieldEnabledPayload(boolean enabled) implements CommandPayload {
    }

    /**
     * Hull polarization on or off (ADR-0148).
     *
     * @param enabled whether to energise the hull
     */
    record DefensePolarizationPayload(boolean enabled) implements CommandPayload {
    }

    /**
     * The polarization power level (ADR-0148).
     *
     * @param level 1 to 4
     */
    record DefensePowerPayload(int level) implements CommandPayload {
        public DefensePowerPayload {
            if (level < 1 || level > 4) {
                throw new IllegalArgumentException("polarization power level must be 1..4, got " + level);
            }
        }
    }

    /**
     * The stealth mode (ADR-0148).
     *
     * @param mode off, camouflage or cloak
     */
    record DefenseStealthPayload(dev.voidcraft.model.hullfield.StealthMode mode) implements CommandPayload {
        public DefenseStealthPayload {
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * A transporter installation's choice of pads (ADR-0152). The installation is named by its core's component key;
     * the ship is the envelope's own.
     *
     * @param core the installation's core
     * @param sourcePad the pad passengers leave from
     * @param destinationShip the ship the destination pad is on, 0 for the envelope's own ship
     * @param destinationPad the pad they arrive on
     */
    record TransporterTargetPayload(long core, long sourcePad, long destinationShip, long destinationPad)
            implements CommandPayload {
        public TransporterTargetPayload {
            if (core <= 0 || sourcePad <= 0 || destinationPad <= 0 || destinationShip < 0) {
                throw new IllegalArgumentException("component keys are positive and a ship key is not negative, got "
                        + core + ", " + sourcePad + ", " + destinationShip + ", " + destinationPad);
            }
            if (destinationShip == 0 && sourcePad == destinationPad) {
                throw new IllegalArgumentException("a transport's source and destination differ, got " + sourcePad);
            }
        }

        /**
         * A choice of two pads on the envelope's own ship.
         *
         * @param core the installation's core
         * @param sourcePad the pad passengers leave from
         * @param destinationPad the pad they arrive on
         */
        public TransporterTargetPayload(long core, long sourcePad, long destinationPad) {
            this(core, sourcePad, 0, destinationPad);
        }
    }

    /**
     * A transporter installation's choice of a source pad and a landing site (ADR-0152 Amendment 7): the floor cell a
     * landing marker stands on, in the destination ship's model space. The server re-validates it at ENERGIZE and
     * again at the commit; the client only ever sent the marker it picked.
     *
     * @param core the installation's core
     * @param sourcePad the pad passengers leave from
     * @param destinationShip the ship the site is on, 0 for the envelope's own ship
     * @param floorX the site's floor cell
     * @param floorY the site's floor cell
     * @param floorZ the site's floor cell
     */
    record TransporterSitePayload(long core, long sourcePad, long destinationShip, int floorX, int floorY, int floorZ)
            implements CommandPayload {
        public TransporterSitePayload {
            if (core <= 0 || sourcePad <= 0 || destinationShip < 0) {
                throw new IllegalArgumentException("component keys are positive and a ship key is not negative, got "
                        + core + ", " + sourcePad + ", " + destinationShip);
            }
        }
    }

    /**
     * A transport beacon, to land on or to extract from (ADR-0152 Amendment 23).
     *
     * @param core the installation's core
     * @param sourcePad the pad a passenger leaves from when landing on it; ignored for an extraction
     * @param beaconMost the beacon's identity, its most significant bits
     * @param beaconLeast its least significant bits
     */
    record TransporterBeaconPayload(long core, long sourcePad, long beaconMost, long beaconLeast)
            implements CommandPayload {
        public TransporterBeaconPayload {
            if (core <= 0 || sourcePad <= 0) {
                throw new IllegalArgumentException("component keys are positive, got " + core + ", " + sourcePad);
            }
        }

        /** @return the beacon's identity */
        public java.util.UUID beacon() {
            return new java.util.UUID(beaconMost, beaconLeast);
        }
    }

    /**
     * A station destination (ADR-0152 Amendment 22).
     *
     * @param core the installation's core
     * @param sourcePad the pad the passenger leaves from
     * @param stationNamespace the station's content key namespace, as the console was told it
     * @param stationPath its path
     * @param site a site's id in the station's catalog, or -1 for the station alone
     */
    record TransporterStationPayload(long core, long sourcePad, String stationNamespace, String stationPath,
            int site) implements CommandPayload {
        public TransporterStationPayload {
            if (core <= 0 || sourcePad <= 0 || site < -1) {
                throw new IllegalArgumentException("component keys are positive and a site is -1 or more, got "
                        + core + ", " + sourcePad + ", " + site);
            }
            java.util.Objects.requireNonNull(stationNamespace, "stationNamespace");
            java.util.Objects.requireNonNull(stationPath, "stationPath");
        }
    }

    /**
     * A space deployment from a source pad (ADR-0152 Amendment 21).
     *
     * @param core the installation's core
     * @param sourcePad the pad the first passenger leaves from
     */
    record TransporterDeployPayload(long core, long sourcePad) implements CommandPayload {
        public TransporterDeployPayload {
            if (core <= 0 || sourcePad <= 0) {
                throw new IllegalArgumentException("component keys are positive, got " + core + ", " + sourcePad);
            }
        }
    }

    /**
     * A transporter scan of another ship (ADR-0155 D2).
     *
     * @param core the installation's core
     * @param ship the ship to scan, 0 to stop scanning
     */
    record TransporterScanPayload(long core, long ship) implements CommandPayload {
        public TransporterScanPayload {
            if (core <= 0 || ship < 0) {
                throw new IllegalArgumentException("a core key is positive and a ship key not negative, got " + core
                        + ", " + ship);
            }
        }
    }

    /**
     * A pattern lock on one tracked life sign (ADR-0155 D2, level 4), named by the number the console shows.
     *
     * @param core the installation's core
     * @param label the life sign's number, 0 to release the lock
     */
    record TransporterPatternPayload(long core, int label) implements CommandPayload {
        public TransporterPatternPayload {
            if (core <= 0 || label < 0) {
                throw new IllegalArgumentException("a core key is positive and a label not negative, got " + core
                        + ", " + label);
            }
        }
    }

    /**
     * An involuntary transport of the person an installation holds a pattern lock on (ADR-0156 D5).
     *
     * @param core the installation's core
     * @param toBrig true for a brig receiver of the ship, false for a slot in open space
     */
    record TransporterInvoluntaryPayload(long core, boolean toBrig) implements CommandPayload {
        public TransporterInvoluntaryPayload {
            if (core <= 0) {
                throw new IllegalArgumentException("a core key is positive, got " + core);
            }
        }
    }

    /**
     * Tactical's answer to a transport window request (plan section 12.3, D-07).
     *
     * @param request the request's id
     * @param approve whether to open the window
     */
    record TransportWindowAnswerPayload(long request, boolean approve) implements CommandPayload {
        public TransportWindowAnswerPayload {
            if (request <= 0) {
                throw new IllegalArgumentException("a request id is positive, got " + request);
            }
        }
    }

    /**
     * Whether a ship auto-approves friendly transport window requests (D-07).
     *
     * @param autoApprove whether a friendly request opens at once
     */
    record TransportWindowPolicyPayload(boolean autoApprove) implements CommandPayload {
    }

    /**
     * Engineering's transporter switch (plan section 13.5).
     *
     * @param enabled false to stand every installation by, true to bring them back
     */
    record TransportersEnabledPayload(boolean enabled) implements CommandPayload {
    }

    /**
     * A transport inhibitor's mode (plan section 5.8).
     *
     * @param inhibitor the inhibitor's component key
     * @param mode the mode wanted
     */
    record TransporterInhibitorPayload(long inhibitor, InhibitorMode mode) implements CommandPayload {
        public TransporterInhibitorPayload {
            if (inhibitor <= 0) {
                throw new IllegalArgumentException("an inhibitor key is positive, got " + inhibitor);
            }
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * The Captain's authorization of involuntary transport (ADR-0156 D5).
     *
     * @param grant true to authorize for the next 60 s, false to withdraw
     */
    record InvoluntaryAuthorizationPayload(boolean grant) implements CommandPayload {
    }

    /**
     * Beams a paired crew member home (ADR-0152 Amendment 8).
     *
     * @param communicator their communicator's id
     * @param emergency whether it is an emergency extraction
     */
    record TransporterRecallPayload(long communicator, boolean emergency) implements CommandPayload {
        public TransporterRecallPayload {
            if (communicator <= 0) {
                throw new IllegalArgumentException("a communicator id is positive, got " + communicator);
            }
        }
    }

    /**
     * Opens a transport window (ADR-0156, plan section 12.3): one shield region stood down for a friendly transport,
     * raised again when the window closes.
     *
     * @param region the region
     * @param durationTicks how long, 1 to 200 ticks
     */
    record TransportWindowPayload(dev.voidcraft.model.shield.ShieldRegion region, int durationTicks)
            implements CommandPayload {

        /** The longest window, in ticks. */
        public static final int MAX_TICKS = 200;

        public TransportWindowPayload {
            Objects.requireNonNull(region, "region");
            if (durationTicks < 1 || durationTicks > MAX_TICKS) {
                throw new IllegalArgumentException("a transport window lasts 1.." + MAX_TICKS + " ticks, got "
                        + durationTicks);
            }
        }
    }

    /**
     * Energize a transporter installation (ADR-0152): now, or after a countdown the operator spends stepping onto the
     * source pad.
     *
     * @param core the installation's core
     * @param selfDelayTicks 0 to energize now, otherwise 20 to 200 ticks before energizing with the operator aboard
     */
    record TransporterEnergizePayload(long core, int selfDelayTicks) implements CommandPayload {

        /** The shortest self-energize countdown, in ticks. */
        public static final int MIN_SELF_DELAY = 20;
        /** The longest self-energize countdown, in ticks. */
        public static final int MAX_SELF_DELAY = 200;

        public TransporterEnergizePayload {
            if (core <= 0) {
                throw new IllegalArgumentException("a core key is positive, got " + core);
            }
            if (selfDelayTicks != 0 && (selfDelayTicks < MIN_SELF_DELAY || selfDelayTicks > MAX_SELF_DELAY)) {
                throw new IllegalArgumentException("a self-energize countdown is 0 or " + MIN_SELF_DELAY + ".."
                        + MAX_SELF_DELAY + " ticks, got " + selfDelayTicks);
            }
        }
    }

    /**
     * One transporter installation, for a lock or an abort (ADR-0152).
     *
     * @param core the installation's core
     */
    record TransporterCorePayload(long core) implements CommandPayload {
        public TransporterCorePayload {
            if (core <= 0) {
                throw new IllegalArgumentException("a core key is positive, got " + core);
            }
        }
    }

    /**
     * A transporter installation in or out of STANDBY (ADR-0152).
     *
     * @param core the installation's core
     * @param standby whether it should stand by, drawing nothing
     */
    record TransporterStandbyPayload(long core, boolean standby) implements CommandPayload {
        public TransporterStandbyPayload {
            if (core <= 0) {
                throw new IllegalArgumentException("a core key is positive, got " + core);
            }
        }
    }

    /**
     * The operator's vacuum-hazard acknowledgement for one installation (plan section 7.2).
     *
     * @param core the installation's core key
     * @param acknowledged whether the hazard is acknowledged
     */
    record TransporterVacuumPayload(long core, boolean acknowledged) implements CommandPayload {
        public TransporterVacuumPayload {
            if (core <= 0) {
                throw new IllegalArgumentException("a core key is positive, got " + core);
            }
        }
    }

    /**
     * One press on the main viewer's controls (ADR-0078 D3). The ship is the envelope's own and the
     * target is {@link CommandTarget#NONE}: a ship has one main viewer. Every constant is a legal
     * request, so the shape check is only that one is named.
     *
     * @param request the press
     */
    record ViewerRequestPayload(dev.voidcraft.model.viewscreen.ViewerRequest request) implements CommandPayload {
        public ViewerRequestPayload {
            Objects.requireNonNull(request, "request");
        }
    }

    /**
     * A weapon mount's requested fire direction, in the mount's own ship-local space. The mount is
     * named by the envelope's target, not here, matching every other component-targeted payload.
     *
     * @param aimDirectionModel the requested ship-local aim direction; arc-checked by the handler
     */
    record WeaponFireRequestPayload(ModelVector aimDirectionModel)
            implements CommandPayload {
        public WeaponFireRequestPayload {
            Objects.requireNonNull(aimDirectionModel, "aimDirectionModel");
            if (aimDirectionModel.length() == 0.0) {
                throw new IllegalArgumentException("aim direction must not be the zero vector");
            }
        }
    }

    /**
     * A bank fire (Issue #272, ADR-0071): which mounts, and whether to aim them at the seat's own
     * designation or along their own facings. The ship is the envelope's own ({@code OnShip}); the
     * target, every aim and every mount's identity are decided on the server, so this carries only
     * two choices a button can make.
     *
     * @param selector which mounts
     * @param aim how they are aimed
     */
    record BankFirePayload(dev.voidcraft.model.firecontrol.BankSelector selector,
            dev.voidcraft.model.firecontrol.AimMode aim) implements CommandPayload {
        public BankFirePayload {
            Objects.requireNonNull(selector, "selector");
            Objects.requireNonNull(aim, "aim");
        }
    }

    /**
     * A launcher mount's requested launch: an optional designated target and the requested
     * ship-local aim direction. The mount is named by the envelope's target, not here, matching
     * {@link WeaponFireRequestPayload}.
     *
     * @param target the designated target ship; required only when the chambered round is
     *     guided, which the handler — not this constructor — is positioned to check
     * @param aimDirectionModel the requested ship-local aim direction; arc-checked by the handler
     */
    record LauncherFireRequestPayload(Optional<TargetRef> target, ModelVector aimDirectionModel)
            implements CommandPayload {
        public LauncherFireRequestPayload {
            Objects.requireNonNull(target, "target");
            Objects.requireNonNull(aimDirectionModel, "aimDirectionModel");
            if (aimDirectionModel.length() == 0.0) {
                throw new IllegalArgumentException("aim direction must not be the zero vector");
            }
        }
    }

    /**
     * One sensor array's commanded mode. The array is named by the envelope's target, not here,
     * matching every other component-targeted payload.
     *
     * @param mode the commanded mode
     */
    record SensorModePayload(dev.voidcraft.model.sensor.SensorMode mode) implements CommandPayload {
        public SensorModePayload {
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * One electronic-warfare emitter's commanded mode. The emitter is named by the envelope's
     * target, not here, matching every other component-targeted payload.
     *
     * @param mode the commanded mode
     */
    record EwarModePayload(dev.voidcraft.model.ewar.EwarMode mode) implements CommandPayload {
        public EwarModePayload {
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * Tactical letting go of whatever it currently has designated.
     *
     * <p>A separate kind rather than a token of zero on {@link TargetSelectionPayload}, because a
     * magic value in a validated payload is a validation hole waiting to be found, and because the
     * two coalesce separately: a select and a release submitted in the same tick are two different
     * desired states and both should be applied in sequence order, not collapsed into whichever
     * arrived last under one key.
     *
     * <p>It carries nothing. What is being released is whatever this seat currently holds, and
     * naming it would offer somewhere to put a claim about somebody else's designation.
     */
    record TargetReleasePayload() implements CommandPayload {
    }

    /**
     * Tactical's designated contact and, optionally, one subsystem of it.
     *
     * <p>The contact is named by the raw value of the observer's own opaque {@code ContactToken}
     * rather than by the token type, because a payload is a wire shape and a client holds nothing
     * but that number. The handler resolves it against the submitting observer, so a token
     * belonging to somebody else resolves to nothing rather than to somebody else's contact.
     *
     * <p>The shape bound here is sanity, not entitlement: a non-positive token and a negative
     * subsystem index cannot be built at all, and whether this observer has earned the named
     * subsystem is stage 9's question.
     *
     * <p>Since plan 3.1 the selection carries an {@link dev.voidcraft.model.targeting.AimSpec}: the centre, one
     * disclosed subsystem, a sixth of the hull, a system of the hull's, or the part Science marked.
     *
     * @param contactToken the observer's own contact token value, positive
     * @param aim what on the contact the seat aims at
     */
    record TargetSelectionPayload(long contactToken, dev.voidcraft.model.targeting.AimSpec aim)
            implements CommandPayload {
        public TargetSelectionPayload {
            Objects.requireNonNull(aim, "aim");
            if (contactToken <= 0L) {
                throw new IllegalArgumentException(
                        "contact token must be positive, got " + contactToken);
            }
        }

        /**
         * The selection every caller made before plan 3.1: the whole hull, or one disclosed subsystem.
         *
         * @param contactToken the observer's own contact token value, positive
         * @param subsystemIndex the disclosed subsystem index, empty to designate the whole hull
         */
        public TargetSelectionPayload(long contactToken, java.util.OptionalInt subsystemIndex) {
            this(contactToken, legacyAim(subsystemIndex));
        }

        private static dev.voidcraft.model.targeting.AimSpec legacyAim(java.util.OptionalInt subsystemIndex) {
            Objects.requireNonNull(subsystemIndex, "subsystemIndex");
            if (subsystemIndex.isPresent() && subsystemIndex.getAsInt() < 0) {
                throw new IllegalArgumentException(
                        "subsystem index must not be negative, got " + subsystemIndex.getAsInt());
            }
            return dev.voidcraft.model.targeting.AimSpec.fromLegacy(subsystemIndex);
        }

        /** The subsystem this selection names, empty for every aim but one subsystem. */
        public java.util.OptionalInt subsystemIndex() {
            return aim.legacyIndex();
        }
    }

    /**
     * Science marking one part of a contact for Tactical on the same ship (plan 3.1, {@code SCIENCE_MARK}), or
     * clearing its mark. Resolved against the submitting seat's own contact and discovery, exactly as
     * {@link TargetSelectionPayload} is, so a token or index from anybody else's plot names nothing.
     *
     * @param contactToken the seat's own contact token value, positive
     * @param subsystemIndex the disclosed subsystem index Science marks; empty to clear its mark on the contact
     */
    record SubsystemMarkPayload(long contactToken, java.util.OptionalInt subsystemIndex) implements CommandPayload {
        public SubsystemMarkPayload {
            Objects.requireNonNull(subsystemIndex, "subsystemIndex");
            if (contactToken <= 0L) {
                throw new IllegalArgumentException("contact token must be positive, got " + contactToken);
            }
            if (subsystemIndex.isPresent() && subsystemIndex.getAsInt() < 0) {
                throw new IllegalArgumentException(
                        "subsystem index must not be negative, got " + subsystemIndex.getAsInt());
            }
        }
    }

    /**
     * The contacts a Tactical seat tracks beside its designation (ADR-0106), most important first.
     *
     * <p>Each is the raw value of the observer's own opaque {@code ContactToken}, as a designation is. The handler
     * stores them for the submitting seat only, and one that seat does not hold solves to nothing, so a token
     * belonging to somebody else names nothing.
     *
     * @param contactTokens the tokens, each positive, at most {@link #MAX_TRACKS}; empty to track none
     */
    record TargetTracksPayload(java.util.List<Long> contactTokens) implements CommandPayload {

        /** The most contacts one seat tracks beside its designation. */
        public static final int MAX_TRACKS = 8;

        public TargetTracksPayload {
            contactTokens = java.util.List.copyOf(Objects.requireNonNull(contactTokens, "contactTokens"));
            if (contactTokens.size() > MAX_TRACKS) {
                throw new IllegalArgumentException(
                        "at most " + MAX_TRACKS + " tracks, got " + contactTokens.size());
            }
            for (long token : contactTokens) {
                if (token <= 0L) {
                    throw new IllegalArgumentException("contact token must be positive, got " + token);
                }
            }
        }
    }

    /**
     * The Helm's throttle lever, set outright or stepped (Issue #283).
     *
     * <p>A console key is a step, and a step is only meaningful against where the lever is, which
     * is server state: so the payload says which it is and the handler reads the lever, rather
     * than the console guessing an absolute value from a readout that may be a tick old.
     *
     * @param permille the absolute position {@code [0, 1000]}, or the step {@code [-1000, 1000]}
     * @param relative true for a step from the current position
     */
    record HelmThrottlePayload(int permille, boolean relative) implements CommandPayload {
        public HelmThrottlePayload {
            int min = relative ? -HelmThrottle.MAX_PERMILLE : HelmThrottle.MIN_PERMILLE;
            if (permille < min || permille > HelmThrottle.MAX_PERMILLE) {
                throw new IllegalArgumentException("throttle " + (relative ? "step" : "setting")
                        + " must be in [" + min + ", " + HelmThrottle.MAX_PERMILLE + "] permille, got "
                        + permille);
            }
        }
    }

    /**
     * How hover flies Up and Down (ADR-0064 Amendment 1): set outright, or, with no mode, toggled from where it stands
     * when the command drains (a console key is a toggle, and the mode is server state).
     *
     * @param mode the mode to set; empty to toggle
     */
    record HelmVerticalPayload(Optional<dev.voidcraft.model.helm.HoverVertical> mode) implements CommandPayload {
        public HelmVerticalPayload {
            Objects.requireNonNull(mode, "mode");
        }

        /** @return the toggle a console key sends */
        public static HelmVerticalPayload toggle() {
            return new HelmVerticalPayload(Optional.empty());
        }
    }

    /**
     * The Helm's power distribution (task #35, ADR-0098): one family set to a number of pips, the other two
     * rebalanced by the server from where they stand; or, with no family, every family put back to balanced.
     *
     * @param family the family the pilot moved; empty to balance
     * @param pips what it was moved to, {@code [MIN_PIPS, MAX_PIPS]}; ignored when balancing
     */
    record PowerDistributionPayload(Optional<PowerFamily> family, int pips) implements CommandPayload {
        public PowerDistributionPayload {
            Objects.requireNonNull(family, "family");
            if (family.isPresent() && (pips < PowerDistribution.MIN_PIPS || pips > PowerDistribution.MAX_PIPS)) {
                throw new IllegalArgumentException("a family holds " + PowerDistribution.MIN_PIPS + " to "
                        + PowerDistribution.MAX_PIPS + " pips, got " + pips);
            }
        }

        /** @return the payload that balances every family */
        public static PowerDistributionPayload balance() {
            return new PowerDistributionPayload(Optional.empty(), PowerDistribution.BALANCED_PIPS);
        }
    }

    /**
     * An order to the Helm's autopilot. Already validated by {@link AutopilotOrder}: a waypoint
     * inside the world, a standoff inside its range, and nothing a mode does not take.
     *
     * @param order the order
     */
    record AutopilotPayload(AutopilotOrder order) implements CommandPayload {
        public AutopilotPayload {
            Objects.requireNonNull(order, "order");
        }
    }

    /**
     * A warp order (Issue #43, ADR-0171 D4): only the intent. The server resolves the leg, the drive, the corridor and
     * every point from committed state; nothing here names a place.
     *
     * @param intent what is asked
     */
    record WarpPayload(dev.voidcraft.model.warp.Warp.Intent intent) implements CommandPayload {
        public WarpPayload {
            Objects.requireNonNull(intent, "intent");
        }
    }

    /**
     * The warp factor her crew ask her to fly at (ADR-0185), on the same three warp kinds and under the same lease as
     * {@link WarpPayload}. Its own variant, not a field on that one, so crew files written before it read unchanged.
     * The server decides whether her coils and core reach it.
     *
     * @param factor the factor, 1 to 9
     */
    record WarpFactorPayload(int factor) implements CommandPayload {
        public WarpFactorPayload {
            if (factor < dev.voidcraft.model.warp.WarpFactors.MIN
                    || factor > dev.voidcraft.model.warp.WarpFactors.MAX) {
                throw new IllegalArgumentException("a warp factor is 1 to 9, not " + factor);
            }
        }
    }

    /**
     * INTERCEPT (ADR-0186): the field her crew's warp scanner reads under this handle, the one their own picture
     * shows. A handle is the reading ship's own, never another ship's key: the server resolves it against the scan it
     * last sent this ship, so nothing here can name a ship the crew were not shown.
     *
     * @param handle the field's handle, at least 1
     */
    record InterceptPayload(int handle) implements CommandPayload {
        public InterceptPayload {
            if (handle < 1) {
                throw new IllegalArgumentException("a warp scan handle is at least 1, not " + handle);
            }
        }
    }

    /**
     * SLIPSTREAM (ADR-0187): pursue the field or wake her crew's warp scanner reads under this handle, and break into
     * its bubble on this side. The handle is the reading ship's own, as INTERCEPT's is.
     *
     * @param handle the field's or wake's handle, at least 1
     * @param side where she breaks in: 0 behind, 1 above, 2 below (the bubble's own order of its sides)
     */
    record SlipstreamPayload(int handle, int side) implements CommandPayload {
        /** The sides, by number. */
        public static final int BEHIND = 0;
        public static final int ABOVE = 1;
        public static final int BELOW = 2;

        public SlipstreamPayload {
            if (handle < 1) {
                throw new IllegalArgumentException("a warp scan handle is at least 1, not " + handle);
            }
            if (side < BEHIND || side > BELOW) {
                throw new IllegalArgumentException("a side is 0 behind, 1 above or 2 below, not " + side);
            }
        }
    }

    /** SLIPSTREAM called off (ADR-0187), before the break-in. */
    record SlipstreamCancelPayload() implements CommandPayload {
    }

    /**
     * A planet transition the Helm asks for (Issue #41, ADR-0170): enter a body's orbit from its rendezvous range,
     * leave it from upper orbit, or cancel. The body is named by its stable key and an optional chart target; the
     * server resolves every coordinate and dimension itself, so nothing here can choose where the hull goes.
     *
     * @param intent what is asked
     * @param body the body, by its stable celestial key
     * @param target an explicit chart point to be inserted above; empty for the point beneath the ship
     */
    record PlanetTransitionPayload(dev.voidcraft.model.planet.PlanetTransition.Intent intent,
            dev.voidcraft.model.celestial.CelestialKey body,
            Optional<dev.voidcraft.model.planet.PlanetTransition.Target> target) implements CommandPayload {
        public PlanetTransitionPayload {
            Objects.requireNonNull(intent, "intent");
            Objects.requireNonNull(body, "body");
            Objects.requireNonNull(target, "target");
            if (target.isPresent() && intent != dev.voidcraft.model.planet.PlanetTransition.Intent.ENTER_ORBIT) {
                throw new IllegalArgumentException("only an orbit entry takes a chart target");
            }
        }
    }

    /**
     * The Helm seat's navigation target: the raw value of the seat's own contact token, or none to
     * clear it. Resolved against the submitting seat, exactly as {@link TargetSelectionPayload} is,
     * so a token from anybody else's plot names nothing.
     *
     * @param contactToken the seat's own contact token value, positive; empty to clear
     */
    record NavTargetPayload(OptionalLong contactToken) implements CommandPayload {
        public NavTargetPayload {
            Objects.requireNonNull(contactToken, "contactToken");
            if (contactToken.isPresent() && contactToken.getAsLong() <= 0L) {
                throw new IllegalArgumentException(
                        "contact token must be positive, got " + contactToken.getAsLong());
            }
        }
    }

    /** Toggle whether ENGAGE ALL may use Nullstar launchers. */
    record EngageAllNullstarTogglePayload() implements CommandPayload {
    }

    /**
     * ENGAGE ALL on or off, and the rules it engages under (ADR-0087). Names no ship and no target: the
     * envelope names the commanding ship, and the automation chooses every target from that ship's own
     * sensors.
     *
     * @param engage true to engage, false to stand the automation down
     * @param rules which contacts it may choose; ignored when {@code engage} is false
     */
    record EngageAllPayload(boolean engage, dev.voidcraft.model.automation.EngagementRules rules)
            implements CommandPayload {
        public EngageAllPayload {
            Objects.requireNonNull(rules, "rules");
        }
    }

    /**
     * A point-defense mount's commanded engagement mode. The mount is named by the envelope's
     * target, not here, matching every other component-targeted payload.
     *
     * @param mode the commanded mode
     */
    record PointDefenseModeRequestPayload(PointDefenseMode mode) implements CommandPayload {
        public PointDefenseModeRequestPayload {
            Objects.requireNonNull(mode, "mode");
        }
    }

    /**
     * A tractor emitter's commanded mode and how an engage should find its target (ADR-0072).
     *
     * <p>Deliberately carries no ship. A {@link dev.voidcraft.model.tractor.TractorAim#DESIGNATED}
     * engage reads the submitting seat's own designation and lock on the server, so a payload copied
     * from another client, or forged, has nothing in it to point the beam anywhere else. A mode sent
     * to an emitter that already holds a link changes only its mode; retargeting takes a
     * {@link dev.voidcraft.model.tractor.TractorMode#RELEASE} first.
     *
     * @param mode hold, pull, push, or release
     * @param aim boresight or designated; ignored by a release and by a mode change on a held link
     */
    record TractorModePayload(dev.voidcraft.model.tractor.TractorMode mode, dev.voidcraft.model.tractor.TractorAim aim)
            implements CommandPayload {
        public TractorModePayload {
            Objects.requireNonNull(mode, "mode");
            Objects.requireNonNull(aim, "aim");
        }
    }

    /**
     * A tractor emitter's strength (ADR-0072): a setting in permille of its full force, or a step from the
     * setting the emitter holds when the command is applied (Issue #276's review). A console's Weaker and
     * Stronger keys are steps, so two pressed before one drain are two steps, as the Helm's throttle keys are.
     *
     * @param permille the setting, 100..1000; or, relative, the step, −900..900
     * @param relative whether {@code permille} is a step from the current setting
     */
    record TractorStrengthPayload(int permille, boolean relative) implements CommandPayload {
        public TractorStrengthPayload {
            int min = dev.voidcraft.model.tractor.TractorEmitterExtension.MIN_STRENGTH_PERMILLE;
            int max = dev.voidcraft.model.tractor.TractorEmitterExtension.MAX_STRENGTH_PERMILLE;
            int low = relative ? min - max : min;
            int high = relative ? max - min : max;
            if (permille < low || permille > high) {
                throw new IllegalArgumentException("tractor strength " + (relative ? "step" : "setting")
                        + " must be " + low + ".." + high + " permille, got " + permille);
            }
        }

        /**
         * A setting.
         *
         * @param permille 100..1000
         */
        public TractorStrengthPayload(int permille) {
            this(permille, false);
        }
    }

    /**
     * The Captain taking, or handing back, the controls of one console's role on their own ship
     * ({@code voidcraft:command.claim_console}, ADR-0132): every command domain that role holds and the Captain
     * does not.
     *
     * @param console the console role whose domains are claimed or returned
     * @param claim true to take them, false to hand them back
     */
    record ConsoleClaimPayload(StationRole console, boolean claim) implements CommandPayload {

        public ConsoleClaimPayload {
            Objects.requireNonNull(console, "console");
        }
    }

    /**
     * A tractor emitter's tow length, in tenths of a metre (ADR-0081 D2): a setting, or a step from the
     * setting the emitter holds when the command is applied, as a strength step is. Only a plausible length
     * is a payload at all; the server clamps it to the emitter's own standoff and range, which the client
     * does not know.
     *
     * @param decimetres the setting, 1 to
     *     {@value dev.voidcraft.model.tractor.TractorEmitterExtension#MAX_TOW_LENGTH_DECIMETRES}; or, relative,
     *     the step, of at most that much either way
     * @param relative whether {@code decimetres} is a step from the current setting
     */
    record TractorLengthPayload(int decimetres, boolean relative) implements CommandPayload {
        public TractorLengthPayload {
            int max = dev.voidcraft.model.tractor.TractorEmitterExtension.MAX_TOW_LENGTH_DECIMETRES;
            int low = relative ? -max : 1;
            if (decimetres < low || decimetres > max) {
                throw new IllegalArgumentException("tractor tow length " + (relative ? "step" : "setting")
                        + " must be " + low + ".." + max + " decimetres, got " + decimetres);
            }
        }

        /**
         * A setting.
         *
         * @param decimetres 1 to
         *     {@value dev.voidcraft.model.tractor.TractorEmitterExtension#MAX_TOW_LENGTH_DECIMETRES}
         */
        public TractorLengthPayload(int decimetres) {
            this(decimetres, false);
        }
    }

    /**
     * One of the crew's switches on a tractor emitter (tractor v2): Arm, Stay armed, Auto re-latch or Power. The
     * target names one emitter, or none for every emitter aboard the commanding ship.
     *
     * @param which the switch
     * @param on whether it is on
     */
    record TractorSwitchPayload(dev.voidcraft.model.tractor.TractorEmitterSwitch which, boolean on)
            implements CommandPayload {
        public TractorSwitchPayload {
            java.util.Objects.requireNonNull(which, "which");
        }
    }

    /**
     * The commanding ship's tractor level (tractor v2): Manual, Auto group or Auto catch. The target is the ship.
     *
     * @param level the level
     */
    record TractorAutoLevelPayload(dev.voidcraft.model.tractor.TractorAutoLevel level) implements CommandPayload {
        public TractorAutoLevelPayload {
            java.util.Objects.requireNonNull(level, "level");
        }
    }

    /**
     * One edit to the ship's auto catch list (tractor v2): add the seat's own contact in a mode, or take a listed ship
     * off by her place on the list (1 to 8), which the crew can do after they lose sight of her. The token is the
     * seat's own and resolves only against its knowledge, so a copied token names nothing.
     *
     * @param contactToken the contact to add, {@link #DESIGNATED} for the seat's tractor designation, or 0 to take
     *     one off
     * @param slot the place on the list to take off, or 0 to add
     * @param mode the mode she is caught in to add her, or empty to take her off
     */
    record TractorAutoCatchPayload(long contactToken, int slot,
            java.util.Optional<dev.voidcraft.model.tractor.TractorMode> mode) implements CommandPayload {

        /** The token that names no contact but the pressing seat's own tractor designation (the console's key). */
        public static final long DESIGNATED = -1L;

        public TractorAutoCatchPayload {
            java.util.Objects.requireNonNull(mode, "mode");
            if (mode.isPresent() == (contactToken == 0L) || mode.isPresent() == (slot != 0)) {
                throw new IllegalArgumentException("a catch is added by its contact in a mode, or taken off by slot");
            }
            if (slot < 0 || slot > dev.voidcraft.model.tractor.TractorShipSettings.MAXIMUM_CATCHES) {
                throw new IllegalArgumentException("slot " + slot);
            }
            if (contactToken < 0L && contactToken != DESIGNATED) {
                throw new IllegalArgumentException("contact token " + contactToken);
            }
            if (mode.isPresent() && !mode.get().engages()) {
                throw new IllegalArgumentException("a catch is made in a holding mode");
            }
        }
    }

    /**
     * One change to the ship's automation (ADR-0147 D2). The envelope names the ship; the edit names nothing outside
     * her, and every rule in it was already bounded when it was built.
     *
     * @param edit the change
     */
    record AutomationEditPayload(dev.voidcraft.model.automation.AutomationEdit edit) implements CommandPayload {
        public AutomationEditPayload {
            Objects.requireNonNull(edit, "edit");
        }
    }

    /**
     * The Helm's route order (Issue #42, ADR-0169 D6): confirm the route to one charted destination, or clear the
     * ship's confirmed route.
     *
     * <p>The payload names a destination by its stable key and nothing else: no coordinate, no leg, no hazard. The
     * handler plans the route again on the server from the ship's own charts, so a client cannot confirm a route
     * the server would not plan. {@link #catalogRevision} and {@link #routeDigest} are what the pilot reviewed:
     * when the charts changed since, or the route the server plans now is not that one, the order is
     * {@code SUPERSEDED} and the pilot reviews it again.
     *
     * @param destination the destination, or empty to clear the route
     * @param preference which of the compared routes was chosen
     * @param catalogRevision the catalog revision the reviewed route was planned under
     * @param routeDigest the reviewed route's {@code RoutePlan.digestOf}
     */
    record RoutePayload(Optional<dev.voidcraft.model.celestial.CelestialKey> destination,
            dev.voidcraft.model.navigation.RoutePreference preference, long catalogRevision, long routeDigest)
            implements CommandPayload {
        public RoutePayload {
            Objects.requireNonNull(destination, "destination");
            Objects.requireNonNull(preference, "preference");
            destination.ifPresent(key -> {
                if (!key.isReplicable()) {
                    throw new IllegalArgumentException("destination key is not replicable");
                }
            });
            if (catalogRevision < 0) {
                throw new IllegalArgumentException("catalog revision must be non-negative, got " + catalogRevision);
            }
        }

        /** @return the order that clears the ship's route */
        public static RoutePayload clear() {
            return new RoutePayload(Optional.empty(), dev.voidcraft.model.navigation.RoutePreference.FASTEST, 0L,
                    0L);
        }
    }

    /**
     * One DRONES tab order (repair drone spec section 14). Each drone kind admits only its own order type; the
     * drone system checks the order against authoritative fleet state when it applies.
     *
     * @param command the order
     */
    record DronePayload(dev.voidcraft.model.drone.DroneCommand command) implements CommandPayload {
        public DronePayload {
            Objects.requireNonNull(command, "command");
        }
    }
}
