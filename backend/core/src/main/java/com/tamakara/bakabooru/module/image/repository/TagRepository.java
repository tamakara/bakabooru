package com.tamakara.bakabooru.module.image.repository;

import com.tamakara.bakabooru.module.image.entity.Tag;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface TagRepository extends JpaRepository<Tag, Long> {

    Optional<Tag> findByName(String name);

    @Query("""
            SELECT t FROM Tag t
            WHERE LOWER(t.name) LIKE :containsPattern ESCAPE '\\'
            ORDER BY
              CASE
                WHEN LOWER(t.name) = :exact THEN 0
                WHEN LOWER(t.name) LIKE :prefixPattern ESCAPE '\\' THEN 1
                WHEN LOWER(t.name) LIKE :boundaryUnderscore ESCAPE '\\'
                  OR LOWER(t.name) LIKE :boundaryParen ESCAPE '\\' THEN 2
                ELSE 3
              END ASC,
              LENGTH(t.name) ASC,
              t.name ASC
            """)
    List<Tag> searchByKeyword(
            @Param("exact") String exact,
            @Param("prefixPattern") String prefixPattern,
            @Param("boundaryUnderscore") String boundaryUnderscore,
            @Param("boundaryParen") String boundaryParen,
            @Param("containsPattern") String containsPattern,
            Pageable pageable
    );
}
