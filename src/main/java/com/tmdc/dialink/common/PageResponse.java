package com.tmdc.dialink.common;

import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

/** Paginated list envelope (spec 9): {@code { items, page, size, totalElements }}. */
public record PageResponse<T>(List<T> items, int page, int size, long totalElements) {

    public static final int MAX_SIZE = 100;
    public static final String DEFAULT_SIZE = "20";

    public static <E, T> PageResponse<T> of(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(page.getContent().stream().map(mapper).toList(),
                page.getNumber(), page.getSize(), page.getTotalElements());
    }
}
