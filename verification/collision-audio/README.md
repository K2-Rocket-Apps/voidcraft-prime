# Client collision evidence

The Linux Xvfb run uses a real Minecraft client, subtitles on, and OpenAL's null output. The
[log extract](client.log.txt) records sound-manager submissions, not a listening test.

```sh
ALSOFT_DRIVERS=null LIBGL_ALWAYS_SOFTWARE=1 COLLISION_AUDIO_PROBE=1 COLLISION_CLIENT=1 COLLISION_REPEATS=1 scripts/collision-range-smoke.sh d5-crew-endeavour-40 c9-slide-stone-12
python3 scripts/collision-audio-judge.py verification/collision-audio/client.log.txt
python3 scripts/render-collision-sounds.py --verify
```

The Endeavour impact, personal jolt and slide are server outcomes. The development-only probe reuses
the first disclosed ship and anchor ten client ticks later. It round-trips 100 inputs through the event
codec and feeds the real client sound path. Generation 9223372036854775807 identifies those inputs.
This exercises bump, shield and gear selection without requiring the future kinetic shield (#672)
or landing gear (#665) simulation. No probe input reaches the server.

Four clusters yielded six one-shots including the last, severe, contact. The gate dropped 96 events.
The JVM Sound engine thread used 9.409 ms CPU over the following 1,053.7 ms, including unrelated
audio work in that interval. The sample excludes native mixer CPU. The integration test compares
the full block map and ledger on every commit tick with and without draining presentation events.

The [post-review repeat](repeat.log.txt) admitted the same four clusters and six one-shots. The two
scrapes stopped after 20 and 23 ticks. The sound thread used 3.971 ms CPU in 871.9 ms. The post-damper
jolt of 17.92 m/s yielded 2.150 degrees of camera motion at full intensity. Both extracts can be
checked independently with the same audio judge.
