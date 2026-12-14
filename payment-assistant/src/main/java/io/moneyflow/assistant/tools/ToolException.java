package io.moneyflow.assistant.tools;

/**
 * Инструмент не смог отдать данные. Сообщение написано для модели: по нему она должна понять, что пошло не так
 * и есть ли смысл вызывать инструмент снова.
 */
public class ToolException extends RuntimeException {

    ToolException(String message, Throwable cause) {
        super(message, cause);
    }
}
