package io.moneyflow.notification.consumer;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.moneyflow.events.EventTypes;
import io.moneyflow.events.TransferReversedEvent;
import io.moneyflow.notification.support.TestEvents;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.converter.json.Jackson2ObjectMapperBuilder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Разбор события {@code TransferReversed} без Spring-контекста, тем же {@link ObjectMapper}, что у Spring Boot. */
class TransferEventParserReversedTest {

    private final ObjectMapper mapper = Jackson2ObjectMapperBuilder.json()
            .featuresToDisable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS)
            .build();
    private final TransferEventParser parser = new TransferEventParser(mapper);
    private final TransferReversedEvent reversed =
            TestEvents.reversed(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());

    private ObjectNode tree() {
        return mapper.valueToTree(reversed);
    }

    private ParsedEvent parse(Object json) throws Exception {
        String text = json instanceof String s ? s : mapper.writeValueAsString(json);
        return parser.parse(TestEvents.record(EventTypes.TRANSFER_REVERSED, "key", text));
    }

    @Test
    void parsesTheEvent() throws Exception {
        ParsedEvent parsed = parse(reversed);

        assertThat(parsed).isInstanceOf(ParsedEvent.Reversed.class);
        assertThat(((ParsedEvent.Reversed) parsed).event()).isEqualTo(reversed);
    }

    @Test
    void optionalOwnerAndFeeMayBeMissing() throws Exception {
        ObjectNode node = tree();
        node.remove("toOwnerId");
        node.remove("fee");

        TransferReversedEvent event = ((ParsedEvent.Reversed) parse(node)).event();

        assertThat(event.toOwnerId()).isNull();
        assertThat(event.fee()).isEqualByComparingTo("0");
    }

    @Test
    void unknownFieldsAreIgnored() throws Exception {
        ObjectNode node = tree();
        node.put("somethingNew", true);

        assertThat(parse(node)).isInstanceOf(ParsedEvent.Reversed.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"eventId", "transferId", "initiatorId", "amount", "currency"})
    void missingRequiredFieldIsAParseError(String field) {
        ObjectNode node = tree();
        node.remove(field);

        assertThatThrownBy(() -> parse(node))
                .isInstanceOf(EventParseException.class)
                .hasMessageContaining(field);
    }

    @Test
    void blankCurrencyAndBrokenJsonAreParseErrors() {
        ObjectNode blank = tree();
        blank.put("currency", " ");

        assertThatThrownBy(() -> parse(blank)).isInstanceOf(EventParseException.class);
        assertThatThrownBy(() -> parse("{not json")).isInstanceOf(EventParseException.class);
    }

    @Test
    void emptyObjectIsRejected() {
        assertThatThrownBy(() -> parse("{}")).isInstanceOf(EventParseException.class);
    }
}
