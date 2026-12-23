package dev.voidcraft.contract.systems;

import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * What the Captain's seat is shown about its own hull on the whole-ship systems display: every
 * installed component where it sits, with its health and its power; the six shield faces; the power
 * budget and each reactor; every compartment's air and the box it fills; the cells open to vacuum;
 * and the hull blocks that have been hit and still stand.
 *
 * <p>It follows {@code TacticalReadinessProjection}'s pattern: a record here, a projector in
 * {@code voidcraft-replication}, one codec ({@link ShipSystemsCodec}), one channel
 * ({@code voidcraft:ship_systems}). ADR-0061 records the disclosure decision.
 *
 * <p><b>It describes the observer's own hull and nothing else.</b> No field here could be filled by
 * another ship: there is no contact, no target and no foreign cell. The contact picture on the same
 * display is the seat's own Science report, which every seated observer already receives; this
 * projection adds nothing to it. It is published only to a seat whose role holds the
 * {@code COMMAND} domain.
 *
 * <p><b>It is bounded.</b> Every list has a ceiling and reports what it could not carry as a count:
 * a hull with more components than {@link #MAXIMUM_COMPONENTS} names the excess in
 * {@link #omittedComponents()}, and so on for every list. The component list carries systems before
 * conduits, so what a larger hull loses first is plumbing the display already draws from the blocks
 * themselves.
 *
 * <p><b>It is display-quantised.</b> Charges, integrity, heat and served power ride in
 * {@link #DISPLAY_STEP_PERMILLE} steps, health in {@link #HEALTH_STEP_PERMILLE} steps, pressure in
 * {@link #PRESSURE_STEP_PASCALS} steps and watts at three significant figures, so a shield recharging
 * a little every tick is not a packet every tick: change-only delivery compares these values.
 *
 * @param types the component type ids the rows name, in first-use order, at most
 *     {@link #MAXIMUM_TYPES}
 * @param components the hull's components, systems first, at most {@link #MAXIMUM_COMPONENTS}
 * @param omittedComponents components this projection did not carry: beyond
 *     {@link #MAXIMUM_COMPONENTS}, or of a type beyond {@link #MAXIMUM_TYPES}
 * @param shields the six shield faces in {@link ShieldRegion} order, or none when the hull has no
 *     shield bank
 * @param power the hull's power budget
 * @param reactors the hull's reactors, at most {@link #MAXIMUM_REACTORS}
 * @param omittedReactors reactors this projection did not carry: beyond {@link #MAXIMUM_REACTORS}, or
 *     with no component record to place them by
 * @param compartments the hull's compartments, largest first, at most {@link #MAXIMUM_COMPARTMENTS}
 * @param omittedCompartments compartments beyond {@link #MAXIMUM_COMPARTMENTS}
 * @param breaches cells open to vacuum, at most {@link #MAXIMUM_BREACHES}
 * @param omittedBreaches breach cells beyond {@link #MAXIMUM_BREACHES}
 * @param damage hit hull blocks still standing, the most damaged of those the projector examined,
 *     at most {@link #MAXIMUM_DAMAGE}
 * @param damagedBlocks how many hull blocks on the ship hold partial integrity, at least
 *     {@code damage.size()}
 * @param shieldColour the colour the crew has set the ship's field to, which the display draws its
 *     bubble in; {@link ShieldColour#DEFAULT} when the hull has no shield bank
 * @param destroyedBlocks how many blocks were destroyed outright and are still owed a rebuild — the
 *     hull the display can no longer draw, which partial integrity never counts (ADR-0068)
 * @param defense the hull's polarization, emitters, cloaking devices, breach fields and stealth field (ADR-0158),
 *     or empty when she carries none of that hardware
 */
public record ShipSystemsProjection(
        List<String> types,
        List<SystemsComponentRow> components,
        int omittedComponents,
        List<SystemsShieldFace> shields,
        SystemsPowerSummary power,
        List<SystemsReactorRow> reactors,
        int omittedReactors,
        List<SystemsCompartmentRow> compartments,
        int omittedCompartments,
        List<BlockCell> breaches,
        int omittedBreaches,
        List<SystemsHullDamage> damage,
        int damagedBlocks,
        ShieldColour shieldColour,
        int destroyedBlocks,
        Optional<SystemsHullDefense> defense,
        Optional<SystemsEnvironment> environment) {

    /**
     * A projection with no hull defense, as before ADR-0158.
     */
    public ShipSystemsProjection(
            List<String> types,
            List<SystemsComponentRow> components,
            int omittedComponents,
            List<SystemsShieldFace> shields,
            SystemsPowerSummary power,
            List<SystemsReactorRow> reactors,
            int omittedReactors,
            List<SystemsCompartmentRow> compartments,
            int omittedCompartments,
            List<BlockCell> breaches,
            int omittedBreaches,
            List<SystemsHullDamage> damage,
            int damagedBlocks,
            ShieldColour shieldColour,
            int destroyedBlocks) {
        this(types, components, omittedComponents, shields, power, reactors, omittedReactors, compartments,
                omittedCompartments, breaches, omittedBreaches, damage, damagedBlocks, shieldColour, destroyedBlocks,
                Optional.empty(), Optional.empty());
    }

    /** This projection with the hull's defenses and no environment (the form before ADR-0180). */
    public ShipSystemsProjection(List<String> types, List<SystemsComponentRow> components, int omittedComponents,
            List<SystemsShieldFace> shields, SystemsPowerSummary power, List<SystemsReactorRow> reactors,
            int omittedReactors, List<SystemsCompartmentRow> compartments, int omittedCompartments,
            List<BlockCell> breaches, int omittedBreaches, List<SystemsHullDamage> damage, int damagedBlocks,
            ShieldColour shieldColour, int destroyedBlocks, Optional<SystemsHullDefense> defense) {
        this(types, components, omittedComponents, shields, power, reactors, omittedReactors, compartments,
                omittedCompartments, breaches, omittedBreaches, damage, damagedBlocks, shieldColour, destroyedBlocks,
                defense, Optional.empty());
    }

    /**
     * This projection with the environment around the hull (ADR-0180).
     *
     * @param around the environment words, or empty
     * @return the projection
     */
    public ShipSystemsProjection withEnvironment(Optional<SystemsEnvironment> around) {
        return new ShipSystemsProjection(types, components, omittedComponents, shields, power, reactors,
                omittedReactors, compartments, omittedCompartments, breaches, omittedBreaches, damage, damagedBlocks,
                shieldColour, destroyedBlocks, defense, around);
    }

    /** As {@link #withEnvironment(Optional)}. */
    public ShipSystemsProjection withEnvironment(SystemsEnvironment around) {
        return withEnvironment(Optional.of(around));
    }

    /**
     * A projection with no destroyed-block count, as before ADR-0068.
     */
    public ShipSystemsProjection(
            List<String> types,
            List<SystemsComponentRow> components,
            int omittedComponents,
            List<SystemsShieldFace> shields,
            SystemsPowerSummary power,
            List<SystemsReactorRow> reactors,
            int omittedReactors,
            List<SystemsCompartmentRow> compartments,
            int omittedCompartments,
            List<BlockCell> breaches,
            int omittedBreaches,
            List<SystemsHullDamage> damage,
            int damagedBlocks,
            ShieldColour shieldColour) {
        this(types, components, omittedComponents, shields, power, reactors, omittedReactors, compartments,
                omittedCompartments, breaches, omittedBreaches, damage, damagedBlocks, shieldColour, 0);
    }

    /** The most distinct component types one projection names. */
    public static final int MAXIMUM_TYPES = 32;

    /** The longest type id one projection carries, in characters. */
    public static final int MAXIMUM_TYPE_LENGTH = 48;

    /** The most component rows one projection carries. */
    public static final int MAXIMUM_COMPONENTS = 192;

    /** The most reactor rows one projection carries. */
    public static final int MAXIMUM_REACTORS = 8;

    /** The most compartment rows one projection carries. */
    public static final int MAXIMUM_COMPARTMENTS = 32;

    /** The most breach cells one projection carries. */
    public static final int MAXIMUM_BREACHES = 64;

    /** The most damaged hull blocks one projection carries. */
    public static final int MAXIMUM_DAMAGE = 96;

    /** The largest omitted count or small count one list may report: an unsigned short's ceiling. */
    public static final int MAXIMUM_COUNT = 65_535;

    /** The most emitters one face reports serving it. */
    public static final int MAXIMUM_EMITTERS = 255;

    /** A whole, in permille. */
    public static final int FULL_PERMILLE = 1_000;

    /** Heat is reported up to twice the damage threshold; past that the number stops meaning anything. */
    public static final int MAXIMUM_HEAT_PERMILLE = 2_000;

    /** The step charges, integrity, heat and served power are quantised to, in permille. */
    public static final int DISPLAY_STEP_PERMILLE = 20;

    /** The step component health is quantised to, in permille. */
    public static final int HEALTH_STEP_PERMILLE = 10;

    /** The step oxygen is quantised to, in permille. */
    public static final int OXYGEN_STEP_PERMILLE = 10;

    /** The step pressure is quantised to, in pascals. */
    public static final int PRESSURE_STEP_PASCALS = 500;

    /** The highest pressure a compartment row reports, in pascals. */
    public static final int MAXIMUM_PRESSURE_PASCALS = 1_000_000;

    public ShipSystemsProjection {
        Objects.requireNonNull(types, "types");
        Objects.requireNonNull(components, "components");
        Objects.requireNonNull(shields, "shields");
        Objects.requireNonNull(power, "power");
        Objects.requireNonNull(reactors, "reactors");
        Objects.requireNonNull(compartments, "compartments");
        Objects.requireNonNull(breaches, "breaches");
        Objects.requireNonNull(damage, "damage");
        Objects.requireNonNull(shieldColour, "shieldColour");
        Objects.requireNonNull(defense, "defense");
        Objects.requireNonNull(environment, "environment");
        requireRange(destroyedBlocks, 0, MAXIMUM_COUNT, "destroyedBlocks");
        types = List.copyOf(types);
        components = List.copyOf(components);
        shields = List.copyOf(shields);
        reactors = List.copyOf(reactors);
        compartments = List.copyOf(compartments);
        breaches = List.copyOf(breaches);
        damage = List.copyOf(damage);
        requireRange(types.size(), 0, MAXIMUM_TYPES, "types");
        Set<String> distinct = new HashSet<>();
        for (String type : types) {
            if (!acceptsTypeId(type) || !distinct.add(type)) {
                throw new IllegalArgumentException(
                        "type ids must be distinct printable-ASCII namespace:path strings of at most "
                                + MAXIMUM_TYPE_LENGTH + " characters");
            }
        }
        requireRange(components.size(), 0, MAXIMUM_COMPONENTS, "component rows");
        for (SystemsComponentRow row : components) {
            if (row.type() >= types.size()) {
                throw new IllegalArgumentException("a component row names a type the table does not hold");
            }
        }
        requireRange(omittedComponents, 0, MAXIMUM_COUNT, "omittedComponents");
        if (!shields.isEmpty()) {
            if (shields.size() != ShieldRegion.values().length) {
                throw new IllegalArgumentException("a shield bank reports every face or none");
            }
            for (int index = 0; index < shields.size(); index++) {
                if (shields.get(index).region() != ShieldRegion.values()[index]) {
                    throw new IllegalArgumentException("shield faces must be in region order");
                }
            }
        }
        requireRange(reactors.size(), 0, MAXIMUM_REACTORS, "reactor rows");
        requireRange(omittedReactors, 0, MAXIMUM_COUNT, "omittedReactors");
        requireRange(compartments.size(), 0, MAXIMUM_COMPARTMENTS, "compartment rows");
        requireRange(omittedCompartments, 0, MAXIMUM_COUNT, "omittedCompartments");
        requireRange(breaches.size(), 0, MAXIMUM_BREACHES, "breach cells");
        requireRange(omittedBreaches, 0, MAXIMUM_COUNT, "omittedBreaches");
        requireRange(damage.size(), 0, MAXIMUM_DAMAGE, "damage rows");
        requireRange(damagedBlocks, damage.size(), Integer.MAX_VALUE, "damagedBlocks");
        if (omittedCompartments > 0 && compartments.size() < MAXIMUM_COMPARTMENTS
                || omittedBreaches > 0 && breaches.size() < MAXIMUM_BREACHES) {
            throw new IllegalArgumentException("a list only omits rows once it is full");
        }
    }

    /**
     * A projection of a hull whose field is the default colour.
     *
     * @param types the component type ids the rows name
     * @param components the hull's components
     * @param omittedComponents components this projection did not carry
     * @param shields the six shield faces, or none
     * @param power the hull's power budget
     * @param reactors the hull's reactors
     * @param omittedReactors reactors this projection did not carry
     * @param compartments the hull's compartments
     * @param omittedCompartments compartments beyond the ceiling
     * @param breaches cells open to vacuum
     * @param omittedBreaches breach cells beyond the ceiling
     * @param damage hit hull blocks still standing
     * @param damagedBlocks how many hull blocks hold partial integrity
     */
    public ShipSystemsProjection(
            List<String> types,
            List<SystemsComponentRow> components,
            int omittedComponents,
            List<SystemsShieldFace> shields,
            SystemsPowerSummary power,
            List<SystemsReactorRow> reactors,
            int omittedReactors,
            List<SystemsCompartmentRow> compartments,
            int omittedCompartments,
            List<BlockCell> breaches,
            int omittedBreaches,
            List<SystemsHullDamage> damage,
            int damagedBlocks) {
        this(types, components, omittedComponents, shields, power, reactors, omittedReactors, compartments,
                omittedCompartments, breaches, omittedBreaches, damage, damagedBlocks, ShieldColour.DEFAULT);
    }

    /**
     * The projection of a hull with nothing on it to show.
     *
     * @return empty lists, no shield bank and no power topology
     */
    public static ShipSystemsProjection empty() {
        return new ShipSystemsProjection(
                List.of(), List.of(), 0, List.of(), SystemsPowerSummary.unavailable(),
                List.of(), 0, List.of(), 0, List.of(), 0, List.of(), 0);
    }

    /**
     * The type id one component row names.
     *
     * @param row a row of this projection
     * @return its type id
     */
    public String typeOf(SystemsComponentRow row) {
        return types.get(Objects.requireNonNull(row, "row").type());
    }

    /**
     * Whether a component type id can ride in a projection: a {@code namespace:path} of printable,
     * non-space ASCII no longer than {@link #MAXIMUM_TYPE_LENGTH}. The wire carries type ids as
     * ASCII, so an add-on's type outside that set is left out of a projection — and counted as
     * omitted — rather than encoded into something the client would refuse or read back wrong.
     *
     * @param type a type id
     * @return true when it can be carried
     */
    public static boolean acceptsTypeId(String type) {
        if (type == null || type.length() < 3 || type.length() > MAXIMUM_TYPE_LENGTH) {
            return false;
        }
        int colon = type.indexOf(':');
        if (colon <= 0 || colon == type.length() - 1 || type.indexOf(':', colon + 1) >= 0) {
            return false;
        }
        for (int index = 0; index < type.length(); index++) {
            char character = type.charAt(index);
            if (character < 0x21 || character > 0x7E) {
                return false;
            }
        }
        return true;
    }

    static void requireRange(long value, long minimum, long maximum, String name) {
        if (value < minimum || value > maximum) {
            throw new IllegalArgumentException(
                    name + " must be " + minimum + ".." + maximum + ", got " + value);
        }
    }

    static void requirePermille(int value, String name) {
        requireRange(value, 0, FULL_PERMILLE, name);
    }
}
