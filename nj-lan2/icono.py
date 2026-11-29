import pathlib
from PIL import Image
res = pathlib.Path("androidApp/src/main/res")
im = Image.open("nj-lan2/icono.png").convert("RGBA")
fg = Image.new("RGBA", (432, 432), (0, 0, 0, 0))
t = im.copy(); t.thumbnail((264, 264), Image.LANCZOS)
fg.paste(t, ((432 - t.width) // 2, (432 - t.height) // 2), t)
(res / "drawable-nodpi").mkdir(exist_ok=True)
fg.save(res / "drawable-nodpi/nj_icon_fg.png")
for dpi, size in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
    small = im.resize((size, size), Image.LANCZOS)
    for name in ("ic_launcher.png", "ic_launcher_round.png"):
        small.save(res / f"mipmap-{dpi}" / name)
print("icono listo")
