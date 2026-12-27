#!/usr/bin/env python3
"""Generate a JetBrains custom repository listing from a CSP Inspector ZIP."""

import argparse
import io
from pathlib import Path, PurePosixPath
from urllib.parse import quote, urlsplit
from xml.etree import ElementTree
from zipfile import BadZipFile, ZipFile


def plugin_descriptor(archive: Path) -> ElementTree.Element:
    descriptors = []
    with ZipFile(archive) as bundle:
        for entry in bundle.infolist():
            parts = PurePosixPath(entry.filename).parts
            if len(parts) != 3 or parts[1] != "lib" or not parts[2].endswith(".jar"):
                continue
            with ZipFile(io.BytesIO(bundle.read(entry))) as jar:
                if "META-INF/plugin.xml" in jar.namelist():
                    descriptors.append(ElementTree.fromstring(jar.read("META-INF/plugin.xml")))
    if len(descriptors) != 1 or descriptors[0].tag != "idea-plugin":
        raise ValueError("Expected one plugin descriptor in the ZIP's lib JARs.")
    return descriptors[0]


def repository_xml(archive: Path, base_url: str) -> str:
    url = urlsplit(base_url)
    if url.scheme != "https" or not url.hostname or url.username is not None or url.query or url.fragment:
        raise ValueError("Use an HTTPS base URL without credentials, a query or a fragment.")
    if archive.suffix != ".zip":
        raise ValueError("Provide the plugin distribution ZIP.")

    descriptor = plugin_descriptor(archive)
    plugin_id = descriptor.findtext("id", "").strip()
    name = descriptor.findtext("name", "").strip()
    version = descriptor.findtext("version", "").strip()
    compatibility = descriptor.find("idea-version")
    if plugin_id != "dev.cspinspector":
        raise ValueError("The archive does not contain the dev.cspinspector plugin.")
    build_range = {}
    if compatibility is not None:
        build_range = {
            bound: compatibility.get(bound, "").strip()
            for bound in ("since-build", "until-build")
        }
    if not name or not version or not build_range or not all(build_range.values()):
        raise ValueError("The descriptor must declare a name, a version and both IDE build bounds.")

    listing = ElementTree.Element("plugins")
    plugin = ElementTree.SubElement(listing, "plugin", {
        "id": plugin_id,
        "version": version,
        "url": f"{url.geturl().rstrip('/')}/{quote(archive.name)}",
    })
    ElementTree.SubElement(plugin, "idea-version", build_range)
    ElementTree.SubElement(plugin, "name").text = name
    ElementTree.indent(listing, space="  ")
    return ElementTree.tostring(listing, encoding="unicode", xml_declaration=True)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("archive", type=Path, help="The CSP Inspector distribution ZIP")
    parser.add_argument("base_url", help="Stable HTTPS directory URL that will serve the ZIP")
    args = parser.parse_args()
    try:
        print(repository_xml(args.archive, args.base_url))
    except (ValueError, OSError, BadZipFile, ElementTree.ParseError) as error:
        parser.error(str(error))


if __name__ == "__main__":
    main()
