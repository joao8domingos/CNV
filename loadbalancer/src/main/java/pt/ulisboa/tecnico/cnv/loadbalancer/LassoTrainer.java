package pt.ulisboa.tecnico.cnv.loadbalancer;

/**
 * LASSO coordinate descent com warm start.
 * Objectivo: (1/2n)||y - X@b||² + lambda * ||b||₁
 */
public class LassoTrainer {

    private static final int    MAX_ITER    = 500;
    private static final double CONV_THRESH = 1e-6;

    public static class TrainResult {
        public final double[] coefs;
        public final double   intercept;
        public TrainResult(double[] coefs, double intercept) {
            this.coefs = coefs; this.intercept = intercept;
        }
    }

    public static TrainResult fit(double[][] X, double[] y, double[] initCoefs) {
        int n = X.length;
        if (n == 0) return new TrainResult(new double[0], 0.0);
        int p = X[0].length;
        if (p == 0) return new TrainResult(new double[0], mean(y));

        double[] meanX = new double[p];
        double[] stdX  = new double[p];
        double   meanY = mean(y);

        for (int j = 0; j < p; j++) {
            double sum = 0, sumSq = 0;
            for (int i = 0; i < n; i++) { sum += X[i][j]; sumSq += X[i][j]*X[i][j]; }
            meanX[j] = sum / n;
            double var = sumSq / n - meanX[j] * meanX[j];
            stdX[j] = (var > 1e-12) ? Math.sqrt(var) : 1.0;
        }

        double[][] Xs = new double[n][p];
        double[]   ys = new double[n];
        for (int i = 0; i < n; i++) {
            ys[i] = y[i] - meanY;
            for (int j = 0; j < p; j++)
                Xs[i][j] = (X[i][j] - meanX[j]) / stdX[j];
        }

        // Warm start: coef_normalizado[j] = coef_original[j] * std[j]
        double[] coef = new double[p];
        if (initCoefs != null && initCoefs.length == p)
            for (int j = 0; j < p; j++) coef[j] = initCoefs[j] * stdX[j];

        double[] xjSq = new double[p];
        for (int j = 0; j < p; j++) {
            double s = 0;
            for (int i = 0; i < n; i++) s += Xs[i][j] * Xs[i][j];
            xjSq[j] = s / n;
        }

        // lambda = lambda_max * 0.01
        double lambdaMax = 0;
        for (int j = 0; j < p; j++) {
            double xty = 0;
            for (int i = 0; i < n; i++) xty += Xs[i][j] * ys[i];
            lambdaMax = Math.max(lambdaMax, Math.abs(xty) / n);
        }
        double lambda = lambdaMax * 0.01;

        double[] r = new double[n];
        for (int i = 0; i < n; i++) {
            double pred = 0;
            for (int j = 0; j < p; j++) pred += Xs[i][j] * coef[j];
            r[i] = ys[i] - pred;
        }

        for (int iter = 0; iter < MAX_ITER; iter++) {
            double maxDelta = 0.0;
            for (int j = 0; j < p; j++) {
                if (xjSq[j] < 1e-12) continue;
                double old = coef[j];
                double rho = 0;
                for (int i = 0; i < n; i++) rho += Xs[i][j] * (r[i] + Xs[i][j] * old);
                rho /= n;
                double newCoef = softThreshold(rho, lambda) / xjSq[j];
                coef[j] = newCoef;
                double delta = newCoef - old;
                if (Math.abs(delta) > 1e-14)
                    for (int i = 0; i < n; i++) r[i] -= Xs[i][j] * delta;
                maxDelta = Math.max(maxDelta, Math.abs(delta));
            }
            if (maxDelta < CONV_THRESH) break;
        }

        double[] coefsOrig = new double[p];
        for (int j = 0; j < p; j++) coefsOrig[j] = coef[j] / stdX[j];

        double intercept = meanY;
        for (int j = 0; j < p; j++) intercept -= coefsOrig[j] * meanX[j];

        return new TrainResult(coefsOrig, intercept);
    }

    private static double softThreshold(double z, double g) {
        if (z >  g) return z - g;
        if (z < -g) return z + g;
        return 0.0;
    }

    private static double mean(double[] a) {
        if (a.length == 0) return 0.0;
        double s = 0; for (double v : a) s += v; return s / a.length;
    }
}