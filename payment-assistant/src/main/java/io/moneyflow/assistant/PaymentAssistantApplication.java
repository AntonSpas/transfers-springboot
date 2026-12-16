package io.moneyflow.assistant;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Ассистент по переводам. С ядром общается только по HTTP и только методом GET, в данных ничего не меняет,
 * своей базы у него нет.
 */
@SpringBootApplication
public class PaymentAssistantApplication {

    public static void main(String[] args) {
        SpringApplication.run(PaymentAssistantApplication.class, args);
    }
}
