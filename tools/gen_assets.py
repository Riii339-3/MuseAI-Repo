#!/usr/bin/env python3
"""
Create Nuclear Tech - procedural asset generator.

Everything in this mod is generated here: 16x16 textures, item/block models,
blockstates and (most) recipe JSON. Output is committed to
src/main/resources so that the repository is reviewable without running python.

Palette: Create's brass/copper + NTM's olive drab, gunmetal and hazard stripes.

Usage:
    python3 tools/gen_assets.py            # writes assets + recipes
    python3 tools/gen_assets.py --check    # only prints what would change
"""

from __future__ import annotations

import json
import os
import random
import sys
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NS = "createnucleartech"
ASSETS = os.path.join(ROOT, "src/main/resources/assets", NS)
DATA = os.path.join(ROOT, "src/main/resources/data", NS)

# ---------------------------------------------------------------------------
# palette
# ---------------------------------------------------------------------------

PAL = {
    "STEEL":      ("#8b9096", "#b9bfc6", "#5d6369"),
    "LEAD":       ("#6f7480", "#8d93a0", "#4a4e57"),
    "URANIUM":    ("#6d8a4e", "#8fae6a", "#455c33"),
    "PLUTONIUM":  ("#8f8a72", "#b0ab90", "#605c4a"),
    "GRAPHITE":   ("#2f3236", "#45494e", "#1b1d20"),
    "FLUORITE":   ("#7fd6c8", "#a8f0e4", "#4f9c90"),
    "SULFUR":     ("#d9c53f", "#f0e070", "#a89524"),
    "YELLOWCAKE": ("#e0c33c", "#f2de74", "#a88f22"),
    "SCHRAB":     ("#b6ff5c", "#d8ff9e", "#7fb83a"),
    "DESH":       ("#b06a3c", "#d18a56", "#7d4a26"),
    "OLIVE":      ("#6b7043", "#858a57", "#4e5230"),
    "GUNMETAL":   ("#3a3f42", "#55595c", "#24282a"),
    "BRASS":      ("#b98a3f", "#d9a95e", "#8a6526"),
    "COPPER":     ("#c16f45", "#dd8f63", "#8f4f2e"),
    "TC99":       ("#9aa4ad", "#bcc5cd", "#6c757c"),
    "STONE":      ("#7d7d7d", "#909090", "#666666"),
    "DEEPSLATE":  ("#4c4c50", "#5c5c60", "#3a3a3d"),
    "HAZARD":     ("#e8c53a", "#f5da6e", "#1c1c1c"),
    "GLASS":      ("#9fd4c8", "#c8ece4", "#6ba79b"),
    "WHITE":      ("#dfe3e6", "#f2f5f7", "#b3b8bb"),
}

HAZARD_Y = (232, 197, 58)
HAZARD_K = (28, 28, 28)


def rgb(name_or_hex):
    if name_or_hex.startswith("#"):
        h = name_or_hex.lstrip("#")
        return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4))
    return rgb(PAL[name_or_hex][0])


def shade(color, delta):
    return tuple(max(0, min(255, c + delta)) for c in color)


def new_img(fill=(0, 0, 0, 0)):
    return Image.new("RGBA", (16, 16), fill)


def rng_for(seed):
    return random.Random(hash(seed) & 0xFFFFFFFF)


def dithered(img, box, color, rng, density=0.55, spread=10):
    """Random pixel scatter used for metal / powder grain."""
    x0, y0, x1, y1 = box
    d = ImageDraw.Draw(img)
    for y in range(y0, y1):
        for x in range(x0, x1):
            if rng.random() < density:
                c = shade(color, rng.randint(-spread, spread))
                d.point((x, y), c)


def bevel(img, box, light, dark):
    x0, y0, x1, y1 = box
    d = ImageDraw.Draw(img)
    d.line((x0, y0, x1 - 1, y0), fill=light)
    d.line((x0, y0, x0, y1 - 1), fill=light)
    d.line((x0, y1 - 1, x1 - 1, y1 - 1), fill=dark)
    d.line((x1 - 1, y0, x1 - 1, y1 - 1), fill=dark)


def rivets(img, box, color, inset=2):
    x0, y0, x1, y1 = box
    d = ImageDraw.Draw(img)
    for (x, y) in ((x0 + inset, y0 + inset), (x1 - inset - 1, y0 + inset),
                   (x0 + inset, y1 - inset - 1), (x1 - inset - 1, y1 - inset - 1)):
        d.point((x, y), color)


def hazard_stripes(img, y0, y1, phase=0):
    d = ImageDraw.Draw(img)
    for x in range(16):
        c = HAZARD_Y if ((x + phase) // 3) % 2 == 0 else HAZARD_K
        d.line((x, y0, x, y1), fill=c)


# ---------------------------------------------------------------------------
# texture kinds
# ---------------------------------------------------------------------------

def tex_ingot(name, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    rng = rng_for(name)
    for y in range(6, 12):
        x0 = 3 + (11 - y) // 3
        x1 = 12 - (y - 6) // 3
        d.line((x0, y, x1, y), fill=base)
    d.line((3, 6, 12, 6), fill=light)
    d.line((2, 11, 12, 11), fill=dark)
    d.line((12, 6, 12, 11), fill=dark)
    dithered(img, (4, 7, 11, 10), base, rng, 0.25, 8)
    d.point((6, 8), light)
    d.point((9, 9), light)
    return img


def tex_nugget(name, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    for y in range(8, 12):
        for x in range(6, 11):
            d.point((x, y), base)
    d.point((7, 8), light)
    d.point((8, 8), base)
    d.line((6, 11, 10, 11), fill=dark)
    d.point((10, 9), dark)
    return img


def tex_dust(name, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    rng = rng_for(name)
    for cx, cy, r in ((5, 10, 3), (10, 9, 3), (8, 12, 3)):
        for y in range(cy - r, cy + r + 1):
            for x in range(cx - r, cx + r + 1):
                if (x - cx) ** 2 + (y - cy) ** 2 <= r * r and rng.random() < 0.92:
                    d.point((x, y), base if rng.random() < 0.7 else (light if rng.random() < 0.6 else dark))
    return img


def tex_plate(name, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    d.rectangle((2, 3, 13, 12), fill=base, outline=dark)
    d.line((3, 4, 12, 4), fill=light)
    d.line((3, 4, 3, 11), fill=light)
    rng = rng_for(name)
    dithered(img, (4, 5, 12, 11), base, rng, 0.2, 6)
    rivets(img, (2, 3, 14, 13), dark)
    return img


def tex_rod(name, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    d.rectangle((6, 2, 9, 14), fill=base, outline=dark)
    d.line((7, 2, 7, 14), fill=light)
    d.rectangle((6, 2, 9, 4), fill=light)
    d.line((6, 4, 9, 4), fill=dark)
    return img


def tex_gem(name, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    d.polygon([(8, 2), (13, 8), (8, 14), (3, 8)], fill=base, outline=dark)
    d.line((8, 3, 8, 13), fill=light)
    d.line((4, 8, 12, 8), fill=light)
    d.point((8, 2), (255, 255, 255))
    return img


def tex_block(name, pal, stripes=False):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img((0, 0, 0, 255))
    d = ImageDraw.Draw(img)
    d.rectangle((0, 0, 15, 15), fill=base)
    rng = rng_for(name)
    dithered(img, (0, 0, 16, 16), base, rng, 0.35, 9)
    bevel(img, (0, 0, 16, 16), light, dark)
    for (cx, cy) in ((3, 3), (12, 3), (3, 12), (12, 12)):
        d.point((cx, cy), light)
        d.point((cx + 1, cy + 1), dark)
    if stripes:
        hazard_stripes(img, 13, 15)
    return img


def tex_ore(name, ore_pal, stone_pal):
    base, light, dark = (rgb(c) for c in PAL[ore_pal])
    sb, sl, sd = (rgb(c) for c in PAL[stone_pal])
    img = new_img((0, 0, 0, 255))
    d = ImageDraw.Draw(img)
    rng = rng_for(name)
    d.rectangle((0, 0, 15, 15), fill=sb)
    dithered(img, (0, 0, 16, 16), sb, rng, 0.5, 14)
    for _ in range(7):
        cx, cy = rng.randint(2, 13), rng.randint(2, 13)
        for dx, dy in ((0, 0), (1, 0), (0, 1), (1, 1), (2, 1), (1, 2)):
            x, y = cx + dx, cy + dy
            if 0 <= x < 16 and 0 <= y < 16:
                d.point((x, y), base if rng.random() < 0.7 else light)
        d.point((cx, cy + 2), dark)
    return img


def tex_machine(name, variant, pal, accent="BRASS"):
    base, light, dark = (rgb(c) for c in PAL[pal])
    ab, al, ad = (rgb(c) for c in PAL[accent])
    img = new_img((0, 0, 0, 255))
    d = ImageDraw.Draw(img)
    rng = rng_for(name + variant)
    d.rectangle((0, 0, 15, 15), fill=base)
    dithered(img, (0, 0, 16, 16), base, rng, 0.3, 8)
    d.rectangle((0, 0, 15, 15), outline=dark)
    d.line((0, 0, 15, 0), fill=light)

    if variant == "side":
        d.rectangle((2, 3, 13, 10), fill=shade(base, -12), outline=dark)
        for y in (5, 7, 9):
            d.line((3, y, 12, y), fill=dark)
        d.line((2, 11, 13, 11), fill=ab)
        hazard_stripes(img, 13, 15)
    elif variant == "top":
        d.ellipse((3, 3, 12, 12), fill=al, outline=ad)
        d.ellipse((6, 6, 9, 9), fill=dark)
        d.point((7, 5), light)
        d.rectangle((0, 0, 15, 1), fill=ab)
    elif variant == "front":
        d.rectangle((3, 2, 12, 9), fill=ab, outline=ad)
        d.rectangle((4, 3, 11, 8), fill=rgb("GLASS"))
        d.line((5, 5, 10, 5), fill=shade(rgb("GLASS"), 30))
        d.rectangle((3, 11, 12, 14), fill=dark)
        d.rectangle((4, 12, 6, 13), fill=(180, 60, 50))
        d.rectangle((7, 12, 9, 13), fill=(90, 170, 90))
    elif variant == "reactor":
        d.rectangle((1, 1, 14, 14), fill=shade(base, -8), outline=dark)
        for y in range(3, 14, 3):
            d.line((2, y, 13, y), fill=dark)
        d.rectangle((5, 5, 10, 10), fill=accent == "BRASS" and ab or al, outline=ad)
        d.point((7, 7), light)
        hazard_stripes(img, 0, 1)
    elif variant == "hazard":
        hazard_stripes(img, 4, 11)
        d.rectangle((0, 0, 15, 3), fill=base, outline=dark)
        d.rectangle((0, 12, 15, 15), fill=base, outline=dark)
    return img


def tex_casing(name, pal, accent=None):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img((0, 0, 0, 255))
    d = ImageDraw.Draw(img)
    rng = rng_for(name)
    d.rectangle((0, 0, 15, 15), fill=base)
    dithered(img, (1, 1, 15, 15), base, rng, 0.28, 8)
    bevel(img, (0, 0, 16, 16), light, dark)
    d.rectangle((2, 2, 13, 13), outline=dark)
    rivets(img, (2, 2, 14, 14), light, 1)
    if accent:
        ab, al, ad = (rgb(c) for c in PAL[accent])
        d.line((2, 7, 13, 7), fill=ab)
        d.line((2, 8, 13, 8), fill=ad)
    return img


def tex_fluid(name, pal, flow=False):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img((0, 0, 0, 255))
    d = ImageDraw.Draw(img)
    rng = rng_for(name + ("flow" if flow else "still"))
    d.rectangle((0, 0, 15, 15), fill=base)
    if flow:
        for y in range(16):
            for x in range(16):
                if (x + y * 3) % 7 < 2:
                    d.point((x, y), light)
                elif (x * 2 + y) % 9 < 2:
                    d.point((x, y), dark)
    else:
        dithered(img, (0, 0, 16, 16), base, rng, 0.5, 14)
        for _ in range(6):
            x, y = rng.randint(0, 14), rng.randint(0, 15)
            d.line((x, y, x + 1, y), fill=light)
    return img


def tex_gui():
    img = Image.new("RGBA", (176, 166), (198, 198, 198, 255))
    d = ImageDraw.Draw(img)
    body = (58, 63, 66, 255)
    panel = (36, 40, 42, 255)
    edge_l = (86, 92, 96, 255)
    edge_d = (24, 26, 28, 255)
    d.rectangle((0, 0, 175, 165), fill=body)
    d.rectangle((0, 0, 175, 0), fill=edge_l)
    d.line((0, 0, 0, 165), fill=edge_l)
    d.line((0, 165, 175, 165), fill=edge_d)
    d.line((175, 0, 175, 165), fill=edge_d)
    # inner panel
    d.rectangle((7, 17, 168, 158), fill=panel, outline=edge_d)
    # title strip
    d.rectangle((7, 4, 168, 15), fill=(232, 197, 58, 255))
    return img


def tex_slot():
    img = Image.new("RGBA", (18, 18), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rectangle((0, 0, 17, 17), fill=(139, 139, 139, 255))
    d.line((0, 0, 17, 0), fill=(55, 55, 55, 255))
    d.line((0, 0, 0, 17), fill=(55, 55, 55, 255))
    d.line((0, 17, 17, 17), fill=(255, 255, 255, 255))
    d.line((17, 0, 17, 17), fill=(255, 255, 255, 255))
    return img


def tex_armor_layer(part_pal="OLIVE"):
    """64x32 armor sheet with both layers drawn (helmet/chest on layer 1, legs/boots on layer 2)."""
    base, light, dark = (rgb(c) for c in PAL[part_pal])
    img = Image.new("RGBA", (64, 32), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    # layer 1: head (0,0,32,16) + body (16,16)
    for box in ((0, 0, 31, 15), (16, 16, 39, 31)):
        d.rectangle(box, fill=base)
        bevel(img, box, light, dark)
    # layer 2
    for box in ((0, 16, 15, 31), (0, 0, 15, 15)):
        d.rectangle(box, fill=shade(base, -10))
    d.rectangle((40, 16, 63, 31), fill=base)
    bevel(img, (40, 16, 63, 31), light, dark)
    hazard_stripes(img, 29, 31, 1)
    # visor / chest emblem
    d.rectangle((20, 20, 35, 24), fill=rgb("GLASS"))
    d.rectangle((8, 4, 23, 8), fill=rgb("GLASS"))
    d.rectangle((26, 26, 29, 29), fill=(232, 197, 58))
    return img


# ---------------------------------------------------------------------------
# writers
# ---------------------------------------------------------------------------

_written = []


def write_json(path, obj):
    full = os.path.join(ROOT, path)
    os.makedirs(os.path.dirname(full), exist_ok=True)
    text = json.dumps(obj, indent=2, ensure_ascii=False) + "\n"
    old = None
    if os.path.exists(full):
        with open(full, encoding="utf-8") as fh:
            old = fh.read()
    if old != text:
        with open(full, "w", encoding="utf-8") as fh:
            fh.write(text)
        _written.append(path)


def write_png(path, img):
    full = os.path.join(ROOT, path)
    os.makedirs(os.path.dirname(full), exist_ok=True)
    img.save(full)


def item_texture(name, img):
    write_png(f"src/main/resources/assets/{NS}/textures/item/{name}.png", img)


def block_texture(name, img):
    write_png(f"src/main/resources/assets/{NS}/textures/block/{name}.png", img)


def fluid_texture(name, img):
    write_png(f"src/main/resources/assets/{NS}/textures/block/fluid/{name}.png", img)


def item_model(name, texture=None, parent="minecraft:item/generated"):
    texture = texture or name
    write_json(f"src/main/resources/assets/{NS}/models/item/{name}.json", {
        "parent": parent,
        "textures": {"layer0": f"{NS}:item/{texture}"},
    })


def block_model_all(name):
    write_json(f"src/main/resources/assets/{NS}/models/block/{name}.json", {
        "parent": "minecraft:block/cube_all",
        "textures": {"all": f"{NS}:block/{name}"},
    })
    write_json(f"src/main/resources/assets/{NS}/models/item/{name}.json",
               {"parent": f"{NS}:block/{name}"})


def blockstate_simple(name):
    write_json(f"src/main/resources/assets/{NS}/blockstates/{name}.json",
               {"variants": {"": {"model": f"{NS}:block/{name}"}}})


def blockstate_facing(name):
    variants = {}
    for facing, y in (("north", 0), ("east", 90), ("south", 180), ("west", 270)):
        variants[f"facing={facing}"] = {"model": f"{NS}:block/{name}", "y": y}
    write_json(f"src/main/resources/assets/{NS}/blockstates/{name}.json", {"variants": variants})


def blockstate_axis(name):
    write_json(f"src/main/resources/assets/{NS}/blockstates/{name}.json", {
        "variants": {
            "axis=x": {"model": f"{NS}:block/{name}", "x": 90, "y": 90},
            "axis=y": {"model": f"{NS}:block/{name}"},
            "axis=z": {"model": f"{NS}:block/{name}", "x": 90},
        }
    })


def machine_model(name, top=True, front=True, side=True):
    """Oriented machine model: front face is north."""
    tex = {}
    if top:
        tex["up"] = f"{NS}:block/{name}_top"
    if front:
        tex["north"] = f"{NS}:block/{name}_front"
    if side:
        tex["east"] = f"{NS}:block/{name}_side"
        tex["west"] = f"{NS}:block/{name}_side"
    tex.setdefault("south", f"{NS}:block/{name}_side")
    tex["down"] = f"{NS}:block/{name}_top"
    tex["particle"] = f"{NS}:block/{name}_side"
    write_json(f"src/main/resources/assets/{NS}/models/block/{name}.json", {
        "parent": "minecraft:block/cube",
        "textures": tex,
    })
    write_json(f"src/main/resources/assets/{NS}/models/item/{name}.json",
               {"parent": f"{NS}:block/{name}"})


def loot_simple(name, block_name=None):
    block_name = block_name or name
    write_json(f"src/main/resources/data/{NS}/loot_table/blocks/{name}.json", {
        "type": "minecraft:block",
        "pools": [{
            "rolls": 1,
            "bonus_rolls": 0,
            "entries": [{"type": "minecraft:item", "name": f"{NS}:{block_name}"}],
            "conditions": [{"condition": "minecraft:survives_explosion"}],
        }],
    })


def loot_ore(name, drop, count=1, fortune=False):
    entry = {"type": "minecraft:item", "name": f"{NS}:{drop}"}
    if fortune:
        entry["functions"] = [
            {"function": "minecraft:apply_bonus", "enchantment": "minecraft:fortune",
             "formula": "minecraft:ore_drops"},
            {"function": "minecraft:explosion_decay"},
        ]
    write_json(f"src/main/resources/data/{NS}/loot_table/blocks/{name}.json", {
        "type": "minecraft:block",
        "pools": [{
            "rolls": 1,
            "bonus_rolls": 0,
            "entries": [entry],
            "conditions": [{"condition": "minecraft:survives_explosion"}],
        }],
    })


# ---------------------------------------------------------------------------
# content definition
# ---------------------------------------------------------------------------

# simple items: name -> (kind, palette)
ITEMS = {
    # phase 1 - structural materials
    "steel_ingot": ("ingot", "STEEL"),
    "steel_nugget": ("nugget", "STEEL"),
    "steel_plate": ("plate", "STEEL"),
    "lead_ingot": ("ingot", "LEAD"),
    "lead_nugget": ("nugget", "LEAD"),
    "lead_plate": ("plate", "LEAD"),
    "lead_dust": ("dust", "LEAD"),
    "graphite_dust": ("dust", "GRAPHITE"),
    "graphite_rod": ("rod", "GRAPHITE"),
    "fluorite_crystal": ("gem", "FLUORITE"),
    "fluorite_dust": ("dust", "FLUORITE"),
    "sulfur_dust": ("dust", "SULFUR"),
    # phase 2 - uranium chemistry
    "uranium_powder": ("dust", "URANIUM"),
    "uranium_ingot": ("ingot", "URANIUM"),
    "uranium_nugget": ("nugget", "URANIUM"),
    "yellowcake": ("dust", "YELLOWCAKE"),
    "depleted_uranium_powder": ("dust", "LEAD"),
    "depleted_uranium_ingot": ("ingot", "LEAD"),
    "technetium_99_powder": ("dust", "TC99"),
    # phase 4 - plutonium
    "plutonium_239_powder": ("dust", "PLUTONIUM"),
    "plutonium_239_ingot": ("ingot", "PLUTONIUM"),
    "rtg_pellet": ("nugget", "PLUTONIUM"),
    # phase 5 - endgame
    "desh_ingot": ("ingot", "DESH"),
    "desh_nugget": ("nugget", "DESH"),
    "schrabidium_crystal": ("gem", "SCHRAB"),
    "schrabidium_ingot": ("ingot", "SCHRAB"),
    "schrabidium_nugget": ("nugget", "SCHRAB"),
    # fuel / consumables
    "uranium_fuel_rod": ("rod", "URANIUM"),
    "enriched_uranium_fuel_rod": ("rod", "SCHRAB"),
    "plutonium_fuel_rod": ("rod", "PLUTONIUM"),
    "mox_fuel_rod": ("rod", "DESH"),
    "depleted_fuel_rod": ("rod", "LEAD"),
    "tritium_cell": ("rod", "FLUORITE"),
    "radioactive_waste": ("dust", "SCHRAB"),
    # tools
    "geiger_counter": ("device", "GUNMETAL"),
    "rad_away": ("vial", "FLUORITE"),
    "explosive_charge": ("plate", "SULFUR"),
}

# block items handled through block definitions
BLOCKS_STORAGE = {
    "steel_block": "STEEL",
    "lead_block": "LEAD",
    "uranium_block": "URANIUM",
    "graphite_block": "GRAPHITE",
    "fluorite_block": "FLUORITE",
    "sulfur_block": "SULFUR",
    "desh_block": "DESH",
    "schrabidium_block": "SCHRAB",
}

ORES = {
    "uranium_ore": ("URANIUM", "STONE"),
    "deepslate_uranium_ore": ("URANIUM", "DEEPSLATE"),
    "fluorite_ore": ("FLUORITE", "STONE"),
    "deepslate_fluorite_ore": ("FLUORITE", "DEEPSLATE"),
    "sulfur_ore": ("SULFUR", "STONE"),
    "deepslate_sulfur_ore": ("SULFUR", "DEEPSLATE"),
    "lead_ore": ("LEAD", "STONE"),
    "deepslate_lead_ore": ("LEAD", "DEEPSLATE"),
}

CASINGS = {
    "steel_casing": ("STEEL", None),
    "lead_lined_casing": ("LEAD", "GUNMETAL"),
    "hazard_casing": ("GUNMETAL", "HAZARD"),
    "reactor_casing": ("OLIVE", "BRASS"),
    "rbmk_casing": ("GRAPHITE", "GUNMETAL"),
}

MACHINES = {
    # name: (variant, palette, accent, blockstate kind)
    "kinetic_centrifuge": ("side", "OLIVE", "BRASS", "facing"),
    # GasCentrifugeBlock is a plain KineticBlock (vertical shaft) and has no facing property
    "gas_centrifuge": ("top", "GUNMETAL", "BRASS", "simple"),
    "steam_turbine": ("side", "STEEL", "COPPER", "facing"),
    "rtg": ("reactor", "GUNMETAL", "SCHRAB", "simple"),
    "zirnox": ("reactor", "OLIVE", "BRASS", "facing"),
    "chicago_pile_controller": ("front", "OLIVE", "BRASS", "facing"),
    "graphite_moderator": (None, "GRAPHITE", None, "simple"),
    "control_rod": ("side", "STEEL", "GRAPHITE", "simple"),
    "rbmk_controller": ("front", "GRAPHITE", "SULFUR", "facing"),
    "rbmk_fuel_channel": ("reactor", "GRAPHITE", "URANIUM", "simple"),
    "rbmk_control_rod": ("side", "GRAPHITE", "STEEL", "simple"),
    "waste_barrel": ("hazard", "OLIVE", "HAZARD", "simple"),
    "decontamination_shower": ("side", "STEEL", "FLUORITE", "facing"),
    "reactor_alarm": ("front", "HAZARD", "GUNMETAL", "facing"),
    "nuke_mk1": ("hazard", "OLIVE", "HAZARD", "simple"),
    "nuke_mk2": ("reactor", "OLIVE", "HAZARD", "simple"),
    "custom_nuke_fission": ("hazard", "STEEL", "HAZARD", "simple"),
    "custom_nuke_thermonuclear": ("hazard", "STEEL", "FLUORITE", "simple"),
    "custom_nuke_schrabidium": ("hazard", "STEEL", "SCHRAB", "simple"),
}

FLUIDS = {
    "sulfuric_acid": "SULFUR",
    "uf6": "FLUORITE",
    "uf6_enriched": "SCHRAB",
    "uf6_depleted": "LEAD",
    "puf6": "PLUTONIUM",
    "heavy_water": "GLASS",
    "tritium": "FLUORITE",
    "steam": "WHITE",
    "dense_steam": "WHITE",
    "superheated_steam": "WHITE",
}

# non-bucket fluids (gases / steam)
# keep in sync with the bucket flag in ModFluids.FluidSet: tritium does have a bucket
NO_BUCKET = {"steam", "dense_steam", "superheated_steam", "uf6", "uf6_enriched",
             "uf6_depleted", "puf6"}


def special_item_texture(name, kind, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    if kind == "device":
        d.rectangle((3, 2, 12, 14), fill=base, outline=dark)
        d.rectangle((4, 3, 11, 7), fill=(30, 40, 34))
        d.line((5, 5, 9, 5), fill=rgb("SCHRAB"))
        d.rectangle((5, 9, 7, 12), fill=rgb("BRASS"))
        d.rectangle((8, 9, 10, 11), fill=(180, 60, 50))
        d.point((11, 2), light)
        d.line((12, 1, 13, 0), fill=dark)
    elif kind == "vial":
        d.rectangle((5, 3, 10, 6), fill=rgb("WHITE"), outline=dark)
        d.rectangle((4, 6, 11, 13), fill=base, outline=dark)
        d.line((5, 7, 5, 12), fill=light)
        d.point((7, 9), light)
        d.point((9, 11), light)
        d.line((4, 13, 11, 13), fill=dark)
    return img


# ---------------------------------------------------------------------------
# asset generation
# ---------------------------------------------------------------------------

def gen_items():
    for name, (kind, pal) in ITEMS.items():
        if kind == "ingot":
            img = tex_ingot(name, pal)
        elif kind == "nugget":
            img = tex_nugget(name, pal)
        elif kind == "dust":
            img = tex_dust(name, pal)
        elif kind == "plate":
            img = tex_plate(name, pal)
        elif kind == "rod":
            img = tex_rod(name, pal)
        elif kind == "gem":
            img = tex_gem(name, pal)
        else:
            img = special_item_texture(name, kind, pal)
        item_texture(name, img)
        item_model(name)


def gen_blocks():
    for name, pal in BLOCKS_STORAGE.items():
        block_texture(name, tex_block(name, pal))
        block_model_all(name)
        blockstate_simple(name)
        loot_simple(name)

    for name, (ore_pal, stone_pal) in ORES.items():
        block_texture(name, tex_ore(name, ore_pal, stone_pal))
        block_model_all(name)
        blockstate_simple(name)

    for name, (pal, accent) in CASINGS.items():
        block_texture(name, tex_casing(name, pal, accent))
        block_model_all(name)
        blockstate_simple(name)
        loot_simple(name)

    for name, (variant, pal, accent, state) in MACHINES.items():
        if variant is not None:
            block_texture(f"{name}_side", tex_machine(name, "side", pal, accent or "BRASS"))
            block_texture(f"{name}_top", tex_machine(name, "top", pal, accent or "BRASS"))
            block_texture(f"{name}_front", tex_machine(name, variant if variant != "side" else "front",
                                                       pal, accent or "BRASS"))
            machine_model(name)
        else:
            block_texture(name, tex_block(name, pal))
            block_model_all(name)
        if state == "facing":
            blockstate_facing(name)
        elif state == "axis":
            blockstate_axis(name)
        else:
            blockstate_simple(name)
        loot_simple(name)


def gen_fluids():
    for name, pal in FLUIDS.items():
        fluid_texture(f"{name}_still", tex_fluid(name, pal, flow=False))
        fluid_texture(f"{name}_flow", tex_fluid(name, pal, flow=True))
        write_json(f"src/main/resources/assets/{NS}/blockstates/{name}.json",
                   {"variants": {"": {"model": "minecraft:block/water"}}})
        if name not in NO_BUCKET:
            item_texture(f"{name}_bucket", special_bucket_texture(name, pal))
            item_model(f"{name}_bucket")


def special_bucket_texture(name, pal):
    base, light, dark = (rgb(c) for c in PAL[pal])
    img = new_img()
    d = ImageDraw.Draw(img)
    d.polygon([(4, 3), (11, 3), (10, 13), (5, 13)], fill=rgb("STEEL"), outline=rgb("GUNMETAL"))
    d.polygon([(5, 5), (10, 5), (9, 8), (6, 8)], fill=base)
    d.line((5, 4, 10, 4), fill=rgb("STEEL"))
    d.line((4, 3, 11, 3), fill=rgb("WHITE"))
    return img


def gen_gui():
    write_png(f"src/main/resources/assets/{NS}/textures/gui/machine.png", tex_gui())
    write_png(f"src/main/resources/assets/{NS}/textures/gui/slot.png", tex_slot())
    write_png(f"src/main/resources/assets/{NS}/textures/models/armor/hazmat_layer_1.png", tex_armor_layer("OLIVE"))
    write_png(f"src/main/resources/assets/{NS}/textures/models/armor/hazmat_layer_2.png", tex_armor_layer("OLIVE"))
    for piece in ("helmet", "chestplate", "leggings", "boots"):
        name = f"hazmat_{piece}"
        item_texture(name, special_armor_texture(piece))
        item_model(name)
    write_json(f"src/main/resources/assets/{NS}/models/item/hazmat_helmet.json", {
        "parent": "minecraft:item/generated",
        "textures": {"layer0": f"{NS}:item/hazmat_helmet"},
    })


def special_armor_texture(piece):
    base, light, dark = (rgb(c) for c in PAL["OLIVE"])
    img = new_img()
    d = ImageDraw.Draw(img)
    if piece == "helmet":
        d.rectangle((3, 3, 12, 11), fill=base, outline=dark)
        d.rectangle((4, 5, 11, 8), fill=rgb("GLASS"))
        d.line((4, 3, 11, 3), fill=light)
    elif piece == "chestplate":
        d.rectangle((3, 2, 12, 12), fill=base, outline=dark)
        d.rectangle((5, 5, 10, 9), fill=rgb("BRASS"))
        d.line((3, 2, 12, 2), fill=light)
        hazard_stripes(img, 12, 14)
    elif piece == "leggings":
        d.rectangle((3, 2, 12, 13), fill=base, outline=dark)
        d.line((7, 3, 7, 12), fill=dark)
        d.line((3, 2, 12, 2), fill=light)
    else:
        d.rectangle((3, 7, 7, 13), fill=base, outline=dark)
        d.rectangle((8, 7, 12, 13), fill=base, outline=dark)
        d.line((3, 7, 7, 7), fill=light)
        d.line((8, 7, 12, 7), fill=light)
    return img


def main():
    gen_items()
    gen_blocks()
    gen_fluids()
    gen_gui()
    print(f"wrote {len(_written)} files")
    for p in _written[:40]:
        print("  ", p)


if __name__ == "__main__":
    main()
