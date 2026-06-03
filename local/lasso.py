import pandas as pd
import numpy as np
from sklearn.linear_model import LassoCV, Lasso
from sklearn.preprocessing import StandardScaler
from sklearn.model_selection import cross_val_score, KFold
from sklearn.pipeline import Pipeline
import json
import os

METRIC_COLUMNS = ['blocks', 'methods', 'insts', 'reads', 'writes', 'branches']

LOG_TRANSFORM_THRESHOLD = 1e4

PATH_FRACTALS  = "metrics_fractals.csv"
PATH_GRAYSCOTT = "metrics_grayscott.csv"
PATH_DNA       = "metrics_dna.csv"



def exportar_modelo_json(nome_modelo, selected, intercept, output_dir="models", log_target=False):
    """
    Exporta os coeficientes do modelo LASSO para um ficheiro JSON.
    Este JSON será carregado pelo Java (workers e LB) para avaliar
    a fórmula de complexidade sem usar valores hardcoded.
    """
    os.makedirs(output_dir, exist_ok=True)

    modelo = {
        "modelName":  nome_modelo,
        "intercept":  intercept,
        "logTarget":  log_target,
        "features": [
            {
                "name":        name,
                "coefficient": coef,
                "javaExpr":    java_expr
            }
            for name, coef, java_expr in sorted(
                selected, key=lambda x: abs(x[1]), reverse=True
            )
        ]
    }

    filepath = os.path.join(output_dir, f"{nome_modelo}.json")
    with open(filepath, 'w') as f:
        json.dump(modelo, f, indent=2)

    print(f"  JSON exportado: {filepath}")
    return filepath


def calcular_correlacao_pearson(df, columns, target='timeMs'):
    cols_ok = [c for c in columns if c in df.columns]

    print(f"\n[1] Correlação entre colunas de input (detetar redundâncias):")
    corr_metricas = df[cols_ok].corr(method='pearson')
    print(corr_metricas.to_string())

    print("\n  -> Pares com |r| > 0.95 (potencialmente redundantes):")
    found = False
    for i in range(len(cols_ok)):
        for j in range(i + 1, len(cols_ok)):
            r = corr_metricas.iloc[i, j]
            if abs(r) > 0.95:
                print(f"     {cols_ok[i]} <-> {cols_ok[j]} : r = {r:.4f}  [REDUNDANTE]")
                found = True
    if not found:
        print("     Nenhum par com r > 0.95.")

    print(f"\n[2] Correlação de cada coluna com {target}:")
    corr_tempo = df[cols_ok + [target]].corr(method='pearson')[target].drop(target)
    for col, r in corr_tempo.items():
        nivel = "forte" if abs(r) > 0.7 else ("moderada" if abs(r) > 0.4 else "fraca")
        print(f"  {col:20s}: r = {r:+.4f}  [{nivel}]")



def gerar_features(X_raw, columns):
    features     = {}
    feature_meta = {}
    bases       = {}
    bases_java  = {}
    is_log_base = {}

    for col in columns:
        v = X_raw[col].values.astype(float)
        if v.max() > LOG_TRANSFORM_THRESHOLD:
            bases[col]       = np.log(v + 1)
            bases_java[col]  = f"Math.log((double){col} + 1)"
            is_log_base[col] = True
            print(f"  [info] {col} (max={v.max():.2e}) -> base = log({col}+1)")
        else:
            bases[col]       = v
            bases_java[col]  = f"(double){col}"
            is_log_base[col] = False
            print(f"  [info] {col} (max={v.max():.2e}) -> base = {col}")

    for col in columns:
        b      = bases[col]
        b_java = bases_java[col]

        _add_feature(features, feature_meta, col, b, b_java)
        _add_feature(features, feature_meta, f"{col}^2", b**2, f"({b_java}) * ({b_java})")

        if b.max() <= 1e4:
            _add_feature(features, feature_meta, f"{col}^3", b**3, f"({b_java}) * ({b_java}) * ({b_java})")
        else:
            print(f"  [aviso] {col}: base ainda tem max={b.max():.2e}, termo ^3 omitido.")

        if not is_log_base[col]:
            _add_feature(features, feature_meta, f"log({col}+1)", np.log(b + 1), f"Math.log((double){col} + 1)")

    col_list = list(columns)
    for i in range(len(col_list)):
        for j in range(i + 1, len(col_list)):
            ci, cj   = col_list[i], col_list[j]
            name     = f"{ci}*{cj}"
            val      = bases[ci] * bases[cj]
            java_str = f"({bases_java[ci]}) * ({bases_java[cj]})"
            _add_feature(features, feature_meta, name, val, java_str)

    feat_df = pd.DataFrame(features, index=X_raw.index)

    bad_cols = [c for c in feat_df.columns if not np.isfinite(feat_df[c].values).all()]
    if bad_cols:
        raise ValueError(f"Features com NaN/inf: {bad_cols}.")

    return feat_df.values, list(feat_df.columns), feature_meta


def _add_feature(features, feature_meta, name, values, java_expr):
    if name in features:
        raise ValueError(f"Colisão nos nomes das features: '{name}' já existe.")
    features[name]     = values
    feature_meta[name] = java_expr



def regressao_lasso(df, input_columns, target_column='timeMs', log_target=False):
    n_amostras = len(df)
    print(f"\n  Amostras no dataset: {n_amostras}")

    if n_amostras < 20:
        raise ValueError(f"Dataset demasiado pequeno ({n_amostras} amostras).")

    cv_folds = max(2, min(5, n_amostras // 10))
    if cv_folds < 5:
        print(f"  [aviso] Dataset pequeno — a usar cv={cv_folds} em vez de 5.")

    X_raw = df[input_columns]
    y     = df[target_column].values.astype(float)

    if log_target:
        y_fit = np.log1p(np.clip(y, 1e-3, None))
        print(f"  [log-target] a ajustar em log(timeMs+1); target min={y.min():.1f}, max={y.max():.1f}")
    else:
        y_fit = y

    X_feat, feat_names, feat_meta = gerar_features(X_raw, input_columns)

    scaler   = StandardScaler()
    X_scaled = scaler.fit_transform(X_feat)

    lasso = LassoCV(cv=cv_folds, random_state=42, max_iter=2000, n_alphas=100)
    lasso.fit(X_scaled, y_fit)

    coef_norm      = lasso.coef_
    intercept_norm = lasso.intercept_
    mean_    = scaler.mean_
    std_safe = np.where(scaler.scale_ == 0, 1.0, scaler.scale_)

    coef_orig      = coef_norm / std_safe
    intercept_orig = intercept_norm - np.sum(coef_norm * mean_ / std_safe)

    y_pred = intercept_orig + X_feat @ coef_orig
    ss_res = np.sum((y_fit - y_pred) ** 2)
    ss_tot = np.sum((y_fit - np.mean(y_fit)) ** 2)
    r2 = 1 - ss_res / ss_tot

    if not np.isfinite(r2):
        raise ValueError(f"R² é {r2} após desnormalização.")

    if log_target:
        y_pred_orig = np.expm1(y_pred)
        ss_res_orig = np.sum((y - y_pred_orig) ** 2)
        ss_tot_orig = np.sum((y - np.mean(y)) ** 2)
        r2_orig = 1 - ss_res_orig / ss_tot_orig if ss_tot_orig > 0 else float('nan')
        print(f"  [log-target] R² espaço original (diagnóstico): {r2_orig:.4f}")

    pipe_cv = Pipeline([
        ('scaler', StandardScaler()),
        ('lasso',  Lasso(alpha=lasso.alpha_, max_iter=2000))
    ])
    cv_scores = cross_val_score(
        pipe_cv, X_feat, y_fit,
        cv=KFold(n_splits=cv_folds, shuffle=True, random_state=42),
        scoring='r2'
    )
    r2_cv     = cv_scores.mean()
    r2_cv_std = cv_scores.std()

    selected = [
        (name, coef, feat_meta[name])
        for name, coef in zip(feat_names, coef_orig)
        if abs(coef) > 1e-10
    ]

    return selected, intercept_orig, r2, lasso.alpha_, r2_cv, r2_cv_std



def imprimir_resultados(csv_name, selected, intercept, r2, alpha, r2_cv=None, r2_cv_std=None):
    print(f"\n  Alpha escolhido (LassoCV):              {alpha:.8f}")
    print(f"  R² treino (in-sample):                  {r2:.4f}")
    if r2_cv is not None:
        marca = "✓ BOM" if r2_cv >= 0.85 else ("⚠ MODERADO" if r2_cv >= 0.65 else "✗ FRACO")
        print(f"  R² cross-val (out-of-sample):           {r2_cv:.4f} ± {r2_cv_std:.4f}  [{marca}]  <- prova real")
    print(f"  Features selecionadas pelo LASSO:       {len(selected)}")

    check_r2 = r2_cv if r2_cv is not None else r2
    if check_r2 < 0:
        print(f"  [ERRO CRÍTICO] R² negativo — modelo pior que prever sempre a média.")
    elif check_r2 < 0.85:
        print(f"  [aviso] R² < 0.85 — modelo pode estar a subajustar.")

    print(f"\n  Fórmula de complexidade (features transformadas, não normalizadas):")
    print(f"  timeMs = {intercept:.6f}")
    for name, coef, java_expr in sorted(selected, key=lambda x: abs(x[1]), reverse=True):
        sinal = "+" if coef >= 0 else "-"
        print(f"         {sinal} {abs(coef):.10f} * {name}")


def imprimir_formula_java(csv_name, selected, intercept):
    print(f"\n  -- Fórmula Java para {csv_name} --")
    print(f"  // Cast (double) já incluído. Inputs devem ser passados com o tipo correto.")
    print(f"  double complexity = {intercept:.6f}")
    for name, coef, java_expr in sorted(selected, key=lambda x: abs(x[1]), reverse=True):
        sinal = "+" if coef >= 0 else "-"
        print(f"                   {sinal} {abs(coef):.10f} * ({java_expr})")
    print("                   ;")



# Modelos Javassist → timeMs
print("\n" + "="*65)
print("  SECÇÃO 1: MÉTRICAS JAVASSIST → timeMs")
print("="*65)

# ← ALTERADO: guardar resultados por modelo em vez de reutilizar variáveis soltas
model1_results = {}

for csv_path, target_col in [(PATH_FRACTALS, 'time_ms'), (PATH_DNA, 'time_ms'), (PATH_GRAYSCOTT, 'timeMs')]:
    name = csv_path.split('metrics_')[1].replace('.csv', '')
    print(f"\n{'='*65}\n  WORKLOAD: {name}\n{'='*65}")
    try:
        df = pd.read_csv(csv_path)
        missing = [c for c in METRIC_COLUMNS + [target_col] if c not in df.columns]
        if missing:
            print(f"  ERRO: colunas em falta: {missing}"); continue

        calcular_correlacao_pearson(df, METRIC_COLUMNS, target=target_col)
        selected, intercept, r2, alpha, r2_cv, r2_cv_std = regressao_lasso(df, METRIC_COLUMNS, target_col, log_target=True)
        imprimir_resultados(name, selected, intercept, r2, alpha, r2_cv, r2_cv_std)
        imprimir_formula_java(name, selected, intercept)
        model1_results[name] = (selected, intercept)          # ← NOVO: guardar por nome
        exportar_modelo_json(f"{name}_model1", selected, intercept, log_target=True)  # ← NOVO: exportar aqui
    except FileNotFoundError:
        print(f"  '{csv_path}' não encontrado.")
    except Exception as e:
        import traceback; print(f"  Erro: {e}"); traceback.print_exc()




# INPUTS do request → timeMs  (modelos para o LB)
print("\n\n" + "="*65)
print("  SECÇÃO 2: INPUTS DO REQUEST → timeMs  (modelos para o LB)")
print("  Prever complexidade ANTES de executar o workload")
print("="*65)


# 2A: FRACTALS
print(f"\n{'='*65}\n  FRACTALS — w, h, iterations  →  time_ms\n{'='*65}")
try:
    df_frac = pd.read_csv(PATH_FRACTALS)
    calcular_correlacao_pearson(df_frac, ['w', 'h', 'iterations'], target='time_ms')
    sel, ic, r2, al, r2cv, r2cv_s = regressao_lasso(df_frac, ['w', 'h', 'iterations'], 'time_ms', log_target=True)
    imprimir_resultados("fractals_inputs", sel, ic, r2, al, r2cv, r2cv_s)
    imprimir_formula_java("fractals_inputs", sel, ic)
    sel_frac2, ic_frac2 = sel, ic                             # ← NOVO: guardar
    exportar_modelo_json("fractals_model2", sel_frac2, ic_frac2, log_target=True)  # ← NOVO: exportar aqui
except Exception as e:
    import traceback; print(f"  Erro: {e}"); traceback.print_exc()


# 2B: GRAYSCOTT stop=False
print(f"\n{'='*65}\n  GRAYSCOTT stop=False — size, maxIterations, seedMode_num  →  timeMs\n{'='*65}")
try:
    df_gs = pd.read_csv(PATH_GRAYSCOTT)
    df_gs['seedMode_num'] = df_gs['seedMode'].map({'center': 0, 'ring': 1, 'stripe': 2})
    df_ns = df_gs[df_gs['stopOnExtinction'] == False].copy()
    print(f"  ({len(df_ns)} amostras)")
    calcular_correlacao_pearson(df_ns, ['size', 'maxIterations', 'seedMode_num'], target='timeMs')
    sel, ic, r2, al, r2cv, r2cv_s = regressao_lasso(df_ns, ['size', 'maxIterations', 'seedMode_num'], 'timeMs', log_target=True)
    imprimir_resultados("grayscott_no_stop_inputs", sel, ic, r2, al, r2cv, r2cv_s)
    imprimir_formula_java("grayscott_no_stop_inputs", sel, ic)
    sel_gs_nostop2, ic_gs_nostop2 = sel, ic                   # ← NOVO: guardar
    exportar_modelo_json("grayscott_nostop_model2", sel_gs_nostop2, ic_gs_nostop2, log_target=True)  # ← NOVO
except Exception as e:
    import traceback; print(f"  Erro: {e}"); traceback.print_exc()


# 2C: GRAYSCOTT stop=True
print(f"\n{'='*65}\n  GRAYSCOTT stop=True — size, maxIterations, F, K, seedMode_num  →  timeMs\n{'='*65}")
try:
    df_gs = pd.read_csv(PATH_GRAYSCOTT)
    df_gs['seedMode_num'] = df_gs['seedMode'].map({'center': 0, 'ring': 1, 'stripe': 2})
    df_st = df_gs[df_gs['stopOnExtinction'] == True].copy()
    print(f"  ({len(df_st)} amostras | timeMs: min={df_st['timeMs'].min()}, "
          f"max={df_st['timeMs'].max()}, média={df_st['timeMs'].mean():.0f})")
    calcular_correlacao_pearson(df_st, ['size', 'maxIterations', 'F', 'K', 'seedMode_num'], target='timeMs')
    sel, ic, r2, al, r2cv, r2cv_s = regressao_lasso(
        df_st, ['size', 'maxIterations', 'F', 'K', 'seedMode_num'], 'timeMs', log_target=True
    )
    imprimir_resultados("grayscott_stop_inputs", sel, ic, r2, al, r2cv, r2cv_s)
    imprimir_formula_java("grayscott_stop_inputs", sel, ic)
    sel_gs_stop2, ic_gs_stop2 = sel, ic                       # ← NOVO: guardar
    exportar_modelo_json("grayscott_stop_model2", sel_gs_stop2, ic_gs_stop2, log_target=True)  # ← NOVO
except Exception as e:
    import traceback; print(f"  Erro: {e}"); traceback.print_exc()


# 2D: DNA Modelo 2
print(f"\n{'='*65}")
print(f"  DNA (Modelo 2) — inputs → time_ms")
print(f"{'='*65}")
try:
    df_dna = pd.read_csv(PATH_DNA)
    if len(df_dna) > 3000:
        df_dna = df_dna.sample(3000, random_state=42).reset_index(drop=True)
        print(f"  [sample] DNA dataset subamostrado para 3000 linhas")

    def limpar_seq(s):
        return s.split(':', 1)[-1] if ':' in s else s

    def gc_content(s):
        s = s.upper()
        return (s.count('G') + s.count('C')) / len(s) if len(s) > 0 else 0.0

    def entropia(s):
        s = s.upper()
        return -sum(
            (s.count(b) / len(s)) * np.log2(s.count(b) / len(s) + 1e-9)
            for b in 'ATGC'
        ) if len(s) > 0 else 0.0

    def jaccard_kmer(s1, s2, k):
        set1 = set(s1[i:i+k] for i in range(len(s1) - k + 1))
        set2 = set(s2[i:i+k] for i in range(len(s2) - k + 1))
        uniao = set1 | set2
        return len(set1 & set2) / len(uniao) if uniao else 0.0

    seq1_raw = df_dna['seq1'].apply(limpar_seq)
    seq2_raw = df_dna['seq2'].apply(limpar_seq)

    df_dna['len1']        = seq1_raw.str.len().astype(float)
    df_dna['len2']        = seq2_raw.str.len().astype(float)
    df_dna['stop_num']    = df_dna['stopOnFirst'].astype(int)
    df_dna['gc1']         = seq1_raw.apply(gc_content)
    df_dna['gc2']         = seq2_raw.apply(gc_content)
    df_dna['entropy1']    = seq1_raw.apply(entropia)
    df_dna['entropy2']    = seq2_raw.apply(entropia)
    df_dna['len_produto'] = df_dna['len1'] * df_dna['len2']
    df_dna['gc_diff']     = (df_dna['gc1'] - df_dna['gc2']).abs()

    df_dna['sim_3mer']  = [jaccard_kmer(s1, s2, 3)  for s1, s2 in zip(seq1_raw, seq2_raw)]
    df_dna['sim_5mer']  = [jaccard_kmer(s1, s2, 5)  for s1, s2 in zip(seq1_raw, seq2_raw)]
    df_dna['sim_10mer'] = [jaccard_kmer(s1, s2, 10) for s1, s2 in zip(seq1_raw, seq2_raw)]

    COLS_SEM_KMERS = [
        'len1', 'len2', 'minLength', 'stop_num',
        'gc1', 'gc2', 'entropy1', 'entropy2',
        'len_produto', 'gc_diff'
    ]

    print(f"\n  --- MODELO A: sem k-mer similarity ---")
    calcular_correlacao_pearson(df_dna, COLS_SEM_KMERS, target='time_ms')
    sel_a, ic_a, r2_a, al_a, r2cv_a, r2cv_s_a = regressao_lasso(df_dna, COLS_SEM_KMERS, 'time_ms', log_target=True)
    imprimir_resultados("dna_inputs_sem_kmers", sel_a, ic_a, r2_a, al_a, r2cv_a, r2cv_s_a)
    imprimir_formula_java("dna_inputs_sem_kmers", sel_a, ic_a)

    COLS_COM_KMERS = COLS_SEM_KMERS + ['sim_3mer', 'sim_5mer', 'sim_10mer']

    print(f"\n  --- MODELO B: com k-mer similarity ---")
    calcular_correlacao_pearson(df_dna, COLS_COM_KMERS, target='time_ms')
    sel_b, ic_b, r2_b, al_b, r2cv_b, r2cv_s_b = regressao_lasso(df_dna, COLS_COM_KMERS, 'time_ms', log_target=True)
    imprimir_resultados("dna_inputs_com_kmers", sel_b, ic_b, r2_b, al_b, r2cv_b, r2cv_s_b)
    imprimir_formula_java("dna_inputs_com_kmers", sel_b, ic_b)

    print(f"\n  {'='*50}")
    print(f"  COMPARAÇÃO FINAL — DNA Modelo 2")
    print(f"  {'='*50}")
    print(f"  Modelo A (sem k-mers): R² CV = {r2cv_a:.4f} ± {r2cv_s_a:.4f}")
    print(f"  Modelo B (com k-mers): R² CV = {r2cv_b:.4f} ± {r2cv_s_b:.4f}")
    ganho = r2cv_b - r2cv_a

    # ← ALTERADO: threshold 0.1 e exportação condicional correcta
    if ganho > 0.1:
        print(f"  Ganho com k-mers: +{ganho:.4f}  → USAR MODELO B em produção")
        print(f"  (overhead de k-mers em Java justificado pelo ganho de accuracy)")
        exportar_modelo_json("dna_model2", sel_b, ic_b, log_target=True)
    else:
        print(f"  Ganho com k-mers: {ganho:+.4f}  → USAR MODELO A em produção")
        print(f"  (k-mers não acrescentam suficiente — evitar overhead em Java)")
        exportar_modelo_json("dna_model2", sel_a, ic_a, log_target=True)

except FileNotFoundError:
    print(f"  'metrics_dna.csv' não encontrado.")
except Exception as e:
    import traceback; print(f"  Erro: {e}"); traceback.print_exc()