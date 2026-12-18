package io.moneyflow.transfer.ratelimit;

import io.moneyflow.transfer.common.ApiException;
import org.springframework.http.HttpStatus;

/** 429 RATE_LIMITED; заголовок Retry-After выставляет GlobalExceptionHandler. */
public class RateLimitExceededException extends ApiException {

    private final long retryAfterSeconds;

    public RateLimitExceededException(long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "Too many requests, retry later");
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
