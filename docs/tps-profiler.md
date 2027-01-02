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

The default public feed contains rate, timings and aggregate interval statistics only. Set
`-Dvoidcraft.tps.public=false` on the server to restrict it. All details require the configured
operator level (3 or 4), `voidcraft.admin.operator`, or `voidcraft.debug.tps`. An explicit denial
on either permission wins. The scoped grant does not grant match control. The server checks
every subscription and publication. Changing dimensions, disconnecting or stopping clears
the subscription. The client renews at 4 s intervals. The server accepts up to 128 subscribers.

Use matching client and server builds for detailed timing. Far hulls, remote terrain and the
far-hull gallery append three system IDs. Existing IDs retain their meanings. An older client
rejects a detail page containing one of the new IDs and may display a stale feed until updated.

The versioned `voidcraft:tps_v1` channel takes an 11-byte request and sends one selected
page at most once per second. Public data uses 114 bytes. A 12-row detail frame uses 464 bytes
or less, excluding transport framing. No coordinates, player data, world identifiers or ship
keys cross this channel. A separate `voidcraft:tps_open_v1` message opens an operator view.
Application code reads only the aggregate query. Gameplay does not consume timings.

## Measurement boundary

MSPT is the existing server tick meter from the start of Voidcraft's START callback to its
END callback's final meter read. Server pacing sleep, callbacks outside these boundaries,
the profiler's post-read delivery, asynchronous workers and the VS solver's own thread time
are excluded. CPU is optional, GC is JVM-wide. Both can overlap wall time. Neither is added to it.

Work markers in `VoidcraftBootstrap` follow P0-P10, including slow-clock gates, persistence
and replication. Existing flight, helm, propulsion, shield, sensor and damage loops carry the
current ship. Nested scopes pause the parent. Shared includes indivisible cross-ship work
and global driver setup. Outside includes vanilla work and other callbacks between START
and END, except wrapped publishers measured separately. Other is the remaining callback
time, including measurement overhead and unclassified gates. Round-off is in microseconds.
A selected system's total includes shared work, so its ship rows need not sum to that total.

See [coverage and verification](../verification/tps-profiler/README.md).
