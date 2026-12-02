package com.example.agent

internal object AgentPolicy {

    sealed interface Decision {
        data object Allow : Decision
        data class RequireApproval(val reason: String) : Decision
        data class Deny(val reason: String) : Decision
    }

    fun evaluate(
        action: AgentAction,
        tool: AgentTool,
        request: AgentRequest
    ): Decision {
        if (action.id.isBlank()) {
            return Decision.Deny("The proposed action has no stable identifier.")
        }

        if (tool.spec.id != action.toolId) {
            return Decision.Deny("The selected tool does not match the proposed action.")
        }

        if (tool.spec.requiredPermission !in request.grantedPermissions) {
            return Decision.Deny("This action needs permission that has not been granted.")
        }

        if (action.id in request.approvedActionIds) return Decision.Allow

        return when (tool.spec.risk) {
            AgentRisk.READ_ONLY -> Decision.Allow
            AgentRisk.LOCAL_REVERSIBLE -> Decision.RequireApproval(
                "The assistant wants to change something on this device."
            )
            AgentRisk.SENSITIVE -> Decision.RequireApproval(
                "This action may affect private information or important settings."
            )
            AgentRisk.EXTERNAL -> Decision.RequireApproval(
                "This action would send information outside the device."
            )
        }
    }
}
