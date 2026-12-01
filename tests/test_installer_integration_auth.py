import importlib.util
import io
import os
from pathlib import Path
import unittest
from unittest import mock


PATH = Path(__file__).resolve().parents[1] / "scripts/install/test_integration.py"
SPEC = importlib.util.spec_from_file_location("installer_integration_auth_fixture", PATH)
integration = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(integration)


class InstallerIntegrationAuthenticationTests(unittest.TestCase):
    def request(self, environment, url="https://api.github.com/repos/example/pack/releases/latest"):
        with mock.patch.dict(os.environ, environment, clear=True), mock.patch.object(
            integration.urllib.request, "urlopen", return_value=io.BytesIO(b'{"tag_name":"pack/v1.0.0"}')
        ) as opened:
            self.assertEqual(integration.github_json(url), {"tag_name": "pack/v1.0.0"})
            return opened.call_args.args[0]

    def test_workflow_token_authenticates_release_metadata(self):
        request = self.request({"GH_TOKEN": "fixture-token", "GITHUB_TOKEN": "fallback-token"})
        self.assertEqual(request.get_header("Authorization"), "Bearer fixture-token")

    def test_github_token_fallback_is_supported(self):
        request = self.request({"GITHUB_TOKEN": "fixture-fallback"})
        self.assertEqual(request.get_header("Authorization"), "Bearer fixture-fallback")

    def test_public_request_remains_available_without_credentials(self):
        self.assertIsNone(self.request({}).get_header("Authorization"))

    def test_token_is_not_sent_to_other_hosts_or_plain_http(self):
        for url in ("http://127.0.0.1:8123/fixture", "https://example.com/fixture", "http://api.github.com/fixture"):
            with self.subTest(url=url):
                self.assertIsNone(self.request({"GH_TOKEN": "fixture-token"}, url).get_header("Authorization"))

    def test_redirects_do_not_forward_the_api_token(self):
        request = self.request({"GH_TOKEN": "fixture-token"})
        self.assertEqual(request.get_header("Authorization"), "Bearer fixture-token")
        for destination in ("https://example.com/fixture", "http://api.github.com/fixture",
                            "https://api.github.com/renamed-repository"):
            with self.subTest(destination=destination):
                redirected = integration.urllib.request.HTTPRedirectHandler().redirect_request(
                    request, None, 302, "Found", {}, destination)
                self.assertIsNone(redirected.get_header("Authorization"))
