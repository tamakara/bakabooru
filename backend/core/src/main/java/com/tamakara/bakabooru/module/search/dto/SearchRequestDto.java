package com.tamakara.bakabooru.module.search.dto;

import lombok.Data;

@Data
public class SearchRequestDto {
    /** Unified omnibar query (natural language, filename, or keyword). */
    private String query;

    /** HYBRID (default when query present) | SEMANTIC | KEYWORD */
    private String mode = "HYBRID";

    /** Optional space-separated tags filter: "tag1 tag2 -excludeTag" */
    private String tags;

    /** Optional status filter: NORMAL | ANALYZING | ERROR */
    private String status;

    /** createdAt | viewCount | title | random | relevance */
    private String sort = "createdAt,DESC";

    private String randomSeed;

    /** Optional minimum similarity threshold [0, 1] for semantic search. */
    private Double threshold;

    private Integer page = 0;
    private Integer size = 24;
}
