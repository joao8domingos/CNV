package pt.ulisboa.tecnico.cnv.javassist;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/*
Carrega os coeficientes de um modelo LASSO a partir de um ficheiro JSON.
Usado por exemplo em:
    ModelCoefficients model = ModelLoader.load("/models/fractals_model1.json");
    O caminho é relativo ao classpath (src/main/resources/)
 */
public class ModelLoader {

    /*
    Carrega um modelo do classpath.
    O ficheiro deve estar em src/main/resources/ do módulo que o usa.
        Exemplo de uso:
            ModelCoefficients model = ModelLoader.load("/models/fractals_model1.json");
     */
    public static ModelCoefficients load(String resourcePath) {
        try (InputStream is = ModelLoader.class.getResourceAsStream(resourcePath)) {
            if (is == null) {
                throw new RuntimeException(
                    "Ficheiro de modelo não encontrado no classpath: " + resourcePath);
            }
            String json = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            return parse(json);

        } catch (Exception e) {
            throw new RuntimeException(
                "Erro ao carregar modelo de " + resourcePath + ": " + e.getMessage(), e);
        }
    }


    // Parsing manual do JSON — formato fixo gerado pelo lasso.py
    private static ModelCoefficients parse(String json) {
        String modelName = extractString(json, "modelName");
        double intercept = extractDouble(json, "intercept");

        List<ModelCoefficients.Feature> features = new ArrayList<>();

        // Extrair o array "features": [ {...}, {...}, ... ]
        int featuresStart = json.indexOf("\"features\"");
        if (featuresStart >= 0) {
            int arrayStart = json.indexOf('[', featuresStart);
            int arrayEnd   = json.lastIndexOf(']');

            if (arrayStart >= 0 && arrayEnd > arrayStart) {
                String arrayContent = json.substring(arrayStart + 1, arrayEnd);
                // Dividir em objectos individuais { ... }
                List<String> objects = splitObjects(arrayContent);

                for (String obj : objects) {
                    String name     = extractString(obj, "name");
                    double coef     = extractDouble(obj, "coefficient");
                    String javaExpr = extractString(obj, "javaExpr");
                    features.add(new ModelCoefficients.Feature(name, coef, javaExpr));
                }
            }
        }

        boolean logTarget = extractBool(json, "logTarget", false);
        return new ModelCoefficients(modelName, intercept, logTarget, features);
    }

    /** Extrai o valor de uma chave string: "key": "value" */
    private static String extractString(String json, String key) {
        String search = "\"" + key + "\"";
        int idx = json.indexOf(search);
        if (idx < 0) return "";

        int colon = json.indexOf(':', idx);
        int q1    = json.indexOf('"', colon + 1);
        int q2    = json.indexOf('"', q1 + 1);
        return json.substring(q1 + 1, q2);
    }

    /** Extrai o valor de uma chave booleana: "key": true/false */
    private static boolean extractBool(String json, String key, boolean defaultVal) {
        String search = "\"" + key + "\"";
        int idx = json.indexOf(search);
        if (idx < 0) return defaultVal;

        int colon = json.indexOf(':', idx);
        int start = colon + 1;
        while (start < json.length() && (json.charAt(start) == ' ' || json.charAt(start) == '\n')) {
            start++;
        }
        int end = start;
        while (end < json.length()) {
            char c = json.charAt(end);
            if (c == ',' || c == '\n' || c == '}' || c == ']') break;
            end++;
        }
        return Boolean.parseBoolean(json.substring(start, end).trim());
    }

    /* Extrai o valor de uma chave numérica: "key": 123.456 */
    private static double extractDouble(String json, String key) {
        String search = "\"" + key + "\"";
        int idx = json.indexOf(search);
        if (idx < 0) return 0.0;

        int colon = json.indexOf(':', idx);
        int start = colon + 1;
        // Avançar espaços
        while (start < json.length() && (json.charAt(start) == ' ' || json.charAt(start) == '\n')) {
            start++;
        }
        // Ler até ao próximo separador (vírgula, newline, }, ])
        int end = start;
        while (end < json.length()) {
            char c = json.charAt(end);
            if (c == ',' || c == '\n' || c == '}' || c == ']') break;
            end++;
        }
        return Double.parseDouble(json.substring(start, end).trim());
    }

    /*
     Divide um array JSON em objectos individuais { ... }.
     Trata de objectos aninhados contando chavetas.
     */
    private static List<String> splitObjects(String arrayContent) {
        List<String> result = new ArrayList<>();
        int depth = 0;
        int start = -1;

        for (int i = 0; i < arrayContent.length(); i++) {
            char c = arrayContent.charAt(i);
            if (c == '{') {
                if (depth == 0) start = i;
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0 && start >= 0) {
                    result.add(arrayContent.substring(start, i + 1));
                    start = -1;
                }
            }
        }
        return result;
    }
}