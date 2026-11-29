package dev.voidcraft.domain.match;

import dev.voidcraft.domain.damage.DamageOutcomeObserver;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileLaunchEvent;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.station.StationLeaseListener;
import dev.voidcraft.domain.weapon.WeaponShotObserver;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.combat.DestructionKind;
import dev.voidcraft.model.combat.EquipmentLoss;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.combat.StrikeProvenance;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.model.match.MatchResults.Family;
import dev.voidcraft.model.match.MatchResults.Role;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Issue #319's game-thread accounting. Observes committed outcomes; never affects combat or victory.
 * Four ship rows, 64 actor histories, 256 causal credits per target and 512 outstanding shot correlations.
 * An overflow is explicit through {@link #problem()}, rather than silently dropping a participant.
 */
@dev.voidcraft.model.thread.CalledOn(dev.voidcraft.model.thread.ThreadRole.GAME)
public final class MatchLedger implements DamageOutcomeObserver, WeaponShotObserver, ProjectileEffectHook,
        StationLeaseListener, dev.voidcraft.domain.combat.ShipCombatStatusListener {
    public static final long ASSIST_TICKS = 1_200;
    private static final int MAX_CREDITS = 256;
    private static final int MAX_SHOTS = 512;
    /** The existing nine-ship fleet cost fixture also consumes this observer; alpha reports still hold four. */
    public static final int MAX_WATCHED_SHIPS = 64;
    private final Map<ShipKey, Hull> ships = new LinkedHashMap<>();
    private final Map<ActorKey, Person> actors = new LinkedHashMap<>();
    private final Map<Long, Occupancy> seats = new LinkedHashMap<>();
    private final Map<String, ShotCredit> shots = new LinkedHashMap<>();
    private final Stats[] sides = {new Stats(), new Stats()};
    private final BiFunction<ShipKey, ComponentKey, Family> weaponFamily;
    private final Function<ProjectileKey, Optional<ProjectileState>> projectile;
    private UUID id;
    private List<UUID> participants = List.of();
    private long liveSince;
    private long now;
    private boolean live;
    private String problem = "";

    public MatchLedger() {
        this((ship, mount) -> Family.OTHER, key -> Optional.empty());
    }

    public MatchLedger(BiFunction<ShipKey, ComponentKey, Family> weaponFamily,
            Function<ProjectileKey, Optional<ProjectileState>> projectile) {
        this.weaponFamily = Objects.requireNonNull(weaponFamily, "weaponFamily");
        this.projectile = Objects.requireNonNull(projectile, "projectile");
    }

    public void begin(UUID matchId, List<UUID> people, long tick) {
        clear();
        if (people.size() > MatchResults.MAX_PARTICIPANTS) {
            throw new IllegalArgumentException("at most 32 participants including spectators");
        }
        id = Objects.requireNonNull(matchId, "matchId");
        participants = List.copyOf(people);
        now = tick;
    }

    public void watchShip(ShipKey ship, String name, int side) {
        if (side < 0 || side > 1 || ships.size() >= MAX_WATCHED_SHIPS && !ships.containsKey(ship)) {
            throw new IllegalArgumentException("match ship roster is bounded");
        }
        ships.computeIfAbsent(ship, key -> new Hull(ships.size(), name, side));
    }

    /** A human, spectator or NPC's stable identity. NPC entity creation remains Issue #336's. */
    public void registerActor(ActorKey actor, Optional<UUID> uuid, String name, boolean ai, ShipKey ship) {
        Person held = actors.get(actor);
        if (held != null) {
            held.ship = ship;
            held.name = name;
            return;
        }
        if (actors.size() >= MatchResults.MAX_ACTORS) {
            problem = "match actor history exceeded 64 entries";
            return;
        }
        Person person = new Person(actor, uuid, name, ai, ship);
        if (live) {
            person.aliveSince = now;
        }
        actors.put(actor, person);
    }

    public void live(long tick) {
        live = true;
        liveSince = tick;
        now = tick;
        actors.values().forEach(person -> person.aliveSince = person.present ? tick : -1);
    }

    public void alive(ActorKey actor, boolean alive, long tick) {
        Person person = actors.get(actor);
        if (person == null) {
            return;
        }
        person.present = alive;
        if (!live) {
            return;
        }
        if (!alive && person.aliveSince >= 0) {
            person.stats.alive += Math.max(0, tick - person.aliveSince);
            person.aliveSince = -1;
        } else if (alive && person.aliveSince < 0) {
            person.aliveSince = tick;
        }
    }

    @Override
    public void onDamageOutcome(DamageOutcome outcome) {
        if (!live || !outcome.committed()) {
            return;
        }
        if (outcome.queued().request().provenance().flatMap(DamageProvenance::contact).isPresent()) {
            return;
        }
        var plan = outcome.plan().orElseThrow();
        Hull target = ships.get(plan.ship().ship());
        if (target == null) {
            return;
        }
        now = outcome.tick().tick();
        long shield = plan.energy().shieldAbsorbed();
        long hull = (long) plan.energy().armorSpent() + plan.energy().toughnessSpent();
        target.stats.taken(shield, hull);
        sides[target.side].taken(shield, hull);
        // Taken damage is a conserved crew share, not fictional damage to a player's health.
        List<Person> aboard = actors.values().stream().filter(person -> plan.ship().ship().equals(person.ship))
                .toList();
        for (int i = 0; i < aboard.size(); i++) {
            aboard.get(i).stats.taken(shield / aboard.size() + (i < shield % aboard.size() ? 1 : 0),
                    hull / aboard.size() + (i < hull % aboard.size() ? 1 : 0));
        }
        Optional<DamageProvenance> provenance = outcome.queued().request().provenance();
        if (provenance.isEmpty()) {
            return;
        }
        DamageProvenance origin = provenance.orElseThrow();
        Hull source = origin.sourceShip().map(ships::get).orElse(null);
        if (source == null) {
            return;
        }
        Person person = person(origin.actor(), origin.sourceShip().orElseThrow());
        source.stats.dealt(shield, hull);
        sides[source.side].dealt(shield, hull);
        if (person != null) {
            person.stats.dealt(shield, hull);
        }
        String cause = plan.causeRef();
        String shotKey = shots.containsKey("request:" + outcome.queued().id())
                ? "request:" + outcome.queued().id() : cause;
        ShotCredit shot = shots.get(shotKey);
        if (shot != null && (shield + hull > 0)) {
            shots.remove(shotKey);
            countShot(origin, shot.family, true);
        }
        if (source.side == target.side || shield + hull == 0 || person == null) {
            return;
        }
        Credit credit = new Credit(origin.actor(), origin.sourceShip().orElseThrow(), now, hull, cause);
        target.contributors.put(origin.actor(), now);
        target.credits.put(new CauseKey(StrikeProvenance.of(origin.sourceShip(), cause, now).causeRef(),
                now, origin.sourceShip().orElseThrow()), credit);
        while (target.credits.size() > MAX_CREDITS) {
            target.credits.remove(target.credits.keySet().iterator().next());
        }
    }

    @Override
    public void onShotResolved(Shot shot) {
        shot.provenance().ifPresent(origin -> paidShot(origin, weaponFamily.apply(shot.source(), shot.weapon()),
                shot.submitted().filter(result -> result.isAvailable()).map(result -> "request:"
                        + result.orElseThrow().id()).orElse(""), shot.tick().tick()));
    }

    @Override
    public void onLaunch(ProjectileLaunchEvent event) {
        projectile.apply(event.key()).ifPresent(round -> round.provenance().ifPresent(origin ->
                paidShot(origin, Family.valueOf(event.kind().name()), ProjectileSystem.causeRef(event.key()),
                        event.tick().tick())));
    }

    /** A paid-for shot, including a miss, correlated with its later committed damage. */
    public void paidShot(DamageProvenance origin, Family family, String cause, long tick) {
        if (!live || origin.sourceShip().filter(ships::containsKey).isEmpty()) {
            return;
        }
        now = tick;
        countShot(origin, family, false);
        if (!cause.isEmpty()) {
            // Shots awaiting damage expire after the projectile system's maximum flight window.
            shots.entrySet().removeIf(entry -> tick - entry.getValue().tick > 2_400);
            if (shots.size() >= MAX_SHOTS) {
                problem = "match shot correlations exceeded 512 entries";
            } else {
                shots.put(cause, new ShotCredit(family, tick));
            }
        }
    }

    private void countShot(DamageProvenance origin, Family family, boolean hit) {
        ShipKey sourceKey = origin.sourceShip().orElseThrow();
        Hull source = ships.get(sourceKey);
        if (source == null) {
            return;
        }
        source.stats.shot(family, hit);
        sides[source.side].shot(family, hit);
        Person person = person(origin.actor(), sourceKey);
        if (person != null) {
            person.stats.shot(family, hit);
        }
    }

    @Override
    public void onCombatStatusChanged(ShipCombatStatusChange change) {
        if (!live) {
            return;
        }
        Hull target = ships.get(change.after().ship());
        if (target == null) {
            return;
        }
        now = change.tick();
        target.status = change.after().status();
        if (target.status == ShipCombatStatus.OPERATIONAL) {
            return;
        }
        // A previously destroyed gun did not remove the capability if another gun only lost power/ammunition.
        // Only capabilities whose missing equipment all has a physical loss carry direct damage proof.
        var indirect = change.after().cause().equipment().stream()
                .filter(equipment -> equipment.loss() == EquipmentLoss.UNPOWERED
                        || equipment.loss() == EquipmentLoss.NO_MAGAZINE)
                .map(dev.voidcraft.model.combat.LostEquipment::capability)
                .collect(java.util.stream.Collectors.toSet());
        Optional<StrikeProvenance> strike = change.after().cause().equipment().stream()
                .filter(equipment -> !indirect.contains(equipment.capability()))
                .filter(equipment -> equipment.loss() == EquipmentLoss.DESTROYED
                        || equipment.loss() == EquipmentLoss.INOPERATIVE || equipment.loss() == EquipmentLoss.REMOVED)
                .flatMap(equipment -> equipment.struck().stream())
                .max(Comparator.comparingLong(StrikeProvenance::tick));
        if (target.status == ShipCombatStatus.DESTROYED) {
            // Destruction has its own rule and evidence, independent of an earlier mission kill.
            strike = change.destructionStrike();
            if (strike.isEmpty() && change.after().cause().destruction().orElse(null) == DestructionKind.CORE_LOSS) {
                strike = change.after().cause().equipment().stream()
                        .filter(row -> row.capability() == dev.voidcraft.model.combat.CombatCapability.POWER
                                && dev.voidcraft.model.condition.SystemFamily.core(row.type())
                                && (row.loss() == EquipmentLoss.DESTROYED || row.loss() == EquipmentLoss.REMOVED))
                        .flatMap(row -> row.struck().stream())
                        .max(Comparator.comparingLong(StrikeProvenance::tick));
            }
        }
        // Choose the latest physical evidence before resolving hostile credit: friendly/environmental
        // evidence must not be filtered out to let an older hostile strike win.
        Credit responsible = strike.flatMap(proof -> proof.sourceShip().map(source -> target.credits.get(
                new CauseKey(proof.causeRef(), proof.tick(), source)))).filter(credit -> credit.hull > 0).orElse(null);
        boolean first = !target.officialDecided;
        target.officialDecided = true;
        if (target.status == ShipCombatStatus.DESTROYED) {
            target.destroyedAt = change.tick();
        }
        if (responsible == null) {
            return;
        }
        Person credited = actors.get(responsible.actor);
        Hull source = ships.get(responsible.source);
        if (credited == null || source == null || source.side == target.side) {
            return;
        }
        if (change.before().status() == ShipCombatStatus.OPERATIONAL) {
            credited.stats.disables++;
            source.stats.disables++;
            sides[source.side].disables++;
        }
        if (target.status == ShipCombatStatus.DESTROYED) {
            credited.stats.destructions++;
            source.stats.destructions++;
            sides[source.side].destructions++;
        }
        if (!first) {
            return;
        }
        credited.stats.kills++;
        source.stats.kills++;
        sides[source.side].kills++;
        for (var contributor : target.contributors.entrySet()) {
            Person helper = actors.get(contributor.getKey());
            Hull helpingShip = helper == null ? null : ships.get(helper.ship);
            if (!contributor.getKey().equals(responsible.actor) && now - contributor.getValue() <= ASSIST_TICKS
                    && helpingShip != null && helpingShip.side != target.side) {
                helper.stats.assists++;
                helpingShip.stats.assists++;
                sides[helpingShip.side].assists++;
            }
        }
    }

    /** Called only after the repair transaction consumed its materials and completed in P8. */
    public void repaired(RepairActionKey key, RepairTask task, TickStamp tick) {
        if (!live || !ships.containsKey(task.ship().ship())) {
            return;
        }
        now = tick.tick();
        Hull hull = ships.get(task.ship().ship());
        Person person = person(key.actor(), task.ship().ship());
        hull.stats.repairs++;
        sides[hull.side].repairs++;
        if (person != null) {
            person.stats.repairs++;
        }
    }

    @Override
    public void onLeaseGranted(ControlLease lease, ShipHandle ship, TickStamp tick) {
        if (!live || !ships.containsKey(ship.ship())) {
            return;
        }
        now = tick.tick();
        Person person = person(lease.actor(), ship.ship());
        if (person != null) {
            Role role;
            try {
                role = Role.valueOf(lease.role().path().toUpperCase(java.util.Locale.ROOT));
            } catch (IllegalArgumentException unknown) {
                role = Role.OTHER;
            }
            if (person.generatedName) {
                person.name = aiName(ship.ship(), role.name().toLowerCase(java.util.Locale.ROOT));
            }
            seats.put(lease.id(), new Occupancy(person, role, tick.tick()));
        }
    }

    @Override
    public void onLeaseEnded(ControlLease lease, LeaseEndReason reason, ShipHandle ship, TickStamp tick) {
        Occupancy held = seats.remove(lease.id());
        if (held != null && live) {
            held.person.roles.merge(held.role, Math.max(0, tick.tick() - held.since), Long::sum);
        }
    }

    public void freeze(long tick) {
        if (!live) {
            return;
        }
        actors.values().forEach(person -> alive(person.actor, false, tick));
        for (Occupancy seat : seats.values()) {
            seat.person.roles.merge(seat.role, Math.max(0, tick - seat.since), Long::sum);
        }
        seats.clear();
        for (Hull hull : ships.values()) {
            hull.stats.alive = Math.max(0, (hull.destroyedAt >= 0 ? hull.destroyedAt : tick) - liveSince);
            sides[hull.side].alive += hull.stats.alive;
        }
        live = false;
        now = tick;
        shots.clear();
    }

    public MatchResults snapshot(String definition, String outcome, String cause, int winner, long tick,
            MatchResults.Timings timings, MatchResults.TickStats ticks) {
        freeze(tick);
        List<MatchResults.ShipRow> hulls = ships.values().stream()
                .map(hull -> new MatchResults.ShipRow(hull.index,
                        hull.name, hull.side, hull.status.name(), hull.stats.snapshot())).toList();
        List<MatchResults.ActorRow> people = actors.values().stream().map(person -> {
            Hull hull = ships.get(person.ship);
            return new MatchResults.ActorRow(person.actor.value(), person.uuid, person.name, person.ai,
                    hull == null ? -1 : hull.index, hull == null ? -1 : hull.side,
                    person.stats.snapshot(), person.roles);
        }).toList();
        List<MatchResults.Award> awards = new ArrayList<>();
        for (boolean ai : new boolean[] {false, true}) {
            award(people, ai, false).ifPresent(awards::add);
            award(people, ai, true).ifPresent(awards::add);
        }
        return new MatchResults(Objects.requireNonNull(id, "match started"), definition, outcome, cause, winner,
                participants, hulls, people, List.of(new MatchResults.SideRow(0, sides[0].snapshot()),
                        new MatchResults.SideRow(1, sides[1].snapshot())), awards, timings, ticks);
    }

    private Optional<MatchResults.Award> award(List<MatchResults.ActorRow> people, boolean ai, boolean engineering) {
        int best = -1;
        Comparator<MatchResults.Totals> ranking = engineering ? Comparator.comparingInt(MatchResults.Totals::repairs)
                : Comparator.comparingInt(MatchResults.Totals::kills).thenComparingInt(MatchResults.Totals::assists)
                        .thenComparingLong(totals -> totals.shieldDealt() + totals.hullDealt());
        for (int i = 0; i < people.size(); i++) {
            var row = people.get(i);
            boolean performed = engineering ? row.totals().repairs() > 0
                    : row.totals().kills() + row.totals().assists() > 0
                            || row.totals().shieldDealt() + row.totals().hullDealt() > 0;
            if (row.ai() == ai && performed && (best < 0 || ranking.compare(row.totals(),
                    people.get(best).totals()) > 0)) {
                best = i;
            }
        }
        return best < 0 ? Optional.empty() : Optional.of(new MatchResults.Award(
                (ai ? "AI " : "Human ") + (engineering ? "Engineering MVP" : "Combat MVP"), best));
    }

    public MatchResults.Totals resultTotals(ActorKey actor) {
        Person held = actors.get(actor);
        return held == null ? MatchResults.Totals.zero() : held.stats.snapshot();
    }

    public int actorCount() {
        return actors.size();
    }

    public Optional<String> problem() {
        return problem.isEmpty() ? Optional.empty() : Optional.of(problem);
    }

    public void clear() {
        ships.clear();
        actors.clear();
        seats.clear();
        shots.clear();
        sides[0] = new Stats();
        sides[1] = new Stats();
        participants = List.of();
        id = null;
        live = false;
        problem = "";
    }

    private Person person(ActorKey actor, ShipKey ship) {
        if (!actors.containsKey(actor)) {
            registerActor(actor, Optional.empty(), aiName(ship, "crew"), true, ship);
            Person created = actors.get(actor);
            if (created != null) { created.generatedName = true; }
        }
        return actors.get(actor);
    }

    private String aiName(ShipKey ship, String role) {
        String name = ships.get(ship).name;
        // Bound the public fallback even when an integration gives the hull a long Unicode name.
        int end = name.offsetByCodePoints(0, Math.min(24, name.codePointCount(0, name.length())));
        return "AI " + role.replace('_', ' ') + " · " + name.substring(0, end);
    }

    private static final class Hull {
        final int index;
        final String name;
        final int side;
        final Stats stats = new Stats();
        final Map<ActorKey, Long> contributors = new LinkedHashMap<>();
        final Map<CauseKey, Credit> credits = new LinkedHashMap<>();
        ShipCombatStatus status = ShipCombatStatus.OPERATIONAL;
        boolean officialDecided;
        long destroyedAt = -1;

        Hull(int index, String name, int side) {
            this.index = index;
            this.name = name;
            this.side = side;
        }
    }

    private static final class Person {
        final ActorKey actor;
        final Optional<UUID> uuid;
        final boolean ai;
        final Stats stats = new Stats();
        final Map<Role, Long> roles = new EnumMap<>(Role.class);
        String name;
        ShipKey ship;
        long aliveSince = -1;
        boolean present = true;
        boolean generatedName;

        Person(ActorKey actor, Optional<UUID> uuid, String name, boolean ai, ShipKey ship) {
            this.actor = actor;
            this.uuid = uuid;
            this.name = name;
            this.ai = ai;
            this.ship = ship;
        }
    }

    private record Credit(ActorKey actor, ShipKey source, long tick, long hull, String cause) { }
    private record CauseKey(String cause, long tick, ShipKey source) { }
    private record ShotCredit(Family family, long tick) { }
    private record Occupancy(Person person, Role role, long since) { }

    private static final class Stats {
        long shieldDealt;
        long hullDealt;
        long shieldTaken;
        long hullTaken;
        int kills;
        int assists;
        int disables;
        int destructions;
        int repairs;
        long alive;
        final int[] shots = new int[Family.values().length];
        final int[] hits = new int[Family.values().length];

        void dealt(long shield, long hull) {
            shieldDealt = Math.addExact(shieldDealt, shield);
            hullDealt = Math.addExact(hullDealt, hull);
        }

        void taken(long shield, long hull) {
            shieldTaken = Math.addExact(shieldTaken, shield);
            hullTaken = Math.addExact(hullTaken, hull);
        }

        void shot(Family family, boolean hit) {
            if (hit) {
                hits[family.ordinal()]++;
            } else {
                shots[family.ordinal()]++;
            }
        }

        MatchResults.Totals snapshot() {
            List<MatchResults.WeaponCount> weapons = new ArrayList<>();
            for (Family family : Family.values()) {
                weapons.add(new MatchResults.WeaponCount(family, shots[family.ordinal()], hits[family.ordinal()]));
            }
            return new MatchResults.Totals(shieldDealt, hullDealt, shieldTaken, hullTaken, kills, assists, disables,
                    destructions, repairs, alive, weapons);
        }
    }
}
