#!/usr/bin/env python3
"""Checks whether GitHub Actions CI (ci.yml) has already passed for a commit or tree.

Used by .github/workflows/release.yml to determine whether the release job can safely
skip re-running the full Gradle build (assemble + packaging/pin checks only) or must
fall back to './gradlew build' when releasing code that hasn't been verified by a
complete CI run.

Verification means:
  1. A ci.yml run tested the EXACT same git tree as the release commit.  For
     pull-request CI the tested tree is the merge commit's tree (refs/pull/N/merge),
     NOT the PR head commit's tree — the two differ when the target branch has other
     commits.  The script resolves the actual tested tree for each run event type.
  2. Every mandatory CI job completed successfully.  A workflow-level conclusion of
     'success' is not sufficient: conditional jobs may be skipped, and partial runs
     (cancelled, missing, failed jobs) must not be treated as verified.

When either condition cannot be confirmed the script outputs ci_verified=false and
the release workflow falls back to the full Gradle build — the safe default.

Standard library only.
"""

import argparse
import json
import os
import subprocess
import sys

# ---------------------------------------------------------------------------
# CI workflow mandatory jobs — every one of these must complete successfully
# for the fast release path.  The names match ci.yml's job keys.
# ---------------------------------------------------------------------------
MANDATORY_JOBS = frozenset({
    "Repository integrity",
    "Build, checks, and unit tests",
    "Headless dedicated-server smoke",
    "Issue 134 client smoke and hull evidence",
    "Issue 267 shield-boundary live TNT",
    "Issue 702 protected jar",
})


def get_git_tree(commit_ref):
    """Returns the tree SHA for *commit_ref*, or '' on failure."""
    try:
        output = subprocess.check_output(
            ["git", "rev-parse", commit_ref + "^{tree}"],
            stderr=subprocess.DEVNULL,
            text=True,
        )
        return output.strip()
    except subprocess.SubprocessError:
        return ""


def get_git_commit_and_tree(commit_ref="HEAD"):
    """Returns (commit_sha, tree_id) for the given commit ref."""
    try:
        commit_sha = subprocess.check_output(
            ["git", "rev-parse", commit_ref],
            stderr=subprocess.DEVNULL,
            text=True,
        ).strip()
    except subprocess.SubprocessError:
        commit_sha = commit_ref

    tree_id = get_git_tree(commit_sha)
    return commit_sha, tree_id


def _gh_api(endpoint):
    """Call ``gh api`` and return the parsed JSON, or None on failure."""
    cmd = ["gh", "api", endpoint]
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, check=True)
        return json.loads(res.stdout)
    except Exception as exc:
        print(f"Warning: gh api {endpoint}: {exc}", file=sys.stderr)
        return None


def query_ci_runs(repo):
    """Queries recent successful completed ci.yml workflow runs via gh CLI.

    Returns a list of run dicts with ``conclusion == 'success'``, most recent
    first.  Returns an empty list on any API or network failure.
    """
    data = _gh_api(
        f"repos/{repo}/actions/workflows/ci.yml/runs?status=success&per_page=10"
    )
    if data is None:
        return []
    runs = data.get("workflow_runs", [])
    return [r for r in runs if r.get("conclusion") == "success"]


def query_run_jobs(repo, run_id):
    """Returns the list of job dicts for a workflow run, handling pagination."""
    all_jobs = []
    page = 1
    while True:
        data = _gh_api(
            f"repos/{repo}/actions/runs/{run_id}/jobs?per_page=100&page={page}"
        )
        if data is None:
            return None  # API failure — caller must treat as unverified
        jobs = data.get("jobs", [])
        all_jobs.extend(jobs)
        if len(all_jobs) >= data.get("total_count", 0):
            break
        if not jobs:
            break
        page += 1
    return all_jobs


def resolve_tested_tree(run, repo):
    """Return the git tree SHA that *run* actually checked out and tested.

    For ``pull_request`` events CI checks out the merge commit
    (``refs/pull/N/merge``), whose tree differs from the PR head's tree when
    the target branch has additional commits.  The API's ``head_sha`` and
    ``head_commit.tree_id`` refer to the PR head — not the merge commit — so
    they cannot be used directly.

    For ``push`` and ``workflow_dispatch`` events the head commit IS the tested
    commit, so ``head_commit.tree_id`` is correct (and we also verify it
    locally when the commit is reachable).

    Returns the tree SHA string, or '' if it cannot be determined.
    """
    event = run.get("event", "")
    head_sha = run.get("head_sha", "")

    if event == "pull_request":
        # The merge commit's tree is what CI actually tested.  We can obtain it
        # from the pull_requests array attached to the run.
        prs = run.get("pull_requests") or []
        for pr_ref in prs:
            pr_number = pr_ref.get("number")
            if not pr_number:
                continue
            pr_data = _gh_api(f"repos/{repo}/pulls/{pr_number}")
            if pr_data is None:
                continue
            merge_sha = pr_data.get("merge_commit_sha", "")
            if not merge_sha:
                continue
            # Try to resolve the merge commit's tree locally (the checkout has
            # the full history of the target branch, and merged PRs' merge
            # commits are often reachable).
            tree = get_git_tree(merge_sha)
            if tree:
                return tree
            # If the merge commit isn't reachable locally (e.g. the merge ref
            # was garbage-collected), fall back to the API.  The commit API
            # exposes the tree SHA.
            commit_data = _gh_api(f"repos/{repo}/git/commits/{merge_sha}")
            if commit_data and commit_data.get("tree", {}).get("sha"):
                return commit_data["tree"]["sha"]
        # Could not resolve the merge commit's tree — cannot verify.
        return ""

    # push or workflow_dispatch: head_sha IS the tested commit.
    # Prefer the local tree (more trustworthy), fall back to the API value.
    if head_sha:
        tree = get_git_tree(head_sha)
        if tree:
            return tree
    head_commit = run.get("head_commit") or {}
    return head_commit.get("tree_id", "")


def verify_mandatory_jobs(jobs):
    """Check that every mandatory CI job completed successfully.

    Returns (ok, details) where *ok* is True only when every mandatory job
    is present and concluded ``success``.  *details* is a human-readable
    string explaining what was found.
    """
    if jobs is None:
        return False, "could not query jobs (API failure)"

    job_status = {}
    for job in jobs:
        name = job.get("name", "")
        conclusion = job.get("conclusion")
        status = job.get("status", "")
        job_status[name] = (conclusion, status)

    missing = []
    not_success = []

    for required in sorted(MANDATORY_JOBS):
        if required not in job_status:
            missing.append(required)
        else:
            conclusion, status = job_status[required]
            if conclusion != "success":
                not_success.append(f"{required} ({conclusion or status})")

    parts = []
    if missing:
        parts.append("missing: " + ", ".join(missing))
    if not_success:
        parts.append("not successful: " + ", ".join(not_success))

    if parts:
        return False, "; ".join(parts)
    return True, "all mandatory jobs passed"


def write_outputs(output_file, verified, url="", run_num=""):
    """Write GitHub Actions step outputs."""
    if not output_file:
        return
    # GITHUB_OUTPUT may not exist yet on the first write (the runner creates it,
    # but during unit tests we provide our own path).
    try:
        with open(output_file, "a", encoding="utf-8") as f:
            f.write(f"ci_verified={'true' if verified else 'false'}\n")
            f.write(f"ci_run_url={url}\n")
            f.write(f"ci_run_number={run_num}\n")
    except OSError as exc:
        print(f"Warning: could not write to GITHUB_OUTPUT: {exc}", file=sys.stderr)


def main():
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
    args = parser.parse_args()

    commit_sha, tree_id = get_git_commit_and_tree(args.commit)
    print(
        f"Checking CI status for commit {commit_sha[:8]} "
        f"(tree {tree_id[:8] if tree_id else 'unknown'}) on {args.repo}..."
    )

    if not tree_id:
        print("Cannot determine tree for release commit; falling back to full build.")
        write_outputs(os.environ.get("GITHUB_OUTPUT"), False)
        return 0

    runs = query_ci_runs(args.repo)
    if not runs:
        print("No successful CI runs found (or API unavailable); falling back to full build.")
        write_outputs(os.environ.get("GITHUB_OUTPUT"), False)
        return 0

    output_file = os.environ.get("GITHUB_OUTPUT")

    for run in runs:
        run_id = run.get("id", "")
        run_num = run.get("run_number", "")
        run_url = run.get("html_url", "")
        run_head = run.get("head_sha", "")[:8]

        # --- Step 1: tree match -------------------------------------------
        tested_tree = resolve_tested_tree(run, args.repo)
        if not tested_tree:
            continue
        if tested_tree != tree_id:
            continue

        event = run.get("event", "unknown")
        print(
            f"Tree match: CI run #{run_num} ({event}, head {run_head}) "
            f"tested tree {tested_tree[:8]} == release tree {tree_id[:8]}."
        )

        # --- Step 2: verify every mandatory job passed --------------------
        jobs = query_run_jobs(args.repo, run_id)
        jobs_ok, jobs_detail = verify_mandatory_jobs(jobs)

        if not jobs_ok:
            print(
                f"REJECT: CI run #{run_num} tree matches but jobs incomplete: "
                f"{jobs_detail}. Continuing search..."
            )
            continue

        # --- Verified -----------------------------------------------------
        print(
            f"VERIFIED: CI run #{run_num} ({run_url}) — "
            f"tree match confirmed, {jobs_detail}."
        )
        write_outputs(output_file, True, run_url, run_num)
        return 0

    print("No matching, fully-verified CI run found; release will run full build gates.")
    write_outputs(output_file, False)
    return 0


if __name__ == "__main__":
    sys.exit(main())
