package com.tamakara.bakabooru.module.analysis.controller;

import com.tamakara.bakabooru.module.analysis.dto.AnalysisQueueSummaryDto;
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

    @PostMapping("/retry-failed")
    public Map<String, Object> retryFailed() {
        return Map.of("retried", analysisJobService.retryAllFailed());
    }

    @DeleteMapping("/failed")
    public Map<String, Object> clearFailed() {
        return Map.of("cleared", analysisJobService.clearFailed());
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
