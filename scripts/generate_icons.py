import glob
import os
from PIL import Image, ImageDraw

RESAMPLE = getattr(Image, "Resampling", Image).LANCZOS
RES_DIR = "app/src/main/res"
BG_HEX = (21, 23, 27, 255)
GOLD_HEX = (216, 180, 106, 255)

def find_source():
    for name in ("icon_source.jpg", "icon_source.jpeg", "icon_source.png", "icon_source.webp"):
        if os.path.isfile(name):
            return name
    matches = sorted(glob.glob("icon_source.*"))
    return matches[0] if matches else None

def make_fallback(size=1024):
    im = Image.new("RGBA", (size, size), BG_HEX)
    d = ImageDraw.Draw(im)
    m = int(size * 0.24)
    w = int(size * 0.11)
    d.line([(m, size - m), (m, m)], fill=GOLD_HEX, width=w)
    d.line([(m, m), (size - m, size - m)], fill=GOLD_HEX, width=w)
    d.line([(size - m, size - m), (size - m, m)], fill=GOLD_HEX, width=w)
    return im

def crop_card(im):
    im = im.convert("RGBA")
    w, h = im.size
    side = min(w, h)
    im = im.crop(((w - side) // 2, (h - side) // 2, (w + side) // 2, (h + side) // 2))
    pad = int(side * 0.155)
    if side - 2 * pad > 64:
        im = im.crop((pad, pad, side - pad, side - pad))
    return im

def make_round(im, size):
    sq = im.resize((size, size), RESAMPLE)
    scale = 4
    mask = Image.new("L", (size * scale, size * scale), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, size * scale - 1, size * scale - 1), fill=255)
    mask = mask.resize((size, size), RESAMPLE)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(sq, (0, 0), mask)
    return out

def main():
    src = find_source()
    if src:
        print(f"Using logo source: {src}")
        card = crop_card(Image.open(src))
    else:
        print("WARN: icon_source.* tidak ditemukan, memakai ikon fallback N emas")
        card = make_fallback(1024)

    sizes = {
        "mipmap-mdpi": 48,
        "mipmap-hdpi": 72,
        "mipmap-xhdpi": 96,
        "mipmap-xxhdpi": 144,
        "mipmap-xxxhdpi": 192,
    }
    for folder, sz in sizes.items():
        out_dir = os.path.join(RES_DIR, folder)
        os.makedirs(out_dir, exist_ok=True)
        card.resize((sz, sz), RESAMPLE).save(os.path.join(out_dir, "ic_launcher.png"), "PNG")
        make_round(card, sz).save(os.path.join(out_dir, "ic_launcher_round.png"), "PNG")

    fg_canvas = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
    fg_size = 264
    fg_art = card.resize((fg_size, fg_size), RESAMPLE)
    offset = (432 - fg_size) // 2
    fg_canvas.paste(fg_art, (offset, offset), fg_art)
    fg_dir = os.path.join(RES_DIR, "mipmap-xxxhdpi")
    os.makedirs(fg_dir, exist_ok=True)
    fg_canvas.save(os.path.join(fg_dir, "ic_launcher_foreground.png"), "PNG")

    anydpi_dir = os.path.join(RES_DIR, "mipmap-anydpi-v26")
    os.makedirs(anydpi_dir, exist_ok=True)
    xml = (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
        '    <background android:drawable="@color/ic_launcher_background" />\n'
        '    <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n'
        '</adaptive-icon>\n'
    )
    for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
        with open(os.path.join(anydpi_dir, name), "w", encoding="utf-8") as f:
            f.write(xml)
    print("ICONS_GENERATED_OK")

if __name__ == "__main__":
    main()
