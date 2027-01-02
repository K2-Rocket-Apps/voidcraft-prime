# Transporter beam rig

Evidence tooling for the transporter beam's look (#1114), not a gate. It runs a real development client and holds any
moment of a transport still, so that a change to a shader can be seen at once.

```
python verification/transporter-beam/rig.py start            # JDK 17 and a display; about three minutes
python verification/transporter-beam/rig.py do "cam -1 -58.7 3.4 170 4" "at 24" "shot leaving"
python verification/transporter-beam/rig.py shaders          # after editing a transporter_* shader: no restart
python verification/transporter-beam/rig.py stop             # closes that client and takes the rig out of the tree
```

Pictures go to `run/transporter-beam-rig/screenshots/`. The commands are listed at `TransporterBeamRig.run`. Run nothing
else under Gradle in the same checkout while it is in.

What is synthetic:

- `at`, `play` and `cut` make the `TransportScene` themselves. The film, the painter, the shaders, the light layer and the
  dissolving body are the shipped code.
- `event` hands the server's own cycle events to `TransportEffects`, which makes the scenes. Only the server is missing.

`start` also puts in the same-ship witness (`verification/transporter-same-ship`), so that a transport run by the server
aboard a real ship can be driven with its requests in `run/transporter-beam-rig/tss-requests.txt`.
