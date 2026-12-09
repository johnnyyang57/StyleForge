from pathlib import Path
import math
import yaml
from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
CFG = yaml.safe_load((ROOT / 'src/main/resources/model/christmas/model.yml').read_text(encoding='utf-8'))
COLORS = {
    'WHITE_WOOL': '#e8e2d6', 'SNOW_BLOCK': '#f7f5ef', 'RED_WOOL': '#a51e27',
    'RED_CONCRETE': '#8e171d', 'BROWN_WOOL': '#765039', 'BROWN_CONCRETE': '#5e3e2d',
    'GREEN_WOOL': '#28633e', 'GREEN_CONCRETE': '#1e7747', 'YELLOW_WOOL': '#d3a52e',
    'YELLOW_CONCRETE': '#d6ac35', 'BLACK_CONCRETE': '#28272a', 'BLACK_WOOL': '#1b1a1e',
    'GOLD_BLOCK': '#d3a42b', 'GOLD_NUGGET': '#e2b63b', 'COAL': '#202124',
    'CARROT': '#e87826', 'SNOWBALL': '#f5f3ed', 'BELL': '#d9a526', 'BROWN_WOOL': '#765039',
    'BLUE_WOOL': '#277ca5', 'CYAN_WOOL': '#2885ae', 'SKIN': '#c98e75',
    'HAIR': '#171922', 'LIGHT_BLUE_WOOL': '#5db4d0'
}


def shade(h, f):
    vals = [int(h[i:i + 2], 16) for i in (1, 3, 5)]
    vals = [max(0, min(255, int(v * f))) for v in vals]
    return '#%02x%02x%02x' % tuple(vals)


def font(size, bold=False):
    p = '/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf' if bold else '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf'
    try:
        return ImageFont.truetype(p, size)
    except Exception:
        return ImageFont.load_default()


def rot(v, rx, ry, rz):
    x, y, z = v
    ax, ay, az = map(math.radians, (rx, ry, rz))
    cy, sy = math.cos(ax), math.sin(ax)
    y, z = y * cy - z * sy, y * sy + z * cy
    cx, sx = math.cos(ay), math.sin(ay)
    x, z = x * cx + z * sx, -x * sx + z * cx
    cz, sz = math.cos(az), math.sin(az)
    x, y = x * cz - y * sz, x * sz + y * cz
    return (x, y, z)


def transform_node(node, adj):
    ps = adj.get('position', {})
    rs = adj.get('rotation', {})
    ss = adj.get('scale', {})
    pscale = (ss.get('x', 1), ss.get('y', 1), ss.get('z', 1))
    prot = (rs.get('x', 0), rs.get('y', 0), rs.get('z', 0))
    center = [node.get(k, 0) * pscale[i] for i, k in enumerate(('x', 'y', 'z'))]
    center = rot(center, *prot)
    center = (center[0] + ps.get('x', 0), center[1] + ps.get('y', 0), center[2] + ps.get('z', 0))
    sizes = tuple(node.get(k, 1) * pscale[i] for i, k in enumerate(('sx', 'sy', 'sz')))
    nrot = (node.get('rx', 0), node.get('ry', 0), node.get('rz', 0))
    # Compose part rotation into each node's local rotation for the preview.
    return center, sizes, nrot, node.get('material', 'WHITE_WOOL'), node.get('kind', 'BLOCK')


def cuboid_faces(center, sizes, node_rot=(0, 0, 0)):
    cx, cy, cz = center
    sx, sy, sz = sizes
    verts = []
    for ix in (-1, 1):
        for iy in (-1, 1):
            for iz in (-1, 1):
                local = (ix * sx / 2, iy * sy / 2, iz * sz / 2)
                rx, ry, rz = rot(local, *node_rot)
                verts.append((cx + rx, cy + ry, cz + rz))
    # indices for x-/x+/y-/y+/z-/z+ faces
    faces = [
        ([0, 2, 6, 4], 0.72), ([1, 5, 7, 3], 0.82),
        ([0, 1, 3, 2], 0.78), ([4, 6, 7, 5], 1.12),
        ([0, 4, 5, 1], 0.92), ([2, 3, 7, 6], 0.62)
    ]
    return [(tuple(verts[i] for i in ids), fac) for ids, fac in faces]


def add_box(records, center, size, material, kind='BLOCK', rz=0, label=''):
    faces = cuboid_faces(center, size, (0, 0, rz))
    for pts, fac in faces:
        # Camera depth; larger means closer to camera.
        depth = sum(p[2] + 0.34 * p[0] + 0.10 * p[1] for p in pts) / len(pts)
        records.append((depth, pts, material, fac, label, kind))


def project(p, view, ox, oy, scale):
    x, y, z = p
    if view == 'front':
        px = x + z * 0.36
        py = -y + x * 0.10 - z * 0.15
    else:
        px = -x + z * 0.36
        py = -y - x * 0.10 + z * 0.15
    return (ox + px * scale, oy + py * scale)


def add_avatar(records):
    # Cyan hoodie, original black pants and blue boots are intentionally unchanged.
    add_box(records, (0, -0.70, 0), (0.62, 0.72, 0.34), 'BLUE_WOOL')
    add_box(records, (-0.405, -0.70, 0), (0.19, 0.68, 0.30), 'BLUE_WOOL')
    add_box(records, (0.405, -0.70, 0), (0.19, 0.68, 0.30), 'BLUE_WOOL')
    add_box(records, (0, -1.38, 0), (0.46, 0.64, 0.29), 'BLACK_CONCRETE')
    add_box(records, (0, -1.80, 0.015), (0.48, 0.22, 0.34), 'BLUE_WOOL')
    # Head and hair.
    add_box(records, (0, -0.18, 0), (0.50, 0.50, 0.50), 'SKIN')
    add_box(records, (0, -0.045, -0.015), (0.52, 0.20, 0.51), 'HAIR')
    add_box(records, (0, -0.15, 0.265), (0.50, 0.16, 0.035), 'HAIR')
    add_box(records, (-0.18, -0.23, 0.275), (0.14, 0.20, 0.035), 'HAIR')
    add_box(records, (0.12, -0.23, 0.275), (0.15, 0.18, 0.035), 'HAIR')
    # Pixel eyes remain visible between fringe strands.
    add_box(records, (-0.13, -0.25, 0.284), (0.075, 0.06, 0.018), 'LIGHT_BLUE_WOOL')
    add_box(records, (0.12, -0.25, 0.284), (0.075, 0.06, 0.018), 'LIGHT_BLUE_WOOL')


def render_view(view, offset, canvas, draw):
    panel_w, panel_h = 610, 720
    draw.rounded_rectangle((offset, 120, offset + panel_w, 840), 24, fill='#f8f7f2', outline='#d9d4c9', width=3)
    draw.text((offset + panel_w / 2, 144), 'FRONT VIEW' if view == 'front' else 'BACK VIEW', font=font(22, True), fill='#343434', anchor='ma')
    records = []
    add_avatar(records)
    order = ['back', 'shoulder', 'hat']
    for part in order:
        model = CFG['models'][part]
        adj = model.get('adjustment', {})
        anchor = model.get('anchor', {}).get('position', {}) if part == 'shoulder' else {}
        for node in model.get('nodes', []):
            center, sizes, node_rot, material, kind = transform_node(node, adj)
            center = (center[0] + anchor.get('x', 0), center[1] + anchor.get('y', 0), center[2] + anchor.get('z', 0))
            faces = cuboid_faces(center, sizes, node_rot)
            for pts, fac in faces:
                depth = sum((p[2] + 0.34 * p[0] if view == 'front' else -p[2] - 0.34 * p[0]) + 0.10 * p[1] for p in pts) / len(pts)
                records.append((depth, pts, material, fac, part, kind))
    scale = 300
    origin_x = offset + panel_w / 2
    origin_y = 235
    for depth, pts, material, factor, label, kind in sorted(records, key=lambda r: r[0]):
        color = COLORS.get(material, '#777777')
        if kind == 'ITEM':
            color = shade(color, 1.03)
        poly = [project(p, view, origin_x, origin_y, scale) for p in pts]
        draw.polygon(poly, fill=shade(color, factor), outline=shade(color, 0.52))
        draw.line(poly + [poly[0]], fill=shade(color, 0.48), width=1)
    # small explanatory legend within each panel
    note = 'Three independent 3D accessories' if view == 'front' else 'Candy cane mounted on the back'
    draw.text((offset + panel_w / 2, 865), note, font=font(17, True), fill='#525252', anchor='ma')


def main():
    w, h = 1280, 920
    image = Image.new('RGB', (w, h), '#e8edf1')
    draw = ImageDraw.Draw(image)
    draw.rectangle((0, 0, w, h), fill='#e8edf1')
    draw.text((w / 2, 30), 'StyleForge 1.0.0 — 造型工坊套裝預覽', font=font(29, True), fill='#20252a', anchor='ma')
    draw.text((w / 2, 75), 'Only three accessories · No clothing modification · Vanilla 3D block & item models', font=font(16), fill='#515b63', anchor='ma')
    render_view('front', 25, image, draw)
    render_view('back', 645, image, draw)
    image.save(ROOT / 'previews/StyleForge_1.0.0_ChristmasPreview.png')
    print(ROOT / 'previews/StyleForge_1.0.0_ChristmasPreview.png')

if __name__ == '__main__':
    main()
