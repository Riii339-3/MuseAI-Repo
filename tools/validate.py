#!/usr/bin/env python3
"""Static consistency check for Create Nuclear Tech.

Cross-references the Java registration code with the resources on disk so that
typos in ids, missing models, missing lang keys and dangling tag/recipe
references are caught in seconds instead of after a full Gradle build.

Run:  python3 tools/validate.py        (exit code 1 on errors)
"""
from __future__ import annotations

import json
import pathlib
import re
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
JAVA = ROOT / "src/main/java/io/github/riiimc/createnucleartech"
RES = ROOT / "src/main/resources"
ASSETS = RES / "assets/createnucleartech"
DATA = RES / "data/createnucleartech"
NS = "createnucleartech"

errors: list[str] = []
warnings: list[str] = []


def err(msg: str) -> None:
    errors.append(msg)


def warn(msg: str) -> None:
    warnings.append(msg)


def read(path: pathlib.Path) -> str:
    try:
        return path.read_text(encoding="utf-8")
    except FileNotFoundError:
        err(f"missing file: {path.relative_to(ROOT)}")
        return ""


# ---------------------------------------------------------------- java side
HELPERS = {
    "metal", "ore", "casing", "machine", "simple", "item", "blockItem", "armor",
    "fluid", "bucket", "register", "storage", "registerBlock", "block",
}


def java_ids(filename: str) -> set[str]:
    src = read(JAVA / filename)
    ids: set[str] = set()
    # BLOCKS.register("name" / ITEMS.register("name" / FLUIDS.register("name"
    ids.update(re.findall(r'\.register\(\s*"([a-z0-9_]+)"', src))
    # helper("name", ...)
    for helper in HELPERS:
        ids.update(re.findall(rf'\b{helper}\(\s*"([a-z0-9_]+)"', src))
    return ids


block_ids = java_ids("registry/ModBlocks.java")
item_ids = java_ids("registry/ModItems.java")
fluid_src = read(JAVA / "registry/ModFluids.java")
fluid_ids = set(re.findall(r'FluidSet\(\s*"([a-z0-9_]+)"', fluid_src))
# FluidSet(name, tint, density, viscosity, bucket) - the last flag tells us whether a bucket exists
for name, flag in re.findall(
        r'FluidSet\(\s*"([a-z0-9_]+)"\s*,\s*0x[0-9A-Fa-f]+\s*,\s*-?\d+\s*,\s*\d+\s*,\s*(true|false)\s*\)',
        fluid_src):
    if flag == "true":
        item_ids.add(f"{name}_bucket")
    else:
        item_ids.discard(f"{name}_bucket")
fluid_ids |= set(re.findall(r'\bfluid\(\s*"([a-z0-9_]+)"', fluid_src))
# every fluid also registers a LiquidBlock with the same id -> it reuses the vanilla water
# model, so it only needs a blockstate (checked separately) and a block.* lang key
fluid_block_ids = set(fluid_ids)

# ignore state property strings that leaked into the helper scan
for noise in {"north", "south", "east", "west", "up", "down", "facing", "axis", "powered", "lit"}:
    block_ids.discard(noise)
    item_ids.discard(noise)

if not block_ids:
    err("could not extract any block ids from ModBlocks.java")
if not item_ids:
    err("could not extract any item ids from ModItems.java")

# ------------------------------------------------------------ asset checks
def check_assets() -> None:
    for b in sorted(block_ids - fluid_block_ids):
        if not (ASSETS / f"blockstates/{b}.json").exists():
            err(f"block {b}: missing blockstates/{b}.json")
        if not (ASSETS / f"models/block/{b}.json").exists():
            err(f"block {b}: missing models/block/{b}.json")
    for i in sorted(item_ids):
        if not (ASSETS / f"models/item/{i}.json").exists():
            err(f"item {i}: missing models/item/{i}.json")

    # every model parent / texture reference must resolve
    models_dir = ASSETS / "models"
    for model_file in models_dir.rglob("*.json"):
        try:
            model = json.loads(model_file.read_text(encoding="utf-8"))
        except json.JSONDecodeError as e:
            err(f"{model_file.relative_to(ROOT)}: invalid json ({e})")
            continue
        parent = model.get("parent")
        if parent and parent.startswith(f"{NS}:"):
            rel = parent.split(":", 1)[1].replace("/", "/")
            if not (models_dir / f"{rel}.json").exists():
                err(f"{model_file.relative_to(ROOT)}: missing parent model {parent}")
        elif parent is None:
            pass
        for key, value in (model.get("textures") or {}).items():
            if not value.startswith(f"{NS}:") and not value.startswith("minecraft:"):
                err(f"{model_file.relative_to(ROOT)}: texture {key}={value} has no namespace")
            if value.startswith(f"{NS}:"):
                tex = value.split(":", 1)[1]
                if not (ASSETS / f"textures/{tex}.png").exists():
                    err(f"{model_file.relative_to(ROOT)}: missing texture {value}")


def check_blockstates() -> None:
    for bs in (ASSETS / "blockstates").glob("*.json"):
        name = bs.stem
        try:
            data = json.loads(bs.read_text(encoding="utf-8"))
        except json.JSONDecodeError as e:
            err(f"blockstates/{name}.json: invalid json ({e})")
            continue
        if name not in block_ids and name not in fluid_block_ids:
            err(f"blockstates/{name}.json: no such registered block")
        text = json.dumps(data)
        for ref in re.findall(rf'"{NS}:block/([a-z0-9_/]+)"', text):
            if not (ASSETS / f"models/block/{ref}.json").exists():
                err(f"blockstates/{name}.json: missing model block/{ref}")


# -------------------------------------------------------------- data checks
def load_json(path: pathlib.Path) -> dict | None:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e:
        err(f"{path.relative_to(ROOT)}: invalid json ({e})")
        return None


def collect_ids(obj, key_names: set[str], out: list[str]) -> None:
    """Recursively collect string values stored under keys such as id/item/fluid/tag."""
    if isinstance(obj, dict):
        for k, v in obj.items():
            if k in key_names and isinstance(v, str):
                out.append(v)
            else:
                collect_ids(v, key_names, out)
    elif isinstance(obj, list):
        for v in obj:
            collect_ids(v, key_names, out)


def existing_tag_ids() -> set[str]:
    tags = set()
    for base in (DATA / "tags", RES / "data/minecraft/tags"):
        if not base.exists():
            continue
        for f in base.rglob("*.json"):
            rel = f.relative_to(base).with_suffix("")
            ns = NS if base.parts[-2] == "data" else "minecraft"
            tags.add(f"{ns}:{'/'.join(rel.parts)}")
    return tags


def class_for_block(block):
    """Finds the Java class instantiated for a block id in ModBlocks (nested classes -> outer file)."""
    src = read(JAVA / "registry/ModBlocks.java")
    patterns = [
        '"' + block + r'"[^\n]*?\b([A-Z][A-Za-z0-9_]*(?:\.[A-Z][A-Za-z0-9_]*)?)\s*::\s*new',
        '"' + block + r'"[\s\S]{0,300}?new\s+([A-Z][A-Za-z0-9_]*(?:\.[A-Z][A-Za-z0-9_]*)?)\s*\(',
    ]
    for pattern in patterns:
        m = re.search(pattern, src)
        if m:
            return m.group(1).split(".")[0]
    return None


FACING_BASES = {"HorizontalKineticBlock", "FacingMachineBlock", "HorizontalDirectionalBlock",
                "RotatedPillarKineticBlock", "DirectionalBlock"}


def check_blockstate_properties() -> None:
    for bs in (ASSETS / "blockstates").glob("*.json"):
        data = load_json_text(bs)
        if data is None:
            continue
        text = json.dumps(data.get("variants") or {})
        if "facing=" not in text:
            continue
        name = bs.stem
        cls = class_for_block(name)
        if cls is None:
            warn(f"blockstates/{name}.json: could not determine the block class")
            continue
        sources = [f for f in JAVA.rglob(f"{cls}.java")]
        if not sources:
            warn(f"blockstates/{name}.json: class {cls} not found")
            continue
        src = sources[0].read_text(encoding="utf-8")
        has_facing = "FACING" in src or any(base in src for base in FACING_BASES)
        if not has_facing:
            err(f"blockstates/{name}.json uses facing= variants but {cls} has no facing property")


def load_json_text(path: pathlib.Path) -> dict | None:
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except json.JSONDecodeError as e:
        err(f"{path.relative_to(ROOT)}: invalid json ({e})")
        return None


def check_data() -> None:
    known_items = item_ids | block_ids | fluid_block_ids
    tags = existing_tag_ids()

    def check_ref(ref: str, where: str) -> None:
        if ref.startswith("#"):
            tag = ref[1:]
            if ":" not in tag:
                tag = f"minecraft:{tag}"
            if tag.startswith(f"{NS}:") and tag not in tags:
                err(f"{where}: reference to missing tag #{tag}")
            return
        if ":" not in ref:
            return  # vanilla shorthand ("stone")
        ns, path = ref.split(":", 1)
        if ns != NS:
            return  # vanilla/modded ids are validated at runtime
        ident = path.split("[")[0]
        if ident in known_items or ident in block_ids or ident in fluid_ids:
            return
        if ident in item_ids or f"{ident}" in block_ids:
            return
        err(f"{where}: unknown {NS} id '{ident}'")

    id_keys = {"id", "item", "items", "fluid", "tag", "result", "catalyst", "transitional_item"}

    for f in DATA.rglob("*.json"):
        data = load_json(f)
        if data is None:
            continue
        rel = f.relative_to(DATA)
        refs: list[str] = []
        collect_ids(data, id_keys, refs)
        for ref in refs:
            check_ref(ref, str(rel))

        # loot tables: blocks should drop themselves
        if rel.parts[0] == "loot_table" and len(rel.parts) == 3:
            block = rel.stem
            if block not in block_ids:
                err(f"{rel}: loot table for unknown block '{block}'")
            drops = json.dumps(data)
            if f"{NS}:{block}" not in drops and "minecraft:air" not in drops:
                warn(f"{rel}: does not drop {NS}:{block}")

        # recipes: the result of a crafting recipe must exist
        if rel.parts[0] == "recipe":
            kind = rel.parts[1]
            known_kinds = {
                "crafting", "smelting", "blasting", "smoking", "stonecutting",
                "crushing", "mixing", "compacting", "pressing", "cutting",
                "deploying", "filling", "emptying", "sequenced_assembly",
                "mechanical_crafting", "splashing", "haunting", "item_application",
                "sandpaper_polishing", "copper_depositing",
            }
            if kind not in known_kinds:
                err(f"{rel}: unknown recipe folder '{kind}'")
            # the file has to live in the folder that matches its type, otherwise the id is wrong
            expected = {
                "create:crushing": "crushing", "create:mixing": "mixing",
                "create:compacting": "compacting", "create:pressing": "pressing",
                "create:sequenced_assembly": "sequenced_assembly",
                "create:mechanical_crafting": "mechanical_crafting",
                "minecraft:smelting": "smelting", "minecraft:blasting": "blasting",
                "minecraft:crafting_shaped": "crafting", "minecraft:crafting_shapeless": "crafting",
            }.get(str(data.get("type")))
            if expected and kind != expected:
                err(f"{rel}: {data.get('type')} recipes belong in recipe/{expected}/")
            if "type" not in data:
                err(f"{rel}: recipe without type")
            if "create:" in str(data.get("type", "")) and "ingredients" not in data and kind == "mixing":
                pass

    # lang coverage
    for lang in ("en_us", "ja_jp"):
        path = ASSETS / f"lang/{lang}.json"
        data = load_json(path) or {}
        for i in sorted(item_ids):
            if i in block_ids:
                continue  # block items are described by block.* keys
            if f"item.{NS}.{i}" not in data:
                err(f"lang/{lang}.json: missing item.{NS}.{i}")
        for b in sorted(block_ids | fluid_block_ids):
            if f"block.{NS}.{b}" not in data:
                err(f"lang/{lang}.json: missing block.{NS}.{b}")
        for fl in sorted(fluid_ids):
            if f"fluid.{NS}.{fl}" not in data and f"fluid_type.{NS}.{fl}" not in data:
                warn(f"lang/{lang}.json: missing fluid.{NS}.{fl}")


def check_lang_keys_used_in_code() -> None:
    keys = set()
    for f in JAVA.rglob("*.java"):
        src = f.read_text(encoding="utf-8")
        keys.update(re.findall(r'Component\.translatable\(\s*"([a-z0-9_.]+)"', src))
        keys.update(re.findall(r'translatable\(\s*"([a-z0-9_.]+)"', src))
    for lang in ("en_us", "ja_jp"):
        data = load_json(ASSETS / f"lang/{lang}.json") or {}
        for key in sorted(keys):
            if key.endswith(".") or key.count(".") < 2:
                continue
            if key not in data:
                warn(f"lang/{lang}.json: code uses missing key '{key}'")



# ------------------------------------------------------------ recipe shapes
CREATE_TYPES = {
    "crushing", "milling", "cutting", "sawing", "mixing", "compacting", "pressing",
    "deploying", "filling", "emptying", "draining", "spouting", "splashing",
    "haunting", "item_application", "sandpaper_polishing", "copper_depositing",
    "sequenced_assembly", "mechanical_crafting", "basin", "polishing",
}

REQUIRED_KEYS = {
    "create:crushing": {"ingredients", "results", "processing_time"},
    "create:mixing": {"ingredients", "results"},
    "create:compacting": {"ingredients", "results"},
    "create:pressing": {"ingredients", "results"},
    "create:sequenced_assembly": {"ingredient", "results", "sequence", "transitional_item"},
    "create:mechanical_crafting": {"pattern", "key", "result"},
    "minecraft:crafting_shaped": {"pattern", "key", "result"},
    "minecraft:crafting_shapeless": {"ingredients", "result"},
    "minecraft:smelting": {"ingredient", "result", "experience", "cookingtime"},
    "minecraft:blasting": {"ingredient", "result", "experience", "cookingtime"},
}


def check_pattern(data: dict, where: str) -> None:
    pattern = data.get("pattern") or []
    key = data.get("key") or {}
    lengths = {len(row) for row in pattern}
    if len(lengths) > 1:
        err(f"{where}: pattern rows have different lengths {sorted(lengths)}")
    for row in pattern:
        for char in row:
            if char != " " and char not in key:
                err(f"{where}: pattern uses '{char}' which is not defined in key")


def check_ingredient_list(items, where: str) -> None:
    if not isinstance(items, list) or not items:
        err(f"{where}: ingredients must be a non-empty list")
        return
    for ingredient in items:
        if not isinstance(ingredient, dict):
            err(f"{where}: ingredient {ingredient!r} is not an object")
            continue
        if ingredient.get("type") == "neoforge:single":
            if "fluid" not in ingredient or "amount" not in ingredient:
                err(f"{where}: fluid ingredient needs fluid + amount")
        elif not ({"item", "tag", "type"} & set(ingredient)):
            err(f"{where}: ingredient {ingredient} has neither item nor tag")


def check_result_list(results, where: str) -> None:
    if not isinstance(results, list) or not results:
        err(f"{where}: results must be a non-empty list")
        return
    for result in results:
        if not isinstance(result, dict) or "id" not in result:
            err(f"{where}: result {result!r} has no id")


def check_recipes() -> None:
    for f in (DATA / "recipe").rglob("*.json"):
        data = load_json(f)
        if data is None:
            continue
        rel = f.relative_to(DATA)
        where = str(rel)
        kind = data.get("type")
        if not isinstance(kind, str):
            err(f"{where}: missing recipe type")
            continue
        required = REQUIRED_KEYS.get(kind)
        if required:
            missing = required - set(data)
            if missing:
                err(f"{where}: {kind} is missing {sorted(missing)}")
        if kind.startswith("create:"):
            short = kind.split(":", 1)[1]
            if short not in CREATE_TYPES:
                err(f"{where}: unknown create recipe type {kind}")
        if "pattern" in data:
            check_pattern(data, where)
        if kind in {"create:crushing", "create:mixing", "create:compacting", "create:pressing",
                    "create:sequenced_assembly"}:
            if kind != "create:sequenced_assembly":
                check_ingredient_list(data.get("ingredients"), where)
            check_result_list(data.get("results"), where)
        if kind == "create:sequenced_assembly":
            sequence = data.get("sequence") or []
            if len(sequence) < 1:
                err(f"{where}: sequenced assembly has an empty sequence")
            for step in sequence:
                if not isinstance(step, dict) or "type" not in step:
                    err(f"{where}: sequence step without type")
                    continue
                step_type = step["type"]
                if step_type.startswith("create:"):
                    if step_type.split(":", 1)[1] not in CREATE_TYPES:
                        err(f"{where}: unknown sequence step type {step_type}")
                check_ingredient_list(step.get("ingredients"), f"{where} step {step_type}")
            if "transitional_item" not in data:
                err(f"{where}: missing transitional_item")
        if kind in {"minecraft:crafting_shaped", "create:mechanical_crafting"}:
            if "result" not in data:
                err(f"{where}: missing result")
        if kind in {"minecraft:smelting", "minecraft:blasting"}:
            if not isinstance(data.get("cookingtime"), int):
                err(f"{where}: cookingtime must be an integer")
            if not isinstance(data.get("experience"), (int, float)):
                err(f"{where}: experience must be a number")


def check_block_entities() -> None:
    be_src = read(JAVA / "registry/ModBlockEntities.java")
    be_blocks = set(re.findall(r"ModBlocks\.([A-Z0-9_]+)::get", be_src))
    block_src = read(JAVA / "registry/ModBlocks.java")
    declared = set(re.findall(r"public static final DeferredHolder<Block, [^>]+> ([A-Z0-9_]+)\s*=", block_src))
    machine_like = set()
    for m in re.finditer(r"public static final DeferredHolder<Block, [^>]+> ([A-Z0-9_]+)\s*=\s*\n?\s*(?:machine|register)\(", block_src):
        machine_like.add(m.group(1))
    missing = machine_like - be_blocks
    if missing:
        warn("machine blocks without a block entity: " + ", ".join(sorted(missing)))
    unknown = be_blocks - declared
    if unknown:
        err("ModBlockEntities references unknown blocks: " + ", ".join(sorted(unknown)))


def check_java_init_order() -> None:
    """Static field lists must be declared before any initializer that populates them."""
    for f in JAVA.rglob("*.java"):
        src = f.read_text(encoding="utf-8")
        for m in re.finditer(
            r"(?:public |private |protected )?static final (?:List|Map|Set)<[^>]+> (\w+)\s*=\s*new", src
        ):
            name = m.group(1)
            decl_pos = m.start()
            # a helper that fills the collection must not be declared before it is used
            for usage in re.finditer(rf"\b{name}\.add\(", src):
                if usage.start() < decl_pos:
                    # the add happens inside a method body: only a problem if that method is
                    # called from a field initializer above the declaration
                    prefix = src[:decl_pos]
                    call = re.search(rf"\b\w+\(\s*[^;]*\)\s*;", prefix)
                    if call and name in src[:decl_pos]:
                        err(
                            f"{f.relative_to(ROOT)}: static list '{name}' is populated by an "
                            f"initializer declared above it (field init order)"
                        )
                    break


def main() -> int:
    if not JAVA.exists():
        print(f"error: {JAVA} not found")
        return 2
    check_assets()
    check_blockstates()
    check_data()
    check_recipes()
    check_blockstate_properties()
    check_lang_keys_used_in_code()
    check_block_entities()
    check_java_init_order()

    print(f"blocks={len(block_ids)} items={len(item_ids)} fluids={len(fluid_ids)}")
    for w in warnings:
        print(f"WARN  {w}")
    for e in errors:
        print(f"ERROR {e}")
    print(f"\n{len(errors)} error(s), {len(warnings)} warning(s)")
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
