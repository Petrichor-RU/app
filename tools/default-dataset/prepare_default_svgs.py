#!/usr/bin/env python3
"""Render the 15 default clothing Inkscape SVGs as transparent PNG drawables.

Requires ImageMagick with librsvg support. Compose cannot load SVG resources on Android.
"""

from __future__ import annotations

import argparse
import re
import subprocess
import xml.etree.ElementTree as ET
from pathlib import Path

SVG_MAPPING: dict[str, str] = {
    "t-shirt.svg": "default_t_shirt.png",
    "shirt.svg": "default_shirt.png",
    "longsleeve.svg": "default_longsleeve.png",
    "sweater.svg": "default_sweater.png",
    "hoodie.svg": "default_hoodie.png",
    "vest.svg": "default_vest.png",
    "jacket.svg": "default_jacket.png",
    "coat.svg": "default_coat.png",
    "jeans.svg": "default_jeans.png",
    "trousers.svg": "default_trousers.png",
    "shorts.svg": "default_shorts.png",
    "cap.svg": "default_cap.png",
    "beanie.svg": "default_beanie.png",
    "scarf.svg": "default_scarf.png",
    "gloves.svg": "default_gloves.png",
}

SVG_NS = "{http://www.w3.org/2000/svg}"


def normalise_svg_text(raw_text: str, source_name: str) -> str:
    """Normalise root `width` and `height` from `50mm` to `50` and verify XML structure."""
    # Validate input XML and verify expected viewBox before modifying text.
    root = ET.fromstring(raw_text)
    if root.tag != f"{SVG_NS}svg" and root.tag != "svg":
        raise ValueError(f"{source_name}: unexpected root element {root.tag!r}")
    view_box = root.attrib.get("viewBox")
    if view_box != "0 0 50 50":
        raise ValueError(f"{source_name}: expected viewBox='0 0 50 50', got {view_box!r}")

    # Replace width="50mm" and height="50mm" on the root <svg ...> opening tag only.
    def replace_root_dims(match: re.Match[str]) -> str:
        tag = match.group(0)
        tag = re.sub(r'\bwidth="50(?:mm)?"', 'width="50"', tag, count=1)
        tag = re.sub(r'\bheight="50(?:mm)?"', 'height="50"', tag, count=1)
        return tag

    normalised, count = re.subn(r"<svg\b[^>]*>", replace_root_dims, raw_text, count=1)
    if count != 1:
        raise ValueError(f"{source_name}: failed to locate root <svg> tag")

    # Verify normalised output is valid XML with unitless 50x50 dimensions.
    checked = ET.fromstring(normalised)
    if checked.attrib.get("width") != "50" or checked.attrib.get("height") != "50":
        raise ValueError(
            f"{source_name}: normalised dimensions mismatch "
            f"(width={checked.attrib.get('width')!r}, height={checked.attrib.get('height')!r})"
        )
    return normalised if normalised.endswith("\n") else normalised + "\n"


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "--source-dir",
        type=Path,
        required=True,
        help="Directory containing the 15 source clothing SVG files",
    )
    parser.add_argument(
        "--output-dir",
        type=Path,
        default=Path("shared/composeResources/drawable"),
        help="Destination Compose Multiplatform drawable directory",
    )
    args = parser.parse_args()

    args.output_dir.mkdir(parents=True, exist_ok=True)
    for src_name, dst_name in SVG_MAPPING.items():
        src_path = args.source_dir / src_name
        if not src_path.is_file():
            raise FileNotFoundError(f"Missing required source SVG: {src_path}")
        raw_text = src_path.read_text(encoding="utf-8")
        normalised = normalise_svg_text(raw_text, src_name)
        dst_path = args.output_dir / dst_name
        # Render the 50-unit artwork at 500 px for high-density screens.
        subprocess.run(
            ["magick", "-background", "none", "-density", "960", "RSVG:-", "-strip", f"PNG32:{dst_path}"],
            input=normalised.encode("utf-8"),
            check=True,
        )
        print(f"Wrote {dst_path}")


if __name__ == "__main__":
    main()
