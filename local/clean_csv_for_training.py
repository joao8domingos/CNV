"""
Gera 4 CSVs de treino a partir dos CSVs de métricas locais.

"""
import math, os, pandas as pd

INPUT_FRACTALS  = "metrics_fractals.csv"
INPUT_GRAYSCOTT = "metrics_grayscott.csv"
INPUT_DNA       = "metrics_dna.csv"
OUT_DIR = os.path.join("..", "loadbalancer", "src", "main", "resources", "training")
os.makedirs(OUT_DIR, exist_ok=True)

# FRACTALS 
df = pd.read_csv(INPUT_FRACTALS)
df[['w', 'h', 'iterations', 'time_ms']].to_csv(
    os.path.join(OUT_DIR, "training_fractals.csv"), index=False)
print(f"training_fractals.csv: {len(df)} linhas")

# GRAYSCOTT 
df = pd.read_csv(INPUT_GRAYSCOTT)
df['seedMode_num'] = df['seedMode'].map(
    {'center': 0, 'ring': 1, 'stripe': 2}).fillna(-1).astype(int)

ns = df[df['stopOnExtinction'] == False].copy()
ns[['size', 'maxIterations', 'seedMode_num', 'timeMs']].to_csv(
    os.path.join(OUT_DIR, "training_grayscott_nostop.csv"), index=False)
print(f"training_grayscott_nostop.csv: {len(ns)} linhas")

st = df[df['stopOnExtinction'] == True].copy()
st[['size', 'maxIterations', 'F', 'K', 'seedMode_num', 'timeMs']].to_csv(
    os.path.join(OUT_DIR, "training_grayscott_stop.csv"), index=False)
print(f"training_grayscott_stop.csv: {len(st)} linhas")

# DNA 
# time_ms no CSV é NANOSSEGUNDOS → dividir por 1_000_000 para ficar em ms,
# consistente com o que o cache dynamo (model1 / 1_000_000).

def strip_name(s):
    s = str(s); idx = s.find(':')
    return s[idx+1:] if idx >= 0 else s

def gc_content(seq):
    seq = seq.upper()
    return sum(1 for c in seq if c in 'GC') / len(seq) if seq else 0.0

def entropy(seq):
    seq = seq.upper()
    if not seq: return 0.0
    n = len(seq); h = 0.0
    for b in 'ATGC':
        cnt = seq.count(b)
        if cnt > 0:
            p = cnt / n
            h -= p * math.log2(p)
    return h

df = pd.read_csv(INPUT_DNA)
s1 = df['seq1'].astype(str).apply(strip_name)
s2 = df['seq2'].astype(str).apply(strip_name)

out = pd.DataFrame()
out['len1']        = s1.str.len().astype(float)
out['len2']        = s2.str.len().astype(float)
out['minLength']   = df['minLength'].astype(float)
out['stop_num']    = (df['stopOnFirst'].astype(str).str.lower() == 'true').astype(float)
out['gc1']         = s1.apply(gc_content)
out['gc2']         = s2.apply(gc_content)
out['entropy1']    = s1.apply(entropy)
out['entropy2']    = s2.apply(entropy)
out['len_produto'] = out['len1'] * out['len2']
out['gc_diff']     = (out['gc1'] - out['gc2']).abs()
# Dividir por 1_000_000: ns → ms (mesma escala do cache DynamoDB)
out['time_ms']     = df['time_ms'].astype(float) / 1_000_000.0

out.to_csv(os.path.join(OUT_DIR, "training_dna.csv"), index=False)
print(f"training_dna.csv: {len(out)} linhas (time_ms em ms, /1e6)")
print("Concluído em:", os.path.abspath(OUT_DIR))