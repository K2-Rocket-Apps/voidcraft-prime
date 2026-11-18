#!/usr/bin/env python3
"""Unit tests for scripts/check-ci-verification.py.

Tests cover:
  - commit/tree extraction from git
  - tree matching for push, pull_request and workflow_dispatch events
  - merge-commit tree resolution for PR CI runs
  - mandatory job verification (all pass, skipped, cancelled, missing, failed)
  - API error handling and fallback to full build
  - GITHUB_OUTPUT values for verified and unverified results
  - regression: an unverified tree cannot trigger the fast path
"""

import importlib.util
import os
import sys
import tempfile
import unittest
from unittest.mock import MagicMock, call, patch

HERE = os.path.dirname(os.path.abspath(__file__))
SPEC = importlib.util.spec_from_file_location(
    "check_ci_verification", os.path.join(HERE, "check-ci-verification.py")
)
CHECK = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CHECK)

# ---------------------------------------------------------------------------
# Helpers
# ---------------------------------------------------------------------------

TREE_RELEASE = "aaaa" * 10  # 40-char tree SHA of the release commit
TREE_OTHER = "bbbb" * 10  # a different tree
COMMIT_RELEASE = "1111" * 10
COMMIT_PR_HEAD = "2222" * 10
COMMIT_MERGE = "3333" * 10
RUN_URL = "https://github.com/example/actions/runs/42"
_SENTINEL = object()  # distinguishes "no argument" from an explicit None


def _make_run(
    run_id=42,
    run_number=100,
    event="pull_request",
    head_sha=COMMIT_PR_HEAD,
    tree_id=None,
    conclusion="success",
    pull_requests=None,
):
    """Build a minimal workflow-run dict as the GitHub API returns."""
    r = {
        "id": run_id,
        "run_number": run_number,
        "event": event,
        "head_sha": head_sha,
        "head_commit": {"tree_id": tree_id or ""},
        "conclusion": conclusion,
        "html_url": RUN_URL,
    }
    if pull_requests is not None:
        r["pull_requests"] = pull_requests
    else:
        r["pull_requests"] = [{"number": 733}]
    return r


def _make_jobs(overrides=None):
    """Return a full set of mandatory jobs, all successful unless overridden.

    *overrides* maps job name -> (conclusion, status).
    """
    base = {name: ("success", "completed") for name in CHECK.MANDATORY_JOBS}
    if overrides:
        base.update(overrides)
    return [
        {"name": name, "conclusion": conc, "status": st}
        for name, (conc, st) in base.items()
    ]


# ---------------------------------------------------------------------------
# Test cases
# ---------------------------------------------------------------------------


class TestGetGitCommitAndTree(unittest.TestCase):
    """get_git_commit_and_tree resolves a real ref in this repository."""

    def test_head(self):
        sha, tree = CHECK.get_git_commit_and_tree("HEAD")
        self.assertEqual(len(sha), 40)
        self.assertEqual(len(tree), 40)
        self.assertNotEqual(sha, tree)

    def test_nonexistent_ref_falls_back(self):
        sha, tree = CHECK.get_git_commit_and_tree("nonexistent_ref_12345")
        # Falls back to the raw string as commit_sha, empty tree.
        self.assertEqual(sha, "nonexistent_ref_12345")
        self.assertEqual(tree, "")


class TestResolveTestedTree(unittest.TestCase):
    """resolve_tested_tree returns the git tree CI actually checked out."""

    def test_push_event_uses_head_commit_tree(self):
        """For push events head_sha IS the tested commit."""
        run = _make_run(event="push", head_sha=COMMIT_RELEASE, tree_id=TREE_RELEASE)
        with patch.object(CHECK, "get_git_tree", return_value=""):
            # local lookup fails, falls back to API tree_id
            tree = CHECK.resolve_tested_tree(run, "owner/repo")
        self.assertEqual(tree, TREE_RELEASE)

    def test_push_event_prefers_local_tree(self):
        run = _make_run(event="push", head_sha=COMMIT_RELEASE, tree_id="api_tree")
        with patch.object(CHECK, "get_git_tree", return_value=TREE_RELEASE):
            tree = CHECK.resolve_tested_tree(run, "owner/repo")
        self.assertEqual(tree, TREE_RELEASE)

    def test_pr_event_resolves_merge_commit_tree_locally(self):
        """For PR events the merge commit's tree is resolved, not the head's."""
        run = _make_run(
            event="pull_request",
            head_sha=COMMIT_PR_HEAD,
            tree_id=TREE_OTHER,  # PR head tree — wrong for verification
            pull_requests=[{"number": 733}],
        )
        # Simulate: PR API returns merge_commit_sha, local git resolves its tree
        with patch.object(CHECK, "_gh_api") as mock_api:
            mock_api.return_value = {"merge_commit_sha": COMMIT_MERGE}
            with patch.object(CHECK, "get_git_tree", return_value=TREE_RELEASE):
                tree = CHECK.resolve_tested_tree(run, "owner/repo")
        self.assertEqual(tree, TREE_RELEASE)
        # Verify the PR endpoint was queried
        mock_api.assert_called_once_with("repos/owner/repo/pulls/733")

    def test_pr_event_falls_back_to_api_commit_tree(self):
        """When local git can't resolve the merge commit, use the commits API."""
        run = _make_run(
            event="pull_request",
            pull_requests=[{"number": 10}],
        )
        call_count = [0]

        def mock_api(endpoint):
            call_count[0] += 1
            if "pulls/10" in endpoint:
                return {"merge_commit_sha": COMMIT_MERGE}
            if f"git/commits/{COMMIT_MERGE}" in endpoint:
                return {"tree": {"sha": TREE_RELEASE}}
            return None

        with patch.object(CHECK, "_gh_api", side_effect=mock_api):
            with patch.object(CHECK, "get_git_tree", return_value=""):
                tree = CHECK.resolve_tested_tree(run, "owner/repo")
        self.assertEqual(tree, TREE_RELEASE)
        self.assertEqual(call_count[0], 2)

    def test_pr_event_returns_empty_on_api_failure(self):
        run = _make_run(event="pull_request", pull_requests=[{"number": 1}])
        with patch.object(CHECK, "_gh_api", return_value=None):
            with patch.object(CHECK, "get_git_tree", return_value=""):
                tree = CHECK.resolve_tested_tree(run, "owner/repo")
        self.assertEqual(tree, "")

    def test_pr_event_no_pull_requests_returns_empty(self):
        run = _make_run(event="pull_request", pull_requests=[])
        tree = CHECK.resolve_tested_tree(run, "owner/repo")
        self.assertEqual(tree, "")

    def test_workflow_dispatch_uses_head_tree(self):
        run = _make_run(
            event="workflow_dispatch",
            head_sha=COMMIT_RELEASE,
            tree_id=TREE_RELEASE,
        )
        with patch.object(CHECK, "get_git_tree", return_value=TREE_RELEASE):
            tree = CHECK.resolve_tested_tree(run, "owner/repo")
        self.assertEqual(tree, TREE_RELEASE)


class TestVerifyMandatoryJobs(unittest.TestCase):
    """verify_mandatory_jobs catches every kind of incomplete CI run."""

    def test_all_pass(self):
        jobs = _make_jobs()
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertTrue(ok)
        self.assertIn("all mandatory jobs passed", detail)

    def test_skipped_job_rejected(self):
        jobs = _make_jobs({"Build, checks, and unit tests": ("skipped", "completed")})
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("Build, checks, and unit tests (skipped)", detail)

    def test_cancelled_job_rejected(self):
        jobs = _make_jobs(
            {"Headless dedicated-server smoke": ("cancelled", "completed")}
        )
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("Headless dedicated-server smoke (cancelled)", detail)

    def test_failed_job_rejected(self):
        jobs = _make_jobs({"Repository integrity": ("failure", "completed")})
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("Repository integrity (failure)", detail)

    def test_missing_job_rejected(self):
        # Remove a mandatory job entirely
        jobs = [
            j
            for j in _make_jobs()
            if j["name"] != "Issue 702 protected jar"
        ]
        ok, detail = CHECK.verify_mandatory_jobs(jobs)
        self.assertFalse(ok)
        self.assertIn("missing", detail)
        self.assertIn("Issue 702 protected jar", detail)

    def test_api_failure_returns_false(self):
        ok, detail = CHECK.verify_mandatory_jobs(None)
        self.assertFalse(ok)
        self.assertIn("API failure", detail)

    def test_extra_jobs_ignored(self):
        """Non-mandatory jobs (e.g. optional) don't affect verification."""
        jobs = _make_jobs()
        jobs.append({"name": "Optional bonus job", "conclusion": "failure", "status": "completed"})
        ok, _ = CHECK.verify_mandatory_jobs(jobs)
        self.assertTrue(ok)


class TestMainVerified(unittest.TestCase):
    """main() sets ci_verified=true only when tree matches AND all jobs pass."""

    def _run_main(self, runs, jobs_per_run=_SENTINEL, resolve_tree=TREE_RELEASE):
        """Execute main() with mocked dependencies and return (exit_code, output_contents)."""
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as f:
            output_path = f.name

        try:
            env = {
                "GITHUB_OUTPUT": output_path,
                "GITHUB_SHA": COMMIT_RELEASE,
                "GITHUB_REPOSITORY": "K2-Rocket-Apps/voidcraft-prime",
            }
            effective_jobs = _make_jobs() if jobs_per_run is _SENTINEL else jobs_per_run
            with patch.dict(os.environ, env, clear=False):
                with patch.object(
                    CHECK,
                    "get_git_commit_and_tree",
                    return_value=(COMMIT_RELEASE, TREE_RELEASE),
                ):
                    with patch.object(CHECK, "query_ci_runs", return_value=runs):
                        with patch.object(
                            CHECK,
                            "resolve_tested_tree",
                            return_value=resolve_tree,
                        ):
                            with patch.object(
                                CHECK,
                                "query_run_jobs",
                                return_value=effective_jobs,
                            ):
                                with patch(
                                    "sys.argv",
                                    ["check-ci-verification.py"],
                                ):
                                    code = CHECK.main()

            with open(output_path, encoding="utf-8") as f:
                output = f.read()
        finally:
            os.unlink(output_path)

        return code, output

    def test_verified_when_tree_matches_and_jobs_pass(self):
        runs = [_make_run()]
        code, output = self._run_main(runs)
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=true", output)
        self.assertIn(f"ci_run_url={RUN_URL}", output)

    def test_not_verified_when_tree_differs(self):
        runs = [_make_run()]
        code, output = self._run_main(runs, resolve_tree=TREE_OTHER)
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)

    def test_not_verified_when_jobs_incomplete(self):
        runs = [_make_run()]
        bad_jobs = _make_jobs(
            {"Build, checks, and unit tests": ("failure", "completed")}
        )
        code, output = self._run_main(runs, jobs_per_run=bad_jobs)
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)

    def test_not_verified_when_jobs_api_fails(self):
        runs = [_make_run()]
        code, output = self._run_main(runs, jobs_per_run=None)
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)

    def test_no_runs_gives_false(self):
        code, output = self._run_main([])
        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)


class TestMainRegressions(unittest.TestCase):
    """Regression tests: an unverified tree must never trigger the fast path."""

    def test_different_tree_never_verified(self):
        """Even with all jobs passing, a tree mismatch must produce ci_verified=false."""
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as f:
            output_path = f.name

        try:
            env = {
                "GITHUB_OUTPUT": output_path,
                "GITHUB_SHA": COMMIT_RELEASE,
                "GITHUB_REPOSITORY": "owner/repo",
            }
            # The CI run has a DIFFERENT tree from the release commit.
            with patch.dict(os.environ, env, clear=False):
                with patch.object(
                    CHECK,
                    "get_git_commit_and_tree",
                    return_value=(COMMIT_RELEASE, TREE_RELEASE),
                ):
                    with patch.object(
                        CHECK,
                        "query_ci_runs",
                        return_value=[_make_run()],
                    ):
                        with patch.object(
                            CHECK,
                            "resolve_tested_tree",
                            return_value=TREE_OTHER,  # different tree
                        ):
                            with patch.object(
                                CHECK,
                                "query_run_jobs",
                                return_value=_make_jobs(),
                            ):
                                with patch(
                                    "sys.argv",
                                    ["check-ci-verification.py"],
                                ):
                                    code = CHECK.main()

            with open(output_path, encoding="utf-8") as f:
                output = f.read()
        finally:
            os.unlink(output_path)

        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)
        self.assertNotIn("ci_verified=true", output)

    def test_empty_tree_never_verified(self):
        """If the release commit's tree cannot be determined, never verify."""
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as f:
            output_path = f.name

        try:
            env = {
                "GITHUB_OUTPUT": output_path,
                "GITHUB_SHA": COMMIT_RELEASE,
                "GITHUB_REPOSITORY": "owner/repo",
            }
            with patch.dict(os.environ, env, clear=False):
                with patch.object(
                    CHECK,
                    "get_git_commit_and_tree",
                    return_value=(COMMIT_RELEASE, ""),  # can't determine tree
                ):
                    with patch(
                        "sys.argv",
                        ["check-ci-verification.py"],
                    ):
                        code = CHECK.main()

            with open(output_path, encoding="utf-8") as f:
                output = f.read()
        finally:
            os.unlink(output_path)

        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)

    def test_skipped_mandatory_job_never_verified(self):
        """A CI run where a mandatory job was skipped must not verify."""
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as f:
            output_path = f.name

        try:
            env = {
                "GITHUB_OUTPUT": output_path,
                "GITHUB_SHA": COMMIT_RELEASE,
                "GITHUB_REPOSITORY": "owner/repo",
            }
            skipped_jobs = _make_jobs(
                {"Issue 267 shield-boundary live TNT": ("skipped", "completed")}
            )
            with patch.dict(os.environ, env, clear=False):
                with patch.object(
                    CHECK,
                    "get_git_commit_and_tree",
                    return_value=(COMMIT_RELEASE, TREE_RELEASE),
                ):
                    with patch.object(
                        CHECK,
                        "query_ci_runs",
                        return_value=[_make_run()],
                    ):
                        with patch.object(
                            CHECK,
                            "resolve_tested_tree",
                            return_value=TREE_RELEASE,  # tree matches
                        ):
                            with patch.object(
                                CHECK,
                                "query_run_jobs",
                                return_value=skipped_jobs,
                            ):
                                with patch(
                                    "sys.argv",
                                    ["check-ci-verification.py"],
                                ):
                                    code = CHECK.main()

            with open(output_path, encoding="utf-8") as f:
                output = f.read()
        finally:
            os.unlink(output_path)

        self.assertEqual(code, 0)
        self.assertIn("ci_verified=false", output)
        self.assertNotIn("ci_verified=true", output)

    def test_pr_head_tree_does_not_match_different_release_tree(self):
        """The old bug: PR head tree differs from release (merge) tree.

        When CI tests a PR, the API reports the PR head's tree_id.  After a
        squash merge, the release commit's tree is different (it includes the
        base branch's state).  The old code compared these two and could
        produce a false match.  The fixed code resolves the actual merge
        commit's tree, which should match the release tree.
        """
        pr_head_tree = "cccc" * 10
        merge_tree = TREE_RELEASE  # after merge, release tree == merge commit tree

        run = _make_run(
            event="pull_request",
            head_sha=COMMIT_PR_HEAD,
            tree_id=pr_head_tree,  # this is the PR head's tree, NOT what CI tested
            pull_requests=[{"number": 733}],
        )

        with patch.object(CHECK, "_gh_api") as mock_api:
            mock_api.return_value = {"merge_commit_sha": COMMIT_MERGE}
            with patch.object(CHECK, "get_git_tree", return_value=merge_tree):
                tested = CHECK.resolve_tested_tree(run, "owner/repo")

        # The resolved tree should be the merge commit's tree, not the PR head's
        self.assertEqual(tested, merge_tree)
        self.assertNotEqual(tested, pr_head_tree)


class TestQueryCiRuns(unittest.TestCase):
    """query_ci_runs handles API failures gracefully."""

    def test_api_failure_returns_empty(self):
        with patch.object(CHECK, "_gh_api", return_value=None):
            result = CHECK.query_ci_runs("owner/repo")
        self.assertEqual(result, [])

    def test_filters_non_success(self):
        data = {
            "workflow_runs": [
                {"conclusion": "success", "head_sha": "a"},
                {"conclusion": "failure", "head_sha": "b"},
                {"conclusion": "cancelled", "head_sha": "c"},
            ]
        }
        with patch.object(CHECK, "_gh_api", return_value=data):
            result = CHECK.query_ci_runs("owner/repo")
        self.assertEqual(len(result), 1)
        self.assertEqual(result[0]["head_sha"], "a")


class TestQueryRunJobs(unittest.TestCase):
    """query_run_jobs handles pagination and API errors."""

    def test_api_failure_returns_none(self):
        with patch.object(CHECK, "_gh_api", return_value=None):
            result = CHECK.query_run_jobs("owner/repo", 42)
        self.assertIsNone(result)

    def test_single_page(self):
        data = {
            "total_count": 2,
            "jobs": [
                {"name": "job1", "conclusion": "success"},
                {"name": "job2", "conclusion": "success"},
            ],
        }
        with patch.object(CHECK, "_gh_api", return_value=data):
            result = CHECK.query_run_jobs("owner/repo", 42)
        self.assertEqual(len(result), 2)


class TestWriteOutputs(unittest.TestCase):
    """write_outputs writes correct GITHUB_OUTPUT format."""

    def test_verified_output(self):
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as f:
            path = f.name
        try:
            CHECK.write_outputs(path, True, "https://example.com/run/1", "42")
            with open(path, encoding="utf-8") as f:
                content = f.read()
            self.assertIn("ci_verified=true", content)
            self.assertIn("ci_run_url=https://example.com/run/1", content)
            self.assertIn("ci_run_number=42", content)
        finally:
            os.unlink(path)

    def test_unverified_output(self):
        with tempfile.NamedTemporaryFile(
            mode="w", suffix=".txt", delete=False
        ) as f:
            path = f.name
        try:
            CHECK.write_outputs(path, False)
            with open(path, encoding="utf-8") as f:
                content = f.read()
            self.assertIn("ci_verified=false", content)
        finally:
            os.unlink(path)

    def test_no_output_file(self):
        # Should not raise
        CHECK.write_outputs(None, True, "url", "1")
        CHECK.write_outputs("", False)


class TestGetGitTree(unittest.TestCase):
    """get_git_tree works on real refs and handles errors."""

    def test_head_tree(self):
        tree = CHECK.get_git_tree("HEAD")
        self.assertEqual(len(tree), 40)

    def test_nonexistent_returns_empty(self):
        tree = CHECK.get_git_tree("nonexistent_ref_xyz_000")
        self.assertEqual(tree, "")


if __name__ == "__main__":
    unittest.main()
