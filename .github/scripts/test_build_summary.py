import tempfile
import unittest
from pathlib import Path

from build_summary import summary


class BuildSummary(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.build = Path(folder.name)

    def put(self, path, text):
        file = self.build / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text, encoding="utf-8")

    def test_results(self):
        for name, failures in (("A", 0), ("B", 2)):
            self.put(f"test-results/testDebugUnitTest/{name}.xml", f'<testsuite tests="5" failures="{failures}" errors="1" skipped="1"/>')
        self.put("reports/lint-results-release.xml", '''<issues>
            <issue id="Bad" severity="Error" message="a | b"><location file="/x/Look.kt" line="7"/></issue>
            <issue id="Old" severity="Warning" message="w"/></issues>''')
        self.put("outputs/apk/release/app-release.apk", "x" * 20_000)
        text = summary(self.build)
        for part in ("Tests: 10, failed: 4, skipped: 2", "Release APK: 0.02 MB", "Lint: 1 errors, 1 warnings and notes", "| Bad | Look.kt:7 | a \\| b |"):
            self.assertIn(part, text)
        self.assertNotIn("| Old |", text)

    def test_nothing_was_built(self):
        text = summary(self.build)
        for part in ("Tests: no results", "Release APK: not built", "Lint: no report"):
            self.assertIn(part, text)


if __name__ == "__main__":
    unittest.main()
