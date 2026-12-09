#!/usr/bin/env python3
"""Validate StyleForge model and loot YAML package references."""
from pathlib import Path
import sys
import yaml

root = Path(__file__).resolve().parents[1]
model_root = root / "src/main/resources/model"
shop_root = root / "src/main/resources/shop"
errors = []
suits = {}

for folder in sorted(p for p in model_root.iterdir() if p.is_dir()):
    model_path = folder / "model.yml"
    particles_path = folder / "particles.yml"
    if not model_path.is_file():
        errors.append(f"{folder.name}: model.yml missing")
        continue
    try:
        model = yaml.safe_load(model_path.read_text(encoding="utf-8")) or {}
        if not particles_path.is_file():
            errors.append(f"{folder.name}: particles.yml missing")
        else:
            yaml.safe_load(particles_path.read_text(encoding="utf-8"))
    except Exception as exc:
        errors.append(f"{folder.name}: invalid YAML: {exc}")
        continue
    if model.get("suit", {}).get("id") != folder.name:
        errors.append(f"{folder.name}: suit.id must match directory name")
    accessories = model.get("accessories", {}) or {}
    models = model.get("models", {}) or {}
    for accessory_id, accessory in accessories.items():
        part = accessory.get("part")
        model_key = accessory.get("model-key", (part or "").lower())
        section = models.get(model_key, {})
        nodes = section.get("nodes", [])
        if part not in {"HAT", "SHOULDER", "BACK"}:
            errors.append(f"{folder.name}:{accessory_id}: invalid part {part!r}")
        if not nodes:
            errors.append(f"{folder.name}:{accessory_id}: model-key {model_key!r} has no nodes")
        for idx, node in enumerate(nodes):
            if node.get("kind", "BLOCK") not in {"BLOCK", "ITEM"}:
                errors.append(f"{folder.name}:{accessory_id}: node {idx} kind must be BLOCK or ITEM")
            if not node.get("material"):
                errors.append(f"{folder.name}:{accessory_id}: node {idx} has no material")
    suits[folder.name] = set(accessories)

for shop_path in sorted(shop_root.glob("*.yml")):
    suit_id = shop_path.stem
    if suit_id not in suits:
        errors.append(f"shop/{shop_path.name}: matching model/{suit_id}/ package missing")
        continue
    try:
        data = yaml.safe_load(shop_path.read_text(encoding="utf-8")) or {}
    except Exception as exc:
        errors.append(f"shop/{shop_path.name}: invalid YAML: {exc}")
        continue
    crate = data.get("crate", {}) or {}
    prizes = crate.get("loot", []) or []
    total_probability = 0.0
    has_nothing = False
    for prize in prizes:
        probability = float(prize.get("probability", prize.get("weight", 0)))
        if probability < 0 or probability > 100:
            errors.append(f"shop/{shop_path.name}: prize {prize.get('id')} probability must be between 0 and 100")
        total_probability += probability
        ptype = str(prize.get("type", "NOTHING")).upper()
        has_nothing = has_nothing or ptype == "NOTHING"
        if ptype == "ACCESSORY" and prize.get("accessory") not in suits[suit_id]:
            errors.append(f"shop/{shop_path.name}: unknown accessory reward {prize.get('accessory')!r}")
        elif ptype not in {"ACCESSORY", "ITEM", "MONEY", "NOTHING"}:
            errors.append(f"shop/{shop_path.name}: unsupported prize type {ptype!r}")
        if ptype == "MONEY" and float(prize.get("amount", 0)) <= 0:
            errors.append(f"shop/{shop_path.name}: MONEY prize {prize.get('id')} needs amount > 0")
        if ptype == "ITEM" and not (prize.get("item") or prize.get("reward-material")):
            errors.append(f"shop/{shop_path.name}: ITEM prize {prize.get('id')} needs item or reward-material")
    if not prizes or abs(total_probability - 100.0) > 0.0001 or not has_nothing:
        errors.append(f"shop/{shop_path.name}: probabilities must total exactly 100 and include a NOTHING prize (current={total_probability})")

for path in [root / "src/main/resources/config.yml", root / "src/main/resources/plugin.yml"]:
    try:
        yaml.safe_load(path.read_text(encoding="utf-8"))
    except Exception as exc:
        errors.append(f"{path.relative_to(root)}: invalid YAML: {exc}")

if errors:
    print("PACKAGE VALIDATION FAILED")
    for error in errors:
        print(" -", error)
    sys.exit(1)

print(f"PACKAGE VALIDATION PASSED: {len(suits)} suit(s), {sum(len(a) for a in suits.values())} accessory definition(s), {len(list(shop_root.glob('*.yml')))} crate(s).")
