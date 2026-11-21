# Self-hosted runner operations

Status: repository-scoped pool, hardened by Issue #4. This is persistent shared
infrastructure, not an implementation dependency or a promise of two-job compute
throughput.

## Registered pool

| Runner | Scope | Service identity | Selection labels | Role |
|---|---|---|---|---|
| `voidcraft-prime-linux-1` | `CrazyMan28/voidcraft-prime` only | `vcrunner1` | `self-hosted`, `Linux`, `X64`, `voidcraft-prime`, `proxmox`, `ubuntu` | Primary/available listener |
| `voidcraft-prime-linux-2` | `CrazyMan28/voidcraft-prime` only | `vcrunner2` | `self-hosted`, `Linux`, `X64`, `voidcraft-prime`, `proxmox`, `ubuntu` | Queue and maintenance redundancy |

Both listeners run on the existing Proxmox `gh-runner-linux` VM (VM 104). The VM
has 6 vCPU and 40 GiB memory and also serves other repositories. Two registered
listeners improve availability and queue selection; they do not create
independent hardware capacity.

The `ubuntu` selection label is retained because it is part of the registered
runner's label set and changing it would require re-registration. **It names the
guest distribution, not the account the job runs as.** Since Issue #4 the jobs run
as `vcrunner1` and `vcrunner2`.

The installed GitHub Actions Runner is `2.336.0`, downloaded from the
[official release](https://github.com/actions/runner/releases/tag/v2.336.0) and
verified against the published Linux x64 SHA-256 before extraction. Git and
Docker are present on the VM, but the Voidcraft job identities are in neither the
`sudo` nor the `docker` group and therefore reach neither. There is no system
JDK: workflows install the ADR-0001 JDK explicitly with a full-commit-pinned
official setup action. Issue #4 reverified that `actions/setup-java` release
`v5.7.0` resolves to commit `b6effb05e454b25005698d916606bdc6ffcbf961`, and pins
that commit in `.github/workflows/ci.yml`.

## Job isolation

Nine runner listeners share this VM: six for `CrazyMan28/jarvis`, one for
`CrazyMan28/game`, and the two Voidcraft listeners. Before Issue #4 **all nine ran
as the VM's shared `ubuntu` account**, which belongs to the host's `sudo` and
`docker` groups. A Voidcraft workflow step could therefore read
`/home/ubuntu/actions-runner/.credentials` — the OAuth registration credentials of
another repository's runner, stored world-readable at mode `0644` — and every
other listener's workspace besides.

Issue #4 replaced that with a dedicated unprivileged system account per Voidcraft
listener:

- each listener's runner directory moved to `/home/<identity>/actions-runner`,
  owned by that identity, with the home directory at mode `0700`;
- each systemd unit runs as its own identity (`User=vcrunner1` / `User=vcrunner2`);
- neither identity is in `sudo` or `docker`, and neither has a sudoers entry;
- `.credentials` and `.credentials_rsaparams` are mode `0600`;
- the runner registrations were preserved, so no re-registration token was minted
  and the runner identities on GitHub are unchanged.

The other seven listeners were not modified. Their credential files remain
readable by the shared account that owns them; that is the responsibility of the
repositories that own those listeners, and Issue #4 deliberately did not change
files belonging to another project.

Archived probe output:
[`verification/issue-4-bootstrap/evidence/runner-isolation-probe.txt`](../verification/issue-4-bootstrap/evidence/runner-isolation-probe.txt).

| Probe, run as the Voidcraft job identity | Before | After |
|---|---|---|
| Read the `jarvis` runner's `.credentials` | readable | denied |
| Read the `game` runner's `.credentials` | readable | denied |
| List another listener's `_work` workspace | readable | denied |
| List `/home/ubuntu` | readable | denied |
| Read the sibling Voidcraft runner's `.credentials` | readable | denied |
| `sudo -n true` | succeeded | denied |
| `docker ps` | succeeded | denied |

### What this does and does not buy

It is a POSIX user boundary, not a sandbox. It stops one repository's job from
reading another's credentials and workspace, which was the concrete exposure. It
does **not** contain a kernel-level escape, and a job still runs arbitrary build
code from the repository on a machine that other repositories also use.

Two consequences follow, and they are policy, not preference:

- **No secret is available to these jobs.** `.github/workflows/ci.yml` declares
  `permissions: contents: read` and consumes no repository or organization
  secret. Any future job that needs a build, publish, signing, or deployment
  credential must run on isolated infrastructure — a single-tenant runner or a
  hosted runner — and the issue that introduces it must say so explicitly.
- **No untrusted code runs here.** The workflow keeps the internal-head-repository
  guard, so a fork pull request never executes on this pool.

## Scheduling policy

Until a measured capacity issue approves a change, every self-hosted Voidcraft
workflow must declare:

```yaml
concurrency:
  group: voidcraft-prime-shared-runner
  cancel-in-progress: false
```

Jobs select the pool with:

```yaml
runs-on: [self-hosted, Linux, X64, voidcraft-prime]
```

This keeps Voidcraft at one active workflow on the shared 6-vCPU VM. GitHub
concurrency groups retain at most one running and one pending run, so repeated
pushes may supersede an older pending validation. Do not use a different group
merely to bypass the limit. Raise concurrency only after measuring host
contention and documenting the decision.

Because the group is shared across a whole workflow rather than per job, Issue #4
consolidated the Phase 0 `Planning smoke` workflow and the new build gates into a
single `CI` workflow. Splitting them across files would have made them queue
behind one another for no benefit and made `gh pr checks` racy.

The internal-PR Minecraft jobs — and the same jobs when an authorized
collaborator manually dispatches the workflow — form one deliberate serial
chain on that VM: the dedicated-server smoke, client/hull evidence, then Issue
#267's two-ship shield-boundary TNT acceptance. The last job starts its own
server and Xvfb client, so it waits for the ordinary client capture to release
graphics, ports, and the workspace. Its evidence is retained under the
`issue-267-shield-boundary-tnt` artifact; no parallel workflow or runner group
is introduced for it.

## Release publishing

`.github/workflows/release.yml` publishes a playable mod jar as a GitHub Release on
every push to `main`, `develop`, or `qa`. Each branch is its own release channel:
`main` tags stay `v${mod_version}-build.N`; `develop` and `qa` encode the channel
(`v${mod_version}-develop.build.N`, `v${mod_version}-qa.build.N`) so run numbers
never collide. CI (`ci.yml`) also runs on pushes and pull requests to those three
branches. [ADR-0128](decisions/0128-licence-distribution-and-release-channels.md) D3
authorises these releases as an **internal channel for the development team**:
they stay internal only while this repository is private. Testers get the jar from
the website, not from here. No workflow may publish to CurseForge, Modrinth, or
any other public channel until a separate issue designs that job. A publishing
credential must run on isolated infrastructure, as described below. It is the one
Voidcraft workflow that departs from two rules above, and
both departures are required by the rules themselves rather than exceptions to them:

- **It runs on the self-hosted pool, with compensating controls.** It used to run on
  `ubuntu-latest` so the write-scoped token never reached the shared VM, which is what
  the supply-chain policy above asks of a publish credential. GitHub-hosted jobs are
  now refused outright ("an Actions budget is preventing further use"), which stopped
  every release from run #161 on, so the owner moved it to the voidcraft-prime pool.
  The controls that replace the isolation: it runs only for pushes to `main`,
  `develop` and `qa` (reviewed, merged code), never for pull requests or forks; the
  checkout keeps no credential; the token is passed only to the two steps that call
  the Releases API, never to the build; and the build runs under the runner
  identity's own `~/.gradle`. Move it back to a hosted or single-tenant runner as soon
  as the budget allows.
- **It declares `permissions: contents: write`, not `contents: read`.** Creating a
  release and uploading an asset needs it. Nothing else is granted — no
  `packages`, no `actions`, no `id-token` — and the job consumes no repository or
  organization secret; the job token is the whole credential.

It does **not** join `voidcraft-prime-shared-runner`: a concurrency group keeps one running and one
pending run and a newer pending run cancels the older one, so sharing it made releases and CI cancel
each other. **CI now runs only on open pull requests** (and manually), never on pushes, so a merge
releases immediately: the PR's CI already built the merged tree on this runner and `--build-cache` makes
the release build near-instant. A per-channel workflow group (`voidcraft-prime-release-${{ github.ref_name }}`)
keeps a develop release from cancelling a qa or main one.

The Voidcraft deploy agent no longer needs a push CI run: it accepts a successful `pull_request` run of
`ci.yml` whose head tree is byte-identical to the release commit's tree (an up-to-date merge), or a manual
`workflow_dispatch` run of `ci.yml` on that exact commit. A merge of a stale PR has neither, so the agent
waits up to two hours for a manual CI run on that commit and then rejects the release.

Releases are primarily responsible for building, verifying, and publishing artifacts rather than unnecessarily
repeating the full CI test suite. Two properties are preserved:

- **Verified by construction (exact tree + complete CI).** The release workflow runs
  `scripts/check-ci-verification.py`, which authorises the fast path only when:
  1. a successful `ci.yml` run left a run-associated `ci-checkout-provenance` Actions artifact whose
     recorded `checkout_tree` equals the release commit's tree (recorded by CI after `actions/checkout`,
     cross-checked against the Actions API for run id, attempt, repository, workflow path and head_sha —
     never against mutable PR `merge_commit_sha` / `pull_requests[]`); and
  2. every mandatory CI job on that run completed successfully (repository integrity; build/checks/unit tests;
     dedicated-server smoke; client/hull evidence; shield-boundary live TNT; protected jar).
  On that path the release runs `./gradlew assemble verifyClientOnlyPackaging verifySelectedPins`, then
  `verifyProtectedJar` and `scripts/check-player-download.py`, skipping duplicate execution of the 600+ unit
  tests and format/architecture gates CI already ran. A run fixed by "Re-run failed jobs" counts: every attempt
  of a run checks out the same commit, so provenance recorded by an earlier attempt is accepted, and the jobs
  are read with `filter=latest` (each job's most recent execution, as GitHub uses for the run's own result).
  A merge commit's tree equals the PR CI's merge tree only while the base branch has not moved since that CI
  run, so a PR merged after another one landed takes the fallback below. The release notes say which path ran.
- **Honest fallback (Gradle gates ≠ complete CI).** If provenance is missing/expired/untrusted, the tree
  does not match, any mandatory job is incomplete, the API fails, or `force_full_build` is set, the release
  falls back to `./gradlew build`. That is the **full Gradle build** (unit tests and in-process gates) plus
  the usual release packaging checks — it is **not** a re-run of the separate CI integration jobs
  (dedicated-server smoke, client evidence, shield-boundary TNT, protected-jar live). Releases without a
  matching complete CI run remain supported (direct pushes, manual dispatches, emergency publishes); they
  carry that reduced verification guarantee rather than being refused. Prefer a green `ci.yml` run on the
  exact tree before publishing when those integration jobs matter.
- **Warm cache, shared with CI.** Both CI and release builds pass `--build-cache`, and the runner identity's
  `~/.gradle` holds the cache, so the release build of a commit CI already built reuses task outputs (inputs are
  hashed, so a hit means the identical inputs passed the same gate) and takes seconds. The cost is that a release
  is no longer a continuous cold-cache check; `scripts/fresh-clone-build.sh` remains that check (see the cache
  policy below). Run it after any dependency change.

A fork guard (`if: github.repository == 'K2-Rocket-Apps/voidcraft-prime'`) stops a
copy of this repository attempting to publish from itself.

## Workspace, cache, and cleanup policy

A persistent runner workspace is not an isolation boundary, so the workflow does
not treat it as one:

- every job begins by deleting `build/`, `run/`, and `.gradle/` before checkout,
  so a job never inherits the previous run's build or game state;
- the Minecraft `run/` directory is deleted again in an `if: always()` step, so a
  failed or cancelled job cannot leave a world, a log, or an accepted EULA behind
  for the next one;
- the Gradle dependency cache **is** kept, in the runner identity's own `~/.gradle`.
  Since the identity split above, that directory is unreadable by the other
  repositories' listeners, so the isolation comes from the account boundary rather
  than from re-downloading. A workspace-local cache was tried first and discarded:
  it made every job fetch roughly 650 MiB of dependencies plus Minecraft's asset
  index, on a 6-vCPU machine shared with seven other listeners, and bought no
  isolation the account boundary was not already providing;
- the cache is bounded. Each job measures `~/.gradle` and discards it whole when
  it exceeds `GRADLE_CACHE_LIMIT_MIB` (12 GiB). Discarding rather than pruning
  selectively means the next run starts from a state that is defined rather than
  partially evicted;
- what this costs is that CI is no longer a continuous cold-cache check. That
  check still exists, explicitly, as `scripts/fresh-clone-build.sh`, which clones
  and builds with an empty Gradle home. It is what caught five dependency
  checksums missing from `gradle/verification-metadata.xml` — recorded from a warm
  cache, so Gradle had never re-fetched them and never wrote them down. Run it
  after any dependency change.

## Supply chain policy

- The runners are repository-scoped. Do not broaden them to an organization or
  another repository as a shortcut.
- Registration tokens are ephemeral credentials. Never commit, print, cache, or
  place them in an issue or workflow.
- Do not execute fork-originated or otherwise untrusted pull-request code on
  these persistent runners.
- Workflows start with read-only repository permissions and opt into the smallest
  additional permission needed by an approved issue.
- Third-party and GitHub-authored actions are pinned to reviewed full commit IDs;
  a floating major tag is not a supply-chain boundary. The pins in use, each
  reverified against its tag by Issue #4:

  | Action | Version | Commit |
  |---|---|---|
  | `actions/checkout` | v7.0.1 | `3d3c42e5aac5ba805825da76410c181273ba90b1` |
  | `actions/setup-java` | v5.7.0 | `b6effb05e454b25005698d916606bdc6ffcbf961` |
  | `actions/upload-artifact` | v7.0.1 | `043fb46d1a93c77aae656e7c1c64a875d1fc6a0a` |

- Checkout uses `persist-credentials: false` unless a reviewed job must push. The
  release workflow keeps it too: it publishes through the API with the job token
  and pushes no commit or tag of its own.
- Do not store deployment keys, Proxmox credentials, or long-lived secrets in the
  runner workspace. Host access details remain outside the repository.
- The build itself resolves only checksum-verified, strictly locked dependencies
  (`gradle/verification-metadata.xml`, `gradle.lockfile`). CI never passes
  `--write-locks` or `--refresh-dependencies`: a lock or checksum that no longer
  matches must fail the job rather than be rewritten by it.

## Verification and maintenance

After runner installation, upgrade, or service work:

1. Confirm both names are `online` in the repository's **Settings → Actions → Runners** page,
   or with `gh api repos/CrazyMan28/voidcraft-prime/actions/runners`.
2. Confirm the runner version and custom labels match this document.
3. Confirm each service runs under its dedicated identity:
   `systemctl show -p User --value actions.runner.CrazyMan28-voidcraft-prime.voidcraft-prime-linux-1.service`
   must print `vcrunner1`, and the `-2` unit `vcrunner2`.
4. Re-run the isolation probe archived under
   `verification/issue-4-bootstrap/evidence/` and confirm every cross-listener
   read is still denied.
5. Manually dispatch `CI` and confirm which runner accepted the job.
6. Check that no registration token, host credential, or checkout credential
   appears in service or workflow logs.

Pin runner binary upgrades to an official GitHub release and verify its published
checksum before replacement. Upgrade one listener at a time so the other remains
available, then repeat the smoke run. Do not remove or reconfigure runners used
by other repositories during Voidcraft maintenance.

If both Voidcraft listeners are offline, treat the queued workflow as an
infrastructure incident rather than silently moving the job to an unreviewed
machine. Inspect repository registration, the two services, VM health, disk
headroom, and outbound GitHub connectivity in that order. Record material
capacity or security changes here and in the issue that authorized them.

### Reverting the identity split

If the dedicated identities ever need to be undone, the change is symmetric and
does not require re-registration:

```bash
# On gh-runner-linux, as a user with sudo.
sudo systemctl stop actions.runner.CrazyMan28-voidcraft-prime.voidcraft-prime-linux-1.service
sudo bash -c 'cd /home/vcrunner1/actions-runner && ./svc.sh uninstall'
sudo mv /home/vcrunner1/actions-runner /home/ubuntu/actions-runner-voidcraft-1
sudo chown -R ubuntu:ubuntu /home/ubuntu/actions-runner-voidcraft-1
sudo bash -c 'cd /home/ubuntu/actions-runner-voidcraft-1 && ./svc.sh install ubuntu && ./svc.sh start'
```

Doing so restores the cross-repository credential exposure described above, so it
requires an issue that accepts that consequence in writing.
