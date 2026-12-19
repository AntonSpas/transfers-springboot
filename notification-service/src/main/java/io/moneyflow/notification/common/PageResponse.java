package io.moneyflow.notification.common;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/** Собственный формат страницы, тот же, что в account-service: Page из Spring Data наружу не отдаём. */
public record PageResponse<T>(
        List<T> content,
        int page,
        int size,
        long totalElements,
        int totalPages
) {

    public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> mapper) {
        return new PageResponse<>(
                page.getContent().stream().map(mapper).toList(),
                page.getNumber(),
                page.getSize(),
                page.getTotalElements(),
                page.getTotalPages());
    }
}
