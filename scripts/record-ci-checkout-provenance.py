#!/usr/bin/env python3
"""Record immutable checkout provenance for a GitHub Actions CI run.

Written by .github/workflows/ci.yml immediately after actions/checkout so the
release verifier can learn the exact commit/tree that CI tested, without
consulting mutable pull-request metadata (merge_commit_sha, pull_requests[]).

The file is uploaded as the Actions artifact ``ci-checkout-provenance``. Only
the workflow run that produced it can create that artifact for that run id;
scripts/check-ci-verification.py cross-checks run_id, run_attempt, repository,
workflow path and head_sha against the Actions API before trusting the tree.
"""

from __future__ import annotations

import argparse
import json
import os
import subprocess
import sys

SCHEMA = "voidcraft.ci-checkout-provenance.v1"
WORKFLOW_PATH = ".github/workflows/ci.yml"
PROVENANCE_FILENAME = "ci-checkout-provenance.json"


def _git(*args: str) -> str:
    return subprocess.check_output(["git", *args], text=True).strip()


def _require_sha(name: str, value: str) -> str:
    value = (value or "").strip().lower()
    if len(value) != 40 or any(c not in "0123456789abcdef" for c in value):
        raise SystemExit(f"{name} must be a 40-char lowercase hex SHA, got {value!r}")
    return value


def build_provenance(
    *,
    run_id: int,
    run_attempt: int,
    workflow_name: str,
    event_name: str,
    repository: str,
    head_sha: str,
    ref: str,
    checkout_sha: str | None = None,
    checkout_tree: str | None = None,
) -> dict:
    """Build a provenance document from Actions identity + local git state."""
    if run_id <= 0:
        raise SystemExit(f"run_id must be positive, got {run_id}")
    if run_attempt <= 0:
        raise SystemExit(f"run_attempt must be positive, got {run_attempt}")
    if not repository or "/" not in repository:
        raise SystemExit(f"repository must be owner/name, got {repository!r}")
    if not event_name:
        raise SystemExit("event_name is required")
    if not workflow_name:
        raise SystemExit("workflow_name is required")

    head_sha = _require_sha("head_sha", head_sha)
    if checkout_sha is None:
        checkout_sha = _git("rev-parse", "HEAD")
    if checkout_tree is None:
        checkout_tree = _git("rev-parse", "HEAD^{tree}")
    checkout_sha = _require_sha("checkout_sha", checkout_sha)
    checkout_tree = _require_sha("checkout_tree", checkout_tree)

    # For push / workflow_dispatch, Actions checks out head_sha itself.
    if event_name in ("push", "workflow_dispatch") and checkout_sha != head_sha:
        raise SystemExit(
            f"for {event_name}, checkout_sha ({checkout_sha}) must equal "
            f"head_sha ({head_sha})"
        )

    return {
        "schema": SCHEMA,
        "run_id": int(run_id),
        "run_attempt": int(run_attempt),
        "workflow_name": workflow_name,
        "workflow_path": WORKFLOW_PATH,
        "event_name": event_name,
        "repository": repository,
        "head_sha": head_sha,
        "checkout_sha": checkout_sha,
        "checkout_tree": checkout_tree,
        "ref": ref or "",
    }


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--output",
        default=PROVENANCE_FILENAME,
        help=f"Path to write (default: {PROVENANCE_FILENAME})",
    )
    parser.add_argument(
        "--head-sha",
        default=os.environ.get("PROVENANCE_HEAD_SHA")
        or os.environ.get("GITHUB_SHA", ""),
        help="Event head SHA (PR head for pull_request; else GITHUB_SHA)",
    )
    args = parser.parse_args(argv)

    try:
        run_id = int(os.environ.get("GITHUB_RUN_ID", "0"))
        run_attempt = int(os.environ.get("GITHUB_RUN_ATTEMPT", "0"))
    except ValueError as exc:
        raise SystemExit(f"invalid GITHUB_RUN_ID/ATTEMPT: {exc}") from exc

    doc = build_provenance(
        run_id=run_id,
        run_attempt=run_attempt,
        workflow_name=os.environ.get("GITHUB_WORKFLOW", ""),
        event_name=os.environ.get("GITHUB_EVENT_NAME", ""),
        repository=os.environ.get("GITHUB_REPOSITORY", ""),
        head_sha=args.head_sha,
        ref=os.environ.get("GITHUB_REF", ""),
    )

    with open(args.output, "w", encoding="utf-8") as handle:
        json.dump(doc, handle, indent=2, sort_keys=True)
        handle.write("\n")

    print(
        f"Recorded CI checkout provenance: checkout={doc['checkout_sha'][:12]} "
        f"tree={doc['checkout_tree'][:12]} run={doc['run_id']} "
        f"attempt={doc['run_attempt']} event={doc['event_name']}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
