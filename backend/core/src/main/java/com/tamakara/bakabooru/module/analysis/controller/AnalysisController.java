package com.tamakara.bakabooru.module.analysis.controller;

import com.tamakara.bakabooru.module.analysis.dto.AnalysisQueueSummaryDto;
import com.tamakara.bakabooru.module.analysis.dto.ModelJobsResponseDto;
import com.tamakara.bakabooru.module.analysis.service.AnalysisJobService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/analysis")
@RequiredArgsConstructor
public class AnalysisController {

    private final AnalysisJobService analysisJobService;

    @GetMapping("/summary")
    public AnalysisQueueSummaryDto summary() {
        return analysisJobService.getSummary();
    }

    @GetMapping("/jobs")
    public ModelJobsResponseDto listJobs(
            @RequestParam String modelId,
            @RequestParam(required = false) String status,
            @RequestParam(required = false, defaultValue = "0") int page,
            @RequestParam(required = false, defaultValue = "50") int size
    ) {
        return analysisJobService.listJobsByModel(modelId, status, page, size);
    }

    @DeleteMapping("/jobs")
    public Map<String, Object> clearJobs(@RequestParam String modelId) {
        return Map.of("cleared", analysisJobService.clearModelJobs(modelId));
    }

    @PostMapping("/pause")
    public Map<String, Object> pauseModel(@RequestParam String modelId) {
        boolean paused = analysisJobService.setModelPaused(modelId, true);
        return Map.of("modelId", modelId, "paused", paused);
    }

    @PostMapping("/resume")
    public Map<String, Object> resumeModel(@RequestParam String modelId) {
        boolean paused = analysisJobService.setModelPaused(modelId, false);
        return Map.of("modelId", modelId, "paused", paused);
    }

    @PostMapping("/jobs/{jobId}/retry")
    public Map<String, Object> retryJob(@PathVariable Long jobId) {
        return Map.of("retried", analysisJobService.retryJob(jobId));
    }

    @PostMapping("/retry-failed")
    public Map<String, Object> retryFailed(@RequestParam(required = false) String modelId) {
        return Map.of("retried", analysisJobService.retryAllFailed(modelId));
    }

    @DeleteMapping("/failed")
    public Map<String, Object> clearFailed(@RequestParam(required = false) String modelId) {
        return Map.of("cleared", analysisJobService.clearFailed(modelId));
    }

    @PostMapping("/backfill-vectors")
    public Map<String, Object> backfillVectors(@RequestParam(required = false) String modelId) {
        return Map.of("enqueued", analysisJobService.backfillMissingVectors(modelId));
    }

    @PostMapping("/backfill-tags")
    public Map<String, Object> backfillTags(@RequestParam(required = false) String modelId) {
        return Map.of("enqueued", analysisJobService.backfillMissingTags(modelId));
    }

    @PostMapping("/images/{id}/tags")
    public Map<String, Object> enqueueTags(@PathVariable Long id) {
        analysisJobService.enqueueTags(id);
        return Map.of("queued", true);
    }

    @PostMapping("/images/{id}/vectors")
    public Map<String, Object> enqueueVectors(@PathVariable Long id) {
        analysisJobService.enqueueVectors(id);
        return Map.of("queued", true);
    }

    @PostMapping("/batch/tags")
    public Map<String, Object> batchTags(@RequestBody Map<String, List<Long>> body) {
        List<Long> ids = body == null ? List.of() : body.getOrDefault("ids", List.of());
        return Map.of("enqueued", analysisJobService.enqueueBatchTags(ids));
    }

    @PostMapping("/batch/vectors")
    public Map<String, Object> batchVectors(@RequestBody Map<String, List<Long>> body) {
        List<Long> ids = body == null ? List.of() : body.getOrDefault("ids", List.of());
        return Map.of("enqueued", analysisJobService.enqueueBatchVectors(ids));
    }
}
