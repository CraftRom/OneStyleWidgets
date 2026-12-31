"""Prints the results of a build as Markdown for the summary page of the check: tests, lint findings and the APK size."""
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

MAX_ROWS = 30


def tests(folder):
    total = failed = skipped = 0
    for path in sorted(folder.glob("*.xml")):
        suite = ET.parse(path).getroot()
        total += int(suite.get("tests", 0))
        failed += int(suite.get("failures", 0)) + int(suite.get("errors", 0))
        skipped += int(suite.get("skipped", 0))
    return f"Tests: {total}, failed: {failed}, skipped: {skipped}" if total else "Tests: no results"


def cell(text):
    return " ".join(text.split()).replace("|", "\\|").replace("<", "&lt;").replace("`", "'")[:200]


def lint(report):
    if not report.exists():
        return ["Lint: no report"]
    issues = ET.parse(report).getroot().findall("issue")
    errors = [issue for issue in issues if issue.get("severity") in ("Error", "Fatal")]
    lines = [f"Lint: {len(errors)} errors, {len(issues) - len(errors)} warnings and notes"]
    if errors:
        lines += ["", "| Issue | Place | Message |", "| --- | --- | --- |"]
    for issue in errors[:MAX_ROWS]:
        place = issue.find("location")
        where = "" if place is None else f"{Path(place.get('file', '')).name}:{place.get('line', '')}"
        lines.append(f"| {cell(issue.get('id', ''))} | {cell(where)} | {cell(issue.get('message', ''))} |")
    return lines


def apk(path):
    return f"Release APK: {path.stat().st_size / 1e6:.2f} MB" if path.exists() else "Release APK: not built"


def summary(build):
    return "\n".join([
        "## Build results",
        "",
        "- " + tests(build / "test-results/testDebugUnitTest"),
        "- " + apk(build / "outputs/apk/release/app-release.apk"),
        "",
        *lint(build / "reports/lint-results-release.xml"),
    ])


if __name__ == "__main__":
    print(summary(Path(sys.argv[1])))
