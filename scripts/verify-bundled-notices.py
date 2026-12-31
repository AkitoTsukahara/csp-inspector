#!/usr/bin/env python3
"""Compare the JVM libraries in a CSP Inspector ZIP with its third-party notices."""

import argparse
from typing import BinaryIO, Union
from pathlib import Path
import re
from zipfile import BadZipFile, ZipFile


NOTICES = "csp-inspector/licenses/THIRD_PARTY_NOTICES.md"
LIB = "csp-inspector/lib/"
COMPONENT = re.compile(r"\|\s*[^|]*`[\w.-]+:([\w.-]+)`[^|]*\|\s*([\w.+-]+)\s*\|")


def verify(archive: Union[Path, BinaryIO]) -> None:
    with ZipFile(archive) as bundle:
        names = bundle.namelist()
        if names.count(NOTICES) != 1:
            raise ValueError(f"Expected one {NOTICES}")
        rows = bundle.read(NOTICES).decode("utf-8").splitlines()

    declared = {}
    for row in rows:
        if not row.startswith("|") or "`" not in row:
            continue
        match = COMPONENT.match(row)
        if not match:
            raise ValueError(f"Malformed component notice: {row}")
        artifact, version = match.groups()
        if artifact in declared:
            raise ValueError(f"Duplicate component notice for {artifact}")
        declared[artifact] = version

    jars = [entry[len(LIB):] for entry in names if entry.startswith(LIB) and entry.endswith(".jar")]
    main = [
        jar for jar in jars
        if re.fullmatch(r"csp-inspector-\d+\.\d+\.\d+(?:-[\w.-]+)?\.jar", jar)
        and not jar.endswith("-searchableOptions.jar")
    ]
    if len(main) != 1:
        raise ValueError("Expected one CSP Inspector plugin JAR")
    jars.remove(main[0])
    options = main[0][:-4] + "-searchableOptions.jar"
    if options in jars:
        jars.remove(options)

    expected = sorted(f"{artifact}-{version}.jar" for artifact, version in declared.items())
    if sorted(jars) != expected:
        raise ValueError(f"Bundled JARs {sorted(jars)} do not match notices {expected}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path)
    try:
        verify(parser.parse_args().archive)
    except (BadZipFile, OSError, ValueError) as error:
        parser.error(str(error))
