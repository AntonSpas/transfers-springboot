package io.moneyflow.assistant.client;

/** Отказы клиентов для тестов других пакетов: конструктор исключения снаружи пакета недоступен. */
public final class DiagnosticsFailures {

    private DiagnosticsFailures() {
    }

    public static DiagnosticsException failure(DiagnosticsException.Service service,
                                               DiagnosticsException.Reason reason) {
        return new DiagnosticsException(service, reason, null);
    }
}
