# Preparing a closed-alpha client pack

**Historical website-pack procedure:** the owner has since chosen the unlisted CurseForge project
for closed-alpha downloads. Do not publish this website pack without a further distribution decision.
The current player instructions are in `docs/players/install.md`.

Only the Voidcraft website may distribute this pack, and only to invited testers. The owner authorized
the official pack to contain the Voidcraft jar on 2026-11-18; third parties may not redistribute it.
The Modrinth App downloads Fabric API and Valkyrien Skies from their original Modrinth CDN locations,
using the hashes in the pack. No VS binary is included in the pack or the Voidcraft jar.

1. Use the exact jar produced by the trusted internal CI release for the intended full source commit.
   Check the CI run's commit, independently compute the jar's SHA-256, and retain both in the release
   record. A self-reported jar hash or version alone is not proof of provenance.
2. Check out that exact commit with no staged, unstaged, or untracked files. With Python 3, run:

   ```text
   python scripts/client_pack.py --mod /path/to/voidcraft.jar --mod-sha256 <trusted-jar-sha256> \
     --source-commit <full-commit-sha> --inputs build/pack-inputs --fetch \
     --output build/client-pack/voidcraft-client.mrpack
   ```

   The builder verifies the checked-out commit, the supplied jar checksum and embedded build identity,
   the exact mod pins, matching licence, absence of VS inside Voidcraft, and upstream dependency hashes.
   It prints the pack SHA-256. `--fetch` downloads the dependency files only for verification; the
   `.mrpack` references their official CDN URLs rather than redistributing the files.
3. Have the owner approve **the exact pack SHA-256, jar SHA-256, and source commit** in an issue or PR
   comment. Follow the website's `docs/CONTENT.md` publication checklist, including private bucket,
   direct-access, proxy-buffering, and invited-tester checks. The website validator checks the approval
   link's shape; a person must verify what the linked comment actually approves.
4. Complete and record the Windows clean-install-to-lobby walkthrough and the release-candidate client
   smoke before claiming qualification. The development checks in `verification/client-install/`
   are not a substitute.
