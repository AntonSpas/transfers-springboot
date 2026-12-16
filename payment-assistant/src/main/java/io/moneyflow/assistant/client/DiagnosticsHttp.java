package io.moneyflow.assistant.client;

import io.moneyflow.assistant.client.DiagnosticsException.Reason;
import io.moneyflow.assistant.client.DiagnosticsException.Service;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

import java.net.URI;
import java.net.http.HttpClient;

/**
 * Общая часть клиентов: только GET, секрет в заголовке, таймауты и разбор отказов.
 * Перенаправления не выполняются: секрет не должен уйти по чужому адресу. Прокси не используется по той же причине.
 */
final class DiagnosticsHttp {

    static final String TOKEN_HEADER = "X-Diagnostics-Token";

    private final Service service;
    private final RestClient restClient;

    DiagnosticsHttp(Service service, URI baseUrl, ServicesProperties services, DiagnosticsProperties diagnostics,
                    RestClient.Builder builder) {
        HttpClient httpClient = HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(services.connectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .proxy(HttpClient.Builder.NO_PROXY)
                .build();
        JdkClientHttpRequestFactory requestFactory = new JdkClientHttpRequestFactory(httpClient);
        requestFactory.setReadTimeout(services.readTimeout());

        this.service = service;
        this.restClient = builder
                .baseUrl(baseUrl.toString())
                .requestFactory(requestFactory)
                .defaultHeader(TOKEN_HEADER, diagnostics.apiToken())
                .build();
    }

    <T> T get(ParameterizedTypeReference<T> type, String uriTemplate, Object... variables) {
        ResponseEntity<T> response;
        try {
            response = restClient.get().uri(uriTemplate, variables).retrieve().toEntity(type);
        } catch (RestClientResponseException e) {
            throw new DiagnosticsException(service, reasonOf(e), e);
        } catch (RestClientException e) {
            throw new DiagnosticsException(service, Reason.UNAVAILABLE, e);
        }
        T body = response.getBody();
        if (!response.getStatusCode().is2xxSuccessful() || body == null) {
            throw new DiagnosticsException(service, Reason.UNAVAILABLE, null);
        }
        return body;
    }

    private Reason reasonOf(RestClientResponseException e) {
        int status = e.getStatusCode().value();
        if (status == 401 || status == 403) {
            return Reason.UNAUTHORIZED;
        }
        // Только с этим кодом: 404 от неверного адреса не должен выглядеть как «перевода нет»
        if (status == 404 && service == Service.TRANSFER
                && e.getResponseBodyAsString().contains("\"TRANSFER_NOT_FOUND\"")) {
            return Reason.NOT_FOUND;
        }
        return Reason.UNAVAILABLE;
    }
}
