# ADR-0208. The Captain's second console, and the light table

Accepted for #1120. Extends ADR-0061 and ADR-0084, and changes neither.

## Decision

The Captain's console has two layouts of one screen. The first, `CaptainConsoleScreen`, is what
ADR-0061 and ADR-0084 describe. It is unchanged and stays the default. The second,
`CaptainHoloScreen`, is the same screen in the holo consoles' cut glass: it extends the first, so the
server feed, the modes, the camera, the deck cut, the Viewer, the crew page, the warp panel, the drone
keys and the involuntary transport key are one piece of code. Only where things go, how they are
drawn and the key row are its own. H changes from one to the other and is remembered for the
session; `-Dvoidcraft.captain.layout=holo` opens the second from the start.

**The light table is shared.** `LightTable` stands a ship, solid and lit, on a ring of light. It is
handed a camera, a hull already on the GPU and the ship's systems and shield faces as the server sent
them, and it draws those and nothing of its own. Any console that stands a ship on a table uses it;
only the accent colour is a console's own. When one of its shaders did not load, the caller keeps
ADR-0084's first hologram.

**Every effect has a cause.** She rises out of the table when the console opens. The table turns to
the alert's colour while the ship's condition is WARNING or worse, and back when it clears. A wave
runs out across it when a condition gets worse, and a hit crosses the shield from the face it struck.
Reduced motion stands her there at once and stops the turning, the sweep and the breathing. Reduced
flash holds the light steady.

## The Sensors page says what she is fitted with

`SensorFitReport` reads the ship's own component rows and names every sensor fitted, what it finds,
and why one is not working: destroyed, off line, too damaged or unpowered. The least healths are the
server's (`SensorFitRulesTest` holds the two tables together). A ship with no working array reads
Blind, never "0 contacts", because nothing seen and nothing looking are different facts. Where the
server cut the component list short the page says the list is short and does not call her blind.

The Captain's seat is not sent the sensors' modes, their heat, or the other stations' own feeds, and
this decision does not widen that. The page says the modes are not sent here. The station lines on
the Overview come from the whole-ship feed the seat already has, or read No report.

## Consequences

- The second layout is laid out in framebuffer dots, so it keeps its proportions at every GUI scale.
  The labels pinned to the ship follow that size too; on the first console they keep the font's own.
- Both layouts answer the mouse, keyboard and gamepad through the same code.
- A change to what the Captain may see or do is made once and reaches both.
- No packet, permission or server rule changed. Lumen gains nothing: the screen shows no reading the
  seat did not already have, and has no new order.
