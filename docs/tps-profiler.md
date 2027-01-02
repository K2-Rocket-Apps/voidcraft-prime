# The performance overlay

See what the server spends each tick on while you play: how much is Minecraft, how much is each Voidcraft system
(power, ship collisions, sensors and every other one), and how much each ship costs, in milliseconds. A tick has
50 ms. When the server needs longer than that, the game slows down.

Turn it on with `/vctps on`. It stays on for the next session until you turn it off.

| Command | What it does |
| --- | --- |
| `/vctps on`, `off`, `toggle` | Show or hide the overlay. |
| `/vctps edit` | Arrange the overlay (below). |
| `/vctps` | Open the dashboard (below). `/vctps details` is the same. |
| `/vctps show <part>`, `hide <part>` | One part on or off: `rate`, `budget`, `graph`, `systems`, `ships`, `stats`. |
| `/vctps reset` | Back to the first layout. |
| `/vctps status` | One line in chat. |
| `/vcadmin tps systems`, `ships`, `phases`, `ship <id>` | Open the dashboard there. `/vcadmin tps status` prints the server's own reading. Testers with only the debug grant use `/vcprofile` and the same words. |

Two keys in Controls, both unbound at first, show or hide the overlay and edit it. F1 hides it with the rest of the
HUD, and it makes way for the F3 screen.

## What the overlay shows

| Part | What it is |
| --- | --- |
| TPS and tick time | Ticks in the last second, and how long one takes. White is healthy. Amber is under 19 TPS or over 40 ms, red under 15 TPS or over 50 ms. |
| Tick budget | The 50 ms as one bar: green is Minecraft, blue is Voidcraft, the rest is free. Under it, each in ms and as a percent of the tick. Minecraft includes Valkyrien Skies and other mods. |
| Tick graph | One bar per tick, newest at the right, in the same two colours. A tick over 50 ms has a red cap. When there are more ticks than room, each bar is the worst of its group, so a spike always shows. A spike taller than the graph is cut off at the top, so that it does not flatten the rest. |
| Systems | The costliest groups of systems, such as power and heat, ship collisions or sensors. Ungrouped, the costliest single systems. Pinned ones come first. "Everything else" is the Voidcraft time not listed, so the list adds up to the blue line. |
| Ships | The costliest ships by name, and, when asked for, what each spends most on. |
| Details | Typical tick, the slowest 5%, the worst, how many took over 50 ms, CPU time and Java cleanup, over the last minute. |

Figures are averaged over about three seconds so they can be read. The graph is never averaged.

## Arranging it

`/vctps edit` shows the real overlay over the game. Drag it anywhere. It snaps to the edges and to the middle of the
screen. Pull a corner or scroll over it to size it. The arrow keys move it one pixel, ten with Shift. The card beside
it switches each part on or off and sets how many systems and ships are listed, how many seconds the graph holds, how
dark the background is (down to none), whether values are ms, a percent of the tick or both, and whether systems are
listed one by one or in groups. Changes show at once. Done keeps them. Escape puts everything back.

The layout is saved on the client in `config/voidcraft-tps.txt`. A layout from the earlier version keeps its place,
size and background. A file that cannot be read is ignored, and the first layout is used.

## The dashboard

`/vctps` opens the whole tick on one page. The game keeps running behind it.

- **Systems** lists groups at the left and systems at the right, idle ones too. Click a system to see which ships it
  ran for. Hover for how often it runs. Click the pin beside a system to keep it on the overlay at all times.
- **Ships** lists the ships. Click one to see every system that ran for her.
- **Phases** lists the steps of one tick in the order they run.
- Point at the graph to read one tick. **Freeze** holds the page while you look.

A system's own time can be more than its ships' together: work that serves every ship at once is listed as "Not for one
ship".

## Access and limits

The default public feed carries the summary only: rate, tick timings and aggregate interval
statistics, with no ship, system, phase or count. Set `-Dvoidcraft.tps.public=false` on the
server to restrict it. The overview requires the configured operator level (3 or 4),
`voidcraft.admin.operator`, or `voidcraft.debug.tps`. An explicit denial on either permission
wins. The scoped grant does not grant match control. The server checks every subscription and
publication. Changing dimensions, disconnecting or stopping clears the subscription. The
client renews at 4 s intervals. The server accepts up to 128 subscribers.

A client that asks for the overview and is refused falls back to the summary by itself, keeps
what it already shows, and asks again every 30 s and whenever the overlay is turned on again.

Use matching client and server builds. The versioned `voidcraft:tps_v2` channel takes a request
of at most 13 bytes (view, focus kind, focus id, request id) and sends one frame at most once
per second. Every field is checked on both sides; a frame of another version, an unknown value,
a non-canonical varint, a truncated frame or trailing bytes is refused whole.

A summary frame is 57 bytes. An overview carries every system that did work, the 32 costliest
ships by name with their three costliest systems, the remaining ships as one count and one
time, the eleven phases, the interval's ticks (up to 64) and an optional focus on one ship or
one system. Measured, excluding transport framing:

| Overview | Bytes |
| --- | --- |
| Small (one system, one ship) | 162 |
| 30 systems, 8 ships, 20 ticks | 838 |
| The same with a ship focused (30 systems) | 1,017 |
| 85 systems, 32 ships, 64 ticks, a 40-system focus | 2,682 |
| Widest legal frame | 6,213 |
| Arithmetic bound / channel limit | 8,589 / 8,773 |

`ProfileWireTest` proves the widest frame and the bound fit the limit. At one frame a second a
typical overview is about 1 KB/s, well inside ADR-0003's 8 KiB/s per-observer stream mean; the
widest stays under it too. This is an operator's UI query with its own bound rather than a
stream class.

Ship names travel only in the overview. A name is the ship's own name, made readable from its
slug (`voidcraft-spawn-3` reads "Spawn 3"), resolved only when a frame is published and only
for the ships in it. It is at most 32 UTF-8 bytes, cut at a character boundary, with control,
formatting and invisible characters and section-sign codes removed. Two ships with one name
carry their alias ("Strake 2"); a ship with no name is shown as "Ship 3". No coordinates, player
data, world identifiers or ship keys cross this channel. A separate `voidcraft:tps_open_v2`
message opens an operator's dashboard on a tab and, for `ship <id>`, on that ship. Application
code reads only the aggregate query. Gameplay does not consume timings.

## Measurement boundary

The profiler's tick is the server's whole tick: from the first instruction of
`MinecraftServer.tickServer` to its last, so it takes in Valkyrien Skies 2's work at the head
of the tick (before Voidcraft's START callback) and at its tail (after the END callback).
`VsTickWeaver`, the plugin of `voidcraft.engine-tick.mixins.json`, marks those edges and puts
a mark either side of each call to VS2's four server-tick hooks once every mod's mixins are in
the class, whatever order they were applied in: `MixinMinecraftServer.preTick` (head of
`tickServer`), `preConnectionTick` (in `tickChildren`, before the network tick), `postTick`
(tail of `tickServer`) and `MixinServerLevel.postTick` (tail of each level's tick).
`VsTickWeavingTest` checks the weaving and the pinned jar's hooks, and
`EngineTickMarksRegistrationTest` (`registryTest`) the real weave.

The existing server tick meter, START to END, is unchanged, and the slow tick log, admission,
scenario budgets and server status read it as before. Only the profiler's wall is widened.
CPU and GC still come from that meter, START to END, so the engine's work at the edges adds to
the wall and not to CPU. Server pacing sleep between ticks, the profiler's post-read delivery,
asynchronous workers and VS2's physics thread are excluded. CPU is optional, GC is JVM-wide.
Both can overlap wall time. Neither is added to it.

Each tick's wall time splits into Minecraft, Valkyrien Skies 2, Voidcraft and other, and they
add up exactly. VS2 is the time inside its four hooks, but for Voidcraft's own work they call.
That work is Voidcraft's, as the *Ship engine* system (family *Engine*): `VsShipAdapter`'s
ship-load and tick-end listeners, `VsTeleportDragMixin`, `VsDepartureWatchMixin` and
`VsShipDeltaFanOutMixin`'s encoder reset. Time is counted once: nested engine calls count as
one, and Voidcraft's work inside them pauses them. Minecraft is the rest of the tick outside
Voidcraft's callbacks: vanilla's own work and other mods, except wrapped publishers measured
separately. VS2 mixins that change vanilla code rather than call a hook (collision, chunk
loading, entity tracking, `MinecraftPlayerIdentityMixin` and the like) are inside vanilla's
methods and stay Minecraft's. Voidcraft is its measured work markers. Other
is the remainder, including measurement overhead and unclassified gates. Voidcraft splits
again into ships and shared, exactly: shared is indivisible cross-ship work and global driver
setup. The last 64 ticks are sent raw, one wall, Minecraft, VS2 and Voidcraft time each, and
the overlay graphs them unsmoothed. Each part's share of the TPS is 20 times its milliseconds
over 50; the TPS without a part is 1000 over the tick less that part, at most 20.

If a hook is not found (a VS2 version that moved or renamed it), the plugin leaves the
class as it was and logs one warning on `voidcraft/profile`: VS2 then reads 0, its time falls
into Minecraft, and without the tick's edges the profiler's wall is START to END, as before.
A tick whose engine call did not end is dropped. Off, an engine mark is a volatile write, a
volatile read and a call that returns at once, with no clock read and nothing allocated; the
tick's edges read the clock once each, as the meter does.

Work markers in `VoidcraftBootstrap` follow P0-P10, including slow-clock gates, persistence
and replication. Existing flight, helm, propulsion, shield, sensor and damage loops carry the
current ship. Nested scopes pause the parent, and a scope allocates nothing. Listed rows are
rounded down to microseconds, so a list never sums to more than its total. A focused system's
total includes its shared work, which the focus states, so its ship rows plus shared make that
total.

See [coverage and verification](../verification/tps-profiler/README.md).
