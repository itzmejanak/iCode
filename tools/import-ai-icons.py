#!/usr/bin/env python3
"""Import AI provider, model-family, and speech-provider SVG icons into iCode.

Usage:
    tools/import-ai-icons.py

Fetches the curated brand icon set from:
  - @lobehub/icons-static-svg (MIT): https://github.com/lobehub/lobe-icons
  - simple-icons (CC0-1.0, for icons Lobe Icons omits): https://github.com/simple-icons/simple-icons

Writes, replacing what was there:
    app/src/main/assets/ai-icons/manifest.json      upstream versions, canonical ids, monochrome ids
    app/src/main/assets/ai-icons/icons/<id>.svg     normalized 24x24 SVGs for AndroidSVG
    app/src/main/resources/licenses/MIT-Lobe-Icons.txt
    app/src/main/resources/licenses/CC0-Simple-Icons.txt
"""

import io
import json
import os
import re
import shutil
import sys
import tarfile
import urllib.request
import xml.etree.ElementTree as ET

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ASSETS = os.path.join(REPO, "app", "src", "main", "assets", "ai-icons")
LICENSES = os.path.join(REPO, "app", "src", "main", "resources", "licenses")

LOBE_META_URL = "https://registry.npmjs.org/@lobehub/icons-static-svg/latest"
LOBE_LICENSE_URL = "https://raw.githubusercontent.com/lobehub/lobe-icons/master/LICENSE"
SI_META_URL = "https://registry.npmjs.org/simple-icons/latest"
SI_LICENSE_URL = "https://raw.githubusercontent.com/simple-icons/simple-icons/develop/LICENSE.md"

# Canonical icon id -> @lobehub/icons-static-svg slug (hybrid: full-color where brands
# are known by color; theme-tinted monochrome where brands are monochrome).
LOBE_ICONS = {
    # Core assistant providers
    "openai": "openai",
    "anthropic": "anthropic",
    "claude": "claude-color",
    "gemini": "gemini-color",
    "google": "google-color",
    "gemma": "gemma-color",
    "openrouter": "openrouter",
    "ollama": "ollama",
    # Model families
    "deepseek": "deepseek-color",
    "meta": "meta-color",
    "qwen": "qwen-color",
    "mistral": "mistral-color",
    "grok": "grok",
    "xai": "xai",
    "kimi": "kimi-color",
    "moonshot": "moonshot",
    "zai": "zai",
    "zhipu": "zhipu-color",
    "cohere": "cohere-color",
    "perplexity": "perplexity-color",
    "microsoft": "microsoft-color",
    "nvidia": "nvidia-color",
    "nova": "nova",
    "aws": "aws-color",
    "minimax": "minimax-color",
    "doubao": "doubao-color",
    "bytedance": "bytedance-color",
    "wenxin": "wenxin-color",
    "hunyuan": "hunyuan-color",
    "yi": "yi-color",
    "stepfun": "stepfun-color",
    "nousresearch": "nousresearch",
    "huggingface": "huggingface-color",
    "ibm": "ibm",
    "ai21": "ai21",
    "inception": "inception",
    "liquid": "liquid",
    "arcee": "arcee-color",
    "inflection": "inflection",
    "ai2": "ai2-color",
    "internlm": "internlm-color",
    "baichuan": "baichuan-color",
    "xiaomimimo": "xiaomimimo",
    "reka": "reka",
    # OpenAI-compatible hosts & gateways
    "groq": "groq",
    "together": "together-color",
    "fireworks": "fireworks-color",
    "cerebras": "cerebras-color",
    "sambanova": "sambanova-color",
    "deepinfra": "deepinfra-color",
    "lmstudio": "lmstudio",
    "vllm": "vllm-color",
    "github": "github",
    "azure": "azure-color",
    "bedrock": "bedrock-color",
    "vertexai": "vertexai-color",
    "cloudflare": "cloudflare-color",
    "novita": "novita-color",
    "siliconcloud": "siliconcloud-color",
    "hyperbolic": "hyperbolic-color",
    "nebius": "nebius",
    "venice": "venice",
    "poe": "poe-color",
    "vercel": "vercel",
    "chutes": "chutes",
    "openwebui": "openwebui",
    # Speech providers
    "assemblyai": "assemblyai-color",
    "googlecloud": "googlecloud-color",
    "elevenlabs": "elevenlabs",
}

# Gap-fill icons from Simple Icons (CC0-1.0) that Lobe Icons omits.
SIMPLE_ICONS = {
    "deepgram": "deepgram",
    "android": "android",
}

NAMED_COLORS = {
    'fill="gold"': 'fill="#FFD700"',
    "fill='gold'": 'fill="#FFD700"',
}


def fetch(url: str) -> bytes:
    req = urllib.request.Request(url, headers={"User-Agent": "iCode-import-ai-icons/1.0"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return resp.read()


def normalize_svg(svg: str, ensure_current_color: bool = False) -> str:
    """Strip CSS-only attributes (1em sizing, flex style) so AndroidSVG scales cleanly from viewBox."""
    svg = svg.strip()
    svg = re.sub(r'\s+(?:width|height)="1em"', "", svg)
    svg = re.sub(r'\s+style="flex:none;line-height:1"', "", svg)
    svg = re.sub(r'\s+role="img"', "", svg)
    for named, hex_attr in NAMED_COLORS.items():
        svg = svg.replace(named, hex_attr)
    if ensure_current_color and 'fill="' not in svg.split(">", 1)[0]:
        svg = svg.replace("<svg ", '<svg fill="currentColor" ', 1)
    # Verify well-formed XML and presence of viewBox.
    root = ET.fromstring(svg)
    if "viewBox" not in root.attrib:
        raise ValueError("SVG missing viewBox attribute")
    return svg + "\n"


def is_monochrome_only(svg: str) -> bool:
    """True when the icon paints exclusively with currentColor (no explicit hex palette colors)."""
    has_hex = bool(re.search(r'(?:fill|stroke|stop-color|color)="#[0-9a-fA-F]{3,6}"', svg))
    return "currentColor" in svg and not has_hex


def main() -> None:
    lobe_meta = json.loads(fetch(LOBE_META_URL))
    lobe_ver = lobe_meta["version"]
    lobe_tgz = fetch(lobe_meta["dist"]["tarball"])

    si_meta = json.loads(fetch(SI_META_URL))
    si_ver = si_meta["version"]

    icons_dir = os.path.join(ASSETS, "icons")
    shutil.rmtree(icons_dir, ignore_errors=True)
    os.makedirs(icons_dir, exist_ok=True)

    mono_ids = []
    written = {}

    with tarfile.open(fileobj=io.BytesIO(lobe_tgz), mode="r:gz") as tf:
        members = {
            m.name.split("/")[-1].removesuffix(".svg"): m
            for m in tf.getmembers()
            if m.name.endswith(".svg")
        }
        missing = sorted(slug for slug in LOBE_ICONS.values() if slug not in members)
        if missing:
            sys.exit(f"Missing Lobe Icons slugs: {missing}")
        for icon_id, slug in sorted(LOBE_ICONS.items()):
            raw = tf.extractfile(members[slug]).read().decode("utf-8")
            svg = normalize_svg(raw)
            if is_monochrome_only(svg):
                mono_ids.append(icon_id)
            with open(os.path.join(icons_dir, f"{icon_id}.svg"), "w", encoding="utf-8") as out:
                out.write(svg)
            written[icon_id] = f"lobe:{slug}"

    for icon_id, slug in sorted(SIMPLE_ICONS.items()):
        url = f"https://cdn.jsdelivr.net/npm/simple-icons@{si_ver}/icons/{slug}.svg"
        raw = fetch(url).decode("utf-8")
        svg = normalize_svg(raw, ensure_current_color=True)
        if is_monochrome_only(svg):
            mono_ids.append(icon_id)
        with open(os.path.join(icons_dir, f"{icon_id}.svg"), "w", encoding="utf-8") as out:
            out.write(svg)
        written[icon_id] = f"simple-icons:{slug}"

    manifest = {
        "sources": {
            "lobe": f"@lobehub/icons-static-svg {lobe_ver} (MIT): https://github.com/lobehub/lobe-icons",
            "simple-icons": f"simple-icons {si_ver} (CC0-1.0): https://github.com/simple-icons/simple-icons",
        },
        "monochrome": sorted(mono_ids),
        "icons": dict(sorted(written.items())),
    }
    with open(os.path.join(ASSETS, "manifest.json"), "w", encoding="utf-8") as out:
        json.dump(manifest, out, indent=2, ensure_ascii=False)
        out.write("\n")

    os.makedirs(LICENSES, exist_ok=True)
    with open(os.path.join(LICENSES, "MIT-Lobe-Icons.txt"), "wb") as out:
        out.write(fetch(LOBE_LICENSE_URL))
    with open(os.path.join(LICENSES, "CC0-Simple-Icons.txt"), "wb") as out:
        out.write(fetch(SI_LICENSE_URL))

    print(
        f"Imported {len(written)} AI icons "
        f"({len(mono_ids)} monochrome, {len(written) - len(mono_ids)} color) "
        f"from Lobe Icons {lobe_ver} + Simple Icons {si_ver}."
    )


if __name__ == "__main__":
    main()
