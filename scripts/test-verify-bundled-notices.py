import io
from pathlib import Path
import runpy
import unittest
from zipfile import ZipFile


verify = runpy.run_path(str(Path(__file__).with_name("verify-bundled-notices.py")))["verify"]
NOTICE = "| Example (`org.example:example`) | 1.2.3 | License |"
PLUGIN = "csp-inspector-0.1.6-rc.1"


def distribution(jars, notices):
    archive = io.BytesIO()
    with ZipFile(archive, "w") as bundle:
        for jar in [PLUGIN, PLUGIN + "-searchableOptions", *jars]:
            bundle.writestr(f"csp-inspector/lib/{jar}.jar", b"")
        bundle.writestr("csp-inspector/licenses/THIRD_PARTY_NOTICES.md", notices)
    return archive


class BundledNoticesTest(unittest.TestCase):
    def test_matches_exact_artifact_and_version(self):
        verify(distribution(["example-1.2.3"], NOTICE))

    def test_mismatched_or_missing_library(self):
        for jars in [[], ["example-1.2.4"], ["other-1.2.3"], ["example-1.2.3", "extra-1.0"]]:
            with self.subTest(jars=jars), self.assertRaisesRegex(ValueError, "Bundled JARs"):
                verify(distribution(jars, NOTICE))

    def test_missing_malformed_or_duplicate_notice(self):
        for text in ["", NOTICE.replace("1.2.3", ""), NOTICE + "\n" + NOTICE]:
            with self.subTest(text=text), self.assertRaises(ValueError):
                verify(distribution(["example-1.2.3"], text))


if __name__ == "__main__":
    unittest.main()
