package io.moneyflow.assistant.mcp;

import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.moneyflow.assistant.tools.DiagnosticsTools;
import io.moneyflow.assistant.tools.ToolException;
import io.moneyflow.assistant.tools.ToolSpecs;
import org.springframework.ai.mcp.annotation.McpTool;
import org.springframework.ai.mcp.annotation.McpToolParam;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

import java.util.function.Supplier;

/**
 * Инструменты {@link DiagnosticsTools} для MCP-клиентов. Результат собирается здесь: брошенное исключение
 * Spring AI отдал бы клиенту с задвоенным сообщением.
 */
@Component
public class DiagnosticsMcpTools {

    private final DiagnosticsTools tools;
    private final JsonMapper jsonMapper;

    public DiagnosticsMcpTools(DiagnosticsTools tools, JsonMapper jsonMapper) {
        this.tools = tools;
        this.jsonMapper = jsonMapper;
    }

    @McpTool(name = ToolSpecs.TRANSFER, description = ToolSpecs.TRANSFER_DESCRIPTION,
            annotations = @McpTool.McpAnnotations(title = "Диагностика перевода", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public CallToolResult getTransferDiagnostics(
            @McpToolParam(description = "UUID перевода", required = true) String transferId) {
        return respond(() -> tools.transferDiagnostics(transferId));
    }

    @McpTool(name = ToolSpecs.LEDGER, description = ToolSpecs.LEDGER_DESCRIPTION,
            annotations = @McpTool.McpAnnotations(title = "Проводки перевода", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public CallToolResult getLedgerEntries(
            @McpToolParam(description = "UUID перевода", required = true) String transferId) {
        return respond(() -> tools.ledgerEntries(transferId));
    }

    @McpTool(name = ToolSpecs.NOTIFICATIONS, description = ToolSpecs.NOTIFICATIONS_DESCRIPTION,
            annotations = @McpTool.McpAnnotations(title = "Уведомления по событию", readOnlyHint = true,
                    destructiveHint = false, idempotentHint = true, openWorldHint = false))
    public CallToolResult getNotifications(
            @McpToolParam(description = "UUID события перевода", required = true) String sourceEventId) {
        return respond(() -> tools.notifications(sourceEventId));
    }

    private CallToolResult respond(Supplier<Object> call) {
        try {
            return CallToolResult.builder().addTextContent(jsonMapper.writeValueAsString(call.get())).build();
        } catch (ToolException e) {
            return CallToolResult.builder().isError(true).addTextContent(e.getMessage()).build();
        }
    }
}
