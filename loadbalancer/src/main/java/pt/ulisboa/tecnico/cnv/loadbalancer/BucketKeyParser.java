package pt.ulisboa.tecnico.cnv.loadbalancer;

import pt.ulisboa.tecnico.cnv.javassist.DnaFeaturesUtil;
import pt.ulisboa.tecnico.cnv.javassist.ModelEvaluator;

import java.util.HashMap;
import java.util.Map;

/**
 * Converte bucket keys das tabelas de cache em feature maps para retreino.
 */
public class BucketKeyParser {

    /** "W=800#H=600#I=1000"  (I é o tiered bucket das iterations) */
    public static Map<String, Double> parseFractals(String bucketKey) {
        Map<String, String> kv = kv(bucketKey);
        return ModelEvaluator.buildFeaturesFractalsModel2(
            Integer.parseInt(kv.get("W")),
            Integer.parseInt(kv.get("H")),
            Integer.parseInt(kv.get("I")));
    }

    /** "S=256#I=5000#F=0.030#K=0.062#E=false#SM=0" */
    public static Map<String, Double> parseGsNostop(String bucketKey) {
        Map<String, String> kv = kv(bucketKey);
        return ModelEvaluator.buildFeaturesGrayScottNoStopModel2(
            (int) Double.parseDouble(kv.get("S")),
            (int) Double.parseDouble(kv.get("I")),
            Integer.parseInt(kv.get("SM")));
    }

    /** "S=256#I=500#F=0.030#K=0.062#E=true#SM=0" */
    public static Map<String, Double> parseGsStop(String bucketKey) {
        Map<String, String> kv = kv(bucketKey);
        return ModelEvaluator.buildFeaturesGrayScottStopModel2(
            (int) Double.parseDouble(kv.get("S")),
            (int) Double.parseDouble(kv.get("I")),
            Double.parseDouble(kv.get("F")),
            Double.parseDouble(kv.get("K")),
            Integer.parseInt(kv.get("SM")));
    }

    /** "L1=450#L2=450#GC1=0.50#GC2=0.45#E1=1.80#E2=1.90#LP=202500#GCD=0.05#ML=6#SOF=0" */
    public static Map<String, Double> parseDna(String bucketKey) {
        Map<String, String> kv = kv(bucketKey);
        double[] raw = new double[DnaFeaturesUtil.NUM_FEATURES];
        raw[DnaFeaturesUtil.IDX_LEN1]       = Double.parseDouble(kv.get("L1"));
        raw[DnaFeaturesUtil.IDX_LEN2]       = Double.parseDouble(kv.get("L2"));
        raw[DnaFeaturesUtil.IDX_GC1]        = Double.parseDouble(kv.get("GC1"));
        raw[DnaFeaturesUtil.IDX_GC2]        = Double.parseDouble(kv.get("GC2"));
        raw[DnaFeaturesUtil.IDX_ENTROPY1]   = Double.parseDouble(kv.get("E1"));
        raw[DnaFeaturesUtil.IDX_ENTROPY2]   = Double.parseDouble(kv.get("E2"));
        raw[DnaFeaturesUtil.IDX_LEN_PROD]   = Double.parseDouble(kv.get("LP"));
        raw[DnaFeaturesUtil.IDX_GC_DIFF]    = Double.parseDouble(kv.get("GCD"));
        raw[DnaFeaturesUtil.IDX_MIN_LENGTH] = Double.parseDouble(kv.get("ML"));
        raw[DnaFeaturesUtil.IDX_STOP_NUM]   = Double.parseDouble(kv.get("SOF"));
        return ModelEvaluator.buildFeaturesDnaModel2(raw);
    }

    private static Map<String, String> kv(String key) {
        Map<String, String> m = new HashMap<>();
        for (String pair : key.split("#")) {
            int eq = pair.indexOf('=');
            if (eq > 0) m.put(pair.substring(0, eq).trim(), pair.substring(eq+1).trim());
        }
        return m;
    }
}