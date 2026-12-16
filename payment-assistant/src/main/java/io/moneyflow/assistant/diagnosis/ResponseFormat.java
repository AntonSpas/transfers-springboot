package io.moneyflow.assistant.diagnosis;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.util.Arrays;
import java.util.stream.Collectors;

/**
 * Что не так с ответом, который не разобрался в {@link Diagnosis}. Исключение Jackson называет значение, а значение
 * пришло от модели и может содержать что угодно, поэтому причина определяется отдельно и без подстановки значений.
 */
final class ResponseFormat {

    private static final String SOURCES = Arrays.stream(Source.values()).map(Enum::name)
            .collect(Collectors.joining(", "));

    private ResponseFormat() {
    }

    /** @return причина для модели; никогда не {@code null} */
    static String problem(String text, JsonMapper mapper) {
        int from = text.indexOf('{');
        int to = text.lastIndexOf('}');
        if (from < 0 || to < from) {
            return "Ответ не разобран: нужен один JSON-объект без другого текста.";
        }
        JsonNode root;
        try {
            root = mapper.readTree(text.substring(from, to + 1));
        } catch (RuntimeException e) {
            return "Ответ не разобран: это не корректный JSON.";
        }
        if (!root.isObject()) {
            return "Ответ не разобран: нужен JSON-объект.";
        }
        JsonNode code = root.get("code");
        if (code == null || code.isContainer() || code.isNull() || !isCode(code.asString())) {
            return "Ответ не разобран: поле code должно быть одним из кодов таблицы, как написано в таблице.";
        }
        JsonNode explanation = root.get("explanation");
        if (explanation == null || explanation.isContainer() || explanation.isNull()) {
            return "Ответ не разобран: нужно поле explanation со строкой.";
        }
        JsonNode evidence = root.get("evidence");
        if (evidence != null && !evidence.isNull()) {
            if (!evidence.isArray()) {
                return "Ответ не разобран: evidence должен быть массивом.";
            }
            int index = 0;
            for (JsonNode item : evidence) {
                index++;
                String problem = evidenceProblem(item, index);
                if (problem != null) {
                    return problem;
                }
            }
        }
        return "Ответ не разобран: нужен один JSON-объект с code из таблицы, explanation и evidence.";
    }

    private static String evidenceProblem(JsonNode item, int number) {
        if (!item.isObject()) {
            return "Ответ не разобран: доказательство №" + number + " должно быть объектом "
                    + "с полями source, id, field, value.";
        }
        JsonNode source = item.get("source");
        if (source == null || source.isContainer() || source.isNull() || !isSource(source.asString())) {
            return "Ответ не разобран: в доказательстве №" + number + " поле source должно быть одним из: "
                    + SOURCES + ". Событие перевода это TRANSFER.";
        }
        for (String field : new String[]{"id", "field", "value"}) {
            JsonNode node = item.get(field);
            if (node != null && node.isContainer()) {
                return "Ответ не разобран: в доказательстве №" + number + " поле " + field
                        + " должно быть строкой, а не объектом или массивом.";
            }
        }
        return null;
    }

    private static boolean isCode(String text) {
        try {
            return DiagnosisCode.valueOf(text) != DiagnosisCode.UNVERIFIED;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static boolean isSource(String text) {
        try {
            Source.valueOf(text);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
