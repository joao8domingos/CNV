package pt.ulisboa.tecnico.cnv.dna;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import static pt.ulisboa.tecnico.cnv.dna.Dna.runDna;

import pt.ulisboa.tecnico.cnv.javassist.tools.BranchStatistics;
import pt.ulisboa.tecnico.cnv.javassist.tools.ICount;
import pt.ulisboa.tecnico.cnv.javassist.MetricsRepository;

import pt.ulisboa.tecnico.cnv.javassist.ModelCoefficients;
import pt.ulisboa.tecnico.cnv.javassist.ModelEvaluator;
import pt.ulisboa.tecnico.cnv.javassist.ModelLoader;

import pt.ulisboa.tecnico.cnv.javassist.DnaFeaturesUtil;

import pt.ulisboa.tecnico.cnv.javassist.tools.ICountAWS;




public class DnaHandler implements HttpHandler, RequestHandler<Map<String, String>, String> {

    private static final ModelCoefficients JAVASSIST_MODEL = ModelLoader.load("/models/dna_model1.json");

    /**
     * Entrypoint for the workload.
     */
    private String handleWorkload(String seq1Param, String seq2Param, int minLength, boolean stopOnFirst) {
        try {
            String[] seq1 = Dna.parseDnaParam(seq1Param);
            String[] seq2 = Dna.parseDnaParam(seq2Param);
            String seq1Parsed = Dna.parseFastaContent(seq1[1]);
            String seq2Parsed = Dna.parseFastaContent(seq2[1]);
            return Dna.runDna(seq1Parsed, seq2Parsed, minLength, seq1[0], seq2[0], stopOnFirst);
        } catch (NumberFormatException | IOException e) {
            e.printStackTrace();
            return "{ \"error\":\"" + e.getMessage() + "\"}";
        }
    }

    /**
     * Entrypoint for HTTP requests.
     */
    @Override
    public void handle(HttpExchange he) throws IOException {
        // Handling CORS.
        he.getResponseHeaders().add("Access-Control-Allow-Origin", "*");

        if ("OPTIONS".equalsIgnoreCase(he.getRequestMethod())) {
            he.getResponseHeaders().add("Access-Control-Allow-Methods", "GET, OPTIONS");
            he.getResponseHeaders().add("Access-Control-Allow-Headers", "Content-Type,Authorization");
            he.sendResponseHeaders(204, -1);
            return;
        }

        URI requestedUri = he.getRequestURI();
        String query = requestedUri.getRawQuery();
        Map<String, String> parameters = queryToMap(query);

        try {
            String seq1Param = URLDecoder.decode(parameters.getOrDefault("seq1", "seq1:ATGC"), StandardCharsets.UTF_8);
            String seq2Param = URLDecoder.decode(parameters.getOrDefault("seq2", "seq2:ATGC"), StandardCharsets.UTF_8);
            int minLength = Integer.parseInt(parameters.getOrDefault("minLength", "1"));
            boolean stopOnFirst = Boolean.parseBoolean(parameters.getOrDefault("stopOnFirst", "false"));

            ICountAWS.reset();
            //long startTime = System.currentTimeMillis();
            long startTime = System.nanoTime();
            String response = handleWorkload(seq1Param, seq2Param, minLength, stopOnFirst);
            long elapsedMs = (System.nanoTime() - startTime);
            //long elapsedMs = System.currentTimeMillis() - startTime;
            long[] stats = ICountAWS.getAndReset();

            //String bucketKey = String.format("SEQ1=%s#SEQ2=%s#L=%d#S=%b", seq1Param, seq2Param, minLength, stopOnFirst);
            String[] s1parts = Dna.parseDnaParam(seq1Param);
            String[] s2parts = Dna.parseDnaParam(seq2Param);
            String seq1Clean = Dna.parseFastaContent(s1parts[1]);
            String seq2Clean = Dna.parseFastaContent(s2parts[1]);

            double[] dnaInputFeatures = DnaFeaturesUtil.computeRawFeatures(
                seq1Clean, seq2Clean, minLength, stopOnFirst);
            String bucketKey = DnaFeaturesUtil.buildBucketKey(dnaInputFeatures, stopOnFirst);
            
            
            
            Map<String, Double> features = ModelEvaluator.buildFeaturesDnaModel1(stats);
            double complexity = ModelEvaluator.evaluate(JAVASSIST_MODEL, features) / 1_000_000.0;
            //complexity = complexity / 1_000_000.0;

            CompletableFuture.runAsync(() ->
                MetricsRepository.update("CNV-Metrics-DNA", bucketKey, complexity)
            );

            String line = String.format("dna,%s,%s,%d,%b,%d,%d,%d,%d,%d,%d,%d%n",
                seq1Param, seq2Param, minLength, stopOnFirst, stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], elapsedMs);
    
            System.out.print(line);

            File csvFile = new File("metrics_dna.csv");
            boolean isNew = !csvFile.exists() || csvFile.length() == 0;

            try (PrintWriter pw = new PrintWriter(new FileWriter(csvFile, true))) {
                if (isNew) {
                    pw.println("workload,seq1,seq2,minLength,stopOnFirst,blocks,methods,insts,reads,writes,branches,time_ms");
                }
                pw.print(line);
            }

            he.sendResponseHeaders(200, response.getBytes().length);
            OutputStream os = he.getResponseBody();
            os.write(response.getBytes());
            os.close();

        } catch (NumberFormatException e) {
            e.printStackTrace();
            String errorResponse = "{ \" error\":\" Invalid minLength parameter: " + e.getMessage() + "\"}";
            he.sendResponseHeaders(400, errorResponse.getBytes().length);
            OutputStream os = he.getResponseBody();
            os.write(errorResponse.getBytes());
            os.close();
        }
    }

    /**
     * Entrypoint for AWS Lambda.
     */
    @Override
    public String handleRequest(Map<String, String> event, Context context) {
        try {
            String seq1Param = event.getOrDefault("seq1", "seq1:ATGC");
            String seq2Param = event.getOrDefault("seq2", "seq2:ATGC");
            String minLengthParam = event.getOrDefault("minLength", "1");
            boolean stopOnFirst = Boolean.parseBoolean(event.getOrDefault("stopOnFirst", "false"));
            int minLength = Integer.parseInt(minLengthParam);

            //ICount.reset();
            //long startTime = System.currentTimeMillis();
            String result =  handleWorkload(seq1Param, seq2Param, minLength, stopOnFirst);
            //long elapsedMs = System.currentTimeMillis() - startTime;
            //long[] stats = ICount.getAndReset();

            //String bucketKey = String.format("SEQ1=%s#SEQ2=%s#L=%d#S=%b", seq1Param, seq2Param, minLength, stopOnFirst);
            /* 
            String[] s1parts = Dna.parseDnaParam(seq1Param);
            String[] s2parts = Dna.parseDnaParam(seq2Param);
            String seq1Clean = Dna.parseFastaContent(s1parts[1]);
            String seq2Clean = Dna.parseFastaContent(s2parts[1]);

            double[] dnaInputFeatures = DnaFeaturesUtil.computeRawFeatures(
                seq1Clean, seq2Clean, minLength, stopOnFirst);
            String bucketKey = DnaFeaturesUtil.buildBucketKey(dnaInputFeatures, stopOnFirst);
            
            
            Map<String, Double> features = ModelEvaluator.buildFeaturesDnaModel1(stats);
            double complexity = ModelEvaluator.evaluate(JAVASSIST_MODEL, features) / 1_000_000.0;
            //complexity = complexity / 1_000_000.0;

            
            MetricsRepository.update("CNV-Metrics-DNA", bucketKey, complexity);
            

            String line = String.format("dna,%s,%s,%d,%b,%d,%d,%d,%d,%d,%d,%d%n",
                seq1Param, seq2Param, minLength, stopOnFirst, stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], elapsedMs);
    
            System.out.print(line);
            
            File csvFile = new File("metrics_dna.csv");
            boolean isNew = !csvFile.exists() || csvFile.length() == 0;

            try (PrintWriter pw = new PrintWriter(new FileWriter(csvFile, true))) {
                if (isNew) {
                    pw.println("workload,seq1,seq2,minLength,stopOnFirst,blocks,methods,insts,reads,writes,branches,time_ms");
                }
                pw.print(line);
            }
            */

            return result;
        } catch (NumberFormatException e) {
            return "{ \" error\":\" Invalid minLength parameter: " + e.getMessage() + "\"}";
        }
    }

    /**
     * For debugging use - to run from CLI.
     */
    public static void main(String[] args) throws Exception {
        if (args.length < 2) {
            System.out.println("Usage: java -cp pt.ulisboa.tecnico.cnv.dna.DnaHandler <[name1:]seq_fasta1> <[name2:]seq_fasta2> [minLength] [stopOnFirst]");
            return;
        }
        String[] seq1 = args.length > 0 ? Dna.parseDnaParam(args[0]) : Dna.parseDnaParam("seq1:ATGC");
        String[] seq2 = args.length > 1 ? Dna.parseDnaParam(args[1]) : Dna.parseDnaParam("seq2:ATGC");
        int minLength = args.length > 2 ? Integer.parseInt(args[2]) : 1;
        boolean stopOnFirst = args.length > 3 ? Boolean.parseBoolean(args[3]) : false;

        String seq1Parsed = Dna.parseFastaContent(seq1[1]);
        String seq2Parsed = Dna.parseFastaContent(seq2[1]);

        String html = runDna(seq1Parsed, seq2Parsed, minLength, seq1[0], seq2[0], stopOnFirst);
        Path outputPath = Paths.get("dna-match-result.html");
        Files.writeString(outputPath, html);
        System.out.println("Dna result successfully saved to: " + outputPath.toAbsolutePath());
    }

    /**
     * Parse query string into a map.
     */
    public Map<String, String> queryToMap(String query) {
        if (query == null) {
            return null;
        }

        Map<String, String> result = new HashMap<>();
        for (String param : query.split("&")) {
            String[] entry = param.split("=", 2);
            if (entry.length > 1) {
                result.put(entry[0], entry[1]);
            } else {
                result.put(entry[0], "");
            }
        }
        return result;
    }
}
