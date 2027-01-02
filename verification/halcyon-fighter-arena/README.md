# The Halcyon fighter in the real game

`python3 verification/halcyon-fighter-arena/run.py --out <dir>` starts a real development client under Xvfb (`:87`),
runs `/voidcraftdev scenario halcyon-fighter`, and flies it. `FighterTour.java.txt` decides what a pilot would do;
`run.py` does it with real X11 key presses and mouse movement (XTest), so the whole path from the mouse is used. With
`--pad` the same pilot flies through the controller code, fed by the filming controller (`PadFilm`) because no real one
is attached. It films each part, records the game's own sound and puts it under the picture (`<part>-sound.mp4`), and
writes what was measured to `summary.txt`.

`--parts "name:style:cameras:ACTIVITY:seconds ..."` picks what is flown: style 1 to 3, how many times V is pressed, and
`RINGS`, `ROOKIE`, `VETERAN`, `ACE` or `WAVES`.

It copies the tour into the client's sources for the run and takes it out again. Run nothing else under Gradle
meanwhile. Needs Xvfb, ffmpeg and the X11 and XTest libraries; Linux only (the mod itself has nothing that depends on the system).

What it proves: she can be seated, flown and fought in every style; the drawn flight stays with the server's (`told`
beside `speed`); how far the real hull is from where she is drawn (`hullOff`). What it does not: the frame rate. The
picture is drawn in software here. Whether she feels right is for a person with a mouse.
