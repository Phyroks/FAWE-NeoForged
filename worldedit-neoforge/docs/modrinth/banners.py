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

# Pixel-art cubes on the right of the section banners, on a grid of CELL px like the icon's pixels:
# (x of the top corner, y of the top corner, half width) in cells; the half width is 6, 8 or 12.
CELL = 10
CUBES = [
    [(156, 5, 12), (170, 17, 8), (142, 20, 6)],
    [(162, 3, 8), (150, 9, 12), (170, 22, 6)],
    [(146, 4, 8), (164, 8, 12), (150, 22, 6)],
    [(160, 2, 6), (148, 10, 8), (164, 8, 12)],
]


def grid(fade):
    lines = []
    for x in range(0, W + 1, 72):
        lines.append(f'<line x1="{x}" y1="0" x2="{x}" y2="{H}"/>')
    for y in range(0, H + 1, 72):
        lines.append(f'<line x1="0" y1="{y}" x2="{W}" y2="{y}"/>')
    mask = ' mask="url(#fade)"' if fade else ""
    return (f'<g stroke="{ACCENT}" stroke-opacity="0.32" stroke-width="2"{mask}>' + "".join(lines) + "</g>")


def cube_cells(cx, ty, s):
    """Cells of a pixel-art cube built like the icon's: exact 2:1 edges, a voxel grid on each face, dark outline."""
    n = 3 if s >= 12 else 2  # voxels per edge: 3x3 like the icon on large cubes, 2x2 on small ones
    top_face = [(cx, ty), (cx + s, ty + s / 2), (cx, ty + s), (cx - s, ty + s / 2)]
    left_face = [(cx - s, ty + s / 2), (cx, ty + s), (cx, ty + 2 * s), (cx - s, ty + 1.5 * s)]
    right_face = [(cx, ty + s), (cx + s, ty + s / 2), (cx + s, ty + 1.5 * s), (cx, ty + 2 * s)]
    step = 2 * s // n
    cells = {}
    for y in range(ty - 1, ty + 2 * s + 1):
        for x in range(cx - s - 1, cx + s + 1):
            px, py = x + 0.5, y + 0.5
            if pixel_icon.inside(top_face, px, py):
                u, v = 2 * (y - ty) + (x - cx), 2 * (y - ty) - (x - cx)
                on = any(0 < t < 2 * s and t % step in (0, step - 1) for t in (u, v))
                cells[x, y] = pixel_icon.TOP_GRID if on else pixel_icon.TOP
            elif pixel_icon.inside(left_face, px, py):
                down = y - (ty + s // 2) - (x - (cx - s)) // 2
                on = (x - (cx - s)) % (s // n) == 0 and x > cx - s or down % (s // n) == 0 and 0 < down < s
                cells[x, y] = pixel_icon.LEFT_GRID if on else pixel_icon.LEFT
            elif pixel_icon.inside(right_face, px, py):
                down = y - (ty + s) + (x - cx) // 2
                on = (x - cx) % (s // n) == 0 and x > cx or down % (s // n) == 0 and 0 < down < s
                cells[x, y] = pixel_icon.RIGHT_GRID if on else pixel_icon.RIGHT
    outline = {(x + dx, y + dy) for (x, y) in cells for dx, dy in ((1, 0), (-1, 0), (0, 1), (0, -1))} - cells.keys()
    return outline, cells


def cubes(layout):
    """Draws the cubes back to front: each cube's outline and faces cover the cubes behind it."""
    canvas = {}
    for cx, ty, s in sorted(layout, key=lambda c: c[1] + c[2]):
        outline, cells = cube_cells(cx, ty, s)
        canvas.update({cell: pixel_icon.OUTLINE for cell in outline})
        canvas.update(cells)
    return ('<g shape-rendering="crispEdges">'
            + "".join(f'<rect x="{x * CELL}" y="{y * CELL}" width="{CELL}" height="{CELL}" fill="{c}"/>'
                      for (x, y), c in canvas.items())
            + "</g>")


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
    body = (cubes(CUBES[index % len(CUBES)]) +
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
