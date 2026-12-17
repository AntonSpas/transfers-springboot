package io.moneyflow.notification.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.moneyflow.events.EventTypes;
import io.moneyflow.events.TransferCompletedEvent;
import io.moneyflow.events.TransferFailedEvent;
import io.moneyflow.events.TransferReversedEvent;
import io.moneyflow.notification.support.TestEvents;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Контракт событий со стороны потребителя: эталоны всех версий из {@code events-contract} читаются текущим кодом,
 * причём каждое поле приходит с ожидаемым значением (переименование дало бы {@code null} и уронило сравнение).
 * Старые версии лежат в outbox и Kafka при выкатке, поэтому должны читаться всегда (решения 9 и 104).
 */
class TransferEventContractTest {

    private static final UUID EVENT_ID = id(1);
    private static final UUID TRANSFER_ID = id(2);
    private static final UUID INITIATOR_ID = id(3);
    private static final UUID FROM_ACCOUNT_ID = id(4);
    private static final UUID TO_ACCOUNT_ID = id(5);
    private static final UUID TO_OWNER_ID = id(6);
    private static final BigDecimal AMOUNT = new BigDecimal("10.5000");
    private static final BigDecimal FEE = new BigDecimal("0.1100");
    private static final Instant OCCURRED_AT = Instant.parse("2026-12-17T10:15:30.123456Z");

    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json().build();
    private final TransferEventParser parser = new TransferEventParser(mapper);

    static Stream<Arguments> contracts() {
        return Stream.of(
                Arguments.of("transfer-completed.v1.json", EventTypes.TRANSFER_COMPLETED,
                        new ParsedEvent.Completed(completed(null, null))),
                Arguments.of("transfer-completed.v2.json", EventTypes.TRANSFER_COMPLETED,
                        new ParsedEvent.Completed(completed(TO_OWNER_ID, null))),
                Arguments.of("transfer-completed.v3.json", EventTypes.TRANSFER_COMPLETED,
                        new ParsedEvent.Completed(completed(TO_OWNER_ID, FEE))),
                Arguments.of("transfer-failed.v1.json", EventTypes.TRANSFER_FAILED,
                        new ParsedEvent.Failed(new TransferFailedEvent(EVENT_ID, TRANSFER_ID, INITIATOR_ID,
                                FROM_ACCOUNT_ID, TO_ACCOUNT_ID, AMOUNT, "USD", "INSUFFICIENT_FUNDS", OCCURRED_AT))),
                Arguments.of("transfer-reversed.v1.json", EventTypes.TRANSFER_REVERSED,
                        new ParsedEvent.Reversed(new TransferReversedEvent(EVENT_ID, TRANSFER_ID, INITIATOR_ID,
                                FROM_ACCOUNT_ID, TO_ACCOUNT_ID, AMOUNT, FEE, "USD", OCCURRED_AT, TO_OWNER_ID))));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("contracts")
    void goldenEventIsRead(String file, String type, ParsedEvent expected) throws IOException {
        assertThat(parse(type, golden(file))).isEqualTo(expected);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("contracts")
    void unknownFieldIsIgnored(String file, String type, ParsedEvent expected) throws IOException {
        String extended = golden(file)
                .replaceFirst("\\{", "{ \"addedInFutureVersion\": {\"nested\": [1, \"two\"]},");
        assertThat(extended).contains("addedInFutureVersion");

        assertThat(parse(type, extended)).isEqualTo(expected);
    }

    @Test
    void reversedWithoutOptionalFieldsIsRead() throws IOException {
        String json = golden("transfer-reversed.v1.json")
                .replaceFirst("\\s*\"fee\": 0.1100,", "")
                .replaceFirst(",\\s*\"toOwnerId\": \"[^\"]+\"", "");
        assertThat(json).doesNotContain("fee", "toOwnerId");

        assertThat(parse(EventTypes.TRANSFER_REVERSED, json)).isEqualTo(new ParsedEvent.Reversed(
                new TransferReversedEvent(EVENT_ID, TRANSFER_ID, INITIATOR_ID, FROM_ACCOUNT_ID, TO_ACCOUNT_ID,
                        AMOUNT, BigDecimal.ZERO, "USD", OCCURRED_AT, null)));
    }

    private ParsedEvent parse(String type, String json) {
        return parser.parse(TestEvents.record(type, TRANSFER_ID.toString(), json));
    }

    /** {@code fee == null} запись события сама заменяет нулём: так читаются версии до появления комиссии. */
    private static TransferCompletedEvent completed(UUID toOwnerId, BigDecimal fee) {
        return new TransferCompletedEvent(EVENT_ID, TRANSFER_ID, INITIATOR_ID, FROM_ACCOUNT_ID, TO_ACCOUNT_ID,
                AMOUNT, "USD", OCCURRED_AT, toOwnerId, fee);
    }

    private static UUID id(int n) {
        return UUID.fromString("00000000-0000-4000-8000-00000000000" + n);
    }

    private String golden(String file) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/contract/" + file)) {
            return new String(Objects.requireNonNull(in, "нет эталона " + file).readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
