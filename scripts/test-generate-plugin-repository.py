import io
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from xml.etree import ElementTree
from zipfile import ZipFile


GENERATOR = Path(__file__).with_name("generate-plugin-repository.py")


class PluginRepositoryTest(unittest.TestCase):
    def setUp(self):
        directory = TemporaryDirectory()
        self.addCleanup(directory.cleanup)
        self.archive = Path(directory.name) / "csp inspector.zip"

    def write_archive(self, plugin_id="dev.cspinspector", build_range='since-build="261" until-build="263.*"'):
        jar_bytes = io.BytesIO()
        with ZipFile(jar_bytes, "w") as jar:
            descriptor = (
                f"<idea-plugin><id>{plugin_id}</id><name>CSP Inspector</name><version>0.1.6</version>"
                f"<idea-version {build_range} /></idea-plugin>"
            )
            jar.writestr("META-INF/plugin.xml", descriptor)
        with ZipFile(self.archive, "w") as archive:
            archive.writestr("csp-inspector/lib/csp-inspector.jar", jar_bytes.getvalue())

    def generate(self, url="https://updates.example.test/plugins/"):
        return subprocess.run(
            [sys.executable, str(GENERATOR), str(self.archive), url],
            capture_output=True, text=True, check=False,
        )

    def test_listing_preserves_descriptor_and_encodes_url(self):
        self.write_archive()
        result = self.generate()
        self.assertEqual(result.returncode, 0, result.stderr)
        listing = ElementTree.fromstring(result.stdout)
        self.assertEqual(listing.tag, "plugins")
        plugin, = listing
        self.assertEqual(plugin.attrib, {
            "id": "dev.cspinspector",
            "version": "0.1.6",
            "url": "https://updates.example.test/plugins/csp%20inspector.zip",
        })
        self.assertEqual(plugin.find("idea-version").attrib, {"since-build": "261", "until-build": "263.*"})
        self.assertEqual(plugin.findtext("name"), "CSP Inspector")

    def test_rejects_another_plugin(self):
        self.write_archive(plugin_id="example.unrelated.plugin")
        result = self.generate()
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(result.stdout, "")
        self.assertIn("dev.cspinspector", result.stderr)

    def test_requires_a_complete_build_range(self):
        self.write_archive(build_range='since-build="261"')
        result = self.generate()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("both IDE build bounds", result.stderr)

    def test_rejects_insecure_or_credential_bearing_urls(self):
        self.write_archive()
        for url in [
            "http://updates.example.test",
            "https://token@updates.example.test",
            "https://updates.example.test?token=example",
            "https://updates.example.test#fragment",
        ]:
            with self.subTest(url=url):
                result = self.generate(url)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(result.stdout, "")


if __name__ == "__main__":
    unittest.main()
