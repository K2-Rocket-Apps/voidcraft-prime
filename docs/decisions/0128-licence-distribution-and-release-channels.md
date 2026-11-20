# ADR-0128: Licence, distribution and release channels

- **Status:** **Accepted.** The owner made the decision for
  [Issue #321](https://github.com/K2-Rocket-Apps/voidcraft-prime/issues/321) on 2026-10-19.
- **Supersedes:** [ADR-0004](0004-licensing-and-contribution-terms.md) D1, D2 and D3. ADR-0004 D4
  and D5 stay in force; D5 is restated below.
- **Updates:** VISION D-014.
- **Date:** 2026-10-19

> This record states the owner's decisions and the outside constraints that shaped them. **It is not
> legal advice** and was not written by counsel. Before the project takes money, it should be checked
> against the current text of the Minecraft EULA and Usage Guidelines (see Primary sources). The
> wording of the Usage Guidelines below was checked against secondary summaries, because minecraft.net
> did not respond on the day this record was written.

## Context

ADR-0004 deferred the licence and banned every kind of publication until the licence was chosen
(D3). Two things have made the deferral untenable:

- **Public Alpha (#335).** Players must install the client mod to join the server, so the jar has to
  reach people outside the team.
- **The release pipeline already distributes the jar.** `.github/workflows/release.yml` creates a
  prerelease GitHub Release with the jar on every push to `main`, `develop` and `qa` (by 2026-10-19,
  `develop` had reached build 147). No ADR authorised this, and both ADR-0004 D3 and VISION D-014 said
  no job may do it.

The owner's business model is also new information. The mod is free. Revenue comes from purchases on
the Voidcraft website (`K2-Rocket-Apps/voidcraft-prime-website`, live at `dev.voidcraft-prime.com`),
which the Voidcraft server then delivers in game. What the store will sell has not been decided.

## Decision

**D1 — Free to play, closed source, all rights reserved.** Voidcraft Prime is not open source. The
root `LICENSE` file (`LicenseRef-Voidcraft-Prime`) grants a free, personal permission to download and
run the jar from an official channel. It forbids redistribution, re-hosting, resale, distributing
modified jars, and access to the source code. During closed alpha, that permission goes only to
invited testers. Open-source licences were rejected (see Rejected options). Picking a licence is a
one-way door: a grant cannot be taken back from copies already distributed.

**D2 — Official channels.**

| Channel | Audience | When |
|---|---|---|
| Voidcraft website download | invited testers in closed alpha, then the public | authorized legacy option, not the current download path |
| CurseForge project page | invited testers during closed alpha; the public after public alpha | the owner-created unlisted project during closed alpha |
| GitHub Releases in this private repository | the development team only | now, via `release.yml` |

Testers do **not** get the jar from GitHub. On a private repository, the only people who can see a
Release are collaborators, and collaborators can also read and clone the whole codebase. That would
contradict D1. So testers are not added as collaborators. **Owner amendment, 2026-11-19:** the
unlisted official CurseForge project is the closed-alpha download channel. Anyone with the link can
access an approved file; the owner accepts this link-based access. The project remains unlisted unless
the owner decides otherwise.

**D3 — `release.yml` keeps publishing on every push to `main`, `develop` and `qa`.** The owner chose
to keep the pipeline as it is. ADR-0004 D3's ban is lifted for that workflow. Its releases are the
internal channel from D2, and stay internal only while this repository is private. If this repository
becomes public, the release workflow and the source code are exposed together, and either needs a new
decision first. No workflow may publish to CurseForge, Modrinth, a Maven repository or any other
public channel until a separate issue designs that job against `docs/RUNNERS.md`. A publishing
credential must live on isolated infrastructure. Every published jar carries `META-INF/LICENSE`.

**D4 — No third-party redistribution.** Modpacks, server packs, launchers and mirrors may not include
the jar. **Owner amendment, 2026-11-18:** the project's own official installer package may include the
jar when distributed through the Voidcraft website to invited closed-alpha testers. This exception
does not authorize third-party redistribution or bundling Valkyrien Skies inside the Voidcraft jar.
A pack may tell players to download it from an official channel. CurseForge modpacks that
reference the project, rather than embedding the file, are compatible with this. Whether to allow them
explicitly can be decided when the CurseForge page exists.

**D5 — Contributions (restates ADR-0004 D5).** Only the owner and the project's development team and
agents may contribute. Their contributions are licensed to the owner under the `LICENSE` terms, and the
owner may relicense them. There is no CLA or DCO, because there are no outside contributors. Accepting
an outside contribution needs a new decision first.

**D6 — Monetisation guardrails.** The mod is never sold, and no fee is charged for downloading it. The
Minecraft EULA allows original mods "as long as you don't sell them". Revenue belongs to the server
and the website store. The store's catalogue is still undecided, and when it is chosen it must stay
inside these limits, which come from Mojang's Usage Guidelines ("Servers and hosting"):

- **Allowed:**
  - cosmetics (ship paints, trails, effects, titles), **except capes** or anything that looks like
    one;
  - donations, provided a donor gets nothing only they can use;
  - a server access fee, if it is the same price for everyone;
  - in-game currency with no real-world value, which cannot be cashed out or transferred off the
    server, and whose name does not suggest Mojang (nothing like "Minecoins").
- **Allowed only if they give no competitive advantage:** gameplay entitlements such as ranks and
  perks. Fleet Battle is competitive PvP, so ships, weapons, shields, ammunition, crew or match
  credits that make a player stronger **must not be sold for real money**. A purchase that only saves
  time is a grey area. Each catalogue item that touches gameplay needs a recorded decision before it
  goes on sale.
- **Delivery is server-side.** The website records the purchase, and the server grants it. The
  client mod does not verify purchases made outside the game; the Usage Guidelines forbid a mod that
  checks out-of-game ownership. The cross-repository contract for this belongs to the store issue.
- **Branding.** Neither the website nor the store may suggest that Mojang or Microsoft made, approve
  of or are associated with Voidcraft. `LICENSE` section 5 carries the matching notice.

## Constraints analysed

**Valkyrien Skies 2 (LGPL-3.0).** Voidcraft links against VS through the ADR-0002 adapter boundary.
It is declared `modImplementation`, never `include`, so the Voidcraft jar contains no VS code
(invariant from ADR-0001 and ADR-0004). The official `.mrpack` references the
exact upstream VS download and contains no VS binary; the player obtains that library from its
upstream distributor. The release process must not stop a user from:

- replacing the library with a modified version; or
- reverse engineering the combination to debug such a modification.

`LICENSE` section 4 says so in plain words. The pack includes LGPL-3.0 and GPL-3.0 texts and links the
VS 2.4.11 source revision; it does not claim that link covers independently distributed Core or
Krunch components. The pinned loader checks the VS mod version; a locally modified, interface-compatible
VS build must retain the `2.4.11` mod identifier/version to load. Before distributing any package
that actually contains VS, independently verify the corresponding source, notices, replacement path,
and LGPL obligations for every component. This engineering record is not a legal opinion, and the
project's own licence cannot remove LGPL rights.

**Mojang mappings.** Loom downloads them on each build machine. They are never committed or packaged.
Nothing changes.

**Minecraft EULA and Usage Guidelines.** They allow original mods if they are not sold (D1, D6). A
server may make money only in the ways D6 lists. The mod must be distributed on its own, not as a
modified copy of the game: the jar contains no Minecraft code.

## Rejected options

- **LGPL-3.0 or MIT.** Rejected. The owner wants the code closed and the commercial server to stay
  defensible. An open licence cannot be withdrawn once granted.
- **Tester-only terms now, decide the public licence later.** Rejected as unnecessary. The free-to-play
  terms already work for the public alpha, and the closed-alpha restriction is one sentence in
  section 1.
- **Gate `release.yml` to manual dispatch or tags.** The owner rejected it. Builds on every merge are
  useful to the team, and the channel is internal while the repository is private (D3).
- **Testers as collaborators on GitHub Releases.** Rejected. It hands over the source code (D2).
- **Allowing modpacks to bundle the jar.** Rejected for alpha. If everyone gets the jar from one
  official source, everyone runs a known version, which the client pack/version handshake depends on.

## Consequences

- `LICENSE` exists at the root and is packed into the jar as `META-INF/LICENSE`. `release.yml`
  asserts this.
- `fabric.mod.json` declares `LicenseRef-Voidcraft-Prime` instead of `ARR`.
- `README.md`, `CONTRIBUTING.md`, `docs/RUNNERS.md` and VISION D-014 describe this decision.
  ADR-0004 is marked partly superseded.
- The client pack/version handshake issue and the M3 public-facing issues are unblocked on licensing.
  The unlisted CurseForge project exists; its files require CurseForge approval.
- **Open, owner-owned:**
  - the store catalogue (D6);
  - whether CurseForge modpack references are explicitly allowed (D4);
  - a review by counsel before money is taken.

## Primary sources

- [Minecraft End User License Agreement](https://www.minecraft.net/en-us/eula)
- [Minecraft Usage Guidelines](https://www.minecraft.net/en-us/usage-guidelines), "Servers and
  hosting"; [Mojang's announcement of the updated commercial guidelines](https://www.minecraft.net/article/commercial-usage-guidelines-updated)
- [GNU Lesser General Public License v3.0](https://www.gnu.org/licenses/lgpl-3.0.html), §4
- [Valkyrien Skies 2](https://github.com/ValkyrienSkies/Valkyrien-Skies-2) (LGPL-3.0)
- [ADR-0004](0004-licensing-and-contribution-terms.md), [ADR-0001](0001-toolchain-vs-physics-baseline.md),
  [ADR-0002](0002-boundaries-authority-tick-thread-model.md)
