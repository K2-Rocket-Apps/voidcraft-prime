"""Regenerate Issue #134's 16x16 placeholder atlas tiles and simple block models."""

from __future__ import annotations

import json
from pathlib import Path

from PIL import Image, ImageDraw


ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "modules/voidcraft-client/src/main/resources/assets/voidcraft"

PALETTE = {
    "ablative_plate": ((166, 179, 188), (105, 122, 135), (219, 228, 231)),
    "slag": ((61, 63, 66), (34, 37, 42), (130, 81, 53)),
    "hull_plate": ((81, 111, 129), (43, 69, 86), (157, 185, 196)),
    "belt_armor": ((48, 57, 75), (23, 31, 48), (109, 123, 143)),
    "spall_liner": ((184, 192, 185), (114, 130, 126), (227, 224, 204)),
    "structural_rib": ((93, 106, 114), (42, 51, 59), (170, 185, 188)),
    "reactive_plate": ((154, 84, 46), (76, 55, 49), (241, 165, 54)),
    "grate": ((61, 71, 77), (23, 30, 36), (146, 159, 159)),
    "catwalk": ((104, 113, 115), (42, 52, 58), (192, 201, 190)),
    "wall_panel": ((117, 137, 146), (57, 75, 85), (199, 215, 213)),
    "light_strip": ((48, 70, 85), (24, 37, 49), (112, 242, 246)),
}


def draw_tile(name: str, base: tuple[int, ...], dark: tuple[int, ...], accent: tuple[int, ...]) -> Image.Image:
    image = Image.new("RGB", (16, 16), base)
    draw = ImageDraw.Draw(image)
    draw.rectangle((0, 0, 15, 15), outline=dark, width=1)
    if name in {"hull_plate", "ablative_plate", "belt_armor"}:
        for offset in (3, 11):
            draw.line((offset, 1, offset, 14), fill=dark, width=1)
            draw.line((1, offset, 14, offset), fill=dark, width=1)
        for x, y in ((2, 2), (13, 2), (2, 13), (13, 13)):
            draw.point((x, y), fill=accent)
        if name == "ablative_plate":
            draw.line((4, 7, 11, 7), fill=accent, width=2)
        elif name == "belt_armor":
            draw.line((4, 4, 11, 11), fill=accent, width=2)
            draw.line((11, 4, 4, 11), fill=accent, width=2)
    elif name == "slag":
        draw.line((3, 2, 7, 6, 5, 10, 12, 14), fill=dark, width=2)
        draw.line((10, 1, 8, 5, 13, 9), fill=accent, width=1)
    elif name == "spall_liner":
        for x in (1, 8):
            for y in (1, 8):
                draw.rectangle((x, y, x + 5, y + 5), outline=dark)
                draw.point((x + 2, y + 2), fill=accent)
    elif name == "structural_rib":
        draw.rectangle((5, 1, 10, 14), fill=dark)
        draw.rectangle((1, 5, 14, 10), fill=dark)
        draw.rectangle((6, 6, 9, 9), fill=accent)
    elif name == "reactive_plate":
        draw.rectangle((3, 3, 12, 12), outline=dark, width=2)
        draw.line((3, 12, 12, 3), fill=accent, width=3)
    elif name == "grate":
        for x in (2, 6, 10, 14):
            draw.line((x, 1, x, 14), fill=accent)
        for y in (2, 6, 10, 14):
            draw.line((1, y, 14, y), fill=dark)
    elif name == "catwalk":
        for x in range(-16, 16, 5):
            draw.line((x, 1, x + 14, 15), fill=accent)
        draw.line((1, 4, 14, 4), fill=dark)
        draw.line((1, 11, 14, 11), fill=dark)
    elif name == "wall_panel":
        draw.rectangle((2, 2, 13, 13), outline=accent)
        draw.line((8, 2, 8, 13), fill=dark)
    elif name == "light_strip":
        draw.rectangle((3, 5, 12, 10), fill=dark)
        draw.rectangle((4, 6, 11, 9), fill=accent)
    return image


def main() -> None:
    for name, (base, dark, accent) in PALETTE.items():
        texture = ASSETS / "textures/block" / f"{name}.png"
        texture.parent.mkdir(parents=True, exist_ok=True)
        draw_tile(name, base, dark, accent).save(texture, optimize=True)

        block_model = ASSETS / "models/block" / f"{name}.json"
        block_model.write_text(json.dumps({
            "parent": "block/cube_all",
            "textures": {"all": f"voidcraft:block/{name}"},
        }, indent=2) + "\n", encoding="utf-8")

        item_model = ASSETS / "models/item" / f"{name}.json"
        item_model.write_text(json.dumps({
            "parent": f"voidcraft:block/{name}",
        }, indent=2) + "\n", encoding="utf-8")

        blockstate = ASSETS / "blockstates" / f"{name}.json"
        blockstate.write_text(json.dumps({
            "variants": {"": {"model": f"voidcraft:block/{name}"}},
        }, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
