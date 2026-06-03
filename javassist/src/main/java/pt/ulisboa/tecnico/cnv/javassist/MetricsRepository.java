package pt.ulisboa.tecnico.cnv.javassist;

import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.*;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MetricsRepository {

    private static final DynamoDbClient client = DynamoDbClient.create();

    private static final int DYNAMO_BATCH_SIZE = 25;

    public static void update(String tableName, String bucketKey, double complexity) {

        // 1. Verificar se já existe registo
        GetItemResponse existing = client.getItem(GetItemRequest.builder()
            .tableName(tableName)
            .key(Map.of("bucketKey", AttributeValue.fromS(bucketKey)))
            .build());

        if (!existing.hasItem() || existing.item().isEmpty()) {
            // 2a. Não existe — criar novo registo
            Map<String, AttributeValue> item = new HashMap<>();

            item.put("bucketKey",    AttributeValue.fromS(bucketKey));
            item.put("complexity",     AttributeValue.fromN(String.valueOf(complexity)));
            item.put("nRequests",    AttributeValue.fromN("1"));
            item.put("avgError",     AttributeValue.fromN("0"));

            client.putItem(PutItemRequest.builder()
                .tableName(tableName)
                .item(item)
                .build());

        } else {
            // 2b. Existe — atualizar com média incremental
            Map<String, AttributeValue> current = existing.item();

            long n = Long.parseLong(current.get("nRequests").n());
            double comp = Double.parseDouble(current.get("complexity").n());
            double avgError = Double.parseDouble(current.get("avgError").n());

            long nEffective = Math.min(n, 200);

            // Média incremental
            //double newComp = (comp * n + complexity) / (n + 1);
            double newComp     = (comp * nEffective + complexity) / (nEffective + 1.0);

            // Erro = desvio do novo valor em relação à média anterior
            double error = Math.abs(newComp - complexity);
            //double newAvgError = (avgError * n + error) / (n + 1);
            double newAvgError = (avgError * nEffective + error)  / (nEffective + 1.0);

            client.updateItem(UpdateItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("bucketKey", AttributeValue.fromS(bucketKey)))
                .updateExpression("SET complexity = :c, nRequests = :n, avgError = :ae")
                .expressionAttributeValues(Map.of(
                    ":c",  AttributeValue.fromN(String.valueOf(newComp)),
                    ":n",  AttributeValue.fromN(String.valueOf(n + 1)),
                    ":ae", AttributeValue.fromN(String.valueOf(newAvgError))
                ))
                .build());
        }
    }


    // Retorna [estimativa, confiança, erro médio] ou null se não houver dados históricos
    public static double[] getEstimate(String tableName, String bucketKey) {

        GetItemResponse response = client.getItem(GetItemRequest.builder()
            .tableName(tableName)
            .key(Map.of("bucketKey", AttributeValue.fromS(bucketKey)))
            .build());

        if (!response.hasItem() || response.item().isEmpty()) {
            return null;
        }

        Map<String, AttributeValue> item = response.item();
        return new double[]{
            Double.parseDouble(item.get("complexity").n()),    
            Double.parseDouble(item.get("nRequests").n()),   
            Double.parseDouble(item.get("avgError").n())
        };
    }



    public static void bulkLoad(String tableName, String csvClasspathResource) {
        List<Map<String, AttributeValue>> items = parseCsvForBulkLoad(csvClasspathResource);
    
        if (items.isEmpty()) {
            System.out.println("[MetricsRepository] bulkLoad: nenhuma linha em " + csvClasspathResource);
            return;
        }
    
        int written = 0;
        for (int offset = 0; offset < items.size(); offset += DYNAMO_BATCH_SIZE) {
            int end = Math.min(offset + DYNAMO_BATCH_SIZE, items.size());
    
            List<WriteRequest> batch = new ArrayList<>(end - offset);
            for (int i = offset; i < end; i++) {
                batch.add(WriteRequest.builder()
                    .putRequest(PutRequest.builder().item(items.get(i)).build())
                    .build());
            }
    
            Map<String, List<WriteRequest>> requestItems = new HashMap<>();
            requestItems.put(tableName, batch);
    
            BatchWriteItemResponse resp = client.batchWriteItem(
                BatchWriteItemRequest.builder().requestItems(requestItems).build());
    
            written += (end - offset);
            retryUnprocessed(resp.unprocessedItems());
        }
    
        System.out.printf("[MetricsRepository] bulkLoad: %d itens escritos em '%s'%n", written, tableName);
    }
    
    private static void retryUnprocessed(Map<String, List<WriteRequest>> unprocessed) {
        int attempts = 0;
        while (unprocessed != null && !unprocessed.isEmpty() && attempts < 5) {
            attempts++;

            try { 
                Thread.sleep(200L * attempts); 
            } catch (InterruptedException ie) { 
                Thread.currentThread().interrupt(); 
                break; 
            }

            BatchWriteItemResponse retry = client.batchWriteItem(BatchWriteItemRequest.builder().requestItems(unprocessed).build());
            unprocessed = retry.unprocessedItems();
        }
    }
    
    private static List<Map<String, AttributeValue>> parseCsvForBulkLoad(String resource) {
        List<Map<String, AttributeValue>> items = new ArrayList<>();

        try (InputStream is = MetricsRepository.class.getResourceAsStream(resource)) {
            if (is == null) {
                System.err.println("[MetricsRepository] recurso não encontrado: " + resource);
                return items;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
    
            reader.readLine(); // saltar cabeçalho
    
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();

                if (line.isEmpty()) 
                    continue;
    
                // bucketKey usa '#' como separador interno — nunca tem vírgulas
                String[] parts = line.split(",", 4);
                if (parts.length < 4) 
                    continue;
    
                Map<String, AttributeValue> item = new HashMap<>();
                item.put("bucketKey",  AttributeValue.fromS(parts[0].trim()));
                item.put("complexity", AttributeValue.fromN(parts[1].trim()));
                item.put("nRequests",  AttributeValue.fromN(parts[2].trim()));
                item.put("avgError",   AttributeValue.fromN(parts[3].trim()));
                items.add(item);
            }
        } catch (Exception e) {
            System.err.println("[MetricsRepository] erro a ler CSV: " + e.getMessage());
        }
        return items;
    }

    
    //Scan completo
    public static List<Map<String, AttributeValue>> scanAll(String tableName) {
        List<Map<String, AttributeValue>> result = new ArrayList<>();
        Map<String, AttributeValue> lastKey = null;
        do {
            ScanRequest.Builder b = ScanRequest.builder().tableName(tableName);
            if (lastKey != null && !lastKey.isEmpty()) b.exclusiveStartKey(lastKey);
            try {
                ScanResponse resp = client.scan(b.build());
                result.addAll(resp.items());
                lastKey = resp.lastEvaluatedKey();
                if (lastKey != null && lastKey.isEmpty()) lastKey = null;
            } catch (Exception e) {
                System.err.println("[MetricsRepository] Erro scan " + tableName + ": " + e.getMessage());
                break;
            }
        } while (lastKey != null);
        return result;
    }
 

    public static void initCacheIfEmpty(String tableName, String csvClasspathResource) {
        // Verificar se a tabela já tem dados
        GetItemResponse check;
        try {
            ScanResponse resp = client.scan(
                software.amazon.awssdk.services.dynamodb.model.ScanRequest.builder()
                    .tableName(tableName)
                    .limit(1)
                    .build());
            if (!resp.items().isEmpty()) {
                System.out.println("[MetricsRepository] " + tableName + " já tem dados — a saltar.");
                return;
            }
        } catch (Exception e) {
            System.err.println("[MetricsRepository] Erro ao verificar " + tableName + ": " + e.getMessage());
            return;
        }
        // Tabela vazia — fazer upload
        bulkLoad(tableName, csvClasspathResource);
    }
    
}