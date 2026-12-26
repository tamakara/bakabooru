package com.tamakara.bakabooru.module.search.dto;

import lombok.Data;

import java.util.List;

@Data
public class SearchRequestDto {
    /** Natural language query for semantic search. */
    private String query;

    /** SEMANTIC (default when query present) | HYBRID | KEYWORD */
    private String mode = "SEMANTIC";

    /** Optional filename/title substring filter (case-insensitive). */
    private String filename;

    /** Optional space-separated tags filter: "tag1 tag2 -excludeTag" */
    private String tags;

    /** Optional status filter: NORMAL | ANALYZING | ERROR */
    private String status;

    /** Optional file size range in bytes (minSize inclusive, maxSize exclusive). */
    private Long minSize;
    private Long maxSize;

    /** Optional resolution long-edge range in pixels (minLongEdge inclusive, maxLongEdge exclusive). */
    private Integer minLongEdge;
    private Integer maxLongEdge;

    /** Optional image orientations: LANDSCAPE | PORTRAIT | SQUARE */
    private List<String> orientations;

    /** createdAt | viewCount | title | random | relevance */
    private String sort = "createdAt,DESC";

    private String randomSeed;

    /** Optional minimum similarity threshold [0, 1] for semantic search. */
    private Double threshold;

    private Integer page = 0;
    private Integer size = 24;
}
