#!/usr/bin/env python3
"""Test a Gradle macOS SDK through its original signed app layout."""

import argparse
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("sdk", type=Path, help="Gradle's printCspScanIdePath output")
    parser.add_argument("archive", type=Path, help="Native validation plugin ZIP")
    args = parser.parse_args()
    if not (args.sdk / "MacOS" / "idea").is_file() or not args.archive.is_file():
        parser.error("Choose a macOS IntelliJ IDEA SDK and an existing validation ZIP.")

    with TemporaryDirectory(prefix="csp-idea-bundle-") as directory:
        app = Path(directory) / "IntelliJ IDEA.app"
        app.mkdir()
        contents = app / "Contents"
        subprocess.run(["/bin/cp", "-cR", args.sdk.resolve(), contents], check=True)
        # The Gradle SDK adds this unsealed marker, so omit it from the temporary bundle.
        (contents / "Resources" / ".toolbox-ignore").unlink(missing_ok=True)
        subprocess.run(["/usr/bin/codesign", "--verify", "--strict", "--verbose", app], check=True)
        helper = Path(__file__).resolve().with_name("test-native-plugin.sh")
        subprocess.run(
            ["/bin/bash", helper, contents / "MacOS" / "idea", args.archive.resolve()], check=True
        )


if __name__ == "__main__":
    main()
