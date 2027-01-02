package dev.voidcraft.application.devcommand;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;

/**
 * The narrow surface {@code voidcraft-adapter-fabric}'s developer command tree is allowed to call.
 *
 * <p>ADR-0002 Decision D1 lets {@code voidcraft-adapter-fabric} depend on
 * {@code voidcraft-application} and nothing that can name a domain mutator directly — the same
 * boundary {@link dev.voidcraft.application.station.StationGateway} already draws for the station
 * protocol. This interface is that boundary made concrete for the dev command suite: every
 * parameter and return type is a plain model value or primitive, never a domain type, a diagnostics
 * inspection record, or a Minecraft type. The composition root ({@code voidcraft-bootstrap})
 * supplies the live implementation; {@code voidcraft-adapter-fabric} only ever sees this interface.
 *
 * <p>Every method here calls a real authoritative command or read API — {@code ComponentCommands},
 * {@code PowerCommands}, {@code ReactorCommands}, {@code ShieldCommands}, {@code StationRegistry},
 * and the {@code voidcraft-diagnostics} inspectors — with {@code SERVER} origin where an origin is
 * required. Nothing here bypasses a system or edits state directly.
 */
public interface DevCommandGateway {

    /**
     * Resolves a ship token: either the literal {@code "here"} (the ship managing the chunk at
     * {@code point}) or a decimal ship id.
     *
     * @param token {@code "here"} or a positive ship id as text
     * @param dimension the dimension {@code point} was measured in, used only for {@code "here"}
     * @param point the invoking player's position, used only for {@code "here"}
     * @return the live handle
     * @throws DevCommandGatewayException when the token is invalid or the ship is not usable
     */
    ShipHandle resolveShip(String token, DimensionKey dimension, WorldPoint point);

    /**
     * Every currently active ship, formatted as one line.
     *
     * @return the summary line
     */
    String shipList();

    /**
     * Creates a real Valkyrien Skies ship near a position, so a fresh world has something to test on.
     *
     * <p>This is the one dev command that reaches the engine rather than a Voidcraft system, and it
     * does so through the only workflow Valkyrien Skies 2.4.11 supports: it builds a deterministic
     * stone plate and drives {@code valkyrienskies:ship_assembler} over it. The resulting ship is
     * <b>not</b> registered with anything here — it is picked up by the adapter's ordinary
     * loaded-ship reconciliation on a later tick, so {@link #shipList()} will not show it in the same
     * tick this call returns.
     *
     * @param dimension the dimension {@code origin} was measured in
     * @param origin the invoking player's position; the plate is built a fixed standoff away
     * @param yawDegrees the invoking player's yaw in Minecraft's convention (0 south, increasing
     *     clockwise), which selects which cardinal direction the plate is built in
     * @return a summary naming the engine ship id and where the plate was built
     * @throws DevCommandGatewayException when the site is unusable, the assembler item is absent, or
     *     the engine created no ship
     */
    String spawnShipFixture(DimensionKey dimension, WorldPoint origin, float yawDegrees);

    /**
     * The same spawn, sited by explicit block coordinates instead of by a player's position.
     *
     * <p>Exists so a headless server can create a test ship: the player-relative form has no site to
     * work from on the console, and a dedicated server smoke has no client to stand somewhere.
     *
     * @param dimension the dimension to build in
     * @param centreX the plate's centre block x
     * @param centreY the plate's layer; the plate rests on whatever is at {@code centreY - 1}
     * @param centreZ the plate's centre block z
     * @return a summary naming the engine ship id and where the plate was built
     * @throws DevCommandGatewayException when the site is unusable, the assembler item is absent, or
     *     the engine created no ship
     */
    String spawnShipFixtureAt(DimensionKey dimension, int centreX, int centreY, int centreZ);

    /**
     * Installs the deterministic component and station test rig on a ship.
     *
     * @param ship the target ship
     * @return a summary of what was installed
     * @throws DevCommandGatewayException when a fixture is already installed
     */
    String fixtureInstall(ShipKey ship);

    /**
     * Removes the previously installed test rig from a ship.
     *
     * @param ship the target ship
     * @return a summary of what was removed
     * @throws DevCommandGatewayException when no fixture is installed
     */
    String fixtureRemove(ShipKey ship);

    /**
     * Removes any existing rig, then installs a fresh one.
     *
     * @param ship the target ship
     * @return a summary of the fresh install
     */
    String fixtureReset(ShipKey ship);

    /**
     * Builds Issue #31's canonical multi-deck cascade hull, as real blocks, on a fresh test plate.
     *
     * <p>Issue #107's rig worth firing at. The blocks are committed through the Ship API's block
     * commit and every component on the hull is then authored by production discovery; nothing is
     * registered directly. Refused unless the ship is exactly the plate {@code ship spawnfixture}
     * assembles.
     *
     * @param ship the fresh plate
     * @return where the hull's origin and named cells landed, and the world aim point
     */
    String fixtureCascade(ShipHandle ship);

    /**
     * One subsystem's bounded diagnostic view of a ship, as chat-sized lines.
     *
     * @param kind one of {@code ship}, {@code component}, {@code power}, {@code reactor},
     *     {@code shield}, {@code propulsion}, {@code helm}, {@code station}, {@code airlock},
     *     {@code combat} (ADR-0087)
     * @param ship the ship to inspect
     * @return the formatted lines, never empty
     * @throws DevCommandGatewayException when {@code kind} is not recognised
     */
    List<String> inspect(String kind, ShipHandle ship);

    /** Runs the read-only shipyard lint against published ship state. */
    ShipLintReport lint(ShipHandle ship, Optional<String> fixtureClass);

    /**
     * Every live component of one type on a ship, one line each, in the format {@code inspect
     * component} prints.
     *
     * <p>{@code inspect component} lists a ship's first 64 components in registration order, so on
     * a hull the size of Issue #31's cascade rig anything placed afterwards — a weapons pod, a
     * console — never appears. Filtering by type reaches it. The answer is still bounded, to a
     * fixed number of lines, and says when it was cut. A type the ship has none of is answered with
     * the types it does have, so a mistyped id is not mistaken for an empty ship.
     *
     * @param ship the ship to inspect
     * @param typeId a component type id, such as {@code voidcraft:weapon/spinal_mount}
     * @return a header line and one line per matching component
     */
    List<String> inspectComponentsOfType(ShipHandle ship, String typeId);

    /**
     * Opens or closes a breaker, {@code SERVER}-origin.
     *
     * @param ship the ship
     * @param actor the invoking operator, for the causal record
     * @param breaker the breaker component
     * @param closed the commanded position
     * @return the outcome, including the fault code on refusal
     */
    String setBreaker(ShipHandle ship, ActorKey actor, ComponentKey breaker, boolean closed);

    /**
     * Changes a consumer's load-shedding priority, {@code SERVER}-origin.
     *
     * @param ship the ship
     * @param actor the invoking operator
     * @param consumer the consumer component
     * @param priority the new priority band
     * @return the outcome
     */
    String setPriority(
            ShipHandle ship, ActorKey actor, ComponentKey consumer, PowerPriority priority);

    /**
     * Commands a reactor mode transition, {@code SERVER}-origin.
     *
     * @param action one of {@code scram}, {@code shutdown}, {@code restart}, {@code flushcoolant}
     * @param ship the ship
     * @param actor the invoking operator
     * @param reactor the reactor component
     * @return the outcome
     * @throws DevCommandGatewayException when {@code action} is not recognised
     */
    String reactorAction(String action, ShipHandle ship, ActorKey actor, ComponentKey reactor);

    /**
     * Commands a reactor output target, {@code SERVER}-origin.
     *
     * @param ship the ship
     * @param actor the invoking operator
     * @param reactor the reactor component
     * @param watts the commanded output
     * @return the outcome
     */
    String reactorSetTarget(
            ShipHandle ship, ActorKey actor, ComponentKey reactor, int watts);

    /**
     * Injects cooling-path damage: the {@code SERVER}-only fault-injection surface
     * {@code ReactorCommands} already documents for exactly this purpose.
     *
     * @param ship the ship
     * @param reactor the reactor component
     * @param permille 0 (intact) through 1000 (severed)
     * @return the outcome
     */
    String reactorInjectCoolingDamage(ShipHandle ship, ComponentKey reactor, int permille);

    /**
     * Queues a server-authored internal damage stimulus at one world-space point.
     *
     * <p>The request is a secondary blast so it bypasses the real shield field around the fixture,
     * but it still enters the normal P7/P8 damage pipeline. It does not accept a component key or
     * a health value: discovery and the committed damage plan remain the sole authorities for
     * which physical components change.
     *
     * @param ship the ship
     * @param impact the world-space centre of the damaged cell
     * @param energy the bounded damage energy
     * @return the queued-request outcome
     */
    String damageHit(ShipHandle ship, WorldPoint impact, int energy);

    /**
     * Overrides an actuator's committed power availability, {@code SERVER}-origin — the surface
     * {@code PropulsionCommands#setPowerFraction} documents as "the server-side override a test or
     * admin uses to starve or restore an actuator".
     *
     * @param ship the ship
     * @param actuator the actuator component
     * @param fraction the commanded availability, in [0, 1]
     * @return the outcome
     */
    String propulsionSetPowerFraction(ShipKey ship, ComponentKey actuator, double fraction);

    /**
     * Takes the Helm stick with a server-origin grant and holds one full-deflection maneuver.
     *
     * <p>The developer counterpart of a console key, for a server with no client attached. It
     * bypasses the station lease a console would hold and nothing else: token, sequence, and rate
     * checks, the flight controller, the allocator, and P10 are all the production ones.
     *
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param maneuver forward, back, up, down, port, starboard, yawleft, yawright, pitchup, pitchdown,
     *     rollleft, rollright, stop, estop, or idle
     * @return what happened
     */
    String helmManeuver(ShipHandle ship, ActorKey actor, String maneuver);

    /**
     * Sets the Helm throttle lever with the same server-origin grant as {@link #helmManeuver}
     * (Issue #283).
     *
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param percent the lever's position, 0 to 100
     * @return what happened
     */
    String helmThrottle(ShipHandle ship, ActorKey actor, int percent);

    /**
     * Sets how hover flies Up and Down, full power or the FINE 10 m/s hover (ADR-0064 Amendment 1), with the same
     * server-origin grant as {@link #helmManeuver}.
     *
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param mode {@code full} or {@code fine}
     * @return what happened
     */
    String helmVertical(ShipHandle ship, ActorKey actor, String mode);

    /**
     * Moves the Helm's power distribution (Issue #283, ADR-0098) with the same server-origin grant as
     * {@link #helmManeuver}: one family set to this many pips and the other two rebalanced, or all three
     * back to four.
     *
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param family {@code engines}, {@code shields}, {@code weapons} or {@code balance}
     * @param pips the family's pips, 2 to 8; ignored for {@code balance}
     * @return what happened, with the distribution now in force
     */
    String helmPower(ShipHandle ship, ActorKey actor, String family, int pips);

    /**
     * Engages or releases the autopilot with the same server-origin grant as {@link #helmManeuver}
     * (Issue #283). {@code approach} and {@code follow} use the navigation target a seat at the
     * ship's Helm console has selected.
     *
     * @param ship the incarnation
     * @param actor the invoking operator
     * @param mode off, hold, goto, approach or follow
     * @param waypoint the world waypoint, for goto only
     * @return what happened
     */
    String helmAutopilot(ShipHandle ship, ActorKey actor, String mode, Optional<WorldPoint> waypoint);

    /**
     * Fires one installed launcher or weapon mount through the station command pipeline.
     *
     * <p>Issue #107. Seats the actor at a station on the firing ship whose role may issue weapon
     * commands, with a server-origin seat that waives only the proximity check a headless server
     * cannot answer, takes that station's control lease, and submits the same envelope a Tactical
     * console submits. The command bus applies it on the next tick through the shipped handler, and
     * the mount's own power, heat, ammunition, cooldown, arc, and state still decide whether it
     * fires; the outcome is logged when the drain decides it.
     *
     * @param ship the firing ship
     * @param actor the invoking operator
     * @param mount the launcher or weapon mount
     * @param target the ship a guided round is launched at, if any
     * @return the submission-stage outcome
     */
    String fire(ShipHandle ship, ActorKey actor, ComponentKey mount, Optional<ShipHandle> target);

    /**
     * {@code barrage <ship> <mount> [<target>]}: a Capital flak cannon's Barrage (Issue #716), through
     * exactly the seat, lease and pipeline {@link #fire} uses, as the console's CAPITAL BARRAGE key sends
     * it. With a target ship it is aimed at that ship's centre.
     *
     * @param ship the firing ship
     * @param actor the invoking operator
     * @param mount the flak cannon
     * @param target the ship to aim at, if any
     * @return the submission-stage outcome
     */
    String barrage(ShipHandle ship, ActorKey actor, ComponentKey mount, Optional<ShipHandle> target);

    /**
     * {@code aim <ship> <mount> <target>}: where a flak cannon would aim at a ship, read only (Issue #716).
     *
     * @param ship the ship the cannon is on
     * @param mount the flak cannon
     * @param target the ship to aim at
     * @return the range, the angle off the cannon's facing, and whether the arc holds it
     */
    String aim(ShipHandle ship, ComponentKey mount, ShipHandle target);

    /**
     * Commands one pressure or blast door through the Damage Control station pipeline.
     *
     * <p>The same server-origin seat {@link #fire} uses, at a station whose role may issue Damage
     * Control commands; the shipped door handler and the door's own motor, power, and interlock
     * decide the outcome on the next tick.
     *
     * @param ship the ship the door is on
     * @param actor the invoking operator
     * @param door the door component
     * @param command {@code open}, {@code close}, or {@code automatic}
     * @return the submission-stage outcome
     */
    String door(ShipHandle ship, ActorKey actor, ComponentKey door, String command);

    /**
     * Commands one tractor emitter's mode through the Tactical station pipeline (ADR-0072).
     *
     * <p>The same server-origin seat {@link #fire} uses, at the lowest-numbered station whose role
     * may issue WEAPONS commands; the shipped {@code TractorModeHandler} and the tractor system decide
     * the rest. A designated engage spends that seat's own designation, which a developer seat opened
     * for one command does not have, so from the console it is refused {@code NO_DESIGNATION}; a
     * boresight engage grabs the first foreign hull down the emitter's axis. Whether the engage
     * latched is decided in P7 and shown by {@code inspect tractor}.
     *
     * @param ship the ship the emitter is on
     * @param actor the invoking operator
     * @param emitter the emitter component
     * @param mode {@code hold}, {@code pull}, {@code push}, {@code release}, {@code tow} or {@code dock}
     *     (ADR-0081)
     * @param aim {@code boresight} or {@code designated}
     * @return the submission-stage outcome
     */
    String tractorMode(ShipHandle ship, ActorKey actor, ComponentKey emitter, String mode, String aim);

    /**
     * {@code engage <ship> on|off [hostile|all]} (ADR-0087): orders the ship's ENGAGE ALL automation on
     * or off, as its Tactical console's key does, from no seat. On the next tick the automation seats
     * itself at the ship's Helm and Tactical consoles in the invoking actor's name, takes both leases —
     * refusing, by name, when a crew member holds either — and fights every contact its sensors hold that
     * the rules allow, one after another, through the station pipeline. {@code inspect combat} reads it.
     *
     * @param ship the ship
     * @param actor the invoking operator, in whose name its seats act
     * @param mode {@code on} or {@code off}
     * @param rules {@code hostile}, the console key's rules, or {@code all}, weapons free
     * @return what was ordered
     */
    String engage(ShipHandle ship, ActorKey actor, String mode, String rules);

    /**
     * Drives one ship's crew in the shared crew framework (ADR-0112): {@code enlist <roles> [tool]},
     * {@code dismiss|suspend|disconnect|resume <actor>}, {@code order throttle <0-100>} or {@code cancel <task>}.
     * Each verb is one of the framework's own operations; what the crew then does is the scheduler's decision,
     * carried out through the station pipeline or the repair gate. {@code inspect crew} reads it.
     *
     * @param ship the ship
     * @param request the verb and its arguments
     * @return what was done
     */
    String crew(ShipHandle ship, String request);

    /**
     * Sets one tractor emitter's tow length through the Tactical station pipeline (ADR-0081 D2): the tether a
     * TOW beam holds its target at. The server clamps it into the emitter class's standoff and range.
     *
     * @param ship the ship the emitter is on
     * @param actor the invoking operator
     * @param emitter the emitter component
     * @param metres the length asked for
     * @return the submission-stage outcome
     */
    String tractorLength(ShipHandle ship, ActorKey actor, ComponentKey emitter, double metres);

    /**
     * Commands one tractor emitter's strength through the Tactical station pipeline (ADR-0072).
     *
     * @param ship the ship the emitter is on
     * @param actor the invoking operator
     * @param emitter the emitter component
     * @param permille 100..1000
     * @return the submission-stage outcome
     */
    String tractorStrength(ShipHandle ship, ActorKey actor, ComponentKey emitter, int permille);

    /**
     * Cycles one airlock toward a side, with a server-origin grant.
     *
     * <p>It does <b>not</b> go through the station
     * pipeline at all: it skips authentication, the submission budget, the replay watermark,
     * payload shape, the lifecycle fence, the Damage Control domain, the control lease, the station
     * context, the exterior-access entitlement <em>and the ADR-0018 audit</em>. Everything below it
     * is the production path — the interlock, the pump's watts, the conserved transfer, the
     * revision-fenced commit — but nothing above it is. That is what a permission-level-4 command
     * behind {@code -Dvoidcraft.devCommands=true} is for, and it is why the entitlement's own
     * evidence is the station-path tests rather than this.
     *
     * @param ship the ship
     * @param controller the airlock controller component
     * @param side {@code interior} or {@code exterior}
     * @return the outcome, including the fault code on refusal
     */
    String airlockCycle(ShipHandle ship, ComponentKey controller, String side);

    /**
     * Hand-cranks one door past its pressure interlock, with a server-origin grant.
     *
     * @param ship the ship
     * @param door the door component
     * @return the outcome, including the fault code on refusal
     */
    String airlockOverride(ShipHandle ship, ComponentKey door);

    /**
     * Resolves and commits a synthetic shield impact at a world point, {@code SERVER}-origin:
     * classifies the region and ship-local point, then resolves the Issue #22 energy outcome
     * against that region's real charge so the committed impact drives the client renderer.
     *
     * @param ship the ship
     * @param impact the world-space impact point
     * @param incomingEnergy the stimulus energy, empty for the suite's default
     * @param attackerFrequencyDeciGhz the attacker frequency in tenths of a GHz, empty for a
     *     deliberately poor match against the ship's own commanded targets
     * @return the outcome
     */
    String shieldHit(
            ShipHandle ship,
            WorldPoint impact,
            OptionalInt incomingEnergy,
            OptionalInt attackerFrequencyDeciGhz);

    /**
     * Starts {@code shield show}: each step's hit drawn on a ship's shield, by sending the very packets a real hit
     * sends to the players it would reach, and changing nothing on the server (see {@link ShieldShow}). A second
     * show on the same ship replaces the first.
     *
     * @param ship the ship, or empty for the one whose hull is nearest the caller
     * @param steps what to show, in order
     * @param energy how hard every hit is, 0 to 1, or empty for each weapon's default
     * @param caller who asked: the side she faces and where she is told what is shown
     * @return what was started
     */
    default String shieldShow(
            Optional<ShipHandle> ship, List<ShieldShow.Step> steps, java.util.OptionalDouble energy,
            ShieldShow.Caller caller) {
        throw new DevCommandGatewayException("shield show is not composed");
    }

    /**
     * Ends {@code shield show} on one ship, or on every ship, sending the return still owed for a fall it showed.
     *
     * @param ship the ship, or empty for every show running
     * @return what was stopped
     */
    default String shieldShowStop(Optional<ShipHandle> ship) {
        throw new DevCommandGatewayException("shield show is not composed");
    }

    /**
     * Runs the scripted end-to-end smoke sequence against a ship, installing a fixture first if
     * one is not already present.
     *
     * @param ship the ship
     * @param actor the invoking operator
     * @return every check performed and whether they all passed
     */
    SmokeReport smokeRun(ShipHandle ship, ActorKey actor);

    /**
     * The developer simulation timescale in force (ADR-0059).
     *
     * @return one line naming the scale, and a second saying what it slows when it is not 1.0
     */
    List<String> timescale();

    /**
     * Changes the developer simulation timescale from the next server tick on.
     *
     * @param scale what the developer typed: a decimal from {@code 0.1} to {@code 1.0}
     * @return the new scale, the one it replaced, and what it slows
     * @throws DevCommandGatewayException when the value is not a number, is out of range, or has
     *         more than three decimal places
     */
    List<String> setTimescale(String scale);

    /**
     * Returns the developer simulation timescale to 1.0.
     *
     * @return the new scale and the one it replaced
     */
    List<String> resetTimescale();

    /**
     * Every developer scenario this server offers, one line each.
     *
     * @return the lines
     */
    List<String> scenarioList();

    /**
     * The names {@link #scenarioStart} accepts, for tab completion.
     *
     * @return the names
     */
    List<String> scenarioNames();

    /**
     * The tractor films' lines to type, answered to {@code scenario tractor} with no film named.
     *
     * @return the lines
     */
    List<String> scenarioTractorFilms();

    /**
     * Starts a developer scenario: it surveys an empty arena nearby, builds and crews its ships,
     * and fights its engagement through the production systems, announcing each beat.
     *
     * @param id the scenario's name, such as {@code dogfight}
     * @param dimension the dimension to stage it in
     * @param origin where the asker stands, or the position the console named
     * @param yawDegrees which way the asker faces; the arena is tried there first
     * @param player the player who asked, who becomes the observer; empty from the console
     * @param size the number typed after the name, such as how many enemy ships; empty for the
     *     scenario's default, and refused by a scenario that takes none
     * @return the lines to show
     * @throws DevCommandGatewayException when the name is unknown, the number is out of range, or
     *     another scenario is running
     */
    default List<String> scenarioStart(String id, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player, java.util.OptionalInt size) {
        return scenarioStart(id, dimension, origin, yawDegrees, player, size, Optional.empty());
    }

    /**
     * Starts a developer scenario with the ship the player will command (ADR-0074).
     *
     * @param id the scenario's name
     * @param dimension the dimension to stage it in
     * @param origin where the asker stands, or the position the console named
     * @param yawDegrees which way the asker faces
     * @param player the player who asked; empty from the console
     * @param size the number typed after the name, if any
     * @param ship the ship to command, one of {@link #scenarioShips}; empty for the scenario's default
     * @return the lines to show
     * @throws DevCommandGatewayException when the scenario or the ship is unknown, the number is out of
     *     range, or another scenario is running
     */
    List<String> scenarioStart(String id, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player, java.util.OptionalInt size, Optional<String> ship);

    /**
     * The ships a scenario offers the player to command, the default first. A player who starts one
     * of these scenarios without naming a ship is shown a picker (ADR-0074).
     *
     * @param id the scenario's name
     * @return the choices; empty when the scenario has none, or there is no such scenario
     */
    default List<ScenarioShipOption> scenarioShips(String id) {
        return List.of();
    }

    /**
     * Starts a developer scenario with the ship cast in each of its roles (ADR-0138).
     *
     * @param id the scenario's name
     * @param dimension the dimension to stage it in
     * @param origin where the asker stands, or the position the console named
     * @param yawDegrees which way the asker faces
     * @param player the player who asked; empty from the console
     * @param size the number typed after the name, if any
     * @param ship the ship to command, one of {@link #scenarioShips}; empty for the scenario's default
     * @param cast the ship named for each role, by role id, from {@link #scenarioRoles}; a role left out gets its
     *     default
     * @return the lines to show
     * @throws DevCommandGatewayException when the scenario, a role or a ship is unknown, the number is out of
     *     range, or another scenario is running
     */
    default List<String> scenarioStart(String id, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player, java.util.OptionalInt size, Optional<String> ship,
            java.util.Map<String, String> cast) {
        if (!cast.isEmpty()) {
            throw new DevCommandGatewayException(id + " has no cast to choose");
        }
        return scenarioStart(id, dimension, origin, yawDegrees, player, size, ship);
    }

    /**
     * The parts a scenario casts a ship in, each with its choices, the default first. A player who starts one of
     * these scenarios without naming a cast is shown the cast picker (ADR-0138).
     *
     * @param id the scenario's name
     * @return the roles; empty when the scenario casts none, or there is no such scenario
     */
    default List<ScenarioRoleOption> scenarioRoles(String id) {
        return List.of();
    }

    /**
     * Why a start of this scenario would be refused now, asked before a picker opens so a player is not shown one
     * for a start that cannot happen. A finished scenario still holding the battlefield is no refusal: the start
     * clears it.
     *
     * @param id the scenario's name
     * @return the refusal, or empty when a start may go ahead
     */
    default Optional<String> scenarioStartRefusal(String id) {
        return Optional.empty();
    }

    /**
     * Stops the running scenario and gives back everything it took from the world.
     *
     * @return the lines to show
     */
    List<String> scenarioStop();

    /**
     * The running scenario's phase, ships, crew, pending condition, outcome and cost.
     *
     * @return the lines to show
     */
    List<String> scenarioStatus();

    /**
     * Says start to a staged scenario ({@code /voidcraftdev scenario fleet start}): {@code STAGED ->
     * ACTIVE}.
     *
     * @param id the scenario the player named
     * @return the lines to show
     * @throws DevCommandGatewayException when nothing under that name is staged, it is still being
     *     built, or it was started already
     */
    List<String> scenarioStartStaged(String id);

    /**
     * The status of the scenario the player named.
     *
     * @param id the scenario the player named
     * @return the lines to show
     * @throws DevCommandGatewayException when another scenario holds the battlefield
     */
    List<String> scenarioStatus(String id);

    /**
     * Stops the scenario the player named.
     *
     * @param id the scenario the player named
     * @return the lines to show
     * @throws DevCommandGatewayException when another scenario holds the battlefield
     */
    List<String> scenarioStop(String id);

    /** Developer-only access to one of the six comparison ships; never mounts or claims a station. */
    default List<String> scenarioBoard(String id, UUID player, int number) {
        throw new DevCommandGatewayException("scenario boarding is unavailable");
    }

    /**
     * Every registered hangar bay (ADR-0076): its number, carrier, state, door and craft.
     *
     * @return the lines to show
     */
    default List<String> hangarStatus() {
        return List.of("no hangar bays are available on this server");
    }

    /**
     * One hangar action at a bay, with the command's own permission standing in for a console's
     * reach: {@code launch}, {@code board} (launch, then move the player who typed it aboard),
     * {@code recover} or {@code pod}. Every other check a console makes is made.
     *
     * @param bay the bay's number, as {@link #hangarStatus} lists it
     * @param action the action
     * @param player the player who typed it; empty from the console
     * @return what was started
     * @throws DevCommandGatewayException when the bay, the action or a precondition refuses
     */
    default List<String> hangarAct(int bay, String action, Optional<UUID> player) {
        throw new DevCommandGatewayException("no hangar bays are available on this server");
    }

    /**
     * The ships {@link #shipSpawn} builds, for tab completion.
     *
     * @return their names, such as {@code endeavour}
     */
    default List<String> shipSpawnKinds() {
        return List.of();
    }

    /**
     * Builds a ship beside a point, on clear ground nobody built on, without starting, stopping or
     * touching a running scenario or any ship it holds: {@code /voidcraftdev ship spawn endeavour}.
     *
     * @param kind one of {@link #shipSpawnKinds()}
     * @param dimension where
     * @param origin where the asker stands, or the point named from the console
     * @param yawDegrees which way the asker faces; the first site tried lies that way
     * @param player who asked, told how the build goes; empty from the console
     * @return what was started
     * @throws DevCommandGatewayException when the kind is unknown, one is still being built, or the
     *     server holds as many spawned ships as it allows
     */
    default List<String> shipSpawn(String kind, DimensionKey dimension, WorldPoint origin, float yawDegrees,
            Optional<UUID> player) {
        throw new DevCommandGatewayException("ships cannot be spawned on this server");
    }

    /**
     * Remembers the ship an operator will copy next ({@code /voidcraftdev ship select}). The selection is the
     * operator's own, kept until the server stops; selecting again replaces it.
     *
     * @param actor who selected
     * @param ship the ship, already resolved
     * @return what was selected, with its size
     * @throws DevCommandGatewayException when ships cannot be copied on this server
     */
    default String shipSelect(ActorKey actor, ShipHandle ship) {
        throw new DevCommandGatewayException("ships cannot be copied on this server");
    }

    /**
     * What an operator has selected, if anything.
     *
     * @param actor who asks
     * @return the lines to show
     */
    default List<String> shipSelection(ActorKey actor) {
        return List.of("ships cannot be copied on this server");
    }

    /**
     * Builds a second ship from the blocks a ship holds now, beside her ({@code /voidcraftdev ship copy}): every block
     * with its type, facing and built state, none of her runtime state, her components discovered afresh. An ordinary
     * spawn, so {@link #shipSpawned()} lists it and {@link #shipDespawn} takes it away. The source is only read.
     *
     * @param actor who asks, whose selection is copied when {@code ship} is empty
     * @param ship the ship to copy, or empty for the actor's selection
     * @param yawDegrees which way the asker faces
     * @param player who asked, told how the build goes; empty from the console
     * @return what was started
     * @throws DevCommandGatewayException when nothing is selected, the ship cannot be read, a spawn is still being
     *     built, or the server holds as many spawned ships as it allows
     */
    default List<String> shipCopy(ActorKey actor, Optional<ShipHandle> ship, float yawDegrees, Optional<UUID> player) {
        throw new DevCommandGatewayException("ships cannot be copied on this server");
    }

    /**
     * The ships {@link #shipSpawn} made, built or building, one line each with its number.
     *
     * @return the lines to show
     */
    default List<String> shipSpawned() {
        return List.of("ships cannot be spawned on this server");
    }

    /**
     * Takes away one spawned ship, or every one, with its pad and everything its build held. Only
     * ships {@link #shipSpawn} made can be taken away this way.
     *
     * @param which a number {@link #shipSpawned()} lists, or {@code all}
     * @return what was taken away
     * @throws DevCommandGatewayException when there is no such spawned ship
     */
    default List<String> shipDespawn(String which) {
        throw new DevCommandGatewayException("ships cannot be spawned on this server");
    }

    /**
     * Returns one ship's authoritative combat status (ADR-0121) to a fresh, operational record: nothing
     * fielded, nothing lost, her structure counted again from what she holds now. It is the way back
     * from a status that should not stand, after a hand edit or a fixture rebuilt the hull; it changes no
     * block, component or power state. {@code inspect status} reads the record before and after.
     *
     * @param ship the ship
     * @return what was done
     * @throws DevCommandGatewayException when the combat status is not composed on this server
     */
    default String combatStatusReset(ShipHandle ship) {
        throw new DevCommandGatewayException("the combat status is not composed on this server");
    }

    /**
     * {@code automation <ship> <verb> [arguments]} (ADR-0147): reads or changes one ship's automation as her
     * Automation Console would, with a server-origin grant in place of a seat at the console. Verbs: {@code list},
     * {@code add <template>}, {@code enable|disable|run|delete <rule>}, {@code switch <return_fire|course_keeper|
     * custom_rules> <on|off>}. What the rules then do is decided by the station pipeline, as from the console.
     *
     * @param ship the ship
     * @param actor who asked
     * @param verb what to do
     * @param arguments the rest of the command, space-separated
     * @return what was done
     * @throws DevCommandGatewayException when the automation is not composed or the command is malformed
     */
    default String automation(ShipHandle ship, ActorKey actor, String verb, String arguments) {
        throw new DevCommandGatewayException("ship automation is not composed on this server");
    }

    /**
     * ADR-0148: one ship's hull fields, set as her Defense Console sets them ({@code polarize on|off},
     * {@code power <1-4>}, {@code stealth off|camouflage|cloak}, {@code fields clear},
     * {@code strike <section> <energy> [n]}).
     *
     * @param ship the ship
     * @param actor who asked
     * @param verb what to do
     * @param arguments the rest of the command, space-separated
     * @return what was done
     * @throws DevCommandGatewayException when hull fields are not composed or the command is malformed
     */
    default String defense(ShipHandle ship, ActorKey actor, String verb, String arguments) {
        throw new DevCommandGatewayException("hull fields are not composed on this server");
    }

    /**
     * {@code surface <ship> <demand [x y z]|query x y z>} (Issue #661, ADR-0164): holds a hull in the hull surface
     * index, reading the sections round a 16-cube box first when a cell is given, or answers one 16-cube query's
     * counts. {@code inspect surface <ship>} shows coverage, staleness, memory and cost.
     *
     * @param ship the ship
     * @param verb {@code demand} or {@code query}
     * @param arguments a ship-local cell, or nothing for a plain demand
     * @return what was done or answered
     * @throws DevCommandGatewayException when the index is not composed or the command is malformed
     */
    default String surface(ShipHandle ship, String verb, String arguments) {
        throw new DevCommandGatewayException("the hull surface index is not composed on this server");
    }

    /**
     * {@code transporter <ship> <verb> [arguments]} (ADR-0152, ADR-0157): {@code refit <endeavour|strake|bastion> <ox>
     * <oy> <oz>} fits a ship built before the transporter fit-out with it, where her blueprint's origin is at the
     * ship-local cell given, refusing whole when any target cell holds something the refit may not replace.
     *
     * @param ship the ship
     * @param actor who asked
     * @param verb what to do
     * @param arguments the rest of the command, space-separated
     * @return what was done
     * @throws DevCommandGatewayException when the command is malformed or refused
     */
    default String transporter(ShipHandle ship, ActorKey actor, String verb, String arguments) {
        throw new DevCommandGatewayException("transporters are not composed on this server");
    }
    /**
     * Sends a ship, and every player standing aboard her, to {@code voidcraft:space} ({@code /voidcraftdev ship space},
     * Issue #745): she keeps her rotation, comes to rest, and each player is put back where they stood on her deck once
     * she arrives. A developer fixture with no crash recovery.
     *
     * @param ship the ship
     * @param anchor her world anchor in space, or empty for the default arrival in front of the Cradle
     * @return what was started
     * @throws DevCommandGatewayException when she may not be sent, with the reason
     */
    default List<String> shipSpace(ShipHandle ship, Optional<WorldPoint> anchor) {
        throw new DevCommandGatewayException("ship relocation is not composed on this server");
    }

    /**
     * Brings a ship, and every player standing aboard her, to the Overworld ({@code /voidcraftdev ship overworld},
     * Issue #745), by the same move as {@link #shipSpace}.
     *
     * @param ship the ship
     * @param anchor her world anchor in the Overworld, or empty for where {@link #shipSpace} took her from this run
     * @return what was started
     * @throws DevCommandGatewayException when she may not be moved, with the reason
     */
    default List<String> shipOverworld(ShipHandle ship, Optional<WorldPoint> anchor) {
        throw new DevCommandGatewayException("ship relocation is not composed on this server");
    }

    /**
     * Moves a ship, and every player standing aboard her, to a point in her own dimension ({@code /voidcraftdev ship
     * jump}, Issue #43), by the same fenced move as {@link #shipSpace}. The warp drive's own move, without the drive.
     *
     * @param ship the ship
     * @param anchor her new world anchor
     * @return what was started
     * @throws DevCommandGatewayException when she may not be moved, with the reason
     */
    default List<String> shipJump(ShipHandle ship, WorldPoint anchor) {
        throw new DevCommandGatewayException("ship relocation is not composed on this server");
    }

    /** How the last {@link #shipSpace} or {@link #shipOverworld} went, or the one in flight. */
    default List<String> shipSpaceStatus() {
        throw new DevCommandGatewayException("ship relocation is not composed on this server");
    }

    /** Permission-4, developer-only Issue #39 planet transfer prototype commands. */
    default List<String> planet(String request) {
        throw new DevCommandGatewayException("planet transfers are not composed");
    }

    /**
     * Permission-4, developer-only: Issue #42's navigation, read and driven for one ship through the service the Helm
     * uses ({@code status}, {@code reload}, {@code where}, {@code route}, {@code plan}, {@code chart}; ADR-0169 D9).
     *
     * @param request the words after {@code nav}
     * @return the reply lines
     */
    default List<String> nav(String request) {
        throw new DevCommandGatewayException("navigation is not composed on this server");
    }

    /**
     * {@code /voidcraftdev warp status | <ship> inspect | <ship> arm|confirm|engage|abort|resume|return} (Issue #43,
     * ADR-0171 D4): every order goes through the ship's own Helm, Engineering or Captain station from a server seat,
     * so the pipeline, the handler and the warp runtime decide it exactly as they decide a seated crew's press.
     *
     * @param request the words after {@code warp}
     * @return the reply lines
     */
    default List<String> warp(String request) {
        throw new DevCommandGatewayException("warp is not composed on this server");
    }
    /**
     * Permission-4, developer-only: the effective collision configuration and where each value came from (Issue #660).
     *
     * @param reload whether to read {@code config/voidcraft-collision.properties} again first
     * @return the lines to print
     */
    default List<String> collisionConfig(boolean reload) {
        throw new DevCommandGatewayException("collision configuration is not composed");
    }
    /**
     * Permission-4, developer-only: the contact episode book (Issue #647).
     *
     * @param trace whether to print the backpressure trace instead of the episodes
     * @return the lines
     */
    default List<String> collisionEpisodes(boolean trace) {
        throw new DevCommandGatewayException("contact episodes are not composed");
    }

    /** Read one ship's retained collision evidence. */
    default List<String> inspectCollision(dev.voidcraft.model.ship.ShipKey ship, Optional<String> episode) {
        throw new DevCommandGatewayException("collision inspection is not composed");
    }

    /** Read or reset collision counters. */
    default List<String> collisionStats(boolean reset) {
        throw new DevCommandGatewayException("collision statistics are not composed");
    }

    /** Permission-4, developer-only collision measurements. */
    default List<String> collide(String request, DimensionKey dimension) {
        throw new DevCommandGatewayException("collision range is not composed");
    }

}
