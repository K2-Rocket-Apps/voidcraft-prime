# The Captain's console, in a real client

`playtest.ps1` starts a development client in a fresh run directory, stages the Endeavour with
`/voidcraftdev scenario fleet ship endeavour 3`, sits the player at her Captain's console by right-clicking it, and
works the console from a list of steps, photographing it as it goes. It is evidence tooling, not a gate, and nothing
here ships: `playtest.init.gradle` compiles `CaptainPlaytest.java.txt` beside the mod for that one run.

```powershell
# The second console (ADR-0208's ship on the light table), every page, hurt and whole.
verification\captain-holo\playtest.ps1
# The first console, the same steps.
verification\captain-holo\playtest.ps1 -Layout classic
# Reduced motion and steady flashes.
verification\captain-holo\playtest.ps1 -Reduced
# Steady flashes alone: the ship still turns, and a fallen shield face and the alert light hold still.
verification\captain-holo\playtest.ps1 -ReducedFlash
```

Needs Windows, PowerShell 7, and `JAVA_HOME` at a Java 17 JDK. The pictures are in `run\captain-<id>\screenshots`; the
script fails when one is missing or empty.

With `-Live` the client stays open after its steps and runs each `next.txt` dropped into the run directory. To look at a
shader change without starting over, copy the shader into `build\resources\client\assets\voidcraft\shaders\core` and give
it a `next.txt` of `reload`, `sit` and `shot name`. `CaptainPlaytest`'s own comment lists every step.

## What the pictures prove, and what they do not

Every figure and mark is the server's answer: the hits, hull damage and scram are developer commands a server operator
can type, and the console is told of them as it is told of anything. They do not prove frame times, other graphics
cards, or how the console feels to use with a mouse or a controller.
