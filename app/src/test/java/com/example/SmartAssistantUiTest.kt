package com.example

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.example.domain.model.TaskStep
import com.example.domain.port.ConnectionTestResult
import com.example.domain.port.ExtraExplanationResult
import com.example.domain.port.OptionNotFoundResult
import com.example.domain.port.PlannedStepDraft
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.TaskPlanResult
import com.example.domain.port.TaskPlannerGateway
import com.example.domain.port.UnconfiguredAiPlannerGateway
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp")
class SmartAssistantUiTest {

    private object MutableTestPlannerGateway : TaskPlannerGateway {
        var delegate: TaskPlannerGateway = UnconfiguredAiPlannerGateway()
        override val isConfigured: Boolean
            get() = delegate.isConfigured

        override suspend fun planTask(userRequest: String): TaskPlanResult =
            delegate.planTask(userRequest)

        override suspend fun requestExtraExplanation(
            taskRequest: String,
            step: TaskStep
        ): ExtraExplanationResult = delegate.requestExtraExplanation(taskRequest, step)

        override suspend fun reportOptionNotFound(
            taskRequest: String,
            step: TaskStep,
            visibleElements: List<ScreenElementSnapshot>,
            screenPackage: String?
        ): OptionNotFoundResult =
            delegate.reportOptionNotFound(taskRequest, step, visibleElements, screenPackage)

        override suspend fun testConnection(overrideApiKey: String?): ConnectionTestResult =
            delegate.testConnection(overrideApiKey)
    }

    private val gatewayRule = object : ExternalResource() {
        override fun before() {
            MutableTestPlannerGateway.delegate = UnconfiguredAiPlannerGateway()
            val app = ApplicationProvider.getApplicationContext<SmartAssistantApplication>()
            app.container.setPlannerGatewayForTesting(MutableTestPlannerGateway)
        }
    }

    private val composeRule = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val ruleChain: RuleChain = RuleChain.outerRule(gatewayRule).around(composeRule)

    @Test
    fun fullUserJourney_request_steps_guidance_statusTransitions_historyFilters_andSettings() {
        composeRule.waitForIdle()

        // 1. Submit Arabic user request on Home screen
        composeRule.onNodeWithTag("request_input")
            .performScrollTo()
            .assertIsDisplayed()
            .performTextInput("تفعيل توفير البطارية")
        composeRule.onNodeWithTag("send_request_button")
            .performScrollTo()
            .performClick()

        // 2. Wait for Room insert + navigation to Current Task screen
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("current_task_list")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("تفعيل توفير البطارية").assertIsDisplayed()

        // 3. Add two manual steps
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("add_step_button"))
        composeRule.onNodeWithTag("add_step_button").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("manual_step_title_input")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("manual_step_title_input").performTextInput("افتح الإعدادات")
        composeRule.onNodeWithTag("manual_step_instruction_input")
            .performTextInput("اضغط على أيقونة الإعدادات في الشاشة الرئيسية")
        composeRule.onNodeWithTag("save_manual_step_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("افتح الإعدادات")).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("add_step_button"))
        composeRule.onNodeWithTag("add_step_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("manual_step_title_input")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("manual_step_title_input").performTextInput("اختر البطارية")
        composeRule.onNodeWithTag("manual_step_instruction_input")
            .performTextInput("اختر قسم البطارية ثم فعّل وضع التوفير")
        composeRule.onNodeWithTag("save_manual_step_button").performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("الخطوة 1 من 2")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasText("اختر البطارية"))
        composeRule.onNodeWithText("اختر البطارية").assertIsDisplayed()

        // 4. Start guidance session and verify Next / Previous / More Info / Not Found / Stop buttons
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("toggle_guidance_button"))
        composeRule.onNodeWithTag("toggle_guidance_button").performClick()
        composeRule.waitForIdle()

        val rationaleNodes = composeRule.onAllNodes(hasTestTag("rationale_dismiss_button"))
            .fetchSemanticsNodes()
        if (rationaleNodes.isNotEmpty()) {
            composeRule.onNodeWithTag("rationale_dismiss_button").performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("guidance_next_button"))
        composeRule.onNodeWithTag("guidance_next_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("guidance_prev_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("guidance_more_info_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("guidance_not_found_button").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("guidance_stop_button").performClick()
        composeRule.waitForIdle()

        // 5. Test Task Status lifecycle buttons: Pause -> Resume -> Complete
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("pause_task_button"))
        composeRule.onNodeWithTag("pause_task_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("resume_task_button")).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("resume_task_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("pause_task_button")).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("complete_task_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("مكتملة")).fetchSemanticsNodes().isNotEmpty()
        }

        // 6. Navigate to History and verify filters (Active hides completed task, Completed shows it)
        composeRule.onNodeWithTag("nav_history").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("تفعيل توفير البطارية")).fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("filter_active_chip").performClick()
        composeRule.waitForIdle()
        assertTrueCompat(
            composeRule.onAllNodes(hasText("تفعيل توفير البطارية")).fetchSemanticsNodes().isEmpty()
        )

        composeRule.onNodeWithTag("filter_completed_chip").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("تفعيل توفير البطارية")).fetchSemanticsNodes().isNotEmpty()
        }

        // 7. Navigate to Settings and verify screen extraction + target + visual toggles
        composeRule.onNodeWithTag("nav_settings").performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("switch_auto_target_selection").performScrollTo().performClick()
        composeRule.onNodeWithTag("switch_screen_extraction").performScrollTo().performClick()
        composeRule.onNodeWithTag("switch_highlight_ring").performScrollTo().performClick()
        composeRule.onNodeWithTag("switch_animate_arrow").performScrollTo().performClick()
        composeRule.onNodeWithTag("accent_teal_chip").performScrollTo().performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_overlay_button")
            .performScrollTo()
            .performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("rationale_dismiss_button").assertIsDisplayed().performClick()
    }

    @Test
    fun floatingSmartGuide_thirdButton_notFound_andSettingsNavigation() {
        MutableTestPlannerGateway.delegate = object : TaskPlannerGateway {
            override val isConfigured: Boolean = true
            override suspend fun planTask(userRequest: String): TaskPlanResult {
                return TaskPlanResult.Success(
                    listOf(
                        PlannedStepDraft("افتح Chrome", "افتح متصفح Chrome وانتقل إلى Google My Maps", "Chrome"),
                        PlannedStepDraft("استيراد ملف KML", "افتح الخريطة ثم اختر استيراد لتحديد ملف KML", "استيراد")
                    )
                )
            }

            override suspend fun requestExtraExplanation(taskRequest: String, step: TaskStep): ExtraExplanationResult {
                return ExtraExplanationResult.Success("اختر طبقة جديدة ثم اضغط استيراد.")
            }

            override suspend fun reportOptionNotFound(
                taskRequest: String,
                step: TaskStep,
                visibleElements: List<ScreenElementSnapshot>,
                screenPackage: String?
            ): OptionNotFoundResult {
                return OptionNotFoundResult.Success(
                    alternativeGuidance = "مرر للأسفل أو فعّل وضع سطح المكتب في المتصفح.",
                    clarificationQuestion = "هل تظهر عبارة إضافة طبقة أمامك؟",
                    matchedAlternativeLabel = null
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("request_input")
            .performScrollTo()
            .performTextInput("أريد الدخول إلى Google My Maps وإضافة ملف KML")
        composeRule.onNodeWithTag("send_request_button")
            .performScrollTo()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("written_guide_button")).fetchSemanticsNodes().isNotEmpty()
        }

        // Verify the 3 guidance buttons including «المساعد الكتابي»
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("written_guide_button"))
        composeRule.onNodeWithTag("toggle_guidance_button").assertIsDisplayed()
        composeRule.onNodeWithTag("combined_guidance_button").assertIsDisplayed()
        composeRule.onNodeWithTag("written_guide_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()

        val rationaleNodes = composeRule.onAllNodes(hasTestTag("rationale_dismiss_button")).fetchSemanticsNodes()
        if (rationaleNodes.isNotEmpty()) {
            composeRule.onNodeWithTag("rationale_dismiss_button").performClick()
            composeRule.waitForIdle()
        }

        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("guidance_not_found_button"))
        composeRule.onNodeWithTag("guidance_not_found_button").performScrollTo().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("هل تظهر عبارة إضافة طبقة أمامك؟", substring = true))
                .fetchSemanticsNodes().isNotEmpty()
        }

        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("guidance_settings_link"))
        composeRule.onNodeWithTag("guidance_settings_link").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("switch_screen_extraction")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun retryAiPlanning_afterOfflineFailure_populatesStepsAndEnablesGuidance() {
        MutableTestPlannerGateway.delegate = object : TaskPlannerGateway {
            override val isConfigured: Boolean = true
            override suspend fun planTask(userRequest: String): TaskPlanResult =
                TaskPlanResult.Error("تعذر تحليل الطلب عبر الذكاء الاصطناعي: يبدو أن الهاتف غير متصل بالإنترنت.")

            override suspend fun requestExtraExplanation(taskRequest: String, step: TaskStep) =
                ExtraExplanationResult.Error("غير متصل")
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("request_input")
            .performScrollTo()
            .performTextInput("إضافة ملف KML")
        composeRule.onNodeWithTag("send_request_button")
            .performScrollTo()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("current_task_list")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("retry_ai_plan_button"))
        composeRule.onNodeWithTag("retry_ai_plan_button").assertIsDisplayed()

        // Restore connectivity and succeed on retry
        var retryCalled = false
        MutableTestPlannerGateway.delegate = object : TaskPlannerGateway {
            override val isConfigured: Boolean = true
            override suspend fun planTask(userRequest: String): TaskPlanResult {
                retryCalled = true
                return TaskPlanResult.Success(
                    drafts = listOf(
                        PlannedStepDraft("افتح الخريطة", "افتح خريطتك في المتصفح", "فتح"),
                        PlannedStepDraft("استيراد KML", "اضغط على استيراد وحدد الملف", "استيراد")
                    ),
                    replySummary = "لإضافة ملف KML افتح خريطتك ثم اختر استيراد."
                )
            }

            override suspend fun requestExtraExplanation(taskRequest: String, step: TaskStep) =
                ExtraExplanationResult.Success("شرح إضافي")
        }

        composeRule.onNodeWithTag("current_task_list")
            .performScrollToIndex(4)
        composeRule.onNodeWithTag("retry_ai_plan_button").assertIsDisplayed().performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) { retryCalled }
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("retry_ai_plan_button")).fetchSemanticsNodes().isEmpty()
        }
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToIndex(1)
        composeRule.onNodeWithTag("gemini_reply_bubble").assertIsDisplayed()
        composeRule.onNodeWithText("لإضافة ملف KML افتح خريطتك ثم اختر استيراد.").assertIsDisplayed()
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasText("افتح الخريطة"))
        composeRule.onNodeWithText("افتح الخريطة").assertIsDisplayed()
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasTestTag("written_guide_button"))
        composeRule.onNodeWithTag("written_guide_button").assertIsDisplayed()
    }

    @Test
    fun suggestionsButton_showsCapabilities_andTappingSuggestionLaunchesTask() {
        var plannedPrompt: String? = null
        MutableTestPlannerGateway.delegate = object : TaskPlannerGateway {
            override val isConfigured: Boolean = true
            override suspend fun planTask(userRequest: String): TaskPlanResult {
                plannedPrompt = userRequest
                return TaskPlanResult.Success(
                    listOf(
                        PlannedStepDraft("افتح البطارية", "انتقل إلى قسم البطارية في الإعدادات", "البطارية"),
                        PlannedStepDraft("فعّل توفير الطاقة", "فعّل مفتاح وضع توفير البطارية", "توفير الطاقة")
                    )
                )
            }

            override suspend fun requestExtraExplanation(taskRequest: String, step: TaskStep) =
                ExtraExplanationResult.Success("شرح إضافي")
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("suggestions_button")
            .performScrollTo()
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("suggestions_sheet")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("ماذا يستطيع المساعد الذكي فعله؟").assertIsDisplayed()
        composeRule.onNodeWithTag("suggestions_list")
            .performScrollToNode(hasTestTag("suggestion_item_0"))
        composeRule.onNodeWithTag("suggestion_item_0").assertIsDisplayed().performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            plannedPrompt != null &&
                composeRule.onAllNodes(hasTestTag("current_task_list")).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrueCompat(plannedPrompt!!.contains("البطارية"))
        composeRule.onNodeWithTag("current_task_list")
            .performScrollToNode(hasText("افتح البطارية"))
        composeRule.onNodeWithText("افتح البطارية").assertIsDisplayed()
    }

    @Test
    fun missingKeyPrompt_topBarAiSettings_testConnection_andLocalName_updatesStateLocally() {
        val app = ApplicationProvider.getApplicationContext<SmartAssistantApplication>()
        var shouldFailConnection = true
        MutableTestPlannerGateway.delegate = object : TaskPlannerGateway {
            override val isConfigured: Boolean
                get() = app.container.settingsRepository.currentSettings.geminiApiKey.isNotBlank()

            override suspend fun planTask(userRequest: String): TaskPlanResult =
                TaskPlanResult.NotConfigured("أدخل مفتاح Gemini في الإعدادات أولاً")

            override suspend fun requestExtraExplanation(taskRequest: String, step: TaskStep) =
                ExtraExplanationResult.NotConfigured("أدخل مفتاح Gemini في الإعدادات أولاً")

            override suspend fun testConnection(overrideApiKey: String?): ConnectionTestResult {
                return if (shouldFailConnection) {
                    ConnectionTestResult.Failure("المفتاح غير صحيح")
                } else {
                    ConnectionTestResult.Success("مرحباً بك!")
                }
            }
        }

        composeRule.waitForIdle()
        // Open AI Settings from top bar button
        composeRule.onNodeWithTag("topbar_settings_button")
            .assertIsDisplayed()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("gemini_api_key_input")).fetchSemanticsNodes().isNotEmpty()
        }

        // Initially disconnected
        composeRule.onNodeWithTag("gemini_connection_status_text").assertIsDisplayed()
        composeRule.onNodeWithText("غير متصل ❌").assertIsDisplayed()

        composeRule.onNodeWithTag("gemini_api_key_input")
            .performScrollTo()
            .performTextInput("AIzaLocalTestKey999")
        composeRule.onNodeWithTag("save_gemini_api_key_button")
            .performScrollTo()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.container.settingsRepository.currentSettings.geminiApiKey == "AIzaLocalTestKey999"
        }

        // Test failing connection shows "غير متصل ❌" + failure detail
        composeRule.onNodeWithTag("test_gemini_connection_button")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasTestTag("gemini_connection_detail_text")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("غير متصل ❌").assertIsDisplayed()
        composeRule.onNodeWithTag("gemini_connection_detail_text").assertIsDisplayed()
        assertTrueCompat(
            composeRule.onAllNodes(hasText("المفتاح غير صحيح")).fetchSemanticsNodes().isNotEmpty()
        )

        // Test successful connection shows "متصل ✅"
        shouldFailConnection = false
        composeRule.onNodeWithTag("test_gemini_connection_button")
            .performScrollTo()
            .performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("متصل ✅")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithTag("gemini_connection_status_text")
            .assertIsDisplayed()
            .assertTextEquals("متصل ✅")

        // Save optional local name and navigate back to Home
        composeRule.onNodeWithTag("local_user_name_input")
            .performScrollTo()
            .performTextInput("خالد")
        composeRule.onNodeWithTag("save_local_name_button")
            .performScrollTo()
            .performClick()

        composeRule.waitUntil(timeoutMillis = 5_000L) {
            app.container.settingsRepository.currentSettings.localUserName == "خالد"
        }

        composeRule.onNodeWithTag("ai_settings_back_button").performClick()
        composeRule.waitUntil(timeoutMillis = 5_000L) {
            composeRule.onAllNodes(hasText("مرحباً، خالد")).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("مرحباً، خالد").assertIsDisplayed()
    }

    private fun assertTrueCompat(condition: Boolean) {
        org.junit.Assert.assertTrue(condition)
    }
}
