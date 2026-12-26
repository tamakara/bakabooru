package com.tamakara.bakabooru.module.model.client;

import com.tamakara.bakabooru.config.InferenceProperties;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class InferenceClient {

    private final RestClient searchClient;
    private final RestClient analysisClient;

    public InferenceClient(InferenceProperties props) {
        String baseUrl = props.getUrl().replaceAll("/+$", "");
        this.searchClient = buildClient(baseUrl, props.getSearchTimeoutMs());
        this.analysisClient = buildClient(baseUrl, props.getAnalysisTimeoutMs());
    }

    private RestClient buildClient(String baseUrl, int readTimeoutMs) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(Duration.ofMillis(readTimeoutMs));
        return RestClient.builder()
                .baseUrl(baseUrl)
                .defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE)
                .requestFactory(factory)
                .build();
    }

    public List<RemoteModelInfo> listModels() {
        List<RemoteModelInfo> list = searchClient.get()
                .uri("/v1/models")
                .retrieve()
                .body(new ParameterizedTypeReference<>() {});
        return list == null ? List.of() : list;
    }

    public RemoteRuntimeInfo getRuntimeInfo() {
        return searchClient.get()
                .uri("/v1/models/runtime")
                .retrieve()
                .body(RemoteRuntimeInfo.class);
    }

    public RemoteModelInfo downloadModel(String modelId, String hfToken, boolean autoLoad) {
        Map<String, Object> body = new HashMap<>();
        body.put("autoLoad", autoLoad);
        if (hfToken != null && !hfToken.isBlank()) {
            body.put("hfToken", hfToken);
        }
        return searchClient.post()
                .uri("/v1/models/{id}/download", modelId)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body)
                .retrieve()
                .body(RemoteModelInfo.class);
    }

    public RemoteModelInfo loadModel(String modelId) {
        return searchClient.post()
                .uri("/v1/models/{id}/load?background=true", modelId)
                .retrieve()
                .body(RemoteModelInfo.class);
    }

    public RemoteModelInfo loadModelBlocking(String modelId) {
        return analysisClient.post()
                .uri("/v1/models/{id}/load?background=false", modelId)
                .retrieve()
                .body(RemoteModelInfo.class);
    }

    public RemoteModelInfo unloadModel(String modelId) {
        return searchClient.post()
                .uri("/v1/models/{id}/unload", modelId)
                .retrieve()
                .body(RemoteModelInfo.class);
    }

    public RemoteModelInfo deleteModel(String modelId) {
        return searchClient.delete()
                .uri("/v1/models/{id}", modelId)
                .retrieve()
                .body(RemoteModelInfo.class);
    }

    public EmbeddingResponse encodeText(String query, String modelId) {
        Map<String, String> payload = Map.of("query", query, "model_id", modelId);
        try {
            return postEncodeText(payload);
        } catch (RestClientException firstFailure) {
            // Pure idempotent read-only inference: retry once on transient connection resets.
            return postEncodeText(payload);
        }
    }

    private EmbeddingResponse postEncodeText(Map<String, String> payload) {
        return searchClient.post()
                .uri("/v1/embeddings/text")
                .contentType(MediaType.APPLICATION_JSON)
                .body(payload)
                .retrieve()
                .body(EmbeddingResponse.class);
    }

    public EmbeddingResponse encodeImageFile(MultipartFile file, String modelId) throws IOException {
        String filename = file.getOriginalFilename() != null ? file.getOriginalFilename() : "query.jpg";
        return searchClient.post()
                .uri("/v1/embeddings/image-file?model_id={modelId}", modelId)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipartFile(file.getBytes(), filename))
                .retrieve()
                .body(EmbeddingResponse.class);
    }

    public TagAnalyzeResponse analyzeTags(byte[] imageBytes, String filename, String modelId, double threshold) {
        return analysisClient.post()
                .uri("/v1/images/tags?model_id={modelId}&threshold={threshold}", modelId, threshold)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipartFile(imageBytes, filename))
                .retrieve()
                .body(TagAnalyzeResponse.class);
    }

    public VectorAnalyzeResponse analyzeVectors(byte[] imageBytes, String filename, String modelId) {
        return analysisClient.post()
                .uri("/v1/images/vectors?model_id={modelId}", modelId)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipartFile(imageBytes, filename))
                .retrieve()
                .body(VectorAnalyzeResponse.class);
    }

    public BatchTagAnalyzeResponse analyzeTagsBatch(List<ImagePayload> payloads, String modelId, double threshold) {
        return analysisClient.post()
                .uri("/v1/images/tags/batch?model_id={modelId}&threshold={threshold}", modelId, threshold)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipartFiles(payloads))
                .retrieve()
                .body(BatchTagAnalyzeResponse.class);
    }

    public BatchVectorAnalyzeResponse analyzeVectorsBatch(List<ImagePayload> payloads, String modelId) {
        return analysisClient.post()
                .uri("/v1/images/vectors/batch?model_id={modelId}", modelId)
                .contentType(MediaType.MULTIPART_FORM_DATA)
                .body(multipartFiles(payloads))
                .retrieve()
                .body(BatchVectorAnalyzeResponse.class);
    }

    private MultiValueMap<String, Object> multipartFile(byte[] bytes, String filename) {
        String safeName = (filename != null && !filename.isBlank()) ? filename : "image.bin";
        ByteArrayResource resource = new ByteArrayResource(bytes) {
            @Override
            public String getFilename() {
                return safeName;
            }
        };
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add("file", resource);
        return body;
    }

    private MultiValueMap<String, Object> multipartFiles(List<ImagePayload> payloads) {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        for (int i = 0; i < payloads.size(); i++) {
            ImagePayload payload = payloads.get(i);
            String safeName = (payload.filename() != null && !payload.filename().isBlank())
                    ? payload.filename()
                    : ("image_" + i + ".bin");
            ByteArrayResource resource = new ByteArrayResource(payload.bytes()) {
                @Override
                public String getFilename() {
                    return safeName;
                }
            };
            body.add("files", resource);
        }
        return body;
    }

    public record RemoteRuntimeInfo(
            String device,
            String gpuName,
            long vramUsedBytes,
            long vramTotalBytes,
            long processRssBytes
    ) {
    }

    public record RemoteModelInfo(
            String id,
            String name,
            String type,
            Integer dimension,
            Double defaultThreshold,
            boolean requiresAuth,
            String description,
            List<String> languages,
            String vramHint,
            String huggingFaceUrl,
            String state,
            boolean loaded,
            String loadState,
            String loadError,
            double downloadProgress,
            long downloadedBytes,
            long totalBytes,
            String currentFile,
            String errorMessage,
            long diskBytes,
            long runtimeMemoryBytes,
            int activeRequests,
            int queuedRequests
    ) {
    }

    public record EmbeddingResponse(String model_id, int dimension, List<Double> embedding) {
    }

    public record PredictedTag(String name, double score, String category) {
    }

    public record TagAnalyzeResponse(String model_id, List<PredictedTag> tags) {
    }

    public record VectorAnalyzeResponse(String model_id, int dimension, List<Double> embedding) {
    }

    public record ImagePayload(byte[] bytes, String filename) {
    }

    public record BatchTagItem(List<PredictedTag> tags, String error) {
    }

    public record BatchTagAnalyzeResponse(String model_id, List<BatchTagItem> items) {
    }

    public record BatchVectorItem(List<Double> embedding, String error) {
    }

    public record BatchVectorAnalyzeResponse(String model_id, int dimension, List<BatchVectorItem> items) {
    }
}
