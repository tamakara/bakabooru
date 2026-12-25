package com.tamakara.bakabooru.module.search.dto;

import java.util.List;

public record SearchResultDto<T>(
        List<T> content,
        int page,
        int size,
        boolean hasNext,
        String mode,
        boolean degraded,
        String degradedReason,
        long elapsedMs
) {
}
