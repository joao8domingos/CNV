package pt.ulisboa.tecnico.cnv.javassist;

public class DnaFeaturesUtil {

    public static final int IDX_LEN1       = 0;
    public static final int IDX_LEN2       = 1;
    public static final int IDX_STOP_NUM   = 2;
    public static final int IDX_GC1        = 3;
    public static final int IDX_GC2        = 4;
    public static final int IDX_ENTROPY1   = 5;
    public static final int IDX_ENTROPY2   = 6;
    public static final int IDX_LEN_PROD   = 7;
    public static final int IDX_GC_DIFF    = 8;
    public static final int IDX_MIN_LENGTH = 9;
    public static final int NUM_FEATURES   = 10;

    /**
     * Calcula todas as features a partir das sequências já parseadas
     * (sem prefixo de nome, uppercase).
     */
    public static double[] computeRawFeatures(
            String seq1, String seq2, int minLength, boolean stopOnFirst) {

        double gc1 = gcContent(seq1);
        double gc2 = gcContent(seq2);

        double[] f = new double[NUM_FEATURES];
        f[IDX_LEN1]       = seq1.length();
        f[IDX_LEN2]       = seq2.length();
        f[IDX_STOP_NUM]   = stopOnFirst ? 1.0 : 0.0;
        f[IDX_GC1]        = gc1;
        f[IDX_GC2]        = gc2;
        f[IDX_ENTROPY1]   = entropy(seq1);
        f[IDX_ENTROPY2]   = entropy(seq2);
        f[IDX_LEN_PROD]   = (double) seq1.length() * seq2.length();
        f[IDX_GC_DIFF]    = Math.abs(gc1 - gc2);
        f[IDX_MIN_LENGTH] = minLength;
        return f;
    }

    /**
     * Constrói a chave DynamoDB com bucketing de todas as features contínuas.
     */
    public static String buildBucketKey(double[] f, boolean stopOnFirst) {
        //int    bLen1  = semitieredBucket((int) f[IDX_LEN1]);
        //int    bLen2  = semitieredBucket((int) f[IDX_LEN2]);
        //int    bML    = roundTo((int) f[IDX_MIN_LENGTH], 3);
        //int    sof    = stopOnFirst ? 1 : 0;
        //double bGc1   = roundToDouble(f[IDX_GC1],      0.05);
        //double bGc2   = roundToDouble(f[IDX_GC2],      0.05);
        //double bEnt1  = roundToDouble(f[IDX_ENTROPY1], 0.1);
        //double bEnt2  = roundToDouble(f[IDX_ENTROPY2], 0.1);
        //long   bLProd = semitieredBucketLong((long) f[IDX_LEN_PROD]);
        //double bGcDif = roundToDouble(f[IDX_GC_DIFF],  0.05);

        int    bLen1  = semitieredBucket((int) f[IDX_LEN1]);
        int    bLen2  = semitieredBucket((int) f[IDX_LEN2]);
        int    bML    = (int) Math.round(f[IDX_MIN_LENGTH] / 3.0) * 3;
        int    sof    = stopOnFirst ? 1 : 0;
        double bGc1   = Math.round(f[IDX_GC1]      / 0.05) * 0.05;
        double bGc2   = Math.round(f[IDX_GC2]      / 0.05) * 0.05;
        double bEnt1  = Math.round(f[IDX_ENTROPY1] / 0.1)  * 0.1;
        double bEnt2  = Math.round(f[IDX_ENTROPY2] / 0.1)  * 0.1;
        long   bLProd = semitieredBucketLong((long) f[IDX_LEN_PROD]);
        double bGcDif = Math.round(f[IDX_GC_DIFF]  / 0.05) * 0.05;

        return String.format(
            "L1=%d#L2=%d#GC1=%.2f#GC2=%.2f#E1=%.2f#E2=%.2f#LP=%d#GCD=%.2f#ML=%d#SOF=%d",
            bLen1, bLen2, bGc1, bGc2, bEnt1, bEnt2, bLProd, bGcDif, bML, sof
        );
    }

    public static double gcContent(String seq) {
        if (seq.isEmpty()) return 0.0;
        int gc = 0;
        for (char c : seq.toCharArray()) {
            if (c == 'G' || c == 'C' || c == 'g' || c == 'c') gc++;
        }
        return (double) gc / seq.length();
    }

    public static double entropy(String seq) {
        if (seq.isEmpty()) return 0.0;
        int n = seq.length();
        int a = 0, t = 0, g = 0, c = 0;
        for (char ch : seq.toUpperCase().toCharArray()) {
            switch (ch) {
                case 'A': a++; break;
                case 'T': t++; break;
                case 'G': g++; break;
                case 'C': c++; break;
            }
        }
        double h = 0.0;
        for (int count : new int[]{a, t, g, c}) {
            if (count > 0) {
                double p = (double) count / n;
                h -= p * (Math.log(p) / Math.log(2));
            }
        }
        return h;
    }

    public static int roundTo(int value, int interval) {
        return (int) Math.ceil((double) value / interval) * interval;
    }

    public static double roundToDouble(double value, double interval) {
        return Math.ceil(value / interval) * interval;
    }

    public static long roundToLong(long value, long interval) {
        return (long) Math.ceil((double) value / interval) * interval;
    }

    /**
     * Tiered/variable-step bucket: the step size grows by 10× per decade.
     * Suitable for parameters that span multiple orders of magnitude.
     * Values are rounded UP to the next decade boundary (ceiling).
     *
     * Examples: 5→5, 10→10, 91→100, 99→100, 100→100, 901→1000, 1000→1000
     * Fractals iterations 10–1,000,000 → ~47 distinct buckets (vs ~20,000 with gap=50).
     */
    public static int tieredBucket(int value) {
        if (value <= 0) return 0;
        int step = 1;
        while (step * 10 <= value) step *= 10;
        return (int) Math.ceil((double) value / step) * step;
    }

    /** Same as {@link #tieredBucket(int)} but for long values (e.g. len_product). */
    public static long tieredBucketLong(long value) {
        if (value <= 0L) return 0L;
        long step = 1L;
        while (step * 10L <= value) step *= 10L;
        return (long) Math.ceil((double) value / step) * step;
    }

    public static int semitieredBucket(int value) {
        if (value <= 0) return 0;
    
        int i = 1;
        int magnitude = 10;
        while (magnitude <= value) {
            magnitude *= 10;
            i++;
        }
    
        double step = Math.pow(10, i) / Math.pow(2, i);
        return (int) (Math.round(value / step) * step);
    }
    
    public static long semitieredBucketLong(long value) {
        if (value <= 0L) return 0L;
    
        int i = 1;
        long magnitude = 10L;
        while (magnitude <= value) {
            magnitude *= 10L;
            i++;
        }
    
        double step = Math.pow(10, i) / Math.pow(2, i);
        return (long) (Math.round(value / step) * step);
    }
}