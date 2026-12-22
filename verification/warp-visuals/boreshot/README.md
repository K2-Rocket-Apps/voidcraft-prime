# Boreshot: the numbers the warp conductor is held to

`conductor.js` and `outside.js` are two files of the Boreshot prototype, as it was approved (only blanks at the ends of
lines were taken out). They turn a stage and a time into every number the picture is drawn from. The game does the same
in `WarpConductor` (inside the ship) and `WarpOutsideConductor` (someone watching from space).

`golden-inside.txt` and `golden-outside.txt` hold what the JavaScript itself answers for 104 and 52 frames.
`WarpConductorTest` and `WarpOutsideConductorTest` compare the Java with them. To write them again, or only to check
that they still match the JavaScript (Node 22):

```bash
node verification/warp-visuals/boreshot/golden.mjs
node verification/warp-visuals/boreshot/golden.mjs --check
```

The numbers do not say how the effect looks: that is judged from pictures of a real client.
