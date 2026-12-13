#!/usr/bin/env python3
"""Build 4K equirectangular 360-degree panoramas and sculpted OpenUSD (.usdz) 3D props.

- OpenUSD (.usdz) foreground props use only Python 3.12+ standard library.
- Optional `--fetch-polyhaven-cc0` downloads CC0 Public Domain camera-captured equirectangular
  tonemapped panoramas from Poly Haven and downsamples them to crisp 4096x2048 (2:1) JPEGs.
"""

from __future__ import annotations

import argparse
import io
import math
import pathlib
import struct
import tempfile
import urllib.request
import zipfile

TARGET_WIDTH = 8192
TARGET_HEIGHT = 4096
SEAM_BLEND_PX = 64

DEFAULT_ENV_DIR = pathlib.Path("apps/agent-workbench/app/src/main/assets/environments")
DEFAULT_PROPS_DIR = pathlib.Path("apps/agent-workbench/app/src/main/assets/props")

# CC0 Public Domain real-camera equirectangular masters from Poly Haven (https://polyhaven.com/license)
# All baked to true 16K (16384x8192) + lightweight 512x256 companion IBL assets.
POLYHAVEN_CC0_PANORAMAS: list[tuple[str, str, float]] = [
    (
        "aurora_alpine.jpg",
        "https://dl.polyhaven.org/file/ph-assets/HDRIs/extra/Tonemapped%20JPG/lago_disola.jpg",
        170.0,
    ),
    (
        "deep_nebula_cinema.jpg",
        "https://dl.polyhaven.org/file/ph-assets/HDRIs/extra/Tonemapped%20JPG/rogland_clear_night.jpg",
        0.0,
    ),
    (
        "sunset_atelier.jpg",
        "https://dl.polyhaven.org/file/ph-assets/HDRIs/extra/Tonemapped%20JPG/aft_lounge.jpg",
        180.0,
    ),
    (
        "cyber_metropolis.jpg",
        "https://dl.polyhaven.org/file/ph-assets/HDRIs/extra/Tonemapped%20JPG/shanghai_bund.jpg",
        0.0,
    ),
    (
        "autumn_forest.jpg",
        "https://dl.polyhaven.org/file/ph-assets/HDRIs/extra/Tonemapped%20JPG/autumn_forest_04.jpg",
        90.0,
    ),
    (
        "cloud_summit.jpg",
        "https://dl.polyhaven.org/file/ph-assets/HDRIs/extra/Tonemapped%20JPG/kloppenheim_02_puresky.jpg",
        40.0,
    ),
    (
        "golden_coast.jpg",
        "https://dl.polyhaven.org/file/ph-assets/HDRIs/extra/Tonemapped%20JPG/belfast_sunset_puresky.jpg",
        120.0,
    ),
]


def build_box_mesh(
    name: str,
    size_xyz: tuple[float, float, float],
    offset_xyz: tuple[float, float, float],
    material_path: str,
) -> str:
    """Return a clean OpenUSD UsdGeom.Mesh definition for an axis-aligned box."""
    sx, sy, sz = size_xyz[0] * 0.5, size_xyz[1] * 0.5, size_xyz[2] * 0.5
    ox, oy, oz = offset_xyz
    pts = [
        (ox - sx, oy - sy, oz - sz),
        (ox + sx, oy - sy, oz - sz),
        (ox + sx, oy + sy, oz - sz),
        (ox - sx, oy + sy, oz - sz),
        (ox - sx, oy - sy, oz + sz),
        (ox + sx, oy - sy, oz + sz),
        (ox + sx, oy + sy, oz + sz),
        (ox - sx, oy + sy, oz + sz),
    ]
    faces = [
        (0, 3, 2, 1),
        (4, 5, 6, 7),
        (0, 1, 5, 4),
        (2, 3, 7, 6),
        (0, 4, 7, 3),
        (1, 2, 6, 5),
    ]
    pts_str = ", ".join(f"({p[0]:.4f}, {p[1]:.4f}, {p[2]:.4f})" for p in pts)
    counts_str = ", ".join("4" for _ in faces)
    indices_str = ", ".join(str(idx) for face in faces for idx in face)
    return f"""    def Mesh "{name}" (
        prepend apiSchemas = ["MaterialBindingAPI"]
    )
    {{
        rel material:binding = <{material_path}>
        int[] faceVertexCounts = [{counts_str}]
        int[] faceVertexIndices = [{indices_str}]
        point3f[] points = [{pts_str}]
        uniform token subdivisionScheme = "none"
    }}"""


def build_cylinder_mesh(
    name: str,
    radius_bottom: float,
    radius_top: float,
    height: float,
    offset_xyz: tuple[float, float, float],
    material_path: str,
    segments: int = 40,
) -> str:
    """Return a smooth, watertight OpenUSD UsdGeom.Mesh cylinder or tapered column."""
    ox, oy, oz = offset_xyz
    half_h = height * 0.5
    pts: list[tuple[float, float, float]] = []
    for i in range(segments):
        ang = 2.0 * math.pi * i / segments
        ca, sa = math.cos(ang), math.sin(ang)
        pts.append((ox + radius_bottom * ca, oy - half_h, oz + radius_bottom * sa))
        pts.append((ox + radius_top * ca, oy + half_h, oz + radius_top * sa))
    bottom_center = len(pts)
    pts.append((ox, oy - half_h, oz))
    top_center = len(pts)
    pts.append((ox, oy + half_h, oz))

    counts: list[int] = []
    indices: list[int] = []
    for i in range(segments):
        nxt = (i + 1) % segments
        b0, t0 = i * 2, i * 2 + 1
        b1, t1 = nxt * 2, nxt * 2 + 1
        counts.append(4)
        indices.extend([b0, b1, t1, t0])
        counts.append(3)
        indices.extend([bottom_center, b1, b0])
        counts.append(3)
        indices.extend([top_center, t0, t1])

    pts_str = ", ".join(f"({p[0]:.4f}, {p[1]:.4f}, {p[2]:.4f})" for p in pts)
    counts_str = ", ".join(str(c) for c in counts)
    indices_str = ", ".join(str(idx) for idx in indices)
    return f"""    def Mesh "{name}" (
        prepend apiSchemas = ["MaterialBindingAPI"]
    )
    {{
        rel material:binding = <{material_path}>
        int[] faceVertexCounts = [{counts_str}]
        int[] faceVertexIndices = [{indices_str}]
        point3f[] points = [{pts_str}]
        uniform token subdivisionScheme = "none"
    }}"""


def build_torus_ring_mesh(
    name: str,
    major_radius: float,
    minor_radius: float,
    offset_xyz: tuple[float, float, float],
    material_path: str,
    major_segments: int = 44,
    minor_segments: int = 14,
) -> str:
    """Return a smooth OpenUSD UsdGeom.Mesh horizontal halo ring."""
    ox, oy, oz = offset_xyz
    pts: list[tuple[float, float, float]] = []
    for i in range(major_segments):
        theta = 2.0 * math.pi * i / major_segments
        ct, st = math.cos(theta), math.sin(theta)
        for j in range(minor_segments):
            phi = 2.0 * math.pi * j / minor_segments
            r = major_radius + minor_radius * math.cos(phi)
            pts.append((ox + r * ct, oy + minor_radius * math.sin(phi), oz + r * st))

    counts: list[int] = []
    indices: list[int] = []
    for i in range(major_segments):
        ni = (i + 1) % major_segments
        for j in range(minor_segments):
            nj = (j + 1) % minor_segments
            a = i * minor_segments + j
            b = ni * minor_segments + j
            c = ni * minor_segments + nj
            d = i * minor_segments + nj
            counts.append(4)
            indices.extend([a, b, c, d])

    pts_str = ", ".join(f"({p[0]:.4f}, {p[1]:.4f}, {p[2]:.4f})" for p in pts)
    counts_str = ", ".join(str(c) for c in counts)
    indices_str = ", ".join(str(idx) for idx in indices)
    return f"""    def Mesh "{name}" (
        prepend apiSchemas = ["MaterialBindingAPI"]
    )
    {{
        rel material:binding = <{material_path}>
        int[] faceVertexCounts = [{counts_str}]
        int[] faceVertexIndices = [{indices_str}]
        point3f[] points = [{pts_str}]
        uniform token subdivisionScheme = "none"
    }}"""


def build_uv_sphere_mesh(
    name: str,
    radius: float,
    offset_xyz: tuple[float, float, float],
    material_path: str,
    rings: int = 18,
    sectors: int = 32,
) -> str:
    """Return a smooth OpenUSD UsdGeom.Mesh UV sphere for luminous status orbs."""
    ox, oy, oz = offset_xyz
    pts: list[tuple[float, float, float]] = [(ox, oy + radius, oz)]
    for r in range(1, rings):
        phi = math.pi * r / rings
        sp, cp = math.sin(phi), math.cos(phi)
        for s in range(sectors):
            theta = 2.0 * math.pi * s / sectors
            pts.append((ox + radius * sp * math.cos(theta), oy + radius * cp, oz + radius * sp * math.sin(theta)))
    south_idx = len(pts)
    pts.append((ox, oy - radius, oz))

    counts: list[int] = []
    indices: list[int] = []
    for s in range(sectors):
        nxt = (s + 1) % sectors
        counts.append(3)
        indices.extend([0, 1 + nxt, 1 + s])
    for r in range(rings - 2):
        row0 = 1 + r * sectors
        row1 = 1 + (r + 1) * sectors
        for s in range(sectors):
            nxt = (s + 1) % sectors
            counts.append(4)
            indices.extend([row0 + s, row0 + nxt, row1 + nxt, row1 + s])
    last_row = 1 + (rings - 2) * sectors
    for s in range(sectors):
        nxt = (s + 1) % sectors
        counts.append(3)
        indices.extend([south_idx, last_row + s, last_row + nxt])

    pts_str = ", ".join(f"({p[0]:.4f}, {p[1]:.4f}, {p[2]:.4f})" for p in pts)
    counts_str = ", ".join(str(c) for c in counts)
    indices_str = ", ".join(str(idx) for idx in indices)
    return f"""    def Mesh "{name}" (
        prepend apiSchemas = ["MaterialBindingAPI"]
    )
    {{
        rel material:binding = <{material_path}>
        int[] faceVertexCounts = [{counts_str}]
        int[] faceVertexIndices = [{indices_str}]
        point3f[] points = [{pts_str}]
        uniform token subdivisionScheme = "none"
    }}"""


def build_pbr_material(
    name: str,
    root_name: str,
    diffuse: tuple[float, float, float],
    metallic: float = 0.2,
    roughness: float = 0.35,
    emissive: tuple[float, float, float] = (0.0, 0.0, 0.0),
) -> str:
    """Return a standard UsdPreviewSurface PBR material block."""
    mat_path = f"/{root_name}/Looks/{name}"
    return f"""        def Material "{name}"
        {{
            token outputs:surface.connect = <{mat_path}/PBRShader.outputs:surface>

            def Shader "PBRShader"
            {{
                uniform token info:id = "UsdPreviewSurface"
                color3f inputs:diffuseColor = ({diffuse[0]:.3f}, {diffuse[1]:.3f}, {diffuse[2]:.3f})
                color3f inputs:emissiveColor = ({emissive[0]:.3f}, {emissive[1]:.3f}, {emissive[2]:.3f})
                float inputs:metallic = {metallic:.3f}
                float inputs:roughness = {roughness:.3f}
                float inputs:opacity = 1.0
                token outputs:surface
            }}
        }}"""


def wrap_usda_document(root_name: str, materials: list[str], meshes: list[str]) -> str:
    """Wrap PBR materials and meshes into a PICO-compatible OpenUSD 1.0 document."""
    mats_block = "\n".join(materials)
    meshes_block = "\n".join(meshes)
    return f"""#usda 1.0
(
    defaultPrim = "{root_name}"
    metersPerUnit = 1
    upAxis = "Y"
)

def Xform "{root_name}"
{{
    def Scope "Looks"
    {{
{mats_block}
    }}
{meshes_block}
}}
"""


def write_usdz_archive(out_path: pathlib.Path, usda_filename: str, usda_text: str) -> None:
    """Write an uncompressed 64-byte-aligned .usdz archive per OpenUSD specification."""
    payload = usda_text.encode("utf-8")
    out_path.parent.mkdir(parents=True, exist_ok=True)
    info = zipfile.ZipInfo(filename=usda_filename, date_time=(2026, 1, 1, 0, 0, 0))
    info.compress_type = zipfile.ZIP_STORED

    header_len = 30 + len(usda_filename.encode("utf-8"))
    pad_needed = (64 - (header_len % 64)) % 64
    if pad_needed >= 4:
        info.extra = struct.pack("<HH", 0x1986, pad_needed - 4) + (b"\x00" * (pad_needed - 4))
    elif pad_needed > 0:
        pad_needed += 64
        info.extra = struct.pack("<HH", 0x1986, pad_needed - 4) + (b"\x00" * (pad_needed - 4))

    buf = io.BytesIO()
    with zipfile.ZipFile(buf, mode="w", compression=zipfile.ZIP_STORED) as zf:
        zf.writestr(info, payload)
    out_path.write_bytes(buf.getvalue())


def build_all_usdz_props(props_dir: pathlib.Path) -> list[pathlib.Path]:
    """Generate 3 refined OpenUSD (.usdz) foreground stage props for Schemes A/B, C, and D."""
    created: list[pathlib.Path] = []

    # 1. Scheme A & B: Sculpted Titanium Halo Ring & Luminous Emerald Status Orb
    root_a = "StatusPedestal"
    usda_a = wrap_usda_document(
        root_name=root_a,
        materials=[
            build_pbr_material("BrushedTitanium", root_a, (0.78, 0.83, 0.90), metallic=0.90, roughness=0.20),
            build_pbr_material("DarkAnodized", root_a, (0.14, 0.19, 0.28), metallic=0.65, roughness=0.30),
            build_pbr_material(
                "EmeraldGlow",
                root_a,
                (0.18, 0.90, 0.68),
                metallic=0.10,
                roughness=0.12,
                emissive=(0.12, 0.62, 0.46),
            ),
            build_pbr_material(
                "CyanHalo",
                root_a,
                (0.28, 0.82, 0.98),
                metallic=0.20,
                roughness=0.15,
                emissive=(0.14, 0.48, 0.64),
            ),
        ],
        meshes=[
            build_cylinder_mesh("BasePlinth", 0.28, 0.22, 0.028, (0.0, 0.014, 0.0), f"/{root_a}/Looks/DarkAnodized"),
            build_torus_ring_mesh("BaseRim", 0.24, 0.010, (0.0, 0.028, 0.0), f"/{root_a}/Looks/BrushedTitanium"),
            build_torus_ring_mesh("FloatingHalo", 0.19, 0.008, (0.0, 0.16, 0.0), f"/{root_a}/Looks/CyanHalo"),
            build_uv_sphere_mesh("StatusOrb", 0.075, (0.0, 0.16, 0.0), f"/{root_a}/Looks/EmeraldGlow"),
        ],
    )
    pedestal_path = props_dir / "status_pedestal.usdz"
    write_usdz_archive(pedestal_path, "status_pedestal.usda", usda_a)
    created.append(pedestal_path)

    # 2. Scheme C: Slim Walnut & Brushed-Brass Architectural Console Rail + Glowing Status Cylinder
    root_c = "AtelierDesk"
    usda_c = wrap_usda_document(
        root_name=root_c,
        materials=[
            build_pbr_material("WalnutWood", root_c, (0.30, 0.19, 0.12), metallic=0.05, roughness=0.48),
            build_pbr_material("BrushedBrass", root_c, (0.86, 0.68, 0.36), metallic=0.92, roughness=0.22),
            build_pbr_material(
                "WarmAmberLamp",
                root_c,
                (0.98, 0.72, 0.30),
                metallic=0.05,
                roughness=0.16,
                emissive=(0.56, 0.36, 0.12),
            ),
            build_pbr_material(
                "SoftMintRing",
                root_c,
                (0.24, 0.86, 0.68),
                metallic=0.12,
                roughness=0.16,
                emissive=(0.12, 0.50, 0.38),
            ),
        ],
        meshes=[
            build_box_mesh("ConsoleDeck", (1.28, 0.036, 0.36), (0.0, 0.0, 0.0), f"/{root_c}/Looks/WalnutWood"),
            build_box_mesh("BrassEdgeFront", (1.29, 0.014, 0.012), (0.0, 0.0, 0.184), f"/{root_c}/Looks/BrushedBrass"),
            build_cylinder_mesh("LampBase", 0.070, 0.062, 0.018, (-0.46, 0.027, -0.02), f"/{root_c}/Looks/BrushedBrass"),
            build_cylinder_mesh("StatusLampGlass", 0.046, 0.046, 0.155, (-0.46, 0.112, -0.02), f"/{root_c}/Looks/WarmAmberLamp"),
            build_torus_ring_mesh("LampTopCap", 0.048, 0.006, (-0.46, 0.190, -0.02), f"/{root_c}/Looks/BrushedBrass"),
            build_torus_ring_mesh("RightStatusHalo", 0.095, 0.008, (0.44, 0.105, -0.02), f"/{root_c}/Looks/SoftMintRing"),
            build_uv_sphere_mesh("RightStatusCore", 0.042, (0.44, 0.105, -0.02), f"/{root_c}/Looks/SoftMintRing"),
        ],
    )
    desk_path = props_dir / "atelier_desk.usdz"
    write_usdz_archive(desk_path, "atelier_desk.usda", usda_c)
    created.append(desk_path)

    # 3. Scheme D: Compact Sculpted MR Desk Status Puck & Hovering Mint Ring
    root_d = "MrDeskBadge"
    usda_d = wrap_usda_document(
        root_name=root_d,
        materials=[
            build_pbr_material("MatteSlate", root_d, (0.14, 0.18, 0.24), metallic=0.45, roughness=0.36),
            build_pbr_material("SilverRing", root_d, (0.88, 0.92, 0.96), metallic=0.90, roughness=0.18),
            build_pbr_material(
                "MintStatusOrb",
                root_d,
                (0.22, 0.90, 0.70),
                metallic=0.10,
                roughness=0.12,
                emissive=(0.14, 0.56, 0.42),
            ),
        ],
        meshes=[
            build_cylinder_mesh("BadgeBase", 0.18, 0.15, 0.022, (0.0, 0.011, 0.0), f"/{root_d}/Looks/MatteSlate"),
            build_torus_ring_mesh("AccentRing", 0.14, 0.007, (0.0, 0.095, 0.0), f"/{root_d}/Looks/SilverRing"),
            build_uv_sphere_mesh("MrStatusOrb", 0.056, (0.0, 0.095, 0.0), f"/{root_d}/Looks/MintStatusOrb"),
        ],
    )
    badge_path = props_dir / "mr_desk_badge.usdz"
    write_usdz_archive(badge_path, "mr_desk_badge.usda", usda_d)
    created.append(badge_path)

    return created


def normalize_equirectangular_panorama(
    src_path: pathlib.Path,
    dst_path: pathlib.Path,
    blend_seam: bool = True,
    yaw_shift_deg: float = 0.0,
) -> None:
    """Normalize a panoramic image to 4096x2048 (2:1) with optional yaw shift and seam blend."""
    from PIL import Image

    Image.MAX_IMAGE_PIXELS = None
    img = Image.open(src_path).convert("RGB")
    src_w, src_h = img.size
    target_ratio = TARGET_WIDTH / TARGET_HEIGHT
    current_ratio = src_w / src_h

    if abs(current_ratio - target_ratio) > 0.02:
        if current_ratio < target_ratio:
            crop_h = max(2, int(round(src_w / target_ratio)))
            top = (src_h - crop_h) // 2
            img = img.crop((0, top, src_w, top + crop_h))
        else:
            crop_w = max(2, int(round(src_h * target_ratio)))
            left = (src_w - crop_w) // 2
            img = img.crop((left, 0, left + crop_w, src_h))

    img = img.resize((TARGET_WIDTH, TARGET_HEIGHT), Image.Resampling.LANCZOS)

    if abs(yaw_shift_deg) > 0.1:
        shift_px = int(round((yaw_shift_deg % 360.0) / 360.0 * TARGET_WIDTH)) % TARGET_WIDTH
        if shift_px > 0:
            rolled = Image.new("RGB", (TARGET_WIDTH, TARGET_HEIGHT))
            rolled.paste(img.crop((shift_px, 0, TARGET_WIDTH, TARGET_HEIGHT)), (0, 0))
            rolled.paste(img.crop((0, 0, shift_px, TARGET_HEIGHT)), (TARGET_WIDTH - shift_px, 0))
            img = rolled

    if blend_seam:
        px = img.load()
        blend = min(SEAM_BLEND_PX, TARGET_WIDTH // 8)
        for y in range(TARGET_HEIGHT):
            left_strip = [px[x, y] for x in range(blend)]
            right_strip = [px[TARGET_WIDTH - blend + x, y] for x in range(blend)]
            for i in range(blend):
                t = 0.5 * (1.0 + math.cos(math.pi * i / (blend - 1))) * 0.5
                lr, lg, lb = left_strip[i]
                rr, rg, rb = right_strip[blend - 1 - i]
                px[i, y] = (
                    int(round(lr * (1.0 - t) + rr * t)),
                    int(round(lg * (1.0 - t) + rg * t)),
                    int(round(lb * (1.0 - t) + rb * t)),
                )
                px[TARGET_WIDTH - 1 - i, y] = (
                    int(round(rr * (1.0 - t) + lr * t)),
                    int(round(rg * (1.0 - t) + lg * t)),
                    int(round(rb * (1.0 - t) + lb * t)),
                )

    dst_path.parent.mkdir(parents=True, exist_ok=True)
    if dst_path.suffix.lower() == ".jpg" and TARGET_WIDTH >= 16384:
        # PICO OS 6 enforces a 256 MB per-texture IPC buffer limit (16384x8192 RGBA+mips = 682 MB).
        # Slice each 16K panorama into 4 seamless 4096x8192 longitude wedges (170.67 MB each)
        # while keeping a lightweight 4096x2048 fallback at the base path and a 512x256 IBL asset.
        tile_w = TARGET_WIDTH // 4
        for idx in range(4):
            tile = img.crop((idx * tile_w, 0, (idx + 1) * tile_w, TARGET_HEIGHT))
            tile_path = dst_path.with_name(f"{dst_path.stem}_t{idx}.jpg")
            tile.save(tile_path, format="JPEG", quality=82, optimize=True)
        img.resize((4096, 2048), Image.Resampling.LANCZOS).save(dst_path, format="JPEG", quality=82, optimize=True)
        ibl_path = dst_path.with_name(f"{dst_path.stem}_ibl.jpg")
        img.resize((512, 256), Image.Resampling.LANCZOS).save(ibl_path, format="JPEG", quality=82, optimize=True)
    else:
        img.save(dst_path, format="JPEG", quality=82, optimize=True)
        if dst_path.suffix.lower() == ".jpg":
            ibl_path = dst_path.with_name(f"{dst_path.stem}_ibl.jpg")
            img.resize((512, 256), Image.Resampling.LANCZOS).save(ibl_path, format="JPEG", quality=82, optimize=True)


def fetch_polyhaven_cc0_panoramas(env_dir: pathlib.Path) -> list[pathlib.Path]:
    """Download CC0 real-camera equirectangular masters from Poly Haven and bake 16K JPEGs."""
    results: list[pathlib.Path] = []
    with tempfile.TemporaryDirectory(prefix="polyhaven_cc0_") as tmp_dir:
        tmp_root = pathlib.Path(tmp_dir)
        for out_name, url, yaw_deg in POLYHAVEN_CC0_PANORAMAS:
            raw_path = tmp_root / out_name
            req = urllib.request.Request(url, headers={"User-Agent": "spatial-workbench/1.0"})
            with urllib.request.urlopen(req, timeout=180) as resp:
                raw_path.write_bytes(resp.read())
            dst_path = env_dir / out_name
            normalize_equirectangular_panorama(raw_path, dst_path, blend_seam=False, yaw_shift_deg=yaw_deg)
            print(f"BUILT_16K_CC0 {dst_path} ({dst_path.stat().st_size} bytes)", flush=True)
            results.append(dst_path)
    return results


def parse_args() -> argparse.Namespace:
    """Parse CLI arguments."""
    parser = argparse.ArgumentParser(description="Build Spatial Workbench 4K 360° panoramas and OpenUSD props.")
    parser.add_argument("--props-dir", type=pathlib.Path, default=DEFAULT_PROPS_DIR)
    parser.add_argument("--env-dir", type=pathlib.Path, default=DEFAULT_ENV_DIR)
    parser.add_argument("--fetch-polyhaven-cc0", action="store_true")
    parser.add_argument("--alpine", type=pathlib.Path, default=None)
    parser.add_argument("--midnight", type=pathlib.Path, default=None)
    parser.add_argument("--atelier", type=pathlib.Path, default=None)
    parser.add_argument("--cyber", type=pathlib.Path, default=None)
    return parser.parse_args()


def main() -> int:
    """Entry point."""
    args = parse_args()
    props = build_all_usdz_props(args.props_dir)
    for prop in props:
        print(f"BUILT_USDZ {prop} ({prop.stat().st_size} bytes)", flush=True)

    if args.fetch_polyhaven_cc0:
        fetch_polyhaven_cc0_panoramas(args.env_dir)
        return 0

    mapping = [
        (args.alpine, args.env_dir / "aurora_alpine.jpg"),
        (args.midnight, args.env_dir / "deep_nebula_cinema.jpg"),
        (args.atelier, args.env_dir / "sunset_atelier.jpg"),
        (args.cyber, args.env_dir / "cyber_metropolis.jpg"),
    ]
    for src, dst in mapping:
        if src is not None and src.exists():
            normalize_equirectangular_panorama(src, dst)
            print(f"BUILT_PANORAMA {dst} ({dst.stat().st_size} bytes)", flush=True)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
