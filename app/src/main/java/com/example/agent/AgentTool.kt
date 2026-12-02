package com.example.agent

data class AgentToolSpec(
    val id: String,
    val description: String,
    val requiredPermission: AgentPermission,
    val risk: AgentRisk
)

data class AgentToolResult(
    val toolId: String,
    val summary: String,
    val data: Map<String, String> = emptyMap()
)

/**
 * Tools are narrow adapters around app capabilities. Never expose a general
 * shell, arbitrary code execution, or unrestricted Android intents as a tool.
 */
interface AgentTool {
    val spec: AgentToolSpec

    suspend fun execute(input: Map<String, String>): AgentToolResult
}

/** The model integration implements this interface; the agent core stays model-agnostic. */
fun interface AgentPlanner {
    suspend fun createPlan(userText: String): AgentPlan
}
