#!/usr/bin/env python3
"""Build 360-degree equirectangular panoramas and OpenUSD (.usdz) 3D props for Spatial Workbench.

Uses only Python standard library for OpenUSD .usda/.usdz generation and Pillow (optional)
for 2:1 equirectangular normalization and seamless horizontal wrap-blending.
"""

from __future__ import annotations

import argparse
import io
import math
import pathlib
import struct
import zipfile

TARGET_WIDTH = 2048
TARGET_HEIGHT = 1024
SEAM_BLEND_PX = 96

DEFAULT_ENV_DIR = pathlib.Path("apps/agent-workbench/app/src/main/assets/environments")
DEFAULT_PROPS_DIR = pathlib.Path("apps/agent-workbench/app/src/main/assets/props")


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
    segments: int = 24,
) -> str:
    """Return a watertight OpenUSD UsdGeom.Mesh definition for a cylinder or tapered pedestal."""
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


def build_uv_sphere_mesh(
    name: str,
    radius: float,
    offset_xyz: tuple[float, float, float],
    material_path: str,
    rings: int = 12,
    sectors: int = 20,
) -> str:
    """Return a clean OpenUSD UsdGeom.Mesh UV sphere for floating status orbs."""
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

    # Align the first file payload to a 64-byte boundary via ZIP extra padding field.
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
    """Generate the 3 OpenUSD (.usdz) foreground stage props for Schemes A/B, C, and D."""
    created: list[pathlib.Path] = []

    # 1. Scheme A & B: Sculpted Aluminum & Glowing Emerald Orb Pedestal
    root_a = "StatusPedestal"
    usda_a = wrap_usda_document(
        root_name=root_a,
        materials=[
            build_pbr_material("BrushedMetal", root_a, (0.72, 0.78, 0.85), metallic=0.82, roughness=0.28),
            build_pbr_material("SmokedGlass", root_a, (0.14, 0.22, 0.34), metallic=0.15, roughness=0.18),
            build_pbr_material(
                "EmeraldOrb",
                root_a,
                (0.16, 0.86, 0.64),
                metallic=0.10,
                roughness=0.15,
                emissive=(0.08, 0.45, 0.34),
            ),
        ],
        meshes=[
            build_cylinder_mesh("BasePlate", 0.34, 0.28, 0.05, (0.0, 0.025, 0.0), f"/{root_a}/Looks/BrushedMetal"),
            build_cylinder_mesh("GlassColumn", 0.14, 0.10, 0.24, (0.0, 0.16, 0.0), f"/{root_a}/Looks/SmokedGlass"),
            build_cylinder_mesh("HoverCollar", 0.24, 0.24, 0.03, (0.0, 0.31, 0.0), f"/{root_a}/Looks/BrushedMetal"),
            build_uv_sphere_mesh("StatusOrb", 0.12, (0.0, 0.46, 0.0), f"/{root_a}/Looks/EmeraldOrb"),
        ],
    )
    pedestal_path = props_dir / "status_pedestal.usdz"
    write_usdz_archive(pedestal_path, "status_pedestal.usda", usda_a)
    created.append(pedestal_path)

    # 2. Scheme C: Warm Walnut & Brushed-Brass Architectural Spatial Desk + Status Lamp
    root_c = "AtelierDesk"
    usda_c = wrap_usda_document(
        root_name=root_c,
        materials=[
            build_pbr_material("WalnutWood", root_c, (0.34, 0.22, 0.14), metallic=0.05, roughness=0.52),
            build_pbr_material("BrushedBrass", root_c, (0.82, 0.64, 0.32), metallic=0.88, roughness=0.25),
            build_pbr_material(
                "AmberLamp",
                root_c,
                (0.96, 0.68, 0.26),
                metallic=0.05,
                roughness=0.20,
                emissive=(0.48, 0.30, 0.10),
            ),
            build_pbr_material(
                "HoloAccent",
                root_c,
                (0.24, 0.80, 0.94),
                metallic=0.10,
                roughness=0.18,
                emissive=(0.10, 0.36, 0.44),
            ),
        ],
        meshes=[
            build_box_mesh("DeskTopCenter", (1.18, 0.055, 0.48), (0.0, 0.0, 0.0), f"/{root_c}/Looks/WalnutWood"),
            build_box_mesh("BrassTrimFront", (1.20, 0.02, 0.02), (0.0, 0.0, 0.245), f"/{root_c}/Looks/BrushedBrass"),
            build_cylinder_mesh("LeftLeg", 0.04, 0.035, 0.42, (-0.48, -0.23, 0.0), f"/{root_c}/Looks/BrushedBrass", 16),
            build_cylinder_mesh("RightLeg", 0.04, 0.035, 0.42, (0.48, -0.23, 0.0), f"/{root_c}/Looks/BrushedBrass", 16),
            build_cylinder_mesh("LampBase", 0.09, 0.08, 0.03, (-0.42, 0.042, -0.06), f"/{root_c}/Looks/BrushedBrass", 20),
            build_cylinder_mesh("AgentStatusLamp", 0.06, 0.06, 0.22, (-0.42, 0.165, -0.06), f"/{root_c}/Looks/AmberLamp", 20),
            build_box_mesh("VolumetricPreviewCube", (0.14, 0.14, 0.14), (0.42, 0.12, -0.05), f"/{root_c}/Looks/HoloAccent"),
        ],
    )
    desk_path = props_dir / "atelier_desk.usdz"
    write_usdz_archive(desk_path, "atelier_desk.usda", usda_c)
    created.append(desk_path)

    # 3. Scheme D: Compact MR Desk Status Badge & Floating Orb
    root_d = "MrDeskBadge"
    usda_d = wrap_usda_document(
        root_name=root_d,
        materials=[
            build_pbr_material("MatteSlate", root_d, (0.16, 0.20, 0.26), metallic=0.35, roughness=0.42),
            build_pbr_material("SilverRing", root_d, (0.86, 0.90, 0.95), metallic=0.85, roughness=0.20),
            build_pbr_material(
                "MintStatusOrb",
                root_d,
                (0.20, 0.88, 0.68),
                metallic=0.08,
                roughness=0.14,
                emissive=(0.10, 0.48, 0.36),
            ),
        ],
        meshes=[
            build_cylinder_mesh("BadgeBase", 0.22, 0.20, 0.035, (0.0, 0.018, 0.0), f"/{root_d}/Looks/MatteSlate"),
            build_cylinder_mesh("AccentRing", 0.18, 0.18, 0.018, (0.0, 0.045, 0.0), f"/{root_d}/Looks/SilverRing"),
            build_uv_sphere_mesh("MrStatusOrb", 0.10, (0.0, 0.19, 0.0), f"/{root_d}/Looks/MintStatusOrb"),
        ],
    )
    badge_path = props_dir / "mr_desk_badge.usdz"
    write_usdz_archive(badge_path, "mr_desk_badge.usda", usda_d)
    created.append(badge_path)

    return created


def normalize_equirectangular_panorama(src_path: pathlib.Path, dst_path: pathlib.Path) -> None:
    """Normalize a panoramic image to 2048x1024 (2:1) and feather horizontal ±180° wrap seam."""
    from PIL import Image

    img = Image.open(src_path).convert("RGB")
    src_w, src_h = img.size
    target_ratio = TARGET_WIDTH / TARGET_HEIGHT
    current_ratio = src_w / src_h

    # Center-crop vertically when input is narrower than 2:1 (e.g. 16:9) so horizon stays at 50%.
    if current_ratio < target_ratio:
        crop_h = max(2, int(round(src_w / target_ratio)))
        top = (src_h - crop_h) // 2
        img = img.crop((0, top, src_w, top + crop_h))
    elif current_ratio > target_ratio:
        crop_w = max(2, int(round(src_h * target_ratio)))
        left = (src_w - crop_w) // 2
        img = img.crop((left, 0, left + crop_w, src_h))

    img = img.resize((TARGET_WIDTH, TARGET_HEIGHT), Image.Resampling.LANCZOS)

    # Smooth periodic horizontal seam wrap: blend left & right border strips symmetrically.
    px = img.load()
    blend = min(SEAM_BLEND_PX, TARGET_WIDTH // 8)
    for y in range(TARGET_HEIGHT):
        left_strip = [px[x, y] for x in range(blend)]
        right_strip = [px[TARGET_WIDTH - blend + x, y] for x in range(blend)]
        for i in range(blend):
            # Weight goes 0.5 at exact seam edge (i=0) smoothly to 0.0 at interior edge (i=blend-1)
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
    img.save(dst_path, format="JPEG", quality=90, optimize=True)


def parse_args() -> argparse.Namespace:
    """Parse CLI arguments."""
    parser = argparse.ArgumentParser(description="Build Spatial Workbench 360° panoramas and OpenUSD props.")
    parser.add_argument("--props-dir", type=pathlib.Path, default=DEFAULT_PROPS_DIR)
    parser.add_argument("--env-dir", type=pathlib.Path, default=DEFAULT_ENV_DIR)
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
        print(f"BUILT_USDZ {prop} ({prop.stat().st_size} bytes)")

    mapping = [
        (args.alpine, args.env_dir / "aurora_alpine.jpg"),
        (args.midnight, args.env_dir / "deep_nebula_cinema.jpg"),
        (args.atelier, args.env_dir / "sunset_atelier.jpg"),
        (args.cyber, args.env_dir / "cyber_metropolis.jpg"),
    ]
    for src, dst in mapping:
        if src is not None and src.exists():
            normalize_equirectangular_panorama(src, dst)
            print(f"BUILT_PANORAMA {dst} ({dst.stat().st_size} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
