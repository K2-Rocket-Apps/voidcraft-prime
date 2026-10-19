# ADR-0004: Licensing and contribution terms

- **Status:** **Partly superseded** by [ADR-0128](0128-licence-distribution-and-release-channels.md)
  (Issue #321, 2026-10-19). D1, D2 and D3 are replaced: a licence is chosen, `fabric.mod.json`
  names it, and publication is allowed through the channels ADR-0128 lists. D4 and D5 stay in force.
  The original status was **Accepted**: it recorded a deliberate deferral with binding constraints,
  not a licence selection.
- **Decision date:** 2026-08-12
- **Owner:** [Issue #4](https://github.com/CrazyMan28/voidcraft-prime/issues/4)
- **Prerequisites:** [ADR-0001](0001-toolchain-vs-physics-baseline.md)
  ([Issue #1](https://github.com/CrazyMan28/voidcraft-prime/issues/1))

> **Read this first.** This record does **not** choose a licence, and nothing in
> it is legal advice. Issue #4 required a "license/contributor decision
> artifact"; what follows is that artifact. It states what has been decided (to
> defer), what constraints the decision is already boxed in by, what must not
> happen before it is made, and what a future issue has to resolve to make it.

## Context

`README.md` has said since the planning phase that "License selection is
intentionally deferred; this private repository currently grants no public
distribution license." That was true and remains true. Issue #4 is the first
change that produces a **distributable artifact** — a mod jar — so the deferral
now needs to be a recorded decision with rules attached rather than a sentence in
a readme.

Three facts constrain the eventual choice, and all three are already fixed by
decisions this project has made.

### Valkyrien Skies is LGPL-3.0

[Valkyrien Skies 2](https://github.com/ValkyrienSkies/Valkyrien-Skies-2) is
published under the **GNU Lesser General Public License v3.0**. ADR-0001 selected
it as the moving-structure and physics foundation, so every Voidcraft build links
against it.

Two properties of this build keep the resulting obligation narrow, and both are
consequences of decisions made for other reasons:

- **Voidcraft does not bundle Valkyrien Skies.** It is declared
  `modImplementation`, not `include`, so it is never nested into the Voidcraft
  jar. A player installs it as a separate mod. The distributed artifact therefore
  contains no LGPL code.
- **Voidcraft does not fork or vendor it.** ADR-0002's boundary rule confines
  every Valkyrien Skies reference to two adapter modules and only to
  `org.valkyrienskies.core.api` and `org.valkyrienskies.mod.api`, and the two
  architecture gates added by Issue #4 enforce that mechanically.

What that does *not* do is make the question go away. The LGPL's terms about a
"Combined Work" still apply to the combination a player runs, and the practical
obligations there — that a user can replace the library with a modified version,
and is not contractually barred from reverse engineering for debugging — are
about what the eventual licence and any distribution channel may say. That is
exactly the analysis this record defers.

### Mojang's mappings and the Minecraft EULA

The build resolves Mojang's official mappings for 1.20.1 (ADR-0001). Their licence
permits copying and use for development but explicitly forbids redistributing the
mappings complete and unmodified, and use of Minecraft itself is governed by the
Minecraft EULA. The build already complies by construction: Loom downloads
mappings and Minecraft on the developer's machine and neither is committed to this
repository or packaged into the mod jar. `gradle/verification-metadata.xml`
records checksums for resolved artifacts, which is a supply-chain control, not a
redistribution.

### No contributor licence agreement exists

There is no CLA and no `Signed-off-by` requirement. Contributions to date are the
owner's and this project's AI agents'. Introducing a CLA later is materially
harder than starting with one, which is a real cost of deferring — and it is
accepted knowingly rather than overlooked.

## Decision

**D1 — Licence selection stays deferred.** The repository remains private and all
rights are reserved. No open-source licence is granted, and no `LICENSE` file is
added, because adding one *is* the decision being deferred.

**D2 — The mod metadata states the true current position.**
`modules/voidcraft-bootstrap/src/main/resources/fabric.mod.json` declares
`"license": "ARR"`. It is not left blank and it does not name a licence that has
not been chosen.

**D3 — Nothing may be published until D1 is resolved.** No build, publish, or
release job may upload the mod jar to Modrinth, CurseForge, a Maven repository, a
GitHub Release, or any other distribution channel. CI retains the jar as a
14-day workflow artifact for debugging, which is not publication. The runner
policy in [`docs/RUNNERS.md`](../RUNNERS.md) reinforces this from the other
direction: these jobs hold no publishing credential, so the prohibition is
enforced by the absence of a secret rather than only by this sentence.

**D4 — No dependency may narrow the choice without a decision.** Adding a
dependency under a copyleft or otherwise licence-constraining term is a decision
about D1, not an implementation detail. ADR-0001's rule that dependency changes
are their own issue already covers the mechanics; this adds that the issue must
state the licence of what it adds. The locked, checksummed dependency graph makes
a silent addition fail the build, so this is enforceable rather than aspirational.

**D5 — Contributions are accepted under the repository's current terms.** Until a
CLA or an inbound licence is chosen, contributors are the owner and project
agents working under [`AGENTS.md`](../../AGENTS.md). A contribution from anyone
else must not be merged before D1 is resolved.

## What a future issue must resolve

1. Choose the outbound licence for Voidcraft's own code, with the Valkyrien Skies
   LGPL-3.0 relationship analysed rather than assumed, and record the reasoning.
2. Decide whether the project is distributed at all, and through which channels.
3. Decide the inbound terms: a CLA, a Developer Certificate of Origin, or an
   explicit statement that contributions are inbound=outbound.
4. Add `LICENSE`, update `fabric.mod.json`, update `README.md`, and supersede D1
   and D2 here.
5. Confirm that every dependency then in the locked graph is compatible with the
   choice, using the recorded graph rather than memory.

Until every one of those is done, the honest statement is the one this record
makes: the licence has not been chosen, and the artifact is not for distribution.

## Rejected options

**Pick a permissive licence now to unblock publication.** Rejected. Publication is
not blocked by anything Issue #4 needs, so choosing under no time pressure buys
nothing and spends a decision that is hard to reverse — a licence grant cannot be
withdrawn from copies already distributed.

**Leave the `license` field out of `fabric.mod.json`.** Rejected. Fabric treats it
as optional, so the build would not complain, and the artifact would circulate
with no stated terms at all. Silence reads as permission to some users; `ARR` is
accurate and unambiguous.

**Copy Valkyrien Skies' LGPL-3.0.** Rejected as a default. It may well be the
right answer, but adopting a copyleft licence because a dependency uses one — when
that dependency is not bundled — is inheritance by reflex rather than a decision.
It is a candidate for the future issue, not a conclusion.

## Consequences and inherited work

- The repository stays private; no public contribution flow exists yet.
- The CI jar artifact is a debugging aid with a 14-day retention, and D3 makes it
  explicit that this is not distribution.
- A later CLA decision will be harder than it would have been on day one. That is
  the accepted cost of D1.
- `CONTRIBUTING.md` points here, so a contributor meets the constraint before
  they meet a surprise.

## Primary sources

- [Valkyrien Skies 2 repository and licence](https://github.com/ValkyrienSkies/Valkyrien-Skies-2)
  — GNU Lesser General Public License v3.0 (`LGPL-3.0`), confirmed against the
  repository's licence metadata on 2026-08-12.
- [GNU Lesser General Public License v3.0](https://www.gnu.org/licenses/lgpl-3.0.html)
- [Minecraft End User License Agreement](https://account.mojang.com/documents/minecraft_eula)
- Mojang official mappings licence text, reproduced by Fabric Loom on every build
  that resolves them.
- [ADR-0001](0001-toolchain-vs-physics-baseline.md) for the pinned dependency
  graph and the upgrade policy that D4 extends.
- [ADR-0002](0002-boundaries-authority-tick-thread-model.md) Decision D1 for the
  adapter boundary that keeps Valkyrien Skies usage narrow and mechanically
  checked.
