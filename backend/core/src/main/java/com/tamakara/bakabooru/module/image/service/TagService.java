package com.tamakara.bakabooru.module.image.service;

import com.tamakara.bakabooru.module.image.dto.TagDto;
import com.tamakara.bakabooru.module.image.entity.Tag;
import com.tamakara.bakabooru.module.image.repository.TagRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.List;
import java.util.NoSuchElementException;

@Service
@RequiredArgsConstructor
public class TagService {

    private final TagRepository tagRepository;

    @Transactional(readOnly = true)
    public List<TagDto> search(String query, int limit) {
        int safeLimit = Math.min(Math.max(1, limit), 50);
        String q = query == null ? "" : query.trim();
        return tagRepository.searchByPrefix(q, PageRequest.of(0, safeLimit)).stream()
                .map(t -> new TagDto(t.getId(), t.getName(), t.getType()))
                .toList();
    }

    @Transactional(readOnly = true)
    public Tag getById(Long id) {
        return tagRepository.findById(id)
                .orElseThrow(() -> new NoSuchElementException("标签不存在: " + id));
    }

    @Transactional(readOnly = true)
    public Tag findByName(String name) {
        return tagRepository.findByName(name).orElse(null);
    }

    @Transactional
    public Tag getOrCreateManualTag(String name) {
        if (!StringUtils.hasText(name)) {
            throw new IllegalArgumentException("标签名不能为空");
        }
        String normalized = name.trim();
        return tagRepository.findByName(normalized)
                .orElseGet(() -> tagRepository.save(new Tag(normalized, "general")));
    }
}
