package pt.ulisboa.tecnico.cnv.javassist;

import java.util.HashMap;
import java.util.Map;

/**
 * Avalia a fórmula de complexidade (Modelo 1: Javassist → complexity).
 *
 * Cada workload usa apenas as métricas Javassist que o LASSO seleccionou:
 *  - Fractals:  blocks (log), methods (raw), branches (log)
 *  - GrayScott: blocks (log), methods (raw), insts (log), reads (log), branches (log)
 *  - DNA:       0.0 — modelo inutilizável até melhor dataset (R²=-0.03)
 *
 * stats[] = [blocks, methods, insts, reads, writes, branches]  (índices 0..5)
 */
public class ModelEvaluator {

    // Avaliação genérica da fórmula
    // intercept + Σ (coeficiente × valor da feature)
    public static double evaluate(ModelCoefficients model,
                                  Map<String, Double> featureValues) {
        double result = model.getIntercept();

        for (ModelCoefficients.Feature f : model.getFeatures()) {
            Double fv = featureValues.get(f.name);
            if (fv != null) {
                result += f.coefficient * fv;
            } else {
                System.err.println("[ModelEvaluator] Feature não encontrada no mapa: '"
                    + f.name + "' — verifica se buildFeatures* cobre esta feature.");
            }
        }

        if (model.isLogTarget()) {
            return Math.max(0.0, Math.expm1(result)); // decode from log1p space
        }
        return Math.max(0.0, result); // complexidade nunca negativa
    }

    // Fractals Model 1
    // Variáveis usadas: blocks (log-base), methods (raw), branches (log-base)
    // stats = [blocks(0), methods(1), insts(2), reads(3), writes(4), branches(5)]
    public static Map<String, Double> buildFeaturesFractalsModel1(long[] stats) {
        double logBlocks   = Math.log((double) stats[0] + 1); // log-base (max > 1e4)
        double dMethods    = (double) stats[1];                // raw      (max = 1.0)
        double logInsts    = Math.log((double) stats[2] + 1);
        double logBranches = Math.log((double) stats[5] + 1); // log-base (max > 1e4)

        return buildFeaturesFromBases(
            new String[] { "blocks",   "methods", "insts",  "branches"  },
            new double[]  { logBlocks,  dMethods, logInsts,   logBranches },
            new boolean[] { true,       false,     true ,     true        }
        );
    }


    // GrayScott Model 1
    // Variáveis usadas: blocks, methods, insts, reads, branches
    //                   (writes é sempre 0 no GrayScott — não contribui)
    public static Map<String, Double> buildFeaturesGrayScottModel1(long[] stats) {
        double logBlocks   = Math.log((double) stats[0] + 1); // log-base
        double dMethods    = (double) stats[1];                // raw
        double logInsts    = Math.log((double) stats[2] + 1); // log-base
        double logReads    = Math.log((double) stats[3] + 1); // log-base
        double logBranches = Math.log((double) stats[5] + 1); // log-base

        return buildFeaturesFromBases(
            new String[] { "blocks",   "methods",  "insts",    "reads",    "branches"  },
            new double[]  { logBlocks,  dMethods,   logInsts,   logReads,   logBranches },
            new boolean[] { true,       false,      true,       true,       true        }
        );
    }


    // DNA Model 1 — agora válido: R² CV = 0.8630
    public static Map<String, Double> buildFeaturesDnaModel1(long[] stats) {
        double logBlocks   = Math.log((double) stats[0] + 1); // log-base
        double dMethods    = (double) stats[1];                // raw
        double logInsts    = Math.log((double) stats[2] + 1); // log-base
        double dReads      = (double) stats[3];                // raw
        double dWrites     = (double) stats[4];                // raw
        double logBranches = Math.log((double) stats[5] + 1); // log-base

        return buildFeaturesFromBases(
            new String[] { "blocks",   "methods", "insts",   "reads", "writes", "branches"  },
            new double[]  { logBlocks,  dMethods,  logInsts,  dReads,  dWrites,  logBranches },
            new boolean[] { true,       false,     true,      false,   false,    true        }
        );
    }


    // Fractals Model 2 — HTTP request inputs → estimated complexity
    // Variables: w, h, iterations (all raw integer params)
    public static Map<String, Double> buildFeaturesFractalsModel2(int w, int h, int iterations) {
        return buildFeaturesFromBases(
            new String[]  { "w",        "h",        "iterations"       },
            new double[]  { (double)w,  (double)h,  (double)iterations },
            new boolean[] { false,      false,      false              }
        );
    }

    // GrayScott NoStop Model 2 — HTTP request inputs → estimated complexity
    // Variables: size, maxIterations, seedMode_num (all raw)
    public static Map<String, Double> buildFeaturesGrayScottNoStopModel2(
            int size, int maxIterations, int seedMode_num) {
        return buildFeaturesFromBases(
            new String[]  { "size",        "maxIterations",         "seedMode_num"          },
            new double[]  { (double)size,  (double)maxIterations,   (double)seedMode_num    },
            new boolean[] { false,         false,                   false                   }
        );
    }

    // GrayScott Stop Model 2 — HTTP request inputs → estimated complexity
    // Variables: size, maxIterations (raw ints), F, K (raw doubles), seedMode_num (raw int)
    public static Map<String, Double> buildFeaturesGrayScottStopModel2(
            int size, int maxIterations, double F, double K, int seedMode_num) {
        return buildFeaturesFromBases(
            new String[]  { "size",        "maxIterations",       "F",   "K",   "seedMode_num"       },
            new double[]  { (double)size,  (double)maxIterations,  F,     K,    (double)seedMode_num },
            new boolean[] { false,         false,                  false, false, false               }
        );
    }

    public static Map<String, Double> buildFeaturesDnaModel2(double[] raw) {return buildFeaturesFromBases(
            // Ordem tem de ser IGUAL a COLS_SEM_KMERS do lasso.py
            new String[]{"len1", "len2", "minLength", "stop_num",
                        "gc1", "gc2", "entropy1", "entropy2",
                        "len_produto", "gc_diff"},
            new double[]{
                raw[DnaFeaturesUtil.IDX_LEN1],
                raw[DnaFeaturesUtil.IDX_LEN2],
                raw[DnaFeaturesUtil.IDX_MIN_LENGTH],              
                raw[DnaFeaturesUtil.IDX_STOP_NUM],                
                raw[DnaFeaturesUtil.IDX_GC1],
                raw[DnaFeaturesUtil.IDX_GC2],
                raw[DnaFeaturesUtil.IDX_ENTROPY1],
                raw[DnaFeaturesUtil.IDX_ENTROPY2],
                Math.log(raw[DnaFeaturesUtil.IDX_LEN_PROD] + 1),
                raw[DnaFeaturesUtil.IDX_GC_DIFF]
            },
            new boolean[]{false, false, false, false,
                        false, false, false, false,
                        true,  false}
        );
    }


    // Builder genérico de features a partir das bases transformadas.
    //
    // Para cada variável gera:
    //   - linear:       base
    //   - quadrático:   base^2
    //   - cúbico:       base^3
    //   - log adicional: log(base+1)  — só se isLogBase=false
    //     (se já é log-base, log(log+1) não faz sentido)
    //
    // Para cada par (i, j) gera:
    //   - interacção:   base_i * base_j
    //
    // Os nomes das features são os mesmos que o gerar_features() do lasso.py
    // gera, garantindo que o JSON carregado e os valores aqui calculados
    // correspondem exactamente.
    private static Map<String, Double> buildFeaturesFromBases(
            String[]  names,
            double[]  bases,
            boolean[] isLogBase) {

        Map<String, Double> features = new HashMap<>();

        // Termos individuais
        for (int i = 0; i < names.length; i++) {
            double b = bases[i];
            String n = names[i];

            features.put(n,                   b);
            features.put(n + "^2",            b * b);
            features.put(n + "^3",            b * b * b);

            if (!isLogBase[i]) {
                // Só para variáveis com base raw (não log-transformadas)
                features.put("log(" + n + "+1)", Math.log(b + 1));
            }
        }

        // Interacções de pares
        for (int i = 0; i < names.length; i++) {
            for (int j = i + 1; j < names.length; j++) {
                features.put(names[i] + "*" + names[j], bases[i] * bases[j]);
            }
        }

        return features;
    }
}