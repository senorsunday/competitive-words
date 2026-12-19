#!/usr/bin/env python3
"""Unit and integration tests for scripts/build-wasm-manifest.py."""

import hashlib
import importlib.util
import json
import tempfile
import unittest
from pathlib import Path

SCRIPT_PATH = Path(__file__).resolve().parent / "build-wasm-manifest.py"
SPEC = importlib.util.spec_from_file_location("build_wasm_manifest", SCRIPT_PATH)
assert SPEC is not None and SPEC.loader is not None
MOD = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(MOD)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class BuildWasmManifestTests(unittest.TestCase):
    def test_builds_manifest_with_exact_hashes_sizes_and_exclusions(self):
        with tempfile.TemporaryDirectory(prefix="cw-manifest-test-") as td:
            dist = Path(td) / "dist"
            dist.mkdir()

            index_bytes = b"<!doctype html><html><body>WASM</body></html>"
            js_bytes = b"export const ok = true;\n"
            mjs_bytes = b"export default 42;\n"
            css_bytes = b"body { color: #fff; }\n"
            wasm_bytes = b"\x00asm\x01\x00\x00\x00"
            svg_bytes = b"<svg></svg>"
            ttf_bytes = b"\x00\x01\x00\x00FAKEFONT"

            (dist / "index.html").write_bytes(index_bytes)
            (dist / "competitive-words-wasm.js").write_bytes(js_bytes)
            (dist / "helper.mjs").write_bytes(mjs_bytes)
            (dist / "styles.css").write_bytes(css_bytes)
            (dist / "abc123.wasm").write_bytes(wasm_bytes)
            (dist / "assets").mkdir()
            (dist / "assets" / "logo.svg").write_bytes(svg_bytes)
            (dist / "fonts").mkdir()
            (dist / "fonts" / "fraunces.ttf").write_bytes(ttf_bytes)

            # Files that MUST be excluded:
            # 1. Source maps
            (dist / "competitive-words-wasm.js.map").write_bytes(b'{"version":3}')
            (dist / "abc123.wasm.map").write_bytes(b'{"version":3}')
            # 2. Lexicons directory (served from Android assets instead)
            (dist / "lexicons" / "bundled").mkdir(parents=True)
            (dist / "lexicons" / "bundled" / "en-open.lex").write_bytes(b"LEXDATA")
            (dist / "lexicons" / "manifest.json").write_bytes(b'{"version":1}')
            # 3. Prior manifest file itself
            (dist / "wasm-manifest.json").write_bytes(b'{"stale":true}')
            # 4. Disallowed / unsafe extensions
            (dist / "payload.dex").write_bytes(b"DEX")
            (dist / "native.so").write_bytes(b"SO")
            (dist / "README.txt").write_bytes(b"notes")

            out_manifest = dist / "wasm-manifest.json"
            MOD.build_manifest(
                dist,
                out_manifest,
                "https://senorsunday.github.io/competitive-words///",
            )

            self.assertTrue(out_manifest.is_file())
            manifest = json.loads(out_manifest.read_text(encoding="utf-8"))

            self.assertEqual(manifest["version"], 1)
            self.assertEqual(
                manifest["baseUrl"],
                "https://senorsunday.github.io/competitive-words",
            )
            self.assertRegex(
                manifest["generatedAtUtc"],
                r"^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}Z$",
            )

            files_by_path = {entry["path"]: entry for entry in manifest["files"]}
            expected_paths = {
                "abc123.wasm": wasm_bytes,
                "assets/logo.svg": svg_bytes,
                "competitive-words-wasm.js": js_bytes,
                "fonts/fraunces.ttf": ttf_bytes,
                "helper.mjs": mjs_bytes,
                "index.html": index_bytes,
                "styles.css": css_bytes,
            }
            self.assertEqual(set(files_by_path.keys()), set(expected_paths.keys()))

            expected_total = 0
            for rel, content in expected_paths.items():
                entry = files_by_path[rel]
                self.assertEqual(entry["size"], len(content))
                self.assertEqual(entry["sha256"], sha256_bytes(content))
                expected_total += len(content)

            self.assertEqual(manifest["totalBytes"], expected_total)
            # Deterministic sorted order by relative path
            self.assertEqual(
                [e["path"] for e in manifest["files"]],
                sorted(expected_paths.keys()),
            )

    def test_rejects_missing_dist_directory(self):
        with tempfile.TemporaryDirectory(prefix="cw-manifest-missing-") as td:
            missing = Path(td) / "does-not-exist"
            with self.assertRaises(SystemExit) as ctx:
                MOD.build_manifest(missing, Path(td) / "out.json", "https://example.com")
            self.assertIn("not found", str(ctx.exception))

    def test_rejects_bundle_missing_index_html(self):
        with tempfile.TemporaryDirectory(prefix="cw-manifest-noindex-") as td:
            dist = Path(td) / "dist"
            dist.mkdir()
            (dist / "app.js").write_bytes(b"console.log(1)")
            (dist / "mod.wasm").write_bytes(b"\x00asm")
            with self.assertRaises(SystemExit) as ctx:
                MOD.build_manifest(dist, dist / "wasm-manifest.json", "https://example.com")
            self.assertIn("index=False", str(ctx.exception))

    def test_rejects_bundle_missing_wasm(self):
        with tempfile.TemporaryDirectory(prefix="cw-manifest-nowasm-") as td:
            dist = Path(td) / "dist"
            dist.mkdir()
            (dist / "index.html").write_bytes(b"<html></html>")
            (dist / "app.js").write_bytes(b"console.log(1)")
            with self.assertRaises(SystemExit) as ctx:
                MOD.build_manifest(dist, dist / "wasm-manifest.json", "https://example.com")
            self.assertIn("wasm=False", str(ctx.exception))

    def test_rejects_bundle_missing_js(self):
        with tempfile.TemporaryDirectory(prefix="cw-manifest-nojs-") as td:
            dist = Path(td) / "dist"
            dist.mkdir()
            (dist / "index.html").write_bytes(b"<html></html>")
            (dist / "mod.wasm").write_bytes(b"\x00asm")
            with self.assertRaises(SystemExit) as ctx:
                MOD.build_manifest(dist, dist / "wasm-manifest.json", "https://example.com")
            self.assertIn("js=False", str(ctx.exception))

    def test_real_wasm_dist_if_present_generates_valid_manifest(self):
        repo_root = SCRIPT_PATH.parent.parent
        dist_dir = repo_root / "web" / "build" / "dist" / "wasmJs" / "productionExecutable"
        if not dist_dir.is_dir():
            self.skipTest("WASM productionExecutable dist not built on disk")

        with tempfile.TemporaryDirectory(prefix="cw-manifest-real-") as td:
            out_manifest = Path(td) / "wasm-manifest.json"
            MOD.build_manifest(
                dist_dir,
                out_manifest,
                "https://senorsunday.github.io/competitive-words",
            )
            manifest = json.loads(out_manifest.read_text(encoding="utf-8"))
            paths = [f["path"] for f in manifest["files"]]
            self.assertIn("index.html", paths)
            self.assertIn("app.js", paths)
            self.assertIn("multiplayer.js", paths)
            self.assertIn("styles.css", paths)
            self.assertIn("fonts/fraunces.ttf", paths)
            self.assertIn("fonts/plus_jakarta_sans.ttf", paths)
            self.assertIn("fonts/atkinson_hyperlegible.ttf", paths)
            self.assertIn("fonts/lexend.ttf", paths)
            self.assertTrue(any(p.endswith(".wasm") for p in paths))
            self.assertFalse(any(p.endswith(".map") for p in paths))
            self.assertFalse(any(p.startswith("lexicons/") for p in paths))
            self.assertGreater(manifest["totalBytes"], 100_000)


if __name__ == "__main__":
    unittest.main()
