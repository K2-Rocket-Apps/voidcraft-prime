# ADR-0094: A compact combat HUD

- **Status:** **Accepted**
- **Decision date:** 2026-09-30
- **Owning issue:** #164 (the tactical plot) and #161 (ship alerts), under #269
- **Amends:** the corner HUD of [`docs/tactical-plot.md`](../tactical-plot.md) and
  [`docs/ship-alerts.md`](../ship-alerts.md). The Tactical console's plot view is unchanged.
- **Verification:**
  - Unit tests:
    - `ContactPlotPanelTest.theCompactLegendIsShort`: the heading, four rows and `+36 more` for forty contacts;
      no full row and no fact line; no taller than the plot; only the listed contacts labelled.
    - `DamageControlScenarioIntegrationTest`: an alert is in the run's record, and none reaches chat.
    - `ConsoleScreenLiteralsTest` and `ClientAssetCompletenessTest` over the new keys.
  - Live: `verification/hud-cleanup/capture.sh`, at the owner's screen (1920×1080, GUI scale 4). Its result is
    recorded in that folder's README.

## Context

The owner fought `scenario fleet ship endeavour` on a 1920×1080 screen at GUI scale 4 and sent a screenshot:
"I can't see". Over the bridge, and over the main viewscreen, the HUD drew four things at once:

- **The contact legend.** It had up to three lines for each of five contacts: `IFF 1/4 classified → analysed
  20% live 0s 67%`, then `size … pos (…) cm`, `vel (…) cm/s · shields …` and `weapon class 1/4`, then
  `brg … rng … fix close no lock`, and a page line. At GUI scale 4, its 300-pixel lines ran across the middle
  of the screen and under the alert panel.
- **The point-defense line** beneath it.
- **The alert panel** in the top-right corner, with its lines overlapping the legend.
- **The chat**, repeating `Endeavour alert: WEAPON_OVERHEATED` and `alert cleared` about once a second, as
  her one beam overheated and cooled.

Every one of these was designed for a 1280×720 window at GUI scale 2 or 3.

## Decision

- **D1. Three densities, COMPACT by default, cycled by one key.**
  - `HudLayout.Density` is COMPACT, FULL or OFF. The **Combat HUD** key (H by default, in the Voidcraft
    controls category) cycles them and says which it chose on the action bar.
  - COMPACT draws the plot and one line for each of the first four contacts in legend order:
    `#1 HOSTILE  rng 3/16  no lock`. The relation word is the overlay's own, decoded from the disclosed
    bucket. The range is the disclosed band, and the lock is the seat's own. If there are more contacts,
    it adds `+N more`.
  - COMPACT leaves out the fact lines, the text-alternative line, the page line and the point-defense
    readout; the Tactical console shows all of them. Only the listed contacts are labelled on the plot.
  - FULL is the legend as it was. OFF draws no contact picture.
- **D2. The HUD is no bigger than at GUI scale 2.**
  - Above GUI scale 2, `HudLayout.push` scales the Science HUD, the alert panel and the shield-impact line
    by `2 / scale`. The alert panel is anchored to the scaled screen's right edge.
  - The shield-impact flash bands stay full-screen; they frame the view rather than covering it.
- **D3. Alerts stay out of chat.**
  - `ScenarioRun.quietBeat` records a beat in the run's record and the server log, but does not announce it.
  - The combat scenarios' alert-raised and alert-cleared beats use it. `scenario status` still lists them, and
    the alert panel shows them as they happen.

- **D4. A steady range is not worded on a viewscreen tag.**
  - The main viewscreen's tag read `#3 HOSTILE 150 m range steady` for every contact not closing or opening,
    and `range steady` was most of its width.
  - A tag now says `closing` or `opening` only when the range is changing.

## Consequences

- **What is still shown.** Nothing the server sends is hidden for good: FULL restores the whole legend, and the
  Tactical console's plot view always draws it.
- **The key.** H is unbound in vanilla, but another mod may bind it too; it rebinds in Controls like any other
  key.
- **Live scripts.** The scripts that read chat never read alert lines, so no live check changes. The one
  in-process test that did, `DamageControlScenarioIntegrationTest`, now reads the run's record instead.
