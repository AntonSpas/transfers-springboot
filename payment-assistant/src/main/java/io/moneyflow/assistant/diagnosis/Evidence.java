package io.moneyflow.assistant.diagnosis;

/**
 * Одно поле одной записи. {@code id} и {@code value} — строки: так их присылает модель, совпадение с данными
 * проверяет Java.
 */
public record Evidence(Source source, String id, String field, String value) {
}
