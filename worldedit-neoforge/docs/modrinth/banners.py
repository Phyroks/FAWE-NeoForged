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


def grid(fade, w, h):
    lines = []
    for x in range(0, w + 1, 72):
        lines.append(f'<line x1="{x}" y1="0" x2="{x}" y2="{h}"/>')
    for y in range(0, h + 1, 72):
        lines.append(f'<line x1="0" y1="{y}" x2="{w}" y2="{y}"/>')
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


def svg(body, fade, w=W, h=H, radius=28):
    return f"""<svg xmlns="http://www.w3.org/2000/svg" width="{w}" height="{h}" viewBox="0 0 {w} {h}">
<defs>
  <clipPath id="round"><rect width="{w}" height="{h}" rx="{radius}"/></clipPath>
  <linearGradient id="fadeGradient" x1="0" y1="0" x2="1" y2="0">
    <stop offset="0.3" stop-color="#fff" stop-opacity="0"/>
    <stop offset="0.8" stop-color="#fff" stop-opacity="1"/>
  </linearGradient>
  <mask id="fade"><rect width="{w}" height="{h}" fill="url(#fadeGradient)"/></mask>
  <radialGradient id="glow" cx="0.5" cy="0.5" r="0.6">
    <stop offset="0" stop-color="{ACCENT}" stop-opacity="0.10"/>
    <stop offset="1" stop-color="{ACCENT}" stop-opacity="0"/>
  </radialGradient>
</defs>
<g clip-path="url(#round)">
  <rect width="{w}" height="{h}" fill="{BG}"/>
  {grid(fade, w, h)}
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


FEATURED_W, FEATURED_H = 1920, 1080
FEATURED_CHIPS = ["NeoForge 1.21.1", "Server-side only", "Modded blocks", "LuckPerms", "GPL-3.0"]
# Messages as WorldEdit prints them (lang/strings.json) for a 128 x 256 x 128 selection (4,194,304 blocks)
FEATURED_CHAT = [
    "First position set to (0, -64, 0).",
    "Second position set to (127, 191, 127) (4194304).",
    "Operation completed (4194304).",
]
FEATURED_INPUT = "//undo"
# Pixel cubes inside the window, in cells
FEATURED_WINDOW_CUBES = [(128, 62, 12), (146, 76, 6), (120, 86, 6)]
MONO = "JetBrainsMono Nerd Font Mono"
# Measured on the test server: //set and //undo of the selection above
FEATURED_STATS = [("Blocks changed", "4,194,304"), ("//set", "≈ 2 s"), ("//undo", "≈ 1.5 s")]
WE_PURPLE = "#ff55ff"  # WorldEdit's info colour in chat (light purple)


def featured():
    """Featured gallery image (16:9), laid out like the minecore one: logo, tagline, chips and a window below."""
    w, h = FEATURED_W, FEATURED_H
    # logo and name
    size, title_w, gap = 128, 925, 32
    left = (w - size - gap - title_w) / 2
    head = (icon(left, 84, size)
            + f'<text x="{left + size + gap}" y="186" font-family="{FONT}" font-weight="800" font-size="104" '
              f'fill="{TITLE}">FAWE NeoForged</text>'
            + f'<text x="{w / 2}" y="282" text-anchor="middle" font-family="{FONT}" font-weight="500" font-size="40" '
              f'fill="{SUBTITLE}">Fast, asynchronous world editing for NeoForge servers.</text>'
            + f'<text x="{w / 2}" y="332" text-anchor="middle" font-family="{FONT}" font-weight="500" font-size="40" '
              f'fill="{SUBTITLE}">Millions of blocks in seconds, modded blocks included.</text>')
    # chips
    chip_widths = [len(text) * 15 + 56 for text in FEATURED_CHIPS]
    x = (w - sum(chip_widths) - 14 * (len(chip_widths) - 1)) / 2
    chips = ""
    for text, chip_w in zip(FEATURED_CHIPS, chip_widths):
        chips += (f'<rect x="{x}" y="380" width="{chip_w}" height="56" rx="28" fill="#1f1f1f" stroke="#3a3a3a" '
                  f'stroke-width="2"/>'
                  f'<text x="{x + chip_w / 2}" y="418" text-anchor="middle" font-family="{FONT}" font-weight="500" '
                  f'font-size="28" fill="#e5e5e5">{text}</text>')
        x += chip_w + 14
    # large outlined cube behind the window, bottom right
    cx, cy, s = 1790, 790, 190
    deco = (f'<g fill="none" stroke="{ACCENT}" stroke-opacity="0.55" stroke-width="3" stroke-linejoin="round">'
            f'<polygon points="{cx},{cy} {cx + s},{cy + s / 2} {cx},{cy + s} {cx - s},{cy + s / 2}"/>'
            f'<polyline points="{cx - s},{cy + s / 2} {cx - s},{cy + 1.5 * s} {cx},{cy + 2 * s} {cx + s},{cy + 1.5 * s}"/>'
            f'<line x1="{cx}" y1="{cy + s}" x2="{cx}" y2="{cy + 2 * s}"/></g>')
    # window: title bar, chat with WorldEdit's messages, the edited blocks on the right
    wx, wy, ww = 310, 490, 1300
    window = (f'<rect x="{wx}" y="{wy}" width="{ww}" height="{h - wy + 40}" rx="18" fill="#141414" stroke="#2e2e2e" '
              f'stroke-width="2"/>'
              f'<line x1="{wx}" y1="{wy + 52}" x2="{wx + ww}" y2="{wy + 52}" stroke="#2e2e2e" stroke-width="2"/>'
              + "".join(f'<circle cx="{wx + 26 + i * 22}" cy="{wy + 26}" r="7" fill="#3f3f46"/>' for i in range(3))
              + f'<rect x="{wx + 106}" y="{wy + 10}" width="460" height="32" rx="8" fill="#1f1f1f"/>'
              f'<text x="{wx + 122}" y="{wy + 33}" font-family="{FONT}" font-weight="500" font-size="20" '
              f'fill="#a1a1aa">Minecraft 1.21.1 · NeoForge server</text>'
              f'<rect x="{wx + 30}" y="{wy + 80}" width="760" height="{len(FEATURED_CHAT) * 46 + 24}" fill="#000" '
              f'fill-opacity="0.45"/>'
              + "".join(f'<text x="{wx + 46}" y="{wy + 120 + i * 46}" font-family="{MONO}" font-size="24" '
                        f'fill="{WE_PURPLE}">{line}</text>' for i, line in enumerate(FEATURED_CHAT))
              + f'<rect x="{wx + 30}" y="{wy + 80 + len(FEATURED_CHAT) * 46 + 40}" width="760" height="48" fill="#000" '
              f'fill-opacity="0.6"/>'
              f'<text x="{wx + 46}" y="{wy + 80 + len(FEATURED_CHAT) * 46 + 72}" font-family="{MONO}" font-size="24" '
              f'fill="#ffffff">{FEATURED_INPUT}<tspan fill="#a1a1aa">_</tspan></text>'
              + "".join(f'<rect x="{wx + 30 + i * 260}" y="{wy + 340}" width="240" height="130" rx="14" fill="#1b1b1b" '
                        f'stroke="#2e2e2e" stroke-width="2"/>'
                        f'<text x="{wx + 52 + i * 260}" y="{wy + 380}" font-family="{FONT}" font-weight="500" '
                        f'font-size="22" fill="#a1a1aa">{label}</text>'
                        f'<text x="{wx + 52 + i * 260}" y="{wy + 436}" font-family="{FONT}" font-weight="800" '
                        f'font-size="36" fill="{ACCENT if i else TITLE}">{value}</text>'
                        for i, (label, value) in enumerate(FEATURED_STATS))
              + cubes(FEATURED_WINDOW_CUBES))
    body = f'<rect width="{w}" height="{h}" fill="url(#glow)"/>' + deco + head + chips + window
    return svg(body, fade=False, w=w, h=h, radius=0)


def render(name, content, w=W, h=H):
    path = os.path.join(OUT, name)
    with open(path + ".svg", "w") as f:
        f.write(content)
    subprocess.run(["rsvg-convert", "-w", str(w), "-h", str(h), path + ".svg", "-o", path + ".png"], check=True)
    os.remove(path + ".svg")


def main():
    os.makedirs(OUT, exist_ok=True)
    render("featured", featured(), FEATURED_W, FEATURED_H)
    render("banner-fawe-neoforged", header())
    for i, (name, title, subtitle) in enumerate(SECTIONS):
        render(f"banner-{name}", section(i, title.replace("&", "&amp;"), subtitle))


if __name__ == "__main__":
    main()
