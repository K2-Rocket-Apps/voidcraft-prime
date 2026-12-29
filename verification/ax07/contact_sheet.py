"""Build a review sheet from unretouched Minecraft framebuffer captures."""
from pathlib import Path
import sys

from PIL import Image, ImageDraw, ImageFont

folder = Path(sys.argv[1])
font = ImageFont.truetype("arialbd.ttf", 26)
caption = ImageFont.truetype("consola.ttf", 20)
modes = ["penetrator", "scatter", "heavy_beam", "super_torpedo"]
sheet = Image.new("RGB", (1616, 2064), "#101822")
draw = ImageDraw.Draw(sheet)
draw.text((30, 18), "VOIDCRAFT PRIME     /     AX–07", fill="#eef4fa", font=font)
draw.text((804, 25), "MINECRAFT 1.20.1    /    FIRST PERSON + F5", fill="#a9c7d4", font=caption)
for i, mode in enumerate(modes):
    y = 75 + 493 * i
    label = f"0{i+1}    " + mode.upper().replace("_", " ")
    draw.text((32, y), label, fill=("#54cbff", "#ffb45c", "#bb9bff", "#70ffca")[i], font=font)
    for j, angle in enumerate(["first", "front"]):
        with Image.open(folder / f"{mode}-{angle}.png") as image:
            image.thumbnail((768, 432), Image.Resampling.LANCZOS)
            sheet.paste(image, (32 + 784 * j, y + 41))
sheet.save(folder.parent / "AX07-in-game.jpg", quality=95, subsampling=0)
sheet.thumbnail((880, 1120))
sheet.save(folder.parent / "review.jpg", quality=92)
