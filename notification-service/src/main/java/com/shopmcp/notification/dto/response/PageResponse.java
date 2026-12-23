package com.shopmcp.notification.dto.response;

import com.shopmcp.notification.web.PageQuery;
import java.util.List;
import java.util.function.Function;

public record PageResponse<T>(List<T> content, int page, int size, long totalElements, int totalPages,
                              boolean first, boolean last) {

    public static <T> PageResponse<T> of(List<T> content, int page, int size, long totalElements) {
        int totalPages = size == 0 ? 0 : (int) Math.ceil((double) totalElements / size);
        boolean last = totalPages == 0 || page >= totalPages - 1;
        return new PageResponse<>(List.copyOf(content), page, size, totalElements, totalPages, page == 0, last);
    }

    public static <T> PageResponse<T> of(List<T> content, PageQuery query, long totalElements) {
        return of(content, query.page(), query.size(), totalElements);
    }

    public <R> PageResponse<R> map(Function<T, R> mapper) {
        return new PageResponse<>(content.stream().map(mapper).toList(), page, size, totalElements, totalPages,
                first, last);
    }
}
