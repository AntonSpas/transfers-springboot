package io.moneyflow.assistant.client;

import io.moneyflow.assistant.client.DiagnosticsException.Service;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.client.RestClient;

/** Три клиента. {@code RestClient.Builder} — прототип, поэтому у каждого метода он свой. */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties({DiagnosticsProperties.class, ServicesProperties.class})
public class DiagnosticsClientConfig {

    @Bean
    TransferDiagnosticsClient transferDiagnosticsClient(ServicesProperties services,
                                                        DiagnosticsProperties diagnostics,
                                                        RestClient.Builder builder) {
        return new TransferDiagnosticsClient(
                new DiagnosticsHttp(Service.TRANSFER, services.transferUrl(), services, diagnostics, builder));
    }

    @Bean
    LedgerDiagnosticsClient ledgerDiagnosticsClient(ServicesProperties services, DiagnosticsProperties diagnostics,
                                                    RestClient.Builder builder) {
        return new LedgerDiagnosticsClient(
                new DiagnosticsHttp(Service.ACCOUNT, services.accountUrl(), services, diagnostics, builder));
    }

    @Bean
    NotificationDiagnosticsClient notificationDiagnosticsClient(ServicesProperties services,
                                                                DiagnosticsProperties diagnostics,
                                                                RestClient.Builder builder) {
        return new NotificationDiagnosticsClient(
                new DiagnosticsHttp(Service.NOTIFICATION, services.notificationUrl(), services, diagnostics, builder));
    }
}
