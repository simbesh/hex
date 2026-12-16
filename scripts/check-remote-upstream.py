#!/usr/bin/env python3
"""Check the committed fork against upstream and review Carl's rebased remote work."""
import argparse
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]
UPSTREAM = "upstream/dev"
CARL = "carl/carl/dev"
REMOTE_PATHS = (
    "src/remote", "src/remote.rs", "src/local_api/remote", "src/local_api/remote.rs",
    "src/control/cli/remote.rs", "src/parakeet/remote.rs", "src/rune_ui/remote",
    "src/desktop/i18n/remote.rs", "ios/HEX*/*PairedHex*.swift",
    "ios/HEX*/*Remote*.swift", "ios/HEXMobile/PairingScanner.swift",
    "android/app/src/main/java/ly/anoma/hex/remote",
)


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def merge_conflicts(base, upstream):
    # merge-tree writes temporary objects only. It never changes HEAD, the index or files.
    result = subprocess.run(
        ["git", "merge-tree", "--write-tree", "--name-only", "--no-messages", "-z", base, upstream],
        cwd=ROOT, stdout=subprocess.PIPE, text=True,
    )
    if result.returncode not in (0, 1):
        result.check_returncode()
    # First field is the resulting tree ID. Conflict paths are NUL-delimited.
    paths = [path for path in result.stdout.split("\0")[1:] if path]
    if result.returncode and not paths:
        raise RuntimeError("Git reported a conflict without paths")
    return paths


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fetch", action="store_true", help="refresh upstream/dev and carl/carl/dev first")
    parser.add_argument("--base", default="HEAD", help="fork commit to check (default: HEAD)")
    parser.add_argument("--strict", action="store_true", help="exit 1 if a merge would conflict")
    args = parser.parse_args()
    source = json.loads((ROOT / "docs/remote-upstream.json").read_text())
    if args.fetch:
        for name, branch in (("upstream", "dev"), ("carl", "carl/dev")):
            subprocess.run(["git", "fetch", name, branch], cwd=ROOT, check=True)
    base = git("rev-parse", "--verify", "--end-of-options", args.base + "^{commit}")
    print(f"Upstream commits missing from {args.base} ({base[:8]}):")
    print(git("rev-list", "--count", base + ".." + UPSTREAM))
    print(git("log", "--oneline", "-12", base + ".." + UPSTREAM) or "Up to date.")

    paths = merge_conflicts(base, UPSTREAM)
    manual = [p for p in paths if not (p.startswith("tests/golden/") and p.endswith(".png"))]
    print(f"\nMerge conflicts: {len(manual)} non-snapshot files, {len(paths) - len(manual)} UI snapshots.")
    for path in manual:
        print(" ", path)
    if paths:
        print("See docs/fork-maintenance.md for integration points and snapshot checks.")

    baseline = source["carlBaseline"]
    print("\nCarl's remote patches (< old, > new; equivalent patches omitted):")
    print(git("log", "--oneline", "--no-merges", "--left-right", "--cherry-pick",
              baseline + "..." + CARL, "--not", UPSTREAM, "--", *REMOTE_PATHS)
          or "No new remote patches.")
    # A merge can adapt a fork-only caller without producing a standalone patch.
    print("\nCarl's merges touching remote files (inspect first-parent diffs):")
    print(git("log", "--oneline", "--first-parent", "--merges", "--name-only",
              baseline + ".." + CARL, "--", *REMOTE_PATHS) or "None.")
    print("\nReview changes manually. This report applies no code and changes no pairings.")
    return 1 if args.strict and paths else 0


if __name__ == "__main__":
    raise SystemExit(main())
