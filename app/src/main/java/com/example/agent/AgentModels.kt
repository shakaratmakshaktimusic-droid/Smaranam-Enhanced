package com.example.agent

/**
 * Capabilities are deliberately explicit. A model may propose an action, but it
 * cannot grant itself permission to perform that action.
 */
enum class AgentPermission {
    READ_SCRIPTURE,
    READ_APP_CONTEXT,
    CREATE_LOCAL_REMINDER,
    CHANGE_FOCUS_SESSION,
    INSPECT_SCREEN_CONTENT,
    SEND_EXTERNAL_CONTENT
}

enum class AgentRisk {
    READ_ONLY,
    LOCAL_REVERSIBLE,
    SENSITIVE,
    EXTERNAL
}

data class AgentRequest(
    val userText: String,
    val grantedPermissions: Set<AgentPermission> = emptySet(),
    val approvedActionIds: Set<String> = emptySet()
)

data class AgentAction(
    val id: String,
    val toolId: String,
    val input: Map<String, String> = emptyMap(),
    val rationale: String
)

data class AgentPlan(
    val assistantMessage: String,
    val actions: List<AgentAction> = emptyList()
)

sealed interface AgentRunResult {
    data class Completed(
        val assistantMessage: String,
        val toolResults: List<AgentToolResult>
    ) : AgentRunResult

    data class NeedsApproval(
        val assistantMessage: String,
        val action: AgentAction,
        val reason: String
    ) : AgentRunResult

    data class Rejected(val reason: String) : AgentRunResult
    data class Failed(val reason: String) : AgentRunResult
}
