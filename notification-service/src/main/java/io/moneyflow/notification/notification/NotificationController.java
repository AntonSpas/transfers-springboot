package io.moneyflow.notification.notification;

import io.moneyflow.notification.common.PageResponse;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Публичное API уведомлений. Пользователь это {@code sub} токена; чужие уведомления недоступны по построению. */
@RestController
@RequestMapping("/notifications")
public class NotificationController {

    private static final int MAX_PAGE_SIZE = 100;
    /** Новые сверху; id как второй ключ делает порядок стабильным при одинаковом времени. */
    private static final Sort NEWEST_FIRST = Sort.by(Sort.Direction.DESC, "createdAt").and(Sort.by(Sort.Direction.DESC, "id"));

    private final NotificationRepository repository;

    public NotificationController(NotificationRepository repository) {
        this.repository = repository;
    }

    /**
     * Уведомления текущего пользователя, новые сверху, независимо от состояния доставки. Параметры page и size
     * приводятся к границам, а не отклоняются (как в account-service): page &gt;= 0, 1 &lt;= size &lt;= 100.
     * Pageable напрямую не принимаем: через него клиент мог бы передать свой sort.
     */
    @GetMapping
    public PageResponse<NotificationResponse> list(@AuthenticationPrincipal Jwt jwt,
                                                   @RequestParam(defaultValue = "0") int page,
                                                   @RequestParam(defaultValue = "20") int size) {
        UUID userId = userId(jwt);
        PageRequest pageRequest = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
                NEWEST_FIRST);
        return PageResponse.from(repository.findByUserId(userId, pageRequest), NotificationResponse::from);
    }

    /** {@code sub} токена, выданного account-service, всегда UUID; иное это неверный токен (401). */
    private static UUID userId(Jwt jwt) {
        try {
            return UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BadCredentialsException("Invalid subject");
        }
    }
}
