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
            WHERE LOWER(t.name) LIKE LOWER(CONCAT(:prefix, '%'))
            ORDER BY LENGTH(t.name) ASC, t.name ASC
            """)
    List<Tag> searchByPrefix(@Param("prefix") String prefix, Pageable pageable);
}
