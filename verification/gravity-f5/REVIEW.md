# Independent review, issue #742

A separate agent context reviewed the production diff and tests read-only. This was a same-family review,
not a cross-model review. It did not run Gradle or control the live client.

## Finding and correction

**P2: local F5 phaser muzzle used the old world pose.** The corrected avatar mesh followed ship feet and
orientation, but the independent visual beam-origin reconstruction still used the simulated entity base and
world body/head angles. An inverted ship could separate the beam from the gun by metres.

Correction: `CrewGravityAvatar.pose` selects the same local F5 pose outside the bounded model stack.
`PersonalWeaponAnimation` uses its local angles for that selected hold, and `PersonalWeaponClient.muzzleOf`
passes the model-space muzzle through `ShipSpaceMotion.playerModelPoint`: vanilla model origin/scale, local
body yaw, ship quaternion, real render feet and deck-relative crouch offset. First-person, remote, unheld,
secondary-pass and chase paths keep their existing behavior; the authoritative firing ray is unchanged.

`HeldPlayerModelPointTest` was red before this helper existed, then passed with the 38-test focused selection,
source/bytecode architecture checks and format gate. The real-client observer additionally compares the
actually posed equipment's model-space muzzle through its live draw matrix with `muzzleOf` outside the scope.
The verification README records whether that runtime assertion completed.

Execution follow-up: the 36-stage actual-client matrix passed the model and equipment assertions, including
the scoped phaser muzzle correction. Three further real-physics perspectives passed at measured 30.681–46.055
m/s. The existing Helm/seated chase fixture then passed all eight camera cases after giving the hidden test
window logical input focus; both client-free dedicated-server boots passed. Raw evidence is linked in the README.

## Additional checks and follow-up

The reviewer confirmed by inspection: front inversion precedes ship rotation; the origin and crouch algebra
agree; the correction lives inside vanilla's model push/pop; scope restoration uses `finally`; no entity fields
are mutated; server release gates presentation immediately; Helm and seated chase retain priority.

The reviewer identified the original test-only camera wrapper and missing published-inverse-view, steep-pitch
and equipment observations. The camera tests now exercise the same `cameraRotation`, `viewLook` and
`cameraOffset` used by production. The client matrix was expanded to inspect the actual inverse-view matrix,
90/180-degree pitch, crouch/armor/phaser layers, auxiliary camera setup and release before another travel tick.
Direct local torso yaw is an explicit documented presentation choice. Inventory preview isolation was inspected
through the LevelRenderer-only scope; no dedicated inventory UI capture is claimed.

After rebasing onto `develop` at `2bef40a08` on 2026-11-26, the same independent context reviewed the final
production diff again and found no new concrete issues. It confirmed the merged PR #735 picking paths,
deck/membership/server validation and later warp carry/release guards remain unchanged. Runtime and build
claims remain dependent on the execution evidence, not this review.

The final build exposed two inventory failures for the new mixins. The inventory was regenerated with exact
keep rules, its count updated from 84 to 86, and explicit assertions added for both classes. The reviewer checked
this follow-up and confirmed it adds no broad exclusions and preserves inventory equality/completeness and the
rename-only posture. All six inventory tests then passed in the final 48-test selection.
