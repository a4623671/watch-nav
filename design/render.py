# usage: render.py shots.json outdir   -> one sheet per watch shape
import json, sys
from PIL import Image, ImageDraw, ImageFont
shots = json.load(open(sys.argv[1])); out = sys.argv[2]
FONT = "/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc"
S = 2
rgb = lambda c: ((c >> 16) & 255, (c >> 8) & 255, c & 255)
def font(n): return ImageFont.truetype(FONT, int(n))
def draw(shot):
    im = Image.new("RGB", (shot["W"]*S, shot["H"]*S)); d = ImageDraw.Draw(im)
    for name, p in shot["ops"]:
        col = rgb(p["color"])
        if name == "drawLine": d.line([p["x1"]*S, p["y1"]*S, p["x2"]*S, p["y2"]*S], fill=col, width=p["line_width"]*S)
        elif name == "drawPoly": d.polygon([(q["x"]*S, q["y"]*S) for q in p["data_array"]], fill=col)
        else:
            x, y, r = p["center_x"]*S, p["center_y"]*S, p["radius"]*S
            d.ellipse([x-r, y-r, x+r, y+r], fill=col)
    for id, t in shot["texts"].items():
        if not t["text"]: continue
        f = font(t["size"]*S); w = d.textlength(t["text"], font=f)
        if w > t["w"]*S: print("TOO WIDE", shot["shape"], shot["name"], id, t["text"], round(w/S), ">", t["w"])
        x = t["x"]*S if t["align"] == "left" else (t["x"]+t["w"]/2)*S - w/2
        d.text((x, (t["y"]+t["h"]/2)*S), t["text"], font=f, fill=rgb(t["color"]), anchor="lm", stroke_width=1 if t["size"] > 40 else 0, stroke_fill=rgb(t["color"]))
    mask = Image.new("L", im.size); m = ImageDraw.Draw(mask)
    if shot["shape"] == "round": m.ellipse([0, 0, im.width-1, im.height-1], fill=255)
    else: m.rounded_rectangle([0, 0, im.width-1, im.height-1], 90*S, fill=255)
    return im, mask
for shape in ("round", "square"):
    mine = [s for s in shots if s["shape"] == shape]
    cols = 2; W, H = mine[0]["W"], mine[0]["H"]; pad = 44
    rows = -(-len(mine)//cols)
    sheet = Image.new("RGB", (cols*(W+pad)+pad, rows*(H+pad+56)+pad), (233, 236, 240))
    for i, s in enumerate(mine):
        im, mask = draw(s)
        im = im.resize((W, H), Image.LANCZOS); mask = mask.resize((W, H), Image.LANCZOS)
        x = pad+(i % cols)*(W+pad); y = pad+(i//cols)*(H+pad+56)
        d = ImageDraw.Draw(sheet)
        if shape == "round": d.ellipse([x-10, y-10, x+W+10, y+H+10], fill=(40, 44, 50))
        else: d.rounded_rectangle([x-10, y-10, x+W+10, y+H+10], 98, fill=(40, 44, 50))
        sheet.paste(im, (x, y), mask)
        d.text((x+W/2, y+H+36), s["name"].replace("-", " ", 1), font=font(30), fill=(30, 34, 40), anchor="mm")
    sheet.save(f"{out}/screens-{shape}.png"); print(shape, sheet.size)
