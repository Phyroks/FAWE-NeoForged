"""Renders the section banners of the Modrinth description (1800x360 PNG, in the style of the minecore wiki banners).

Run from this directory: python3 banners.py  (needs rsvg-convert and the font Avenir Next)
"""

import os
import subprocess
import sys

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "src", "release"))
import pixel_icon  # noqa: E402

W, H = 1800, 360
BG = "#171717"
ACCENT = "#e0661f"
TITLE = "#f5f5f5"
SUBTITLE = "#a1a1aa"
FONT = "Avenir Next"
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "banner")

SECTIONS = [
    ("features", "Features", "FastAsyncWorldEdit, now on NeoForge"),
    ("performance", "Performance", "Millions of blocks in seconds, without freezing the server"),
    ("modded-blocks", "Modded blocks", "Machines, cables, block entities and custom block states"),
    ("compatibility", "Compatibility", "Vanilla behaviour where your blocks need it"),
    ("permissions", "Permissions", "Operators by default, LuckPerms when installed"),
    ("installation", "Installation", "Server-side only: one jar in the mods folder"),
    ("credits", "Credits & license", "Built on FastAsyncWorldEdit and WorldEdit, GPL-3.0"),
    ("support", "Support", "Questions, bugs and ideas"),
]

# Isometric cube outlines on the right of the section banners: (x, y of the top corner, edge length)
CUBES = [
    [(1560, 60, 90), (1690, 130, 70), (1450, 190, 60)],
    [(1640, 40, 110), (1500, 170, 70), (1700, 230, 50)],
    [(1520, 70, 80), (1660, 150, 100), (1420, 230, 50)],
    [(1600, 30, 70), (1480, 120, 90), (1690, 200, 80)],
]


def grid(fade):
    lines = []
    for x in range(0, W + 1, 72):
        lines.append(f'<line x1="{x}" y1="0" x2="{x}" y2="{H}"/>')
    for y in range(0, H + 1, 72):
        lines.append(f'<line x1="0" y1="{y}" x2="{W}" y2="{y}"/>')
    mask = ' mask="url(#fade)"' if fade else ""
    return (f'<g stroke="{ACCENT}" stroke-opacity="0.32" stroke-width="2"{mask}>' + "".join(lines) + "</g>")


def cube(x, y, s):
    """Outline of an isometric cube with 2:1 edges, top corner at (x, y)."""
    h = s / 2
    top = f"{x},{y} {x + s},{y + h} {x},{y + 2 * h} {x - s},{y + h}"
    body = (f"{x - s},{y + h} {x - s},{y + h + s} {x},{y + 2 * h + s} "
            f"{x + s},{y + h + s} {x + s},{y + h}")
    outline = f"{x},{y} {x + s},{y + h} {x + s},{y + h + s} {x},{y + 2 * h + s} {x - s},{y + h + s} {x - s},{y + h}"
    return (f'<polygon points="{outline}" fill="{BG}" stroke="none"/>'
            f'<polygon points="{top}" fill="{ACCENT}" fill-opacity="0.16" stroke="none"/>'
            f'<polyline points="{body}" fill="none"/>'
            f'<line x1="{x}" y1="{y + 2 * h}" x2="{x}" y2="{y + 2 * h + s}"/>'
            f'<polygon points="{top}" fill="none"/>')


def icon(x, y, size):
    scale = size / pixel_icon.N
    rects = []
    for py in range(pixel_icon.N):
        for px in range(pixel_icon.N):
            colour = pixel_icon.pixel(px, py)
            if colour:
                rects.append(f'<rect x="{x + px * scale:.2f}" y="{y + py * scale:.2f}" '
                             f'width="{scale + 0.3:.2f}" height="{scale + 0.3:.2f}" fill="{colour}"/>')
    return f'<g shape-rendering="crispEdges">{"".join(rects)}</g>'


def svg(body, fade):
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{W}" height="{H}" viewBox="0 0 {W} {H}">
<defs>
  <clipPath id="round"><rect width="{W}" height="{H}" rx="28"/></clipPath>
  <linearGradient id="fadeGradient" x1="0" y1="0" x2="1" y2="0">
    <stop offset="0.3" stop-color="#fff" stop-opacity="0"/>
    <stop offset="0.8" stop-color="#fff" stop-opacity="1"/>
  </linearGradient>
  <mask id="fade"><rect width="{W}" height="{H}" fill="url(#fadeGradient)"/></mask>
  <radialGradient id="glow" cx="0.5" cy="0.5" r="0.6">
    <stop offset="0" stop-color="{ACCENT}" stop-opacity="0.10"/>
    <stop offset="1" stop-color="{ACCENT}" stop-opacity="0"/>
  </radialGradient>
</defs>
<g clip-path="url(#round)">
  <rect width="{W}" height="{H}" fill="{BG}"/>
  {grid(fade)}
  {body}
</g>
</svg>
"""


def header():
    size = 168
    title_w = 1135  # measured width of the title at 128px
    gap = 40
    left = (W - size - gap - title_w) / 2
    body = (f'<rect width="{W}" height="{H}" fill="url(#glow)"/>'
            + icon(left, 52, size)
            + f'<text x="{left + size + gap}" y="186" font-family="{FONT}" font-weight="800" font-size="128" '
              f'fill="{TITLE}">FAWE NeoForged</text>'
            + f'<text x="{W / 2}" y="292" text-anchor="middle" font-family="{FONT}" font-weight="500" font-size="44" '
              f'fill="{SUBTITLE}">Fast, asynchronous world editing for NeoForge 1.21.1 servers</text>')
    return svg(body, fade=False)


def section(index, title, subtitle):
    # back to front, so nearer cubes cover the ones behind them
    cubes = "".join(cube(*c) for c in sorted(CUBES[index % len(CUBES)], key=lambda c: c[1] + 1.5 * c[2]))
    body = (f'<g stroke="{ACCENT}" stroke-width="3" stroke-linejoin="round" stroke-opacity="0.85">{cubes}</g>'
            f'<rect x="88" y="80" width="68" height="10" rx="5" fill="{ACCENT}"/>'
            f'<text x="84" y="196" font-family="{FONT}" font-weight="800" font-size="104" fill="{TITLE}">{title}</text>'
            f'<text x="88" y="272" font-family="{FONT}" font-weight="500" font-size="40" fill="{SUBTITLE}">'
            f'{subtitle}</text>')
    return svg(body, fade=True)


def render(name, content):
    path = os.path.join(OUT, f"banner-{name}")
    with open(path + ".svg", "w") as f:
        f.write(content)
    subprocess.run(["rsvg-convert", "-w", str(W), "-h", str(H), path + ".svg", "-o", path + ".png"], check=True)
    os.remove(path + ".svg")


def main():
    os.makedirs(OUT, exist_ok=True)
    render("fawe-neoforged", header())
    for i, (name, title, subtitle) in enumerate(SECTIONS):
        render(name, section(i, title.replace("&", "&amp;"), subtitle))


if __name__ == "__main__":
    main()
