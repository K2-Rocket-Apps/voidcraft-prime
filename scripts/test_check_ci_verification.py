#!/usr/bin/env python3
"""Unit tests for scripts/check-ci-verification.py."""

import importlib.util
import os
import sys
import unittest
from unittest.mock import patch

HERE = os.path.dirname(os.path.abspath(__file__))
SPEC = importlib.util.spec_from_file_location("check_ci_verification", os.path.join(HERE, "check-ci-verification.py"))
CHECK = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CHECK)


class CheckCiVerificationTest(unittest.TestCase):
    def test_git_commit_and_tree(self):
        sha, tree = CHECK.get_git_commit_and_tree("HEAD")
        self.assertTrue(len(sha) >= 40)
        self.assertTrue(len(tree) >= 40)

    @patch.object(CHECK, "query_ci_runs")
    def test_match_by_commit_sha(self, mock_query):
        mock_query.return_value = [
            {
                "head_sha": "abc1234567890123456789012345678901234567",
                "head_commit": {"tree_id": "tree999"},
                "conclusion": "success",
                "run_number": 100,
                "html_url": "https://github.com/example/runs/100"
            }
        ]
        with patch.object(CHECK, "get_git_commit_and_tree", return_value=("abc1234567890123456789012345678901234567", "tree111")):
            with patch("sys.argv", ["check-ci-verification.py", "--commit", "abc1234"]):
                self.assertEqual(CHECK.main(), 0)

    @patch.object(CHECK, "query_ci_runs")
    def test_match_by_tree_id(self, mock_query):
        mock_query.return_value = [
            {
                "head_sha": "different_sha",
                "head_commit": {"tree_id": "matching_tree_sha"},
                "conclusion": "success",
                "run_number": 101,
                "html_url": "https://github.com/example/runs/101"
            }
        ]
        with patch.object(CHECK, "get_git_commit_and_tree", return_value=("current_sha", "matching_tree_sha")):
            with patch("sys.argv", ["check-ci-verification.py"]):
                self.assertEqual(CHECK.main(), 0)

    @patch.object(CHECK, "query_ci_runs")
    def test_no_match(self, mock_query):
        mock_query.return_value = [
            {
                "head_sha": "other_sha",
                "head_commit": {"tree_id": "other_tree"},
                "conclusion": "success",
                "run_number": 102,
                "html_url": "https://github.com/example/runs/102"
            }
        ]
        with patch.object(CHECK, "get_git_commit_and_tree", return_value=("my_sha", "my_tree")):
            with patch("sys.argv", ["check-ci-verification.py"]):
                self.assertEqual(CHECK.main(), 0)


if __name__ == "__main__":
    unittest.main()
