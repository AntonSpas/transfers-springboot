package io.moneyflow.assistant.diagnosis;

import io.moneyflow.assistant.tools.DiagnosticsTools;
import org.springframework.ai.support.ToolCallbacks;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Инструменты для очередного разбора. Они не бины: у каждого разбора свой учёт, а бины {@code ToolCallback}
 * MCP-сервер ещё и опубликовал бы.
 */
@Component
public class RunToolsFactory {

    private final DiagnosticsTools tools;
    private final JsonMapper jsonMapper;

    public RunToolsFactory(DiagnosticsTools tools, JsonMapper jsonMapper) {
        this.tools = tools;
        this.jsonMapper = jsonMapper;
    }

    public ToolCallback[] forRun(DiagnosisRun run) {
        return ToolCallbacks.from(new RunTools(run, tools, jsonMapper));
    }
}
