#!/usr/bin/env python3
"""Report upstream drift without changing a checkout; Carl's branch is routinely rebased."""
import argparse
import json
from pathlib import Path
import subprocess

ROOT = Path(__file__).resolve().parents[1]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fetch", action="store_true", help="refresh upstream/dev and carl/carl/dev first")
    args = parser.parse_args()
    source = json.loads((ROOT / "docs/remote-upstream.json").read_text())
    if args.fetch:
        for name, branch in (("upstream", "dev"), ("carl", "carl/dev")):
            subprocess.run(["git", "fetch", name, branch], cwd=ROOT, check=True)
    print("Upstream commits not integrated into this checkout:")
    print(git("rev-list", "--count", "HEAD..upstream/dev"))
    print(git("log", "--oneline", "-12", "HEAD..upstream/dev") or "Up to date.")
    print("\nCarl's remote changes since the inspected baseline (< old, > new; equivalent patches omitted):")
    print(git("log", "--oneline", "--no-merges", "--left-right", "--cherry-pick",
              source["carlBaseline"] + "...carl/carl/dev", "--", "src/remote", "src/remote.rs",
              "src/local_api/remote", "src/local_api/remote.rs", "src/control/cli/remote.rs",
              "ios/HEXShared/PairedHexStore.swift", "ios/HEXShared/RemoteStream.swift",
              "ios/HEXMobile/RemoteTranscriber.swift") or "No new remote patches.")
    print("\nReview changes manually. This report applies no code and changes no pairings.")


if __name__ == "__main__":
    main()
