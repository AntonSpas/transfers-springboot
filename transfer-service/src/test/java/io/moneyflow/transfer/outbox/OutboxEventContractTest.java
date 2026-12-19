package io.moneyflow.transfer.outbox;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.moneyflow.transfer.support.IntegrationTestBase;
import io.moneyflow.transfer.transfer.Transfer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Контракт событий со стороны производителя: то, что {@link OutboxWriter} кладёт в {@code outbox_events}
 * (и что publisher отправит в Kafka), совпадает с эталоном последней версии из {@code events-contract}:
 * тот же набор полей, те же имена, типы JSON и значения. Порядок полей не важен (JSONB его не хранит).
 *
 * <p>Если тест упал после намеренного расширения события, добавьте эталон следующей версии и переключите
 * тест на него. Старые эталоны не менять и не удалять: по ним проверяется, что потребитель читает старые сообщения.
 */
class OutboxEventContractTest extends IntegrationTestBase {

    private static final Instant OCCURRED_AT = Instant.parse("2026-12-17T10:15:30.123456Z");
    private static final UUID TO_OWNER = UUID.fromString("00000000-0000-4000-8000-000000000006");

    @Autowired
    private OutboxWriter writer;
    @Autowired
    private PlatformTransactionManager txManager;
    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void transferCompletedMatchesContract() throws IOException {
        Transfer transfer = pending();
        transfer.complete(OCCURRED_AT, new BigDecimal("0.1100"));

        assertMatches("transfer-completed.v3.json",
                () -> writer.writeTransferCompleted(transfer, TO_OWNER, OCCURRED_AT));
    }

    @Test
    void transferFailedMatchesContract() throws IOException {
        Transfer transfer = pending();
        transfer.fail("INSUFFICIENT_FUNDS", OCCURRED_AT);

        assertMatches("transfer-failed.v1.json", () -> writer.writeTransferFailed(transfer, OCCURRED_AT));
    }

    @Test
    void transferReversedMatchesContract() throws IOException {
        Transfer transfer = pending();
        transfer.complete(OCCURRED_AT, new BigDecimal("0.1100"));
        transfer.reverse(OCCURRED_AT);

        assertMatches("transfer-reversed.v1.json",
                () -> writer.writeTransferReversed(transfer, TO_OWNER, OCCURRED_AT));
    }

    /** Перевод в базу не сохраняется: писателю нужны только его поля. */
    private static Transfer pending() {
        return Transfer.createPending(id(2), "contract-test", id(3), id(4), id(5),
                new BigDecimal("10.5000"), "USD", OCCURRED_AT);
    }

    private static UUID id(int n) {
        return UUID.fromString("00000000-0000-4000-8000-00000000000" + n);
    }

    private void assertMatches(String goldenFile, Supplier<UUID> write) throws IOException {
        UUID eventId = new TransactionTemplate(txManager).execute(status -> write.get());
        // читается текст из базы: именно его publisher отправляет в Kafka
        String payload = jdbc.queryForObject("select payload::text from outbox_events where id = ?",
                String.class, eventId);
        jdbc.update("delete from outbox_events where id = ?", eventId);

        ObjectNode expected = (ObjectNode) read(golden(goldenFile));
        // id события случайный, всё остальное фиксировано
        expected.put("eventId", Objects.requireNonNull(eventId).toString());

        assertThat(read(payload)).as(goldenFile).isEqualTo(expected);
    }

    private JsonNode read(String json) throws IOException {
        return objectMapper.reader()
                .with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                .readTree(json);
    }

    private String golden(String file) throws IOException {
        try (InputStream in = getClass().getResourceAsStream("/contract/" + file)) {
            return new String(Objects.requireNonNull(in, "нет эталона " + file).readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
        }
    }
}
