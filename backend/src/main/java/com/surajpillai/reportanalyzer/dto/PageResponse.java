package com.surajpillai.reportanalyzer.dto;

import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

/**
 * A stable, explicit pagination envelope.
 *
 * <p>Returning Spring Data's {@code Page} straight out of a controller is convenient and a
 * long-term mistake. {@code PageImpl} is an implementation type whose JSON shape is not part
 * of Spring Data's public contract - it has changed across versions, it serialises an entire
 * nested {@code pageable} object plus {@code sort} descriptors that no client needs, and
 * Spring Data itself logs a warning about exactly this. Any frontend written against that
 * shape can break on a patch upgrade of the backend.
 *
 * <p>Five fields the client actually uses, owned by us, versioned with our API.
 *
 * @param content     the page of items
 * @param page        zero-based page index
 * @param size        requested page size
 * @param totalElements total matching rows across all pages
 * @param totalPages  total number of pages
 */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {

    /** Maps a Spring Data page of entities into a response page of DTOs. */
    public static <E, D> PageResponse<D> of(Page<E> source, Function<E, D> mapper) {
        return new PageResponse<>(
                source.getContent().stream().map(mapper).toList(),
                source.getNumber(),
                source.getSize(),
                source.getTotalElements(),
                source.getTotalPages());
    }

    /** Maps a Spring Data page that already holds the response type. */
    public static <T> PageResponse<T> of(Page<T> source) {
        return of(source, Function.identity());
    }
}
