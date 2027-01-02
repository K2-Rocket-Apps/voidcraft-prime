# The swivel engine in a real client

`python3 verification/swivel-engine/run.py` flies `/voidcraftdev scenario swivel` (ADR-0197) in a real development client
with real keyboard and mouse events and films it. It copies `SwivelTour.java.txt` into the client for the run and takes
it out again. Run nothing else under Gradle meanwhile.

| Film | What it shows |
|---|---|
| `stern` | Her stern engines while every key is held in turn |
| `flank` | The same beside an engine on her side |
| `flight` | The chase view: ahead, hard turns, a climb, a stop |
| `compare` | The same stick in the prototype and in the ordinary Endeavour: ahead, a turn, All Stop |

`summary.txt` holds her speed, how much of it is sideways, and her bow, twice a second. `steps.txt` says when each key was
held. The films prove how it looks and that the keys work. They are drawn by a software renderer, so they say nothing
about frame rate; the numbers in the ADR are `SwivelScenarioTest`'s.
