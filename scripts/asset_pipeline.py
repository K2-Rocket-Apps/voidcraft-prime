#!/usr/bin/env python3
"""Deterministic, deliberately narrow Blockbench Java-block asset exporter.

The supported subset is axis-aligned cubes with explicit per-face UVs and local
PNG textures. Reject unsupported editor features instead of silently dropping art.
"""

import argparse
import base64
from decimal import Decimal
from fractions import Fraction
import hashlib
import itertools
import json
from pathlib import Path
import re
import struct
import sys
import time
from xml.sax.saxutils import escape
import zlib


ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / "art" / "blockbench" / "beam_mount"
SOURCE_ROOT = ROOT / "art" / "blockbench"
OUTPUT = ROOT / "modules" / "voidcraft-client" / "src" / "main" / "resources" / "assets" / "voidcraft"
INDEX = "asset_pipeline_index.json"
DIRECTIONS = ("north", "east", "south", "west", "up", "down")
HORIZONTAL = DIRECTIONS[:4]
FACINGS = {
    "north": {}, "east": {"y": 90}, "south": {"y": 180},
    "west": {"y": 270}, "up": {"x": 270}, "down": {"x": 90},
}
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
MAX_OCCLUSION_WORK = 1_000_000


class AssetError(ValueError):
    """A source, output, or reference is missing or invalid."""


def _mesh_number(token):
    # Bound exact-number work before constructing rational denominators.
    if len(token) > 128:
        raise AssetError("mesh numeric literal exceeds length limit")
    number = Decimal(token)
    if not number.is_finite() or not -1024 <= number.as_tuple().exponent <= 1024:
        raise AssetError("mesh numeric literal is nonfinite or exceeds exponent limit")
    return number


def _mesh_object(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise AssetError(f"duplicate mesh source field: {key[:120]}")
        result[key] = value
    return result


def _json(path, exact_mesh=False):
    try:
        if exact_mesh:
            if path.stat().st_size > 2_000_000:
                raise AssetError("mesh source exceeds 2 MB input limit")
            return json.loads(path.read_text(encoding="utf-8"), parse_float=_mesh_number,
                              parse_int=lambda token: int(_mesh_number(token)), parse_constant=_mesh_number,
                              object_pairs_hook=_mesh_object)
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeError, json.JSONDecodeError) as exc:
        raise AssetError(f"cannot read {path}: {exc}") from exc


def _png_size(data, name, max_size=1024):
    if not data.startswith(PNG_SIGNATURE):
        raise AssetError(f"invalid PNG texture {name}")
    offset = len(PNG_SIGNATURE)
    dimensions = None
    ended = False
    pixel_chunks = []
    channels = None
    while offset + 12 <= len(data):
        length = struct.unpack_from(">I", data, offset)[0]
        end = offset + 12 + length
        if end > len(data):
            raise AssetError(f"truncated PNG texture {name}")
        kind = data[offset + 4:offset + 8]
        payload = data[offset + 8:offset + 8 + length]
        crc = struct.unpack_from(">I", data, offset + 8 + length)[0]
        if zlib.crc32(kind + payload) != crc:
            raise AssetError(f"PNG checksum failed for texture {name}")
        if kind == b"IHDR":
            if dimensions is not None or length != 13:
                raise AssetError(f"invalid PNG header in texture {name}")
            dimensions = struct.unpack_from(">II", payload)
            if not all(1 <= size <= max_size for size in dimensions):
                raise AssetError(f"invalid PNG dimensions in texture {name}")
            bit_depth, color_type, compression, filtering, interlace = payload[8:13]
            if bit_depth != 8 or color_type not in (2, 6) or (compression, filtering, interlace) != (0, 0, 0):
                raise AssetError(f"unsupported PNG encoding in texture {name}; use 8-bit RGB/RGBA")
            channels = 3 if color_type == 2 else 4
        if kind == b"IDAT":
            pixel_chunks.append(payload)
        if kind == b"IEND":
            ended = True
            if end != len(data):
                raise AssetError(f"trailing bytes in PNG texture {name}")
            break
        offset = end
    if dimensions is None or not ended:
        raise AssetError(f"incomplete PNG texture {name}")
    if not pixel_chunks:
        raise AssetError(f"missing PNG pixel data in texture {name}")
    expected_size = dimensions[1] * (1 + dimensions[0] * channels)
    decoder = zlib.decompressobj()
    try:
        pixels = decoder.decompress(b"".join(pixel_chunks), expected_size + 1)
    except zlib.error as exc:
        raise AssetError(f"invalid PNG pixel data in texture {name}: {exc}") from exc
    if (len(pixels) != expected_size or not decoder.eof or decoder.unused_data
            or decoder.unconsumed_tail):
        raise AssetError(f"invalid PNG pixel data in texture {name}")
    row_size = 1 + dimensions[0] * channels
    if any(pixels[row * row_size] > 4 for row in range(dimensions[1])):
        raise AssetError(f"invalid PNG scanline filter in texture {name}")
    return dimensions


def _vector(value, length, description, low, high):
    if not isinstance(value, list) or len(value) != length or any(
            isinstance(n, bool) or not isinstance(n, (int, float)) or not low <= n <= high
            for n in value):
        raise AssetError(f"{description} outside allowed bounds {low}..{high}")
    return value


def _mesh_vector(value, length, description, low, high, grid=False):
    if not isinstance(value, list) or len(value) != length:
        raise AssetError(f"invalid {description}")
    result = []
    for number in value:
        if isinstance(number, bool) or not isinstance(number, (int, Decimal)):
            raise AssetError(f"invalid {description} number")
        if not low <= number <= high:
            raise AssetError(f"{description} outside allowed bounds {low}..{high}")
        if grid and (Fraction(number)*1024).denominator != 1:
            raise AssetError(f"{description} is off the exact 1/1024 grid")
        converted = float(number)
        if converted == 0 and number != 0:
            raise AssetError(f"{description} underflows the exported numeric representation")
        result.append(converted)
    return result


def _only_fields(value, allowed, description):
    if not isinstance(value, dict) or not set(value) <= set(allowed):
        raise AssetError(f"unsupported {description} fields")


def _default_fields(value, defaults, description):
    for field, expected in defaults.items():
        if field in value and (value[field] != expected
                               or isinstance(expected, bool) and type(value[field]) is not bool):
            raise AssetError(f"unsupported {description} {field}: {value[field]!r}")


def _render(source):
    manifest = _json(source / "asset.json")
    _only_fields(manifest, ("namespace", "name", "model", "textures", "facings", "resolution",
                            "quad_budget", "variants", "blockstates", "item_variant", "source_only", "format"),
                 "manifest")
    if "format" in manifest and manifest["format"] != "voidcraft_mesh_v1":
        raise AssetError("unsupported asset format")
    if manifest.get("format") == "voidcraft_mesh_v1" and not {"resolution", "quad_budget"} <= manifest.keys():
        raise AssetError("mesh requires explicit resolution and quad budget")
    strict = "resolution" in manifest or "quad_budget" in manifest
    if not strict and "facings" not in manifest:
        raise AssetError("legacy manifest requires all six facings")
    resolution = manifest.get("resolution", 16)
    if type(resolution) is not int or resolution not in (16, 32, 64, 128):
        raise AssetError("invalid UV resolution; use 16, 32, 64 or 128")
    budget = manifest.get("quad_budget")
    if strict and (type(budget) is not int or not 1 <= budget <= 512):
        raise AssetError("quad budget must be an integer in 1..512")
    if type(manifest.get("source_only", False)) is not bool:
        raise AssetError("source_only must be boolean")
    variants = manifest.get("variants", {})
    if not isinstance(variants, dict) or len(variants) > 32:
        raise AssetError("invalid appearance variants")
    files = _render_model(source, manifest, strict, resolution)
    name = manifest["name"]
    models = {"default": name}
    for suffix, variant in sorted(variants.items()):
        if not isinstance(suffix, str) or not re.fullmatch(r"[a-z0-9_]+", suffix) or suffix == "default":
            raise AssetError("invalid appearance variant suffix")
        _only_fields(variant, ("model", "textures"), "appearance variant")
        variant_name = f"{name}_{suffix}"
        child = {**manifest, **variant, "name": variant_name}
        rendered = _render_model(source, child, strict, resolution)
        for relative, data in rendered.items():
            if relative in files and files[relative] != data:
                raise AssetError(f"conflicting appearance output {relative}")
            files[relative] = data
        models[suffix] = variant_name
    states = _states(manifest, models)
    item = manifest.get("item_variant", "default")
    if not isinstance(item, str) or item not in models:
        raise AssetError("invalid item appearance variant")
    if not manifest.get("source_only", False):
        item_model = ({"parent": f"voidcraft:block/{models[item]}"}
                      if "format" not in manifest else
                      json.loads(files[f"models/block/{models[item]}.json"]))
        files[f"models/item/{name}.json"] = _encoded(item_model)
        files[f"blockstates/{name}.json"] = _encoded({"variants": states})
    return files


def _states(manifest, models):
    facings = manifest.get("facings")
    if "facings" in manifest:
        facing_set = set(facings) if isinstance(facings, dict) else set()
        if facing_set not in (set(HORIZONTAL), set(DIRECTIONS)):
            raise AssetError("wrong facing set")
        for direction, rotation in facings.items():
            if rotation != FACINGS[direction]:
                raise AssetError(f"wrong facing {direction}: expected {FACINGS[direction]}")
    declared = manifest.get("blockstates")
    if declared is None:
        return ({f"facing={d}": {"model": f"voidcraft:block/{models['default']}", **FACINGS[d]}
                 for d in DIRECTIONS} if facings else {"": {"model": f"voidcraft:block/{models['default']}"}})
    if not isinstance(declared, dict) or not declared or len(declared) > 1024:
        raise AssetError("invalid blockstate selectors")
    allowed = {"facing": tuple(facings) if facings else DIRECTIONS,
               "alert_level": ("0", "1", "2", "3"),
               "heat": ("0", "1", "2", "3"),
               "load": ("0", "1", "2", "3"), "open": ("false", "true"),
               "condition": ("active", "offline", "damaged"),
               "signal": ("transmitting", "low", "offline", "damaged")}
    states, property_set, seen = {}, None, set()
    for selector, variant in sorted(declared.items()):
        if not isinstance(selector, str) or not isinstance(variant, str) or variant not in models:
            raise AssetError("invalid blockstate model reference")
        properties = {}
        for part in selector.split(",") if selector else []:
            key, separator, value = part.partition("=")
            if not separator or key not in allowed or value not in allowed[key] or key in properties:
                raise AssetError(f"invalid blockstate selector {selector}")
            properties[key] = value
        if property_set is None:
            property_set = set(properties)
        if set(properties) != property_set:
            raise AssetError("inconsistent blockstate property set")
        canonical = tuple(sorted(properties.items()))
        if canonical in seen:
            raise AssetError("duplicate blockstate selector")
        seen.add(canonical)
        rotation = FACINGS[properties["facing"]] if "facing" in properties else {}
        states[selector] = {"model": f"voidcraft:block/{models[variant]}", **rotation}
    expected = set(itertools.product(*(allowed[key] for key in sorted(property_set))))
    observed = {tuple(dict(state)[key] for key in sorted(property_set)) for state in seen}
    if expected != observed or (facings and "facing" not in property_set):
        raise AssetError("incomplete blockstate lattice")
    return states


def _render_model(source, manifest, strict, resolution):
    namespace = manifest.get("namespace")
    name = manifest.get("name")
    if namespace != "voidcraft" or not isinstance(name, str) or not re.fullmatch(r"[a-z0-9_]+", name):
        raise AssetError("invalid namespaced asset id")
    if manifest.get("model") != f"{name}.bbmodel":
        raise AssetError("model source must be the named .bbmodel file")
    names = manifest.get("textures")
    if not isinstance(names, list) or not names or any(
            not isinstance(item, str) or not re.fullmatch(r"[a-z0-9_]+\.png", item)
            for item in names) or len(set(names)) != len(names):
        raise AssetError("invalid texture list")
    model = _json(source / manifest["model"], exact_mesh=manifest.get("format") == "voidcraft_mesh_v1")
    _only_fields(model, (
        "meta", "name", "resolution", "elements", "textures", "outliner", "parent",
        "java_block_version", "ambientocclusion", "front_gui_light", "visible_box",
        "variable_placeholders", "variable_placeholder_buttons", "unhandled_root_fields",
        "groups"), "Blockbench project")
    _default_fields(model, {
        "java_block_version": "1.9.0", "ambientocclusion": True,
        "front_gui_light": False, "visible_box": [1, 1, 0],
        "variable_placeholders": "", "variable_placeholder_buttons": [],
        "unhandled_root_fields": {}, "groups": [],
    }, "Blockbench project")
    if model.get("parent", "block/block") != "block/block":
        raise AssetError("unsupported Blockbench parent")
    meta = model.get("meta", {})
    if not isinstance(meta, dict) or set(meta) != {"format_version", "model_format", "box_uv"}:
        raise AssetError("unsupported Blockbench metadata")
    mesh_format = manifest.get("format") == "voidcraft_mesh_v1"
    expected_format = "free" if mesh_format else "java_block"
    if meta.get("model_format") != expected_format or meta.get("format_version") != "5.0":
        raise AssetError(f"unsupported Blockbench format; expected {expected_format} .bbmodel 5.0")
    if meta.get("box_uv") is not False:
        raise AssetError("box_uv must be false for explicit per-face UVs")
    if model.get("name") != name or model.get("resolution") != {"width": resolution, "height": resolution}:
        raise AssetError("model name or UV resolution does not match manifest")
    textures = model.get("textures")
    if not isinstance(textures, list) or any(not isinstance(t, dict) for t in textures) \
            or [t.get("relative_path") for t in textures] != names:
        raise AssetError("model texture references do not match manifest")
    files = {}
    for index, texture in enumerate(textures):
        _only_fields(texture, (
            "name", "id", "relative_path", "uuid", "folder", "namespace", "width",
            "height", "uv_width", "uv_height", "particle", "use_as_default",
            "layers_enabled", "sync_to_project", "render_mode", "render_sides",
            "pbr_channel", "frame_time", "frame_order_type", "frame_order",
            "frame_interpolate", "visible", "internal", "saved", "group", "source"),
            "texture")
        _default_fields(texture, {
            "folder": "block", "namespace": namespace, "width": resolution, "height": resolution,
            "uv_width": resolution, "uv_height": resolution, "particle": index == 0,
            "use_as_default": False, "layers_enabled": False, "sync_to_project": "",
            "render_mode": "default", "render_sides": "auto", "pbr_channel": "color",
            "frame_time": 1, "frame_order_type": "loop", "frame_order": "",
            "frame_interpolate": False, "visible": True, "group": "",
        }, "texture")
        if "internal" in texture and not isinstance(texture["internal"], bool):
            raise AssetError("invalid texture internal flag")
        if "saved" in texture and not isinstance(texture["saved"], bool):
            raise AssetError("invalid texture saved flag")
        if texture.get("name") != names[index] or texture.get("id") != str(index):
            raise AssetError(f"missing material reference for texture {names[index]}")
        path = source / names[index]
        if not path.is_file():
            raise AssetError(f"missing texture {names[index]}")
        data = path.read_bytes()
        if _png_size(data, names[index]) != (resolution, resolution):
            raise AssetError(f"texture {names[index]} must be {resolution}x{resolution} for UV resolution")
        if "source" in texture:
            embedded = texture["source"]
            if not isinstance(embedded, str) or not embedded.startswith("data:image/png;base64,"):
                raise AssetError(f"invalid embedded texture for {names[index]}")
            try:
                embedded_bytes = base64.b64decode(embedded.partition(",")[2], validate=True)
            except ValueError as exc:
                raise AssetError(f"invalid embedded texture for {names[index]}") from exc
            if embedded_bytes != data:
                raise AssetError(f"embedded texture differs from external PNG: {names[index]}")
        files[f"textures/block/{names[index]}"] = data

    if mesh_format:
        if not strict:
            raise AssetError("mesh requires explicit resolution and quad budget")
        return _render_mesh_model(model, manifest, names, files, resolution)

    elements = model.get("elements")
    if not isinstance(elements, list) or not elements or len(elements) > 512 \
            or any(not isinstance(element, dict) for element in elements):
        raise AssetError("source contains no cube elements")
    if model.get("outliner") != [element.get("uuid") for element in elements]:
        raise AssetError("outliner must list every exported element exactly once")
    if strict and any(not any(_has_face(element, direction) for direction in DIRECTIONS)
                      for element in elements):
        raise AssetError("element has no emitted faces")
    emitted = []
    occlusion = {}
    for element_index, element in enumerate(elements):
        _only_fields(element, (
            "name", "type", "uuid", "from", "to", "faces", "box_uv",
            "render_order", "rescale", "locked", "shade", "light_emission",
            "allow_mirror_modeling", "autouv", "color", "origin", "inflate",
            "rotation"), "element")
        _default_fields(element, {
            "box_uv": False, "render_order": "default", "rescale": False,
            "shade": True, "light_emission": 0, "allow_mirror_modeling": True,
            "autouv": 0, "inflate": 0, "rotation": [0, 0, 0],
        }, "element")
        if "locked" in element and not isinstance(element["locked"], bool):
            raise AssetError("invalid element locked flag")
        if "color" in element and (not isinstance(element["color"], int)
                                   or not 0 <= element["color"] <= 7):
            raise AssetError("invalid element editor color")
        if "origin" in element:
            _vector(element["origin"], 3, "editor origin", -16, 32)
        if element.get("type") != "cube" or element.get("rotation") not in (None, [0, 0, 0]):
            raise AssetError("unsupported element; only unrotated cubes may be exported")
        origin = _vector(element.get("from"), 3, "element bounds", 0, 16)
        end = _vector(element.get("to"), 3, "element bounds", 0, 16)
        if any(a >= b for a, b in zip(origin, end)):
            raise AssetError("element bounds must have positive size")
        faces = element.get("faces")
        if not isinstance(faces, dict) or (not strict and set(faces) != set(DIRECTIONS)) \
                or not set(faces) <= set(DIRECTIONS):
            raise AssetError("each cube requires all six face materials")
        output_faces = {}
        for direction in DIRECTIONS:
            if direction not in faces:
                continue
            face = faces[direction]
            if not isinstance(face, dict) or not set(face) <= {"uv", "texture", "rotation", "cullface"}:
                raise AssetError(f"unsupported face fields on {direction}")
            material = face.get("texture")
            if strict and "texture" in face and material is None:
                continue
            if isinstance(material, bool) or not isinstance(material, int) or not 0 <= material < len(names):
                raise AssetError(f"missing material reference on {direction}")
            uv = _vector(face.get("uv"), 4, "UV", 0, resolution)
            if uv[0] == uv[2] or uv[1] == uv[3]:
                raise AssetError(f"zero-area UV on {direction}")
            if face.get("rotation", 0) not in (0, 90, 180, 270):
                raise AssetError(f"unsupported UV rotation on {direction}")
            output_faces[direction] = {"uv": [n * 16 / resolution for n in uv] if resolution != 16 else uv,
                                       "texture": f"#t{material}"}
            boundary = _boundary(origin, end, direction)
            if "cullface" in face and (face["cullface"] != direction or not boundary):
                raise AssetError(f"invalid cullface on {direction}")
            if strict and boundary and face.get("cullface") != direction:
                raise AssetError(f"missing cullface on boundary {direction}")
            if strict and _hidden(elements, element_index, origin, end, direction, occlusion):
                raise AssetError(f"emitted self-hidden face on {direction}")
            if "cullface" in face:
                output_faces[direction]["cullface"] = direction
            if face.get("rotation", 0):
                output_faces[direction]["rotation"] = face["rotation"]
        emitted.append({"from": origin, "to": end, "faces": output_faces})
    quads = sum(len(element["faces"]) for element in emitted)
    if strict and quads > manifest["quad_budget"]:
        raise AssetError(f"quad budget exceeded: {quads} > {manifest['quad_budget']}")

    prefix = f"{namespace}:block/"
    block = {
        "textures": {**{f"t{i}": prefix + item[:-4] for i, item in enumerate(names)},
                     "particle": prefix + names[0][:-4]},
        "elements": emitted,
    }
    if "parent" in model:
        block["parent"] = "block/block"
    files[f"models/block/{name}.json"] = _encoded(block)
    files[f"contact_sheets/{name}.svg"] = _contact_sheet(name, names, files)
    if strict:
        files[f"contact_sheets/{name}.metrics.json"] = _encoded({
            "model": name, "quads": quads, "quad_budget": manifest["quad_budget"],
            "resolution": resolution, "textures": names,
            "texture_rgba_bytes": len(names) * resolution * resolution * 4,
            "texture_png_bytes": sum(len(files[f"textures/block/{texture}"]) for texture in names),
        })
    return files


def _render_mesh_model(model, manifest, names, files, resolution):
    """Export baked-coordinate Generic Model meshes after exact closed-shell proof."""
    if __package__:
        from .mesh_geometry import MeshError, validate_mesh
    else:
        from mesh_geometry import MeshError, validate_mesh

    elements = model.get("elements")
    if not isinstance(elements, list) or not 1 <= len(elements) <= 112:
        raise AssetError("mesh element count outside bounds")
    if any(not isinstance(element, dict) for element in elements):
        raise AssetError("unsupported mesh element")
    if model.get("outliner") != [element.get("uuid") for element in elements]:
        raise AssetError("outliner must list every exported mesh exactly once")
    vertices, faces, output_faces, uuids = [], [], [], set()
    for element in elements:
        _only_fields(element, ("name", "type", "uuid", "vertices", "faces", "origin", "rotation",
                               "locked", "color", "visibility", "render_order", "allow_mirror_modeling",
                               "shading", "export", "seams"),
                     "mesh element")
        _default_fields(element, {"type": "mesh", "origin": [0, 0, 0], "rotation": [0, 0, 0],
                                  "visibility": True, "render_order": "default",
                                  "allow_mirror_modeling": True, "shading": "flat", "export": True}, "mesh element")
        for transform in ("origin", "rotation"):
            if transform in element:
                _mesh_vector(element[transform], 3, "mesh " + transform, -360, 360)
        uid = element.get("uuid")
        if not isinstance(uid, str) or not uid or uid in uuids:
            raise AssetError("invalid or duplicate mesh uuid")
        uuids.add(uid)
        points, surfaces = element.get("vertices"), element.get("faces")
        if not isinstance(points, dict) or not 1 <= len(points) <= 448 \
                or len(vertices) + len(points) > 448:
            raise AssetError("mesh vertex count outside bounds")
        if not isinstance(surfaces, dict) or not 1 <= len(surfaces) <= 112 \
                or len(faces) + len(surfaces) > 112:
            raise AssetError("mesh face count outside bounds")
        indices = {}
        for key, point in points.items():
            if not isinstance(key, str) or not key:
                raise AssetError("invalid mesh vertex name")
            indices[key] = len(vertices)
            vertices.append(_mesh_vector(point, 3, "mesh bounds", 0, 16, grid=True))
        actual_edges = set()
        for face in surfaces.values():
            _only_fields(face, ("vertices", "uv", "texture"), "mesh face")
            order, uv, material = face.get("vertices"), face.get("uv"), face.get("texture")
            if not isinstance(order, list) or len(order) not in (3, 4) \
                    or any(not isinstance(key, str) or key not in indices for key in order) \
                    or len(set(order)) != len(order):
                raise AssetError("invalid mesh face vertices")
            if not isinstance(uv, dict) or set(uv) != set(order):
                raise AssetError("mesh UV must reference every face vertex")
            actual_edges.update('_'.join(sorted((key, order[(i+1) % len(order)])))
                                for i, key in enumerate(order))
            coords = [_mesh_vector(uv[key], 2, "mesh UV", 0, resolution) for key in order]
            area = sum(a[0] * b[1] - a[1] * b[0] for a, b in zip(coords, coords[1:] + coords[:1]))
            if area == 0:
                raise AssetError("zero-area mesh UV")
            if type(material) is not int or not 0 <= material < len(names):
                raise AssetError("missing mesh material reference")
            face_indices = [indices[key] for key in order]
            faces.append(face_indices)
            output_faces.append({"vertices": face_indices,
                                 "uv": [[value * 16 / resolution for value in pair] for pair in coords],
                                 "texture": f"#t{material}"})
        seams = element.get("seams", {})
        if not isinstance(seams, dict) or len(seams) > 448 or any(
                not isinstance(edge, str) or edge not in actual_edges
                or not isinstance(setting, str) or setting not in ("divide", "join")
                for edge, setting in seams.items()):
            raise AssetError("invalid mesh editor seam metadata")
    try:
        validated = validate_mesh(vertices, faces, manifest["quad_budget"])
    except MeshError as exc:
        raise AssetError(f"mesh {manifest['name']}: {exc}") from exc
    for face, cullface in zip(output_faces, validated.cullfaces):
        if cullface is not None:
            face["cullface"] = cullface
    prefix = "voidcraft:block/"
    block = {"parent": "minecraft:block/block",
             "textures": {**{f"t{i}": prefix + item[:-4] for i, item in enumerate(names)},
                          "particle": prefix + names[0][:-4]},
             "voidcraft_mesh_v1": {"vertices": vertices, "faces": output_faces}}
    name = manifest["name"]
    files[f"models/block/{name}.json"] = _encoded(block)
    files[f"contact_sheets/{name}.svg"] = _contact_sheet(name, names, files)
    files[f"contact_sheets/{name}.metrics.json"] = _encoded({
        "model": name, "quads": len(faces), "quad_budget": manifest["quad_budget"],
        "resolution": resolution, "textures": names,
        "texture_rgba_bytes": len(names) * resolution * resolution * 4,
        "texture_png_bytes": sum(len(files[f"textures/block/{texture}"]) for texture in names),
    })
    return files


def _boundary(origin, end, direction):
    axis, positive = {"west": (0, False), "east": (0, True), "down": (1, False),
                      "up": (1, True), "north": (2, False), "south": (2, True)}[direction]
    return end[axis] == 16 if positive else origin[axis] == 0


def _hidden(elements, index, origin, end, direction, cache=None):
    """Require both geometric coverage and a closed rendered boundary.

    An outward surface alone is not a solid occluder. Peel open cubes until every
    remaining union boundary patch has a rendered face. Internal omitted faces are
    permitted because adjacent volume covers them. Cache this bounded proof once
    per model, and only run it when a face is geometrically fully covered.
    """
    if cache is None:
        cache = {}
    candidates = tuple(range(len(elements)))
    if not _covered(elements, index, origin, end, direction, candidates, work=cache):
        return False
    if "closed" not in cache:
        remaining = candidates
        while remaining:
            closed = tuple(i for i in remaining if all(
                _has_face(elements[i], face) or _covered(
                    elements, i, elements[i]["from"], elements[i]["to"], face, remaining, True, cache)
                for face in DIRECTIONS))
            if closed == remaining:
                break
            remaining = closed
        cache["closed"] = remaining
    return _covered(elements, index, origin, end, direction, cache["closed"], work=cache)


def _covered(elements, index, origin, end, direction, candidates, rendered_boundary=False, work=None):
    """Exact rectangle-union coverage; no sampling, tolerance or voxel raster."""
    axis, positive = {"west": (0, False), "east": (0, True), "down": (1, False),
                      "up": (1, True), "north": (2, False), "south": (2, True)}[direction]
    plane = end[axis] if positive else origin[axis]
    u, v = [coordinate for coordinate in range(3) if coordinate != axis]
    rectangles = []
    _spend_occlusion_work(work, len(candidates))
    for other_index in candidates:
        if other_index == index:
            continue
        other = elements[other_index]
        low = _vector(other.get("from"), 3, "element bounds", 0, 16)
        high = _vector(other.get("to"), 3, "element bounds", 0, 16)
        outward_volume = low[axis] <= plane < high[axis] if positive else low[axis] < plane <= high[axis]
        matching_surface = (rendered_boundary and _has_face(other, direction)
                            and (high[axis] if positive else low[axis]) == plane)
        if outward_volume or matching_surface:
            rectangle = (max(origin[u], low[u]), min(end[u], high[u]),
                         max(origin[v], low[v]), min(end[v], high[v]))
            if rectangle[0] < rectangle[1] and rectangle[2] < rectangle[3]:
                rectangles.append(rectangle)
    cuts = sorted({origin[u], end[u], *(value for rectangle in rectangles for value in rectangle[:2])})
    for left, right in zip(cuts, cuts[1:]):
        _spend_occlusion_work(work, len(rectangles))
        intervals = sorted((r[2], r[3]) for r in rectangles if r[0] <= left and r[1] >= right)
        covered = origin[v]
        for bottom, top in intervals:
            if bottom > covered:
                break
            covered = max(covered, top)
        if covered < end[v]:
            return False
    return True


def _spend_occlusion_work(work, amount):
    """Bound cube visits and rectangle-strip scans across the entire model proof."""
    if work is not None:
        work["used"] = work.get("used", 0) + amount
        if work["used"] > MAX_OCCLUSION_WORK:
            raise AssetError("occlusion proof work budget exceeded")


def _has_face(element, direction):
    faces = element.get("faces")
    face = faces.get(direction) if isinstance(faces, dict) else None
    return isinstance(face, dict) and face.get("texture") is not None


def _encoded(value):
    return (json.dumps(value, indent=2, sort_keys=True, ensure_ascii=False) + "\n").encode("utf-8")


def _contact_sheet(name, textures, files):
    width = 120 * len(textures)
    rows = [f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="140" viewBox="0 0 {width} 140">',
            '<rect width="100%" height="100%" fill="#182027"/>',
            f'<title>{escape(name)} source textures</title>']
    for index, texture in enumerate(textures):
        encoded = base64.b64encode(files[f"textures/block/{texture}"]).decode("ascii")
        x = 120 * index + 12
        rows.append(f'<image x="{x}" y="10" width="96" height="96" '
                    f'image-rendering="pixelated" href="data:image/png;base64,{encoded}"/>')
        rows.append(f'<text x="{x}" y="126" fill="#fff" font-size="10">{escape(texture)}</text>')
    rows.append('</svg>')
    return ("\n".join(rows) + "\n").encode("utf-8")


def export_asset(source=SOURCE, output=OUTPUT):
    files = _render(Path(source))
    _write(files, output)
    return files


def _write(files, output):
    for relative, data in files.items():
        path = Path(output) / relative
        if path.is_file() and path.read_bytes() == data:
            continue
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)


def verify_asset(source=SOURCE, output=OUTPUT):
    files = _render(Path(source))
    _verify(files, output)
    return files


def _verify(files, output):
    for relative, expected in files.items():
        path = Path(output) / relative
        if not path.is_file() or path.read_bytes() != expected:
            raise AssetError(f"stale export: {path}")


def _verify_gecko_project(source, output):
    """Blockbench owns these exports. Verify their rig, clip tracks and embedded paint in place."""
    name = source.name
    project = _json(source / f"{name}.bbmodel")
    if (project.get("meta", {}).get("model_format") != "geckolib_model"
            or project.get("model_identifier") != name):
        raise AssetError(f"missing asset.json or named GeckoLib project in {source}")
    locations = [kind for kind in ("block", "entity")
                 if (output / "geo" / kind / f"{name}.geo.json").is_file()]
    if len(locations) != 1:
        raise AssetError(f"{name}: expected exactly one block or entity geometry export")
    kind = locations[0]
    try:
        geometry, = _json(output / "geo" / kind / f"{name}.geo.json")["minecraft:geometry"]
        desc = geometry["description"]
        if (desc["identifier"] != f"geometry.{name}"
                or any(desc[f"texture_{axis}"] != project["resolution"][axis] for axis in ("width", "height"))):
            raise AssetError(f"{name}: identifier or UV resolution differs from project")
        groups = {g["uuid"]: g for g in project["groups"]}
        elements = {e["uuid"]: e for e in project["elements"]}
        bones = {b["name"]: b for b in geometry["bones"]}
        if len(bones) != len(groups) or set(bones) != {g["name"] for g in groups.values()}:
            raise AssetError(f"{name}: exported skeleton differs from project")

        def verify_bone(node, parent=None):
            group = groups[node["uuid"]]
            bone = bones[group["name"]]
            pivot = group["origin"]
            if bone.get("parent") != parent or bone["pivot"] != [-pivot[0], pivot[1], pivot[2]]:
                raise AssetError(f"{name}: stale hierarchy or pivot on {group['name']}")
            cubes = []
            for child in node["children"]:
                if isinstance(child, dict):
                    verify_bone(child, group["name"])
                else:
                    cubes.append(elements[child])
            exported = bone.get("cubes", [])
            if len(cubes) != len(exported):
                raise AssetError(f"{name}: missing cubes on {group['name']}")
            for cube, actual in zip(cubes, exported):
                low, high = cube["from"], cube["to"]
                wanted = [-high[0], low[1], low[2]] + [b - a for a, b in zip(low, high)]
                if any(abs(a - b) > 0.00011 for a, b in zip(actual["origin"] + actual["size"], wanted)):
                    raise AssetError(f"{name}: stale cube {cube['name']}")

        for node in project["outliner"]:
            verify_bone(node)
        animations = _json(output / "animations" / kind / f"{name}.animation.json")["animations"]
        if not animations or set(animations) != {a["name"] for a in project["animations"]}:
            raise AssetError(f"{name}: animation names differ from project")
        for clip in project["animations"]:
            runtime = animations[clip["name"]]
            tracks = {track["name"]: {k["channel"] for k in track["keyframes"]}
                      for track in clip["animators"].values() if track.get("keyframes") and track["type"] == "bone"}
            if (abs(runtime["animation_length"] - clip["length"]) > 0.00011
                    or tracks != {bone: set(channels) for bone, channels in runtime["bones"].items()}
                    or tracks.keys() - bones.keys()):
                raise AssetError(f"{name}: stale tracks or length in {clip['name']}")
            for track in clip["animators"].values():
                for frame in track.get("keyframes", []):
                    channel = frame["channel"]
                    keys = runtime["bones"][track["name"]][channel]
                    if "vector" in keys:
                        value = keys["vector"]
                    else:
                        at_time = int(frame["time"] * clip["snapping"] + 0.5) / clip["snapping"]
                        at = min(keys, key=lambda t: abs(float(t) - at_time))
                        if abs(float(at) - at_time) > 0.00011:
                            raise AssetError(f"{name}: stale key time in {clip['name']}")
                        entry = keys[at]
                        if isinstance(entry, dict):
                            entry = entry.get("post", entry)
                        value = entry["vector"] if isinstance(entry, dict) else entry
                    point, = frame["data_points"]
                    expected = [float(point[axis]) for axis in "xyz"]
                    if channel in ("position", "rotation"):
                        expected[0] *= -1
                    if channel == "rotation":
                        expected[1] *= -1
                    if len(value) != 3 or any(abs(a - b) > 0.00011 for a, b in zip(value, expected)):
                        raise AssetError(f"{name}: stale key value in {clip['name']} on {track['name']}")
        texture, = project["textures"]
        prefix = "data:image/png;base64,"
        data = (output / "textures" / kind / f"{name}.png").read_bytes()
        if not texture["source"].startswith(prefix) or base64.b64decode(texture["source"][len(prefix):],
                                                                       validate=True) != data:
            raise AssetError(f"{name}: body texture differs from embedded paint")
        dimensions = _png_size(data, name, max_size=4096)
        glow = (output / "textures" / kind / f"{name}_glowmask.png").read_bytes()
        if _png_size(glow, name, max_size=4096) != dimensions:
            raise AssetError(f"{name}: glowmask dimensions differ from body")
    except AssetError:
        raise
    except (KeyError, IndexError, ValueError, TypeError, OSError) as exc:
        raise AssetError(f"{name}: invalid GeckoLib export: {exc}") from exc


def _render_all(source_root, output=OUTPUT):
    source_root = Path(source_root)
    sources = sorted(path for path in source_root.iterdir() if path.is_dir())
    if not sources:
        raise AssetError(f"no asset sources in {source_root}")
    combined = {}
    for source in sources:
        if not (source / "asset.json").is_file():
            if not (source / f"{source.name}.bbmodel").is_file():
                raise AssetError(f"missing asset.json in {source}")
            _verify_gecko_project(source, Path(output))
            continue
        for relative, data in _render(source).items():
            if relative in combined:
                raise AssetError(f"duplicate output {relative}")
            combined[relative] = data
    return combined


def _index(files):
    return _encoded({"generated": {relative: hashlib.sha256(data).hexdigest()
                                   for relative, data in sorted(files.items())}})


def _read_index(output):
    path = Path(output) / INDEX
    if not path.exists():
        return {}
    index = _json(path)
    if not isinstance(index, dict) or set(index) != {"generated"} or not isinstance(index["generated"], dict):
        raise AssetError(f"invalid asset pipeline index: {path}")
    generated = index["generated"]
    allowed = re.compile(
        r"(?:textures/block/[a-z0-9_]+\.png|models/(?:block|item)/[a-z0-9_]+\.json|"
        r"blockstates/[a-z0-9_]+\.json|contact_sheets/[a-z0-9_]+\.(?:svg|metrics\.json))")
    if any(not isinstance(relative, str) or not allowed.fullmatch(relative)
           or not isinstance(digest, str) or not re.fullmatch(r"[0-9a-f]{64}", digest)
           for relative, digest in generated.items()):
        raise AssetError(f"invalid asset pipeline index: {path}")
    return generated


def export_all(source_root=SOURCE_ROOT, output=OUTPUT):
    files = _render_all(source_root, output)
    previous = _read_index(output)
    stale_paths = []
    for relative in sorted(previous.keys() - files.keys()):
        path = Path(output) / relative
        if path.is_symlink():
            raise AssetError(f"stale export is a symlink: {path}")
        if path.is_file():
            if hashlib.sha256(path.read_bytes()).hexdigest() != previous[relative]:
                raise AssetError(f"stale export was modified: {path}")
            stale_paths.append(path)
    for path in stale_paths:
        path.unlink()
    files[INDEX] = _index(files)
    _write(files, output)
    return files


def verify_all(source_root=SOURCE_ROOT, output=OUTPUT):
    files = _render_all(source_root, output)
    if _read_index(output) != json.loads(_index(files))["generated"]:
        raise AssetError(f"stale export index: {Path(output) / INDEX}")
    files[INDEX] = _index(files)
    _verify(files, output)
    return files


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=("export", "verify"))
    args = parser.parse_args()
    started = time.perf_counter()
    try:
        files = export_all() if args.command == "export" else verify_all()
    except AssetError as exc:
        print(f"FAIL: {exc}", file=sys.stderr)
        return 1
    total = sum(len(data) for data in files.values())
    print(f"PASS: {args.command} {len(files)} files, {total} bytes, "
          f"{time.perf_counter() - started:.3f}s")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
