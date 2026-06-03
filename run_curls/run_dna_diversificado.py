#!/usr/bin/env python3
"""
Dataset DNA muito diversificado para melhorar o R² do LASSO.

As dimensões chave para a complexidade do DNA são:
  - len(seq1) * len(seq2)  — espaço de pesquisa (dominante)
  - Similaridade           — matches encontrados afectam o trabalho de extensão
  - minLength              — controla o loop externo e a pesquisa de seeds
  - stopOnFirst            — termina cedo ou percorre tudo

Execute com o webserver a correr na porta 8000:
  python3 run_curls/run_dna_diversificado.py
"""

import subprocess
import random
import sys

random.seed(42)
BASE_URL = "http://127.0.0.1:8000"

# ================================================================
# UTILITÁRIOS
# ================================================================

def seq_aleatoria(n, gc=0.5):
    """Gera sequência DNA aleatória com GC content controlado."""
    gc_n = int(n * gc)
    bases = random.choices("GC", k=gc_n) + random.choices("AT", k=n - gc_n)
    random.shuffle(bases)
    return ''.join(bases)

def mutar(seq, taxa):
    """Introduz mutações aleatórias com taxa controlada."""
    return ''.join(
        random.choice("ATGC") if random.random() < taxa else b
        for b in seq
    )

total = 0
ok    = 0

def req(s1, s2, ml, sof):
    """Envia um request ao webserver."""
    global total, ok
    if ml < 1 or ml >= min(len(s1), len(s2)):
        return
    url = (f"{BASE_URL}/dna"
           f"?seq1=s1:{s1}"
           f"&seq2=s2:{s2}"
           f"&minLength={ml}"
           f"&stopOnFirst={sof}")
    total += 1
    try:
        r = subprocess.run(
            ["curl", "-s", "-o", "/dev/null", url],
            timeout=300
        )
        if r.returncode == 0:
            ok += 1
    except subprocess.TimeoutExpired:
        print(f"  TIMEOUT: ml={ml}, len1={len(s1)}, len2={len(s2)}")

def bloco(s1, s2, label=""):
    """
    Envia um bloco de requests variando minLength densamente.
    Cobre: valores pequenos, médios e próximos do máximo.
    """
    L = min(len(s1), len(s2))
    mls = sorted(set(
        list(range(1, min(L, 20)))                    +  # densa no início
        list(range(20, L // 2, max(1, L // 15)))      +  # progressiva
        [L // 4, L // 3, L // 2, L * 2 // 3, L - 5, L - 2, L - 1]
    ))
    mls = [m for m in mls if 1 <= m < L]
    for ml in mls:
        for sof in ["False", "True"]:
            req(s1, s2, ml, sof)
    if label:
        print(f"  {label:50s}  len1={len(s1):4d}  len2={len(s2):4d}  requests={len(mls)*2}")

# ================================================================
# SECÇÃO 1 — SEQUÊNCIAS BIOLÓGICAS REAIS
# Diversidade de similaridade e comprimento com sequências reais
# ================================================================
print("=== DNA DIVERSIFICADO ===\n")
print("--- SECÇÃO 1: Biológicas reais ---")

HUMAN = (
    "ATGGTGCATCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAAC"
    "GTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAG"
    "AGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAG"
    "GTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGTGATGGCCTGGCTCACCTGGAC"
    "AACCTCAAGGGCACCTTTGCCACACTGAGTGAGCTGCACTGTGACAAGCTGCACGTGGAT"
    "CCTGAGAACTTCAGGCTCCTGGGCAACGTGCTGGTCTGTGTGCTGGCCCATCACTTTGGC"
    "AAAGAATTCACCCCACCAGTGCAGGCTGCCTATCAGAAAGTGGTGGCTGGTGTGGCTAAT"
    "GCCCTGGCCCACAAGTATCACTAA"                             # 447 chars
)
CHIMP = (
    "ATGGTGCACCTGACTCCTGAGGAGAAGTCTGCCGTTACTGCCCTGTGGGGCAAGGTGAAC"
    "GTGGATGAAGTTGGTGGTGAGGCCCTGGGCAGGCTGCTGGTGGTCTACCCTTGGACCCAG"
    "AGGTTCTTTGAGTCCTTTGGGGATCTGTCCACTCCTGATGCTGTTATGGGCAACCCTAAG"
    "GTGAAGGCTCATGGCAAGAAAGTGCTCGGTGCCTTTAGTGATGGCCTGGCTCACCTGGAC"
    "AACCTCAAGGGCACCTTTGCCACACTGAGTGAGCTGCACTGTGACAAGCTGCACGTGGAT"
    "CCTGAGAACTTCAGGCTCCTGGGCAACGTGCTGGTCTGTGTGCTGGCCCATCACTTTGGC"
    "AAAGAATTCACCCCACCAGTGCAGGCTGCCTATCAGAAAGTGGTGGCTGGTGTGGCTAAT"
    "GCCCTGGCCCACAAGTATCACTAA"                             # 447 chars
)
RAT = (
    "ATGGTGCACCTGACTGATGCTGAGAAGGCTGCTGTTAATGGCCTGTGGGGAAAGGTGAAC"
    "CCTGATGATGTTGGTGGCGAGGCCCTGGGCAGGCTGCTGGTTGTCTACCCTTGGACCCAG"
    "AGGTACTTTGATAGCTTTGGGGACCTGTCCTCTGCCTCTGCTATCATGGGTAACCCTAAG"
    "GTGAAGGCCCATGGCAAGAAGGTGATAAACGCCTTCAATGATGGCCTGAAACACTTGGAC"
    "AACCTCAAGGGCACCTTTGCTCATCTGAGTGAACTCCACTGTGACAAGCTGCATGTGGAT"
    "CCTGAGAACTTCAGGCTCCTGGGCAACATGATTGTGATTGTGTTGGGCCACCACCTGGGC"
    "AAGGAATTCTCCCCCTGTGCACAGGCTGCCTTCCAGAAGGTGGTGGCTGGAGTGGCCAGT"
    "GCCCTGGCTCACAAGTACCACTAA"                             # 447 chars
)

bloco(HUMAN, HUMAN,        "human vs human (100% idênticas)")
bloco(HUMAN, CHIMP,        "human vs chimp (~99%)")
bloco(HUMAN, RAT,          "human vs rat (~70%)")
bloco(HUMAN*2, CHIMP*2,    "human*2 vs chimp*2 (~894 chars)")
bloco(HUMAN*3, RAT*2,      "human*3 vs rat*2 (~1341 vs 894)")
bloco(HUMAN[:200], CHIMP,  "human 200 vs chimp 447 assimétrico")
bloco(HUMAN[:100], RAT,    "human 100 vs rat 447 assimétrico")
bloco(HUMAN, mutar(HUMAN, 0.30), "human vs human 30% mutações")
bloco(HUMAN, mutar(HUMAN, 0.70), "human vs human 70% mutações")

# ================================================================
# SECÇÃO 2 — SEQUÊNCIAS MUITO CURTAS (10–60 chars)
# Casos onde o algoritmo é rápido — importante para cobrir
# o extremo inferior da distribuição de complexidade
# ================================================================
print("\n--- SECÇÃO 2: Curtas (10–60 chars) ---")

for n in [10, 15, 20, 25, 30, 40, 50, 60]:
    for gc in [0.3, 0.5, 0.7]:
        s = seq_aleatoria(n, gc)
        bloco(s, s,               f"curta n={n:3d} gc={gc} idêntica")
        bloco(s, mutar(s, 0.05),  f"curta n={n:3d} gc={gc} 95% similar")
        bloco(s, mutar(s, 0.30),  f"curta n={n:3d} gc={gc} 70% similar")
        bloco(s, seq_aleatoria(n, 1 - gc), f"curta n={n:3d} gc={gc} aleatória")

# ================================================================
# SECÇÃO 3 — SEQUÊNCIAS MÉDIAS (100–500 chars)
# Gama principal do dataset actual — mais diversidade
# ================================================================
print("\n--- SECÇÃO 3: Médias (100–500 chars) ---")

for n in [100, 150, 200, 300, 400, 500]:
    for gc in [0.3, 0.5, 0.7]:
        s = seq_aleatoria(n, gc)
        bloco(s, s,               f"média n={n:3d} gc={gc} idêntica")
        bloco(s, mutar(s, 0.02),  f"média n={n:3d} gc={gc} 98% similar")
        bloco(s, mutar(s, 0.10),  f"média n={n:3d} gc={gc} 90% similar")
        bloco(s, mutar(s, 0.30),  f"média n={n:3d} gc={gc} 70% similar")
        bloco(s, mutar(s, 0.60),  f"média n={n:3d} gc={gc} 40% similar")
        bloco(s, seq_aleatoria(n, 1 - gc), f"média n={n:3d} gc={gc} aleatória")

# ================================================================
# SECÇÃO 4 — SEQUÊNCIAS LONGAS (700–2000 chars)
# Cobre o extremo superior — complexidade elevada
# ================================================================
print("\n--- SECÇÃO 4: Longas (700–2000 chars) ---")

for n in [700, 1000, 1500, 2000]:
    for gc in [0.4, 0.6]:
        s = seq_aleatoria(n, gc)
        bloco(s, s,               f"longa n={n:4d} gc={gc} idêntica")
        bloco(s, mutar(s, 0.02),  f"longa n={n:4d} gc={gc} 98% similar")
        bloco(s, mutar(s, 0.30),  f"longa n={n:4d} gc={gc} 70% similar")
        bloco(s, seq_aleatoria(n, 1 - gc), f"longa n={n:4d} gc={gc} aleatória")

# ================================================================
# SECÇÃO 5 — COMPRIMENTOS ASSIMÉTRICOS (len1 ≠ len2)
# O produto len1*len2 é a feature dominante — variar independentemente
# ================================================================
print("\n--- SECÇÃO 5: Assimétrico (len1 ≠ len2) ---")

pares = [
    (20, 100), (20, 300), (20, 700), (20, 1500),
    (50, 200), (50, 500), (50, 1000),
    (100, 300), (100, 700), (100, 2000),
    (200, 500), (200, 1000), (200, 2000),
    (400, 1000), (400, 2000),
]

for n1, n2 in pares:
    for gc in [0.35, 0.55]:
        s1 = seq_aleatoria(n1, gc)
        s2_rnd = seq_aleatoria(n2, 1 - gc)
        # s2 com s1 repetido (alta similaridade, comprimentos diferentes)
        s2_rep = (s1 * (n2 // n1 + 2))[:n2]
        bloco(s1, s2_rnd, f"assim aleatório  {n1:4d}x{n2:4d}")
        bloco(s1, s2_rep, f"assim s1-repetido {n1:4d}x{n2:4d}")

# ================================================================
# SECÇÃO 6 — STOP ON FIRST vs FULL SEARCH
# A diferença de complexidade entre stopOnFirst=True e False
# depende do número de matches — cobrir as duas situações
# ================================================================
print("\n--- SECÇÃO 6: stopOnFirst — impacto explícito ---")

for n in [100, 300, 500]:
    # Sequência com muitos matches (alta similaridade) — stopOnFirst faz grande diferença
    s = seq_aleatoria(n)
    s_id = s  # 100% similar
    for ml in [1, 2, 3, 5, 8, 10, 15, 20]:
        if ml < n:
            req(s, s_id, ml, "False")  # percorre tudo — caro
            req(s, s_id, ml, "True")   # para no primeiro — barato

    # Sequência sem matches (baixa similaridade) — stopOnFirst irrelevante
    s_diff = seq_aleatoria(n, 0.8)
    for ml in [1, 2, 3, 5, 8, 10, 15, 20]:
        if ml < n:
            req(s, s_diff, ml, "False")
            req(s, s_diff, ml, "True")

# ================================================================
# SECÇÃO 7 — REPETIÇÕES PARA REDUZIR VARIÂNCIA DO TEMPO
# O time_ms tem variância por scheduling do OS — repetir ajuda o LASSO
# ================================================================
print("\n--- SECÇÃO 7: Repetições para variância ---")

for rep in range(8):
    for n in [50, 150, 300, 447, 700]:
        s = seq_aleatoria(n)
        for ml in [1, 5, 10, max(1, n // 4), max(1, n // 2)]:
            if ml < n:
                req(s, mutar(s, 0.05),       ml, "False")
                req(s, mutar(s, 0.05),       ml, "True")
                req(s, seq_aleatoria(n),     ml, "False")
                req(s, seq_aleatoria(n),     ml, "True")

# ================================================================
# RESULTADO FINAL
# ================================================================
print(f"\n{'='*50}")
print(f"CONCLUÍDO")
print(f"Total de requests enviados: {total}")
print(f"Sucessos:                   {ok}")
print(f"Falhas:                     {total - ok}")
print(f"{'='*50}")