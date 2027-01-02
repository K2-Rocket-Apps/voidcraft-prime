# Alpha server operations

The [server operator kit](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/324)
uses `config/voidcraft-server.json` relative to the Fabric server directory. Create
the file before starting the server. Restart to apply changes. A missing file uses
the existing defaults and JVM properties. An invalid file stops startup with the
offending key and its accepted values.

```json
{
  "schema": 1,
  "profile": "production",
  "devCommands": false,
  "admin": {"permissionLevel": 3},
  "match": {"shipsPerSide": 1, "timeLimitSeconds": 900, "historyCount": 100},
  "arena": {
    "dimension": "voidcraft:space",
    "x": 40000, "y": 128, "z": 40000,
    "halfX": 256, "halfY": 128, "halfZ": 256,
    "spawnGap": 160, "edgeWarning": 32, "outOfBoundsSeconds": 10
  },
  "queue": {"minPlayers": 1, "maxPlayers": 32},
  "protection": {"unclaimed": "open"},
  "logging": {"level": "info"}
}
```

`schema` is required. All other settings are optional. Set `lobby` to an object
with `dimension`, `x`, `y`, and `z` to use a prepared lobby. The coordinates
are the player's feet. Provide a solid floor and two clear blocks above it.
The default destination is the overworld's shared spawn.

| Key | Default and allowed values |
|---|---|
| `profile`, `devCommands` | `production` or `development`. Developer commands default to `false`. |
| `admin.permissionLevel` | `3`. Accepts `3` or `4`. |
| `match.shipsPerSide` | `1` for two Endeavours. `2` adds a Strake to each side. |
| `match.timeLimitSeconds` | `900`, range `10..3600`. |
| `match.countdownSeconds` | `10`, range `1..120`. |
| `match.repairWindowSeconds`, `match.abandonSeconds` | Both `60`, range `1..3600`. |
| `match.resultsSeconds`, `match.resetWatchdogSeconds` | `30` and `10`, range `1..600`. |
| `match.stagingWatchdogSeconds` | `180`, range `1..3600`. |
| `match.historyCount` | `100`, range `1..1000` retained records. |
| `arena` | The example gives the defaults. Each half-extent accepts `48..768` blocks. The gap accepts `1..1536` metres. The warning accepts zero through one less than the smallest half-extent. The grace accepts `1..600` seconds. The complete arena must fit its dimension, world border and spawn layout. |
| `queue.minPlayers`, `queue.maxPlayers` | `1` and `32`. Capacity accepts `1..128`. The minimum must fit the queue and the configured fleet's seats. |
| `protection.unclaimed` | `open` allows hits by attributed attackers. `protected` requires a claim or match assignment for damage to be admitted. |
| `protection.claims` | Optional array of strings in `ship.<id>=<owner UUID>[,<ally UUID>...]` form. An explicit empty array clears the operator claims. Omit the key to use `<world>/voidcraft/damage-claims.txt`. |
| `shieldTuning`, `vs.worldResidency` | `standard` or `issue21`. VS world residency defaults to `true`. |
| `scenario.buildMutationsPerTick`, `scenario.keepWholeArena` | `16384` and `false`. The budget accepts positive 32-bit integers. |
| `scenario.buildMillisPerTick` | `15`: how many milliseconds of one tick a streamed hull's build (the Cosco, the Tempest, the Aeternum, a copied ship) may take before it leaves its next plan to the next tick; at least one plan goes in a tick. The same plans go in, in the same order. `0` to `1000`; `0` is no time budget. |
| `logging.level` | `trace`, `debug`, or `info` for the main Voidcraft and match loggers. Omit to inherit the server's logging configuration. |

File keys override the corresponding JVM properties and log each override at
startup. The existing properties remain available when the corresponding file
keys are omitted.

| File key or group | Legacy JVM property |
|---|---|
| `devCommands` | `voidcraft.devCommands` |
| `admin.permissionLevel` | `voidcraft.match.permissionLevel` |
| `match.historyCount` | `voidcraft.match.historyCount` |
| `arena.dimension/x/y/z` | `voidcraft.match.arena` |
| `arena.halfX/halfY/halfZ` | `voidcraft.match.arena.halfExtents` |
| `arena.spawnGap` | `voidcraft.match.arena.spawnGap` |
| `protection.unclaimed` | `voidcraft.damage.unclaimed` |
| `shieldTuning` | `voidcraft.shieldTuning` |
| `vs.worldResidency` | `voidcraft.vs.worldResidency` |
| `scenario.buildMutationsPerTick`, `scenario.keepWholeArena` | `voidcraft.scenario.buildMutationsPerTick`, `voidcraft.scenario.keepWholeArena` |
| `scenario.buildMillisPerTick` | `voidcraft.scenario.buildMillisPerTick` |

## Performance overlay

`/vctps on` shows it, `/vctps edit` arranges it and `/vctps` opens the dashboard, all on the client. No extra mod is
required. The server's TPS and tick time are public by default. To restrict them, start with
`-Dvoidcraft.tps.public=false`. Use `/vcadmin tps status` from the server console. Only operators and testers granted
`voidcraft.debug.tps` are sent what each system and each ship costs, and the ships' names. An explicit denial overrides
an inherited grant. See the [profiler reference](tps-profiler.md) for policy, usage and interpretation.

## Boot checks

Read the `Voidcraft server config`, `Voidcraft build identity`, and
`Voidcraft boot check` lines. The version includes the base version, unique
build number, and Git SHA. The login handshake can read the Fabric metadata
version through `VoidcraftBuildIdentity.current()`.

The dedicated server checks the active Valkyrien Skies ship load and unload
distances against the largest selectable roster hull. If load distance is
short, raise `shipLoadDistance` in the VS server configuration and keep
`shipUnloadDistance` at least that large. The heap check reads the server
JVM's maximum heap and recommends 5 GiB for the largest selectable roster.
These checks warn and allow the server to continue. A production profile
also warns loudly if developer commands are enabled.

An arena or lobby outside the loaded dimension's build limits or world
border stops startup. A configured lobby must have a solid floor and dry,
clear headroom. The match runtime additionally checks the spawn layout,
shipyard, reserved content, and crash-recovery sweep. Wait for
`match arena ready` before starting a match.

## Save failures

Every Voidcraft store under `<world>/voidcraft/` writes a staging file and
renames it over the old one through `FileReplace`. On Windows, a rename can be
refused for a few milliseconds while antivirus, the search indexer or a
backup or sync client holds the file. `FileReplace` retries such a refusal for
at most 31 ms in total. On Linux it does not retry, because a refused rename
there is a permission or disk fault.

A save that still fails never stops the server. The reactor and shield
persisters keep the ship's state dirty and retry it with a back-off. Every
other per-tick persister runs inside `PersistenceGuard`, which logs
`Voidcraft <state> could not be saved (failure N in a row)`, keeps the pending
state, and retries after 20, 40, 80, 160, 320 and then at most every 600
ticks. When a save succeeds after a failure, it logs `saved again`. If the
error repeats, check the disk space, the folder's permissions and any
antivirus exclusion for the world folder.

## Collision configuration

`config/voidcraft-collision.properties` holds the collision gates, caps and the joule-to-EU calibration (Issue #660;
reference in [`collisions.md`](collisions.md)). It is optional. **Without it crash damage is on:** every implemented
gate, both dimensions and a default calibration. Read the `Collisions:` line at boot (logger `voidcraft/collision`): it
says whether collisions are `ON` or `OFF`, which gates are on, whether a calibration is present, and why. An unreadable,
corrupt, oversized or newer-version file, an unknown key, a value above a ceiling, or a gate turned on before its
behaviour exists turns collisions **off** and says so; the server keeps running. `-Dvoidcraft.collision=off` switches
collisions off for the run whatever the file says.

| Key | Default and allowed values |
|---|---|
| `version` | `1`. A newer number refuses the file. |
| `gate.<name>` | `true` for `shipTerrainDamage`, `shipShipDamage`, `kineticShields`, `scrapeDamage`, `structuralShock` and `crewEffects`; set `false` to turn one off. `false` for `terrainDeformation`, `shieldOnShield` and `collisionVfx`, where `true` is refused until the behaviour exists. |
| `dimension.overworld`, `dimension.space` | `true`. No other dimension ever has collisions. |
| `caps.max_joules_per_episode`, `caps.max_cells_per_patch`, `caps.max_pending_per_ship`, `caps.max_pending_server`, `caps.max_impact_speed` | Placeholders, bounded by fixed ceilings. |
| `calibration.version`, `calibration.eu_per_rate`, `calibration.joules_per_rate`, `calibration.max_eu` | Version 1: 1 EU for every 1,000 J, at most 1,000,000,000 EU. Give the first three together or none. One EU never equals one joule. |

A Fleet Battle match does not turn these gates off yet: a match ship takes crash damage from the ground, and from a
ship of the other side unless the server runs with `-Dvoidcraft.match.ramming=off`. `/voidcraftdev collision config`
shows the effective values and where each came from, and `... config reload` re-reads the file.

## Planet transitions

Issue #41 ([ADR-0170](decisions/0170-production-planet-handoff.md)): a pilot asks to enter or leave the orbit of
Earth, Luna or Mars from a Helm console (`/helm orbit`), and the server decides. `config/voidcraft-planets.properties` is optional:

| Key | Default | Meaning |
|---|---|---|
| `enabled` | `true` | Admit requests. `false` (or `-Dvoidcraft.planets=off`) refuses them all by name; a transfer the last run left unresolved still recovers. |
| `autobind` | `true` | On the first tick Earth's frame is known, bind Earth to the Overworld, and Luna and Mars to their own surface worlds, once each. A binding is frozen when made (ADR-0163 D1). |

`/vcadmin planet status` shows the journal, the transfer in flight, the queue, the last answers with their refusals,
the switches and where they came from, and the measured costs; `/vcadmin planet compat <ship>` shows how each
system's state would cross for one ship. Both are read only. A quarantined transfer (ADR-0163 D5) keeps the world
closed until an operator resolves it by hand; nothing here unquarantines.

## Run a match

All `/vcadmin` subcommands use `voidcraft.admin.operator` with vanilla
operator level 3 by default. A Fabric permissions integration can grant or
deny that node explicitly. The console can run the commands by omitting
the slash.

1. Run `/vcadmin arena check` and `/vcadmin match status`.
2. Move players to the queue with `/vcadmin player move <player> queue`.
   Review the order with `/vcadmin queue list`.
3. Run `/vcadmin match start`. The server boards connected queued players in
   order, up to the selected fleet's seats. Use an empty queue for a headless
   rehearsal. Optionally pass `<shipsPerSide> [timeLimitSeconds]`.
4. The server stages the fleet, counts down, runs the battle, shows the
   result, and resets the arena. Check the status for the next match.

| Command | Effect |
|---|---|
| `/vcadmin match extend <seconds>` | Extends a LIVE match up to a total of 3600 seconds. |
| `/vcadmin match abort` | Ends the active match and runs its reset. |
| `/vcadmin queue clear` | Clears the waiting roster. |
| `/vcadmin player move <player> lobby` | Moves an online player to the lobby and removes their queue entry. |
| `/vcadmin player kick-from-match <player>` | Removes the participant, restores their saved match state, and attempts to move them to the lobby. |
| `/vcadmin inspect ship <id> condition` | Shows health, damage-control tasks, and unpowered components. |
| `/vcadmin inspect ship <id> flight` | Shows Helm, propulsion and body state. |
| `/vcadmin inspect ship <id> power` | Shows power networks and isolated equipment. |

Use the stable numeric ship ID from tab completion for inspection and for
`protection.claims`. The existing `/vcmatch` remains available at the configured
vanilla operator level. Player-facing matchmaking and party UX are tracked in
[Issue #322](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/322).

## Match health

Filter the server log for `event=match_state` to follow transitions and for
`match_health` to retrieve the single final JSON summary. The summary and
the corresponding record under `<world>/voidcraft/matches/` share the match
ID, outcome, timing, and health fields. They include setup and reset durations,
LIVE tick p50, p95, p99 and maximum, the count of vanilla `Can't keep up`
warnings during the match, the player count, and any leftovers found during reset.
Durations and tick samples are in nanoseconds. The match runtime takes samples
without logging individual ticks.

Run `scripts/dedicated-server-smoke.sh` to verify boot checks with a config
file. Run `scripts/match-loop-smoke.sh` to exercise two full matches with
developer commands disabled and compare each summary to its archive record.
