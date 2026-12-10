package io.moneyflow.transfer.client;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import java.util.UUID;

/**
 * Клиент возврата во внутреннем API account-service: {@code POST /internal/transfers/{transferId}/reversal}.
 *
 * <p>Отображение ответов:
 * <ul>
 *   <li>201/200 → {@link ReversalCallResult.Completed};</li>
 *   <li>409 {@code REVERSAL_INSUFFICIENT_FUNDS} или {@code REVERSAL_WINDOW_EXPIRED} →
 *       {@link ReversalCallResult.Rejected}, без повтора;</li>
 *   <li>любой 5xx, таймаут, сетевая ошибка → повтор (возврат идемпотентен по {@code transferId}); после исчерпания
 *       попыток {@link ReversalCallResult.Unavailable};</li>
 *   <li>всё остальное (401, 400, 403, 404, другой 409, нечитаемый ответ) → {@link ReversalCallResult.UpstreamError},
 *       без повтора, ошибка в лог: перевод здесь существует и принадлежит инициатору, поэтому 403 и 404 означают
 *       рассинхрон сервисов, а не отказ клиенту.</li>
 * </ul>
 * Число попыток и пауза те же, что у перевода ({@code account-service.max-attempts}, {@code retry-backoff}).
 * Секрет {@code X-Internal-Token} в логи не попадает.
 */
@Component
public class AccountReversalClient {

    private static final Logger log = LoggerFactory.getLogger(AccountReversalClient.class);
    private static final int MAX_DETAIL_LENGTH = 200;
    private static final Set<String> REFUSAL_CODES = Set.of("REVERSAL_INSUFFICIENT_FUNDS", "REVERSAL_WINDOW_EXPIRED");

    private final RestClient restClient;
    private final int maxAttempts;
    private final Duration retryBackoff;

    public AccountReversalClient(RestClient accountRestClient, AccountClientProperties properties) {
        this.restClient = accountRestClient;
        this.maxAttempts = properties.maxAttempts();
        this.retryBackoff = properties.retryBackoff();
    }

    public ReversalCallResult reverse(UUID transferId, UUID initiatorId) {
        String lastDetail = "no attempts made";
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            Attempt outcome = attemptOnce(transferId, initiatorId);
            if (outcome instanceof Attempt.Done done) {
                if (done.result() instanceof ReversalCallResult.UpstreamError error) {
                    log.error("account-service reversal call for transfer {} failed and will not be retried: {}",
                            transferId, error.detail());
                }
                return done.result();
            }
            lastDetail = ((Attempt.Retry) outcome).detail();
            log.warn("account-service unavailable for reversal of transfer {} (attempt {}/{}): {}",
                    transferId, attempt, maxAttempts, lastDetail);
            if (attempt < maxAttempts && !pause()) {
                lastDetail = lastDetail + " (retry interrupted)";
                break;
            }
        }
        return new ReversalCallResult.Unavailable(lastDetail);
    }

    private Attempt attemptOnce(UUID transferId, UUID initiatorId) {
        try {
            return restClient.post()
                    .uri("/internal/transfers/{transferId}/reversal", transferId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(new InternalReversalRequest(initiatorId))
                    .exchange((req, response) -> classify(response));
        } catch (ResourceAccessException e) {
            return new Attempt.Retry("network error: " + e.getClass().getSimpleName() + ": " + truncate(e.getMessage()));
        } catch (RestClientException e) {
            return new Attempt.Done(new ReversalCallResult.UpstreamError(
                    "unreadable response: " + e.getClass().getSimpleName()));
        }
    }

    private Attempt classify(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) throws IOException {
        HttpStatusCode statusCode = response.getStatusCode();
        int status = statusCode.value();
        if (statusCode.is2xxSuccessful()) {
            return new Attempt.Done(parseSuccess(response));
        }
        if (statusCode.is5xxServerError()) {
            return new Attempt.Retry("HTTP " + status);
        }
        ErrorBody error = readError(response);
        String code = error == null ? null : error.code();
        if (status == 409 && code != null && REFUSAL_CODES.contains(code)) {
            return new Attempt.Done(new ReversalCallResult.Rejected(code));
        }
        String message = error == null ? "no error body" : truncate(error.message());
        return new Attempt.Done(new ReversalCallResult.UpstreamError("HTTP " + status + " " + code + ": " + message));
    }

    private static ReversalCallResult parseSuccess(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            InternalReversalResult result = response.bodyTo(InternalReversalResult.class);
            if (result == null || result.transferId() == null) {
                return new ReversalCallResult.UpstreamError("successful response without a transferId");
            }
            return new ReversalCallResult.Completed(result);
        } catch (RuntimeException e) {
            return new ReversalCallResult.UpstreamError("unreadable successful response: " + e.getClass().getSimpleName());
        }
    }

    private static ErrorBody readError(RestClient.RequestHeadersSpec.ConvertibleClientHttpResponse response) {
        try {
            return response.bodyTo(ErrorBody.class);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** Ждёт перед повтором. Возвращает {@code false}, если поток прервали: тогда повторы прекращаются. */
    private boolean pause() {
        long millis = retryBackoff.toMillis();
        if (millis <= 0) {
            return true;
        }
        try {
            Thread.sleep(millis);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static String truncate(String text) {
        if (text == null) {
            return "";
        }
        return text.length() <= MAX_DETAIL_LENGTH ? text : text.substring(0, MAX_DETAIL_LENGTH) + "...";
    }

    /** Нужные клиенту поля {@code ApiError} account-service. */
    @JsonIgnoreProperties(ignoreUnknown = true)
    record ErrorBody(String code, String message) {
    }

    /** Итог одной попытки: окончательный результат или «повторить». */
    private sealed interface Attempt {
        record Done(ReversalCallResult result) implements Attempt {
        }

        record Retry(String detail) implements Attempt {
        }
    }
}
