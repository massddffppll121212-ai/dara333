package com.example

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Rect
import android.hardware.input.InputManager
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AssistantDatabase
import com.example.data.repository.RoomTaskRepository
import com.example.domain.model.AssistantSettings
import com.example.domain.model.AssistantTask
import com.example.domain.model.TargetBounds
import com.example.domain.model.TaskStatus
import com.example.domain.model.TaskStep
import com.example.domain.port.ExtraExplanationResult
import com.example.domain.port.OptionNotFoundResult
import com.example.domain.port.PlannedStepDraft
import com.example.domain.port.ScreenChangeSignal
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.ScreenInspectorPort
import com.example.domain.port.StepEvaluationConfidence
import com.example.domain.port.StepEvaluationResult
import com.example.domain.port.TaskPlanResult
import com.example.domain.port.TaskPlannerGateway
import com.example.domain.port.UnconfiguredAiPlannerGateway
import com.example.service.AssistantAccessibilityService
import com.example.service.FloatingPointerCanvasView
import com.example.service.GuidanceOverlayService
import com.example.service.GuidanceSessionCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OverlayAndAccessibilityServiceTest {

    private lateinit var context: Context
    private lateinit var app: SmartAssistantApplication
    private lateinit var database: AssistantDatabase
    private lateinit var repository: RoomTaskRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        app = context as SmartAssistantApplication
        app.container.setPlannerGatewayForTesting(UnconfiguredAiPlannerGateway())
        database = Room.inMemoryDatabaseBuilder(context, AssistantDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = RoomTaskRepository(database.taskDao())
    }

    @After
    fun tearDown() {
        app.container.guidanceCoordinator.stopGuidance()
        ShadowSettings.setCanDrawOverlays(false)
        database.close()
    }

    private fun pumpLooper(ms: Long = 100L) {
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS)
        val deadline = System.currentTimeMillis() + 60L
        while (System.currentTimeMillis() < deadline) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10L)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun guidanceOverlayService_createsWindows_rendersCard_drags_navigates_andRemovesWindowsOnStop() = runTest {
        ShadowSettings.setCanDrawOverlays(true)

        val taskId = app.container.taskRepository.createTask(
            userRequest = "ضبط توفير البطارية",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("افتح الإعدادات", "اضغط على أيقونة الإعدادات", "الإعدادات"),
                PlannedStepDraft("اختر البطارية", "اضغط على قسم البطارية", "البطارية")
            )
        )
        val task = app.container.taskRepository.getTaskById(taskId)!!
        val coordinator = app.container.guidanceCoordinator
        coordinator.startGuidance(task, AssistantSettings(showHighlightRing = true, animateArrow = true))
        pumpLooper()

        val controller = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)

        val service = controller.get()
        pumpLooper()

        // 1. Verify WindowManager attached both pointer and card windows
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val shadowWm = Shadows.shadowOf(wm) as ShadowWindowManagerImpl
        assertEquals(2, shadowWm.views.size)
        val initialPointer = service.pointerView
        val initialCard = service.cardContainer
        assertNotNull(initialPointer)
        assertNotNull(initialCard)
        assertTrue(coordinator.guidanceState.value.isOverlayServiceRunning)
        assertEquals(1, service.startForegroundCallCount)

        // Verify pointer window flags & Android 12+ touch passthrough opacity compliance
        val pointerLayoutParams = initialPointer!!.layoutParams as WindowManager.LayoutParams
        assertTrue((pointerLayoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) != 0)
        assertTrue((pointerLayoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)
        assertTrue((pointerLayoutParams.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN) != 0)
        assertTrue((pointerLayoutParams.flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS) != 0)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val inputManager = context.getSystemService(InputManager::class.java)
            val maxSystemOpacity = inputManager?.maximumObscuringOpacityForTouch ?: 0.8f
            val expectedMax = if (maxSystemOpacity > 0f) minOf(1.0f, maxSystemOpacity) else 0.8f
            assertTrue(pointerLayoutParams.alpha <= expectedMax + 0.001f)
            assertTrue(pointerLayoutParams.alpha >= 0.1f)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            assertEquals(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, pointerLayoutParams.type)
        }

        // Verify card window is touchable (no FLAG_NOT_TOUCHABLE) and stays bounded outside system bar areas
        val cardParams = service.cardLayoutParams!!
        assertEquals(0, cardParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        assertEquals(0, cardParams.flags and WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
        assertTrue((cardParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) != 0)

        // 2. Verify pointer canvas activates guidance visuals and draws ring & arrow without error.
        // Note: Robolectric's ShadowLooper.idle() ends frame-driven ValueAnimators across startCommand(),
        // so continuous animator lifecycle is verified directly on FloatingPointerCanvasView while
        // the attached service window verifies isGuidanceActive and actual Canvas coordinate output.
        assertTrue(initialPointer.isGuidanceActive)
        initialPointer.layout(0, 0, 1080, 2200)
        initialPointer.draw(Canvas())
        assertTrue(initialPointer.lastComputedCenterX > 0f)
        assertTrue(initialPointer.lastComputedCenterY > 0f)

        val directCanvas = FloatingPointerCanvasView(context)
        directCanvas.updateGuidanceVisuals(
            bounds = TargetBounds(100, 300, 300, 420),
            showHighlightRing = true,
            animateFloatingArrow = true,
            highlightColorInt = 0xFFD97706.toInt()
        )
        assertTrue(directCanvas.isGuidanceActive)
        assertTrue(directCanvas.areAnimatorsRunning)
        directCanvas.updateGuidanceVisuals(
            bounds = TargetBounds(100, 300, 300, 420),
            showHighlightRing = false,
            animateFloatingArrow = false,
            highlightColorInt = 0xFFD97706.toInt()
        )
        assertFalse(directCanvas.areAnimatorsRunning)
        directCanvas.releaseAnimators()
        assertFalse(directCanvas.isGuidanceActive)

        // 3. Verify Arabic guidance card renders step 1 text & buttons
        assertEquals("افتح الإعدادات", service.stepTitleText?.text?.toString())
        assertEquals("اضغط على أيقونة الإعدادات", service.stepInstructionText?.text?.toString())
        assertFalse(service.prevButton!!.isEnabled)
        assertTrue(service.nextButton!!.isEnabled)
        assertEquals(View.GONE, service.extraFeedbackText?.visibility)
        assertEquals(View.GONE, service.minimizeButton?.visibility)

        // 4. Test dragging the floating guidance card via headerDragHandle
        val initialX = service.cardLayoutParams!!.x
        val initialY = service.cardLayoutParams!!.y
        val handle = service.headerDragHandle!!
        val downTime = SystemClock.uptimeMillis()
        handle.dispatchTouchEvent(
            MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 200f, 1500f, 0)
        )
        handle.dispatchTouchEvent(
            MotionEvent.obtain(downTime, downTime + 20, MotionEvent.ACTION_MOVE, 240f, 1320f, 0)
        )
        handle.dispatchTouchEvent(
            MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, 240f, 1320f, 0)
        )
        assertTrue(service.cardLayoutParams!!.y > initialY)
        assertTrue(service.cardLayoutParams!!.x >= initialX)

        // Verify configuration change re-clamps card safely within screen dimensions
        val landscapeConfig = Configuration(context.resources.configuration).apply {
            orientation = Configuration.ORIENTATION_LANDSCAPE
        }
        service.onConfigurationChanged(landscapeConfig)
        assertTrue(service.cardLayoutParams!!.y >= 0)
        assertTrue(service.cardLayoutParams!!.width > 0)

        // 5. Click Next button on the floating card
        service.nextButton!!.performClick()
        pumpLooper(150L)
        assertEquals(1, coordinator.guidanceState.value.currentStepIndex)
        assertEquals("اختر البطارية", service.stepTitleText?.text?.toString())
        assertTrue(service.prevButton!!.isEnabled)
        assertFalse(service.nextButton!!.isEnabled)

        // 6. Click Previous button on the floating card
        service.prevButton!!.performClick()
        pumpLooper(150L)
        assertEquals(0, coordinator.guidanceState.value.currentStepIndex)
        assertEquals("افتح الإعدادات", service.stepTitleText?.text?.toString())

        // 7. Click Request Extra Explanation button on the floating card
        service.moreInfoButton!!.performClick()
        pumpLooper(100L)
        assertEquals(View.VISIBLE, service.extraFeedbackText?.visibility)
        assertTrue(
            service.extraFeedbackText?.text?.toString()?.contains("غير متصل") == true
        )

        // 8. Verify notification contains Stop action targeting GuidanceOverlayService
        val notification = service.lastNotification
        assertNotNull(notification)
        val stopAction = notification!!.actions.firstOrNull {
            it.title.toString() == context.getString(R.string.guidance_stop)
        }
        assertNotNull(stopAction)
        val shadowPendingIntent = Shadows.shadowOf(stopAction!!.actionIntent)
        assertEquals(GuidanceOverlayService::class.java.name, shadowPendingIntent.savedIntent.component?.className)
        assertEquals(GuidanceOverlayService.ACTION_STOP_GUIDANCE, shadowPendingIntent.savedIntent.action)

        // 9. Click Stop Guidance button on floating card and verify all windows & animators are removed
        service.stopButton!!.performClick()
        pumpLooper(100L)
        assertFalse(coordinator.guidanceState.value.isActive)
        assertFalse(initialPointer.isGuidanceActive)
        assertFalse(initialPointer.areAnimatorsRunning)
        assertNull(service.pointerView)
        assertNull(service.cardContainer)
        assertEquals(0, shadowWm.views.size)

        // Calling releaseAnimators a second time must be idempotent and drawing after release must not draw/mutate
        val stoppedCenterX = initialPointer.lastComputedCenterX
        initialPointer.releaseAnimators()
        initialPointer.draw(Canvas())
        assertFalse(initialPointer.isGuidanceActive)
        assertFalse(initialPointer.areAnimatorsRunning)
        assertEquals(stoppedCenterX, initialPointer.lastComputedCenterX, 0.01f)

        controller.destroy()
        assertFalse(coordinator.guidanceState.value.isOverlayServiceRunning)
    }

    @Test
    fun guidanceOverlayService_stopsCleanlyFromNotificationAction_withoutCallingStartForeground() {
        ShadowSettings.setCanDrawOverlays(true)
        val task = AssistantTask(
            id = 55L,
            userRequest = "اختبار الإشعار",
            status = TaskStatus.READY,
            steps = listOf(TaskStep(id = 1L, taskId = 55L, orderIndex = 0, title = "خطوة", instruction = "شرح")),
            createdAtMillis = 100L,
            updatedAtMillis = 100L
        )
        val coordinator = app.container.guidanceCoordinator
        coordinator.startGuidance(task, AssistantSettings())

        val controller = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)
        val service = controller.get()
        pumpLooper()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val shadowWm = Shadows.shadowOf(wm) as ShadowWindowManagerImpl
        assertEquals(2, shadowWm.views.size)
        val pointerBeforeStop = service.pointerView!!
        val startFgCountBeforeStop = service.startForegroundCallCount

        // Simulate tapping Stop action from foreground notification (twice to ensure idempotency)
        val stopIntent = Intent(context, GuidanceOverlayService::class.java).apply {
            action = GuidanceOverlayService.ACTION_STOP_GUIDANCE
        }
        service.onStartCommand(stopIntent, 0, 2)
        service.onStartCommand(stopIntent, 0, 3)
        pumpLooper()

        assertEquals(startFgCountBeforeStop, service.startForegroundCallCount)
        assertFalse(coordinator.guidanceState.value.isActive)
        assertFalse(coordinator.guidanceState.value.isOverlayServiceRunning)
        assertFalse(pointerBeforeStop.areAnimatorsRunning)
        assertNull(service.pointerView)
        assertNull(service.cardContainer)
        assertEquals(0, shadowWm.views.size)
        controller.destroy()
    }

    @Test
    fun guidanceOverlayService_doesNotAttachWindowsWhenPermissionDeniedOrInactive() {
        ShadowSettings.setCanDrawOverlays(false)
        val coordinator = app.container.guidanceCoordinator
        coordinator.stopGuidance()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val shadowWm = Shadows.shadowOf(wm) as ShadowWindowManagerImpl

        val controller = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)
        val service = controller.get()

        assertNull(service.pointerView)
        assertNull(service.cardContainer)
        assertEquals(0, shadowWm.views.size)
        assertFalse(coordinator.guidanceState.value.isOverlayServiceRunning)
        controller.destroy()

        // Even if overlay permission is granted, inactive session must NOT attach floating windows
        ShadowSettings.setCanDrawOverlays(true)
        val controller2 = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)
        val service2 = controller2.get()

        assertNull(service2.pointerView)
        assertNull(service2.cardContainer)
        assertEquals(0, shadowWm.views.size)
        assertFalse(coordinator.guidanceState.value.isOverlayServiceRunning)
        controller2.destroy()
    }

    @Test
    fun guidanceOverlayService_handlesWindowAddAndRemoveFailuresGracefully() {
        ShadowSettings.setCanDrawOverlays(true)
        val task = AssistantTask(
            id = 88L,
            userRequest = "اختبار فشل النوافذ",
            status = TaskStatus.READY,
            steps = listOf(TaskStep(id = 1L, taskId = 88L, orderIndex = 0, title = "خطوة", instruction = "شرح")),
            createdAtMillis = 100L,
            updatedAtMillis = 100L
        )
        val coordinator = app.container.guidanceCoordinator
        coordinator.startGuidance(task, AssistantSettings())

        // Case A: simulate WindowManager.removeViewImmediate throwing IllegalArgumentException because pointer was externally detached
        val controller = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)
        val service = controller.get()
        pumpLooper()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val shadowWm = Shadows.shadowOf(wm) as ShadowWindowManagerImpl
        assertEquals(2, shadowWm.views.size)

        val pointerViewRef = service.pointerView
        val detachFailingWm = Proxy.newProxyInstance(
            WindowManager::class.java.classLoader,
            arrayOf(WindowManager::class.java)
        ) { _, method, args ->
            if ((method.name == "removeViewImmediate" || method.name == "removeView") &&
                args?.firstOrNull() === pointerViewRef
            ) {
                wm.removeView(pointerViewRef)
                throw IllegalArgumentException("Simulated View not attached to window manager")
            }
            if (args == null) method.invoke(wm) else method.invoke(wm, *args)
        } as WindowManager

        val serviceWmField = GuidanceOverlayService::class.java.getDeclaredField("windowManager")
        serviceWmField.isAccessible = true
        serviceWmField.set(service, detachFailingWm)

        // Stopping must catch IllegalArgumentException, record lastWindowError, and still remove the card window
        service.onStartCommand(
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_STOP_GUIDANCE
            },
            0,
            2
        )
        pumpLooper()
        assertNotNull(service.lastWindowError)
        assertTrue(service.lastWindowError!!.contains("removeView(pointer)"))
        assertNull(service.pointerView)
        assertNull(service.cardContainer)
        assertEquals(0, shadowWm.views.size)
        controller.destroy()

        // Case B: simulate WindowManager.addView throwing BadTokenException
        coordinator.startGuidance(task, AssistantSettings())
        val controllerFailAdd = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create()
        val failService = controllerFailAdd.get()

        val failingWm = Proxy.newProxyInstance(
            WindowManager::class.java.classLoader,
            arrayOf(WindowManager::class.java)
        ) { _, method, args ->
            if (method.name == "addView") {
                throw WindowManager.BadTokenException("Simulated overlay window attach failure")
            }
            if (args == null) method.invoke(wm) else method.invoke(wm, *args)
        } as WindowManager

        val wmField = GuidanceOverlayService::class.java.getDeclaredField("windowManager")
        wmField.isAccessible = true
        wmField.set(failService, failingWm)

        controllerFailAdd.startCommand(0, 0)
        pumpLooper()

        assertNotNull(failService.lastWindowError)
        assertTrue(failService.lastWindowError!!.contains("addView(pointer)"))
        assertNull(failService.pointerView)
        assertNull(failService.cardContainer)
        assertFalse(coordinator.guidanceState.value.isOverlayServiceRunning)
        controllerFailAdd.destroy()
    }

    @Test
    fun accessibilityService_lifecycle_events_andSensitiveTreeExtraction() = runTest {
        val port = AssistantAccessibilityService.inspectorPort
        assertFalse(port.isServiceConnected.value)

        val controller = Robolectric.buildService(AssistantAccessibilityService::class.java).create()
        val service = controller.get()

        // Simulate Android binding & connecting the AccessibilityService
        val onConnectedMethod = AccessibilityService::class.java.getDeclaredMethod("onServiceConnected")
        onConnectedMethod.isAccessible = true
        onConnectedMethod.invoke(service)
        assertTrue(port.isServiceConnected.value)

        // Simulate receiving screen change events (including password event text); must not crash or store anything
        val windowEvent = AccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
            packageName = "com.android.settings"
            text.add("الإعدادات")
        }
        val passwordEvent = AccessibilityEvent(AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED).apply {
            packageName = "com.example.bank"
            isPassword = true
            text.add("TopSecretPassword999")
        }
        service.onAccessibilityEvent(windowEvent)
        service.onAccessibilityEvent(passwordEvent)
        service.onInterrupt()

        // Verify passive background events never store tasks or sensitive content
        val storedTasks = app.container.taskRepository.observeAllTasks().first()
        assertTrue(storedTasks.none { it.userRequest.contains("TopSecretPassword999") })

        // Test interactive element extraction (clickable + ACTION_CLICK + non-text icon + password + API 34 sensitive + editable block)
        val root = AccessibilityNodeInfo()
        root.packageName = "com.android.settings"
        root.isVisibleToUser = true

        val composeActionButton = AccessibilityNodeInfo()
        composeActionButton.packageName = "com.android.settings"
        composeActionButton.isVisibleToUser = true
        composeActionButton.isClickable = false
        composeActionButton.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_CLICK)
        composeActionButton.text = "البطارية"
        composeActionButton.setBoundsInScreen(Rect(80, 400, 900, 520))

        val iconOnlyButton = AccessibilityNodeInfo()
        iconOnlyButton.packageName = "com.android.settings"
        iconOnlyButton.isVisibleToUser = true
        iconOnlyButton.isClickable = true
        iconOnlyButton.contentDescription = "بحث في الإعدادات"
        iconOnlyButton.viewIdResourceName = "com.android.settings:id/search_bar"
        iconOnlyButton.setBoundsInScreen(Rect(850, 80, 1000, 180))

        val passwordNode = AccessibilityNodeInfo()
        passwordNode.packageName = "com.android.settings"
        passwordNode.isVisibleToUser = true
        passwordNode.isClickable = true
        passwordNode.isPassword = true
        passwordNode.text = "HiddenPin4321"
        passwordNode.setBoundsInScreen(Rect(80, 600, 900, 700))

        val api34SensitiveNode = AccessibilityNodeInfo()
        api34SensitiveNode.packageName = "com.example.bank"
        api34SensitiveNode.isVisibleToUser = true
        api34SensitiveNode.isClickable = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            api34SensitiveNode.isAccessibilityDataSensitive = true
        }
        api34SensitiveNode.text = "SensitiveAccountBalance"
        api34SensitiveNode.setBoundsInScreen(Rect(80, 720, 900, 820))

        val editableNode = AccessibilityNodeInfo()
        editableNode.packageName = "com.android.settings"
        editableNode.isVisibleToUser = true
        editableNode.isClickable = true
        editableNode.isEditable = true
        editableNode.text = "UserTypedPrivateSecret"
        editableNode.hintText = "ابحث هنا"
        editableNode.setBoundsInScreen(Rect(80, 840, 900, 940))

        val shadowRoot = Shadows.shadowOf(root)
        shadowRoot.addChild(composeActionButton)
        shadowRoot.addChild(iconOnlyButton)
        shadowRoot.addChild(passwordNode)
        shadowRoot.addChild(api34SensitiveNode)
        shadowRoot.addChild(editableNode)

        val extracted = AssistantAccessibilityService.inspectNodeTree(root)
        assertEquals(3, extracted.size)
        assertEquals("البطارية", extracted[0].text)
        assertTrue(extracted[0].isClickable)
        assertEquals(TargetBounds(80, 400, 900, 520), extracted[0].bounds)
        assertEquals("بحث في الإعدادات", extracted[1].contentDescription)
        assertEquals(TargetBounds(850, 80, 1000, 180), extracted[1].bounds)
        assertEquals("ابحث هنا", extracted[2].text)
        assertTrue(extracted.none { it.text?.contains("HiddenPin4321") == true })
        assertTrue(extracted.none { it.text?.contains("SensitiveAccountBalance") == true })
        assertTrue(extracted.none { it.text?.contains("UserTypedPrivateSecret") == true })

        // Disconnect via onUnbind and verify clean state
        service.onUnbind(Intent())
        assertFalse(port.isServiceConnected.value)

        // Reconnect and verify onDestroy also cleans up state
        onConnectedMethod.invoke(service)
        assertTrue(port.isServiceConnected.value)
        controller.destroy()
        assertFalse(port.isServiceConnected.value)
    }

    @Test
    fun coordinator_rapidNextAndPreviousTaps_stayConsistentWithoutSkippingOrCorruptingState() = runTest {
        val taskId = repository.createTask(
            userRequest = "تنقل سريع",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("الخطوة 1", "شرح 1", null),
                PlannedStepDraft("الخطوة 2", "شرح 2", null),
                PlannedStepDraft("الخطوة 3", "شرح 3", null),
                PlannedStepDraft("الخطوة 4", "شرح 4", null)
            )
        )
        val task = repository.getTaskById(taskId)!!
        val coordinator = GuidanceSessionCoordinator(
            context = context,
            taskRepository = repository,
            taskPlannerGateway = UnconfiguredAiPlannerGateway()
        )

        coordinator.startGuidance(task, AssistantSettings())
        // Rapidly click Next 3 times without awaiting I/O between taps
        coordinator.nextStep()
        coordinator.nextStep()
        coordinator.nextStep()
        pumpLooper(200L)

        assertEquals(3, coordinator.guidanceState.value.currentStepIndex)
        assertEquals("الخطوة 4", coordinator.guidanceState.value.currentStep?.title)

        // Rapidly click Previous twice
        coordinator.previousStep()
        coordinator.previousStep()
        pumpLooper(200L)

        assertEquals(1, coordinator.guidanceState.value.currentStepIndex)
        assertEquals("الخطوة 2", coordinator.guidanceState.value.currentStep?.title)
        coordinator.stopGuidance()
        assertFalse(coordinator.guidanceState.value.isActive)
    }

    @Test
    fun coordinator_stopGuidanceCancelsPendingAsyncExplanationAndStepTransition() = runTest {
        val deferred = CompletableDeferred<ExtraExplanationResult>()
        var wasCancelled = false
        val slowGateway = object : TaskPlannerGateway {
            override val isConfigured: Boolean = true
            override suspend fun planTask(userRequest: String): TaskPlanResult {
                return TaskPlanResult.NotConfigured("غير مطلوب")
            }

            override suspend fun requestExtraExplanation(
                taskRequest: String,
                step: TaskStep
            ): ExtraExplanationResult {
                return try {
                    deferred.await()
                } catch (e: CancellationException) {
                    wasCancelled = true
                    throw e
                }
            }
        }

        val taskId = repository.createTask(
            userRequest = "اختبار الإلغاء المعلق",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("خطوة 1", "شرح 1", null),
                PlannedStepDraft("خطوة 2", "شرح 2", null)
            )
        )
        val task = repository.getTaskById(taskId)!!
        val coordinator = GuidanceSessionCoordinator(
            context = context,
            taskRepository = repository,
            taskPlannerGateway = slowGateway
        )

        coordinator.startGuidance(task, AssistantSettings())
        coordinator.requestAdditionalExplanation()
        // Stop guidance immediately while explanation coroutine is still suspended
        coordinator.stopGuidance()
        pumpLooper(100L)

        assertTrue(wasCancelled)
        assertFalse(coordinator.guidanceState.value.isActive)
        assertNull(coordinator.guidanceState.value.currentStep)
        assertNull(coordinator.guidanceState.value.extraExplanationFeedback)

        // Even if the deferred completes afterwards, stopped state remains clean
        deferred.complete(ExtraExplanationResult.Success("شرح متأخر"))
        pumpLooper(100L)
        assertFalse(coordinator.guidanceState.value.isActive)
        assertNull(coordinator.guidanceState.value.extraExplanationFeedback)
    }

    @Test
    fun endToEndIntegration_accessibilityBoundsReachPointerCanvasAndCleanupOnRepeatedStartStop() = runTest {
        ShadowSettings.setCanDrawOverlays(true)
        val connectedFlow = MutableStateFlow(true)
        val fakeInspector = object : ScreenInspectorPort {
            override val isServiceConnected: StateFlow<Boolean> = connectedFlow
            override suspend fun captureVisibleInteractiveElements(): List<ScreenElementSnapshot> {
                return listOf(
                    ScreenElementSnapshot(
                        packageName = "com.android.settings",
                        viewIdResourceName = "com.android.settings:id/battery_tile",
                        contentDescription = "إدارة البطارية",
                        text = "البطارية",
                        bounds = TargetBounds(120, 900, 520, 1040),
                        isClickable = true
                    )
                )
            }
        }

        val taskId = repository.createTask(
            userRequest = "فحص البطارية",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("افتح البطارية", "اضغط على البطارية", "البطارية")
            )
        )
        val task = repository.getTaskById(taskId)!!

        val coordinator = GuidanceSessionCoordinator(
            context = context,
            taskRepository = repository,
            taskPlannerGateway = UnconfiguredAiPlannerGateway(),
            screenInspectorPort = fakeInspector
        )

        coordinator.startGuidance(task, AssistantSettings())
        pumpLooper()

        val resolvedBounds = coordinator.guidanceState.value.currentStep?.targetBounds
        assertEquals(TargetBounds(120, 900, 520, 1040), resolvedBounds)

        // Verify FloatingPointerCanvasView places center on the exact Accessibility bounds and clamps out-of-bounds targets
        val pointerCanvas = FloatingPointerCanvasView(context)
        pointerCanvas.layout(0, 0, 1080, 2200)
        pointerCanvas.updateGuidanceVisuals(
            bounds = resolvedBounds,
            showHighlightRing = true,
            animateFloatingArrow = true,
            highlightColorInt = 0xFF0F5C6E.toInt()
        )
        pointerCanvas.draw(Canvas())
        assertEquals(320f, pointerCanvas.lastComputedCenterX, 1f)
        assertEquals(970f, pointerCanvas.lastComputedCenterY, 1f)
        assertFalse(pointerCanvas.lastArrowFlippedBelow)

        // Out-of-bounds coordinate must clamp inside view bounds rather than escaping off-screen
        pointerCanvas.updateGuidanceVisuals(
            bounds = TargetBounds(1500, 2500, 1700, 2700),
            showHighlightRing = true,
            animateFloatingArrow = false,
            highlightColorInt = 0xFF0F5C6E.toInt()
        )
        pointerCanvas.draw(Canvas())
        assertTrue(pointerCanvas.lastComputedCenterX < 1080f)
        assertTrue(pointerCanvas.lastComputedCenterY < 2200f)
        pointerCanvas.releaseAnimators()
        assertFalse(pointerCanvas.areAnimatorsRunning)

        // Start app coordinator with the resolved bounds and call startCommand twice to ensure no duplicate overlay windows
        val resolvedTask = task.copy(
            steps = listOf(task.steps.first().copy(targetBounds = resolvedBounds))
        )
        app.container.guidanceCoordinator.startGuidance(resolvedTask, AssistantSettings())
        pumpLooper()

        val serviceController = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)
        val overlayService = serviceController.get()
        val firstPointerInstance = overlayService.pointerView
        val firstCardInstance = overlayService.cardContainer

        overlayService.onStartCommand(
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            },
            0,
            2
        )
        pumpLooper()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val shadowWm = Shadows.shadowOf(wm) as ShadowWindowManagerImpl
        // Still only 2 windows (pointer + card) and exact same view instances (no duplicates)
        assertEquals(2, shadowWm.views.size)
        assertSame(firstPointerInstance, overlayService.pointerView)
        assertSame(firstCardInstance, overlayService.cardContainer)

        app.container.guidanceCoordinator.stopGuidance()
        coordinator.stopGuidance()
        pumpLooper()
        serviceController.destroy()
        assertFalse(app.container.guidanceCoordinator.guidanceState.value.isActive)
        assertFalse(coordinator.guidanceState.value.isActive)
        assertNull(overlayService.pointerView)
        assertNull(overlayService.cardContainer)
        assertEquals(0, shadowWm.views.size)
    }

    @Test
    fun floatingSmartGuide_standaloneMode_minimize_drag_notFound_close_andCombinedWithPointer() = runTest {
        ShadowSettings.setCanDrawOverlays(true)
        val taskId = app.container.taskRepository.createTask(
            userRequest = "الدخول إلى Google My Maps وإضافة ملف KML",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("افتح القائمة", "اضغط على القائمة الجانبية للخريطة", "القائمة"),
                PlannedStepDraft("استيراد ملف", "اضغط على خيار استيراد وحدد ملف KML", "استيراد")
            )
        )
        val task = app.container.taskRepository.getTaskById(taskId)!!
        val coordinator = app.container.guidanceCoordinator

        // 1. Start Floating Smart Guide ALONE (no arrow/ring pointer)
        coordinator.startWrittenGuide(task, AssistantSettings(), includeVisualPointer = false)
        pumpLooper()

        val controller = Robolectric.buildService(
            GuidanceOverlayService::class.java,
            Intent(context, GuidanceOverlayService::class.java).apply {
                action = GuidanceOverlayService.ACTION_START_GUIDANCE
            }
        ).create().startCommand(0, 0)
        val service = controller.get()
        pumpLooper()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val shadowWm = Shadows.shadowOf(wm) as ShadowWindowManagerImpl

        // Only 1 window attached (Floating Smart Guide card) and NO pointerView
        assertEquals(1, shadowWm.views.size)
        assertNull(service.pointerView)
        assertNotNull(service.cardContainer)
        assertEquals(context.getString(R.string.floating_mode_written_badge), service.modeBadgeText?.text?.toString())

        // Verify all 5 required action buttons exist
        assertEquals(context.getString(R.string.guidance_next), service.nextButton?.text?.toString())
        assertEquals(context.getString(R.string.guidance_previous), service.prevButton?.text?.toString())
        assertEquals(context.getString(R.string.guidance_more_info), service.moreInfoButton?.text?.toString())
        assertEquals(context.getString(R.string.guidance_option_not_found), service.optionNotFoundButton?.text?.toString())
        assertEquals(context.getString(R.string.guidance_stop), service.stopButton?.text?.toString())
        assertEquals(View.VISIBLE, service.minimizeButton?.visibility)

        // 2. Test "لم أجد هذا الخيار"
        service.optionNotFoundButton!!.performClick()
        pumpLooper(100L)
        assertEquals(View.VISIBLE, service.extraFeedbackText?.visibility)

        // 3. Test Minimize -> compact pill & Expand -> full card
        service.minimizeButton!!.performClick()
        pumpLooper(80L)
        assertTrue(coordinator.guidanceState.value.isWrittenGuideMinimized)
        assertEquals(View.GONE, service.expandedContentContainer?.visibility)
        assertEquals(View.VISIBLE, service.minimizedContentContainer?.visibility)

        // Dragging minimized pill works cleanly
        val pillStartY = service.cardLayoutParams!!.y
        val pill = service.minimizedContentContainer!!
        val downTime = SystemClock.uptimeMillis()
        pill.dispatchTouchEvent(MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 200f, 1500f, 0))
        pill.dispatchTouchEvent(MotionEvent.obtain(downTime, downTime + 20, MotionEvent.ACTION_MOVE, 220f, 1340f, 0))
        pill.dispatchTouchEvent(MotionEvent.obtain(downTime, downTime + 40, MotionEvent.ACTION_UP, 220f, 1340f, 0))
        assertTrue(service.cardLayoutParams!!.y > pillStartY)

        service.expandBubbleButton!!.performClick()
        pumpLooper(80L)
        assertFalse(coordinator.guidanceState.value.isWrittenGuideMinimized)
        assertEquals(View.VISIBLE, service.expandedContentContainer?.visibility)

        // 4. Advance to Step 2 and enable Visual Pointer simultaneously without losing step progress
        service.nextButton!!.performClick()
        pumpLooper(150L)
        assertEquals(1, coordinator.guidanceState.value.currentStepIndex)

        coordinator.startWrittenGuide(task, AssistantSettings(), includeVisualPointer = true)
        pumpLooper(100L)
        assertEquals(1, coordinator.guidanceState.value.currentStepIndex)
        assertEquals(2, shadowWm.views.size)
        assertNotNull(service.pointerView)

        // 5. Close button closes Floating Written Guide while keeping visual pointer active
        service.closeWindowButton!!.performClick()
        pumpLooper(100L)
        assertTrue(coordinator.guidanceState.value.isActive)
        assertTrue(coordinator.guidanceState.value.isVisualPointerEnabled)
        assertNull(service.cardContainer)
        assertNotNull(service.pointerView)
        assertEquals(1, shadowWm.views.size)

        // Stopping completely removes remaining pointer window
        coordinator.stopGuidance()
        pumpLooper(100L)
        assertEquals(0, shadowWm.views.size)
        controller.destroy()
    }

    @Test
    fun screenChangeReevaluation_settingsToggles_andUnreadableWebViewFallback() = runTest {
        val screenEventsFlow = MutableSharedFlow<ScreenChangeSignal>(extraBufferCapacity = 8)
        val connectedFlow = MutableStateFlow(true)
        var visibleElements: List<ScreenElementSnapshot> = listOf(
            ScreenElementSnapshot(
                packageName = "com.android.chrome",
                viewIdResourceName = "com.android.chrome:id/import_btn",
                contentDescription = "استيراد",
                text = "استيراد",
                bounds = TargetBounds(100, 300, 400, 420),
                isClickable = true
            )
        )
        val fakeInspector = object : ScreenInspectorPort {
            override val isServiceConnected: StateFlow<Boolean> = connectedFlow
            override val screenChangeEvents: Flow<ScreenChangeSignal> = screenEventsFlow
            override suspend fun captureVisibleInteractiveElements(): List<ScreenElementSnapshot> = visibleElements
        }

        val evalAiGateway = object : TaskPlannerGateway {
            override val isConfigured: Boolean = true
            override suspend fun planTask(userRequest: String) = TaskPlanResult.NotConfigured("")
            override suspend fun requestExtraExplanation(taskRequest: String, step: TaskStep) =
                ExtraExplanationResult.Success("شرح")

            override suspend fun evaluateStepOnScreen(
                taskRequest: String,
                step: TaskStep,
                visibleElements: List<ScreenElementSnapshot>,
                screenPackage: String?
            ): StepEvaluationResult {
                return StepEvaluationResult.Success(
                    updatedInstruction = "اضغط الآن على زر استيراد الظاهر في المتصفح",
                    matchedElementLabel = "استيراد",
                    confidence = StepEvaluationConfidence.MATCHED,
                    note = "تم العثور على زر الاستيراد"
                )
            }

            override suspend fun reportOptionNotFound(
                taskRequest: String,
                step: TaskStep,
                visibleElements: List<ScreenElementSnapshot>,
                screenPackage: String?
            ): OptionNotFoundResult {
                return OptionNotFoundResult.Success(
                    alternativeGuidance = "لا يظهر الزر مباشرة؛ تحقق من قائمة الثلاث نقاط.",
                    clarificationQuestion = "ما هي الأزرار التي تراها حالياً؟",
                    matchedAlternativeLabel = null
                )
            }
        }

        val taskId = repository.createTask(
            userRequest = "استيراد KML",
            status = TaskStatus.READY,
            aiStatusNote = null,
            stepDrafts = listOf(
                PlannedStepDraft("استيراد", "ابحث عن استيراد", "استيراد")
            )
        )
        val task = repository.getTaskById(taskId)!!
        val coordinator = GuidanceSessionCoordinator(
            context = context,
            taskRepository = repository,
            taskPlannerGateway = evalAiGateway,
            screenInspectorPort = fakeInspector
        )

        // 1. Auto-target selection OFF: bounds must NOT be auto-selected
        coordinator.startGuidance(
            task = task,
            settings = AssistantSettings(enableScreenExtraction = true, enableAutoTargetSelection = false),
            enableVisualPointer = true,
            enableWrittenGuide = true
        )
        pumpLooper(150L)
        assertNull(coordinator.guidanceState.value.currentStep?.targetBounds)
        assertEquals("استيراد", coordinator.guidanceState.value.matchedElementLabel)
        assertEquals(
            "اضغط الآن على زر استيراد الظاهر في المتصفح",
            coordinator.guidanceState.value.adaptiveInstructionOverride
        )

        // 2. Screen extraction OFF: clears matched label & shows honest note
        coordinator.updateVisualSettings(
            AssistantSettings(enableScreenExtraction = false, enableAutoTargetSelection = false)
        )
        pumpLooper(100L)
        assertNull(coordinator.guidanceState.value.matchedElementLabel)
        assertTrue(coordinator.guidanceState.value.screenEvaluationNote?.contains("متوقف") == true)

        // 3. Re-enable both settings + simulate WebView / empty visible elements on screen change
        coordinator.updateVisualSettings(
            AssistantSettings(enableScreenExtraction = true, enableAutoTargetSelection = true)
        )
        visibleElements = emptyList()
        screenEventsFlow.tryEmit(ScreenChangeSignal("com.android.chrome", System.currentTimeMillis()))
        pumpLooper(600L)
        assertEquals("com.android.chrome", coordinator.guidanceState.value.currentScreenPackage)
        assertNull(coordinator.guidanceState.value.matchedElementLabel)
        assertTrue(coordinator.guidanceState.value.screenEvaluationNote?.contains("تعذّرت قراءة") == true)

        // 4. Not Found reports honest question without hallucinating buttons
        coordinator.reportOptionNotFound()
        pumpLooper(150L)
        assertTrue(coordinator.guidanceState.value.extraExplanationFeedback?.contains("ما هي الأزرار") == true)
        coordinator.stopGuidance()
    }
}
