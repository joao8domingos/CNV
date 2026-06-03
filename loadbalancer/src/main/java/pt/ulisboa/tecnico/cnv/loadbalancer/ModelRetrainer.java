package pt.ulisboa.tecnico.cnv.loadbalancer;

import pt.ulisboa.tecnico.cnv.javassist.DnaFeaturesUtil;
import pt.ulisboa.tecnico.cnv.javassist.MetricsRepository;
import pt.ulisboa.tecnico.cnv.javassist.ModelCoefficients;
import pt.ulisboa.tecnico.cnv.javassist.ModelEvaluator;
import pt.ulisboa.tecnico.cnv.javassist.ModelLoader;

import software.amazon.awssdk.auth.credentials.EnvironmentVariableCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.BatchWriteItemResponse;
import software.amazon.awssdk.services.dynamodb.model.PutRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanResponse;
import software.amazon.awssdk.services.dynamodb.model.WriteRequest;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Gere o retreino online dos 4 Modelos 2.
 *
 * Escala dos targets:
 *  - Fractals / GrayScott: millisegundos (System.currentTimeMillis())
 *  - DNA: nanossegundos / 1_000_000 ≈ ms (mesmo que o cache DynamoDB armazena)
 *
 * 
 * 
 */

public class ModelRetrainer {

    // Tabelas DynamoDB 
    static final String TABLE_BASE_FRACTALS  = "CNV-TrainingBase-Fractals";
    static final String TABLE_BASE_GS_NOSTOP = "CNV-TrainingBase-GrayScott-NoStop";
    static final String TABLE_BASE_GS_STOP   = "CNV-TrainingBase-GrayScott-Stop";
    static final String TABLE_BASE_DNA       = "CNV-TrainingBase-DNA";

    static final String TABLE_CACHE_FRACTALS  = "CNV-Metrics-Fractals";
    static final String TABLE_CACHE_GRAYSCOTT = "CNV-Metrics-GrayScott";
    static final String TABLE_CACHE_DNA       = "CNV-Metrics-DNA";

    // Constantes 
    private static final int    MIN_REQUESTS_CACHE = 3;
    private static final int    MAX_NOVOS          = 2000;
    private static final double FRAC_NOVOS         = 0.15;

    // Modelos (hot-swap atómico) 
    private final AtomicReference<ModelCoefficients> fractalsModel;
    private final AtomicReference<ModelCoefficients> gsNostopModel;
    private final AtomicReference<ModelCoefficients> gsStopModel;
    private final AtomicReference<ModelCoefficients> dnaModel;

    // Fila de retreino (sem duplicados) 
    private final LinkedBlockingQueue<String> retrainQueue = new LinkedBlockingQueue<>();
    private final Set<String>                 queued       = ConcurrentHashMap.newKeySet();

    private final DynamoDbClient dynamo;


    public ModelRetrainer() {
        this.fractalsModel = new AtomicReference<>(ModelLoader.load("/models/fractals_model2.json"));
        this.gsNostopModel = new AtomicReference<>(ModelLoader.load("/models/grayscott_nostop_model2.json"));
        this.gsStopModel   = new AtomicReference<>(ModelLoader.load("/models/grayscott_stop_model2.json"));
        this.dnaModel      = new AtomicReference<>(ModelLoader.load("/models/dna_model2.json"));

        this.dynamo = DynamoDbClient.builder()
            .region(Region.US_EAST_1)
            .credentialsProvider(EnvironmentVariableCredentialsProvider.create())
            .build();
    }

    // Carrega dados base se as tabelas estiverem vazias. 
    public void init() {
        uploadIfEmpty(TABLE_BASE_FRACTALS,  "/training/training_fractals.csv");
        uploadIfEmpty(TABLE_BASE_GS_NOSTOP, "/training/training_grayscott_nostop.csv");
        uploadIfEmpty(TABLE_BASE_GS_STOP,   "/training/training_grayscott_stop.csv");
        uploadIfEmpty(TABLE_BASE_DNA,       "/training/training_dna.csv");
        System.out.println("[Retrainer] init() concluído.");
    }

    // Inicializa a thread de fundo. 
    public void start() {
        Thread t = new Thread(this::retrainLoop, "model-retrainer");
        t.setDaemon(true);
        t.start();
        System.out.println("[Retrainer] Thread de retreino iniciada.");
    }

    // Devolve o modelo actual para o variant.
    public ModelCoefficients getModel(String variant) {
        switch (variant) {
            case "fractals":         return fractalsModel.get();
            case "grayscott_nostop": return gsNostopModel.get();
            case "grayscott_stop":   return gsStopModel.get();
            case "dna":              return dnaModel.get();
            default:                 return fractalsModel.get();
        }
    }

    // Agenda retreino (idempotente).
    public void scheduleRetrain(String variant) {
        if (queued.add(variant)) {
            retrainQueue.offer(variant);
            System.out.println("[Retrainer] Retreino agendado: " + variant);
        }
    }

    // Loop de fundo 

    private void retrainLoop() {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                String variant = retrainQueue.take();
                queued.remove(variant);
                System.out.println("[Retrainer] A retreinar: " + variant);
                retrain(variant);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                System.err.println("[Retrainer] Erro: " + e.getMessage());
                e.printStackTrace();
            }
        }
    }

    // Retreino 

    private void retrain(String variant) {
        ModelCoefficients current  = getModel(variant);
        boolean           logTarget = current.isLogTarget();

        // 1. Dados base
        List<TrainingSample> base = scanBaseTable(variant, logTarget);
        if (base.isEmpty()) {
            System.err.println("[Retrainer] Sem dados base para " + variant + " — a saltar.");
            return;
        }

        // 2. Dados novos da cache/dynamo
        int nNovos = (int) Math.min(MAX_NOVOS, Math.max(50, base.size() * FRAC_NOVOS));
        List<TrainingSample> cache = scanCacheTable(variant, logTarget, nNovos);

        // 3. Dataset combinado
        List<TrainingSample> dataset = new ArrayList<>(base);
        dataset.addAll(cache);
        int n = dataset.size();
        System.out.printf("[Retrainer] '%s': %d base + %d cache = %d total%n",
            variant, base.size(), cache.size(), n);

        // 4. Nomes das features (ordem alfabética)
        String[] names = getFeatureNames(variant);
        int p = names.length;
        if (p == 0) return;

        // 5. Construir X e y
        double[][] X = new double[n][p];
        double[]   y = new double[n];
        for (int i = 0; i < n; i++) {
            TrainingSample s = dataset.get(i);
            y[i] = s.target;
            for (int j = 0; j < p; j++)
                X[i][j] = s.features.getOrDefault(names[j], 0.0);
        }

        // 6. Warm start
        Map<String, Double> coefMap = new HashMap<>();
        for (ModelCoefficients.Feature f : current.getFeatures())
            coefMap.put(f.name, f.coefficient);
        double[] initCoefs = new double[p];
        for (int j = 0; j < p; j++)
            initCoefs[j] = coefMap.getOrDefault(names[j], 0.0);

        // 7. Treinar
        LassoTrainer.TrainResult result = LassoTrainer.fit(X, y, initCoefs);

        // 8. Construir novo ModelCoefficients
        Map<String, String> oldExprs = new HashMap<>();
        for (ModelCoefficients.Feature f : current.getFeatures())
            oldExprs.put(f.name, f.javaExpr);

        List<ModelCoefficients.Feature> newFeatures = new ArrayList<>();
        for (int j = 0; j < p; j++) {
            if (Math.abs(result.coefs[j]) > 1e-10) {
                newFeatures.add(new ModelCoefficients.Feature(
                    names[j], result.coefs[j],
                    oldExprs.getOrDefault(names[j], "")));
            }
        }

        ModelCoefficients newModel = new ModelCoefficients(
            current.getModelName(), result.intercept, logTarget, newFeatures);

        // 9. Hot-swap
        swapModel(variant, newModel);
        System.out.printf("[Retrainer] '%s' retreinado: %d features activas%n",
            variant, newFeatures.size());
    }

    // Scan tabela base 

    private List<TrainingSample> scanBaseTable(String variant, boolean logTarget) {
        String table;
        switch (variant) {
            case "fractals":         table = TABLE_BASE_FRACTALS;  break;
            case "grayscott_nostop": table = TABLE_BASE_GS_NOSTOP; break;
            case "grayscott_stop":   table = TABLE_BASE_GS_STOP;   break;
            case "dna":              table = TABLE_BASE_DNA;        break;
            default: return Collections.emptyList();
        }
        List<TrainingSample> result = new ArrayList<>();
        for (Map<String, AttributeValue> item : MetricsRepository.scanAll(table)) {
            try {
                TrainingSample s = baseItemToSample(variant, item, logTarget);
                if (s != null) result.add(s);
            } catch (Exception ignored) { }
        }
        return result;
    }

    private TrainingSample baseItemToSample(String variant,
                                            Map<String, AttributeValue> item,
                                            boolean logTarget) {
        switch (variant) {
            case "fractals": {
                int w    = (int) Double.parseDouble(item.get("w").n());
                int h    = (int) Double.parseDouble(item.get("h").n());
                int iter = (int) Double.parseDouble(item.get("iterations").n());
                double t = Double.parseDouble(item.get("time_ms").n());
                if (t <= 0) return null;
                return new TrainingSample(
                    ModelEvaluator.buildFeaturesFractalsModel2(w, h, iter),
                    logTarget ? Math.log1p(t) : t);
            }
            case "grayscott_nostop": {
                int    size    = (int) Double.parseDouble(item.get("size").n());
                int    maxIter = (int) Double.parseDouble(item.get("maxIterations").n());
                int    seedNum = (int) Double.parseDouble(item.get("seedMode_num").n());
                double t       = Double.parseDouble(item.get("timeMs").n());
                if (t <= 0) return null;
                return new TrainingSample(
                    ModelEvaluator.buildFeaturesGrayScottNoStopModel2(size, maxIter, seedNum),
                    logTarget ? Math.log1p(t) : t);
            }
            case "grayscott_stop": {
                int    size    = (int) Double.parseDouble(item.get("size").n());
                int    maxIter = (int) Double.parseDouble(item.get("maxIterations").n());
                double F       = Double.parseDouble(item.get("F").n());
                double K       = Double.parseDouble(item.get("K").n());
                int    seedNum = (int) Double.parseDouble(item.get("seedMode_num").n());
                double t       = Double.parseDouble(item.get("timeMs").n());
                if (t <= 0) return null;
                return new TrainingSample(
                    ModelEvaluator.buildFeaturesGrayScottStopModel2(size, maxIter, F, K, seedNum),
                    logTarget ? Math.log1p(t) : t);
            }
            case "dna": {
                // time_ms no CSV já foi dividido por 1_000_000 em clean_csv_for_training.py
                // → está em ms, igual ao que o cache armazena
                double[] raw = new double[DnaFeaturesUtil.NUM_FEATURES];
                raw[DnaFeaturesUtil.IDX_LEN1]       = Double.parseDouble(item.get("len1").n());
                raw[DnaFeaturesUtil.IDX_LEN2]       = Double.parseDouble(item.get("len2").n());
                raw[DnaFeaturesUtil.IDX_MIN_LENGTH] = Double.parseDouble(item.get("minLength").n());
                raw[DnaFeaturesUtil.IDX_STOP_NUM]   = Double.parseDouble(item.get("stop_num").n());
                raw[DnaFeaturesUtil.IDX_GC1]        = Double.parseDouble(item.get("gc1").n());
                raw[DnaFeaturesUtil.IDX_GC2]        = Double.parseDouble(item.get("gc2").n());
                raw[DnaFeaturesUtil.IDX_ENTROPY1]   = Double.parseDouble(item.get("entropy1").n());
                raw[DnaFeaturesUtil.IDX_ENTROPY2]   = Double.parseDouble(item.get("entropy2").n());
                raw[DnaFeaturesUtil.IDX_LEN_PROD]   = Double.parseDouble(item.get("len_produto").n());
                raw[DnaFeaturesUtil.IDX_GC_DIFF]    = Double.parseDouble(item.get("gc_diff").n());
                double t = Double.parseDouble(item.get("time_ms").n());
                if (t <= 0) return null;
                return new TrainingSample(
                    ModelEvaluator.buildFeaturesDnaModel2(raw),
                    logTarget ? Math.log1p(t) : t);
            }
            default: return null;
        }
    }

    // Scan tabela de cache 

    private List<TrainingSample> scanCacheTable(String variant, boolean logTarget, int maxSamples) {
        String table;
        switch (variant) {
            case "fractals":                                 table = TABLE_CACHE_FRACTALS;  break;
            case "grayscott_nostop": case "grayscott_stop": table = TABLE_CACHE_GRAYSCOTT; break;
            case "dna":                                      table = TABLE_CACHE_DNA;       break;
            default: return Collections.emptyList();
        }

        List<TrainingSample> candidates = new ArrayList<>();
        for (Map<String, AttributeValue> item : MetricsRepository.scanAll(table)) {
            try {
                String bucketKey = item.get("bucketKey").s();
                long   nReq      = Long.parseLong(item.get("nRequests").n());
                if (nReq < MIN_REQUESTS_CACHE) continue;

                // GrayScott: separar stop/nostop pelo bucketKey
                if (variant.equals("grayscott_nostop") && !bucketKey.contains("E=false")) continue;
                if (variant.equals("grayscott_stop")   && !bucketKey.contains("E=true"))  continue;

                double complexity = Double.parseDouble(item.get("complexity").n());
                if (complexity <= 0) continue;

                Map<String, Double> features = parseCacheFeatures(variant, bucketKey);
                if (features == null) continue;

                candidates.add(new TrainingSample(features,
                    logTarget ? Math.log1p(complexity) : complexity));
            } catch (Exception ignored) { }
        }

        if (candidates.size() > maxSamples) {
            Collections.shuffle(candidates, new Random());
            return candidates.subList(0, maxSamples);
        }
        return candidates;
    }

    private Map<String, Double> parseCacheFeatures(String variant, String bucketKey) {
        switch (variant) {
            case "fractals":         return BucketKeyParser.parseFractals(bucketKey);
            case "grayscott_nostop": return BucketKeyParser.parseGsNostop(bucketKey);
            case "grayscott_stop":   return BucketKeyParser.parseGsStop(bucketKey);
            case "dna":              return BucketKeyParser.parseDna(bucketKey);
            default:                 return null;
        }
    }

    //  Nomes das features 

    private static String[] getFeatureNames(String variant) {
        Map<String, Double> dummy;
        switch (variant) {
            case "fractals":
                dummy = ModelEvaluator.buildFeaturesFractalsModel2(100, 100, 100);
                break;
            case "grayscott_nostop":
                dummy = ModelEvaluator.buildFeaturesGrayScottNoStopModel2(256, 5000, 0);
                break;
            case "grayscott_stop":
                dummy = ModelEvaluator.buildFeaturesGrayScottStopModel2(256, 5000, 0.030, 0.062, 0);
                break;
            case "dna": {
                double[] raw = new double[DnaFeaturesUtil.NUM_FEATURES];
                Arrays.fill(raw, 1.0);
                dummy = ModelEvaluator.buildFeaturesDnaModel2(raw);
                break;
            }
            default: return new String[0];
        }
        String[] names = dummy.keySet().toArray(new String[0]);
        Arrays.sort(names);
        return names;
    }

    // Swap atómico 

    private void swapModel(String variant, ModelCoefficients model) {
        switch (variant) {
            case "fractals":         fractalsModel.set(model); break;
            case "grayscott_nostop": gsNostopModel.set(model); break;
            case "grayscott_stop":   gsStopModel.set(model);   break;
            case "dna":              dnaModel.set(model);       break;
        }
    }

    // Upload dos dados base 

    private void uploadIfEmpty(String tableName, String resourcePath) {
        try {
            ScanResponse check = dynamo.scan(
                ScanRequest.builder().tableName(tableName).limit(1).build());
            if (!check.items().isEmpty()) {
                System.out.println("[Retrainer] " + tableName + " já tem dados — a saltar.");
                return;
            }
        } catch (Exception e) {
            System.err.println("[Retrainer] Erro ao verificar " + tableName + ": " + e.getMessage());
            return;
        }

        InputStream is = ModelRetrainer.class.getResourceAsStream(resourcePath);
        if (is == null) {
            System.err.println("[Retrainer] Recurso não encontrado: " + resourcePath);
            return;
        }

        List<Map<String, AttributeValue>> items = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(is, StandardCharsets.UTF_8))) {
            String headerLine = br.readLine();
            if (headerLine == null) return;
            String[] cols = headerLine.split(",");
            String line;
            while ((line = br.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                String[] parts = line.split(",");
                Map<String, AttributeValue> item = new HashMap<>();
                item.put("rowId", AttributeValue.fromS(UUID.randomUUID().toString()));
                for (int i = 0; i < cols.length && i < parts.length; i++) {
                    String val = parts[i].trim();
                    if (!val.isEmpty())
                        item.put(cols[i].trim(), AttributeValue.fromN(val));
                }
                items.add(item);
            }
        } catch (Exception e) {
            System.err.println("[Retrainer] Erro a ler CSV " + resourcePath + ": " + e.getMessage());
            return;
        }

        int written = 0;
        for (int off = 0; off < items.size(); off += 25) {
            int end = Math.min(off + 25, items.size());
            List<WriteRequest> batch = new ArrayList<>();
            for (int i = off; i < end; i++)
                batch.add(WriteRequest.builder()
                    .putRequest(PutRequest.builder().item(items.get(i)).build()).build());
            try {
                Map<String, List<WriteRequest>> req = new HashMap<>();
                req.put(tableName, batch);
                BatchWriteItemResponse resp = dynamo.batchWriteItem(
                    BatchWriteItemRequest.builder().requestItems(req).build());
                Map<String, List<WriteRequest>> unproc = resp.unprocessedItems();
                int retries = 0;
                while (unproc != null && !unproc.isEmpty() && retries < 3) {
                    try { Thread.sleep(200L * (retries + 1)); }
                    catch (InterruptedException ie) { Thread.currentThread().interrupt(); break; }
                    resp   = dynamo.batchWriteItem(BatchWriteItemRequest.builder().requestItems(unproc).build());
                    unproc = resp.unprocessedItems();
                    retries++;
                }
                written += (end - off);
            } catch (Exception e) {
                System.err.println("[Retrainer] Erro no batch write: " + e.getMessage());
            }
        }
        System.out.printf("[Retrainer] Carregados %d registos em '%s'%n", written, tableName);
    }

    // Inner class 

    private static class TrainingSample {
        final Map<String, Double> features;
        final double              target;
        TrainingSample(Map<String, Double> features, double target) {
            this.features = features; this.target = target;
        }
    }
}