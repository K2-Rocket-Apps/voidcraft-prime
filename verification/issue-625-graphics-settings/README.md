# Issue #625 graphics evidence

These are development-client observations on Windows 11 with Java 17 on 2026-11-10. They do not qualify every GPU,
shader pack, or effect in the parent epic. The owner authorized integrating working renderer controls from the
follow-up areas while implementing this issue; the follow-up issues retain their broader qualification scope.

## Menu and persistence

`python scripts/lumen-ui-smoke.py --phases menu,world --sections GRAPHICS --out build/reports/issue-625-final-review-witness`
ran the real Minecraft client and font. The title-screen Graphics page was audited at 1920×1080 GUI scales 2, 3, and 4,
and 1280×720 scale 2. At every size the witness reached every navigation entry with Tab and clicked it. It changed
all eight numeric controls using the keyboard, checked focus after each change, selected Custom, and verified the
profile after a client restart. The in-world pause-menu Graphics page was audited at 1920×1080 scales 3 and 4 and
1280×720 scale 2. [The report](evidence/menu-report.txt) records each assertion; representative frames are in
[`evidence/`](evidence/). A separate `--phases menu --sections GRAPHICS --sizes 1280x720@2
--fullscreen-check` run toggled fullscreen and back while the Graphics page was open; both layouts passed the
real-font audit. See [the fullscreen report](evidence/fullscreen-report.txt).

`python verification/issue-625-graphics-settings/two-clients.py` used a LAN-hosted development world and separate
config directories. Low PC and Cinematic clients both connected, saw the same server block, and the Cinematic client
reconnected with its local profile retained. That same client then connected to a second independently hosted world
and kept its profile. See [the report](evidence/two-clients-report.txt). This checks one shared world update; it does
not prove packet-by-packet equality for every combat event.

## Live viewscreen and limits

`python verification/issue-625-graphics-settings/viewscreen-client.py` used the existing ViewerTour in an isolated
native client. It changed Medium → Low PC → Cinematic → Low PC while a real 9×4 viewscreen was active. The measured
pooled target changed from 512×288 to 768×432 and back to 512×288, with allocations increasing from 1 to 4 across the
three transitions. Setting-publication times for that run were 65,400 ns, 41,500 ns, and 65,800 ns respectively;
they do not include subsequent GPU rendering or constitute a benchmark. The same client checked preservation of a
non-main framebuffer and viewport during allocation, deletion, and rejection of an oversized target, including deletion
of a bound target. A real-GL seat panel test checked Low PC and Cinematic texture dimensions, pending and ready
status, and recovery from a deliberately thrown in-place paint error. It exercised the panel texture class directly,
not an occupied cockpit. This does not inject a mid-allocation GPU failure. See [the measured lines](evidence/viewscreen-report.txt)
and the before, Low PC, and Cinematic frames in `evidence/`. This small panel did not require a 4K target; an actual
large-panel 1440p/4K allocation, recovery from a mid-allocation GPU failure, an occupied cockpit density change,
and the full performance matrix remain unverified in a real client.

## Local gates and known host limitations

The focused graphics, viewscreen, overlay, impact, trail, shield, hull, and menu tests passed, as did `checkFormat`,
`checkArchitectureSources`, and `checkArchitectureBytecode` after the develop fast-forward. The local output is
recorded in `build/issue-625-post-develop.log`; re-run the gates on the final PR head.

`./gradlew build` stopped at `checkCommandChairs`: on Windows the generator writes CRLF to four JSON files and its
byte comparison disagrees with the committed LF files. A separate comparison found all four JSON values and their
line-ending-normalized bytes equal. The full root `:test` run completed 3,970 tests, with nine failures and ten skips:
`ArchivesTest`, two `CredentialStoresTest` cases, three `MacKeychainStoreTest` cases, and three `SecretToolStoreTest`
cases expect Unix file modes or Unix paths on this Windows host. `scripts/client-smoke.sh` could not run because
`xvfb-run` is unavailable; the native client witnesses above did run. `scripts/dedicated-server-smoke.sh` stopped
before launch because the strict lock expects Linux Netty epoll on this Windows host. These failures are not claimed as
passes and should be rechecked on Linux CI.

An independent reviewer identified and the implementation addressed persistence validation, newer-schema protection,
write ordering, UI focus, navigation, shader transition, scheduler lease counts, framebuffer state, shield flare
eligibility, trail sharing and failure-status handling. The reviewer rechecked the subsequent fixes. A failed resource
replacement is reported and kept from retrying at the same quality until the setting or seat changes; an in-place
paint failure retries at most once per second. The real-client cases named above remain outstanding.
