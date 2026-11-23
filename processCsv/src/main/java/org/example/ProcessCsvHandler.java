package org.example;

import com.amazonaws.services.lambda.runtime.Context;
import com.amazonaws.services.lambda.runtime.RequestHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.apache.commons.csv.CSVFormat;
import org.apache.commons.csv.CSVParser;
import org.apache.commons.csv.CSVRecord;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

public class ProcessCsvHandler implements RequestHandler<Map<String, Object>, Void> {

    //variables de entorno para el bucket de destino y la subcarpeta donde se guardarán los archivos JSON
    private static final String DESTINATION_BUCKET = "DESTINATION_BUCKET";
    private static final String SUBFOLDER = "SUBFOLDER";

    //nombre de la columna que contiene el ID del usuario en el archivo CSV para el nombre de cada json
    private static final String USER_ID_COLUMN = "user_id";

    //instancia de ObjectMapper para convertir los registros CSV a JSON
    private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
    private static final Pattern JSON_NUMBER_PATTERN =
            Pattern.compile("-?(?:0|[1-9]\\d*)(?:\\.\\d+)?(?:[eE][+-]?\\d+)?");

    // instancia de S3Client para interactuar con Amazon S3
        private static final S3Client S3_CLIENT = S3Client.builder()
            .httpClientBuilder(UrlConnectionHttpClient.builder())
            .build();

    @Override
    public Void handleRequest(Map<String, Object> input, Context context) {
        String destinationBucket = requiredEnvironmentVariable(DESTINATION_BUCKET);
        String subFolder = requiredEnvironmentVariable(SUBFOLDER);

        if (input == null || !(input.get("Records") instanceof List<?> records) || records.isEmpty()) {
            throw new IllegalArgumentException("The S3 event contains no Records");
        }

        // por cada registro  valida que el formato del objeto sea clave : valor
        // y extrae cada map interno necsario para obtener el bucket y la key del objeto CSV
        //  llama al metodo processCsv para procesarlo
        for (Object recordValue : records) {
            Map<?, ?> record = requiredObject(recordValue, "Records entry");
            Map<?, ?> s3 = requiredObject(record.get("s3"), "s3");
            Map<?, ?> bucket = requiredObject(s3.get("bucket"), "s3.bucket");
            Map<?, ?> object = requiredObject(s3.get("object"), "s3.object");
            String sourceBucket = requiredString(bucket.get("name"), "s3.bucket.name");
            String encodedKey = requiredString(object.get("key"), "s3.object.key");
            String sourceKey = URLDecoder.decode(encodedKey, StandardCharsets.UTF_8);
            processCsv(sourceBucket, sourceKey, destinationBucket, subFolder, context);
        }

        return null;
    }

    //metodo que mira que el formato del objeto "value" sea clave : valor, si no lanza una excepción con el nombre del campo que falta o es inválido
    private static Map<?, ?> requiredObject(Object value, String fieldName) {
        if (value instanceof Map<?, ?> map) {
            return map;
        }
        throw new IllegalArgumentException("S3 event field is missing or invalid: " + fieldName);
    }

    private static String requiredString(Object value, String fieldName) {
        if (value instanceof String text && !text.isBlank()) {
            return text;
        }
        throw new IllegalArgumentException("S3 event field is missing or invalid: " + fieldName);
    }

    // procesa el archivo CSV, convierte cada registro a JSON y lo sube al bucket de destino
    private static void processCsv(
            String sourceBucket,
            String sourceKey,
            String destinationBucket,
            String subFolder,
            Context context) {

        // obtiene el objeto CSV de S3
        GetObjectRequest getRequest = GetObjectRequest.builder()
                .bucket(sourceBucket)
                .key(sourceKey)
                .build();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(S3_CLIENT.getObject(getRequest), StandardCharsets.UTF_8));
             CSVParser parser = CSVFormat.DEFAULT.builder()
                     .setHeader()
                     .setSkipHeaderRecord(true)
                     .build()
                     .parse(reader)) {
            List<String> headers = parser.getHeaderNames();
            if (!headers.contains(USER_ID_COLUMN)) {
                throw new IllegalArgumentException(
                        "CSV object s3://" + sourceBucket + "/" + sourceKey
                                + " must contain a '" + USER_ID_COLUMN + "' column");
            }

            for (CSVRecord csvRecord : parser) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (String header : headers) {
                    row.put(header, inferCsvValue(csvRecord.get(header)));
                }

                String userId = csvRecord.get(USER_ID_COLUMN);
                if (userId == null || userId.isBlank()) {
                    throw new IllegalArgumentException(
                            "CSV record " + csvRecord.getRecordNumber() + " has an empty user_id");
                }

                String objectKey = subFolder + "/" + subFolder + " - usuario - " + userId + ".json";
                byte[] json = OBJECT_MAPPER.writeValueAsBytes(row);
                PutObjectRequest putRequest = PutObjectRequest.builder()
                        .bucket(destinationBucket)
                        .key(objectKey)
                        .contentType("application/json")
                        .build();
                S3_CLIENT.putObject(putRequest, RequestBody.fromBytes(json));
                context.getLogger().log("Uploaded s3://" + destinationBucket + "/" + objectKey + "\n");
            }
        } catch (Exception exception) {
            throw new RuntimeException(
                    "Failed to process CSV s3://" + sourceBucket + "/" + sourceKey, exception);
        }
    }

    private static Object inferCsvValue(String value) {
        if ("true".equalsIgnoreCase(value)) {
            return true;
        }
        if ("false".equalsIgnoreCase(value)) {
            return false;
        }
        if (JSON_NUMBER_PATTERN.matcher(value).matches()) {
            try {
                if (value.contains(".") || value.contains("e") || value.contains("E")) {
                    return new BigDecimal(value);
                }
                return new BigInteger(value);
            } catch (NumberFormatException ignored) {
                // Keep values that cannot be represented as numbers as strings.
            }
        }
        return value;
    }

    // valida que las variables de entorno existan y no estén vacías, si no lanza una excepción
    private static String requiredEnvironmentVariable(String name) {
        String value = System.getenv(name);
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("Required environment variable is not set: " + name);
        }
        return value;
    }
}
