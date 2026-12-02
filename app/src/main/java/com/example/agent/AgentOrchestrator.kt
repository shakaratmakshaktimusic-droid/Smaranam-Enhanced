package com.example.agent

import kotlinx.coroutines.CancellationException

/**
 * Small, deterministic execution loop. Planning can be powered by a hosted or
 * local model; tool execution and permission enforcement remain in app code.
 */
class AgentOrchestrator(
    private val planner: AgentPlanner,
    tools: List<AgentTool>,
    private val maxActionsPerTurn: Int = DEFAULT_MAX_ACTIONS_PER_TURN
) {
    private val toolsById = tools.associateBy { it.spec.id }

    init {
        require(maxActionsPerTurn in 1..MAX_ALLOWED_ACTIONS_PER_TURN) {
            "Action limit must be between 1 and $MAX_ALLOWED_ACTIONS_PER_TURN."
        }
        require(toolsById.size == tools.size) { "Agent tool IDs must be unique." }
        require(tools.all { it.spec.id.isNotBlank() }) { "Agent tool IDs cannot be blank." }
    }

    suspend fun run(request: AgentRequest): AgentRunResult {
        if (request.userText.isBlank()) {
            return AgentRunResult.Rejected("Please provide a request.")
        }

        val plan = try {
            planner.createPlan(request.userText)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return AgentRunResult.Failed("The assistant could not prepare a plan. Please try again.")
        }

        if (plan.actions.size > maxActionsPerTurn) {
            return AgentRunResult.Rejected(
                "This plan exceeds the safe limit of $maxActionsPerTurn actions."
            )
        }

        if (plan.actions.map { it.id }.toSet().size != plan.actions.size) {
            return AgentRunResult.Rejected("The plan contains duplicate action identifiers.")
        }

        // Preflight the entire plan before performing any side effects. This prevents
        // an early read/write action from running when a later action needs approval.
        val approvedActions = mutableListOf<Pair<AgentAction, AgentTool>>()
        for (action in plan.actions) {
            val tool = toolsById[action.toolId]
                ?: return AgentRunResult.Rejected("The requested capability is not available.")

            when (val decision = AgentPolicy.evaluate(action, tool, request)) {
                AgentPolicy.Decision.Allow -> approvedActions += action to tool
                is AgentPolicy.Decision.RequireApproval -> {
                    return AgentRunResult.NeedsApproval(
                        assistantMessage = plan.assistantMessage,
                        action = action,
                        reason = decision.reason
                    )
                }
                is AgentPolicy.Decision.Deny -> {
                    return AgentRunResult.Rejected(decision.reason)
                }
            }
        }

        val results = mutableListOf<AgentToolResult>()
        for ((action, tool) in approvedActions) {
            val result = try {
                tool.execute(action.input)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return AgentRunResult.Failed(
                    "A requested action failed. No further actions were run."
                )
            }
            results += result
        }

        return AgentRunResult.Completed(plan.assistantMessage, results)
    }

    companion object {
        const val DEFAULT_MAX_ACTIONS_PER_TURN = 4
        const val MAX_ALLOWED_ACTIONS_PER_TURN = 8
    }
}
