#!/usr/bin/env python3
"""
Create Nuclear Tech - data generator.

Emits recipes (Create standard JSON types + vanilla), block/item tags, ore worldgen and the
en_us / ja_jp language files. Every id used here is also registered in the Java content classes.

    python3 tools/gen_data.py
"""

from __future__ import annotations

import json
import os

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NS = "createnucleartech"
DATA = os.path.join(ROOT, "src/main/resources/data")
ASSETS = os.path.join(ROOT, "src/main/resources/assets")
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


def recipe(name, obj, kind="crafting"):
    write_json(f"src/main/resources/data/{NS}/recipe/{kind}/{name}.json", obj)


def ours(name):
    return f"{NS}:{name}"


# ---------------------------------------------------------------------------
# content lists (single source of truth for tags / lang)
# ---------------------------------------------------------------------------

STORAGE_BLOCKS = ["steel_block", "lead_block", "uranium_block", "graphite_block", "fluorite_block",
                  "sulfur_block", "desh_block", "schrabidium_block"]

ORES = {
    "uranium": ("uranium_ore", "deepslate_uranium_ore"),
    "fluorite": ("fluorite_ore", "deepslate_fluorite_ore"),
    "sulfur": ("sulfur_ore", "deepslate_sulfur_ore"),
    "lead": ("lead_ore", "deepslate_lead_ore"),
}

CASINGS = ["steel_casing", "lead_lined_casing", "hazard_casing", "reactor_casing", "rbmk_casing"]

MACHINES = ["kinetic_centrifuge", "gas_centrifuge", "steam_turbine", "rtg", "zirnox",
            "chicago_pile_controller", "graphite_moderator", "control_rod", "rbmk_controller",
            "rbmk_fuel_channel", "rbmk_control_rod", "waste_barrel", "decontamination_shower",
            "reactor_alarm", "nuke_mk1", "nuke_mk2", "custom_nuke_fission",
            "custom_nuke_thermonuclear", "custom_nuke_schrabidium"]

BUCKETS = ["sulfuric_acid_bucket", "heavy_water_bucket", "tritium_bucket"]

ITEMS = [
    "steel_ingot", "steel_nugget", "steel_plate", "lead_ingot", "lead_nugget", "lead_plate",
    "lead_dust", "graphite_dust", "graphite_rod", "fluorite_crystal", "fluorite_dust", "sulfur_dust",
    "uranium_powder", "uranium_ingot", "uranium_nugget", "yellowcake", "depleted_uranium_powder",
    "depleted_uranium_ingot", "technetium_99_powder", "plutonium_239_powder", "plutonium_239_ingot",
    "rtg_pellet", "desh_ingot", "desh_nugget", "schrabidium_crystal", "schrabidium_ingot",
    "schrabidium_nugget", "uranium_fuel_rod", "enriched_uranium_fuel_rod", "plutonium_fuel_rod",
    "mox_fuel_rod", "depleted_fuel_rod", "tritium_cell", "radioactive_waste", "geiger_counter",
    "rad_away", "explosive_charge", "hazmat_helmet", "hazmat_chestplate", "hazmat_leggings",
    "hazmat_boots",
]

FLUID_BLOCKS_TAG = ["sulfuric_acid", "heavy_water", "tritium"]

# ---------------------------------------------------------------------------
# loot a second time for ores (drop the block itself so the crusher can eat it)
# ---------------------------------------------------------------------------

def gen_loot():
    for ore, (stone, deepslate) in ORES.items():
        for block in (stone, deepslate):
            write_json(f"src/main/resources/data/{NS}/loot_table/blocks/{block}.json", {
                "type": "minecraft:block",
                "pools": [{
                    "rolls": 1,
                    "bonus_rolls": 0,
                    "entries": [{
                        "type": "minecraft:item",
                        "name": ours(block),
                        "functions": [
                            {"function": "minecraft:apply_bonus", "enchantment": "minecraft:fortune",
                             "formula": "minecraft:ore_drops"},
                            {"function": "minecraft:explosion_decay"},
                        ],
                    }],
                }],
            })
    # fluid blocks and machines
    for block in ["waste_barrel", "decontamination_shower", "reactor_alarm", "zirnox",
                  "kinetic_centrifuge", "gas_centrifuge", "steam_turbine", "rtg",
                  "chicago_pile_controller", "rbmk_controller"]:
        write_json(f"src/main/resources/data/{NS}/loot_table/blocks/{block}.json", {
            "type": "minecraft:block",
            "pools": [{
                "rolls": 1,
                "bonus_rolls": 0,
                "entries": [{"type": "minecraft:item", "name": ours(block)}],
                "conditions": [{"condition": "minecraft:survives_explosion"}],
            }],
        })
    for block in ["graphite_moderator", "control_rod", "rbmk_fuel_channel", "rbmk_control_rod",
                  "nuke_mk1", "nuke_mk2", "custom_nuke_fission", "custom_nuke_thermonuclear",
                  "custom_nuke_schrabidium"]:
        write_json(f"src/main/resources/data/{NS}/loot_table/blocks/{block}.json", {
            "type": "minecraft:block",
            "pools": [{
                "rolls": 1,
                "bonus_rolls": 0,
                "entries": [{"type": "minecraft:item", "name": ours(block)}],
                "conditions": [{"condition": "minecraft:survives_explosion"}],
            }],
        })


# ---------------------------------------------------------------------------
# tags
# ---------------------------------------------------------------------------

ALL_BLOCKS = STORAGE_BLOCKS + CASINGS + MACHINES + [b for pair in ORES.values() for b in pair]
NEEDS_STONE = STORAGE_BLOCKS + CASINGS + MACHINES + [b for pair in ORES.values() for b in pair]
NEEDS_IRON = ["schrabidium_block", "desh_block", "rbmk_controller", "rbmk_fuel_channel",
              "rbmk_control_rod", "chicago_pile_controller", "control_rod"]


def gen_tags():
    write_json("src/main/resources/data/minecraft/tags/block/mineable/pickaxe.json",
               {"replace": False, "values": [ours(b) for b in ALL_BLOCKS]})
    write_json("src/main/resources/data/minecraft/tags/block/needs_stone_tool.json",
               {"replace": False, "values": [ours(b) for b in NEEDS_STONE]})
    write_json("src/main/resources/data/minecraft/tags/block/needs_iron_tool.json",
               {"replace": False, "values": [ours(b) for b in NEEDS_IRON]})

    for ore, pair in ORES.items():
        write_json(f"src/main/resources/data/c/tags/block/ores/{ore}.json",
                   {"replace": False, "values": [ours(b) for b in pair]})
        write_json(f"src/main/resources/data/c/tags/item/ores/{ore}.json",
                   {"replace": False, "values": [ours(b) for b in pair]})

    item_groups = {
        "ingots/steel": ["steel_ingot"],
        "ingots/lead": ["lead_ingot"],
        "ingots/uranium": ["uranium_ingot"],
        "ingots/plutonium": ["plutonium_239_ingot"],
        "ingots/desh": ["desh_ingot"],
        "ingots/schrabidium": ["schrabidium_ingot"],
        "nuggets/steel": ["steel_nugget"],
        "nuggets/lead": ["lead_nugget"],
        "nuggets/uranium": ["uranium_nugget"],
        "nuggets/desh": ["desh_nugget"],
        "nuggets/schrabidium": ["schrabidium_nugget"],
        "plates/steel": ["steel_plate"],
        "plates/lead": ["lead_plate"],
        "dusts/uranium": ["uranium_powder"],
        "dusts/lead": ["lead_dust"],
        "dusts/sulfur": ["sulfur_dust"],
        "dusts/graphite": ["graphite_dust"],
        "dusts/fluorite": ["fluorite_dust"],
        "dusts/plutonium": ["plutonium_239_powder"],
        "storage_blocks/steel": ["steel_block"],
        "storage_blocks/lead": ["lead_block"],
        "storage_blocks/uranium": ["uranium_block"],
        "storage_blocks/graphite": ["graphite_block"],
    }
    for tag, members in item_groups.items():
        write_json(f"src/main/resources/data/c/tags/item/{tag}.json",
                   {"replace": False, "values": [ours(m) for m in members]})

    # convenience tags used by our own recipes
    write_json(f"src/main/resources/data/{NS}/tags/item/fuel_rods.json", {
        "replace": False,
        "values": [ours("uranium_fuel_rod"), ours("enriched_uranium_fuel_rod"),
                   ours("plutonium_fuel_rod"), ours("mox_fuel_rod"), ours("tritium_cell")],
    })
    write_json(f"src/main/resources/data/{NS}/tags/block/reactor_casings.json", {
        "replace": False,
        "values": [ours("reactor_casing"), ours("rbmk_casing"), ours("steel_casing")],
    })


# ---------------------------------------------------------------------------
# worldgen
# ---------------------------------------------------------------------------

ORE_GEN = {
    # name: (count, size, min_y, max_y)
    "uranium": (5, 5, -56, 24),
    "fluorite": (7, 7, -32, 48),
    "sulfur": (7, 9, -16, 80),
    "lead": (8, 8, -48, 48),
}


def gen_worldgen():
    for name, (count, size, min_y, max_y) in ORE_GEN.items():
        stone, deepslate = ORES[name]
        write_json(f"src/main/resources/data/{NS}/worldgen/configured_feature/{name}_ore.json", {
            "type": "minecraft:ore",
            "config": {
                "size": size,
                "discard_chance_on_air_exposure": 0.0,
                "targets": [
                    {"target": {"predicate_type": "minecraft:tag_match",
                                "tag": "minecraft:stone_ore_replaceables"},
                     "state": {"Name": ours(stone)}},
                    {"target": {"predicate_type": "minecraft:tag_match",
                                "tag": "minecraft:deepslate_ore_replaceables"},
                     "state": {"Name": ours(deepslate)}},
                ],
            },
        })
        write_json(f"src/main/resources/data/{NS}/worldgen/placed_feature/{name}_ore.json", {
            "feature": ours(f"{name}_ore"),
            "placement": [
                {"type": "minecraft:count", "count": count},
                {"type": "minecraft:in_square"},
                {"type": "minecraft:height_range",
                 "height": {"type": "minecraft:trapezoid",
                            "min_inclusive": {"absolute": min_y},
                            "max_inclusive": {"absolute": max_y}}},
                {"type": "minecraft:biome"},
            ],
        })
        write_json(f"src/main/resources/data/{NS}/neoforge/biome_modifier/add_{name}_ore.json", {
            "type": "neoforge:add_features",
            "biomes": "#minecraft:is_overworld",
            "features": ours(f"{name}_ore"),
            "step": "underground_ores",
        })


# ---------------------------------------------------------------------------
# recipes
# ---------------------------------------------------------------------------

def item(name, count=1):
    entry = {"id": ours(name)}
    if count > 1:
        entry["count"] = count
    return entry


def ing(tag):
    return {"tag": tag}


def fluid(name, amount):
    return {"type": "neoforge:single", "amount": amount, "fluid": name}



def shaped(name, pattern, key, result, count=1, category="misc"):
    recipe(name, {
        "type": "minecraft:crafting_shaped",
        "category": category,
        "pattern": pattern,
        "key": key,
        "result": item(result, count),
    })


def shapeless(name, ingredients, result, count=1):
    recipe(name, {
        "type": "minecraft:crafting_shapeless",
        "category": "misc",
        "ingredients": ingredients,
        "result": item(result, count),
    })


def smelting(name, ingredient, result, xp=0.4, time=200):
    recipe(name, {
        "type": "minecraft:smelting",
        "category": "misc",
        "ingredient": ingredient,
        "result": item(result),
        "experience": xp,
        "cookingtime": time,
    }, kind="smelting")


def blasting(name, ingredient, result, xp=0.4, time=100):
    recipe(name, {
        "type": "minecraft:blasting",
        "category": "misc",
        "ingredient": ingredient,
        "result": item(result),
        "experience": xp,
        "cookingtime": time,
    }, kind="blasting")


def crushing(name, ingredient, results, time=250):
    recipe(name, {
        "type": "create:crushing",
        "ingredients": [ingredient],
        "results": results,
        "processing_time": time,
    }, kind="crushing")


def mixing(name, ingredients, results, heat=None, time=200):
    obj = {
        "type": "create:mixing",
        "ingredients": ingredients,
        "results": results,
        "processing_time": time,
    }
    if heat:
        obj["heat_requirement"] = heat
    recipe(name, obj, kind="mixing")


def compacting(name, ingredients, results, heat=None):
    obj = {
        "type": "create:compacting",
        "ingredients": ingredients,
        "results": results,
    }
    if heat:
        obj["heat_requirement"] = heat
    recipe(name, obj, kind="compacting")


def pressing(name, ingredient, result):
    recipe(name, {
        "type": "create:pressing",
        "ingredients": [ingredient],
        "results": [result],
    }, kind="pressing")


def mechanical(name, pattern, key, result, count=1):
    recipe(name, {
        "type": "create:mechanical_crafting",
        "accept_mirrored": False,
        "category": "misc",
        "key": key,
        "pattern": pattern,
        "result": item(result, count),
    }, kind="mechanical_crafting")


def sequenced(name, ingredient, loops, results, sequence, transitional):
    recipe(name, {
        "type": "create:sequenced_assembly",
        "ingredient": ingredient,
        "loops": loops,
        "results": results,
        "sequence": sequence,
        "transitional_item": {"id": ours(transitional)},
    }, kind="sequenced_assembly")


def gen_recipes():
    steel = ing("c:ingots/steel")
    lead = ing("c:ingots/lead")
    plate_steel = ing("c:plates/steel")
    plate_lead = ing("c:plates/lead")

    # --- storage blocks ---------------------------------------------------
    for block, ingot in [("steel_block", "steel_ingot"), ("lead_block", "lead_ingot"),
                         ("uranium_block", "uranium_ingot"), ("desh_block", "desh_ingot"),
                         ("schrabidium_block", "schrabidium_ingot")]:
        shapeless(f"{ingot}_from_block", [{"item": ours(block)}], ingot, 9)
        shaped(f"{block}_from_ingots", ["III", "III", "III"], {"I": {"item": ours(ingot)}}, block)
    for block, item_name in [("fluorite_block", "fluorite_crystal"), ("sulfur_block", "sulfur_dust")]:
        shapeless(f"{item_name}_from_block", [{"item": ours(block)}], item_name, 9)
        shaped(f"{block}_from_items", ["III", "III", "III"], {"I": {"item": ours(item_name)}}, block)

    for metal in ["steel", "lead", "uranium", "desh", "schrabidium"]:
        shapeless(f"{metal}_ingot_from_nuggets", [{"item": ours(f"{metal}_nugget")}] * 9, f"{metal}_ingot")
        shapeless(f"{metal}_nugget", [{"item": ours(f"{metal}_ingot")}], f"{metal}_nugget", 9)

    # --- plates (Create press) --------------------------------------------
    pressing("steel_plate", steel, item("steel_plate"))
    pressing("lead_plate", lead, item("lead_plate"))
    pressing("graphite_rod", {"item": ours("graphite_dust")}, item("graphite_rod"))

    # --- phase 1: steel / graphite ----------------------------------------
    mixing("steel_ingot", [{"item": "minecraft:iron_ingot"}, {"item": "minecraft:coal"}],
           [item("steel_ingot")], heat="heated")
    compacting("graphite_dust", [{"item": "minecraft:coal"}, {"item": "minecraft:coal"},
                                 {"item": "minecraft:coal"}], [item("graphite_dust", 2)],
               heat="superheated")
    compacting("graphite_block", [{"item": ours("graphite_dust")}] * 9, [item("graphite_block")],
               heat="superheated")

    # --- ore crushing ------------------------------------------------------
    crushing("uranium_ore", {"item": ours("uranium_ore")},
             [item("uranium_powder", 2), {"chance": 0.25, "id": ours("uranium_powder")}], 300)
    crushing("deepslate_uranium_ore", {"item": ours("deepslate_uranium_ore")},
             [item("uranium_powder", 2), {"chance": 0.25, "id": ours("uranium_powder")}], 300)
    crushing("fluorite_ore", {"item": ours("fluorite_ore")},
             [item("fluorite_dust", 2), {"chance": 0.2, "id": ours("fluorite_crystal")}], 250)
    crushing("deepslate_fluorite_ore", {"item": ours("deepslate_fluorite_ore")},
             [item("fluorite_dust", 2), {"chance": 0.2, "id": ours("fluorite_crystal")}], 250)
    crushing("sulfur_ore", {"item": ours("sulfur_ore")},
             [item("sulfur_dust", 3)], 250)
    crushing("deepslate_sulfur_ore", {"item": ours("deepslate_sulfur_ore")},
             [item("sulfur_dust", 3)], 250)
    crushing("lead_ore", {"item": ours("lead_ore")},
             [item("lead_dust", 2)], 250)
    crushing("deepslate_lead_ore", {"item": ours("deepslate_lead_ore")},
             [item("lead_dust", 2)], 250)
    crushing("fluorite_crystal", {"item": ours("fluorite_crystal")},
             [item("fluorite_dust", 2)], 200)
    crushing("schrabidium_crystal", {"item": ours("schrabidium_crystal")},
             [item("schrabidium_nugget", 9)], 300)

    # --- smelting ----------------------------------------------------------
    smelting("uranium_ingot", {"item": ours("uranium_powder")}, "uranium_ingot", 0.6)
    blasting("uranium_ingot_blasting", {"item": ours("uranium_powder")}, "uranium_ingot", 0.6, 100)
    smelting("lead_ingot", {"item": ours("lead_dust")}, "lead_ingot")
    blasting("lead_ingot_blasting", {"item": ours("lead_dust")}, "lead_ingot", 0.4, 100)
    smelting("depleted_uranium_ingot", {"item": ours("depleted_uranium_powder")},
             "depleted_uranium_ingot", 0.6)
    smelting("plutonium_239_ingot", {"item": ours("plutonium_239_powder")}, "plutonium_239_ingot", 0.8)

    # --- phase 2: chemistry ------------------------------------------------
    mixing("sulfuric_acid", [{"item": ours("sulfur_dust")}, fluid("minecraft:water", 1000)],
           [{"amount": 1000, "id": ours("sulfuric_acid")}], heat="heated", time=150)
    mixing("yellowcake", [{"item": ours("uranium_powder")}, {"item": ours("uranium_powder")},
                          fluid(ours("sulfuric_acid"), 500)],
           [item("yellowcake")], heat="heated", time=200)
    mixing("uf6", [{"item": ours("yellowcake")}, {"item": ours("fluorite_dust")},
                   fluid(ours("sulfuric_acid"), 500)],
           [{"amount": 1000, "id": ours("uf6")}], heat="superheated", time=300)
    mixing("puf6", [{"item": ours("plutonium_239_powder")}, {"item": ours("fluorite_dust")},
                    fluid(ours("sulfuric_acid"), 500)],
           [{"amount": 500, "id": ours("puf6")}], heat="superheated", time=300)
    mixing("heavy_water", [fluid("minecraft:water", 1000), fluid(ours("sulfuric_acid"), 100)],
           [{"amount": 200, "id": ours("heavy_water")}], heat="heated", time=400)

    # --- phase 3: fuel rods ------------------------------------------------
    mechanical("uranium_fuel_rod", [
        " S ",
        "SGS",
        " S ",
    ], {
        "S": plate_steel,
        "G": {"item": ours("uranium_ingot")},
    }, "uranium_fuel_rod")
    sequenced("enriched_uranium_fuel_rod", {"item": ours("uranium_fuel_rod")}, 3,
              [item("enriched_uranium_fuel_rod"), item("enriched_uranium_fuel_rod")],
              [
                  {"type": "create:pressing",
                   "ingredients": [{"item": ours("uranium_fuel_rod")}],
                   "results": [item("uranium_fuel_rod")]},
                  {"type": "create:deploying",
                   "ingredients": [{"item": ours("uranium_fuel_rod")},
                                   {"item": ours("fluorite_dust")}],
                   "results": [item("uranium_fuel_rod")]},
              ], "uranium_fuel_rod")
    mechanical("plutonium_fuel_rod", [
        " S ",
        "SPS",
        " S ",
    ], {"S": plate_steel, "P": {"item": ours("plutonium_239_ingot")}}, "plutonium_fuel_rod")
    mechanical("mox_fuel_rod", [
        " S ",
        "SMS",
        " S ",
    ], {"S": plate_steel, "M": {"item": ours("plutonium_239_powder")}}, "mox_fuel_rod")
    mechanical("rtg_pellet", [
        " L ",
        "LPL",
        " L ",
    ], {"L": plate_lead, "P": {"item": ours("plutonium_239_powder")}}, "rtg_pellet", 2)
    mechanical("tritium_cell", [
        " S ",
        "SGS",
        " S ",
    ], {"S": plate_steel, "G": {"item": ours("graphite_rod")}}, "tritium_cell")

    # --- casings -----------------------------------------------------------
    shaped("steel_casing", ["PP", "PP"], {"P": plate_steel}, "steel_casing", 2)
    shaped("lead_lined_casing", ["LL", "LC"], {"L": plate_lead, "C": {"item": ours("steel_casing")}},
           "lead_lined_casing")
    shaped("hazard_casing", ["PP", "PY"], {"P": plate_steel, "Y": {"item": "minecraft:yellow_dye"}},
           "hazard_casing")
    shaped("reactor_casing", ["LL", "LC"], {"L": plate_lead, "C": {"item": ours("steel_casing")}},
           "reactor_casing")
    shaped("rbmk_casing", ["GG", "GC"], {"G": {"item": ours("graphite_block")},
                                          "C": {"item": ours("steel_casing")}}, "rbmk_casing", 2)

    # --- machines ----------------------------------------------------------
    mechanical("kinetic_centrifuge", [
        " S ",
        "SCS",
        " S ",
    ], {"S": plate_steel, "C": {"item": ours("steel_casing")}}, "kinetic_centrifuge")
    mechanical("gas_centrifuge", [
        " P ",
        "SCS",
        " P ",
    ], {"S": plate_steel, "C": {"item": "create:fluid_pipe"},
        "P": {"item": "create:shaft"}}, "gas_centrifuge")
    mechanical("steam_turbine", [
        "PPP",
        "SCS",
        "PPP",
    ], {"P": plate_steel, "S": {"item": "create:shaft"},
        "C": {"item": "minecraft:copper_block"}}, "steam_turbine")
    mechanical("rtg", [
        " L ",
        "LRL",
        " L ",
    ], {"L": plate_lead, "R": {"item": ours("rtg_pellet")}}, "rtg")
    mechanical("zirnox", [
        "LCL",
        "CPC",
        "LCL",
    ], {"L": plate_lead, "C": {"item": ours("reactor_casing")},
        "P": {"item": "create:fluid_pipe"}}, "zirnox")
    mechanical("chicago_pile_controller", [
        "GCG",
        "CPC",
        "GCG",
    ], {"G": {"item": ours("graphite_block")}, "C": {"item": ours("reactor_casing")},
        "P": {"item": "create:precision_mechanism"}}, "chicago_pile_controller")
    mechanical("rbmk_controller", [
        "RCR",
        "CPC",
        "RCR",
    ], {"R": {"item": ours("rbmk_casing")}, "C": {"item": ours("reactor_casing")},
        "P": {"item": "create:precision_mechanism"}}, "rbmk_controller")
    shaped("graphite_moderator", ["GG", "GG"], {"G": {"item": ours("graphite_block")}},
           "graphite_moderator", 8)
    shaped("control_rod", [" S ", " R ", " S "], {"S": plate_steel,
                                                  "R": {"item": ours("graphite_rod")}}, "control_rod", 2)
    shaped("rbmk_fuel_channel", ["RGR", "GCG", "RGR"],
           {"R": {"item": ours("rbmk_casing")}, "G": {"item": ours("graphite_block")},
            "C": {"item": ours("steel_casing")}}, "rbmk_fuel_channel", 2)
    shaped("rbmk_control_rod", [" R ", "RGR", " R "],
           {"R": {"item": ours("rbmk_casing")}, "G": {"item": ours("graphite_rod")}},
           "rbmk_control_rod", 2)
    shaped("waste_barrel", ["LHL", "L L", "LLL"],
           {"L": plate_lead, "H": {"item": ours("hazard_casing")}}, "waste_barrel")
    shaped("decontamination_shower", ["P P", "PCP", "P P"],
           {"P": plate_steel, "C": {"item": "create:fluid_pipe"}}, "decontamination_shower")
    shaped("reactor_alarm", [" P ", "PNP", " R "],
           {"P": plate_steel, "N": {"item": "minecraft:note_block"},
            "R": {"item": "minecraft:redstone"}}, "reactor_alarm")

    # --- tools -------------------------------------------------------------
    shaped("geiger_counter", ["P", "G", "R"], {"P": plate_steel, "G": {"item": "minecraft:glass_pane"},
                                               "R": {"item": "minecraft:redstone"}}, "geiger_counter")
    shaped("rad_away", ["F", "B"], {"F": {"item": ours("fluorite_crystal")},
                                     "B": {"item": "minecraft:glass_bottle"}}, "rad_away", 2)
    shaped("explosive_charge", ["S", "G", "P"], {"S": {"item": ours("sulfur_dust")},
                                                  "G": {"item": "minecraft:gunpowder"},
                                                  "P": plate_steel}, "explosive_charge", 2)

    # hazmat suit
    shaped("hazmat_helmet", ["PPP", "PGP"], {"P": plate_lead, "G": {"item": "minecraft:glass"}},
           "hazmat_helmet")
    shaped("hazmat_chestplate", ["P P", "PPP", "PPP"], {"P": plate_lead}, "hazmat_chestplate")
    shaped("hazmat_leggings", ["PPP", "P P", "P P"], {"P": plate_lead}, "hazmat_leggings")
    shaped("hazmat_boots", ["P P", "P P"], {"P": plate_lead}, "hazmat_boots")

    # --- ordnance ----------------------------------------------------------
    mechanical("nuke_mk1", [
        "  E  ",
        "EEEEE",
        "ECSCE",
        "EEEEE",
        "  E  ",
    ], {"E": {"item": ours("explosive_charge")}, "C": {"item": ours("enriched_uranium_fuel_rod")},
        "S": {"item": ours("steel_casing")}}, "nuke_mk1")
    mechanical("nuke_mk2", [
        " EEE ",
        "EPPPE",
        "EPSPE",
        "EPPPE",
        " EEE ",
    ], {"E": {"item": ours("explosive_charge")}, "P": {"item": ours("plutonium_239_ingot")},
        "S": {"item": ours("steel_casing")}}, "nuke_mk2")
    mechanical("custom_nuke_fission", [
        "EEE",
        "ECE",
        "EEE",
    ], {"E": {"item": ours("explosive_charge")}, "C": {"item": ours("nuke_mk2")}},
        "custom_nuke_fission")
    mechanical("custom_nuke_thermonuclear", [
        "ETE",
        "TCT",
        "ETE",
    ], {"E": {"item": ours("explosive_charge")}, "T": {"item": ours("tritium_cell")},
        "C": {"item": ours("custom_nuke_fission")}}, "custom_nuke_thermonuclear")
    mechanical("custom_nuke_schrabidium", [
        "SSS",
        "SCS",
        "SSS",
    ], {"S": {"item": ours("schrabidium_ingot")},
        "C": {"item": ours("custom_nuke_thermonuclear")}}, "custom_nuke_schrabidium")


# ---------------------------------------------------------------------------
# language
# ---------------------------------------------------------------------------

EN = {
    # blocks
    "steel_block": "Block of Steel", "lead_block": "Block of Lead", "uranium_block": "Block of Uranium",
    "graphite_block": "Block of Graphite", "fluorite_block": "Block of Fluorite",
    "sulfur_block": "Block of Sulfur", "desh_block": "Block of Desh",
    "schrabidium_block": "Block of Schrabidium",
    "uranium_ore": "Uranium Ore", "deepslate_uranium_ore": "Deepslate Uranium Ore",
    "fluorite_ore": "Fluorite Ore", "deepslate_fluorite_ore": "Deepslate Fluorite Ore",
    "sulfur_ore": "Sulfur Ore", "deepslate_sulfur_ore": "Deepslate Sulfur Ore",
    "lead_ore": "Lead Ore", "deepslate_lead_ore": "Deepslate Lead Ore",
    "steel_casing": "Steel Casing", "lead_lined_casing": "Lead-Lined Casing",
    "hazard_casing": "Hazard Casing", "reactor_casing": "Reactor Casing",
    "rbmk_casing": "RBMK Casing",
    "kinetic_centrifuge": "Kinetic Centrifuge", "gas_centrifuge": "Gas Centrifuge",
    "steam_turbine": "Steam Turbine", "rtg": "RTG",
    "zirnox": "ZIRNOX Reactor", "chicago_pile_controller": "Chicago Pile Controller",
    "graphite_moderator": "Graphite Moderator", "control_rod": "Control Rod",
    "rbmk_controller": "RBMK Controller", "rbmk_fuel_channel": "RBMK Fuel Channel",
    "rbmk_control_rod": "RBMK Control Rod", "waste_barrel": "Radioactive Waste Barrel",
    "decontamination_shower": "Decontamination Shower", "reactor_alarm": "Reactor Alarm",
    "nuke_mk1": "MK-I Fission Bomb", "nuke_mk2": "MK-II Implosion Bomb",
    "custom_nuke_fission": "Custom Nuke (Fission)",
    "custom_nuke_thermonuclear": "Custom Nuke (Thermonuclear)",
    "custom_nuke_schrabidium": "Custom Nuke (Schrabidium)",
    # items
    "steel_ingot": "Steel Ingot", "steel_nugget": "Steel Nugget", "steel_plate": "Steel Plate",
    "lead_ingot": "Lead Ingot", "lead_nugget": "Lead Nugget", "lead_plate": "Lead Plate",
    "lead_dust": "Lead Dust", "graphite_dust": "Graphite Dust", "graphite_rod": "Graphite Rod",
    "fluorite_crystal": "Fluorite Crystal", "fluorite_dust": "Fluorite Dust",
    "sulfur_dust": "Sulfur Dust", "uranium_powder": "Uranium Powder",
    "uranium_ingot": "Uranium Ingot", "uranium_nugget": "Uranium Nugget",
    "yellowcake": "Yellowcake", "depleted_uranium_powder": "Depleted Uranium Powder",
    "depleted_uranium_ingot": "Depleted Uranium Ingot",
    "technetium_99_powder": "Technetium-99 Powder",
    "plutonium_239_powder": "Plutonium-239 Powder",
    "plutonium_239_ingot": "Plutonium-239 Ingot", "rtg_pellet": "Pu-238 RTG Pellet",
    "desh_ingot": "Desh Ingot", "desh_nugget": "Desh Nugget",
    "schrabidium_crystal": "Schrabidium Crystal", "schrabidium_ingot": "Schrabidium Ingot",
    "schrabidium_nugget": "Schrabidium Nugget",
    "uranium_fuel_rod": "Natural Uranium Fuel Rod",
    "enriched_uranium_fuel_rod": "Enriched Uranium Fuel Rod",
    "plutonium_fuel_rod": "Plutonium Fuel Rod", "mox_fuel_rod": "MOX Fuel Rod",
    "depleted_fuel_rod": "Spent Fuel Rod", "tritium_cell": "Tritium Cell",
    "radioactive_waste": "Radioactive Waste",
    "geiger_counter": "Geiger Counter", "rad_away": "Rad-Away",
    "explosive_charge": "Explosive Charge",
    "hazmat_helmet": "Hazmat Helmet", "hazmat_chestplate": "Hazmat Chestplate",
    "hazmat_leggings": "Hazmat Leggings", "hazmat_boots": "Hazmat Boots",
    # fluids
    "sulfuric_acid": "Sulfuric Acid", "uf6": "Uranium Hexafluoride",
    "uf6_enriched": "Enriched UF6", "uf6_depleted": "Depleted UF6",
    "puf6": "Plutonium Hexafluoride", "heavy_water": "Heavy Water", "tritium": "Tritium",
    "steam": "Steam", "dense_steam": "Dense Steam", "superheated_steam": "Superheated Steam",
    "sulfuric_acid_bucket": "Sulfuric Acid Bucket", "heavy_water_bucket": "Heavy Water Bucket",
    "tritium_bucket": "Tritium Bucket",
}

JA = {
    "steel_block": "鋼ブロック", "lead_block": "鉛ブロック", "uranium_block": "ウランブロック",
    "graphite_block": "黒鉛ブロック", "fluorite_block": "蛍石ブロック",
    "sulfur_block": "硫黄ブロック", "desh_block": "デッシュブロック",
    "schrabidium_block": "シュラビジウムブロック",
    "uranium_ore": "ウラン鉱石", "deepslate_uranium_ore": "深層ウラン鉱石",
    "fluorite_ore": "蛍石鉱石", "deepslate_fluorite_ore": "深層蛍石鉱石",
    "sulfur_ore": "硫黄鉱石", "deepslate_sulfur_ore": "深層硫黄鉱石",
    "lead_ore": "鉛鉱石", "deepslate_lead_ore": "深層鉛鉱石",
    "steel_casing": "鋼のケーシング", "lead_lined_casing": "鉛張りケーシング",
    "hazard_casing": "ハザードケーシング", "reactor_casing": "原子炉ケーシング",
    "rbmk_casing": "RBMKケーシング",
    "kinetic_centrifuge": "動力遠心分離機", "gas_centrifuge": "ガス遠心分離機",
    "steam_turbine": "蒸気タービン", "rtg": "RTG (放射性同位体発電機)",
    "zirnox": "ZIRNOX炉", "chicago_pile_controller": "シカゴパイル制御盤",
    "graphite_moderator": "黒鉛減速材", "control_rod": "制御棒",
    "rbmk_controller": "RBMK制御盤", "rbmk_fuel_channel": "RBMK燃料チャンネル",
    "rbmk_control_rod": "RBMK制御棒", "waste_barrel": "放射性廃棄物バレル",
    "decontamination_shower": "除染シャワー", "reactor_alarm": "リアクターアラーム",
    "nuke_mk1": "MK-I 核爆弾", "nuke_mk2": "MK-II インプロージョン核爆弾",
    "custom_nuke_fission": "カスタムニューク (核分裂)",
    "custom_nuke_thermonuclear": "カスタムニューク (熱核)",
    "custom_nuke_schrabidium": "カスタムニューク (シュラビジウム)",
    "steel_ingot": "鋼のインゴット", "steel_nugget": "鋼のナゲット", "steel_plate": "鋼板",
    "lead_ingot": "鉛のインゴット", "lead_nugget": "鉛のナゲット", "lead_plate": "鉛板",
    "lead_dust": "鉛の粉", "graphite_dust": "黒鉛の粉", "graphite_rod": "黒鉛棒",
    "fluorite_crystal": "蛍石の結晶", "fluorite_dust": "蛍石の粉", "sulfur_dust": "硫黄の粉",
    "uranium_powder": "ウランの粉", "uranium_ingot": "ウランのインゴット",
    "uranium_nugget": "ウランのナゲット", "yellowcake": "イエローケーキ",
    "depleted_uranium_powder": "劣化ウランの粉", "depleted_uranium_ingot": "劣化ウランのインゴット",
    "technetium_99_powder": "テクネチウム-99の粉",
    "plutonium_239_powder": "プルトニウム-239の粉",
    "plutonium_239_ingot": "プルトニウム-239のインゴット", "rtg_pellet": "Pu-238 RTGペレット",
    "desh_ingot": "デッシュのインゴット", "desh_nugget": "デッシュのナゲット",
    "schrabidium_crystal": "シュラビジウム結晶", "schrabidium_ingot": "シュラビジウムのインゴット",
    "schrabidium_nugget": "シュラビジウムのナゲット",
    "uranium_fuel_rod": "天然ウラン燃料棒", "enriched_uranium_fuel_rod": "濃縮ウラン燃料棒",
    "plutonium_fuel_rod": "プルトニウム燃料棒", "mox_fuel_rod": "MOX燃料棒",
    "depleted_fuel_rod": "使用済み燃料棒", "tritium_cell": "三重水素セル",
    "radioactive_waste": "放射性廃棄物", "geiger_counter": "ガイガーカウンター",
    "rad_away": "ラッドアウェイ", "explosive_charge": "爆薬",
    "hazmat_helmet": "ハザードスーツのヘルメット", "hazmat_chestplate": "ハザードスーツの上着",
    "hazmat_leggings": "ハザードスーツのズボン", "hazmat_boots": "ハザードスーツのブーツ",
    "sulfuric_acid": "硫酸", "uf6": "六フッ化ウラン", "uf6_enriched": "濃縮UF6",
    "uf6_depleted": "劣化UF6", "puf6": "六フッ化プルトニウム", "heavy_water": "重水",
    "tritium": "三重水素", "steam": "蒸気", "dense_steam": "高密度蒸気",
    "superheated_steam": "過熱蒸気", "sulfuric_acid_bucket": "硫酸入りバケツ",
    "heavy_water_bucket": "重水入りバケツ", "tritium_bucket": "三重水素入りバケツ",
}

EXTRA_EN = {
    "itemGroup.createnucleartech.main": "Create Nuclear Tech",
    "item.createnucleartech.geiger_counter.readout": "Geiger: %s",
    "item.createnucleartech.rad_away.used": "Rad-Away administered - %s RAD remaining",
    "tooltip.createnucleartech.geiger_counter": "Right click to measure the local dose rate",
    "message.createnucleartech.radiation_warning": "Radiation sickness - %s RAD",
    "gui.createnucleartech.reactor.formed": "Core critical",
    "gui.createnucleartech.reactor.unformed": "Structure incomplete",
}

EXTRA_JA = {
    "itemGroup.createnucleartech.main": "Create Nuclear Tech",
    "item.createnucleartech.geiger_counter.readout": "ガイガー: %s",
    "item.createnucleartech.rad_away.used": "ラッドアウェイ投与 - 残存 %s RAD",
    "tooltip.createnucleartech.geiger_counter": "右クリックで周囲の線量率を測定",
    "message.createnucleartech.radiation_warning": "放射線障害 - %s RAD",
    "gui.createnucleartech.reactor.formed": "炉心臨界",
    "gui.createnucleartech.reactor.unformed": "構造が未完成",
}


def gen_lang():
    en = {"itemGroup.createnucleartech.main": "Create Nuclear Tech"}
    ja = {"itemGroup.createnucleartech.main": "Create Nuclear Tech"}
    for name in ITEMS + BUCKETS:
        en[f"item.{NS}.{name}"] = EN.get(name, name)
        ja[f"item.{NS}.{name}"] = JA.get(name, name)
    for name in ALL_BLOCKS:
        en[f"block.{NS}.{name}"] = EN.get(name, name)
        ja[f"block.{NS}.{name}"] = JA.get(name, name)
    for name in ["sulfuric_acid", "uf6", "uf6_enriched", "uf6_depleted", "puf6", "heavy_water",
                 "tritium", "steam", "dense_steam", "superheated_steam"]:
        en[f"fluid.{NS}.{name}"] = EN.get(name, name)
        ja[f"fluid.{NS}.{name}"] = JA.get(name, name)
        # the matching LiquidBlock needs a block.* key as well
        en[f"block.{NS}.{name}"] = EN.get(f"block_{name}", EN.get(name, name))
        ja[f"block.{NS}.{name}"] = JA.get(f"block_{name}", JA.get(name, name))
    en.update(EXTRA_EN)
    ja.update(EXTRA_JA)
    write_json(f"src/main/resources/assets/{NS}/lang/en_us.json", dict(sorted(en.items())))
    write_json(f"src/main/resources/assets/{NS}/lang/ja_jp.json", dict(sorted(ja.items())))


def main():
    gen_loot()
    gen_tags()
    gen_worldgen()
    gen_recipes()
    gen_lang()
    print(f"wrote {len(_written)} files")


if __name__ == "__main__":
    main()
