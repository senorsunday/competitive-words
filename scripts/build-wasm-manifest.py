#!/usr/bin/env python3
"""
Builds a SHA-256 verified wasm-manifest.json describing the deployable Kotlin/Wasm
web bundle so Android clients can securely download, verify, cache, and serve the
WASM build directly over a local Wi-Fi HTTP/HTTPS server.
"""
import hashlib
import json
import sys
from datetime import datetime, timezone
from pathlib import Path

ALLOWED_EXTENSIONS = {
    ".html",
    ".js",
    ".mjs",
    ".css",
    ".wasm",
    ".json",
    ".svg",
    ".png",
    ".ico",
    ".ttf",
}

EXCLUDED_NAMES = {
    "wasm-manifest.json",
}


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        while True:
            chunk = f.read(65536)
            if not chunk:
                break
            h.update(chunk)
    return h.hexdigest()


def build_manifest(dist_dir: Path, out_manifest: Path, base_url: str) -> None:
    if not dist_dir.is_dir():
        raise SystemExit(f"WASM dist directory not found: {dist_dir}")

    entries = []
    total_bytes = 0
    has_index = False
    has_wasm = False
    has_js = False

    for path in sorted(dist_dir.rglob("*")):
        if not path.is_file():
            continue
        rel = path.relative_to(dist_dir).as_posix()
        # Android serves its own bundled 16 lexicons from assets/lexicons/, so exclude lexicons/
        if rel.startswith("lexicons/"):
            continue
        if path.name in EXCLUDED_NAMES:
            continue
        # Exclude source maps
        if rel.endswith(".map"):
            continue
        if path.suffix.lower() not in ALLOWED_EXTENSIONS:
            continue

        size = path.stat().st_size
        digest = sha256_file(path)
        entries.append({
            "path": rel,
            "sha256": digest,
            "size": size,
        })
        total_bytes += size
        if rel == "index.html":
            has_index = True
        if path.suffix.lower() == ".wasm":
            has_wasm = True
        if path.suffix.lower() in (".js", ".mjs"):
            has_js = True

    if not (has_index and has_wasm and has_js):
        raise SystemExit(
            f"Incomplete WASM bundle in {dist_dir} "
            f"(index={has_index}, wasm={has_wasm}, js={has_js})"
        )

    manifest = {
        "version": 1,
        "generatedAtUtc": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "baseUrl": base_url.rstrip("/"),
        "totalBytes": total_bytes,
        "files": entries,
    }
    out_manifest.parent.mkdir(parents=True, exist_ok=True)
    out_manifest.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(
        f"Built WASM manifest with {len(entries)} file(s) "
        f"({total_bytes:,} bytes) -> {out_manifest}"
    )


if __name__ == "__main__":
    dist = Path(sys.argv[1]) if len(sys.argv) > 1 else Path("web/build/dist/wasmJs/productionExecutable")
    out = Path(sys.argv[2]) if len(sys.argv) > 2 else dist / "wasm-manifest.json"
    url = sys.argv[3] if len(sys.argv) > 3 else "https://senorsunday.github.io/competitive-words"
    build_manifest(dist, out, url)
