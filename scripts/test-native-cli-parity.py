#!/usr/bin/env python3
"""Compare the native scanner and the JetBrains headless scanner on the same fixture."""

import argparse
import json
import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile


FIXTURE = Path(__file__).resolve().parents[1] / "fixtures" / "cli-parity"


def run_scan(command, output, env=None):
    result = subprocess.run(command, env=env, capture_output=True, text=True, timeout=150)
    if result.returncode != 1:
        raise RuntimeError(f"Expected blocked findings (exit 1)\n{result.stdout}\n{result.stderr}")
    report = json.loads(output.read_text(encoding="utf-8"))
    assert report["version"] == "2.1.0"
    run = report["runs"][0]
    assert run["columnKind"] == "utf16CodeUnits"
    assert run["invocations"][0]["executionSuccessful"]
    return run


def comparable_results(run):
    result = []
    for finding in run["results"]:
        location = finding["locations"][0]["physicalLocation"]
        artifact = location["artifactLocation"]
        region = location["region"]
        assert region["endLine"] == region["startLine"]
        assert region["endColumn"] == region["startColumn"] + 1  # ASCII anchors in this fixture
        rule = finding["ruleId"]
        assert run["tool"]["driver"]["rules"][finding["ruleIndex"]]["id"] == rule
        assert run["artifacts"][artifact["index"]]["location"]["uri"] == artifact["uri"]
        result.append((
            artifact["uri"], artifact["uriBaseId"], region["startLine"], region["startColumn"],
            rule, finding["kind"], finding["level"], finding["properties"]["verdict"],
            finding["properties"].get("directive"),
            tuple((item["kind"], item["status"]) for item in finding.get("suppressions", [])),
        ))
    return sorted(result)


def compare(project, ide, archive, cli, workspace):
    idea_folder = project / ".idea"
    idea_folder.mkdir()
    (idea_folder / "modules.xml").write_text(
        '<project version="4"><component name="ProjectModuleManager"><modules>'
        '<module fileurl="file://$PROJECT_DIR$/.idea/parity.iml" '
        'filepath="$PROJECT_DIR$/.idea/parity.iml"/></modules></component></project>',
        encoding="utf-8",
    )
    (idea_folder / "parity.iml").write_text(
        '<module type="WEB_MODULE" version="4"><component name="NewModuleRootManager">'
        '<content url="file://$MODULE_DIR$"/></component></module>',
        encoding="utf-8",
    )
    plugins = workspace / "plugins"
    with ZipFile(archive) as package:
        package.extractall(plugins)
    if ide.name.startswith("phpstorm") and os.environ.get("CSP_TEST_PHPSTORM_LICENSE_FILE"):
        config = workspace / "config"
        config.mkdir(mode=0o700)
        shutil.copyfile(os.environ["CSP_TEST_PHPSTORM_LICENSE_FILE"], config / "phpstorm.key")
        (config / "phpstorm.key").chmod(0o600)
    properties = workspace / "ide.properties"
    properties.write_text("".join(
        f"idea.{key}.path={workspace / key}\n" for key in ("config", "system", "plugins", "log")
    ), encoding="utf-8")
    properties_key = "PHPSTORM_PROPERTIES" if ide.name.startswith("phpstorm") else "IDEA_PROPERTIES"
    environment = {
        **os.environ, properties_key: str(properties), "JAVA_TOOL_OPTIONS": "-Djava.awt.headless=true",
    }
    ide_output, cli_output = workspace / "ide.sarif", workspace / "cli.sarif"
    ide_run = run_scan([ide, "csp-scan", project, ide_output, "--fail-on-blocked"], ide_output, environment)
    cli_run = run_scan([cli, project, cli_output, "--fail-on-blocked"], cli_output)
    ide_results, cli_results = comparable_results(ide_run), comparable_results(cli_run)
    if ide_results != cli_results:
        print("IDE-only results:", sorted(set(ide_results) - set(cli_results)))
        print("CLI-only results:", sorted(set(cli_results) - set(ide_results)))
        raise AssertionError("SARIF findings differ")
    # Require the expected decisions even if both implementations omit the same finding.
    expected = {
        ("relative/index.html", 1, "CSP009", "blocked"),
        ("relative/index.html", 3, "CSP011", "unknown"),
        ("relative/index.html", 4, "CSP011", "unknown"),
        ("relative/index.html", 5, "CSP009", "blocked"),
        ("review/resources.html", 1, "CSP011", "unknown"),
        ("review/resources.html", 3, "CSP011", "blocked"),
        ("review/resources.html", 4, "CSP009", "blocked"),
        ("review/resources.html", 6, "CSP009", "blocked"),
        ("review/resources.html", 8, "CSP010", "blocked"),
        ("review/resources.html", 9, "CSP010", "unknown"),
        ("review/resources.html", 10, "CSP004", "blocked"),
        ("navigation.html", 2, "CSP003", "blocked"),
        ("navigation.html", 3, "CSP003", "blocked"),
        ("frames.html", 1, "CSP003", "blocked"),
    }
    paths = {entry[0] for entry in expected}
    actual = {(item[0], item[2], item[4], item[7]) for item in cli_results if item[0] in paths}
    assert actual == expected, actual ^ expected
    accepted = {(item[0], item[4]) for item in cli_results if item[-1] == (("external", "accepted"),)}
    assert accepted == {("browser.ts", "CSP004"), ("views/button.html", "CSP002")}
    assert {"CSP001", "CSP002", "CSP004", "CSP005", "CSP006", "CSP014"} <= {
        item[4] for item in cli_results
    }
    assert {(item[0], item[4]) for item in cli_results} >= {
        ("views/script.html", "CSP004"), ("views/script.html", "CSP006"),
    }
    for metric in ("inspected", "excluded", "failed", "findings", "unknown", "accepted"):
        assert ide_run["properties"]["scanSummary"][metric] == cli_run["properties"]["scanSummary"][metric]
    print(f"SARIF matches for {len(cli_results)} findings including {len(accepted)} accepted findings.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("ide", type=Path)
    parser.add_argument("archive", type=Path)
    parser.add_argument("cli", type=Path)
    args = parser.parse_args()
    with TemporaryDirectory(prefix="csp-cli-parity-") as directory:
        workspace = Path(directory)
        project = workspace / "project"
        shutil.copytree(FIXTURE, project)
        compare(project, args.ide.resolve(), args.archive.resolve(), args.cli.resolve(), workspace)
