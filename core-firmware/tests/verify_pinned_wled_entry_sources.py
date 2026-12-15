#!/usr/bin/env python3
"""Prove oracle entry-function provenance directly against immutable WLED."""
import pathlib
import re
import subprocess
import sys

PIN = "20e7a717664295eefc6ad77972cee1888d2da072"
FX_BLOB = "9ac05297bd73225912e8a8f853f2696eb66f10ad"
FASTLED_BLOB = "55708bbdf56481bc3cd473347ffb38a807b45773"
TOKEN = re.compile(r'/\*[\s\S]*?\*/|//[^\n]*|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|[{}]')
LEX = re.compile(r'/\*[\s\S]*?\*/|//[^\n]*|"(?:\\.|[^"\\])*"|\'(?:\\.|[^\'\\])*\'|\s+|.')

def git(root, *args):
    return subprocess.check_output(["git", "-C", str(root), *args], text=True).strip()

def extract(src, name, return_type="void"):
    start = re.search(r"\b" + re.escape(return_type) + r"\s+" + re.escape(name) + r"\s*\([^)]*\)\s*\{", src)
    assert start, f"Missing {name}"
    depth = 1
    for token in TOKEN.finditer(src, start.end()):
        if token.group() == "{":
            depth += 1
        elif token.group() == "}":
            depth -= 1
            if depth == 0:
                return src[start.start():token.end()]
    raise AssertionError(f"Unbalanced {name}")

def tokens(body):
    return "".join(m.group() for m in LEX.finditer(body)
                   if not (m.group().isspace() or m.group().startswith(("/*", "//"))))

def main():
    root = pathlib.Path(sys.argv[1])
    assert git(root, "rev-parse", "HEAD") == PIN
    assert git(root, "rev-parse", "HEAD:wled00/FX.cpp") == FX_BLOB
    fastled_path = "wled00/src/dependencies/fastled_slim/fastled_slim.cpp"
    assert git(root, "rev-parse", f"HEAD:{fastled_path}") == FASTLED_BLOB
    upstream = (root / "wled00/FX.cpp").read_text()
    fastled = (root / fastled_path).read_text()
    rng_path = "wled00/fcn_declare.h"
    assert git(root, "rev-parse", f"HEAD:{rng_path}") == "4566ef33e83d3ba23662fbb84f53aa77bf8a176a"
    rng_header = (root / rng_path).read_text()
    oracle = pathlib.Path(__file__).with_name("test_wled_source_parity.cpp").read_text()
    start = rng_header.index("inline uint16_t hw_random16()")
    end = rng_header.index("// memory allocation wrappers", start)
    assert rng_header[start:end].strip() in oracle, "Pinned RNG helpers are not literal source"

    table = oracle.split("static const RefCase refs[]={", 1)[1].split("};", 1)[0]
    refs = re.findall(r'\{(\d+),(\w+),"([^"]+)"\}', table)
    assert len(refs) == 120 and len({int(i) for i, _, _ in refs}) == 120
    counts = dict(literal=0, formatting=0, adapter=0)
    for effect_id, name, title in refs:
        candidate = extract(oracle, name)
        expected = extract(upstream, name)
        kind = "literal"
        if candidate != expected:
            if tokens(candidate) == tokens(expected):
                kind = "formatting"
            else:
                if int(effect_id) in {68,75,97,184,185}:
                    candidate = candidate.replace("source_beatsin8", "beatsin8_t")
                elif int(effect_id) == 90:
                    candidate = candidate.replace(
                        "source_clamp_float(flare->pos, 0.0f, (float)rows-1.0f)",
                        "constrain(flare->pos, 0, rows-1)").replace(
                        "source_clamp_float(flare->posX, 0.0f, (float)cols-1.0f)",
                        "constrain(flare->posX, 0, cols-1)")
                else:
                    raise AssertionError(f"Unexpected reference modification: {effect_id} {title}")
                assert tokens(candidate) == tokens(expected), f"Adapter changes source semantics: {effect_id} {title}"
                kind = "adapter"
        counts[kind] += 1
        print(f"{effect_id}: {title}: {kind}")
    assert extract(oracle,"pacifica_one_layer","CRGB") == extract(upstream,"pacifica_one_layer","CRGB")
    assert extract(oracle,"nblendPaletteTowardPalette") == extract(fastled,"nblendPaletteTowardPalette")
    print(f"PASS pinned upstream {PIN}: 120 unique effect entry bodies; {counts}; Pacifica layer and Noise Pal blend helpers literal.")
    print("Entry-body provenance only; shared adapter correctness, production equivalence and physical timing require separate tests.")

if __name__ == "__main__":
    main()
