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
