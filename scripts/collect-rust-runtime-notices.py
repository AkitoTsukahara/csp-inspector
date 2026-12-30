#!/usr/bin/env python3
"""Copy upstream copyright and license notices for a release JNI toolchain."""

import argparse
from pathlib import Path
import shutil
import subprocess


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("rustc", type=Path, help="The rustc executable used to build the JNI library")
    parser.add_argument("destination", type=Path, help="A new directory for the notices")
    args = parser.parse_args()

    sysroot = Path(subprocess.check_output([args.rustc, "--print", "sysroot"], text=True).strip())
    version = subprocess.check_output([args.rustc, "--version", "--verbose"], text=True)
    version_fields = dict(line.split(": ", 1) for line in version.splitlines() if ": " in line)
    provenance = f"release: {version_fields['release']}\ncommit-hash: {version_fields['commit-hash']}\n"
    docs = sysroot / "share" / "doc" / "rust"
    copyright_notice = docs / "COPYRIGHT-library.html"
    licenses = sorted((docs / "licenses").glob("*.txt"))
    if not copyright_notice.is_file() or not {"Apache-2.0.txt", "MIT.txt"} <= {p.name for p in licenses}:
        parser.error(f"Rust Standard Library notices are incomplete in {docs}")

    args.destination.mkdir()
    (args.destination / "licenses").mkdir()
    shutil.copyfile(copyright_notice, args.destination / copyright_notice.name)
    for license_file in licenses:
        shutil.copyfile(license_file, args.destination / "licenses" / license_file.name)
    (args.destination / "rustc-version.txt").write_text(provenance, encoding="utf-8")


if __name__ == "__main__":
    main()
