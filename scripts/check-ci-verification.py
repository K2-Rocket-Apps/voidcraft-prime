#!/usr/bin/env python3
"""Checks whether GitHub Actions CI (ci.yml) has already verified a release tree.

Used by .github/workflows/release.yml to decide whether the release job can skip
re-running Gradle's unit-test / format / architecture gates (assemble + packaging
checks only) or must fall back to ``./gradlew build``.

Exact-tree verification means ALL of:

  1. A successful ``ci.yml`` workflow run tested the EXACT same git tree as the
     release commit.  The tested tree is taken from the immutable
     ``ci-checkout-provenance`` Actions artifact that CI itself recorded after
     ``actions/checkout`` — never from mutable pull-request metadata such as the
     current ``merge_commit_sha`` or ``pull_requests[]``.
  2. That provenance cross-checks against the Actions API (run id, attempt,
     repository, workflow path, head_sha).  Forged or mismatched evidence is
     rejected.
  3. Every mandatory CI job completed successfully for that run.  A workflow-
     level ``conclusion=success`` alone is not enough.

When any condition cannot be confirmed the script outputs ``ci_verified=false``
and the release falls back to ``./gradlew build``.  That fallback is the Gradle
gate set only — it is NOT a substitute for the dedicated-server, client,
shield-boundary, or protected-jar CI jobs.  See docs/RUNNERS.md.

Standard library only (plus the ``gh`` CLI already available on the runner).
"""

from __future__ import annotations

import argparse
import io
import json
import os
import re
import subprocess
import sys
import zipfile

# ---------------------------------------------------------------------------
# Constants
# ---------------------------------------------------------------------------

MANDATORY_JOBS = frozenset({
    "Repository integrity",
    "Build, checks, and unit tests",
    "Headless dedicated-server smoke",
    "Issue 134 client smoke and hull evidence",
    "Issue 267 shield-boundary live TNT",
    "Issue 702 protected jar",
})

PROVENANCE_ARTIFACT = "ci-checkout-provenance"
PROVENANCE_FILENAME = "ci-checkout-provenance.json"
PROVENANCE_SCHEMA = "voidcraft.ci-checkout-provenance.v1"
WORKFLOW_PATH = ".github/workflows/ci.yml"

# Bound release-time API cost: 5 pages × 20 = 100 most recent successful runs.
RUNS_PER_PAGE = 20
MAX_RUN_PAGES = 5
ARTIFACTS_PER_PAGE = 100
MAX_ARTIFACT_PAGES = 5
JOBS_PER_PAGE = 100
MAX_JOB_PAGES = 5

_SHA40 = re.compile(r"^[0-9a-f]{40}$")


# ---------------------------------------------------------------------------
# Git helpers
# ---------------------------------------------------------------------------

def get_git_tree(commit_ref: str) -> str:
    """Returns the tree SHA for *commit_ref*, or '' on failure."""
    try:
        output = subprocess.check_output(
            ["git", "rev-parse", commit_ref + "^{tree}"],
            stderr=subprocess.DEVNULL,
            text=True,
        )
        return output.strip().lower()
    except subprocess.SubprocessError:
        return ""


def get_git_commit_and_tree(commit_ref: str = "HEAD") -> tuple[str, str]:
    """Returns (commit_sha, tree_id) for the given commit ref."""
    try:
        commit_sha = subprocess.check_output(
            ["git", "rev-parse", commit_ref],
            stderr=subprocess.DEVNULL,
            text=True,
        ).strip().lower()
    except subprocess.SubprocessError:
        commit_sha = (commit_ref or "").strip().lower()

    tree_id = get_git_tree(commit_sha) if commit_sha else ""
    return commit_sha, tree_id


def get_commit_parents(commit_sha: str) -> set[str]:
    """Parent SHAs of *commit_sha* from the local clone, or an empty set."""
    try:
        output = subprocess.check_output(
            ["git", "rev-list", "--parents", "-n", "1", commit_sha],
            stderr=subprocess.DEVNULL,
            text=True,
        )
    except subprocess.SubprocessError:
        return set()
    return {sha.lower() for sha in output.split()[1:]}


def prioritise_runs(runs: list, commit_sha: str) -> list:
    """Put the runs most likely to have tested *commit_sha*'s tree first.

    A merge commit's second parent is the pull request's head, and a manual CI
    run on the release commit has it as head_sha.  Ordering only: every run is
    still verified the same way, so this changes API cost, never the verdict.
    """
    related = {commit_sha.lower()} | get_commit_parents(commit_sha)
    return sorted(
        runs,
        key=lambda run: 0 if str(run.get("head_sha") or "").lower() in related else 1,
    )


# ---------------------------------------------------------------------------
# GitHub API
# ---------------------------------------------------------------------------

class GhApiError(Exception):
    """Raised when ``gh api`` fails (network, auth, rate limit, HTTP error)."""


def _gh_api(endpoint: str, *, raw: bool = False):
    """Call ``gh api`` and return parsed JSON (or raw bytes when *raw*).

    Raises GhApiError on any failure so callers can fall back safely.
    """
    # -H belongs to the gh api subcommand, not the top-level gh CLI.
    cmd = ["gh", "api"]
    if raw:
        cmd.extend(["-H", "Accept: application/vnd.github+json"])
    cmd.append(endpoint)
    try:
        res = subprocess.run(cmd, capture_output=True, check=False)
    except OSError as exc:
        raise GhApiError(f"gh api {endpoint}: {exc}") from exc

    if res.returncode != 0:
        err = (res.stderr or res.stdout or b"").decode("utf-8", "replace").strip()
        lower = err.lower()
        kind = "API error"
        if "rate limit" in lower or "api rate limit" in lower or "403" in lower:
            kind = "rate limit / forbidden"
        raise GhApiError(f"gh api {endpoint}: {kind}: {err[:500]}")

    if raw:
        return res.stdout

    try:
        return json.loads(res.stdout.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise GhApiError(f"gh api {endpoint}: invalid JSON: {exc}") from exc


def _gh_api_or_none(endpoint: str):
    try:
        return _gh_api(endpoint)
    except GhApiError as exc:
        print(f"Warning: {exc}", file=sys.stderr)
        return None


def query_ci_runs(repo: str, max_pages: int = MAX_RUN_PAGES) -> list:
    """Return recent successful completed ci.yml runs, newest first.

    Paginated and bounded.  Returns [] on API failure (safe fallback).
    """
    runs: list = []
    try:
        for page in range(1, max_pages + 1):
            data = _gh_api(
                f"repos/{repo}/actions/workflows/ci.yml/runs"
                f"?status=success&per_page={RUNS_PER_PAGE}&page={page}"
            )
            batch = data.get("workflow_runs") or []
            for run in batch:
                if run.get("conclusion") != "success":
                    continue
                # Defence in depth: only trust the CI workflow file we know.
                path = run.get("path") or ""
                if path and path != WORKFLOW_PATH:
                    continue
                runs.append(run)
            if len(batch) < RUNS_PER_PAGE:
                break
    except GhApiError as exc:
        print(f"Warning: query_ci_runs failed: {exc}", file=sys.stderr)
        return []
    return runs


def query_run_jobs(repo: str, run_id):
    """Return the latest execution of every job in a workflow run.

    ``filter=latest`` is what decides the run's own conclusion: after "re-run
    failed jobs" it reports the re-run jobs' new results and the jobs carried
    over from the earlier attempt, so a job cannot be hidden by a stale attempt.
    Returns None on API failure so the caller treats the run as unverified.
    """
    base = (
        f"repos/{repo}/actions/runs/{run_id}/jobs"
        f"?filter=latest&per_page={JOBS_PER_PAGE}"
    )

    all_jobs: list = []
    try:
        for page in range(1, MAX_JOB_PAGES + 1):
            data = _gh_api(f"{base}&page={page}" if page > 1 else base)
            jobs = data.get("jobs") or []
            all_jobs.extend(jobs)
            total = data.get("total_count", len(all_jobs))
            if len(all_jobs) >= total or len(jobs) < JOBS_PER_PAGE:
                break
    except GhApiError as exc:
        print(f"Warning: query_run_jobs({run_id}): {exc}", file=sys.stderr)
        return None
    return all_jobs


def list_run_artifacts(repo: str, run_id) -> list | None:
    """List artifacts for a run.  None on API failure; [] if none exist."""
    artifacts: list = []
    try:
        for page in range(1, MAX_ARTIFACT_PAGES + 1):
            data = _gh_api(
                f"repos/{repo}/actions/runs/{run_id}/artifacts"
                f"?per_page={ARTIFACTS_PER_PAGE}&page={page}"
            )
            batch = data.get("artifacts") or []
            artifacts.extend(batch)
            total = data.get("total_count", len(artifacts))
            if len(artifacts) >= total or len(batch) < ARTIFACTS_PER_PAGE:
                break
    except GhApiError as exc:
        print(f"Warning: list_run_artifacts({run_id}): {exc}", file=sys.stderr)
        return None
    return artifacts


def download_artifact_zip(repo: str, artifact_id) -> bytes | None:
    """Download an artifact zip as bytes, or None on failure."""
    try:
        return _gh_api(
            f"repos/{repo}/actions/artifacts/{artifact_id}/zip",
            raw=True,
        )
    except GhApiError as exc:
        print(f"Warning: download artifact {artifact_id}: {exc}", file=sys.stderr)
        return None


# ---------------------------------------------------------------------------
# Provenance
# ---------------------------------------------------------------------------

def parse_provenance_bytes(payload: bytes) -> dict | None:
    """Parse and schema-check provenance JSON bytes.  None if malformed."""
    try:
        doc = json.loads(payload.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        return None
    if not isinstance(doc, dict):
        return None
    if doc.get("schema") != PROVENANCE_SCHEMA:
        return None
    return doc


def extract_provenance_from_zip(zip_bytes: bytes) -> dict | None:
    """Extract and parse the provenance JSON from an artifact zip."""
    try:
        with zipfile.ZipFile(io.BytesIO(zip_bytes)) as zf:
            names = zf.namelist()
            # Prefer the canonical filename; otherwise a single .json entry.
            candidates = [n for n in names if n.endswith(PROVENANCE_FILENAME)]
            if not candidates:
                candidates = [
                    n for n in names
                    if n.endswith(".json") and not n.endswith("/")
                ]
            if len(candidates) != 1:
                return None
            return parse_provenance_bytes(zf.read(candidates[0]))
    except zipfile.BadZipFile:
        return None


def validate_provenance(doc: dict, run: dict, repo: str) -> tuple[bool, str]:
    """Cross-check provenance against the immutable Actions run record.

    Returns (ok, reason).  Rejects forged, mismatched, or incomplete evidence.
    """
    if not doc:
        return False, "empty provenance"

    required = (
        "schema",
        "run_id",
        "run_attempt",
        "workflow_path",
        "event_name",
        "repository",
        "head_sha",
        "checkout_sha",
        "checkout_tree",
    )
    missing = [k for k in required if k not in doc]
    if missing:
        return False, f"missing fields: {', '.join(missing)}"

    if doc.get("schema") != PROVENANCE_SCHEMA:
        return False, f"unexpected schema {doc.get('schema')!r}"

    try:
        doc_run_id = int(doc["run_id"])
        doc_attempt = int(doc["run_attempt"])
    except (TypeError, ValueError):
        return False, "run_id/run_attempt not integers"

    api_run_id = run.get("id")
    api_attempt = run.get("run_attempt", 1)
    try:
        api_run_id = int(api_run_id)
        api_attempt = int(api_attempt)
    except (TypeError, ValueError):
        return False, "API run id/attempt not integers"

    if doc_run_id != api_run_id:
        return False, f"run_id mismatch (doc={doc_run_id} api={api_run_id})"
    # A re-run keeps the run's GITHUB_SHA and ref, so every attempt checks out
    # the same commit.  "Re-run failed jobs" does not re-run Repository
    # integrity, so the provenance of a green attempt N is often recorded by an
    # earlier attempt.  An attempt from the future (or < 1) is never accepted.
    if doc_attempt < 1 or doc_attempt > api_attempt:
        return False, (
            f"run_attempt mismatch (doc={doc_attempt} api={api_attempt})"
        )

    if doc.get("repository") != repo:
        return False, f"repository mismatch ({doc.get('repository')!r})"

    if doc.get("workflow_path") != WORKFLOW_PATH:
        return False, f"workflow_path mismatch ({doc.get('workflow_path')!r})"

    api_path = run.get("path") or WORKFLOW_PATH
    if api_path != WORKFLOW_PATH:
        return False, f"API workflow path mismatch ({api_path!r})"

    for key in ("head_sha", "checkout_sha", "checkout_tree"):
        if not isinstance(doc.get(key), str):
            return False, f"{key} is not a string"

    head = str(doc.get("head_sha", "")).lower()
    checkout = str(doc.get("checkout_sha", "")).lower()
    tree = str(doc.get("checkout_tree", "")).lower()
    if not _SHA40.match(head):
        return False, "head_sha is not a 40-char hex SHA"
    if not _SHA40.match(checkout):
        return False, "checkout_sha is not a 40-char hex SHA"
    if not _SHA40.match(tree):
        return False, "checkout_tree is not a 40-char hex SHA"

    api_head = str(run.get("head_sha", "")).lower()
    if head != api_head:
        return False, f"head_sha mismatch (doc={head[:12]} api={api_head[:12]})"

    event = doc.get("event_name") or ""
    api_event = run.get("event") or ""
    if event != api_event:
        return False, f"event_name mismatch (doc={event!r} api={api_event!r})"

    # push / workflow_dispatch: Actions checks out head_sha itself.
    if event in ("push", "workflow_dispatch") and checkout != head:
        return False, (
            f"for {event}, checkout_sha must equal head_sha "
            f"({checkout[:12]} != {head[:12]})"
        )

    return True, "provenance ok"


def verify_checkout_commit(doc: dict, run: dict, repo: str) -> tuple[bool, str]:
    """Independently bind recorded checkout SHA/tree to immutable GitHub Git data.

    Artifact metadata alone is self-reported by code checked out from a PR.
    GitHub's commit API independently establishes that the recorded tree belongs
    to the recorded checkout commit.  For PR CI, also require the GitHub-signed
    synthetic merge commit to have the CI run's PR head as second parent.
    This fails closed if GitHub cannot verify the commit.
    """
    checkout = doc["checkout_sha"].lower()
    tree = doc["checkout_tree"].lower()
    try:
        commit = _gh_api(f"repos/{repo}/git/commits/{checkout}")
    except GhApiError as exc:
        return False, f"checkout commit API unavailable: {exc}"

    if not isinstance(commit, dict) or str(commit.get("sha", "")).lower() != checkout:
        return False, "checkout commit SHA not verified by GitHub"
    actual_tree = str((commit.get("tree") or {}).get("sha", "")).lower()
    if actual_tree != tree:
        return False, "checkout tree disagrees with GitHub commit tree"

    event = doc.get("event_name")
    if event == "pull_request":
        parents = commit.get("parents") or []
        expected_head = str(run.get("head_sha") or "").lower()
        if (len(parents) != 2
                or str(parents[1].get("sha", "")).lower() != expected_head):
            return False, "PR merge commit parents do not match CI run head"
        # GitHub creates and signs refs/pull/N/merge.  A PR-authored arbitrary
        # merge commit must not count as independent proof of CI checkout.
        if (commit.get("verification") or {}).get("verified") is not True:
            return False, "PR checkout merge signature is not verified"
        committer = commit.get("committer") or {}
        if (committer.get("name") != "GitHub"
                or committer.get("email") != "noreply@github.com"):
            return False, "PR checkout commit was not created by GitHub"

        # The run's PR association can be absent in historical API responses.
        # When it is present, cross-check the base parent as added protection.
        base_shas = {
            str((pr.get("base") or {}).get("sha", "")).lower()
            for pr in (run.get("pull_requests") or [])
            if (pr.get("base") or {}).get("sha")
        }
        if base_shas and str(parents[0].get("sha", "")).lower() not in base_shas:
            return False, "PR merge commit base is not the recorded CI run base"

    return True, "GitHub checkout commit/tree verified"


def load_run_provenance(repo: str, run: dict) -> tuple[dict | None, str]:
    """Download and validate the ci-checkout-provenance artifact for *run*.

    Returns (doc, detail).  doc is None when evidence is missing, expired,
    forged, or cannot be validated — caller must not fast-path.
    """
    run_id = run.get("id")
    artifacts = list_run_artifacts(repo, run_id)
    if artifacts is None:
        return None, "artifact list API failure"
    if not artifacts:
        return None, "no artifacts on run"

    candidates = [
        a for a in artifacts
        if a.get("name") == PROVENANCE_ARTIFACT and not a.get("expired")
    ]
    if not candidates:
        expired = [
            a for a in artifacts
            if a.get("name") == PROVENANCE_ARTIFACT and a.get("expired")
        ]
        if expired:
            return None, "provenance artifact expired"
        return None, "provenance artifact missing"

    # Prefer the newest artifact of that name (re-runs can leave several).
    candidates.sort(key=lambda a: a.get("created_at") or "", reverse=True)

    last_reason = "no usable provenance artifact"
    for art in candidates:
        art_id = art.get("id")
        # Defence: artifact must claim association with this run when present.
        wf = art.get("workflow_run") or {}
        if wf.get("id") not in (None, run_id) and int(wf.get("id")) != int(run_id):
            last_reason = "artifact workflow_run id mismatch"
            continue
        if (wf.get("head_sha")
                and str(wf["head_sha"]).lower() != str(run.get("head_sha") or "").lower()):
            last_reason = "artifact workflow_run head_sha mismatch"
            continue

        zip_bytes = download_artifact_zip(repo, art_id)
        if not zip_bytes:
            last_reason = "artifact download failed"
            continue

        doc = extract_provenance_from_zip(zip_bytes)
        if doc is None:
            last_reason = "artifact zip missing/malformed provenance JSON"
            continue

        ok, reason = validate_provenance(doc, run, repo)
        if not ok:
            last_reason = f"rejected: {reason}"
            continue

        ok, reason = verify_checkout_commit(doc, run, repo)
        if not ok:
            last_reason = f"rejected: {reason}"
            continue

        return doc, "validated provenance artifact and GitHub commit"

    return None, last_reason


def resolve_tested_tree(run: dict, repo: str) -> tuple[str, str]:
    """Return (tree_sha, source) for the tree CI actually checked out.

    Prefers the run-associated provenance artifact.  For push / workflow_dispatch
    runs that predate provenance, falls back to the run's head commit tree
    (head_sha IS what those events check out).  Never consults mutable PR
    merge_commit_sha / pull_requests[].

    Returns ("", reason) when the tested tree cannot be established trustworthily.
    """
    doc, detail = load_run_provenance(repo, run)
    if doc is not None:
        return doc["checkout_tree"].lower(), f"provenance ({detail})"

    event = run.get("event", "")
    head_sha = (run.get("head_sha") or "").lower()

    # Legacy / no-artifact path: only safe when the event checks out head_sha.
    if event in ("push", "workflow_dispatch") and head_sha:
        tree = get_git_tree(head_sha)
        if tree:
            return tree, f"legacy {event} head_sha local tree ({detail})"
        head_commit = run.get("head_commit") or {}
        api_tree = (head_commit.get("tree_id") or "").lower()
        if _SHA40.match(api_tree):
            return api_tree, f"legacy {event} head_commit.tree_id ({detail})"
        return "", f"legacy {event} tree unavailable ({detail})"

    # pull_request (and anything else) WITHOUT provenance: refuse.
    # Using the PR's current merge_commit_sha would reintroduce the critical
    # "historical CI run trusts newer untested code" bug; empty pull_requests[]
    # is also common in this repository's CI history.
    return "", f"no trustworthy provenance for event={event!r} ({detail})"


# ---------------------------------------------------------------------------
# Job verification
# ---------------------------------------------------------------------------

def verify_mandatory_jobs(jobs) -> tuple[bool, str]:
    """True only when every mandatory job is present, completed, and successful."""
    if jobs is None:
        return False, "could not query jobs (API failure)"

    job_status = {}
    for job in jobs:
        name = job.get("name", "")
        # First occurrence wins; later duplicates (re-runs) should not hide a
        # failure if the API ever returns mixed attempts.
        if name and name not in job_status:
            job_status[name] = (
                job.get("conclusion"),
                job.get("status", ""),
            )

    missing = []
    not_success = []
    for required in sorted(MANDATORY_JOBS):
        if required not in job_status:
            missing.append(required)
            continue
        conclusion, status = job_status[required]
        if status != "completed" or conclusion != "success":
            not_success.append(f"{required} ({conclusion or status})")

    parts = []
    if missing:
        parts.append("missing: " + ", ".join(missing))
    if not_success:
        parts.append("not successful: " + ", ".join(not_success))
    if parts:
        return False, "; ".join(parts)
    return True, "all mandatory jobs passed"


# ---------------------------------------------------------------------------
# Outputs
# ---------------------------------------------------------------------------

def write_outputs(output_file, verified, url="", run_num="") -> None:
    """Write GitHub Actions step outputs."""
    if not output_file:
        return
    try:
        with open(output_file, "a", encoding="utf-8") as handle:
            handle.write(f"ci_verified={'true' if verified else 'false'}\n")
            handle.write(f"ci_run_url={url}\n")
            handle.write(f"ci_run_number={run_num}\n")
    except OSError as exc:
        print(f"Warning: could not write to GITHUB_OUTPUT: {exc}", file=sys.stderr)


# ---------------------------------------------------------------------------
# Main
# ---------------------------------------------------------------------------

def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--commit",
        default=os.environ.get("GITHUB_SHA", "HEAD"),
        help="Commit SHA or ref to verify (default: GITHUB_SHA or HEAD)",
    )
    parser.add_argument(
        "--repo",
        default=os.environ.get(
            "GITHUB_REPOSITORY", "K2-Rocket-Apps/voidcraft-prime"
        ),
        help="Repository in owner/name format",
    )
    args = parser.parse_args(argv)

    commit_sha, tree_id = get_git_commit_and_tree(args.commit)
    print(
        f"Checking CI status for commit {commit_sha[:8]} "
        f"(tree {tree_id[:8] if tree_id else 'unknown'}) on {args.repo}..."
    )

    output_file = os.environ.get("GITHUB_OUTPUT")

    if not tree_id:
        print("Cannot determine tree for release commit; falling back to full build.")
        write_outputs(output_file, False)
        return 0

    runs = query_ci_runs(args.repo)
    if not runs:
        print(
            "No successful CI runs found (or API unavailable); "
            "falling back to full build."
        )
        write_outputs(output_file, False)
        return 0

    for run in prioritise_runs(runs, commit_sha):
        run_id = run.get("id", "")
        run_num = run.get("run_number", "")
        run_url = run.get("html_url", "")
        run_head = (run.get("head_sha") or "")[:8]
        run_attempt = run.get("run_attempt", 1)
        event = run.get("event", "unknown")

        tested_tree, tree_source = resolve_tested_tree(run, args.repo)
        if not tested_tree:
            print(
                f"Skip CI run #{run_num} (id {run_id}, {event}, head {run_head}): "
                f"{tree_source}"
            )
            continue
        if tested_tree != tree_id:
            print(
                f"Skip CI run #{run_num}: tested tree {tested_tree[:8]} "
                f"!= release tree {tree_id[:8]} ({tree_source})"
            )
            continue

        print(
            f"Tree match: CI run #{run_num} attempt {run_attempt} "
            f"({event}, head {run_head}) tested tree {tested_tree[:8]} "
            f"via {tree_source}."
        )

        jobs = query_run_jobs(args.repo, run_id)
        jobs_ok, jobs_detail = verify_mandatory_jobs(jobs)
        if not jobs_ok:
            print(
                f"REJECT: CI run #{run_num} tree matches but jobs incomplete: "
                f"{jobs_detail}. Continuing search..."
            )
            continue

        print(
            f"VERIFIED: CI run #{run_num} ({run_url}) — "
            f"tree match confirmed, {jobs_detail}."
        )
        write_outputs(output_file, True, run_url, run_num)
        return 0

    print(
        "No matching, fully-verified CI run found; "
        "release will run full Gradle build gates."
    )
    write_outputs(output_file, False)
    return 0


def guarded_main(argv: list[str] | None = None) -> int:
    """Run main(); any unexpected error means "not verified", never a crash.

    The release must fall back to ./gradlew build when the verifier itself is
    broken (an API shape it did not expect, a malformed artifact), rather than
    either failing the release or leaving ci_verified unset.
    """
    try:
        return main(argv)
    except Exception as exc:  # noqa: BLE001 - fail closed on anything
        print(
            f"Warning: CI verification raised {type(exc).__name__}: {exc}; "
            "falling back to full build.",
            file=sys.stderr,
        )
        write_outputs(os.environ.get("GITHUB_OUTPUT"), False)
        return 0


if __name__ == "__main__":
    sys.exit(guarded_main())
