# Self-hosted runner operations

Status: repository-scoped Phase 0 pool. This is persistent shared infrastructure, not an implementation dependency or a promise of two-job compute throughput.

## Registered pool

| Runner | Scope | Selection labels | Role |
|---|---|---|---|
| `voidcraft-prime-linux-1` | `CrazyMan28/voidcraft-prime` only | `self-hosted`, `Linux`, `X64`, `voidcraft-prime`, `proxmox`, `ubuntu` | Primary/available listener |
| `voidcraft-prime-linux-2` | `CrazyMan28/voidcraft-prime` only | `self-hosted`, `Linux`, `X64`, `voidcraft-prime`, `proxmox`, `ubuntu` | Queue and maintenance redundancy |

Both listeners run on the existing Proxmox `gh-runner-linux` VM. The VM has 6 vCPU and 40 GiB memory and also serves other repositories. Two registered listeners improve availability and queue selection; they do not create independent hardware capacity. The Proxmox storage pool was already above 90% utilization during setup, so cloning another runner VM was deliberately deferred.

The installed GitHub Actions Runner is `2.336.0`, downloaded from the [official release](https://github.com/actions/runner/releases/tag/v2.336.0) and verified against the published Linux x64 SHA-256 before extraction. Git and Docker are present. There is no system JDK: Java workflows must install the issue-approved JDK explicitly with a full-commit-pinned official setup action after Issue #1 pins the toolchain. At setup time, official `actions/setup-java` release `v5.7.0` resolved to commit `b6effb05e454b25005698d916606bdc6ffcbf961`; Issue #4 must reverify it before use.

Known limitation: both Voidcraft services currently run as the VM's shared `ubuntu` account, which belongs to the host's `sudo` and `docker` groups. That is weak isolation from the VM and its other repository listeners even though the GitHub registrations themselves are repository-scoped. Until Issue #4 replaces this with dedicated identities or stronger job isolation, the pool is restricted to owner-reviewed internal code, read-only planning checks, and no repository or deployment secrets.

## Scheduling policy

Until a measured capacity issue approves a change, every self-hosted Voidcraft workflow must declare:

```yaml
concurrency:
  group: voidcraft-prime-shared-runner
  cancel-in-progress: false
```

Jobs select the pool with:

```yaml
runs-on: [self-hosted, Linux, X64, voidcraft-prime]
```

This keeps Voidcraft at one active workflow on the shared 6-vCPU VM. GitHub concurrency groups retain at most one running and one pending run, so repeated pushes may supersede an older pending validation. Do not use a different group merely to bypass the limit. Raise concurrency only after measuring host contention and documenting the decision.

The current `Planning smoke` workflow runs on pushes to `main`, internal pull requests that touch planning files, and manual dispatch. It requires the canonical plans, checks links to all 50 planned issues, rejects a `src` tree while the repository claims planning-only status, and checks whitespace. The planning-only assertion must be deliberately replaced in the Phase 1 bootstrap change that first adds implementation source.

## Security boundary

- The runners are repository-scoped. Do not broaden them to an organization or another repository as a shortcut.
- Registration tokens are ephemeral credentials. Never commit, print, cache, or place them in an issue or workflow.
- Do not execute fork-originated or otherwise untrusted pull-request code on these persistent runners. The current workflow has an internal-head-repository guard.
- Workflows start with read-only repository permissions and opt into the smallest additional permission needed by an approved issue.
- Third-party and GitHub-authored actions are pinned to reviewed full commit IDs; a floating major tag is not a supply-chain boundary.
- Checkout must use `persist-credentials: false` unless a reviewed job must push.
- Do not store deployment keys, Proxmox credentials, or long-lived secrets in the runner workspace. Host access details remain outside the repository.
- Persistent workspaces are not a hard isolation boundary. Before executing third-party build scripts or publishing artifacts, Issue #4 must define cleanup, container/sandbox, cache, provenance, and secret-handling policy.

## Verification and maintenance

After runner installation, upgrade, or service work:

1. Confirm both names are `online` in the repository's **Settings → Actions → Runners** page.
2. Confirm the runner version and custom labels match this document.
3. Confirm the service processes are active on the guest under the recorded service identity; do not mistake the current shared `ubuntu` identity for a security boundary.
4. Manually dispatch `Planning smoke` and confirm which runner accepted the job.
5. Check that no registration token, host credential, or checkout credential appears in service or workflow logs.

Pin runner binary upgrades to an official GitHub release and verify its published checksum before replacement. Upgrade one listener at a time so the other remains available, then repeat the smoke run. Do not remove or reconfigure runners used by other repositories during Voidcraft maintenance.

If both Voidcraft listeners are offline, treat the queued workflow as an infrastructure incident rather than silently moving the job to an unreviewed machine. Inspect repository registration, the two services, VM health, disk headroom, and outbound GitHub connectivity in that order. Record material capacity or security changes here and in the issue that authorized them.
