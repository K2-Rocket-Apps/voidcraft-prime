package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.bootstrap.devcommand.DevCascadeHull;
import dev.voidcraft.bootstrap.scenario.cosco.CoscoHull;
import dev.voidcraft.bootstrap.scenario.cosco.HullProfile;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.repair.RepairKind;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationRoles;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

/**
 * {@code /voidcraftdev scenario dogfight}: Issue #171's engagement, in one command.
 *
 * <p>The <i>Resolute</i> — Issue #31's six-deck cascade hull with a starboard weapons pod — is built on
 * an ice pad, crewed, and flies a Helm burn. A raider then arrives off her starboard beam at torpedo
 * range. Both crews find each other on sensors, lock, and fight: spinal mount and torpedoes from the
 * <i>Resolute</i>, torpedoes back from the raider. The return fire breaches the <i>Resolute</i>'s
 * Deck 6 and cuts the power run to her starboard thruster; her damage controller repairs it; she fights
 * on until the raider's plant is gone, its array is dark, its gunner's contact has aged out and
 * their Launch key is refused for want of a designation.
 *
 * <p>Every one of those outcomes is decided by production systems. The script decides only when
 * each crew member presses a key.
 */
public final class DogfightScenario implements ScenarioDefinition {

    /** The target every warp core is capped at, below the ~538 W one can shed (#241). */
    static final int CORE_CAP_WATTS = 450;

    /** How many volleys the Resolute fires after the repair before the scenario calls it undecided. */
    static final int MAX_VOLLEYS = 7;

    /** How many times the raider returns fire before the scenario gives up on a consequence. */
    static final int MAX_RETURN_SALVOS = 3;

    static final String RESOLUTE = "Resolute";
    static final String RAIDER = "Raider";

    @Override
    public String id() {
        return "dogfight";
    }

    @Override
    public String title() {
        return "DOGFIGHT";
    }

    @Override
    public String summary() {
        return "the Resolute flies, finds a raider, fights it, takes a hit, repairs, and disables it";
    }

    @Override
    public ArenaPlan arena() {
        return new ArenaPlan(-216, 14, -30, 84, 48);
    }

    @Override
    public ArenaPlan arena(ScenarioRun run) {
        Cast cast = Cast.of(run);
        return cast.equals(Cast.DEFAULT) ? arena() : cast.arena();
    }

    /** The fighter: the ship that flies, finds the opponent, takes its hit, repairs and fights on. */
    static final String FIGHTER_ROLE = "fighter";
    /** The opponent: the ship that arrives off the fighter and fights back. */
    static final String OPPONENT_ROLE = "opponent";

    /** The stock lay of the raider's mounts, for its size: level with the Resolute's Deck 6 impact cell. */
    static final int RAIDER_STOCK_LAUNCHER_Y = DevCascadeHull.DECK_6_Y + ScenarioHulls.WARSHIP_FROM_PLATE.y();

    @Override
    public List<ScenarioRole> roles() {
        return List.of(
                new ScenarioRole(FIGHTER_ROLE, "Fighter", CastHull.options(CastHull.RESOLUTE, CastHull.ENDEAVOUR,
                        CastHull.STRAKE, CastHull.TEMPEST)),
                new ScenarioRole(OPPONENT_ROLE, "Opponent", CastHull.options(CastHull.RAIDER, CastHull.RESOLUTE,
                        CastHull.ENDEAVOUR, CastHull.STRAKE)));
    }

    @Override
    public List<ScenarioStep> script(ScenarioRun run) {
        Cast cast = Cast.of(run);
        boolean written = cast.equals(Cast.DEFAULT);
        List<String> names = cast.names();
        CrewedShip resolute = new CrewedShip(names.get(0));
        CrewedShip raider = new CrewedShip(names.get(1));
        CoscoHull[] plan = new CoscoHull[1];
        List<ScenarioStep> steps = new ArrayList<>();
        if (cast.fighter() == CastHull.TEMPEST) {
            // Her own build, as the sandbox builds her: survey, plan, streamed blocks, settled topology, her doors
            // and buses, held on her drydock clamps until her first thrust. It narrates her.
            steps.addAll(CoscoSandbox.build(run, HullProfile.TEMPEST, resolute, plan,
                    new SandboxScenario.Keeper[1]));
        } else {
            run.monitor(CombatSteps.narrator(resolute));
            steps.add(ScenarioBuild.survey());
            steps.addAll(cast.fighter() == CastHull.RESOLUTE
                    ? warship(ScenarioLifecycle.SETUP, resolute.name(), r -> r.context().requireSite().cell(0, 1, 0),
                            70)
                    : cast.fighter().build(resolute, FIGHTER_ROLE, 0, 0, cast.fighter().blueprint(),
                            cast.fighter().fitted(), true, BlockFacing.WEST));
        }
        run.monitor(CombatSteps.narrator(raider));
        steps.add(CombatSteps.board(ScenarioLifecycle.SETUP, "resolute-board", resolute,
                EnumSet.allOf(CombatSteps.Station.class)));
        cast.fighter().capWatts().ifPresent(watts ->
                steps.add(CombatSteps.capReactors(ScenarioLifecycle.SETUP, "resolute-cores", resolute, watts)));

        // Beat 3: a visible Helm maneuver, on the ice.
        ScenarioStep burn = CombatSteps.helmBurn("helm-burn", resolute, 8.0, 100);
        steps.add(written ? burn : toldIfLost(burn, resolute));

        // The raider arrives off the starboard beam, measured from wherever the Resolute came to rest.
        double standoff = cast.standoff();
        java.util.function.Function<ScenarioRun, WorldPoint> aim = r -> cast.aim(r, resolute, plan[0]);
        if (cast.fighter() == CastHull.TEMPEST && cast.opponent() == CastHull.RAIDER) {
            steps.addAll(raiderAhead(ScenarioLifecycle.RUNNING, raider.name(), aim, standoff));
        } else if (cast.opponent() == CastHull.RAIDER) {
            steps.addAll(raider(ScenarioLifecycle.RUNNING, raider.name(), resolute.name(), 0.0, aim, standoff));
        } else {
            // Off the Tempest's bow, level with her bow beam, since she is built facing south and stands high on her
            // pylons; off any other fighter's turned bow, on the ground.
            boolean ahead = cast.fighter() == CastHull.TEMPEST;
            steps.addAll(opponent(ScenarioLifecycle.RUNNING, raider, cast.opponent(), aim, standoff,
                    ahead ? AHEAD : 0.0, ahead));
        }
        steps.add(CombatSteps.board(ScenarioLifecycle.RUNNING, "raider-board", raider,
                EnumSet.of(CombatSteps.Station.TACTICAL, CombatSteps.Station.ENGINEERING)));
        // A capital-cored opponent (the Endeavour since PR #1065) offers no cap and gets no cap step.
        cast.opponent().capWatts().ifPresent(watts ->
                steps.add(CombatSteps.capReactors(ScenarioLifecycle.RUNNING, "raider-cores", raider, watts)));
        steps.add(CombatSteps.claims(ScenarioLifecycle.RUNNING, "claims", List.of(resolute), List.of(raider)));
        String where = cast.fighter() == CastHull.RESOLUTE ? "starboard beam" : "bow";
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "raider-arrives", "announce the raider",
                r -> r.beat(raider.name() + " arrived " + Math.round(standoff) + " m off the " + resolute.name()
                        + "'s " + where)));
        steps.addAll(fight(resolute, raider, written, cast.fighter() == CastHull.RESOLUTE
                ? DevCascadeHull.CRITICAL_CONDUIT_CELL : cast.fighter().repairNear()));
        return steps;
    }

    /**
     * The engagement, once both ships stand: sensors, locks, a volley each way, damage control, and volleys until the
     * opponent cannot fight.
     *
     * <p>Written for the Resolute and the Raider, whose geometry was designed for it: the return fire must cut the
     * Resolute's Deck 6 power run, and seven volleys must leave the Raider dark. For any other cast (ADR-0138) those
     * are what the fight is for, not what its hulls were built to guarantee, so it is told rather than failed: a
     * return fire that leaves every subsystem working after its salvos sends the fighter on to her volleys, and
     * volleys that run out leave the fight {@code UNDECIDED}, by name, with what each side still has.
     *
     * @param resolute the fighter
     * @param raider the opponent
     * @param written whether this is the cast the fight was written for, held to every beat
     * @param repairNear the fighter's cell her damage controller starts nearest
     * @return the steps
     */
    private static List<ScenarioStep> fight(CrewedShip resolute, CrewedShip raider, boolean written,
            BlockCell repairNear) {
        // Held to every beat as written, or told and fought on (ADR-0138).
        java.util.function.BiFunction<ScenarioStep, CrewedShip, ScenarioStep> beat = written ? (step, actor) -> step
                : DogfightScenario::toldIfLost;
        List<ScenarioStep> steps = new ArrayList<>();
        // Beats 4 and 5: sensors, designation, lock.
        steps.add(beat.apply(CombatSteps.awaitContact("resolute-sensors", resolute, raider, ScanTier.DEEP),
                resolute));
        steps.add(beat.apply(CombatSteps.designate("resolute-designate", resolute, raider), resolute));
        steps.add(beat.apply(CombatSteps.awaitLock("resolute-lock", resolute, raider), resolute));

        // Beats 6 to 10: the first volley.
        steps.add(beat.apply(CombatSteps.fire("resolute-beam", resolute, raider), resolute));
        steps.add(beat.apply(CombatSteps.launch("resolute-torpedo", resolute, raider), resolute));

        // Beats 11 to 13: the raider answers until it causes a real consequence.
        steps.add(beat.apply(CombatSteps.awaitContact("raider-sensors", raider, resolute, ScanTier.DEEP),
                raider));
        steps.add(beat.apply(CombatSteps.designate("raider-designate", raider, resolute), raider));
        steps.add(beat.apply(CombatSteps.awaitLock("raider-lock", raider, resolute), raider));
        int[] salvos = {0};
        steps.add(written
                ? ScenarioStep.act(ScenarioLifecycle.RUNNING, "return-fire-count", "count the raider's salvos", r -> {
                    salvos[0]++;
                    if (salvos[0] > MAX_RETURN_SALVOS) {
                        throw new ScenarioException("the raider fired " + MAX_RETURN_SALVOS
                                + " salvos without causing a subsystem consequence aboard the Resolute");
                    }
                })
                : new ScenarioStep("return-fire-count", "count the " + raider + "'s salvos", ScenarioLifecycle.RUNNING,
                        1, r -> salvos[0]++, r -> {
                            if (salvos[0] <= MAX_RETURN_SALVOS) {
                                return StepOutcome.DONE;
                            }
                            r.beat(raider + " fired " + MAX_RETURN_SALVOS + " salvos without a subsystem consequence"
                                    + " aboard the " + resolute + "; her damage control stands by and she fights on");
                            return StepOutcome.goTo("volley");
                        }, r -> "", false));
        steps.add(beat.apply(CombatSteps.fire("return-beam", raider, resolute), raider));
        steps.add(beat.apply(CombatSteps.launch("return-torpedo", raider, resolute), raider));
        steps.add(CombatSteps.awaitConsequence("consequence", resolute, 100, "return-fire-count"));

        // Beat 14: damage control.
        steps.add(beat.apply(CombatSteps.repair("damage-control", resolute,
                EnumSet.of(RepairKind.CONDUIT, RepairKind.COMPONENT), repairNear, 8), resolute));

        // Beats 15 and 16: keep fighting until the raider cannot.
        int[] volleys = {0};
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "volley", "start a volley", r -> {
            volleys[0]++;
            r.beat(resolute + ": volley " + volleys[0]);
        }));
        steps.add(beat.apply(CombatSteps.designate("volley-designate", resolute, raider), resolute));
        steps.add(beat.apply(CombatSteps.fire("volley-beam", resolute, raider), resolute));
        steps.add(beat.apply(CombatSteps.launch("volley-torpedo", resolute, raider), resolute));
        steps.add(ScenarioStep.of(ScenarioLifecycle.RUNNING, "volley-assess", "the volley's effect to settle", 200,
                r -> { },
                r -> {
                    if (CombatSteps.dark(r.context(), raider)) {
                        return StepOutcome.DONE;
                    }
                    if (r.stepElapsedTicks() < 40) {
                        return StepOutcome.CONTINUE;
                    }
                    int left = new ScenarioReadouts(r.context().systems()).roundsLoaded(resolute.ship(r.context())
                            .key());
                    if (volleys[0] >= MAX_VOLLEYS || left == 0) {
                        if (written) {
                            return StepOutcome.fail("the raider still has power after " + volleys[0]
                                    + " volleys and the Resolute has " + left + " torpedoes left");
                        }
                        r.outcome(String.format(Locale.ROOT, "DOGFIGHT UNDECIDED: the %s still has power after %d"
                                + " volleys and the %s has %d torpedoes left", raider, volleys[0], resolute, left));
                        return StepOutcome.goTo("undecided");
                    }
                    return StepOutcome.goTo("volley");
                },
                r -> ""));
        if (written) {
            steps.add(CombatSteps.awaitDisabled("outcome", raider, resolute));
            return steps;
        }
        ScenarioStep disabled = CombatSteps.awaitDisabled("outcome", raider, resolute);
        steps.add(new ScenarioStep(disabled.label(), disabled.description(), disabled.phase(),
                disabled.timeoutTicks(), disabled.enter(), r -> {
                    StepOutcome outcome = r.stepElapsedTicks() >= disabled.timeoutTicks() - 1
                            ? StepOutcome.fail("timed out: " + disabled.diagnose().apply(r))
                            : disabled.poll().apply(r);
                    if (outcome instanceof StepOutcome.Fail failed) {
                        r.outcome("DOGFIGHT UNDECIDED: " + raider + " went dark but was not shown unable to fight: "
                                + failed.reason());
                        return StepOutcome.goTo("undecided");
                    }
                    return outcome instanceof StepOutcome.Done ? StepOutcome.goTo("end") : outcome;
                }, disabled.diagnose(), disabled.staging(), disabled.gate()));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "undecided", "say the fight is undecided",
                r -> r.beat(r.outcome())));
        steps.add(ScenarioStep.act(ScenarioLifecycle.RUNNING, "end", "end the fight", r -> { }));
        return steps;
    }

    /**
     * A beat of a cast's fight that the hulls in it may not be able to give (ADR-0138): one whose sensors a hit has
     * blinded never resolves its enemy, and one whose mount a hit has destroyed has its Fire refused. Where the written
     * fight fails the run, this one says what did not happen and why — the step's refusal, or its watchdog's report
     * a tick before it would fire — and goes on to the next.
     *
     * @param step the beat
     * @param actor the ship whose beat it is
     * @return the beat, told rather than failed
     */
    static ScenarioStep toldIfLost(ScenarioStep step, CrewedShip actor) {
        return new ScenarioStep(step.label(), step.description(), step.phase(), step.timeoutTicks(), step.enter(),
                r -> {
                    // A ship whose launcher and array are dark does none of it: told at once, not waited out.
                    if (CombatSteps.dark(r.context(), actor)) {
                        r.beat("not done: " + step.description() + " - " + actor
                                + "'s launcher and sensor array are dark; the fight goes on");
                        return StepOutcome.DONE;
                    }
                    StepOutcome outcome = r.stepElapsedTicks() >= step.timeoutTicks() - 1
                            ? StepOutcome.fail("timed out: " + step.diagnose().apply(r))
                            : step.poll().apply(r);
                    if (outcome instanceof StepOutcome.Fail failed) {
                        r.beat("not done: " + step.description() + " - " + failed.reason() + "; the fight goes on");
                        return StepOutcome.DONE;
                    }
                    return outcome;
                }, step.diagnose(), step.staging(), step.gate());
    }

    // ------------------------------------------------------------------ the cast (ADR-0138)

    /**
     * The hull in each of the dogfight's roles.
     *
     * @param fighter the ship that flies, fights, takes the hit and repairs
     * @param opponent the ship that arrives off her and fights back
     */
    record Cast(CastHull fighter, CastHull opponent) {

        /** The dogfight as it was written: the Resolute and the Raider. */
        static final Cast DEFAULT = new Cast(CastHull.RESOLUTE, CastHull.RAIDER);

        static Cast of(ScenarioRun run) {
            return new Cast(CastHull.cast(run, FIGHTER_ROLE, DEFAULT.fighter()),
                    CastHull.cast(run, OPPONENT_ROLE, DEFAULT.opponent()));
        }

        /** @return each hull's name in the run, in role order */
        List<String> names() {
            return CastHull.names(List.of(fighter, opponent));
        }

        /**
         * How far off the opponent stands. Two spinal mounts reach each other at the written
         * {@link FleetGeometry#STANDOFF}; where either side's primary weapon is a beam, which reaches
         * {@value #BEAM_REACH_METRES} m, the opponent stands where torpedoes arrive armed instead
         * ({@link FleetScenario#TORPEDO_STANDOFF}), and the beams are told they touched nothing.
         *
         * @return metres
         */
        double standoff() {
            return spinal(fighter) && spinal(opponent) ? FleetGeometry.STANDOFF : FleetScenario.TORPEDO_STANDOFF;
        }

        /** Whether a hull's primary weapon reaches a spinal mount's standoff: a spinal mount, or a capital mount. */
        private static boolean spinal(CastHull hull) {
            return hull == CastHull.RESOLUTE || hull == CastHull.RAIDER || hull == CastHull.TEMPEST;
        }

        /**
         * The point of the fighter the opponent is laid on, in the world: the Resolute's Deck 6 impact cell, or the
         * muzzle of any other fighter's bow weapon, which looks down the same line at it.
         */
        WorldPoint aim(ScenarioRun run, CrewedShip resolute, CoscoHull plan) {
            ScenarioContext ctx = run.context();
            ScenarioReadouts read = new ScenarioReadouts(ctx.systems());
            ScenarioShip ship = resolute.ship(ctx);
            if (fighter == CastHull.RESOLUTE) {
                return FleetGeometry.aim(read, ship);
            }
            // The mount her gunner fires (CrewedShip#weapon), where discovery found it; her bow beam if it is gone.
            BlockCell muzzle = resolute.weapon(ctx).flatMap(mount -> read.component(ship.key(), mount))
                    .map(record -> record.placement().cell())
                    .orElseGet(() -> ship.local(fighter == CastHull.TEMPEST ? CoscoSandbox.bowBeam(plan)
                            : weapon(fighter).cell()));
            return read.world(ship, muzzle)
                    .orElseThrow(() -> new ScenarioException(resolute + " has no readable frame"));
        }

        /**
         * The room the fighter, her pad and her burn, and the opponent at its standoff need: the fighter's box (the
         * Resolute's as the written arena holds her, or a sandbox hull's pad and her footprint turned bow west), and
         * west of it the standoff and the opponent's pad.
         *
         * @return the arena
         */
        ArenaPlan arena() {
            int reachOf = opponentReach(opponent);
            if (fighter == CastHull.TEMPEST) {
                return CoscoSandbox.fleetArena(HullProfile.TEMPEST, standoff() + 2 * reachOf);
            }
            int[] box = switch (fighter) {
                case RESOLUTE -> new int[] {-30, 14, -30, 84};
                case ENDEAVOUR -> new int[] {-fighter.bounds().max().z() - 4, Math.max(14, -fighter.bounds().min().z())
                        + 4, -24, 36};
                case STRAKE -> new int[] {-fighter.bounds().max().z() - 4, Math.max(24, -fighter.bounds().min().z())
                        + 4, -54, 58};
                default -> throw new ScenarioException(fighter.shipName() + " is not cast to fight in a dogfight");
            };
            int west = box[0] - (int) Math.ceil(standoff()) - 2 * reachOf - 24;
            return new ArenaPlan(west, box[1], Math.min(box[2], -reachOf - 10), Math.max(box[3], reachOf + 10), 48);
        }
    }

    /** How far an opponent's pad reaches round its plate: the raider's own pad, or a hull's bounds and a margin. */
    static int opponentReach(CastHull hull) {
        if (hull == CastHull.RAIDER) {
            return 18;
        }
        BlockRegion bounds = hull.bounds();
        return Math.max(Math.max(-bounds.min().x(), bounds.max().x()), Math.max(-bounds.min().z(),
                bounds.max().z())) + 3;
    }

    /** How far a beam mount reaches, metres: its standard tuning's 128 cells. */
    static final int BEAM_REACH_METRES = 128;

    /**
     * A hull's primary weapon as the dogfight lays it, plate-relative, unturned: where the mount is and which way it
     * looks.
     *
     * @param cell the mount's cell
     * @param facing which way it fires
     */
    record Weapon(BlockCell cell, BlockFacing facing) {
    }

    static Weapon weapon(CastHull hull) {
        return switch (hull) {
            case ENDEAVOUR -> new Weapon(EndeavourHull.BEAM, BlockFacing.SOUTH);
            case STRAKE -> new Weapon(StrakeHull.BEAM, BlockFacing.SOUTH);
            case RESOLUTE -> new Weapon(offset(ScenarioHulls.POD_SPINAL, ScenarioHulls.WARSHIP_FROM_PLATE),
                    BlockFacing.WEST);
            default -> throw new ScenarioException(hull.shipName() + " is not cast to fight in a dogfight");
        };
    }

    /** The bearing dead ahead of a hull built facing south, as {@link FleetGeometry#plateOnBearing} takes it. */
    static final double AHEAD = 270.0;

    /**
     * A hand-built opponent: its pad and build, measured from the fighter after her burn, turned so that its primary
     * weapon looks back along the bearing it stands on, at her aim point, with the weapon on that line a standoff
     * off it. On the ground its mount stands as high as its hull carries it, and a shot that passes over or under her
     * says so; laid level, its plate is raised so the mount stands level with the aim point, on a pad in the air.
     *
     * @param phase setup or running
     * @param opponent its crew record
     * @param hull what it is
     * @param aimOf the fighter's aim point
     * @param standoff metres from the aim point to its weapon
     * @param bearing 0 due west of the aim point, {@link #AHEAD} due south
     * @param level whether to lay it level with the aim point
     * @return the steps
     */
    static List<ScenarioStep> opponent(ScenarioLifecycle phase, CrewedShip opponent, CastHull hull,
            java.util.function.Function<ScenarioRun, WorldPoint> aimOf, double standoff, double bearing,
            boolean level) {
        String name = opponent.name();
        String key = ScenarioShip.keyOf(name);
        Weapon weapon = weapon(hull);
        // It faces back along its bearing: east from due west, north from due south. Its bow turns with its weapon:
        // a bow-mounted beam's by as much as the weapon's facing, the Resolute's west-looking spinal by that and more.
        BlockFacing toward = FleetGeometry.facingFrom(bearing);
        BlockFacing bow = rotate(BlockFacing.SOUTH, quarters(weapon.facing(), toward));
        dev.voidcraft.model.space.WorldVector muzzle = SpawnOrientation.shipLocalToWorld(bow).rotate(
                new dev.voidcraft.model.space.ModelVector(weapon.cell().x(), weapon.cell().y(), weapon.cell().z()));
        int reach = opponentReach(hull);
        BlockCell[] plate = new BlockCell[1];
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.act(phase, key + "-place", "measure where " + name + " stands", r -> {
            WorldPoint aim = aimOf.apply(r);
            BlockCell line = FleetGeometry.plateOnBearing(r.context().requireSite(), aim, bearing, standoff, 0);
            int y = level ? Math.min(FleetScenario.plateCeiling(r.context()),
                    Math.max(line.y(), (int) Math.floor(aim.y()) - (int) Math.round(muzzle.y()))) : line.y();
            plate[0] = new BlockCell(line.x() - (int) Math.round(muzzle.x()), y,
                    line.z() - (int) Math.round(muzzle.z()));
            BlockRegion pad = pad(plate[0], reach);
            // A pad in the air stands over the arena's columns, above its height, as the fleet's corvettes on a
            // capital rim do.
            if (!(level ? containsColumns(r.context().requireSite().volume(), pad)
                    : contains(r.context().requireSite().volume(), pad))) {
                throw new ScenarioException(name + "'s pad at " + pad.min() + ".." + pad.max()
                        + " falls outside the surveyed arena");
            }
        }));
        steps.add(ScenarioBuild.pad(phase, key + "-pad", r -> pad(plate[0], reach)));
        List<ScenarioStep> build = new ArrayList<>(ScenarioBuild.ship(phase, name, r -> plate[0],
                (r, ship) -> hull == CastHull.RESOLUTE ? offset(ship.plateCentre(), ScenarioHulls.WARSHIP_FROM_PLATE)
                        : ship.plateCentre(),
                (r, ship) -> hull.blueprint(), hull.fitted()));
        build.add(1, ScenarioBuild.turn(phase, key + "-turn", name, bow));
        steps.addAll(build);
        return steps;
    }

    /** How many quarter turns clockwise take one facing to another. */
    private static int quarters(BlockFacing from, BlockFacing to) {
        List<BlockFacing> clockwise = List.of(BlockFacing.EAST, BlockFacing.SOUTH, BlockFacing.WEST, BlockFacing.NORTH);
        return Math.floorMod(clockwise.indexOf(to) - clockwise.indexOf(from), 4);
    }

    private static BlockFacing rotate(BlockFacing facing, int quarters) {
        List<BlockFacing> clockwise = List.of(BlockFacing.EAST, BlockFacing.SOUTH, BlockFacing.WEST, BlockFacing.NORTH);
        return clockwise.get(Math.floorMod(clockwise.indexOf(facing) + quarters, 4));
    }

    /**
     * The raider off the Tempest's bow (ADR-0138): she is built facing south and cannot be turned, so the raider is
     * laid dead ahead of her bow beam mount, a standoff south of it, turned to face north, its plate raised so its
     * spinal mount stands level with her muzzle on a pad in the air, as the fleet lays its corvettes on a capital
     * hull's rim.
     *
     * @param phase setup or running
     * @param name its scenario name
     * @param aimOf her bow beam's muzzle
     * @param standoff metres from the muzzle to its plate
     * @return the steps
     */
    static List<ScenarioStep> raiderAhead(ScenarioLifecycle phase, String name,
            java.util.function.Function<ScenarioRun, WorldPoint> aimOf, double standoff) {
        String key = ScenarioShip.keyOf(name);
        BlockCell[] plate = new BlockCell[1];
        WorldPoint[] aim = new WorldPoint[1];
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioStep.act(phase, key + "-place", "measure where " + name + " stands", r -> {
            aim[0] = aimOf.apply(r);
            BlockCell line = FleetGeometry.plateOnBearing(r.context().requireSite(), aim[0], AHEAD, standoff, 0);
            plate[0] = new BlockCell(line.x(), Math.min(FleetScenario.plateCeiling(r.context()),
                    Math.max(line.y(), (int) Math.floor(aim[0].y()) - RAIDER_STOCK_LAUNCHER_Y)), line.z());
            BlockRegion pad = raiderPadFacingNorth(plate[0]);
            if (!containsColumns(r.context().requireSite().volume(), pad)) {
                throw new ScenarioException(name + "'s pad at " + pad.min() + ".." + pad.max()
                        + " falls outside the surveyed arena");
            }
        }));
        steps.add(ScenarioBuild.pad(phase, key + "-pad", r -> raiderPadFacingNorth(plate[0])));
        steps.addAll(ScenarioBuild.ship(phase, name, r -> plate[0], (r, ship) -> ship.plateCentre(),
                (r, ship) -> {
                    var frame = new ScenarioReadouts(r.context().systems()).frame(ship)
                            .orElseThrow(() -> new ScenarioException(name + " has no frame"));
                    return ScenarioHulls.raider(FleetGeometry.corvetteLayout(frame, ship.plateCentre(), aim[0],
                            BlockFacing.NORTH)).turned(BlockFacing.NORTH);
                },
                raiderFitted()));
        return steps;
    }

    /** {@link FleetGeometry#raiderPad} turned with a raider that faces north. */
    private static BlockRegion raiderPadFacingNorth(BlockCell plate) {
        BlockCell a = Blueprint.turn(new BlockCell(-15, 0, -18), BlockFacing.NORTH);
        BlockCell b = Blueprint.turn(new BlockCell(3, 0, 15), BlockFacing.NORTH);
        return BlockRegion.between(
                new BlockCell(plate.x() + Math.min(a.x(), b.x()), plate.y() - 1, plate.z() + Math.min(a.z(), b.z())),
                new BlockCell(plate.x() + Math.max(a.x(), b.x()), plate.y() - 1, plate.z() + Math.max(a.z(), b.z())));
    }

    private static BlockRegion pad(BlockCell plate, int reach) {
        return BlockRegion.between(new BlockCell(plate.x() - reach, plate.y() - 1, plate.z() - reach),
                new BlockCell(plate.x() + reach, plate.y() - 1, plate.z() + reach));
    }

    // ------------------------------------------------------------------ shared by the other scenarios

    /**
     * The warship's pad and build steps.
     *
     * @param phase setup or running
     * @param name its scenario name
     * @param plate where its plate goes
     * @param slide how far along +Z its pad reaches, for a hull that will fly
     * @return the steps
     */
    static List<ScenarioStep> warship(
            ScenarioLifecycle phase, String name, java.util.function.Function<ScenarioRun, BlockCell> plate,
                    int slide) {
        return warship(phase, name, plate, slide, ScenarioHulls::warship);
    }

    /**
     * As {@link #warship(ScenarioLifecycle, String, java.util.function.Function, int)}, built from another fit of the
     * same hull, such as the ambush's {@link ScenarioHulls#patrolWarship}.
     *
     * @param hull the blueprint
     * @return the steps
     */
    static List<ScenarioStep> warship(
            ScenarioLifecycle phase, String name, java.util.function.Function<ScenarioRun, BlockCell> plate,
                    int slide, java.util.function.Supplier<Blueprint> hull) {
        List<ScenarioStep> steps = new ArrayList<>();
        String key = ScenarioShip.keyOf(name);
        steps.add(ScenarioBuild.pad(phase, key + "-pad", r -> {
            BlockCell at = plate.apply(r);
            return BlockRegion.between(new BlockCell(at.x() - 12, at.y() - 1, at.z() - 10),
                    new BlockCell(at.x() + 10, at.y() - 1, at.z() + slide));
        }));
        steps.addAll(ScenarioBuild.ship(phase, name, plate,
                (r, ship) -> offset(ship.plateCentre(), ScenarioHulls.WARSHIP_FROM_PLATE),
                (r, ship) -> hull.get(),
                warshipFitted()));
        steps.add(ScenarioStep.act(phase, key + "-built", "announce the ship", r ->
                r.beat(name + " built: " + hull.get().size() + " blocks, "
                        + r.context().systems().registry().recordsOf(r.context().ship(name).key()).size()
                        + " components discovered")));
        return steps;
    }

    /**
     * A raider's pad and build steps, placed on a bearing from a warship's aim point.
     *
     * @param phase setup or running
     * @param name its scenario name
     * @param warship the warship it faces
     * @param bearingDegrees 0 is due west of the aim point
     * @return the steps
     */
    static List<ScenarioStep> raider(ScenarioLifecycle phase, String name, String warship, double bearingDegrees) {
        return raider(phase, name, warship, bearingDegrees,
                r -> FleetGeometry.aim(new ScenarioReadouts(r.context().systems()), r.context().ship(warship)),
                FleetGeometry.STANDOFF);
    }

    /**
     * {@link #raider(ScenarioLifecycle, String, String, double)} laid on any point of the hull it fights, at any
     * standoff (ADR-0138: a dogfight cast with another fighter lays it on her bow weapon's muzzle).
     *
     * @param phase setup or running
     * @param name its scenario name
     * @param warship the hull it faces
     * @param bearingDegrees 0 is due west of the aim point
     * @param aimOf the point it is laid on
     * @param standoff metres from the aim point to its plate
     * @return the steps
     */
    static List<ScenarioStep> raider(ScenarioLifecycle phase, String name, String warship, double bearingDegrees,
            java.util.function.Function<ScenarioRun, WorldPoint> aimOf, double standoff) {
        List<ScenarioStep> steps = new ArrayList<>();
        String key = ScenarioShip.keyOf(name);
        BlockCell[] plate = new BlockCell[1];
        WorldPoint[] aim = new WorldPoint[1];
        steps.add(ScenarioStep.act(phase, key + "-place", "measure where " + name + " stands", r -> {
            aim[0] = aimOf.apply(r);
            plate[0] = FleetGeometry.plateOnBearing(r.context().requireSite(), aim[0], bearingDegrees, standoff,
                    FleetGeometry.RAIDER_SHIFT);
            BlockRegion pad = FleetGeometry.raiderPad(plate[0]);
            if (!contains(r.context().requireSite().volume(), pad)) {
                throw new ScenarioException(name + "'s pad at " + pad.min() + ".." + pad.max()
                        + " falls outside the surveyed arena; " + warship + " drifted too far");
            }
        }));
        steps.add(ScenarioBuild.pad(phase, key + "-pad", r -> FleetGeometry.raiderPad(plate[0])));
        steps.addAll(ScenarioBuild.ship(phase, name, r -> plate[0],
                (r, ship) -> ship.plateCentre(),
                (r, ship) -> {
                    var layout = FleetGeometry.raiderLayout(
                            new ScenarioReadouts(r.context().systems()).frame(ship)
                                    .orElseThrow(() -> new ScenarioException(name + " has no frame")),
                            ship.plateCentre(), aim[0]);
                    // Off the beam, the launcher line cannot run through the aim point: the raider
                    // faces east and the warship is off its axis. Its mounts keep Issue #171's place
                    // on the wall, level with the aim point, and it fights with guided rounds.
                    return ScenarioHulls.raider(bearingDegrees == 0.0 ? layout
                            : new ScenarioHulls.RaiderLayout(layout.launcherY(), -FleetGeometry.RAIDER_SHIFT));
                },
                raiderFitted()));
        return steps;
    }

    /** @return what discovery must author on the warship */
    static ScenarioBuild.Fitted warshipFitted() {
        return ScenarioBuild.fitted(
                List.of(StationRoles.HELM, StationRoles.TACTICAL, StationRoles.ENGINEERING,
                        StationRoles.DAMAGE_CONTROL),
                WeaponTypes.SPINAL_MOUNT, 1, LauncherTypes.LAUNCHER_MOUNT, 1, LauncherTypes.MAGAZINE, 2,
                SensorTypes.SURVEY_ARRAY, 1, PowerTypes.GENERATOR, 7, ThrusterTypes.MAIN_ENGINE, 4,
                ShieldEmitterTypes.EMITTER, 2);
    }

    /** @return what discovery must author on a raider */
    static ScenarioBuild.Fitted raiderFitted() {
        return ScenarioBuild.fitted(List.of(StationRoles.TACTICAL, StationRoles.ENGINEERING),
                WeaponTypes.SPINAL_MOUNT, 1, LauncherTypes.LAUNCHER_MOUNT, 1, LauncherTypes.MAGAZINE, 1,
                SensorTypes.SURVEY_ARRAY, 1, PowerTypes.GENERATOR, 2, ShieldEmitterTypes.EMITTER, 4);
    }

    static BlockCell offset(BlockCell a, BlockCell b) {
        return new BlockCell(a.x() + b.x(), a.y() + b.y(), a.z() + b.z());
    }

    private static boolean containsColumns(BlockRegion outer, BlockRegion inner) {
        return inner.min().x() >= outer.min().x() && inner.min().z() >= outer.min().z()
                && inner.max().x() <= outer.max().x() && inner.max().z() <= outer.max().z();
    }

    private static boolean contains(BlockRegion outer, BlockRegion inner) {
        return inner.min().x() >= outer.min().x() && inner.min().z() >= outer.min().z()
                && inner.max().x() <= outer.max().x() && inner.max().z() <= outer.max().z()
                && inner.min().y() >= outer.min().y() && inner.max().y() <= outer.max().y();
    }
}
