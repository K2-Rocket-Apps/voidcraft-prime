#!/usr/bin/env python3
"""Checks whether GitHub Actions CI (ci.yml) has already passed for a commit or tree.

Used by .github/workflows/release.yml to determine whether the release job can safely
skip re-running the full CI test suite (assemble + packaging/pin checks only) or must
fall back to './gradlew build' when releasing code that hasn't passed CI.

Standard library only.
"""

import argparse
import json
import os
import subprocess
import sys


def get_git_commit_and_tree(commit_ref="HEAD"):
    """Returns (commit_sha, tree_id) for the given commit ref."""
    try:
        commit_sha = subprocess.check_output(
            ["git", "rev-parse", commit_ref],
            stderr=subprocess.DEVNULL,
            text=True
        ).strip()
    except subprocess.SubprocessError:
        commit_sha = commit_ref

    try:
        tree_id = subprocess.check_output(
            ["git", "cat-file", "-p", commit_sha],
            stderr=subprocess.DEVNULL,
            text=True
        )
        for line in tree_id.splitlines():
            if line.startswith("tree "):
                return commit_sha, line.split()[1].strip()
    except subprocess.SubprocessError:
        pass

    return commit_sha, ""


def query_ci_runs(repo):
    """Queries recent successful completed ci.yml workflow runs via gh CLI."""
    cmd = [
        "gh", "api",
        f"repos/{repo}/actions/workflows/ci.yml/runs?status=success&per_page=50"
    ]
    try:
        res = subprocess.run(cmd, capture_output=True, text=True, check=True)
        data = json.loads(res.stdout)
        runs = data.get("workflow_runs", [])
        return [r for r in runs if r.get("conclusion") == "success"]
    except Exception as exc:
        print(f"Warning: Failed to query GitHub Actions API: {exc}", file=sys.stderr)
        return []


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--commit", default=os.environ.get("GITHUB_SHA", "HEAD"),
                        help="Commit SHA or ref to verify (default: GITHUB_SHA or HEAD)")
    parser.add_argument("--repo", default=os.environ.get("GITHUB_REPOSITORY", "K2-Rocket-Apps/voidcraft-prime"),
                        help="Repository in owner/name format")
    args = parser.parse_args()

    commit_sha, tree_id = get_git_commit_and_tree(args.commit)
    print(f"Checking CI status for commit {commit_sha[:8]} (tree {tree_id[:8] if tree_id else 'unknown'}) on {args.repo}...")

    runs = query_ci_runs(args.repo)
    verified_run = None

    for run in runs:
        if run.get("conclusion") != "success":
            continue

        run_head_sha = run.get("head_sha", "")
        head_commit = run.get("head_commit") or {}
        run_tree_id = head_commit.get("tree_id", "")

        # Check exact commit match (e.g. manual dispatch or push CI)
        if run_head_sha and run_head_sha == commit_sha:
            verified_run = run
            print(f"MATCH: CI run #{run.get('run_number')} ({run.get('html_url')}) passed for commit {commit_sha[:8]}.")
            break

        # Check tree equality (e.g. pull request run with identical tree)
        if tree_id and run_tree_id and run_tree_id == tree_id:
            verified_run = run
            print(f"MATCH: CI run #{run.get('run_number')} ({run.get('html_url')}) passed for matching tree {tree_id[:8]} (commit {run_head_sha[:8]}).")
            break

    output_file = os.environ.get("GITHUB_OUTPUT")
    if verified_run:
        url = verified_run.get("html_url", "")
        run_num = verified_run.get("run_number", "")
        if output_file and os.path.exists(output_file):
            with open(output_file, "a", encoding="utf-8") as f:
                f.write("ci_verified=true\n")
                f.write(f"ci_run_url={url}\n")
                f.write(f"ci_run_number={run_num}\n")
        print(f"CI verification confirmed (run #{run_num}: {url}).")
        return 0
    else:
        if output_file and os.path.exists(output_file):
            with open(output_file, "a", encoding="utf-8") as f:
                f.write("ci_verified=false\n")
                f.write("ci_run_url=\n")
                f.write("ci_run_number=\n")
        print("No matching successful CI run found; release will run full build gates.")
        return 0


if __name__ == "__main__":
    sys.exit(main())
