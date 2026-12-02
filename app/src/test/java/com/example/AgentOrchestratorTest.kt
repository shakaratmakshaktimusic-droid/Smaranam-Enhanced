package com.example

import com.example.agent.AgentAction
import com.example.agent.AgentOrchestrator
import com.example.agent.AgentPermission
import com.example.agent.AgentPlan
import com.example.agent.AgentPlanner
import com.example.agent.AgentRequest
import com.example.agent.AgentRisk
import com.example.agent.AgentRunResult
import com.example.agent.AgentTool
import com.example.agent.AgentToolResult
import com.example.agent.AgentToolSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentOrchestratorTest {

    private class FakeTool(
        override val spec: AgentToolSpec
    ) : AgentTool {
        var executions = 0
        var shouldCancel = false

        override suspend fun execute(input: Map<String, String>): AgentToolResult {
            executions++
            if (shouldCancel) throw CancellationException("Test cancellation")
            return AgentToolResult(spec.id, "Completed")
        }
    }

    private fun planner(plan: AgentPlan) = AgentPlanner { plan }

    @Test
    fun readOnlyToolRunsWhenPermissionIsGranted() = runTest {
        val tool = FakeTool(
            AgentToolSpec("scripture.search", "Search approved scripture index", AgentPermission.READ_SCRIPTURE, AgentRisk.READ_ONLY)
        )
        val action = AgentAction("a1", tool.spec.id, rationale = "Find a relevant passage")
        val agent = AgentOrchestrator(planner(AgentPlan("Here is a passage.", listOf(action))), listOf(tool))

        val result = agent.run(AgentRequest("Find a passage", setOf(AgentPermission.READ_SCRIPTURE)))

        assertTrue(result is AgentRunResult.Completed)
        assertEquals(1, tool.executions)
    }

    @Test
    fun writeActionRequiresApprovalBeforeExecution() = runTest {
        val tool = FakeTool(
            AgentToolSpec("reminder.create", "Create a local reminder", AgentPermission.CREATE_LOCAL_REMINDER, AgentRisk.LOCAL_REVERSIBLE)
        )
        val action = AgentAction("a2", tool.spec.id, rationale = "Remind the user")
        val agent = AgentOrchestrator(planner(AgentPlan("I can remind you.", listOf(action))), listOf(tool))

        val result = agent.run(
            AgentRequest("Remind me", setOf(AgentPermission.CREATE_LOCAL_REMINDER))
        )

        assertTrue(result is AgentRunResult.NeedsApproval)
        assertEquals(0, tool.executions)
    }

    @Test
    fun ungrantedPermissionDeniesAction() = runTest {
        val tool = FakeTool(
            AgentToolSpec("screen.inspect", "Inspect current screen", AgentPermission.INSPECT_SCREEN_CONTENT, AgentRisk.SENSITIVE)
        )
        val action = AgentAction("a3", tool.spec.id, rationale = "Understand visible content")
        val agent = AgentOrchestrator(planner(AgentPlan("I can inspect it.", listOf(action))), listOf(tool))

        val result = agent.run(AgentRequest("Inspect this"))

        assertTrue(result is AgentRunResult.Rejected)
        assertEquals(0, tool.executions)
    }

    @Test
    fun explicitlyApprovedActionCanRun() = runTest {
        val tool = FakeTool(
            AgentToolSpec("reminder.create", "Create a local reminder", AgentPermission.CREATE_LOCAL_REMINDER, AgentRisk.LOCAL_REVERSIBLE)
        )
        val action = AgentAction("a4", tool.spec.id, rationale = "Create the reminder")
        val agent = AgentOrchestrator(planner(AgentPlan("Done.", listOf(action))), listOf(tool))

        val result = agent.run(
            AgentRequest(
                userText = "Create a reminder",
                grantedPermissions = setOf(AgentPermission.CREATE_LOCAL_REMINDER),
                approvedActionIds = setOf("a4")
            )
        )

        assertTrue(result is AgentRunResult.Completed)
        assertEquals(1, tool.executions)
    }

    @Test
    fun laterApprovalRequirementPreventsEarlierActionsFromRunning() = runTest {
        val readTool = FakeTool(
            AgentToolSpec("scripture.search", "Search approved scripture index", AgentPermission.READ_SCRIPTURE, AgentRisk.READ_ONLY)
        )
        val reminderTool = FakeTool(
            AgentToolSpec("reminder.create", "Create a local reminder", AgentPermission.CREATE_LOCAL_REMINDER, AgentRisk.LOCAL_REVERSIBLE)
        )
        val actions = listOf(
            AgentAction("read-1", readTool.spec.id, rationale = "Find a passage"),
            AgentAction("write-1", reminderTool.spec.id, rationale = "Create a reminder")
        )
        val agent = AgentOrchestrator(planner(AgentPlan("I found a passage and can remind you.", actions)), listOf(readTool, reminderTool))

        val result = agent.run(
            AgentRequest(
                userText = "Find a passage and remind me",
                grantedPermissions = setOf(AgentPermission.READ_SCRIPTURE, AgentPermission.CREATE_LOCAL_REMINDER)
            )
        )

        assertTrue(result is AgentRunResult.NeedsApproval)
        assertEquals(0, readTool.executions)
        assertEquals(0, reminderTool.executions)
    }

    @Test
    fun duplicateActionIdsAreRejectedBeforeExecution() = runTest {
        val tool = FakeTool(
            AgentToolSpec("scripture.search", "Search approved scripture index", AgentPermission.READ_SCRIPTURE, AgentRisk.READ_ONLY)
        )
        val actions = listOf(
            AgentAction("duplicate", tool.spec.id, rationale = "First lookup"),
            AgentAction("duplicate", tool.spec.id, rationale = "Second lookup")
        )
        val agent = AgentOrchestrator(planner(AgentPlan("Looking up passages.", actions)), listOf(tool))

        val result = agent.run(AgentRequest("Find passages", setOf(AgentPermission.READ_SCRIPTURE)))

        assertTrue(result is AgentRunResult.Rejected)
        assertEquals(0, tool.executions)
    }

    @Test(expected = CancellationException::class)
    fun toolCancellationIsNotConvertedIntoOrdinaryFailure() = runTest {
        val tool = FakeTool(
            AgentToolSpec("scripture.search", "Search approved scripture index", AgentPermission.READ_SCRIPTURE, AgentRisk.READ_ONLY)
        ).apply { shouldCancel = true }
        val action = AgentAction("cancel-1", tool.spec.id, rationale = "Find a passage")
        val agent = AgentOrchestrator(planner(AgentPlan("Searching.", listOf(action))), listOf(tool))

        agent.run(AgentRequest("Find a passage", setOf(AgentPermission.READ_SCRIPTURE)))
    }
}
