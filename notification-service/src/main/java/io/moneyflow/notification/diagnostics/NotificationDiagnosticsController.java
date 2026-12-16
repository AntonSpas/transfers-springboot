package io.moneyflow.notification.diagnostics;

import io.moneyflow.notification.notification.NotificationRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Только чтение, доступ по X-Diagnostics-Token (InternalApiTokenFilter). */
@RestController
@RequestMapping("/internal/diagnostics/notifications")
class NotificationDiagnosticsController {

    private final NotificationRepository repository;

    NotificationDiagnosticsController(NotificationRepository repository) {
        this.repository = repository;
    }

    /** Уведомление по событию: на событие оно не больше одного, поэтому в списке ноль или один элемент. */
    @GetMapping
    List<NotificationDiagnosticsResponse> bySourceEvent(@RequestParam UUID sourceEventId) {
        return repository.findBySourceEventId(sourceEventId)
                .map(NotificationDiagnosticsResponse::from)
                .stream()
                .toList();
    }
}
