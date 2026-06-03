package pt.ulisboa.tecnico.cnv.javassist;

import java.util.List;
import java.util.Collections;

/**
 * Representa os coeficientes de um modelo LASSO carregado de um ficheiro JSON.
 * Imutável por design — substituída atomicamente quando o OLS retreina.
 *
 * Estrutura correspondente ao JSON gerado pelo lasso.py:
 * {
 *   "modelName": "fractals_model1",
 *   "intercept": 7015.117417,
 *   "features": [
 *     { "name": "log(branches+1)", "coefficient": -20.03, "javaExpr": "Math.log(...)" },
 *     ...
 *   ]
 * }
 */
public class ModelCoefficients {

    /** Uma feature seleccionada pelo LASSO com o seu coeficiente. */
    public static class Feature {
        public final String name;         // ex: "log(branches+1)"
        public final double coefficient;  // coeficiente desnormalizado
        public final String javaExpr;     // ex: "Math.log((double)branches + 1)"

        public Feature(String name, double coefficient, String javaExpr) {
            this.name        = name;
            this.coefficient = coefficient;
            this.javaExpr    = javaExpr;
        }
    }

    private final String        modelName;
    private final double        intercept;
    private final boolean       logTarget;
    private final List<Feature> features;

    public ModelCoefficients(String modelName, double intercept, boolean logTarget, List<Feature> features) {
        this.modelName = modelName;
        this.intercept = intercept;
        this.logTarget = logTarget;
        this.features  = Collections.unmodifiableList(features);
    }

    public String        getModelName() { return modelName; }
    public double        getIntercept() { return intercept; }
    public boolean       isLogTarget()  { return logTarget; }
    public List<Feature> getFeatures()  { return features;  }

    /** Número de features seleccionadas pelo LASSO. */
    public int size() { return features.size(); }

    
    @Override
    public String toString() { // Para debug
        StringBuilder sb = new StringBuilder();
        sb.append("ModelCoefficients{").append(modelName)
          .append(", intercept=").append(intercept)
          .append(", features=").append(features.size()).append("}");
        return sb.toString();
    }
}