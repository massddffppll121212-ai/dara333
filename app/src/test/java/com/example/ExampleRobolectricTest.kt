package com.example

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Rect
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AssistantDatabase
import com.example.data.repository.RoomTaskRepository
import com.example.domain.model.AssistantSettings
import com.example.domain.model.StepStatus
import com.example.domain.model.TargetBounds
import com.example.domain.model.TaskStatus
import com.example.domain.model.TaskStep
import com.example.domain.port.ExtraExplanationResult
import com.example.domain.port.PlannedStepDraft
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.ScreenInspectorPort
import com.example.domain.port.TaskPlanResult
import com.example.domain.port.UnconfiguredAiPlannerGateway
import com.example.service.AssistantAccessibilityService
import com.example.service.FloatingPointerCanvasView
import com.example.service.GuidanceOverlayService
import com.example.service.GuidanceSessionCoordinator
import com.example.service.PermissionHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAccessibilityNodeInfo
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    private lateinit var context: Context
    private lateinit var database: AssistantDatabase
    private lateinit var repository: RoomTaskRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AssistantDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomTaskRepository(database.taskDao())
    }

    @After
    fun tearDown() {
        database.close()
        context.deleteDatabase("persistence_check.db")
    }

    @Test
    fun appNameMatchesArabicTitle() {
        val appName = context.getString(R.string.app_name)
        assertEquals("المساعد الذكي", appName)
    }

    @Test
    fun unconfiguredAiGatewayDoesNotReturnFakeResponses() = runTest {
        val gateway = UnconfiguredAiPlannerGateway()
        assertFalse(gateway.isConfigured)

        val planResult = gateway.planTask("افتح إعدادات البطارية")
        assertTrue(planResult is TaskPlanResult.NotConfigured)

        val step = TaskStep(
            taskId = 1L,
            orderIndex = 0,
            title = "خطوة اختبار",
            instruction = "اضغط على الإعدادات"
        )
        val explainResult = gateway.requestExtraExplanation("افتح إعدادات البطارية", step)
        assertTrue(explainResult is ExtraExplanationResult.NotConfigured)
    }

    @Test
    fun roomDatabasePersistsTasksAcrossCloseAndReopen() = runTest {
        val db1 = Room.databaseBuilder(context, AssistantDatabase::class.java, "persistence_check.db")
            .allowMainThreadQueries()
            .build()
        val repo1 = RoomTaskRepository(db1.taskDao())
        val taskId = repo1.createTask(
            userRequest = "نسخ احتياطي محلي",
            status = TaskStatus.PAUSED,
            aiStatusNote = null,
            stepDrafts = listOf(PlannedStepDraft("الخطوة الأولى", "افتح القائمة", "زر القائمة"))
        )
        db1.close()

        val db2 = Room.databaseBuilder(context, AssistantDatabase::class.java, "persistence_check.db")
            .allowMainThreadQueries()
            .build()
        val repo2 = RoomTaskRepository(db2.taskDao())
        val restored = repo2.getTaskById(taskId)
        assertNotNull(restored)
        assertEquals("نسخ احتياطي محلي", restored?.userRequest)
        assertEquals(TaskStatus.PAUSED, restored?.status)
        assertEquals(1, restored?.steps?.size)
        assertEquals("الخطوة الأولى", restored?.steps?.first()?.title)
        db2.close()
    }

    @Test
    fun roomRepositoryCreatesUpdatesAndCompletesTasksAndSteps() = runTest {
        val taskId = repository.createTask(
            userRequest = "تفعيل الوضع الليلي",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("فتح الإعدادات", "افتح تطبيق الإعدادات في هاتفك", "أيقونة الإعدادات"),
                PlannedStepDraft("اختيار الشاشة", "اضغط على قسم الشاشة والسطوع", "زر الشاشة")
            )
        )

        val created = repository.getTaskById(taskId)
        assertNotNull(created)
        assertEquals(2, created!!.steps.size)
        assertEquals(StepStatus.ACTIVE, created.steps[0].status)
        assertEquals(StepStatus.PENDING, created.steps[1].status)

        repository.updateStepStatus(taskId, created.steps[0].id, StepStatus.COMPLETED)
        repository.updateStepStatus(taskId, created.steps[1].id, StepStatus.COMPLETED)

        val completed = repository.getTaskById(taskId)
        assertEquals(TaskStatus.COMPLETED, completed?.status)

        repository.deleteTask(taskId)
        val allTasks = repository.observeAllTasks().first()
        assertTrue(allTasks.isEmpty())
    }

    @Test
    fun guidanceCoordinatorLinksAccessibilityTargetsAndRefreshesNewSteps() = runTest {
        val taskId = repository.createTask(
            userRequest = "تفعيل الواي فاي",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("فتح الشبكة", "اضغط على زر الشبكة", "الشبكة")
            )
        )
        val initialTask = repository.getTaskById(taskId)!!

        val inspector = object : ScreenInspectorPort {
            override val isServiceConnected: StateFlow<Boolean> = MutableStateFlow(true)
            override suspend fun captureVisibleInteractiveElements(): List<ScreenElementSnapshot> {
                return listOf(
                    ScreenElementSnapshot(
                        packageName = "com.android.settings",
                        viewIdResourceName = "com.android.settings:id/network_btn",
                        contentDescription = null,
                        text = "الشبكة والإنترنت",
                        bounds = TargetBounds(50, 300, 450, 420),
                        isClickable = true
                    )
                )
            }
        }

        val coordinator = GuidanceSessionCoordinator(
            context = context,
            taskRepository = repository,
            taskPlannerGateway = UnconfiguredAiPlannerGateway(),
            screenInspectorPort = inspector
        )

        coordinator.startGuidance(initialTask, AssistantSettings())
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        val firstBounds = coordinator.guidanceState.value.currentStep?.targetBounds
        assertEquals(TargetBounds(50, 300, 450, 420), firstBounds)

        // Add a second step after guidance already started; nextStep() must see it via DB refresh
        repository.addManualStep(taskId, "تفعيل المفتاح", "اضغط لتشغيل الواي فاي", null)
        val refreshed = repository.getTaskById(taskId)!!
        coordinator.startGuidance(refreshed, AssistantSettings())
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(coordinator.guidanceState.value.canGoNext)

        coordinator.nextStep()
        val deadline = System.currentTimeMillis() + 3000L
        while (coordinator.guidanceState.value.currentStepIndex != 1 && System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20L)
        }
        assertEquals(1, coordinator.guidanceState.value.currentStepIndex)
        assertEquals("تفعيل المفتاح", coordinator.guidanceState.value.currentStep?.title)

        coordinator.previousStep()
        val deadlinePrev = System.currentTimeMillis() + 3000L
        while (coordinator.guidanceState.value.currentStepIndex != 0 && System.currentTimeMillis() < deadlinePrev) {
            Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20L)
        }
        assertEquals(0, coordinator.guidanceState.value.currentStepIndex)

        coordinator.requestAdditionalExplanation()
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertNotNull(coordinator.guidanceState.value.extraExplanationFeedback)

        coordinator.stopGuidance()
        assertFalse(coordinator.guidanceState.value.isActive)
    }

    @Test
    fun floatingPointerCanvasFlipsArrowWhenTargetNearTopStatusBar() {
        val canvasView = FloatingPointerCanvasView(context)
        canvasView.layout(0, 0, 1080, 2200)

        // Target very close to top status bar / notch: arrow must flip below ring
        canvasView.updateGuidanceVisuals(
            bounds = TargetBounds(100, 10, 300, 70),
            showHighlightRing = true,
            animateFloatingArrow = false,
            highlightColorInt = 0xFFD97706.toInt()
        )
        canvasView.draw(Canvas())
        assertTrue(canvasView.lastArrowFlippedBelow)

        // Target in middle of screen: arrow points downward from above ring
        canvasView.updateGuidanceVisuals(
            bounds = TargetBounds(200, 800, 500, 920),
            showHighlightRing = true,
            animateFloatingArrow = false,
            highlightColorInt = 0xFFD97706.toInt()
        )
        canvasView.draw(Canvas())
        assertFalse(canvasView.lastArrowFlippedBelow)
        assertEquals(350f, canvasView.lastComputedCenterX, 1f)
        assertEquals(860f, canvasView.lastComputedCenterY, 1f)
    }

    @Test
    fun accessibilityNodeTreeExtractsButtonsAndIconsWhileBlockingPasswordsAndTypedInput() {
        val root = AccessibilityNodeInfo()
        root.packageName = "com.example.target"
        root.isVisibleToUser = true

        // 1. Clickable container with label on child TextView
        val clickableContainer = AccessibilityNodeInfo()
        clickableContainer.packageName = "com.example.target"
        clickableContainer.isVisibleToUser = true
        clickableContainer.isClickable = true
        clickableContainer.setBoundsInScreen(Rect(40, 200, 400, 300))

        val childLabel = AccessibilityNodeInfo()
        childLabel.packageName = "com.example.target"
        childLabel.isVisibleToUser = true
        childLabel.isClickable = false
        childLabel.text = "حفظ الإعدادات"

        val shadowContainer = Shadows.shadowOf(clickableContainer)
        shadowContainer.addChild(childLabel)

        // 2. Non-text icon button using contentDescription only
        val iconButton = AccessibilityNodeInfo()
        iconButton.packageName = "com.example.target"
        iconButton.isVisibleToUser = true
        iconButton.isClickable = true
        iconButton.text = null
        iconButton.contentDescription = "الرجوع للخلف"
        iconButton.viewIdResourceName = "com.example.target:id/btn_back"
        iconButton.setBoundsInScreen(Rect(20, 60, 120, 140))

        // 3. Password field (must be completely skipped)
        val passwordField = AccessibilityNodeInfo()
        passwordField.packageName = "com.example.target"
        passwordField.isVisibleToUser = true
        passwordField.isClickable = true
        passwordField.isPassword = true
        passwordField.text = "SecretPass123!"
        passwordField.setBoundsInScreen(Rect(40, 400, 500, 500))

        // 4. Editable non-password field (must NOT leak typed text, only hint)
        val emailField = AccessibilityNodeInfo()
        emailField.packageName = "com.example.target"
        emailField.isVisibleToUser = true
        emailField.isClickable = true
        emailField.isEditable = true
        emailField.text = "private.user@mail.com"
        emailField.hintText = "أدخل البريد الإلكتروني"
        emailField.setBoundsInScreen(Rect(40, 550, 500, 650))

        val shadowRoot = Shadows.shadowOf(root)
        shadowRoot.addChild(clickableContainer)
        shadowRoot.addChild(iconButton)
        shadowRoot.addChild(passwordField)
        shadowRoot.addChild(emailField)

        val snapshots = AssistantAccessibilityService.inspectNodeTree(root)

        assertEquals(3, snapshots.size)
        assertEquals("حفظ الإعدادات", snapshots[0].text)
        assertNull(snapshots[1].text)
        assertEquals("الرجوع للخلف", snapshots[1].contentDescription)
        assertEquals("com.example.target:id/btn_back", snapshots[1].viewIdResourceName)

        // Editable field uses hintText, never private typed user text
        assertEquals("أدخل البريد الإلكتروني", snapshots[2].text)
        assertTrue(snapshots.none { it.text?.contains("SecretPass123!") == true })
        assertTrue(snapshots.none { it.text?.contains("private.user@mail.com") == true })
    }

    @Test
    fun guidanceOverlayServiceAttachesViewsWhenOverlayPermittedAndStopsCleanly() {
        val app = context as SmartAssistantApplication
        val coordinator = app.container.guidanceCoordinator

        ShadowSettings.setCanDrawOverlays(true)
        assertTrue(PermissionHelper.canDrawOverlays(context))

        val task = com.example.domain.model.AssistantTask(
            id = 77L,
            userRequest = "اختبار المؤشر",
            status = TaskStatus.READY,
            steps = listOf(
                TaskStep(
                    id = 1L,
                    taskId = 77L,
                    orderIndex = 0,
                    title = "اضغط هنا",
                    instruction = "اضغط على الزر المشار إليه"
                )
            ),
            createdAtMillis = 1000L,
            updatedAtMillis = 1000L
        )
        coordinator.startGuidance(task, AssistantSettings())

        val controller = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)

        val service = controller.get()
        assertNotNull(service.pointerView)
        assertNotNull(service.cardContainer)
        assertTrue(coordinator.guidanceState.value.isOverlayServiceRunning)

        // Trigger stop via notification / service stop action
        service.onStartCommand(
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_STOP_GUIDANCE
            },
            0,
            1
        )
        controller.destroy()

        assertFalse(coordinator.guidanceState.value.isActive)
        assertFalse(coordinator.guidanceState.value.isOverlayServiceRunning)
    }

    @Test
    fun permissionHelperDetectsAccessibilitySettingString() {
        val component = ComponentName(context, AssistantAccessibilityService::class.java)
        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            component.flattenToString()
        )
        assertTrue(PermissionHelper.isAccessibilityServiceEnabled(context))

        Settings.Secure.putString(
            context.contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ""
        )
        assertFalse(PermissionHelper.isAccessibilityServiceEnabled(context))
    }

    @Test
    fun firebaseAiPlannerGateway_handlesFailover_offlineErrors_invalidJson_andAntiHallucination() = runTest {
        val visibleElements = listOf(
            ScreenElementSnapshot(
                packageName = "com.android.chrome",
                viewIdResourceName = "com.android.chrome:id/import_btn",
                contentDescription = "استيراد",
                text = "استيراد",
                bounds = TargetBounds(100, 300, 400, 420),
                isClickable = true
            )
        )
        val step = TaskStep(
            id = 1L,
            taskId = 1L,
            orderIndex = 0,
            title = "استيراد الملف",
            instruction = "اضغط على زر استيراد",
            targetHint = "استيراد"
        )

        // 1. Primary timeout triggers automatic fallback model and succeeds
        val calls = mutableListOf<Pair<com.example.ai.AiModelChannel, Boolean>>()
        val failoverGateway = com.example.ai.FirebaseAiPlannerGateway(
            com.example.ai.AiStreamExecutor { channel, useFallback, _ ->
                calls.add(channel to useFallback)
                if (!useFallback) {
                    kotlinx.coroutines.delay(30_000L)
                }
                """{"steps":[{"title":"فتح المتصفح","instruction":"افتح Chrome","targetHint":"Chrome"},{"title":"استيراد الملف","instruction":"اضغط استيراد","targetHint":null}]}"""
            }
        )
        val planResult = failoverGateway.planTask("استيراد ملف KML")
        assertTrue(planResult is TaskPlanResult.Success)
        val steps = (planResult as TaskPlanResult.Success).drafts
        assertEquals(2, steps.size)
        assertEquals("فتح المتصفح", steps[0].title)
        assertNull(steps[1].targetHint)
        assertEquals(
            listOf(
                com.example.ai.AiModelChannel.PLAN to false,
                com.example.ai.AiModelChannel.PLAN to true
            ),
            calls
        )

        // 2. Offline UnknownHostException returns clear Arabic offline message without fallback retry
        val offlineCalls = mutableListOf<Boolean>()
        val offlineGateway = com.example.ai.FirebaseAiPlannerGateway(
            com.example.ai.AiStreamExecutor { _, useFallback, _ ->
                offlineCalls.add(useFallback)
                throw java.net.UnknownHostException("Unable to resolve host")
            }
        )
        val offlineResult = offlineGateway.planTask("استيراد ملف KML")
        assertTrue(offlineResult is TaskPlanResult.Error)
        assertTrue((offlineResult as TaskPlanResult.Error).message.contains("غير متصل بالإنترنت"))
        assertEquals(listOf(false), offlineCalls)

        // 3. Malformed JSON returns clean error without crashing
        val malformedGateway = com.example.ai.FirebaseAiPlannerGateway(
            com.example.ai.AiStreamExecutor { _, _, _ -> "{not valid json" }
        )
        val malformedResult = malformedGateway.planTask("استيراد ملف KML")
        assertTrue(malformedResult is TaskPlanResult.Error)

        // 4. Evaluation strips hallucinated labels and downgrades MATCHED -> UNCERTAIN
        val evalHallucinatedGateway = com.example.ai.FirebaseAiPlannerGateway(
            com.example.ai.AiStreamExecutor { channel, _, _ ->
                when (channel) {
                    com.example.ai.AiModelChannel.EVALUATION ->
                        """{"confidence":"MATCHED","matchedElementLabel":"زر سحري غير موجود","updatedInstruction":"تحقق من القائمة","note":"غير مؤكد"}"""
                    com.example.ai.AiModelChannel.NOT_FOUND ->
                        """{"alternativeGuidance":"اختر زر استيراد الظاهر.","clarificationQuestion":"هل يظهر أمامك؟","matchedAlternativeLabel":"استيراد"}"""
                    else -> """{"explanation":"شرح مبسط"}"""
                }
            }
        )
        val evalRes = evalHallucinatedGateway.evaluateStepOnScreen("مهمة", step, visibleElements, "com.android.chrome")
        assertTrue(evalRes is com.example.domain.port.StepEvaluationResult.Success)
        val evalSuccess = evalRes as com.example.domain.port.StepEvaluationResult.Success
        assertNull(evalSuccess.matchedElementLabel)
        assertEquals(com.example.domain.port.StepEvaluationConfidence.UNCERTAIN, evalSuccess.confidence)

        val notFoundRes = evalHallucinatedGateway.reportOptionNotFound("مهمة", step, visibleElements, "com.android.chrome")
        assertTrue(notFoundRes is com.example.domain.port.OptionNotFoundResult.Success)
        assertEquals("استيراد", (notFoundRes as com.example.domain.port.OptionNotFoundResult.Success).matchedAlternativeLabel)
    }
}
