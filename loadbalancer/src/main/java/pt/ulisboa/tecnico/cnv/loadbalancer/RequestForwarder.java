package pt.ulisboa.tecnico.cnv.loadbalancer;

import pt.ulisboa.tecnico.cnv.loadbalancer.InstanceManager;
import software.amazon.awssdk.auth.credentials.EnvironmentVariableCredentialsProvider;
import software.amazon.awssdk.core.SdkBytes;
import software.amazon.awssdk.services.lambda.LambdaClient;
import software.amazon.awssdk.services.lambda.model.InvokeRequest;
import software.amazon.awssdk.services.lambda.model.InvokeResponse;
import software.amazon.awssdk.services.lambda.model.LambdaException;

import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpExchange;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.io.OutputStream;

import pt.ulisboa.tecnico.cnv.javassist.MetricsRepository;

import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;

import pt.ulisboa.tecnico.cnv.javassist.DnaFeaturesUtil;
import pt.ulisboa.tecnico.cnv.javassist.ModelCoefficients;
import pt.ulisboa.tecnico.cnv.javassist.ModelEvaluator;
import pt.ulisboa.tecnico.cnv.javassist.ModelLoader;

import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import software.amazon.awssdk.regions.Region;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;



public class RequestForwarder implements HttpHandler{

    private final InstanceManager instanceManager;

    private static final String LAMBDA_FRACTALS  = "cnv-fractals";
    private static final String LAMBDA_GRAYSCOTT = "cnv-grayscott";
    private static final String LAMBDA_DNA       = "cnv-dna";

    private static final ModelCoefficients FRACTALS_INPUT_MODEL =
        ModelLoader.load("/models/fractals_model2.json");
    private static final ModelCoefficients GS_NOSTOP_INPUT_MODEL =
        ModelLoader.load("/models/grayscott_nostop_model2.json");
    private static final ModelCoefficients GS_STOP_INPUT_MODEL =
        ModelLoader.load("/models/grayscott_stop_model2.json");
    private static final ModelCoefficients DNA_INPUT_MODEL =
        ModelLoader.load("/models/dna_model2.json");
    //private final MetricsRepository dynamo = new MetricsRepository();

    // Retreino dos Model 2 
    private final ModelRetrainer modelRetrainer;
    private final ConcurrentHashMap<String, PendingEstimate> pendingEstimates =
        new ConcurrentHashMap<>();
    private final Map<String, ArrayDeque<Double>> errorWindows;

    private static final int    ERROR_WINDOW_SIZE = 300;
    private static final double ERROR_THRESHOLD   = 0.20;

    static final String TABLE_DNA = "CNV-Metrics-DNA";
    static final String TABLE_FRACTALS = "CNV-Metrics-Fractals";
    static final String TABLE_GRAYSCOTT = "CNV-Metrics-GrayScott";

    // Requests com complexity abaixo disto podem ir para Lambda quando todos os workers estão saturados
    private static final long LAMBDA_THRESHOLD   = 2_000L;  
    private static final long COMPLEXITY_HIGH    = 10_000L;
    private static final long OVERLOAD_SCORE_MAX = 20_000L;

    // CPU CloudWatch: threshold e janela de staleness
    private static final double CPU_OVERLOAD  = 85.0;   // %
    private static final long   CPU_STALE_MS  = 30_000L; // 30s

    private static final LambdaClient lambdaClient = LambdaClient.builder()
        .region(Region.US_EAST_1)
        .credentialsProvider(EnvironmentVariableCredentialsProvider.create())
        .build();


    public RequestForwarder(InstanceManager instanceManager, ModelRetrainer modelRetrainer) {
        this.instanceManager = instanceManager;
        this.modelRetrainer  = modelRetrainer;

        Map<String, ArrayDeque<Double>> w = new HashMap<>();
        w.put("fractals",         new ArrayDeque<>());
        w.put("grayscott_nostop", new ArrayDeque<>());
        w.put("grayscott_stop",   new ArrayDeque<>());
        w.put("dna",              new ArrayDeque<>());
        this.errorWindows = Collections.unmodifiableMap(w);

        // Limpeza de estimativas pendentes com mais de 10 minutos
        Thread cleanup = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(300_000L);
                    long cutoff = System.currentTimeMillis() - 600_000L;
                    pendingEstimates.entrySet().removeIf(e -> e.getValue().timestamp < cutoff);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }, "pending-cleanup");
        cleanup.setDaemon(true);
        cleanup.start();
    }


    @Override
    public void handle(HttpExchange he) throws IOException {
        he.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        if (he.getRequestMethod().equalsIgnoreCase("OPTIONS")) {
            he.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, OPTIONS");
            he.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type,Authorization");
            he.sendResponseHeaders(204, -1);
            return;
        }

        URI requestedUri = he.getRequestURI();
        String path = requestedUri.getPath(); // ex: "/fractals"
        String query = requestedUri.getRawQuery(); // ex: "w=1000&h=1000"
        
        // Isolar o tipo de workload (remover a barra "/")
        String workloadType = path.substring(path.lastIndexOf("/") + 1);

        long estimatedComplexity = 0;

        try {
            String tableName;

            if (workloadType.equalsIgnoreCase("dna")) {
                tableName = TABLE_DNA;
            } else if (workloadType.equalsIgnoreCase("fractals")) {
                tableName = TABLE_FRACTALS;
            } else if (workloadType.equalsIgnoreCase("grayscott")) {
                tableName = TABLE_GRAYSCOTT;
            } else {
                throw new IllegalArgumentException("Workload desconhecido: " + workloadType);
            }

            //double[] cachedComplexity = dynamo.getEstimate(tableName, query);
            Map<String, String> params = queryToMap(query);      

            // Para DNA as features são necessárias tanto para a chave como para o Model 2
            double[] dnaInputFeatures = null;
            boolean  dnaStopOnFirst   = false;
            if (workloadType.equalsIgnoreCase("dna")) {
                String seq1 = stripName(params.getOrDefault("seq1", "")).toUpperCase();
                String seq2 = stripName(params.getOrDefault("seq2", "")).toUpperCase();
                int    ml   = Integer.parseInt(params.getOrDefault("minLength", "1"));
                dnaStopOnFirst   = Boolean.parseBoolean(params.getOrDefault("stopOnFirst", "false"));
                dnaInputFeatures = DnaFeaturesUtil.computeRawFeatures(seq1, seq2, ml, dnaStopOnFirst);
            }

            // Determinar variant para rastreio de erro do Model 2
            String variant = determineVariant(workloadType, params);

            //String bucketKey = buildBucketKey(workloadType, params); // ← construir chave com bucketing
            String bucketKey = buildBucketKey(workloadType, params, dnaInputFeatures, dnaStopOnFirst);
            double[] cachedComplexity = MetricsRepository.getEstimate(tableName, bucketKey);

            if (cachedComplexity != null) {
                estimatedComplexity = (long) cachedComplexity[0];
                System.out.println("[LB] Complexidade estimada (cache): " + estimatedComplexity);

                // Medir erro do Model 2 se houver uma estimativa pendente para este bucket
                PendingEstimate pending = pendingEstimates.remove(bucketKey);
                if (pending != null && cachedComplexity[0] > 0) {
                    double relErr = Math.abs(pending.estimated - cachedComplexity[0]) / cachedComplexity[0];
                    trackError(pending.variant, relErr);
                }

            } else {

                // Obter o modelo actual (pode já ter sido retreinado)
                ModelCoefficients model2 = modelRetrainer.getModel(variant);

                if (workloadType.equalsIgnoreCase("dna") && dnaInputFeatures != null) {
                    Map<String, Double> features =
                        ModelEvaluator.buildFeaturesDnaModel2(dnaInputFeatures);
                    estimatedComplexity = (long) Math.max(0, ModelEvaluator.evaluate(model2, features));
                    System.out.println("[LB] DNA Model 2 estimou: " + estimatedComplexity);

                } else if (workloadType.equalsIgnoreCase("fractals")) {
                    int w    = Integer.parseInt(params.getOrDefault("w",          "800"));
                    int h    = Integer.parseInt(params.getOrDefault("h",          "600"));
                    int iter = Integer.parseInt(params.getOrDefault("iterations", "100"));
                    Map<String, Double> features = ModelEvaluator.buildFeaturesFractalsModel2(w, h, iter);
                    estimatedComplexity = (long) Math.max(0, ModelEvaluator.evaluate(model2, features));

                } else if (workloadType.equalsIgnoreCase("grayscott")) {
                    int    size  = Integer.parseInt(params.getOrDefault("size",             "256"));
                    int    iters = Integer.parseInt(params.getOrDefault("maxIterations",    "5000"));
                    double F     = Double.parseDouble(params.getOrDefault("f",              "0.030"));
                    double K     = Double.parseDouble(params.getOrDefault("k",              "0.062"));
                    boolean stop = Boolean.parseBoolean(params.getOrDefault("stopOnExtinction", "false"));
                    int seedNum  = seedModeToNumber(params.getOrDefault("seedMode", "center"));

                    Map<String, Double> features = stop
                        ? ModelEvaluator.buildFeaturesGrayScottStopModel2(size, iters, F, K, seedNum)
                        : ModelEvaluator.buildFeaturesGrayScottNoStopModel2(size, iters, seedNum);
                    estimatedComplexity = (long) Math.max(0, ModelEvaluator.evaluate(model2, features));
                }

                // Guardar estimativa para medir erro quando este bucket der cache hit
                pendingEstimates.put(bucketKey,
                    new PendingEstimate(estimatedComplexity, variant, System.currentTimeMillis()));
            }

        } catch (Exception e) {
            e.printStackTrace();
            he.sendResponseHeaders(500, -1);
            return;
        }

        WorkerInstance worker = selecionarWorker(estimatedComplexity);

        Set<String> failedWorkers = new HashSet<>();

        if (worker == null) {
            invocarLambda(he, estimatedComplexity);
            return;
        }

        handleWithRetry(he, estimatedComplexity, failedWorkers);
    }


    private void handleWithRetry(HttpExchange he, long estimatedComplexity, Set<String> failedWorkers) throws IOException {
        List<WorkerInstance> workers = instanceManager.getAvailableWorkers().stream()
            .filter(w -> !failedWorkers.contains(w.getInstanceId()))
            .collect(Collectors.toList());

        if (workers.isEmpty()) {
            // Sem workers disponíveis -> Lambda como último recurso
            System.out.println("[LB] Sem workers disponíveis após falhas, a invocar Lambda.");
            invocarLambda(he, estimatedComplexity);
            return;
        }

        WorkerInstance worker = selecionarWorker(estimatedComplexity, workers);

        if (worker == null) {
            invocarLambda(he, estimatedComplexity);
            return;
        }

        instanceManager.addLoad(worker.getInstanceId(), estimatedComplexity);

        try {
            String targetUrl = worker.getAdress() + he.getRequestURI().getPath() + (he.getRequestURI().getRawQuery() != null ? "?" + he.getRequestURI().getRawQuery() : "");
            HttpURLConnection conn = (HttpURLConnection) new URL(targetUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(5000);
            conn.setReadTimeout(600_000);
            int responseCode = conn.getResponseCode();

            if (responseCode >= 500) {
                throw new IOException("Worker returned HTTP " + responseCode);
            }

            String contentType = conn.getContentType();
            if (contentType != null) {
                he.getResponseHeaders().set("Content-Type", contentType);
            }
            InputStream responseStream = null;
            if (responseCode >= 400) {
                responseStream = conn.getErrorStream();
            }
            if (responseStream == null) {
                responseStream = conn.getInputStream();
            }
            byte[] body;
            try (ByteArrayOutputStream buf = new ByteArrayOutputStream()) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = responseStream.read(chunk)) != -1) buf.write(chunk, 0, n);
                body = buf.toByteArray();
            }

            he.sendResponseHeaders(responseCode, body.length);
            try (OutputStream os = he.getResponseBody()) { os.write(body); }
            System.out.printf("[LB] Worker %s → %d (complexity=%d, score=%d)%n", worker.getInstanceId(), responseCode, estimatedComplexity, workerScore(worker));

        } catch (IOException e) {
            System.err.println("[LB] Worker " + worker.getInstanceId() + " falhou: " + e.getMessage());
            // completeLoad is handled by the finally block below — do NOT call it here too
            failedWorkers.add(worker.getInstanceId());
            handleWithRetry(he, estimatedComplexity, failedWorkers); // tentar outro
            return;
        } finally {
            instanceManager.completeLoad(worker.getInstanceId(), estimatedComplexity);
        }
    }



    

    private String buildBucketKey(String workloadType, Map<String, String> params, double[] dnaFeatures, boolean dnaStopOnFirst) {
        switch (workloadType.toLowerCase(Locale.ROOT)) {

            case "fractals": {
                int w    = Integer.parseInt(params.getOrDefault("w",          "800"));
                int h    = Integer.parseInt(params.getOrDefault("h",          "600"));
                int iter = Integer.parseInt(params.getOrDefault("iterations", "100"));

                
                //int bW    = roundTo(w,    50);   // gap=50 — igual ao handler atual
                //int bH    = roundTo(h,    50);   // gap=50 — igual ao handler atual
                //int bIter = DnaFeaturesUtil.tieredBucket(iter);  // tiered — igual ao handler

                int bW    = Math.round((float) w / 50) * 50;
                int bH    = Math.round((float) h / 50) * 50;
                int bIter = DnaFeaturesUtil.semitieredBucket(iter);

                return String.format("W=%d#H=%d#I=%d", bW, bH, bIter);
            }

            case "grayscott": {
                int    size             = Integer.parseInt (params.getOrDefault("size",            "256"));
                int    maxIterations    = Integer.parseInt (params.getOrDefault("maxIterations",   "5000"));
                double F                = Double.parseDouble(params.getOrDefault("f",              "0.030"));
                double K                = Double.parseDouble(params.getOrDefault("k",              "0.062"));
                boolean stopOnExtinction= Boolean.parseBoolean(params.getOrDefault("stopOnExtinction", "false"));
                String seedMode         = params.getOrDefault("seedMode", "center");

                // gaps idênticos a GrayScottHandler.bucketing()
                //int    bSize = roundTo(size,         32);
                //int    bIter = roundTo(maxIterations, 500);
                //double bF    = roundToDouble(F, 0.005);
                //double bK    = roundToDouble(K, 0.005);

                int    bSize = Math.round((float) size / 32) * 32;
                int    bIter = DnaFeaturesUtil.semitieredBucket(maxIterations);
                double bF    = Math.round(F / 0.005) * 0.005;
                double bK    = Math.round(K / 0.005) * 0.005;

                int    seedNum = seedModeToNumber(seedMode);

                return String.format("S=%d#I=%d#F=%.3f#K=%.3f#E=%s#SM=%d",
                    bSize, bIter, bF, bK, stopOnExtinction, seedNum);
            }

            case "dna": {
                /*
                // Bucketing por features derivadas (len, minLength, stopOnFirst)
                // ver discussão sobre DNA bucketing
                String seq1Param = params.getOrDefault("seq1", "");
                String seq2Param = params.getOrDefault("seq2", "");
                int    minLength  = Integer.parseInt(params.getOrDefault("minLength",  "1"));
                boolean stopOnFirst = Boolean.parseBoolean(params.getOrDefault("stopOnFirst", "false"));

                // Extrair sequência sem prefixo "name:"
                String seq1 = stripName(seq1Param);
                String seq2 = stripName(seq2Param);

                int bLen1 = roundTo(seq1.length(), 50);
                int bLen2 = roundTo(seq2.length(), 50);
                int bML   = roundTo(minLength,      5);
                int sof   = stopOnFirst ? 1 : 0;

                return String.format("L1=%d#L2=%d#ML=%d#SOF=%d", bLen1, bLen2, bML, sof);
                */
               return DnaFeaturesUtil.buildBucketKey(dnaFeatures, dnaStopOnFirst);
            }

            default:
                return params.toString();
        }
    }

    private String determineVariant(String workloadType, Map<String, String> params) {
        if (workloadType.equalsIgnoreCase("fractals")) return "fractals";
        if (workloadType.equalsIgnoreCase("dna"))      return "dna";
        if (workloadType.equalsIgnoreCase("grayscott")) {
            boolean stop = Boolean.parseBoolean(
                params.getOrDefault("stopOnExtinction", "false"));
            return stop ? "grayscott_stop" : "grayscott_nostop";
        }
        return "fractals";
    }

    private void trackError(String variant, double relError) {
        ArrayDeque<Double> window = errorWindows.get(variant);
        if (window == null) return;
        synchronized (window) {
            window.addLast(relError);
            if (window.size() >= ERROR_WINDOW_SIZE) {
                double avg = window.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
                window.clear();
                if (avg > ERROR_THRESHOLD) {
                    modelRetrainer.scheduleRetrain(variant);
                    System.out.printf("[LB] Retreino agendado para '%s': erro médio=%.1f%%%n",
                        variant, avg * 100);
                }
            }
        }
    }


    private int roundTo(int value, int interval) {
        return (int) Math.ceil((double) value / interval) * interval;
    }

    private int roundToInt(int value, int interval) {
        return (int) Math.ceil((double) value / interval) * interval;
    }

    private double roundToDouble(double value, double interval) {
        return Math.ceil(value / interval) * interval;
    }

    private int seedModeToNumber(String seedMode) {
        switch (seedMode.toLowerCase(Locale.ROOT)) {
            case "center": return 0;
            case "ring":   return 1;
            case "stripe": return 2;
            default:       return -1;
        }
    }

    private String stripName(String param) {
        int colon = param.indexOf(':');
        return colon >= 0 ? param.substring(colon + 1) : param;
    }



    private Map<String, String> queryToMap(String query) {
        Map<String, String> result = new HashMap<>();
        if (query == null) return result;
        for (String param : query.split("&")) {
            String[] entry = param.split("=", 2);
            if (entry.length > 1) {
                result.put(entry[0], URLDecoder.decode(entry[1], StandardCharsets.UTF_8));
            } else {
                result.put(entry[0], "");
            }
        }
        return result;
    }

    private long workerScore(WorkerInstance w) {
        return w.getAccumulatedComplexity();
    }

    private boolean workerSaturado(WorkerInstance w) {
        //boolean cpuFresco = (System.currentTimeMillis() - w.getTimestampCpuReading()) < CPU_STALE_MS;
        //boolean cpuAlto   = cpuFresco && w.getCpuPercent() > CPU_OVERLOAD;
        boolean scoreSaturado = workerScore(w) > OVERLOAD_SCORE_MAX;

        return scoreSaturado; //cpuAlto || scoreSaturado;
    }

    private WorkerInstance selecionarWorker(long estimatedComplexity) {
        List<WorkerInstance> workers = instanceManager.getAvailableWorkers();

        if (workers.isEmpty()) {
            return null; // caller invoca Lambda
        }

        List<WorkerInstance> elegiveis = workers.stream()
            .filter(w -> !workerSaturado(w))
            .collect(Collectors.toList());

        // CASO 1: há workers não saturados -> menos carregado
        if (!elegiveis.isEmpty()) {
            return elegiveis.stream()
                .min(Comparator.comparingLong(this::workerScore))
                .get();
        }

        // CASO 2: todos saturados
        // 2a: request leve -> Lambda (liberta workers para os pesados)
        if (estimatedComplexity < LAMBDA_THRESHOLD) {
            return null; // caller invoca Lambda
        }

        // 2b: request pesado -> worker menos saturado (Lambda não aguenta)
        return workers.stream()
            .min(Comparator.comparingLong(this::workerScore))
            .get();
    }


    private WorkerInstance selecionarWorker(long estimatedComplexity, List<WorkerInstance> workers) {
        if (workers.isEmpty()) {
            return null; // caller invoca Lambda
        }

        List<WorkerInstance> elegiveis = workers.stream()
            .filter(w -> !workerSaturado(w))
            .collect(Collectors.toList());

        // CASO 1: há workers não saturados -> menos carregado
        if (!elegiveis.isEmpty()) {
            return elegiveis.stream()
                .min(Comparator.comparingLong(this::workerScore))
                .get();
        }

        // CASO 2: todos saturados
        // 2a: request leve -> Lambda (liberta workers para os pesados)
        if (estimatedComplexity < LAMBDA_THRESHOLD) {
            return null; // caller invoca Lambda
        }

        // 2b: request pesado -> worker menos saturado (Lambda não aguenta)
        return workers.stream()
            .min(Comparator.comparingLong(this::workerScore))
            .get();
        
    }







    private void invocarLambda(HttpExchange he, long complexity) throws IOException {
        String path = he.getRequestURI().getPath();
        String query = he.getRequestURI().getRawQuery();
        String workloadType = path.substring(path.lastIndexOf("/") + 1);
        Map<String, String> params = queryToMap(query);

        String functionName = resolveLambdaName(workloadType);
        if (functionName == null) {
            he.sendResponseHeaders(400, -1);
            return;
        }

        String json = buildLambdaPayload(workloadType, params);
        if (json == null) {
            he.sendResponseHeaders(400, -1);
            return;
        }

        System.out.printf("[LB] Lambda %s <- complexity=%d%n", functionName, complexity);
        instanceManager.incrementLambdas();

        try {
            InvokeRequest request = InvokeRequest.builder()
                .functionName(functionName)
                .payload(SdkBytes.fromUtf8String(json))
                .build();

            InvokeResponse response = lambdaClient.invoke(request);

            if (response.functionError() != null) {
                System.err.println("[LB] Lambda error: " + response.payload().asUtf8String());
                he.sendResponseHeaders(502, -1);
                return;
            }


            String payload = response.payload().asUtf8String();
            if (payload.startsWith("\"") && payload.endsWith("\"")) {
                payload = payload.substring(1, payload.length() - 1)
                                .replace("\\\"", "\"")
                                .replace("\\n", "\n")
                                .replace("\\\\", "\\");
            }
            byte[] body = payload.getBytes(StandardCharsets.UTF_8);

            //byte[] body = response.payload().asByteArray();
            he.getResponseHeaders().set("Content-Type", resolveContentType(workloadType));
            he.sendResponseHeaders(200, body.length);

            try (OutputStream os = he.getResponseBody()) { os.write(body); }

            System.out.printf("[LB] Lambda %s -> OK (%d bytes)%n", functionName, body.length);

        } catch (LambdaException e) {
            System.err.println("[LB] Lambda SDK error: " + e.getMessage());
            he.sendResponseHeaders(502, -1);
        } finally {
            instanceManager.decrementLambdas();
        }
    }

    private String resolveLambdaName(String workloadType) {
        switch (workloadType.toLowerCase(Locale.ROOT)) {
            case "fractals":  return LAMBDA_FRACTALS;
            case "grayscott": return LAMBDA_GRAYSCOTT;
            case "dna":       return LAMBDA_DNA;
            default:          return null;
        }
    }

    private String resolveContentType(String workloadType) {
        switch (workloadType.toLowerCase(Locale.ROOT)) {
            case "dna":       return "text/html";
            case "fractals":  return "text/plain"; 
            case "grayscott": return "text/plain";
            default:          return "application/octet-stream";
        }
    }

    private String buildLambdaPayload(String workloadType, Map<String, String> params) {
        switch (workloadType.toLowerCase(Locale.ROOT)) {
            case "dna":
                return String.format(
                    "{\"seq1\":\"%s\",\"seq2\":\"%s\",\"minLength\":\"%s\",\"stopOnFirst\":\"%s\"}",
                    jsonEscape(params.getOrDefault("seq1", "seq1:ATGC")),
                    jsonEscape(params.getOrDefault("seq2", "seq2:ATGC")),
                    params.getOrDefault("minLength", "1"),
                    params.getOrDefault("stopOnFirst", "false"));

            case "fractals":
                return String.format(
                    "{\"w\":\"%s\",\"h\":\"%s\",\"iterations\":\"%s\"}",
                    params.getOrDefault("w",          "800"),
                    params.getOrDefault("h",          "600"),
                    params.getOrDefault("iterations", "100"));

            case "grayscott":
                return String.format(
                    "{\"size\":\"%s\",\"maxIterations\":\"%s\"," +
                    "\"f\":\"%s\",\"k\":\"%s\"," +
                    "\"stopOnExtinction\":\"%s\",\"seedMode\":\"%s\"}",
                    params.getOrDefault("size",             "256"),
                    params.getOrDefault("maxIterations",    "5000"),
                    params.getOrDefault("f",                "0.030"),
                    params.getOrDefault("k",                "0.062"),
                    params.getOrDefault("stopOnExtinction", "false"),
                    params.getOrDefault("seedMode",         "center"));

            default:
                return null;
        }
    }

    private static String jsonEscape(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"':  sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n");  break;
                case '\r': sb.append("\\r");  break;
                case '\t': sb.append("\\t");  break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.toString();
    }


    private static class PendingEstimate {
        final long   estimated;
        final String variant;
        final long   timestamp;

        PendingEstimate(long estimated, String variant, long timestamp) {
            this.estimated = estimated;
            this.variant   = variant;
            this.timestamp = timestamp;
        }
    }

}
