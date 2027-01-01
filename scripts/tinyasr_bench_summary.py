"""Summarizes AsrBench output (docs/benchmarks): reads the .jsonl files pulled from the phone's files/bench/out and
prints Markdown tables. Standard library only, deterministic for the same input.

    python -I scripts/tinyasr_bench_summary.py <run.jsonl> [more.jsonl ...]

Percentiles are nearest-rank (P50 of 10 values is the 5th, P95 the 10th).
"""
import json
import math
import sys
from collections import defaultdict


def pct(values, q):
    if not values:
        return float("nan")
    s = sorted(values)
    return s[max(0, math.ceil(q / 100 * len(s)) - 1)]


def kind(clip):
    return clip.split("-")[0]


def fmt(x, digits=1):
    return "-" if x is None or (isinstance(x, float) and math.isnan(x)) else f"{x:.{digits}f}"


def main(paths):
    sys.stdout.reconfigure(encoding="utf-8")  # Chinese text on a Windows console
    events = []
    for path in paths:
        with open(path, encoding="utf-8-sig") as f:
            events += [json.loads(line) for line in f if line.strip()]
    clips = [e for e in events if e["type"] == "clip"]
    duals = [e for e in events if e["type"] == "dual"]
    switches = [e for e in events if e["type"] == "switch"]
    loads = [e for e in events if e["type"] == "load"]
    dual_by = {(d["clip"], d["model"]): d for d in duals}

    print("## Per clip\n")
    print("| clip | reference | result | lang (p) | model | err % | gate | speech ms | total ms | load ms |")
    print("|---|---|---|---|---|---:|---|---:|---:|---:|")
    for c in sorted(clips, key=lambda e: e["clip"]):
        lang = f'{c["lang"]} {c["p"]:.2f}' if c["lang"] else "-"
        err = "-" if c["err"] is None else f'{c["err"] * 100:.1f}'
        print(f'| {c["clip"][:-4]} | {c["ref"]} | {c["text"]} | {lang}{" (low)" if c["low"] else ""} | {c["model"] or "-"} '
              f'| {err} | {c["gate"] or "-"} | {c["speechMs"]} | {c["totalMs"]} | {c["loadMs"]} |')

    print("\n## Error rate and time by group (clips that were sent)\n")
    print("| group | clips | mean err % | total ms P50 | P95 | decode-only ms P50 | P95 |")
    print("|---|---:|---:|---:|---:|---:|---:|")
    for name in ("zh", "en", "mix", "all"):
        sel = [c for c in clips if not c["gate"] and c["ref"] and (name == "all" or kind(c["clip"]) == name)]
        if not sel:
            continue
        errs = [c["err"] * 100 for c in sel]
        tot = [c["totalMs"] for c in sel]
        dec = [c["totalMs"] - c["loadMs"] for c in sel]
        print(f"| {name} | {len(sel)} | {fmt(sum(errs) / len(errs))} | {pct(tot, 50)} | {pct(tot, 95)} | {pct(dec, 50)} | {pct(dec, 95)} |")

    blocked = [c for c in clips if c["gate"]]
    print("\n## Blocked\n")
    for c in sorted(blocked, key=lambda e: e["clip"]):
        print(f'- {c["clip"][:-4]}: {c["gate"]} (speech {c["speechMs"]} ms, total {c["totalMs"]} ms)')
    leaked = [c for c in clips if not c["gate"] and not c["ref"]]
    print(f"- non-speech clips that were sent: {len(leaked)} ({', '.join(c['clip'] for c in leaked) or 'none'})")
    silent_blocked = [c for c in blocked if not c["ref"]]
    print(f"- reference-less clips blocked: {len(silent_blocked)}; clips with a reference that were blocked: {len(blocked) - len(silent_blocked)}")

    if duals:
        print("\n## Language choice against a reading by each model\n")
        print("| clip | chosen (p) | err % chosen model | err % other model | other wins |")
        print("|---|---|---:|---:|---|")
        wrong = 0
        rows = 0
        for c in sorted(clips, key=lambda e: e["clip"]):
            if not c["ref"] or not c["model"]:  # a blocked reading of a real clip still counts (as all errors)
                continue
            other = "en" if c["model"] == "zh" else "zh"
            d_chosen = dual_by.get((c["clip"], c["model"]))
            d_other = dual_by.get((c["clip"], other))
            if not d_chosen or not d_other:
                continue
            rows += 1
            win = d_other["err"] < d_chosen["err"]
            wrong += win
            print(f'| {c["clip"][:-4]} | {c["model"]} {c["p"]:.2f} | {d_chosen["err"] * 100:.1f} | {d_other["err"] * 100:.1f} | {"yes" if win else ""} |')
        print(f"\n{wrong} of {rows} clips would read better with the other model.")
        print("\n| p bucket | clips | other model better |")
        print("|---|---:|---:|")
        buckets = [(0, 0.5), (0.5, 0.8), (0.8, 0.95), (0.95, 1.01)]
        for lo, hi in buckets:
            n = w = 0
            for c in clips:
                if not c["ref"] or not c["model"] or not (lo <= c["p"] < hi):
                    continue
                other = "en" if c["model"] == "zh" else "zh"
                a, b = dual_by.get((c["clip"], c["model"])), dual_by.get((c["clip"], other))
                if a and b:
                    n += 1
                    w += b["err"] < a["err"]
            print(f"| {lo:.2f} to {min(hi, 1.0):.2f} | {n} | {w} |")

    if switches:
        ms = [s["ms"] for s in switches]
        print("\n## Model switch (one model loaded at a time)\n")
        print(f"- {len(ms)} switches, ms: {', '.join(str(m) for m in ms)}; mean {fmt(sum(ms) / len(ms))}, max {max(ms)}")
        print(f"- VmRSS after each switch (kB): {', '.join(str(s['vmRssKb']) for s in switches)}")
    if loads:
        print("\n## tinylid + VAD load\n")
        print("- " + "; ".join(f'{l["kind"]} {l["lidMs"]} ms' for l in loads))
    done = [e for e in events if e["type"] in ("config-done", "end")]
    for e in done:
        print(f'- {e["type"]}: VmHWM {e.get("vmHwmKb")} kB, VmRSS {e.get("vmRssKb")} kB')


if __name__ == "__main__":
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    main(sys.argv[1:])
