package com.example

import com.example.ai.DirectGeminiPlannerGateway
import com.example.domain.model.AssistantTask
import com.example.domain.model.GuidanceSessionState
import com.example.domain.model.StepStatus
import com.example.domain.model.TargetBounds
import com.example.domain.model.TaskStatus
import com.example.domain.model.TaskStep
import com.example.domain.port.AutomationResult
import com.example.domain.port.ExtraExplanationResult
import com.example.domain.port.OptionNotFoundResult
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.SmartBrowserResult
import com.example.domain.port.StepEvaluationResult
import com.example.domain.port.TaskPlanResult
import com.example.domain.port.UnconfiguredAiPlannerGateway
import com.example.domain.port.UnconfiguredAutomationExecutorPort
import com.example.domain.port.UnconfiguredSmartBrowserPort
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure JVM unit tests for domain models, session navigation/mode flags, anti-hallucination
 * element verification, and unconfigured ports.
 */
class GuidanceLogicUnitTest {

    @Test
    fun guidanceSessionState_navigationAndOverlayModes_workProperly() {
        val inactive = GuidanceSessionState(isActive = false, currentStepIndex = 0, totalSteps = 3)
        assertFalse(inactive.canGoNext)
        assertFalse(inactive.canGoPrevious)
        assertFalse(inactive.hasAnyOverlayMode)

        val singleStep = GuidanceSessionState(isActive = true, currentStepIndex = 0, totalSteps = 1)
        assertFalse(singleStep.canGoNext)
        assertFalse(singleStep.canGoPrevious)
        assertTrue(singleStep.hasAnyOverlayMode)

        val writtenOnly = GuidanceSessionState(
            isActive = true,
            isVisualPointerEnabled = false,
            isWrittenGuideEnabled = true
        )
        assertTrue(writtenOnly.hasAnyOverlayMode)

        val noModeActive = GuidanceSessionState(
            isActive = true,
            isVisualPointerEnabled = false,
            isWrittenGuideEnabled = false
        )
        assertFalse(noModeActive.hasAnyOverlayMode)

        val firstOfThree = GuidanceSessionState(isActive = true, currentStepIndex = 0, totalSteps = 3)
        assertTrue(firstOfThree.canGoNext)
        assertFalse(firstOfThree.canGoPrevious)

        val middleOfThree = GuidanceSessionState(isActive = true, currentStepIndex = 1, totalSteps = 3)
        assertTrue(middleOfThree.canGoNext)
        assertTrue(middleOfThree.canGoPrevious)

        val lastOfThree = GuidanceSessionState(isActive = true, currentStepIndex = 2, totalSteps = 3)
        assertFalse(lastOfThree.canGoNext)
        assertTrue(lastOfThree.canGoPrevious)
    }

    @Test
    fun assistantTask_activeStepIndex_resolvesActiveThenPendingThenFallback() {
        val step0 = TaskStep(id = 1, taskId = 10, orderIndex = 0, title = "0", instruction = "0", status = StepStatus.COMPLETED)
        val step1 = TaskStep(id = 2, taskId = 10, orderIndex = 1, title = "1", instruction = "1", status = StepStatus.ACTIVE)
        val step2 = TaskStep(id = 3, taskId = 10, orderIndex = 2, title = "2", instruction = "2", status = StepStatus.PENDING)

        val taskWithActive = AssistantTask(
            id = 10,
            userRequest = "اختبار",
            status = TaskStatus.IN_PROGRESS,
            steps = listOf(step0, step1, step2),
            createdAtMillis = 1L,
            updatedAtMillis = 1L
        )
        assertEquals(1, taskWithActive.completedStepsCount)
        assertEquals(1, taskWithActive.activeStepIndex)

        val taskWithPendingOnly = taskWithActive.copy(
            steps = listOf(step0, step1.copy(status = StepStatus.COMPLETED), step2)
        )
        assertEquals(2, taskWithPendingOnly.completedStepsCount)
        assertEquals(2, taskWithPendingOnly.activeStepIndex)

        val taskAllDone = taskWithActive.copy(
            steps = listOf(step0, step1.copy(status = StepStatus.COMPLETED), step2.copy(status = StepStatus.COMPLETED))
        )
        assertEquals(0, taskAllDone.activeStepIndex)
    }

    @Test
    fun unconfiguredPorts_stayExplicitlyUnconfigured_withoutFakeSuccess() = runTest {
        val ai = UnconfiguredAiPlannerGateway()
        assertFalse(ai.isConfigured)
        assertTrue(ai.planTask("افتح الواي فاي") is TaskPlanResult.NotConfigured)
        val dummyStep = TaskStep(id = 1, taskId = 1, orderIndex = 0, title = "س", instruction = "ص", targetBounds = TargetBounds(0, 0, 10, 10))
        assertTrue(ai.requestExtraExplanation("افتح الواي فاي", dummyStep) is ExtraExplanationResult.NotConfigured)
        assertTrue(ai.evaluateStepOnScreen("افتح", dummyStep, emptyList(), null) is StepEvaluationResult.NotConfigured)
        assertTrue(ai.reportOptionNotFound("افتح", dummyStep, emptyList(), null) is OptionNotFoundResult.NotConfigured)

        val browser = UnconfiguredSmartBrowserPort()
        assertFalse(browser.isAvailable)
        assertTrue(browser.prepareGuidedNavigation("https://example.com", "بحث") is SmartBrowserResult.NotImplemented)

        val automation = UnconfiguredAutomationExecutorPort()
        assertFalse(automation.isSupported)
        assertTrue(automation.executeStep(dummyStep) is AutomationResult.NotImplemented)
    }

    @Test
    fun aiPlannerAntiHallucinationAndPrivacySanitizer_blockSensitiveIdsAndFakeLabels() {
        val visible = listOf(
            ScreenElementSnapshot(
                packageName = "com.android.chrome",
                viewIdResourceName = "com.android.chrome:id/import_kml_btn",
                contentDescription = "استيراد",
                text = "استيراد",
                bounds = TargetBounds(10, 20, 200, 100),
                isClickable = true
            ),
            ScreenElementSnapshot(
                packageName = "com.android.chrome",
                viewIdResourceName = "com.android.chrome:id/user_password_input",
                contentDescription = "كلمة المرور",
                text = "123456",
                bounds = TargetBounds(10, 120, 200, 200),
                isClickable = true
            )
        )

        val sanitized = DirectGeminiPlannerGateway.sanitizeElements(visible)
        assertEquals(1, sanitized.size)
        assertEquals("استيراد", sanitized.first().text)

        // Real visible label and resource ID pass verification
        assertEquals(
            "استيراد",
            DirectGeminiPlannerGateway.verifyLabelExistsInElements("استيراد", sanitized)
        )
        assertEquals(
            "import_kml_btn",
            DirectGeminiPlannerGateway.verifyLabelExistsInElements("import_kml_btn", sanitized)
        )
        assertEquals(
            "استير",
            DirectGeminiPlannerGateway.verifyLabelExistsInElements("استير", sanitized)
        )
        // Very short (<3 chars) partial strings must be rejected to avoid false positives
        assertNull(
            DirectGeminiPlannerGateway.verifyLabelExistsInElements("اس", sanitized)
        )
        assertNull(
            DirectGeminiPlannerGateway.verifyLabelExistsInElements("ز", sanitized)
        )
        // Hallucinated button label not present on screen is strictly rejected
        assertNull(
            DirectGeminiPlannerGateway.verifyLabelExistsInElements("زر سحري غير موجود", sanitized)
        )
    }
}
