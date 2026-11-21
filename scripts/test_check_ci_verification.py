#!/usr/bin/env python3
"""Unit tests for scripts/check-ci-verification.py and provenance recording.

Coverage (release CI-reuse gate):

  1. Exact tested-tree match with all six mandatory jobs successful
  2. Matching tree but missing mandatory jobs
  3. Skipped / failed / cancelled / incomplete mandatory jobs
  4. PR revision A passes, B changes, B merges without CI (stale provenance)
  5. Target branch changes between CI and merge (tree mismatch)
  6. Regular / squash / rebase merge scenarios (provenance tree match)
  7. Historical successful CI run with pull_requests: []
  8. Wrong historical merge commit / forged tree rejected
  9. Expired or missing provenance evidence
 10. Mismatched workflow run / attempt
 11. API failures, pagination, rate limits
 12. Forged or untrusted provenance
 13. Correct GITHUB_OUTPUT true/false values
 14. Safe fallback whenever verification is uncertain
 15. Recorder produces schema-valid documents; Gradle wires these tests into check
"""

from __future__ import annotations

import importlib.util
import io
import json
import os
import sys
import tempfile
import unittest
import zipfile
from unittest.mock import Mock, patch

HERE = os.path.dirname(os.path.abspath(__file__))


def _load(name: str, filename: str):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, filename))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


CHECK = _load("check_ci_verification", "check-ci-verification.py")
RECORD = _load("record_ci_checkout_provenance", "record-ci-checkout-provenance.py")

TREE_RELEASE = "aaaa" * 10
TREE_OTHER = "bbbb" * 10
TREE_STALE = "cccc" * 10
COMMIT_RELEASE = "1111" * 10
COMMIT_PR_HEAD_A = "2222" * 10
COMMIT_PR_HEAD_B = "3333" * 10
COMMIT_MERGE_A = "4444" * 10
COMMIT_MERGE_B = "5555" * 10
RUN_URL = "https://github.com/K2-Rocket-Apps/voidcraft-prime/actions/runs/42"
REPO = "K2-Rocket-Apps/voidcraft-prime"
_SENTINEL = object()


# ---------------------------------------------------------------------------
# Fixtures shaped like real GitHub API payloads
# ---------------------------------------------------------------------------

def _make_run(
    run_id=42,
    run_number=100,
    event="pull_request",
    head_sha=COMMIT_PR_HEAD_A,
    tree_id="",
    conclusion="success",
    pull_requests=None,
    run_attempt=1,
    path=".github/workflows/ci.yml",
):
    """Build a workflow-run dict approximating the Actions REST shape."""
    return {
        "id": run_id,
        "run_number": run_number,
        "run_attempt": run_attempt,
        "event": event,
        "head_sha": head_sha,
        "head_commit": {
            "id": head_sha,
            "tree_id": tree_id or "",
            "message": "test",
        },
        "conclusion": conclusion,
        "status": "completed",
        "html_url": RUN_URL,
        "path": path,
        "name": "CI",
        # Real Voidcraft history often has this empty even for PR runs (#819).
        "pull_requests": [] if pull_requests is None else pull_requests,
    }


def _make_jobs(overrides=None):
    base = {name: ("success", "completed") for name in CHECK.MANDATORY_JOBS}
    if overrides:
        base.update(overrides)
    return [
        {
            "name": name,
            "conclusion": conc,
            "status": st,
            "id": idx,
        }
        for idx, (name, (conc, st)) in enumerate(base.items(), start=1)
    ]


def _provenance(
    *,
    run_id=42,
    run_attempt=1,
    event_name="pull_request",
    repository=REPO,
    head_sha=COMMIT_PR_HEAD_A,
    checkout_sha=COMMIT_MERGE_A,
    checkout_tree=TREE_RELEASE,
    workflow_path=".github/workflows/ci.yml",
    schema=CHECK.PROVENANCE_SCHEMA,
):
    return {
        "schema": schema,
        "run_id": run_id,
        "run_attempt": run_attempt,
        "workflow_name": "CI",
        "workflow_path": workflow_path,
        "event_name": event_name,
        "repository": repository,
        "head_sha": head_sha,
        "checkout_sha": checkout_sha,
        "checkout_tree": checkout_tree,
        "ref": "refs/pull/733/merge",
    }


def _zip_provenance(doc: dict) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as zf:
        zf.writestr(
            CHECK.PROVENANCE_FILENAME,
            json.dumps(doc, indent=2, sort_keys=True) + "\n",
        )
    return buf.getvalue()


def _artifact_meta(run_id=42, artifact_id=7, expired=False, name=None):
    return {
        "id": artifact_id,
        "name": name or CHECK.PROVENANCE_ARTIFACT,
        "expired": expired,
        "created_at": "2026-11-18T12:00:00Z",
        "workflow_run": {
            "id": run_id,
            "repository_id": 1,
            "head_sha": COMMIT_PR_HEAD_A,
        },
    }


def _git_commit(*, checkout_sha=COMMIT_MERGE_A, tree=TREE_RELEASE,
                head=COMMIT_PR_HEAD_A, base="6666" * 10, signed=True,
                github_committer=True):
    """GitHub git/commits/{sha} fixture for the CI synthetic merge commit."""
    return {
        "sha": checkout_sha,
        "tree": {"sha": tree},
        "parents": [{"sha": base}, {"sha": head}],
        "verification": {"verified": signed, "reason": "valid" if signed else "unsigned"},
        "committer": {
            "name": "GitHub" if github_committer else "Other",
            "email": "noreply@github.com" if github_committer else "other@example.com",
        },
    }


# ---------------------------------------------------------------------------
# Recorder
# ---------------------------------------------------------------------------

class TestRecordProvenance(unittest.TestCase):
    def test_build_provenance_pull_request(self):
        doc = RECORD.build_provenance(
            run_id=42,
            run_attempt=1,
            workflow_name="CI",
            event_name="pull_request",
            repository=REPO,
            head_sha=COMMIT_PR_HEAD_A,
            ref="refs/pull/1/merge",
            checkout_sha=COMMIT_MERGE_A,
            checkout_tree=TREE_RELEASE,
        )
        self.assertEqual(doc["schema"], RECORD.SCHEMA)
        self.assertEqual(doc["checkout_tree"], TREE_RELEASE)
        self.assertNotEqual(doc["checkout_sha"], doc["head_sha"])

    def test_push_requires_checkout_equals_head(self):
        with self.assertRaises(SystemExit):
            RECORD.build_provenance(
                run_id=1,
                run_attempt=1,
                workflow_name="CI",
                event_name="push",
                repository=REPO,
                head_sha=COMMIT_PR_HEAD_A,
                ref="refs/heads/develop",
                checkout_sha=COMMIT_MERGE_A,
                checkout_tree=TREE_RELEASE,
            )

    def test_rejects_short_sha(self):
        with self.assertRaises(SystemExit):
            RECORD.build_provenance(
                run_id=1,
                run_attempt=1,
                workflow_name="CI",
                event_name="push",
                repository=REPO,
                head_sha="abc",
                ref="refs/heads/develop",
                checkout_sha="abc",
                checkout_tree="abc",
            )


# ---------------------------------------------------------------------------
# Git helpers
# ---------------------------------------------------------------------------

class TestGetGitCommitAndTree(unittest.TestCase):
    def test_head(self):
        sha, tree = CHECK.get_git_commit_and_tree("HEAD")
        self.assertEqual(len(sha), 40)
        self.assertEqual(len(tree), 40)
        self.assertNotEqual(sha, tree)

    def test_nonexistent_ref_falls_back(self):
        sha, tree = CHECK.get_git_commit_and_tree("nonexistent_ref_12345")
        self.assertEqual(sha, "nonexistent_ref_12345")
        self.assertEqual(tree, "")


# ---------------------------------------------------------------------------
# Provenance validation / loading
# ---------------------------------------------------------------------------

class TestValidateProvenance(unittest.TestCase):
    def test_ok(self):
        run = _make_run()
        doc = _provenance()
        ok, reason = CHECK.validate_provenance(doc, run, REPO)
        self.assertTrue(ok, reason)

    def test_run_id_mismatch(self):
        ok, reason = CHECK.validate_provenance(
            _provenance(run_id=99), _make_run(), REPO
        )
        self.assertFalse(ok)
        self.assertIn("run_id mismatch", reason)

    def test_run_attempt_mismatch(self):
        ok, reason = CHECK.validate_provenance(
            _provenance(run_attempt=2), _make_run(run_attempt=1), REPO
        )
        self.assertFalse(ok)
        self.assertIn("run_attempt mismatch", reason)

    def test_earlier_attempt_of_a_rerun_accepted(self):
        # "Re-run failed jobs": Repository integrity (and its provenance) is
        # from attempt 1 while the run's latest attempt is 2. Same run, same
        # GITHUB_SHA, same checkout.
        ok, reason = CHECK.validate_provenance(
            _provenance(run_attempt=1), _make_run(run_attempt=2), REPO
        )
        self.assertTrue(ok, reason)

    def test_attempt_zero_rejected(self):
        ok, reason = CHECK.validate_provenance(
            _provenance(run_attempt=0), _make_run(run_attempt=2), REPO
        )
        self.assertFalse(ok)
        self.assertIn("run_attempt mismatch", reason)

    def test_non_string_sha_rejected(self):
        doc = _provenance()
        doc["checkout_sha"] = int("1" * 40)
        ok, reason = CHECK.validate_provenance(doc, _make_run(), REPO)
        self.assertFalse(ok)
        self.assertIn("not a string", reason)

    def test_head_sha_mismatch(self):
        ok, reason = CHECK.validate_provenance(
            _provenance(head_sha=COMMIT_PR_HEAD_B), _make_run(), REPO
        )
        self.assertFalse(ok)
        self.assertIn("head_sha mismatch", reason)

    def test_wrong_repository(self):
        ok, reason = CHECK.validate_provenance(
            _provenance(repository="evil/repo"), _make_run(), REPO
        )
        self.assertFalse(ok)
        self.assertIn("repository mismatch", reason)

    def test_wrong_workflow_path(self):
        ok, reason = CHECK.validate_provenance(
            _provenance(workflow_path=".github/workflows/evil.yml"),
            _make_run(),
            REPO,
        )
        self.assertFalse(ok)
        self.assertIn("workflow_path mismatch", reason)

    def test_wrong_schema(self):
        ok, reason = CHECK.validate_provenance(
            _provenance(schema="evil.v1"), _make_run(), REPO
        )
        self.assertFalse(ok)
        self.assertIn("schema", reason)

    def test_forged_tree_still_needs_cross_checks(self):
        """A doc with a plausible tree but wrong run binding is rejected."""
        doc = _provenance(checkout_tree=TREE_RELEASE, run_id=999)
        ok, _ = CHECK.validate_provenance(doc, _make_run(), REPO)
        self.assertFalse(ok)


class TestLoadRunProvenance(unittest.TestCase):
    def test_validated_artifact(self):
        run = _make_run(pull_requests=[])
        doc = _provenance()
        arts = [_artifact_meta()]
        with patch.object(CHECK, "list_run_artifacts", return_value=arts):
            with patch.object(
                CHECK, "download_artifact_zip", return_value=_zip_provenance(doc)
            ):
                with patch.object(CHECK, "_gh_api", return_value=_git_commit()):
                    loaded, detail = CHECK.load_run_provenance(REPO, run)
        self.assertIsNotNone(loaded)
        self.assertEqual(loaded["checkout_tree"], TREE_RELEASE)
        self.assertIn("validated", detail)

    def test_rejects_claimed_tree_not_in_signed_git_commit(self):
        run = _make_run()
        with patch.object(CHECK, "list_run_artifacts", return_value=[_artifact_meta()]):
            with patch.object(CHECK, "download_artifact_zip",
                              return_value=_zip_provenance(_provenance())):
                with patch.object(CHECK, "_gh_api", return_value=_git_commit(tree=TREE_OTHER)):
                    loaded, detail = CHECK.load_run_provenance(REPO, run)
        self.assertIsNone(loaded)
        self.assertIn("tree disagrees", detail)

    def test_missing_artifact(self):
        run = _make_run()
        with patch.object(CHECK, "list_run_artifacts", return_value=[]):
            loaded, detail = CHECK.load_run_provenance(REPO, run)
        self.assertIsNone(loaded)
        self.assertIn("no artifacts", detail)

    def test_expired_artifact(self):
        run = _make_run()
        arts = [_artifact_meta(expired=True)]
        with patch.object(CHECK, "list_run_artifacts", return_value=arts):
            loaded, detail = CHECK.load_run_provenance(REPO, run)
        self.assertIsNone(loaded)
        self.assertIn("expired", detail)

    def test_api_failure(self):
        with patch.object(CHECK, "list_run_artifacts", return_value=None):
            loaded, detail = CHECK.load_run_provenance(REPO, _make_run())
        self.assertIsNone(loaded)
        self.assertIn("API failure", detail)

    def test_malformed_zip_rejected(self):
        run = _make_run()
        with patch.object(
            CHECK, "list_run_artifacts", return_value=[_artifact_meta()]
        ):
            with patch.object(
                CHECK, "download_artifact_zip", return_value=b"not-a-zip"
            ):
                loaded, detail = CHECK.load_run_provenance(REPO, run)
        self.assertIsNone(loaded)
        self.assertIn("malformed", detail)

    def test_forged_provenance_in_zip_rejected(self):
        run = _make_run()
        forged = _provenance(run_id=999, checkout_tree=TREE_RELEASE)
        with patch.object(
            CHECK, "list_run_artifacts", return_value=[_artifact_meta()]
        ):
            with patch.object(
                CHECK,
                "download_artifact_zip",
                return_value=_zip_provenance(forged),
            ):
                loaded, detail = CHECK.load_run_provenance(REPO, run)
        self.assertIsNone(loaded)
        self.assertIn("rejected", detail)


# ---------------------------------------------------------------------------
# Immutable GitHub commit/tree verification and real CLI argument construction
# ---------------------------------------------------------------------------

class TestVerifyCheckoutCommit(unittest.TestCase):
    def test_signed_merge_with_correct_tree_and_head(self):
        with patch.object(CHECK, "_gh_api", return_value=_git_commit()) as api:
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(), REPO)
        self.assertTrue(ok, reason)
        api.assert_called_once_with(f"repos/{REPO}/git/commits/{COMMIT_MERGE_A}")

    def test_forged_tree_rejected_even_with_valid_run_metadata(self):
        with patch.object(CHECK, "_gh_api", return_value=_git_commit(tree=TREE_OTHER)):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(), REPO)
        self.assertFalse(ok)
        self.assertIn("tree disagrees", reason)

    def test_forged_checkout_sha_rejected(self):
        with patch.object(CHECK, "_gh_api", return_value=_git_commit(checkout_sha=COMMIT_MERGE_B)):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(), REPO)
        self.assertFalse(ok)
        self.assertIn("SHA not verified", reason)

    def test_wrong_head_parent_rejected(self):
        with patch.object(CHECK, "_gh_api", return_value=_git_commit(head=COMMIT_PR_HEAD_B)):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(), REPO)
        self.assertFalse(ok)
        self.assertIn("parents", reason)

    def test_unsigned_merge_rejected(self):
        with patch.object(CHECK, "_gh_api", return_value=_git_commit(signed=False)):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(), REPO)
        self.assertFalse(ok)
        self.assertIn("signature", reason)

    def test_other_verified_signer_rejected(self):
        # A GitHub "verified" signature by itself is not proof of GitHub's
        # synthetic merge machinery signing the checked-out commit.
        with patch.object(CHECK, "_gh_api", return_value=_git_commit(github_committer=False)):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(), REPO)
        self.assertFalse(ok)
        self.assertIn("not created by GitHub", reason)

    def test_recorded_base_parent_checked_when_available(self):
        run = _make_run(pull_requests=[{"number": 733, "base": {"sha": "7777" * 10}}])
        with patch.object(CHECK, "_gh_api", return_value=_git_commit()):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), run, REPO)
        self.assertFalse(ok)
        self.assertIn("base", reason)

    def test_empty_pr_association_still_verified(self):
        with patch.object(CHECK, "_gh_api", return_value=_git_commit()):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(pull_requests=[]), REPO)
        self.assertTrue(ok, reason)

    def test_commit_lookup_api_failure_causes_fallback(self):
        with patch.object(CHECK, "_gh_api", side_effect=CHECK.GhApiError("rate limit")):
            ok, reason = CHECK.verify_checkout_commit(_provenance(), _make_run(), REPO)
        self.assertFalse(ok)
        self.assertIn("API unavailable", reason)


class TestGhApiArguments(unittest.TestCase):
    def test_binary_artifact_download_uses_gh_api_subcommand_options(self):
        endpoint = "repos/owner/repo/actions/artifacts/123/zip"
        with patch.object(CHECK.subprocess, "run", return_value=Mock(returncode=0, stdout=b"ZIP", stderr=b"")) as process:
            data = CHECK._gh_api(endpoint, raw=True)
        self.assertEqual(data, b"ZIP")
        self.assertEqual(process.call_args.args[0], [
            "gh", "api", "-H", "Accept: application/vnd.github+json", endpoint,
        ])

    def test_json_request_still_uses_normal_gh_api(self):
        endpoint = "repos/owner/repo/actions/runs/123/jobs"
        with patch.object(CHECK.subprocess, "run", return_value=Mock(returncode=0, stdout=b'{"jobs":[]}', stderr=b"")) as process:
            data = CHECK._gh_api(endpoint)
        self.assertEqual(data, {"jobs": []})
        self.assertEqual(process.call_args.args[0], ["gh", "api", endpoint])


# ---------------------------------------------------------------------------
# resolve_tested_tree
# ---------------------------------------------------------------------------

class TestResolveTestedTree(unittest.TestCase):
    def test_uses_provenance_even_with_empty_pull_requests(self):
        """Finding 4: pull_requests: [] must not block exact-tree verification."""
        run = _make_run(pull_requests=[])
        doc = _provenance(checkout_tree=TREE_RELEASE)
        with patch.object(
            CHECK, "load_run_provenance", return_value=(doc, "validated")
        ):
            tree, source = CHECK.resolve_tested_tree(run, REPO)
        self.assertEqual(tree, TREE_RELEASE)
        self.assertIn("provenance", source)

    def test_pr_without_provenance_returns_empty(self):
        """Never fall back to mutable PR merge_commit_sha."""
        run = _make_run(pull_requests=[{"number": 733}])
        with patch.object(
            CHECK,
            "load_run_provenance",
            return_value=(None, "provenance artifact missing"),
        ):
            with patch.object(CHECK, "_gh_api") as mock_api:
                tree, source = CHECK.resolve_tested_tree(run, REPO)
        self.assertEqual(tree, "")
        self.assertIn("no trustworthy provenance", source)
        mock_api.assert_not_called()

    def test_stale_revision_a_cannot_verify_revision_b(
        self,
    ):
        """Finding 1: CI on revision A must not verify merged revision B.

        Provenance permanently records the merge tree CI checked out for A.
        After B is pushed and merged without CI, the release tree differs.
        """
        run = _make_run(head_sha=COMMIT_PR_HEAD_A, pull_requests=[])
        # Provenance from the historical run still names A's merge tree.
        doc = _provenance(
            head_sha=COMMIT_PR_HEAD_A,
            checkout_sha=COMMIT_MERGE_A,
            checkout_tree=TREE_STALE,  # A's tested tree
        )
        with patch.object(
            CHECK, "load_run_provenance", return_value=(doc, "validated")
        ):
            tree, _ = CHECK.resolve_tested_tree(run, REPO)
        self.assertEqual(tree, TREE_STALE)
        self.assertNotEqual(tree, TREE_RELEASE)

    def test_push_legacy_head_tree_without_provenance(self):
        run = _make_run(
            event="push",
            head_sha=COMMIT_RELEASE,
            tree_id=TREE_RELEASE,
            pull_requests=[],
        )
        with patch.object(
            CHECK,
            "load_run_provenance",
            return_value=(None, "provenance artifact missing"),
        ):
            with patch.object(CHECK, "get_git_tree", return_value=TREE_RELEASE):
                tree, source = CHECK.resolve_tested_tree(run, REPO)
        self.assertEqual(tree, TREE_RELEASE)
        self.assertIn("legacy push", source)

    def test_workflow_dispatch_legacy_api_tree(self):
        run = _make_run(
            event="workflow_dispatch",
            head_sha=COMMIT_RELEASE,
            tree_id=TREE_RELEASE,
            pull_requests=[],
        )
        with patch.object(
            CHECK,
            "load_run_provenance",
            return_value=(None, "provenance artifact missing"),
        ):
            with patch.object(CHECK, "get_git_tree", return_value=""):
                tree, source = CHECK.resolve_tested_tree(run, REPO)
        self.assertEqual(tree, TREE_RELEASE)
        self.assertIn("legacy workflow_dispatch", source)

    def test_squash_merge_matches_provenance_tree(self):
        """Squash/rebase/merge: release tree equals CI checkout_tree when base
        did not move; provenance supplies that tree without PR metadata."""
        run = _make_run(event="pull_request", pull_requests=[])
        doc = _provenance(checkout_tree=TREE_RELEASE)
        with patch.object(
            CHECK, "load_run_provenance", return_value=(doc, "validated")
        ):
            tree, _ = CHECK.resolve_tested_tree(run, REPO)
        self.assertEqual(tree, TREE_RELEASE)

    def test_target_branch_changed_between_ci_and_merge(self):
        """Base moved: CI merge tree != release tree → no match at main()."""
        run = _make_run(pull_requests=[])
        doc = _provenance(checkout_tree=TREE_OTHER)
        with patch.object(
            CHECK, "load_run_provenance", return_value=(doc, "validated")
        ):
            tree, _ = CHECK.resolve_tested_tree(run, REPO)
        self.assertEqual(tree, TREE_OTHER)
        self.assertNotEqual(tree, TREE_RELEASE)


# ---------------------------------------------------------------------------
# Mandatory jobs
# ---------------------------------------------------------------------------

class TestVerifyMandatoryJobs(unittest.TestCase):
    def test_all_pass(self):
        ok, detail = CHECK.verify_mandatory_jobs(_make_jobs())
        self.assertTrue(ok)
        self.assertIn("all mandatory jobs passed", detail)

    def test_skipped(self):
        jobs = _make_jobs(
            {"Build, checks, and unit tests": ("skipped", "completed")}
        )
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("skipped", detail)

    def test_cancelled(self):
        jobs = _make_jobs(
            {"Headless dedicated-server smoke": ("cancelled", "completed")}
        )
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("cancelled", detail)

    def test_failed(self):
        jobs = _make_jobs({"Repository integrity": ("failure", "completed")})
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("failure", detail)

    def test_incomplete_status(self):
        jobs = _make_jobs(
            {"Issue 702 protected jar": (None, "in_progress")}
        )
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("Issue 702 protected jar", detail)

    def test_missing(self):
        jobs = [j for j in _make_jobs() if j["name"] != "Issue 702 protected jar"]
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("missing", detail)

    def test_api_failure(self):
        ok, detail = CHECK.verify_mandatory_jobs(None)
        self.assertFalse(ok)
        self.assertIn("API failure", detail)

    def test_extra_jobs_ignored(self):
        jobs = _make_jobs()
        jobs.append(
            {"name": "Optional bonus", "conclusion": "failure", "status": "completed"}
        )
        ok, _ = CHECK.verify_mandatory_jobs(jobs)
        self.assertTrue(ok)


# ---------------------------------------------------------------------------
# main() integration
# ---------------------------------------------------------------------------

class TestMain(unittest.TestCase):
    def _run_main(
        self,
        runs,
        *,
        resolve_side_effect=None,
        resolve_tree=TREE_RELEASE,
        jobs_per_run=_SENTINEL,
        release_tree=TREE_RELEASE,
    ):
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as handle:
            output_path = handle.name
        try:
            env = {
                "GITHUB_OUTPUT": output_path,
                "GITHUB_SHA": COMMIT_RELEASE,
                "GITHUB_REPOSITORY": REPO,
            }
            effective_jobs = (
                _make_jobs() if jobs_per_run is _SENTINEL else jobs_per_run
            )

            def default_resolve(run, repo):
                return resolve_tree, "test"

            resolve = (
                resolve_side_effect
                if resolve_side_effect is not None
                else default_resolve
            )

            with patch.dict(os.environ, env, clear=False):
                with patch.object(
                    CHECK,
                    "get_git_commit_and_tree",
                    return_value=(COMMIT_RELEASE, release_tree),
                ):
                    with patch.object(CHECK, "query_ci_runs", return_value=runs):
                        with patch.object(
                            CHECK, "resolve_tested_tree", side_effect=resolve
                        ):
                            with patch.object(
                                CHECK,
                                "query_run_jobs",
                                return_value=effective_jobs,
                            ):
                                with patch("sys.argv", ["check-ci-verification.py"]):
                                    code = CHECK.main()
            with open(output_path, encoding="utf-8") as handle:
                output = handle.read()
        finally:
            os.unlink(output_path)
        return code, output

    def test_verified_exact_tree_and_all_jobs(self):
        code, output = self._run_main([_make_run(pull_requests=[])])
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=true", output)
        self.assertIn(f"ci_run_url={RUN_URL}", output)
        self.assertNotIn("ci_verified=false", output)

    def test_tree_match_missing_jobs(self):
        jobs = [
            j for j in _make_jobs()
            if j["name"] != "Issue 267 shield-boundary live TNT"
        ]
        code, output = self._run_main([_make_run()], jobs_per_run=jobs)
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)

    def test_skipped_job_never_verified(self):
        jobs = _make_jobs(
            {"Issue 267 shield-boundary live TNT": ("skipped", "completed")}
        )
        code, output = self._run_main([_make_run()], jobs_per_run=jobs)
        self.assertIn("ci_verified=false", output)

    def test_revision_a_does_not_verify_revision_b(self):
        """Historical run for A (TREE_STALE) must not verify release B."""
        runs = [_make_run(head_sha=COMMIT_PR_HEAD_A, pull_requests=[])]

        def resolve(run, repo):
            return TREE_STALE, "provenance (rev A)"

        code, output = self._run_main(
            runs,
            resolve_side_effect=resolve,
            release_tree=TREE_RELEASE,
        )
        self.assertIn("ci_verified=false", output)
        self.assertNotIn("ci_verified=true", output)

    def test_empty_pull_requests_can_verify_with_provenance(self):
        code, output = self._run_main([_make_run(pull_requests=[])])
        self.assertIn("ci_verified=true", output)

    def test_no_runs(self):
        code, output = self._run_main([])
        self.assertIn("ci_verified=false", output)

    def test_jobs_api_failure(self):
        code, output = self._run_main([_make_run()], jobs_per_run=None)
        self.assertIn("ci_verified=false", output)

    def test_empty_release_tree(self):
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as handle:
            path = handle.name
        try:
            env = {
                "GITHUB_OUTPUT": path,
                "GITHUB_SHA": COMMIT_RELEASE,
                "GITHUB_REPOSITORY": REPO,
            }
            with patch.dict(os.environ, env, clear=False):
                with patch.object(
                    CHECK,
                    "get_git_commit_and_tree",
                    return_value=(COMMIT_RELEASE, ""),
                ):
                    with patch("sys.argv", ["check-ci-verification.py"]):
                        code = CHECK.main()
            with open(path, encoding="utf-8") as handle:
                output = handle.read()
        finally:
            os.unlink(path)
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)

    def test_uncertain_resolve_falls_back(self):
        def resolve(run, repo):
            return "", "no trustworthy provenance"

        code, output = self._run_main(
            [_make_run()], resolve_side_effect=resolve
        )
        self.assertIn("ci_verified=false", output)


# ---------------------------------------------------------------------------
# API helpers
# ---------------------------------------------------------------------------

class TestQueryCiRuns(unittest.TestCase):
    def test_api_failure_returns_empty(self):
        with patch.object(
            CHECK, "_gh_api", side_effect=CHECK.GhApiError("rate limit")
        ):
            self.assertEqual(CHECK.query_ci_runs(REPO), [])

    def test_filters_non_success_and_wrong_path(self):
        page1 = {
            "workflow_runs": [
                {
                    "conclusion": "success",
                    "head_sha": "a" * 40,
                    "path": ".github/workflows/ci.yml",
                    "id": 1,
                },
                {
                    "conclusion": "failure",
                    "head_sha": "b" * 40,
                    "path": ".github/workflows/ci.yml",
                    "id": 2,
                },
                {
                    "conclusion": "success",
                    "head_sha": "c" * 40,
                    "path": ".github/workflows/other.yml",
                    "id": 3,
                },
            ]
        }
        with patch.object(CHECK, "_gh_api", return_value=page1):
            result = CHECK.query_ci_runs(REPO, max_pages=1)
        self.assertEqual(len(result), 1)
        self.assertEqual(result[0]["id"], 1)

    def test_pagination_bounded(self):
        calls = []

        def fake_api(endpoint):
            calls.append(endpoint)
            # Always return a full page so the loop would continue forever
            # without MAX_RUN_PAGES.
            return {
                "workflow_runs": [
                    {
                        "conclusion": "success",
                        "head_sha": f"{i:040d}",
                        "path": ".github/workflows/ci.yml",
                        "id": i,
                    }
                    for i in range(CHECK.RUNS_PER_PAGE)
                ]
            }

        with patch.object(CHECK, "_gh_api", side_effect=fake_api):
            result = CHECK.query_ci_runs(REPO, max_pages=3)
        self.assertEqual(len(calls), 3)
        self.assertEqual(len(result), 3 * CHECK.RUNS_PER_PAGE)


class TestQueryRunJobs(unittest.TestCase):
    def test_api_failure_returns_none(self):
        with patch.object(
            CHECK, "_gh_api", side_effect=CHECK.GhApiError("boom")
        ):
            self.assertIsNone(CHECK.query_run_jobs(REPO, 42))

    def test_latest_execution_of_every_job_is_queried(self):
        # filter=latest carries over jobs a "re-run failed jobs" attempt did not
        # re-run; an attempt-scoped listing could omit them.
        seen = []

        def fake_api(endpoint):
            seen.append(endpoint)
            return {"total_count": 1, "jobs": [{"name": "x", "conclusion": "success"}]}

        with patch.object(CHECK, "_gh_api", side_effect=fake_api):
            jobs = CHECK.query_run_jobs(REPO, 42)
        self.assertEqual(len(jobs), 1)
        self.assertIn("repos/K2-Rocket-Apps/voidcraft-prime/actions/runs/42/jobs", seen[0])
        self.assertIn("filter=latest", seen[0])
        self.assertNotIn("/attempts/", seen[0])


class TestPrioritiseRuns(unittest.TestCase):
    def test_merge_parent_and_release_commit_first(self):
        unrelated = _make_run(run_id=1, head_sha=COMMIT_PR_HEAD_B)
        pr_head = _make_run(run_id=2, head_sha=COMMIT_PR_HEAD_A)
        manual = _make_run(run_id=3, event="workflow_dispatch", head_sha=COMMIT_RELEASE)
        with patch.object(
            CHECK, "get_commit_parents", return_value={COMMIT_MERGE_A, COMMIT_PR_HEAD_A}
        ):
            ordered = CHECK.prioritise_runs([unrelated, pr_head, manual], COMMIT_RELEASE)
        self.assertEqual([r["id"] for r in ordered], [2, 3, 1])

    def test_ordering_never_drops_runs(self):
        runs = [_make_run(run_id=i, head_sha=COMMIT_PR_HEAD_B) for i in range(5)]
        with patch.object(CHECK, "get_commit_parents", return_value=set()):
            self.assertEqual(len(CHECK.prioritise_runs(runs, COMMIT_RELEASE)), 5)

    def test_real_parents_of_head(self):
        parents = CHECK.get_commit_parents("HEAD")
        self.assertTrue(parents)
        self.assertTrue(all(len(sha) == 40 for sha in parents))


class TestGuardedMain(unittest.TestCase):
    def test_unexpected_error_falls_back_instead_of_crashing(self):
        with tempfile.NamedTemporaryFile(mode="w", suffix=".txt", delete=False) as handle:
            path = handle.name
        try:
            with patch.dict(os.environ, {"GITHUB_OUTPUT": path}, clear=False):
                with patch.object(CHECK, "main", side_effect=AttributeError("api shape")):
                    self.assertEqual(CHECK.guarded_main([]), 0)
            with open(path, encoding="utf-8") as handle:
                content = handle.read()
            self.assertIn("ci_verified=false", content)
            self.assertNotIn("ci_verified=true", content)
        finally:
            os.unlink(path)


class TestWriteOutputs(unittest.TestCase):
    def test_verified(self):
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as handle:
            path = handle.name
        try:
            CHECK.write_outputs(path, True, "https://example.com/run/1", "42")
            with open(path, encoding="utf-8") as handle:
                content = handle.read()
            self.assertIn("ci_verified=true", content)
            self.assertIn("ci_run_url=https://example.com/run/1", content)
            self.assertIn("ci_run_number=42", content)
        finally:
            os.unlink(path)

    def test_unverified(self):
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as handle:
            path = handle.name
        try:
            CHECK.write_outputs(path, False)
            with open(path, encoding="utf-8") as handle:
                content = handle.read()
            self.assertIn("ci_verified=false", content)
            self.assertNotIn("ci_verified=true", content)
        finally:
            os.unlink(path)

    def test_no_output_file(self):
        CHECK.write_outputs(None, True, "url", "1")
        CHECK.write_outputs("", False)


class TestGetGitTree(unittest.TestCase):
    def test_head_tree(self):
        self.assertEqual(len(CHECK.get_git_tree("HEAD")), 40)

    def test_nonexistent(self):
        self.assertEqual(CHECK.get_git_tree("nonexistent_ref_xyz_000"), "")


class TestCiWiring(unittest.TestCase):
    """Finding 2 / 15: these tests must be part of required Gradle check."""

    def test_gradle_check_depends_on_test_check_ci_verification(self):
        build_gradle = os.path.join(HERE, "..", "build.gradle")
        with open(build_gradle, encoding="utf-8") as handle:
            text = handle.read()
        self.assertIn("testCheckCiVerification", text)
        self.assertIn("test_check_ci_verification.py", text)
        # The check task must depend on the new test task.
        self.assertRegex(
            text,
            r'tasks\.named\("check"\).*testCheckCiVerification'
            r'|testCheckCiVerification[\s\S]*tasks\.named\("check"\)',
        )

    def test_ci_workflow_records_provenance(self):
        ci_yml = os.path.join(HERE, "..", ".github", "workflows", "ci.yml")
        with open(ci_yml, encoding="utf-8") as handle:
            text = handle.read()
        self.assertIn("record-ci-checkout-provenance.py", text)
        self.assertIn("ci-checkout-provenance", text)


if __name__ == "__main__":
    unittest.main()
