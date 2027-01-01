package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.firecontrol.FireTargetRelation;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.tractor.TractorFaultCode;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Objects;
import java.util.Optional;

/**
 * One of this hull's own tractor emitters, as its own Tactical seat is shown it (Issue #276, tractor T4;
 * ADR-0072, ADR-0073): whether it can engage, what it holds, how hard it is working and what last
 * stopped it.
 *
 * <p>What it holds is named only as this seat itself knows it — the seat's own {@link ContactToken} for
 * the held hull, and whether that is the contact the seat designated — exactly as a fire result names a
 * struck ship (ADR-0067). A hull the seat holds no contact on is {@link FireTargetRelation#UNIDENTIFIED}
 * and carries no token. No ship key, force, attachment point or power figure rides here; the row is
 * display-quantised like every readiness row, so a beam settling at one hold length is not a packet a
 * tick.
 *
 * @param slot the emitter's slot as the console numbers it (T1 is slot 1, by component-key order), 1 to
 *     {@link TacticalReadinessProjection#MAXIMUM_TRACTORS}
 * @param grade its class
 * @param operational whether it can act at all: not destroyed and not inoperative
 * @param engaging whether an engage the crew asked for is waiting for the server to resolve it
 * @param linkMode what its beam is doing to the hull it holds, empty when it holds none; never
 *     {@link TractorMode#RELEASE}; {@link TractorMode#TOW} and {@link TractorMode#DOCK} since ADR-0081
 * @param strengthPermille the crew's strength setting, 100 to 1000 in steps of
 *     {@value #STRENGTH_STEP_PERMILLE}
 * @param power what the ship's power network did for it on the reporting tick
 * @param alarm its heat alarm
 * @param relation how this seat knows the hull it holds: {@link FireTargetRelation#NONE} exactly when it
 *     holds none
 * @param contact the seat's own token for that hull, exactly for {@link FireTargetRelation#DESIGNATED}
 *     and {@link FireTargetRelation#OTHER_CONTACT}
 * @param beamMetres the beam's length in whole metres, saturating at {@value #MAXIMUM_METRES}; 0 when it
 *     holds nothing
 * @param strainPermille its strain over the strain that breaks it, in {@value #STRAIN_STEP_PERMILLE}
 *     steps, 0 to 1000; 0 when it holds nothing
 * @param lastFault why it last refused an engage or let go, when it has: a refusal such as
 *     {@link TractorFaultCode#NO_LOCK}, a break such as {@link TractorFaultCode#OVERSTRAINED}, or an
 *     ordinary end such as {@link TractorFaultCode#RELEASED_BY_CREW}
 * @param aimsAtDesignation whether an engage key pressed at this seat now would aim at the seat's own
 *     designation rather than down the emitter's axis: the server's own choice for the press (Issue #276's
 *     review), so the page never says one thing and the press does another. The same for every row a seat
 *     is sent.
 * @param towMetres the tether a TOW beam holds its hull at; the distance a DOCK beam has still to lead
 *     its craft, rounded up; otherwise the crew's tow length setting, which a TOW would use. Whole metres,
 *     saturating at {@value #MAXIMUM_METRES}; 0 for a setting the crew never made (ADR-0081)
 * @param docked whether a DOCK beam reports its craft docked: in place, turned, and at rest there
 * @param cycle tractor v2: where it is in its cycle, its role, its group and its heat (readiness v6)
 */
public record TractorEmitterReadiness(
        int slot,
        ComponentGrade grade,
        boolean operational,
        boolean engaging,
        Optional<TractorMode> linkMode,
        int strengthPermille,
        PowerFeed power,
        ThermalAlarmLevel alarm,
        FireTargetRelation relation,
        Optional<ContactToken> contact,
        int beamMetres,
        int strainPermille,
        Optional<TractorFaultCode> lastFault,
        boolean aimsAtDesignation,
        int towMetres,
        boolean docked,
        TractorCycleReadiness cycle) {

    /** The step a strength setting rides in, permille. */
    public static final int STRENGTH_STEP_PERMILLE = 10;

    /** The step a strain rides in, permille of the strain that breaks the beam. */
    public static final int STRAIN_STEP_PERMILLE = 100;

    /** The longest beam a row reports, metres: the byte it rides as. */
    public static final int MAXIMUM_METRES = 255;

    public TractorEmitterReadiness {
        Objects.requireNonNull(cycle, "cycle");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(linkMode, "linkMode");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(alarm, "alarm");
        Objects.requireNonNull(relation, "relation");
        Objects.requireNonNull(contact, "contact");
        Objects.requireNonNull(lastFault, "lastFault");
        TacticalReadinessProjection.requireRange(slot, 1, TacticalReadinessProjection.MAXIMUM_TRACTORS, "slot");
        if (linkMode.orElse(null) == TractorMode.RELEASE) {
            throw new IllegalArgumentException("a beam that holds something is holding, pulling or pushing it");
        }
        TacticalReadinessProjection.requireRange(strengthPermille, 100, 1000, "strengthPermille");
        if (strengthPermille % STRENGTH_STEP_PERMILLE != 0) {
            throw new IllegalArgumentException("a strength rides in steps of " + STRENGTH_STEP_PERMILLE
                    + " permille, got " + strengthPermille);
        }
        boolean holding = linkMode.isPresent();
        if (holding == (relation == FireTargetRelation.NONE)) {
            throw new IllegalArgumentException("a row names how it knows its held hull exactly when it holds one");
        }
        boolean named = relation == FireTargetRelation.DESIGNATED || relation == FireTargetRelation.OTHER_CONTACT;
        if (named != contact.isPresent()) {
            throw new IllegalArgumentException("a contact travels exactly with a relation that names one");
        }
        TacticalReadinessProjection.requireRange(beamMetres, 0, MAXIMUM_METRES, "beamMetres");
        TacticalReadinessProjection.requireRange(strainPermille, 0, 1000, "strainPermille");
        if (strainPermille % STRAIN_STEP_PERMILLE != 0) {
            throw new IllegalArgumentException("a strain rides in steps of " + STRAIN_STEP_PERMILLE
                    + " permille, got " + strainPermille);
        }
        if (!holding && (beamMetres != 0 || strainPermille != 0)) {
            throw new IllegalArgumentException("a beam's length and strain travel only while it holds something");
        }
        TacticalReadinessProjection.requireRange(towMetres, 0, MAXIMUM_METRES, "towMetres");
        if (docked && linkMode.orElse(null) != TractorMode.DOCK) {
            throw new IllegalArgumentException("only a DOCK beam reports its craft docked");
        }
    }

    /**
     * A row as version 5 carried it: no cycle, so cold.
     *
     * @param slot the slot
     * @param grade its class
     * @param operational whether it can act
     * @param engaging whether an engage is waiting
     * @param linkMode what its beam is doing
     * @param strengthPermille its strength setting
     * @param power its power feed
     * @param alarm its heat alarm
     * @param relation how this seat knows the held hull
     * @param contact the seat's token for it
     * @param beamMetres the beam's length
     * @param strainPermille its strain
     * @param lastFault why it last refused or let go
     * @param aimsAtDesignation whether the seat's engage keys aim at its designation
     * @param towMetres the tow length or distance to the dock
     * @param docked whether a DOCK beam's craft is docked
     */
    public TractorEmitterReadiness(int slot, ComponentGrade grade, boolean operational, boolean engaging,
            Optional<TractorMode> linkMode, int strengthPermille, PowerFeed power, ThermalAlarmLevel alarm,
            FireTargetRelation relation, Optional<ContactToken> contact, int beamMetres, int strainPermille,
            Optional<TractorFaultCode> lastFault, boolean aimsAtDesignation, int towMetres, boolean docked) {
        this(slot, grade, operational, engaging, linkMode, strengthPermille, power, alarm, relation, contact,
                beamMetres, strainPermille, lastFault, aimsAtDesignation, towMetres, docked,
                TractorCycleReadiness.COLD);
    }

    /**
     * @param next where the emitter is in its cycle
     * @return this row with that cycle
     */
    public TractorEmitterReadiness withCycle(TractorCycleReadiness next) {
        return new TractorEmitterReadiness(slot, grade, operational, engaging, linkMode, strengthPermille, power,
                alarm, relation, contact, beamMetres, strainPermille, lastFault, aimsAtDesignation, towMetres, docked,
                next);
    }

    /**
     * A row as version 3 carried it: no aim choice, no tow length and nothing docked.
     *
     * @param slot the slot
     * @param grade its class
     * @param operational whether it can act
     * @param engaging whether an engage is waiting
     * @param linkMode what its beam is doing
     * @param strengthPermille its strength setting
     * @param power its power feed
     * @param alarm its heat alarm
     * @param relation how this seat knows the held hull
     * @param contact the seat's token for it
     * @param beamMetres the beam's length
     * @param strainPermille its strain
     * @param lastFault why it last refused or let go
     */
    public TractorEmitterReadiness(int slot, ComponentGrade grade, boolean operational, boolean engaging,
            Optional<TractorMode> linkMode, int strengthPermille, PowerFeed power, ThermalAlarmLevel alarm,
            FireTargetRelation relation, Optional<ContactToken> contact, int beamMetres, int strainPermille,
            Optional<TractorFaultCode> lastFault) {
        this(slot, grade, operational, engaging, linkMode, strengthPermille, power, alarm, relation, contact,
                beamMetres, strainPermille, lastFault, false, 0, false);
    }

    /**
     * A strength quantised to the step a row carries, and clamped into the emitter's range.
     *
     * @param permille the setting
     * @return the value a row carries
     */
    public static int quantiseStrength(int permille) {
        int stepped = Math.round(permille / (float) STRENGTH_STEP_PERMILLE) * STRENGTH_STEP_PERMILLE;
        return Math.max(100, Math.min(1000, stepped));
    }

    /**
     * A strain fraction quantised to the step a row carries.
     *
     * @param fraction strain over the strain that breaks the beam; non-finite reads as broken
     * @return the value a row carries, 0 to 1000
     */
    public static int quantiseStrain(double fraction) {
        if (!Double.isFinite(fraction)) {
            return 1000;
        }
        long stepped = Math.round(Math.max(0.0, fraction) * 1000.0 / STRAIN_STEP_PERMILLE) * STRAIN_STEP_PERMILLE;
        return (int) Math.min(1000L, stepped);
    }

    /**
     * A beam length in the whole metres a row carries.
     *
     * @param metres the length
     * @return the value a row carries, 0 to {@value #MAXIMUM_METRES}
     */
    public static int quantiseMetres(double metres) {
        if (!Double.isFinite(metres) || metres <= 0.0) {
            return 0;
        }
        return (int) Math.min(MAXIMUM_METRES, Math.round(metres));
    }

    /**
     * A distance still to go in the whole metres a row carries, rounded up, so a craft 0.3 m out reads 1 m
     * rather than a docked-looking 0.
     *
     * @param metres the distance
     * @return the value a row carries, 0 to {@value #MAXIMUM_METRES}
     */
    public static int quantiseRemaining(double metres) {
        if (!Double.isFinite(metres) || metres <= 0.0) {
            return 0;
        }
        return (int) Math.min(MAXIMUM_METRES, Math.ceil(metres));
    }
}
