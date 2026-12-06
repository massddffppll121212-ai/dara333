package com.example.ai

import android.util.Log
import com.example.domain.model.TaskStep
import com.example.domain.port.ExtraExplanationResult
import com.example.domain.port.OptionNotFoundResult
import com.example.domain.port.PlannedStepDraft
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.StepEvaluationConfidence
import com.example.domain.port.StepEvaluationResult
import com.example.domain.port.TaskPlanResult
import com.example.domain.port.TaskPlannerGateway
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

internal enum class AiModelChannel {
    PLAN,
    EXPLANATION,
    EVALUATION,
    NOT_FOUND
}

internal fun interface AiStreamExecutor {
    suspend fun execute(channel: AiModelChannel, useFallback: Boolean, prompt: String): String
}

class FirebaseAiPlannerGateway internal constructor(
    private val customStreamExecutor: AiStreamExecutor? = null
) : TaskPlannerGateway {

    constructor() : this(null)

    override val isConfigured: Boolean = true

    private val plannerSystemInstruction: Content by lazy {
        content {
            text(
                """
                أنت مساعد ذكي لتوجيه مستخدمي هواتف أندرويد خطوة بخطوة باللغة العربية الواضحة.
                مبادئ صارمة:
                1. حوّل طلب المستخدم إلى خطوات عملية متتابعة وواضحة ومناسبة لشاشة الهاتف.
                2. لا تفترض أو تخترع وجود زر أو خيار على الشاشة لم يرد في العناصر المرئية المقدمة لك.
                3. إذا لم تتوفر عناصر مرئية أو كانت غير كافية (مثل صفحات الويب أو الشاشات المحمية)، فصرّح بعدم التأكد وقدّم توجيهاً عاماً صادقاً أو اطلب توضيحاً من المستخدم.
                4. حافظ على الخصوصية دائماً ولا تطلب إدخال كلمات المرور أو البيانات السرية في الخطوات.
                5. التزم بصيغة JSON المطلوبة تماماً.
                """.trimIndent()
            )
        }
    }

    private val planSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "steps" to Schema.array(
                    items = Schema.obj(
                        properties = mapOf(
                            "title" to Schema.string(description = "عنوان قصير وواضح للخطوة بالعربية"),
                            "instruction" to Schema.string(description = "شرح عملي مختصر وواضح لما يفعله المستخدم"),
                            "targetHint" to Schema.string(
                                description = "اسم الزر أو العنصر المتوقع الضغط عليه إن كان معروفاً بوضوح",
                                nullable = true
                            )
                        ),
                        optionalProperties = listOf("targetHint")
                    ),
                    description = "الخطوات العملية بالترتيب"
                )
            )
        )
    }

    private val explanationSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "explanation" to Schema.string(
                    description = "شرح إضافي مبسط وواضح بالعربية يساعد المستخدم على تنفيذ الخطوة الحالية"
                )
            )
        )
    }

    private val evaluationSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "confidence" to Schema.enumeration(
                    values = listOf("MATCHED", "UNCERTAIN", "SCREEN_UNREADABLE"),
                    description = "مدى توافق الشاشة الحالية مع الخطوة"
                ),
                "matchedElementLabel" to Schema.string(
                    description = "اسم عنصر مطابق حرفياً من قائمة العناصر المرئية فقط، أو null عند عدم التأكد",
                    nullable = true
                ),
                "updatedInstruction" to Schema.string(
                    description = "تحديث موجز للتعليمة المكتوبة يناسب الشاشة الحالية إذا لزم، أو null",
                    nullable = true
                ),
                "note" to Schema.string(
                    description = "ملاحظة واضحة وصادقة بالعربية للمستخدم",
                    nullable = true
                )
            ),
            optionalProperties = listOf("matchedElementLabel", "updatedInstruction", "note")
        )
    }

    private val notFoundSchema: Schema by lazy {
        Schema.obj(
            properties = mapOf(
                "alternativeGuidance" to Schema.string(
                    description = "توجيه عملي صادق عند عدم وجود الخيار، بدون اختلاق أزرار غير مؤكدة"
                ),
                "clarificationQuestion" to Schema.string(
                    description = "سؤال توضيحي قصير للمستخدم عما يظهر أمامه على الشاشة",
                    nullable = true
                ),
                "matchedAlternativeLabel" to Schema.string(
                    description = "اسم عنصر بديل موجود حرفياً ضمن visible_elements فقط، أو null",
                    nullable = true
                )
            ),
            optionalProperties = listOf("clarificationQuestion", "matchedAlternativeLabel")
        )
    }

    private fun buildJsonModel(
        modelName: String,
        level: ThinkingLevel,
        schema: Schema
    ): GenerativeModel = Firebase.ai.generativeModel(
        modelName = modelName,
        generationConfig = generationConfig {
            responseMimeType = "application/json"
            responseSchema = schema
            maxOutputTokens = 4096
            thinkingConfig = thinkingConfig {
                thinkingLevel = level
            }
        },
        systemInstruction = plannerSystemInstruction
    )

    private val primaryPlanModel by lazy {
        buildJsonModel("gemini-4-hydrogen", ThinkingLevel.LOW, planSchema)
    }
    private val fallbackPlanModel by lazy {
        buildJsonModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, planSchema)
    }

    private val primaryExplanationModel by lazy {
        buildJsonModel("gemini-4-hydrogen", ThinkingLevel.LOW, explanationSchema)
    }
    private val fallbackExplanationModel by lazy {
        buildJsonModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, explanationSchema)
    }

    private val primaryEvaluationModel by lazy {
        buildJsonModel("gemini-4-hydrogen", ThinkingLevel.LOW, evaluationSchema)
    }
    private val fallbackEvaluationModel by lazy {
        buildJsonModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, evaluationSchema)
    }

    private val primaryNotFoundModel by lazy {
        buildJsonModel("gemini-4-hydrogen", ThinkingLevel.LOW, notFoundSchema)
    }
    private val fallbackNotFoundModel by lazy {
        buildJsonModel("gemini-3.5-flash-lite", ThinkingLevel.MINIMAL, notFoundSchema)
    }

    override suspend fun planTask(userRequest: String): TaskPlanResult {
        val prompt = """
            طلب المستخدم:
            "$userRequest"

            أنشئ قائمة خطوات عملية مرتبة وواضحة باللغة العربية لتنفيذ هذا الطلب على هاتف أندرويد.
            - اجعل كل خطوة قصيرة ومباشرة (عنوان + شرح واضح).
            - إذا تضمن الطلب متصفحاً أو موقعاً (مثل Google My Maps أو استيراد ملف KML) فوضّح خطوات فتح المتصفح، الدخول للموقع، فتح القائمة/الخريطة، اختيار الاستيراد، ثم تحديد الملف من الجهاز.
            - أدرج targetHint فقط إذا كان اسم زر قياسي شائع ومعروف، وإلا اتركه null.
        """.trimIndent()

        return try {
            val rawJson = streamWithFallback(AiModelChannel.PLAN, prompt)
            if (rawJson.isBlank()) {
                return TaskPlanResult.Error("أرجع محرك الذكاء الاصطناعي استجابة فارغة.")
            }
            val json = JSONObject(rawJson)
            val stepsArray = json.optJSONArray("steps") ?: JSONArray()
            val drafts = buildList {
                for (i in 0 until stepsArray.length()) {
                    val obj = stepsArray.optJSONObject(i) ?: continue
                    val title = obj.optString("title").trim()
                    val instruction = obj.optString("instruction").trim()
                    val targetHint = obj.optString("targetHint").trim().takeIf {
                        it.isNotEmpty() && !it.equals("null", ignoreCase = true)
                    }
                    if (title.isNotEmpty() && instruction.isNotEmpty()) {
                        add(PlannedStepDraft(title = title, instruction = instruction, targetHint = targetHint))
                    }
                }
            }
            if (drafts.isEmpty()) {
                TaskPlanResult.Error("تعذر استخراج خطوات صالحة من رد الذكاء الاصطناعي.")
            } else {
                TaskPlanResult.Success(drafts)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Task planning timed out after fallback", e)
            TaskPlanResult.Error("انتهت مهلة الاتصال بمحرك الذكاء الاصطناعي. حاول مجدداً.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Task planning failed", e)
            TaskPlanResult.Error(formatUserError("تعذر تحليل الطلب عبر الذكاء الاصطناعي", e))
        }
    }

    override suspend fun requestExtraExplanation(
        taskRequest: String,
        step: TaskStep
    ): ExtraExplanationResult = requestExtraExplanationWithContext(taskRequest, step, emptyList())

    override suspend fun requestExtraExplanationWithContext(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>
    ): ExtraExplanationResult {
        val visibleBlock = formatSanitizedElements(visibleElements)
        val prompt = """
            المهمة: "$taskRequest"
            الخطوة الحالية (${step.orderIndex + 1}):
            العنوان: "${step.title}"
            الشرح الحالي: "${step.instruction}"
            التلميح: "${step.targetHint.orEmpty()}"

            العناصر المرئية المتاحة على الشاشة الآن:
            $visibleBlock

            قدّم شرحاً إضافياً أسهل وأوضح بالعربية لهذه الخطوة.
            تنبيه مهم: لا تذكر اسم زر على الشاشة الحالية إلا إذا كان ظاهراً في القائمة أعلاه أو صيغ كاحتمال عام غير جازم.
        """.trimIndent()

        return try {
            val rawJson = streamWithFallback(AiModelChannel.EXPLANATION, prompt)
            if (rawJson.isBlank()) {
                return ExtraExplanationResult.Error("لم يصل شرح إضافي من محرك الذكاء الاصطناعي.")
            }
            val explanation = JSONObject(rawJson).optString("explanation").trim()
            if (explanation.isEmpty()) {
                ExtraExplanationResult.Error("تعذر قراءة الشرح الإضافي من استجابة الذكاء الاصطناعي.")
            } else {
                ExtraExplanationResult.Success(explanation)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Extra explanation timed out", e)
            ExtraExplanationResult.Error("انتهت مهلة طلب الشرح الإضافي. حاول مرة أخرى.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Extra explanation failed", e)
            ExtraExplanationResult.Error(formatUserError("تعذر جلب الشرح الإضافي", e))
        }
    }

    override suspend fun evaluateStepOnScreen(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>,
        screenPackage: String?
    ): StepEvaluationResult {
        if (visibleElements.isEmpty()) {
            return StepEvaluationResult.Success(
                updatedInstruction = null,
                matchedElementLabel = null,
                confidence = StepEvaluationConfidence.SCREEN_UNREADABLE,
                note = "تعذّرت قراءة عناصر هذه الشاشة (مثل محتوى الويب أو شاشة غير مدعومة)، لذا اتبع التعليمات المكتوبة أو أخبرنا بما يظهر أمامك."
            )
        }

        val visibleBlock = formatSanitizedElements(visibleElements)
        val prompt = """
            المهمة: "$taskRequest"
            الخطوة الحالية (${step.orderIndex + 1}): "${step.title}"
            التعليمات: "${step.instruction}"
            التلميح المستهدف: "${step.targetHint.orEmpty()}"
            التطبيق الظاهر حالياً: "${screenPackage.orEmpty()}"

            العناصر المرئية الحقيقية على الشاشة:
            $visibleBlock

            قيّم هل الشاشة الحالية تحتوي على العنصر المناسب لهذه الخطوة:
            - اختر matchedElementLabel حصراً من النصوص/الأوصاف الموجودة حرفياً في القائمة أعلاه، أو اتركه null.
            - ممنوع تماماً اختلاق أو تخمين اسم زر غير موجود في القائمة أعلاه.
            - إذا لم يكن العنصر ظاهراً، ضع confidence = UNCERTAIN وقدّم updatedInstruction أو note مختصرة وصادقة (مثل اقتراح التمرير أو البحث في القائمة).
        """.trimIndent()

        return try {
            val rawJson = streamWithFallback(AiModelChannel.EVALUATION, prompt)
            if (rawJson.isBlank()) {
                return StepEvaluationResult.Error("أرجع التقييم استجابة فارغة.")
            }
            val json = JSONObject(rawJson)
            val confidenceRaw = json.optString("confidence", "UNCERTAIN").uppercase()
            val confidence = runCatching { StepEvaluationConfidence.valueOf(confidenceRaw) }
                .getOrDefault(StepEvaluationConfidence.UNCERTAIN)
            val rawMatched = json.optString("matchedElementLabel").trim().takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            }
            // Enforce zero-hallucination: only accept matched label if it exists in visibleElements
            val verifiedLabel = verifyLabelExistsInElements(rawMatched, visibleElements)
            val updatedInstruction = json.optString("updatedInstruction").trim().takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            }
            val note = json.optString("note").trim().takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            }

            StepEvaluationResult.Success(
                updatedInstruction = updatedInstruction,
                matchedElementLabel = verifiedLabel,
                confidence = if (verifiedLabel == null && confidence == StepEvaluationConfidence.MATCHED) {
                    StepEvaluationConfidence.UNCERTAIN
                } else {
                    confidence
                },
                note = note
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Screen evaluation timed out", e)
            StepEvaluationResult.Error("انتهت مهلة تقييم الشاشة.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Screen evaluation failed", e)
            StepEvaluationResult.Error(formatUserError("تعذر تقييم الشاشة الحالية", e))
        }
    }

    override suspend fun reportOptionNotFound(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>,
        screenPackage: String?
    ): OptionNotFoundResult {
        val visibleBlock = formatSanitizedElements(visibleElements)
        val prompt = """
            المستخدم ضغط على زر «لم أجد هذا الخيار».
            المهمة: "$taskRequest"
            الخطوة الحالية: "${step.title}" — "${step.instruction}"
            التطبيق الظاهر: "${screenPackage.orEmpty()}"

            العناصر المرئية الحقيقية على الشاشة:
            $visibleBlock

            المطلوب:
            1. لا تخترع أبداً اسم زر أو مكانه غير موجود في القائمة أعلاه.
            2. إذا وجدت عنصراً بديلاً منطقياً وموجوداً فعلاً في القائمة أعلاه، اذكر اسمه الحرفي في matchedAlternativeLabel واشرحه في alternativeGuidance.
            3. إذا كانت القائمة فارغة أو لا تحتوي على خيار مناسب، صرّح بوضوح أن المساعد غير متأكد من شكل الشاشة الحالية وقدّم خطوات فحص آمنة (مثل التمرير أو التحقق من تسجيل الدخول/القائمة) مع سؤال توضيحي في clarificationQuestion.
        """.trimIndent()

        return try {
            val rawJson = streamWithFallback(AiModelChannel.NOT_FOUND, prompt)
            if (rawJson.isBlank()) {
                return OptionNotFoundResult.Error("لم تصل إجابة من محرك الذكاء الاصطناعي.")
            }
            val json = JSONObject(rawJson)
            val alternativeGuidance = json.optString("alternativeGuidance").trim()
            val clarification = json.optString("clarificationQuestion").trim().takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            }
            val rawAlt = json.optString("matchedAlternativeLabel").trim().takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            }
            val verifiedAlt = verifyLabelExistsInElements(rawAlt, visibleElements)

            if (alternativeGuidance.isEmpty()) {
                OptionNotFoundResult.Error("تعذر توليد بديل واضح لهذه الخطوة.")
            } else {
                OptionNotFoundResult.Success(
                    alternativeGuidance = alternativeGuidance,
                    clarificationQuestion = clarification,
                    matchedAlternativeLabel = verifiedAlt
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Option-not-found guidance timed out", e)
            OptionNotFoundResult.Error("انتهت مهلة اقتراح البديل. حاول مرة أخرى.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Option-not-found guidance failed", e)
            OptionNotFoundResult.Error(formatUserError("تعذر البحث عن بديل", e))
        }
    }

    private suspend fun streamWithFallback(
        channel: AiModelChannel,
        prompt: String
    ): String {
        val custom = customStreamExecutor
        if (custom != null) {
            return runWithFallback(
                primaryAttempt = { custom.execute(channel, useFallback = false, prompt = prompt) },
                fallbackAttempt = { custom.execute(channel, useFallback = true, prompt = prompt) }
            )
        }
        val (primary, fallback) = when (channel) {
            AiModelChannel.PLAN -> primaryPlanModel to fallbackPlanModel
            AiModelChannel.EXPLANATION -> primaryExplanationModel to fallbackExplanationModel
            AiModelChannel.EVALUATION -> primaryEvaluationModel to fallbackEvaluationModel
            AiModelChannel.NOT_FOUND -> primaryNotFoundModel to fallbackNotFoundModel
        }
        return runWithFallback(
            primaryAttempt = { collectStream(primary, prompt) },
            fallbackAttempt = { collectStream(fallback, prompt) }
        )
    }

    private suspend fun collectStream(model: GenerativeModel, prompt: String): String {
        val buffer = StringBuilder()
        model.generateContentStream(prompt).collect { chunk ->
            val delta = chunk.text
            if (!delta.isNullOrEmpty()) {
                buffer.append(delta)
            }
        }
        return buffer.toString()
    }

    private suspend fun <T> runWithFallback(
        primaryAttempt: suspend () -> T,
        fallbackAttempt: suspend () -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { primaryAttempt() }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { fallbackAttempt() }
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private fun formatUserError(prefix: String, e: Exception): String {
        val detail = when (e) {
            is UnknownHostException, is ConnectException ->
                "يبدو أن الهاتف غير متصل بالإنترنت."
            is SocketTimeoutException ->
                "تأخر الاتصال بالخادم، تحقق من الشبكة وحاول مجدداً."
            is IOException ->
                "حدث انقطاع في الشبكة أثناء الاتصال بالخادم."
            is QuotaExceededException ->
                "تم تجاوز حد الاستخدام المؤقت. انتظر قليلاً ثم أعد المحاولة."
            is ServerException -> {
                val msg = e.message.orEmpty().lowercase()
                when {
                    "app check" in msg || "403" in msg ->
                        "فشل التحقق الأمني (App Check) أو صلاحية الوصول للخدمة."
                    "429" in msg || "quota" in msg ->
                        "تم تجاوز حد الطلبات المؤقت. حاول بعد قليل."
                    else -> e.localizedMessage?.takeIf { it.isNotBlank() }
                }
            }
            else -> e.localizedMessage?.takeIf { it.isNotBlank() }
        }
        return if (detail != null) "$prefix: $detail" else prefix
    }

    companion object {
        private const val TAG = "FirebaseAiPlanner"
        private const val PRIMARY_TIMEOUT_MS = 25_000L
        private const val FALLBACK_TIMEOUT_MS = 35_000L
        private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
        private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
        private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
            "unavailable",
            "overloaded",
            "high demand",
            "resource exhausted",
            "resource_exhausted",
            "quota",
            "rate limit",
            "too many requests",
            "deadline exceeded"
        )
        private val SENSITIVE_ID_TOKENS = listOf("password", "passcode", "pin", "otp", "cvv", "secret")

        internal fun formatSanitizedElements(elements: List<ScreenElementSnapshot>): String {
            val safe = sanitizeElements(elements)
            if (safe.isEmpty()) {
                return "(لا توجد عناصر تفاعلية مقروءة من الشاشة الحالية)"
            }
            return safe.mapIndexed { index, el ->
                val parts = buildList {
                    el.text?.let { add("text=\"$it\"") }
                    el.contentDescription?.let { add("desc=\"$it\"") }
                    el.viewIdResourceName?.substringAfterLast('/')?.let { add("id=\"$it\"") }
                }
                "${index + 1}. [${el.packageName}] ${parts.joinToString(", ")}"
            }.joinToString("\n")
        }

        internal fun sanitizeElements(elements: List<ScreenElementSnapshot>): List<ScreenElementSnapshot> {
            return elements
                .asSequence()
                .filter { el ->
                    val idLower = el.viewIdResourceName.orEmpty().lowercase()
                    SENSITIVE_ID_TOKENS.none { token -> token in idLower }
                }
                .take(40)
                .toList()
        }

        internal fun verifyLabelExistsInElements(
            candidate: String?,
            elements: List<ScreenElementSnapshot>
        ): String? {
            val clean = candidate?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            val exactMatch = elements.any { el ->
                el.text?.trim()?.equals(clean, ignoreCase = true) == true ||
                    el.contentDescription?.trim()?.equals(clean, ignoreCase = true) == true ||
                    el.viewIdResourceName?.substringAfterLast('/')?.equals(clean, ignoreCase = true) == true
            }
            if (exactMatch) return clean

            if (clean.length < 3) return null
            val partialMatch = elements.any { el ->
                el.text?.contains(clean, ignoreCase = true) == true ||
                    el.contentDescription?.contains(clean, ignoreCase = true) == true
            }
            return if (partialMatch) clean else null
        }
    }
}
