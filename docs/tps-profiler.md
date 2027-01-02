# In-game server tick diagnostics

Use this while flying to spot a slow tick, check which system used time, and compare ship costs.
The display starts hidden on each connection. No external profiler or developer flag is needed.

| Control | Result |
| --- | --- |
| `/vctps on`, `/vctps off` | Show the saved layout or close the subscription. |
| `/vctps status`, `/vctps graph` | Show the latest status or switch on the expanded display. |
| `/vctps edit` | Drag the panel, snap near an edge, nudge with arrows or choose a corner. Change size, opacity, row count, span and compact mode. Apply saves the preview. Escape cancels. |
| `/vctps` or `/vctps details` | Open the non-pausing dashboard. Switch between TPS, systems, ships and phases. Select a system to rank ships, or a ship to rank systems. Hover for call counts, active ticks and phases. |
| `/vcadmin tps status` | Print a server-side reading and the public setting. |
| `/vcadmin tps systems`, `ships`, `phases`, `ship <id>` | Open the corresponding dashboard. Testers with only the debug grant use `/vcprofile` and the same subcommands. |

Both performance keys in Controls start unbound. F1 hides the gameplay HUD. Display preferences
are versioned in `config/voidcraft-tps.txt` on the client. No server identities or samples persist.
On invalid settings the client falls back to compact mode at the top right.

## Reading a spike

- The cyan series shows actual completed ticks per second. The header also gives 5 and 60 s
  rates. Each uses monotonic elapsed time, including a tick that crosses the window boundary.
  A stall lowers TPS. A catch-up burst can exceed 20. The clock still counts server ticks if
  the simulation solves less frequently. The details show solves and server ticks separately.
- Gold shows mean work milliseconds for the interval, with a 50 ms guide. Orange marks its
  peak tick, green the selected work. The scale tops out at 100 ms. The summary reports the
  exact interval peak, server-relative tick number and count exceeding 50 ms. Header MSPT is
  the last completed tick. Quantiles and max are exact over the most recent minute, capped
  at 1,200 samples. System rows show mean and peak ms per tick, followed by the fraction of
  the nominal 50 ms budget. Hover for the fraction of the measured wall time.
- Display spans of 10, 60 and 300 s use server timestamps. Missing intervals leave gaps.
  Freeze holds the current page and chart together. Changing views or requesting a different
  server page starts a fresh history. A stale feed is flagged after 3 s. Expiry at 12 s or
  loss of permission clears even a frozen view.
- A ship number is an opaque profiler alias. It follows the same ship incarnation through
  consecutive active intervals. A reactivated or replaced ship may receive a different number.
  Ships includes up to 256 tracked vessels, 12 rows per network page, plus overflow time.
  Systems that did no work still appear. Page forward to see quieter systems.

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
| Small (one system, one ship) | 156 |
| 30 systems, 8 ships, 20 ticks | 817 |
| The same with a ship focused (30 systems) | 996 |
| 85 systems, 32 ships, 64 ticks, a 40-system focus | 2,588 |
| Widest legal frame | 5,888 |
| Arithmetic bound / channel limit | 8,264 / 8,448 |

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

MSPT is the existing server tick meter from the start of Voidcraft's START callback to its
END callback's final meter read. Server pacing sleep, callbacks outside these boundaries,
the profiler's post-read delivery, asynchronous workers and the VS solver's own thread time
are excluded. CPU is optional, GC is JVM-wide. Both can overlap wall time. Neither is added to it.

Each tick's wall time splits into Minecraft, Voidcraft and other, and they add up exactly.
Minecraft is the time outside Voidcraft's callbacks between START and END: vanilla's own
work and other mods, except wrapped publishers measured separately. Voidcraft is its measured
work markers. Other is the remainder, including measurement overhead and unclassified gates.
Voidcraft splits again into ships and shared, exactly: shared is indivisible cross-ship work
and global driver setup. The last 64 ticks are sent raw, one wall, Minecraft and Voidcraft
time each, and the overlay graphs them unsmoothed.

Work markers in `VoidcraftBootstrap` follow P0-P10, including slow-clock gates, persistence
and replication. Existing flight, helm, propulsion, shield, sensor and damage loops carry the
current ship. Nested scopes pause the parent, and a scope allocates nothing. Listed rows are
rounded down to microseconds, so a list never sums to more than its total. A focused system's
total includes its shared work, which the focus states, so its ship rows plus shared make that
total.

See [coverage and verification](../verification/tps-profiler/README.md).
