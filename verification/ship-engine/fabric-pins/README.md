# Fabric republished 31 modules, so a fresh machine could not build

Phase 1 of the ship engine replacement. Same kind of drift as
[Issue #144](../../issue-144-fabric-pins/README.md), checked the same way.

## What was wrong

On 2026-12-04 Fabric republished 31 `net.fabricmc.fabric-api` module jars. Their checksums no longer matched
`gradle/verification-metadata.xml`, so every cold-cache build stopped before compiling. CI stayed green because
the shared runner's cache still holds the older files.

## Why the new files are trusted

All 202 pinned `net.fabricmc*` files were downloaded again from `maven.fabricmc.net` and compared.

| Check | Result |
|---|---|
| Files that still match their pin | 171 of 202, including every POM, every sources jar and `fabric-api-0.92.6+1.20.1.jar` |
| Files that differ | 31, all Fabric API module jars |
| Differing files that match Fabric's own published `.sha256` | 31 of 31 |
| Classes compared with the copy bundled in the still-pinned `fabric-api-0.92.6+1.20.1.jar` | 665, none different |
| Other entries that differ | only `META-INF/FABRIC1.SF` and `META-INF/FABRIC1.RSA`, in all 31 |
| Signer of the 31 files | the same certificate as the still-pinned `fabric-api` and `fabric-loader-0.17.2` jars |

The certificate's SHA-256 fingerprint is
`A1:EB:92:3C:14:7F:1B:D5:FD:88:F0:B3:98:DA:04:CC:93:A6:45:7D:E9:69:0C:27:B9:83:D2:05:DD:2D:84:E6`.

The new files are the old ones with Fabric's signature added. No version changed.

## What changed

Each of the 31 entries now has the republished checksum as its value and keeps the earlier ones as `<also-trust>`,
because the shared runner still holds the older files. Nothing else in the file changed, and
`--write-verification-metadata` was not used.
