#!/usr/bin/env python3
"""Exercise the upstream report against disposable local Git history."""
import json
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


class UpstreamReport(unittest.TestCase):
    def git(self, *args):
        return subprocess.check_output(["git", *args], cwd=self.root, text=True).strip()

    def commit(self, subject, files):
        for name, content in files.items():
            path = self.root / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(content)
        self.git("add", ".")
        self.git("commit", "-qm", subject)
        return self.git("rev-parse", "HEAD")

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.git("init", "-q", "-b", "dev")
        self.git("config", "user.name", "Fixture")
        self.git("config", "user.email", "fixture@example.invalid")
        self.git("config", "commit.gpgSign", "false")
        self.script = self.root / "scripts/check-remote-upstream.py"
        self.script.parent.mkdir()
        shutil.copy(Path(__file__).with_name(self.script.name), self.script)
        self.base = self.commit("base", {"src/remote.rs": "base", "tests/golden/ui.png": "base"})
        self.git("branch", "upstream/dev")
        self.git("branch", "carl/carl/dev")
        self.commit("inspection", {"docs/remote-upstream.json": json.dumps({"carlBaseline": self.base})})

    def report(self, *args, expected=0):
        result = subprocess.run([sys.executable, self.script, *args], cwd=self.root,
                                text=True, stdout=subprocess.PIPE)
        self.assertEqual(result.returncode, expected, result.stdout)
        return result.stdout

    def test_conflicts_are_classified_without_changing_the_checkout(self):
        self.commit("fork", {"src/remote.rs": "fork", "tests/golden/ui.png": "fork"})
        self.git("switch", "-q", "upstream/dev")
        self.commit("upstream", {"src/remote.rs": "new", "tests/golden/ui.png": "new"})
        self.git("switch", "-q", "dev")
        source = self.root / "src/remote.rs"
        source.write_text("pending")
        self.git("add", "src/remote.rs")
        index = self.git("write-tree")
        source.write_text("unsaved")
        self.assertIn("1 non-snapshot files, 1 UI snapshots", self.report())
        self.assertIn("  src/remote.rs", self.report("--strict", expected=1))
        self.assertIn("0 non-snapshot files", self.report("--base", self.base, "--strict"))
        self.assertEqual(index, self.git("write-tree"))
        self.assertEqual(source.read_text(), "unsaved")

    def test_rebased_patch_is_omitted_and_new_client_fix_is_shown(self):
        self.git("switch", "-qc", "old", self.base)
        old = self.commit("previous patch", {"src/remote.rs": "paired"})
        self.git("switch", "-q", "carl/carl/dev")
        self.commit("same change rebased", {"src/remote.rs": "paired"})
        self.commit("client fix", {"ios/HEXKeyboard/KeyboardRemoteFeed.swift": "fixed"})
        self.git("switch", "-q", "dev")
        self.commit("review", {"docs/remote-upstream.json": json.dumps({"carlBaseline": old})})
        report = self.report("--strict")
        self.assertNotIn("previous patch", report)
        self.assertNotIn("same change rebased", report)
        self.assertIn("client fix", report)


if __name__ == "__main__":
    unittest.main()
