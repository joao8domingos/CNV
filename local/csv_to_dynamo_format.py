import pandas as pd
import numpy as np
import math
import os


PATH_FRACTALS  = "metrics_fractals.csv"
PATH_GRAYSCOTT = "metrics_grayscott.csv"
PATH_DNA       = "metrics_dna.csv"

#OUT_FRACTALS   = "dynamo_fractals.csv"
#OUT_GRAYSCOTT  = "dynamo_grayscott.csv"
#OUT_DNA        = "dynamo_dna.csv"

import os
OUT_DIR = os.path.join("..", "loadbalancer", "src", "main", "resources", "cache")
os.makedirs(OUT_DIR, exist_ok=True)
OUT_FRACTALS   = os.path.join(OUT_DIR, "dynamo_fractals.csv")
OUT_GRAYSCOTT  = os.path.join(OUT_DIR, "dynamo_grayscott.csv")
OUT_DNA        = os.path.join(OUT_DIR, "dynamo_dna.csv")


def semitiered_bucket(value: int) -> int:
    """Replica DnaFeaturesUtil.semitieredBucket() — usa round, não ceil."""
    if value <= 0:
        return 0
    i = 1
    magnitude = 10
    while magnitude <= value:
        magnitude *= 10
        i += 1
    step = (10 ** i) / (2 ** i)
    return int(round(value / step) * step)


# Helpers de bucketing — reproduzem exatamente a lógica Java

def round_to(value, interval):
    return math.ceil(value / interval) * interval


def round_to_double(value, interval):
    return math.ceil(value / interval) * interval


def seedmode_to_number(seed_mode):
    mapping = {"center": 0, "ring": 1, "stripe": 2}
    return mapping.get(str(seed_mode).lower().strip(), -1)


def tiered_bucket(value: int) -> int:
    """Replica DnaFeaturesUtil.tieredBucket(int): rounds UP to next decade boundary (ceiling)."""
    if value <= 0:
        return 0
    step = 1
    while step * 10 <= value:
        step *= 10
    return math.ceil(value / step) * step



# Chaves do bucket — espelham buildBucketKey() / bucketing() em Java


def bucket_key_fractals(row):
    bw = round(int(row["w"]) / 50) * 50
    bh = round(int(row["h"]) / 50) * 50
    bi = semitiered_bucket(int(row["iterations"]))
    return f"W={bw}#H={bh}#I={bi}"


def bucket_key_grayscott(row):
    b_size = round(int(row["size"]) / 32) * 32
    b_iter = semitiered_bucket(int(row["maxIterations"]))
    b_f    = round(float(row["F"]) / 0.005) * 0.005
    b_k    = round(float(row["K"]) / 0.005) * 0.005
    stop   = str(row["stopOnExtinction"]).lower()
    sm     = seedmode_to_number(row["seedMode"])
    return f"S={b_size}#I={b_iter}#F={b_f:.3f}#K={b_k:.3f}#E={stop}#SM={sm}"



# DNA helpers — reproduzem DnaFeaturesUtil.java

def gc_content(seq: str) -> float:
    seq = seq.upper()
    if not seq:
        return 0.0
    return sum(1 for c in seq if c in "GC") / len(seq)


def entropy(seq: str) -> float:
    seq = seq.upper()
    if not seq:
        return 0.0
    n = len(seq)
    counts = {b: seq.count(b) for b in "ATGC"}
    h = 0.0
    for cnt in counts.values():
        if cnt > 0:
            p = cnt / n
            h -= p * math.log2(p)
    return h


def strip_name(param: str) -> str:
    """Remove prefixo 'name:' da sequência."""
    idx = param.find(":")
    return param[idx + 1:] if idx >= 0 else param


def round_to_long(value, interval):
    return math.ceil(value / interval) * interval


def bucket_key_dna(row):
    """Reproduz DnaFeaturesUtil.buildBucketKey()"""
    seq1 = strip_name(str(row["seq1"])).upper()
    seq2 = strip_name(str(row["seq2"])).upper()
    ml   = int(row["minLength"])
    sof  = str(row["stopOnFirst"]).lower() == "true"

    gc1  = gc_content(seq1)
    gc2  = gc_content(seq2)
    ent1 = entropy(seq1)
    ent2 = entropy(seq2)
    len_prod = len(seq1) * len(seq2)

    #b_len1  = tiered_bucket(len(seq1))   # tiered — igual ao DnaFeaturesUtil
    #b_len2  = tiered_bucket(len(seq2))   # tiered — igual ao DnaFeaturesUtil
    #b_ml    = round_to(ml, 3)

    b_len1  = semitiered_bucket(len(seq1))
    b_len2  = semitiered_bucket(len(seq2))
    b_ml    = round(ml / 3) * 3

    sof_num = 1 if sof else 0

    #b_gc1   = round_to_double(gc1, 0.05)
    #b_gc2   = round_to_double(gc2, 0.05)
    #b_ent1  = round_to_double(ent1, 0.1)
    #b_ent2  = round_to_double(ent2, 0.1)
    #b_lprod = tiered_bucket(len_prod)    # tiered — igual ao DnaFeaturesUtil
    #b_gcdif = round_to_double(abs(gc1 - gc2), 0.05)

    b_gc1   = round(gc1  / 0.05) * 0.05
    b_gc2   = round(gc2  / 0.05) * 0.05
    b_ent1  = round(ent1 / 0.1)  * 0.1
    b_ent2  = round(ent2 / 0.1)  * 0.1
    b_lprod = semitiered_bucket(len_prod)
    b_gcdif = round(abs(gc1 - gc2) / 0.05) * 0.05

    return (
        f"L1={b_len1}#L2={b_len2}"
        f"#GC1={b_gc1:.2f}#GC2={b_gc2:.2f}"
        f"#E1={b_ent1:.2f}#E2={b_ent2:.2f}"
        f"#LP={b_lprod}#GCD={b_gcdif:.2f}"
        f"#ML={b_ml}#SOF={sof_num}"
    )



# Agregação incremental — replica a lógica de MetricsRepository.update()

def aggregate_buckets(keys: list, times: list, cap: int = 200) -> pd.DataFrame:
    """
    Para cada bucket acumula complexity (média), nRequests e avgError
    usando a mesma média incremental com cap=200 que o MetricsRepository usa.

    Retorna um DataFrame com colunas:
        bucketKey, complexity, nRequests, avgError
    """
    state = {}   # bucketKey -> {complexity, nRequests, avgError}

    for key, t in zip(keys, times):
        complexity = float(t)

        if key not in state:
            state[key] = {"complexity": complexity, "nRequests": 1, "avgError": 0.0}
        else:
            s = state[key]
            n = s["nRequests"]
            n_eff = min(n, cap)
            new_comp = (s["complexity"] * n_eff + complexity) / (n_eff + 1)
            error = abs(new_comp - complexity)
            new_err = (s["avgError"] * n_eff + error) / (n_eff + 1)
            s["complexity"] = new_comp
            s["nRequests"]  = n + 1
            s["avgError"]   = new_err

    rows = [
        {"bucketKey": k, "complexity": v["complexity"],
         "nRequests": v["nRequests"], "avgError": v["avgError"]}
        for k, v in state.items()
    ]
    return pd.DataFrame(rows)



# Processamento por workload

def process_fractals():
    if not os.path.exists(PATH_FRACTALS):
        print(f"[fractals] '{PATH_FRACTALS}' não encontrado — saltar.")
        return

    df = pd.read_csv(PATH_FRACTALS)
    print(f"[fractals] {len(df)} amostras lidas.")

    keys  = [bucket_key_fractals(row) for _, row in df.iterrows()]
    times = df["time_ms"].tolist()

    out = aggregate_buckets(keys, times)
    out.to_csv(OUT_FRACTALS, index=False)
    print(f"[fractals] {len(out)} buckets escritos em '{OUT_FRACTALS}'.")


def process_grayscott():
    if not os.path.exists(PATH_GRAYSCOTT):
        print(f"[grayscott] '{PATH_GRAYSCOTT}' não encontrado — a saltar.")
        return

    df = pd.read_csv(PATH_GRAYSCOTT)
    print(f"[grayscott] {len(df)} amostras lidas.")

    keys  = [bucket_key_grayscott(row) for _, row in df.iterrows()]
    times = df["timeMs"].tolist()

    out = aggregate_buckets(keys, times)
    out.to_csv(OUT_GRAYSCOTT, index=False)
    print(f"[grayscott] {len(out)} buckets escritos em '{OUT_GRAYSCOTT}'.")


def process_dna():
    if not os.path.exists(PATH_DNA):
        print(f"[dna] '{PATH_DNA}' não encontrado — a saltar.")
        return

    df = pd.read_csv(PATH_DNA)
    print(f"[dna] {len(df)} amostras lidas.")

    keys  = [bucket_key_dna(row) for _, row in df.iterrows()]
    times = df["time_ms"].tolist()

    out = aggregate_buckets(keys, times)
    out.to_csv(OUT_DNA, index=False)
    print(f"[dna] {len(out)} buckets escritos em '{OUT_DNA}'.")


# Main

if __name__ == "__main__":
    process_fractals()
    process_grayscott()
    process_dna()

    print("\nFicheiros gerados (prontos para importar no DynamoDB):")
    for f in [OUT_FRACTALS, OUT_GRAYSCOTT, OUT_DNA]:
        if os.path.exists(f):
            df = pd.read_csv(f)
            print(f"  {f:30s}  ({len(df)} buckets)")