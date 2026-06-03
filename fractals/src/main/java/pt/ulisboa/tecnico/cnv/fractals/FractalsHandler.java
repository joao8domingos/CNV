package pt.ulisboa.tecnico.cnv.fractals;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import pt.ulisboa.tecnico.cnv.javassist.MetricsRepository;
import pt.ulisboa.tecnico.cnv.javassist.DnaFeaturesUtil;
import pt.ulisboa.tecnico.cnv.javassist.tools.BranchStatistics;
import pt.ulisboa.tecnico.cnv.javassist.tools.ICount;

import java.io.FileWriter;
import java.io.PrintWriter;

import pt.ulisboa.tecnico.cnv.javassist.ModelCoefficients;
import pt.ulisboa.tecnico.cnv.javassist.ModelLoader;
import pt.ulisboa.tecnico.cnv.javassist.ModelEvaluator;

import pt.ulisboa.tecnico.cnv.javassist.tools.ICountAWS;



public class FractalsHandler implements HttpHandler, RequestHandler<Map<String, String>, String> {

    /*
    Entrypoint for the workload.
     */
    private static final ModelCoefficients JAVASSIST_MODEL = ModelLoader.load("/models/fractals_model1.json");

    private String handleWorkload(int width, int height, int iterations) {
        BufferedImage image = JuliaFractal.generate(width, height, iterations);

        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            ImageIO.write(image, "png", baos);
            String base64Image = Base64.getEncoder().encodeToString(baos.toByteArray());
            return String.format("data:image/png;base64,%s", base64Image);
        } catch (IOException e) {
            e.printStackTrace();
            return "{ \"error\":\"" + e.getMessage() + "\"}";
        }
    }

    private int[] bucketing(int w, int h, int iterations) {
        int[] buckets = new int[3];
    
        int gap = 50;
        
        buckets[0] = (int) Math.round((double) w / gap) * gap;
        buckets[1] = (int) Math.round((double) h / gap) * gap;
        // Tiered bucket: step grows by 10× per decade so the key space stays compact
        buckets[2] = DnaFeaturesUtil.semitieredBucket(iterations);
    
        return buckets;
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

        // Parse request.
        URI requestedUri = he.getRequestURI();
        String query = requestedUri.getRawQuery();
        Map<String, String> parameters = queryToMap(query);

        try {
            int width = Integer.parseInt(parameters.getOrDefault("w", "800"));
            int height = Integer.parseInt(parameters.getOrDefault("h", "600"));
            int iterations = Integer.parseInt(parameters.getOrDefault("iterations", "100"));
            
            ICountAWS.reset();
            long startTime = System.currentTimeMillis();
            String response = handleWorkload(width, height, iterations);
            long elapsedMs = System.currentTimeMillis() - startTime;
            long[] stats = ICountAWS.getAndReset();

            int[] buckets = bucketing(width, height, iterations);
            String bucketKey = String.format("W=%d#H=%d#I=%d", buckets[0], buckets[1], buckets[2]);

            
     
            Map<String, Double> features = ModelEvaluator.buildFeaturesFractalsModel1(stats);
            double complexity = ModelEvaluator.evaluate(JAVASSIST_MODEL, features);

            CompletableFuture.runAsync(() ->
                MetricsRepository.update("CNV-Metrics-Fractals", bucketKey, complexity)
            );

            String line = String.format("fractals,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",
                width, height, iterations, stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], elapsedMs);

            System.out.print(line);

            File csvFile = new File("metrics_fractals.csv");
            boolean isNew = !csvFile.exists() || csvFile.length() == 0;

            try (PrintWriter pw = new PrintWriter(new FileWriter(csvFile, true))) {
                if (isNew) {
                    pw.println("workload,w,h,iterations,blocks,methods,insts,reads,writes,branches,time_ms");
                }
                pw.print(line);
            }

            he.sendResponseHeaders(200, response.length());
            OutputStream os = he.getResponseBody();
            os.write(response.getBytes());
            os.close();

        } catch (NumberFormatException e) {
            e.printStackTrace();
            String errorResponse = "{ \"error\":\"Parameters 'w', 'h', and 'iterations' must be valid integers.\"}";
            he.sendResponseHeaders(400, errorResponse.length());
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
            int width = Integer.parseInt(event.getOrDefault("w", "800"));
            int height = Integer.parseInt(event.getOrDefault("h", "600"));
            int iterations = Integer.parseInt(event.getOrDefault("iterations", "50"));
            
            //ICount.reset();
            //long startTime = System.currentTimeMillis();
            String result = handleWorkload(width, height, iterations);
            //long elapsedMs = System.currentTimeMillis() - startTime;
            //long[] stats = ICount.getAndReset();
            
            /* 
            int[] buckets = bucketing(width, height, iterations);
            String bucketKey = String.format("W=%d#H=%d#I=%d", buckets[0], buckets[1], buckets[2]);

            
    
            Map<String, Double> features = ModelEvaluator.buildFeaturesFractalsModel1(stats);
            double complexity = ModelEvaluator.evaluate(JAVASSIST_MODEL, features);

            
            MetricsRepository.update("CNV-Metrics-Fractals", bucketKey, complexity);
            
            
            String line = String.format("fractals,%d,%d,%d,%d,%d,%d,%d,%d,%d,%d%n",
                width, height, iterations, stats[0], stats[1], stats[2], stats[3], stats[4], stats[5], elapsedMs);

            System.out.print(line);

            
            File csvFile = new File("metrics_fractals.csv");
            boolean isNew = !csvFile.exists() || csvFile.length() == 0;

            try (PrintWriter pw = new PrintWriter(new FileWriter(csvFile, true))) {
                if (isNew) {
                    pw.println("workload,w,h,iterations,blocks,methods,insts,reads,writes,branches,time_ms");
                }
                pw.print(line);
            }
            */
            

            return result;
        } catch (NumberFormatException e) {
            return "{ \"error\":\"Parameters 'w', 'h', and 'iterations' must be valid integers.\"}";
        }
    }

    /**
     * For debugging use - to run from CLI.
     */
    public static void main(String[] args) {
        if (args.length < 4) {
            System.out.println("Usage: java pt.ulisboa.tecnico.cnv.fractals.FractalsHandler <width> <height> <iterations> <output_image.png>");
            return;
        }

        try {
            int width = Integer.parseInt(args[0]);
            int height = Integer.parseInt(args[1]);
            int iterations = Integer.parseInt(args[2]);
            String outputPath = args[3];

            BufferedImage image = JuliaFractal.generate(width, height, iterations);

            File outputFile = new File(outputPath);
            ImageIO.write(image, "png", outputFile);
            System.out.println("Fractal successfully saved to: " + outputFile.getAbsolutePath());

        } catch (NumberFormatException e) {
            System.err.println("The width, height, and iterations arguments should be valid integer values.");
            System.exit(1);
        } catch (IOException e) {
            System.err.println("Failed to write the output image file.");
            System.exit(1);
        }
    }

    /**
     * Parse query string into a map.
     */
    private Map<String, String> queryToMap(String query) {
        if (query == null) {
            return new HashMap<>();
        }
        Map<String, String> result = new HashMap<>();
        for (String param : query.split("&")) {
            String[] entry = param.split("=");
            if (entry.length > 1) {
                result.put(entry[0], entry[1]);
            } else {
                result.put(entry[0], "");
            }
        }
        return result;
    }
}