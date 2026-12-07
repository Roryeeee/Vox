"""Builds the Android and iOS app icons from design/app-icon-source.jpg (a light shape on a flat dark background).

    python3 design/make_icons.py

The light shape is cut out of the background (so edges stay crisp when enlarged), then placed on a flat colour.
"""
import json, os
from PIL import Image

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
SRC = os.path.join(ROOT, "design", "app-icon-source.jpg")

im = Image.open(SRC).convert("L")
bg_level = im.getpixel((4, 4))                       # flat background grey
vals = sorted(v for v in im.get_flattened_data() if v > bg_level + 40) if hasattr(im, 'get_flattened_data') else sorted(v for v in im.getdata() if v > bg_level + 40)
fg_level = vals[int(len(vals) * 0.5)]                # typical brightness inside the shape (ignores JPEG noise)
span = max(1, fg_level - bg_level)
alpha = im.point(lambda v: max(0, min(255, int((v - bg_level) / span * 255))))
bg_rgb = Image.open(SRC).convert("RGB").getpixel((4, 4))
fg_rgb = (237, 237, 237)

def shape(size, scale=1.0):
    """The cut-out shape on a transparent square of `size` px, shrunk by `scale` and centred."""
    inner = int(size * scale)
    a = alpha.resize((inner, inner), Image.LANCZOS)
    layer = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    solid = Image.new("RGBA", (inner, inner), fg_rgb + (255,))
    solid.putalpha(a)
    layer.paste(solid, ((size - inner) // 2, (size - inner) // 2), solid)
    return layer

# ---- iOS: one opaque 1024 px icon -------------------------------------------------------------
ios = os.path.join(ROOT, "ios", "App", "Assets.xcassets")
iconset = os.path.join(ios, "AppIcon.appiconset")
os.makedirs(iconset, exist_ok=True)
canvas = Image.new("RGBA", (1024, 1024), bg_rgb + (255,))
canvas.alpha_composite(shape(1024, 1.0))
canvas.convert("RGB").save(os.path.join(iconset, "icon-1024.png"))
json.dump({"info": {"author": "xcode", "version": 1}}, open(os.path.join(ios, "Contents.json"), "w"), indent=2)
json.dump({
    "images": [{"filename": "icon-1024.png", "idiom": "universal", "platform": "ios", "size": "1024x1024"}],
    "info": {"author": "xcode", "version": 1},
}, open(os.path.join(iconset, "Contents.json"), "w"), indent=2)

# ---- Android: adaptive icon (every phone we support is Android 8+) -----------------------------
res = os.path.join(ROOT, "android", "app", "src", "main", "res")
for d in ("drawable-nodpi", "mipmap-anydpi-v26", "values"):
    os.makedirs(os.path.join(res, d), exist_ok=True)
# Adaptive icons are 108 dp with only the middle 72 dp always visible, so keep the shape inside ~62%.
shape(432, 0.68).save(os.path.join(res, "drawable-nodpi", "ic_launcher_foreground.png"))
hexbg = "#%02X%02X%02X" % bg_rgb
open(os.path.join(res, "values", "ic_launcher_background.xml"), "w").write(
    f'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n    <color name="ic_launcher_background">{hexbg}</color>\n</resources>\n')
adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '    <background android:drawable="@color/ic_launcher_background" />\n'
            '    <foreground android:drawable="@drawable/ic_launcher_foreground" />\n'
            '</adaptive-icon>\n')
for name in ("ic_launcher.xml", "ic_launcher_round.xml"):
    open(os.path.join(res, "mipmap-anydpi-v26", name), "w").write(adaptive)

# preview sheet for a quick look
prev = Image.new("RGB", (1024 + 20 + 432, 1024), (20, 20, 20))
prev.paste(Image.open(os.path.join(iconset, "icon-1024.png")), (0, 0))
fg = Image.new("RGBA", (432, 432), bg_rgb + (255,)); fg.alpha_composite(shape(432, 0.68)); prev.paste(fg.convert("RGB"), (1044, 0))
prev.save(os.path.join(ROOT, "design", "icon-preview.png"))
print("background", hexbg, "| wrote iOS AppIcon and Android adaptive icon")
