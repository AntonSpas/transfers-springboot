package io.moneyflow.assistant.diagnosis;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/** Диагноза нет. Отдаётся как problem detail с полем {@code code}. */
public class DiagnosisException extends ErrorResponseException {

    public enum Reason {
        TRANSFER_NOT_FOUND(HttpStatus.NOT_FOUND, "Перевода с таким transferId не существует."),
        MODEL_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Вызов модели не удался. Проверьте, что Ollama запущена; подробности в логе."),
        MODEL_RESPONSE_INVALID(HttpStatus.BAD_GATEWAY, "Модель вернула ответ, который не разбирается."),
        TOOL_CALL_LIMIT(HttpStatus.BAD_GATEWAY, "Модель превысила лимит вызовов инструментов."),
        DIAGNOSIS_TIMEOUT(HttpStatus.GATEWAY_TIMEOUT, "Разбор не уложился в отведённое время.");

        private final HttpStatus status;
        private final String detail;

        Reason(HttpStatus status, String detail) {
            this.status = status;
            this.detail = detail;
        }
    }

    private final Reason reason;

    DiagnosisException(Reason reason, Throwable cause) {
        super(reason.status, problem(reason), cause);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }

    private static ProblemDetail problem(Reason reason) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(reason.status, reason.detail);
        problem.setProperty("code", reason.name());
        return problem;
    }
}
