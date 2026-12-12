#!/usr/bin/env python3
"""Exercise description/instruction translations (names stay English).

The app reads app/src/main/assets/exercise_translations/<language>.json:
    { "230": { "description": "...", "instructions": "..." }, ... }
keyed by exercise id; anything missing falls back to the English in ExerciseSeedData.kt.

  export <out_dir> [--parts N]       English source files to translate, split into N parts.
                                     Each entry also carries the English "name" as context;
                                     the app ignores it.
  check <file.json>...               Validate translated parts or a whole language file.
  merge <language> <part.json>...    Check the parts and write them as the app's file.
"""
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SEED = ROOT / "app/src/main/java/com/strongest/app/data/repository/ExerciseSeedData.kt"
ASSETS = ROOT / "app/src/main/assets/exercise_translations"

_ESCAPES = {"n": "\n", "t": "\t", "r": "\r", '"': '"', "'": "'", "\\": "\\", "$": "$"}


def _unescape(s):
    def repl(m):
        e = m.group(1)
        return chr(int(e[1:], 16)) if e.startswith("u") else _ESCAPES[e]
    return re.sub(r'\\(u[0-9a-fA-F]{4}|.)', repl, s)


def seed_exercises():
    """id -> {name, description, instructions}, from the Kotlin seed file."""
    src = SEED.read_text(encoding="utf-8")
    out = {}
    for block in re.findall(r"^    Exercise\(\n(.*?)\n    \)", src, re.S | re.M):
        ex_id = int(re.match(r"\s*(\d+),", block).group(1))
        strings = [_unescape(s) for s in re.findall(r'"((?:[^"\\]|\\.)*)"', block)]
        if len(strings) < 3:
            raise SystemExit(f"Exercise {ex_id}: expected name, description and instructions")
        out[ex_id] = {"name": strings[0], "description": strings[1], "instructions": strings[2]}
    return out


def steps(text):
    """Same split as parseInstructionSteps() in ExerciseDetailScreen.kt."""
    t = text.strip()
    if not t:
        return []
    raw = t.split("\n") if "\n" in t else re.split(r"(?<=\.)\s+", t)
    return [x for x in (re.sub(r"^\d+[.)]\s*", "", r.strip()).strip() for r in raw) if x]


def export(out_dir, parts):
    seed = seed_exercises()
    ids = sorted(seed)
    out_dir = Path(out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    size = -(-len(ids) // parts)
    for n in range(parts):
        chunk = ids[n * size:(n + 1) * size]
        data = {str(i): seed[i] for i in chunk}
        path = out_dir / f"en-part{n + 1}-of-{parts}.json"
        path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        words = sum(len((e["description"] + " " + e["instructions"]).split()) for e in data.values())
        print(f"{path}: exercises {chunk[0]}-{chunk[-1]} ({len(chunk)}), ~{words} words")


def check(files, quiet=False):
    """Returns the merged {id: {description, instructions}} when all files are valid."""
    seed = seed_exercises()
    merged, problems, warnings = {}, [], []
    for f in files:
        text = Path(f).read_text(encoding="utf-8")
        if "[cite" in text or "```" in text:
            problems.append(f"{f}: contains copy-paste leftovers ([cite…] or ```)")
        try:
            data = json.loads(text)
        except json.JSONDecodeError as e:
            problems.append(f"{f}: not valid JSON ({e})")
            continue
        for key, entry in data.items():
            if not key.isdigit() or int(key) not in seed:
                problems.append(f"{f}: {key} is not a built-in exercise id")
                continue
            ex_id = int(key)
            if ex_id in merged:
                problems.append(f"{f}: exercise {ex_id} appears twice")
            if not isinstance(entry, dict):
                problems.append(f"{f}: {ex_id} is not an object")
                continue
            en = seed[ex_id]
            kept = {}
            for field in ("description", "instructions"):
                value = entry.get(field)
                if value is None:
                    continue
                if not isinstance(value, str):
                    problems.append(f"{f}: {ex_id}.{field} is not text")
                    continue
                kept[field] = value
                if value.strip() == en[field].strip() and en[field].strip():
                    warnings.append(f"{ex_id}.{field} is identical to the English")
            if "instructions" in kept and len(steps(kept["instructions"])) != len(steps(en["instructions"])):
                warnings.append(
                    f"{ex_id} ({en['name']}): {len(steps(kept['instructions']))} steps, "
                    f"English has {len(steps(en['instructions']))}"
                )
            merged[ex_id] = kept
    missing = sorted(set(seed) - set(merged))
    if not quiet:
        print(f"{len(merged)} of {len(seed)} exercises translated"
              + (f"; missing ids: {_ranges(missing)}" if missing and len(missing) < len(seed) else ""))
        for w in warnings:
            print("  warning:", w)
    for p in problems:
        print("  PROBLEM:", p)
    if problems:
        raise SystemExit(1)
    return merged


def _ranges(ids):
    out, start = [], None
    for i, x in enumerate(ids):
        if start is None:
            start = x
        if i + 1 == len(ids) or ids[i + 1] != x + 1:
            out.append(str(start) if start == x else f"{start}-{x}")
            start = None
    return ", ".join(out)


def merge(language, files):
    merged = check(files)
    ASSETS.mkdir(parents=True, exist_ok=True)
    path = ASSETS / f"{language}.json"
    data = {str(i): merged[i] for i in sorted(merged)}
    path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"wrote {path}")


if __name__ == "__main__":
    args = sys.argv[1:]
    if len(args) >= 2 and args[0] == "export":
        parts = int(args[args.index("--parts") + 1]) if "--parts" in args else 4
        export(args[1], parts)
    elif len(args) >= 2 and args[0] == "check":
        check(args[1:])
    elif len(args) >= 3 and args[0] == "merge":
        merge(args[1], args[2:])
    else:
        print(__doc__)
        sys.exit(2)
