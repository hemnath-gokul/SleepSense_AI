package com.sleepsense.analysis.dto;

import java.util.List;

import org.springframework.data.domain.Page;

/**
 * Stable pagination envelope. Spring's raw {@code Page} JSON shape is an
 * implementation detail; this contract is explicit and documented in OpenAPI.
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages,
        boolean first,
        boolean last) {

    public static <T> PageResponse<T> from(Page<T> page) {
        return new PageResponse<>(
                page.getContent(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages(),
                page.isFirst(),
                page.isLast());
    }
}
