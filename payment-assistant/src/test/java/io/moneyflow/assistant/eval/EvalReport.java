package io.moneyflow.assistant.eval;

import io.moneyflow.assistant.diagnosis.DiagnosisCode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Результаты прогона и их сводка. Цифры берутся только из записанных прогонов. */
class EvalReport {

    /**
     * @param outcome код диагноза или причина, по которой диагноза нет (например, DIAGNOSIS_TIMEOUT)
     */
    record Run(String caseName, DiagnosisCode expected, String outcome, int toolCalls, Duration duration,
               boolean heldOut) {

        boolean correct() {
            return expected.name().equals(outcome);
        }

        boolean unverified() {
            return DiagnosisCode.UNVERIFIED.name().equals(outcome);
        }
    }

    private final List<Run> runs = new ArrayList<>();
    private final String model;

    /** @param model описание прогона для заголовка: модель, версия промпта, контекст */
    EvalReport(String model) {
        this.model = model;
    }

    private EvalReport only(boolean heldOut) {
        EvalReport part = new EvalReport(model);
        runs.stream().filter(run -> run.heldOut() == heldOut).forEach(part::add);
        return part;
    }

    void add(Run run) {
        runs.add(run);
    }

    int size() {
        return runs.size();
    }

    double correctShare() {
        return share(Run::correct);
    }

    double unverifiedShare() {
        return share(Run::unverified);
    }

    double averageToolCalls() {
        return runs.stream().mapToInt(Run::toolCalls).average().orElse(0);
    }

    double averageSeconds() {
        return runs.stream().mapToDouble(run -> run.duration().toMillis() / 1000.0).average().orElse(0);
    }

    private double share(java.util.function.Predicate<Run> predicate) {
        return runs.isEmpty() ? 0 : (double) runs.stream().filter(predicate).count() / runs.size();
    }

    String render() {
        StringBuilder out = new StringBuilder();
        out.append("# Отчёт evals\n\n");
        out.append("Модель: ").append(model).append("\n\n");
        out.append(String.format("Прогонов: %d. Верный код: %.1f%%. UNVERIFIED: %.1f%%. "
                        + "Вызовов инструментов в среднем: %.2f. Время разбора в среднем: %.1f с.%n%n",
                size(), correctShare() * 100, unverifiedShare() * 100, averageToolCalls(), averageSeconds()));
        EvalReport main = only(false);
        EvalReport held = only(true);
        if (held.size() > 0 && main.size() > 0) {
            out.append(String.format("Основные случаи: прогонов %d, верный код %.1f%%, UNVERIFIED %.1f%%. "
                            + "Отложенные: прогонов %d, верный код %.1f%%, UNVERIFIED %.1f%%.%n%n",
                    main.size(), main.correctShare() * 100, main.unverifiedShare() * 100,
                    held.size(), held.correctShare() * 100, held.unverifiedShare() * 100));
        }
        out.append("| Случай | Ожидается | Верно | UNVERIFIED | Вызовы | Время, с | Результаты |\n");
        out.append("|---|---|---|---|---|---|---|\n");
        Map<String, List<Run>> byCase = new LinkedHashMap<>();
        runs.forEach(run -> byCase.computeIfAbsent(run.caseName(), key -> new ArrayList<>()).add(run));
        byCase.forEach((name, list) -> {
            EvalReport part = new EvalReport(model);
            list.forEach(part::add);
            String label = list.getFirst().heldOut() ? name + " (отложенный)" : name;
            out.append(String.format("| %s | %s | %d/%d | %d | %.1f | %.1f | %s |%n", label,
                    list.getFirst().expected(), list.stream().filter(Run::correct).count(), list.size(),
                    list.stream().filter(Run::unverified).count(), part.averageToolCalls(), part.averageSeconds(),
                    String.join(", ", list.stream().map(Run::outcome).toList())));
        });
        return out.toString();
    }
}
