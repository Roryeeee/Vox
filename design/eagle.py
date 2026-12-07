import math, json

def f(v): return ("%.1f" % v).rstrip('0').rstrip('.')
def P(x, y): return f"{f(x)} {f(y)}"

def scallop(points, toward, bulge):
    """Closed trailing edge through `points`; each segment curves toward `toward` to make feather notches."""
    d = ""
    for (x0, y0), (x1, y1) in zip(points, points[1:]):
        mx, my = (x0 + x1) / 2, (y0 + y1) / 2
        dx, dy = toward[0] - mx, toward[1] - my
        n = math.hypot(dx, dy) or 1
        cx, cy = mx + dx / n * bulge, my + dy / n * bulge
        d += f" Q{P(cx, cy)} {P(x1, y1)}"
    return d

# ---- left half (mirrored for the right) ------------------------------------
S = (92, 80)  # shoulder

def blade(tx, ty, w, sx=S[0], sy=S[1], tip_hook=0.0):
    """Leaf-shaped feather from the shoulder to (tx,ty)."""
    dx, dy = tx - sx, ty - sy
    n = math.hypot(dx, dy)
    nx, ny = -dy / n, dx / n
    c1 = (sx + dx * .55 + nx * w, sy + dy * .55 + ny * w)
    c2 = (sx + dx * .55 - nx * w, sy + dy * .55 - ny * w)
    return f"M{P(sx, sy)} Q{P(*c1)} {P(tx, ty)} Q{P(*c2)} {P(sx, sy)} Z"

primaries = [(3, 34), (2, 50), (5, 66), (12, 82), (23, 96), (38, 107), (56, 114), (74, 116)]
secondaries = []
for (tx, ty) in primaries:
    # second row: shorter feathers on the same rays
    secondaries.append((S[0] + (tx - S[0]) * .62, S[1] + (ty - S[1]) * .62))

# drawn back-to-front: long primaries first, then the shorter row on top
wing = " ".join(blade(tx, ty, 8.5) for tx, ty in primaries)
wing2 = " ".join(blade(tx, ty, 6.5) for tx, ty in secondaries)
ribs = " ".join(f"M{P(S[0]-2, S[1])} L{P(tx, ty)}" for tx, ty in primaries[:-1])
wing_top = "M92 66 C74 52 40 42 10 38 C32 56 62 66 92 84 Z"  # leading edge cover
# head + neck + beak (faces outward / left)
neck = "M90 70 C82 64 77 55 75 46 L66 48 C67 60 75 74 86 84 Z"
head = "M76 42 C75 33 66 30 60 35 C56 38 55 43 57 47 C62 52 72 53 76 48 Z"
beak = "M58 38 C50 36 42 41 40 52 C46 47 53 46 59 47 Z"
crest = "M70 33 L68 24 L74 30 L76 21 L79 32 Z"

# lower talon / leg
leg = "M88 112 C84 122 76 128 66 130 L72 134 L80 132 L76 140 L84 138 C92 130 96 122 96 112 Z"

half = {
    "wing": wing, "wing2": wing2, "wingtop": wing_top, "ribs": ribs, "neck": neck, "head": head, "beak": beak,
    "crest": crest, "leg": leg,
}

# ---- center ----------------------------------------------------------------
body = "M100 56 L116 68 L113 104 L100 138 L87 104 L84 68 Z"
crown = "M89 62 L92 46 L96 54 L100 40 L104 54 L108 46 L111 62 Z"
skull = "M100 78 C92 78 88 84 89 90 C89 94 91 96 93 97 L93 102 L107 102 L107 97 C109 96 111 94 111 90 C112 84 108 78 100 78 Z"
tail = []
for (tx, ty) in [(70, 178), (84, 188), (100, 194), (116, 188), (130, 178)]:
    # leaf-shaped feather from (100,130) to tip
    dx, dy = tx - 100, ty - 130
    n = math.hypot(dx, dy)
    nx, ny = -dy / n, dx / n
    w = 8
    c1 = (100 + dx * .45 + nx * w, 130 + dy * .45 + ny * w)
    c2 = (100 + dx * .45 - nx * w, 130 + dy * .45 - ny * w)
    tail.append(f"M100 130 Q{P(*c1)} {P(tx, ty)} Q{P(*c2)} 100 130 Z")
tail = " ".join(tail)

# ---- halo ring with teeth (cog) ---------------------------------------------
teeth = []
for i in range(36):
    a0 = math.radians(i * 10 - 2.6); a1 = math.radians(i * 10 + 2.6)
    r0, r1 = 92, 98
    pts = [(100 + r0 * math.cos(a0), 100 + r0 * math.sin(a0)),
           (100 + r1 * math.cos(a0 + .02), 100 + r1 * math.sin(a0 + .02)),
           (100 + r1 * math.cos(a1 - .02), 100 + r1 * math.sin(a1 - .02)),
           (100 + r0 * math.cos(a1), 100 + r0 * math.sin(a1))]
    teeth.append("M" + " L".join(P(*p) for p in pts) + " Z")
cog = " ".join(teeth)

center = {"body": body, "crown": crown, "skull": skull, "tail": tail, "cog": cog}

svg = f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 200 200" width="800" height="800">
<defs>
 <linearGradient id="brass" x1="0" y1="0" x2="0" y2="1">
  <stop offset="0" stop-color="#F6DE98"/><stop offset=".35" stop-color="#C79A48"/>
  <stop offset=".7" stop-color="#8A6429"/><stop offset="1" stop-color="#5A4018"/>
 </linearGradient>
 <g id="halfShapes">
  <path d="{half['wing']}"/><path d="{half['wing2']}"/><path d="{half['wingtop']}"/><path d="{half['neck']}"/><path d="{half['head']}"/>
  <path d="{half['beak']}"/><path d="{half['crest']}"/><path d="{half['leg']}"/>
 </g>
</defs>
<rect width="200" height="200" fill="#0A0907"/>
<circle cx="100" cy="100" r="88" fill="none" stroke="#6B4F22" stroke-width="1.2"/>
<path d="{center['cog']}" fill="url(#brass)"/>
<g fill="url(#brass)" stroke="#2a1d0a" stroke-width=".8">
 <use href="#halfShapes"/><use href="#halfShapes" transform="translate(200,0) scale(-1,1)"/>
 <path d="{center['tail']}"/><path d="{center['body']}"/><path d="{center['crown']}"/>
</g>
<g stroke="#2a1d0a" stroke-width=".9" fill="none" stroke-linecap="round">
 <path d="{half['ribs']}"/><path d="{half['ribs']}" transform="translate(200,0) scale(-1,1)"/>
</g>
<path d="{center['skull']}" fill="#0A0907"/>
<circle cx="95.5" cy="88" r="2.6" fill="#B5893E"/><circle cx="104.5" cy="88" r="2.6" fill="#B5893E"/>
<circle cx="63" cy="40" r="2" fill="#0A0907"/><circle cx="137" cy="40" r="2" fill="#0A0907"/>
</svg>'''
open("eagle.svg", "w").write(svg)
json.dump({"half": half, "center": center}, open("eagle.json", "w"))
print("ok")
