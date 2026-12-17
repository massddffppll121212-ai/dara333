package com.example.ai

import android.util.Log
import com.example.domain.model.TaskStep
import com.example.domain.port.ConnectionTestResult
import com.example.domain.port.ExtraExplanationResult
import com.example.domain.port.OptionNotFoundResult
import com.example.domain.port.PlannedStepDraft
import com.example.domain.port.ScreenElementSnapshot
import com.example.domain.port.StepEvaluationConfidence
import com.example.domain.port.StepEvaluationResult
import com.example.domain.port.TaskPlanResult
import com.example.domain.port.TaskPlannerGateway
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.URLEncoder
import java.net.UnknownHostException

internal enum class AiModelChannel {
    PLAN,
    EXPLANATION,
    EVALUATION,
    NOT_FOUND,
    CONNECTION_TEST
}

internal data class GeminiHttpResponse(
    val statusCode: Int,
    val body: String
)

internal fun interface GeminiHttpTransport {
    suspend fun postGenerateContent(
        modelName: String,
        apiKey: String,
        requestJson: String
    ): GeminiHttpResponse
}

internal class GeminiHttpException(
    val statusCode: Int,
    val apiMessage: String
) : IOException("HTTP $statusCode: $apiMessage")

class DirectGeminiPlannerGateway internal constructor(
    private val apiKeyProvider: () -> String,
    private val customTransport: GeminiHttpTransport? = null
) : TaskPlannerGateway {

    constructor(apiKeyProvider: () -> String) : this(apiKeyProvider, null)

    override val isConfigured: Boolean
        get() = apiKeyProvider().trim().isNotEmpty()

    private val planSchemaJson: JSONObject by lazy {
        JSONObject().apply {
            put("type", "OBJECT")
            put(
                "properties",
                JSONObject().apply {
                    put("reply", JSONObject().put("type", "STRING").put("nullable", true))
                    put(
                        "steps",
                        JSONObject().apply {
                            put("type", "ARRAY")
                            put(
                                "items",
                                JSONObject().apply {
                                    put("type", "OBJECT")
                                    put(
                                        "properties",
                                        JSONObject().apply {
                                            put("title", JSONObject().put("type", "STRING"))
                                            put("instruction", JSONObject().put("type", "STRING"))
                                            put(
                                                "targetHint",
                                                JSONObject()
                                                    .put("type", "STRING")
                                                    .put("nullable", true)
                                            )
                                        }
                                    )
                                    put("required", JSONArray(listOf("title", "instruction")))
                                }
                            )
                        }
                    )
                }
            )
            put("required", JSONArray(listOf("steps")))
        }
    }

    private val explanationSchemaJson: JSONObject by lazy {
        JSONObject().apply {
            put("type", "OBJECT")
            put(
                "properties",
                JSONObject().apply {
                    put("explanation", JSONObject().put("type", "STRING"))
                }
            )
            put("required", JSONArray(listOf("explanation")))
        }
    }

    private val evaluationSchemaJson: JSONObject by lazy {
        JSONObject().apply {
            put("type", "OBJECT")
            put(
                "properties",
                JSONObject().apply {
                    put(
                        "confidence",
                        JSONObject()
                            .put("type", "STRING")
                            .put(
                                "enum",
                                JSONArray(listOf("MATCHED", "UNCERTAIN", "SCREEN_UNREADABLE"))
                            )
                    )
                    put(
                        "matchedElementLabel",
                        JSONObject().put("type", "STRING").put("nullable", true)
                    )
                    put(
                        "updatedInstruction",
                        JSONObject().put("type", "STRING").put("nullable", true)
                    )
                    put(
                        "note",
                        JSONObject().put("type", "STRING").put("nullable", true)
                    )
                }
            )
            put("required", JSONArray(listOf("confidence")))
        }
    }

    private val notFoundSchemaJson: JSONObject by lazy {
        JSONObject().apply {
            put("type", "OBJECT")
            put(
                "properties",
                JSONObject().apply {
                    put("alternativeGuidance", JSONObject().put("type", "STRING"))
                    put(
                        "clarificationQuestion",
                        JSONObject().put("type", "STRING").put("nullable", true)
                    )
                    put(
                        "matchedAlternativeLabel",
                        JSONObject().put("type", "STRING").put("nullable", true)
                    )
                }
            )
            put("required", JSONArray(listOf("alternativeGuidance")))
        }
    }

    override suspend fun testConnection(overrideApiKey: String?): ConnectionTestResult {
        val apiKey = (overrideApiKey ?: apiKeyProvider()).trim()
        if (apiKey.isEmpty()) {
            return ConnectionTestResult.Failure(MISSING_API_KEY_MESSAGE)
        }
        return try {
            val reply = requestWithFallback(apiKey, AiModelChannel.CONNECTION_TEST, "مرحبا")
            if (reply.isBlank()) {
                ConnectionTestResult.Failure("استجابة فارغة من Gemini.")
            } else {
                ConnectionTestResult.Success(reply)
            }
        } catch (e: TimeoutCancellationException) {
            ConnectionTestResult.Failure(TIMEOUT_MESSAGE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ConnectionTestResult.Failure(formatExactFailureReason(e))
        }
    }

    override suspend fun planTask(userRequest: String): TaskPlanResult {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return TaskPlanResult.NotConfigured(MISSING_API_KEY_MESSAGE)
        }

        val prompt = """
            طلب المستخدم:
            "$userRequest"

            أنشئ رداً موجزاً وواضحاً بالعربية في الحقل reply، وقائمة خطوات عملية مرتبة وواضحة في steps لتنفيذ هذا الطلب على هاتف أندرويد.
            - اجعل كل خطوة قصيرة ومباشرة (عنوان + شرح واضح).
            - إذا تضمن الطلب متصفحاً أو موقعاً (مثل Google My Maps أو استيراد ملف KML) فوضّح خطوات فتح المتصفح، الدخول للموقع، فتح القائمة/الخريطة، اختيار الاستيراد، ثم تحديد الملف من الجهاز.
            - أدرج targetHint فقط إذا كان اسم زر قياسي شائع ومعروف، وإلا اتركه null.
        """.trimIndent()

        return try {
            val rawJson = requestWithFallback(apiKey, AiModelChannel.PLAN, prompt)
            if (rawJson.isBlank()) {
                return TaskPlanResult.Error("أرجع Gemini استجابة فارغة.")
            }
            val json = JSONObject(rawJson)
            val replySummary = json.optString("reply").trim().takeIf {
                it.isNotEmpty() && !it.equals("null", ignoreCase = true)
            }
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
                TaskPlanResult.Error("تعذر استخراج خطوات صالحة من رد Gemini.")
            } else {
                TaskPlanResult.Success(
                    drafts = drafts,
                    replySummary = replySummary ?: "تم تحليل طلبك وتجهيز ${drafts.size} خطوات واضحة للتنفيذ."
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Task planning timed out", e)
            TaskPlanResult.Error(TIMEOUT_MESSAGE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Task planning failed", e)
            TaskPlanResult.Error(formatUserError(e))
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
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return ExtraExplanationResult.NotConfigured(MISSING_API_KEY_MESSAGE)
        }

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
            val rawJson = requestWithFallback(apiKey, AiModelChannel.EXPLANATION, prompt)
            if (rawJson.isBlank()) {
                return ExtraExplanationResult.Error("لم يصل شرح إضافي من Gemini.")
            }
            val explanation = JSONObject(rawJson).optString("explanation").trim()
            if (explanation.isEmpty()) {
                ExtraExplanationResult.Error("تعذر قراءة الشرح الإضافي من استجابة Gemini.")
            } else {
                ExtraExplanationResult.Success(explanation)
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Extra explanation timed out", e)
            ExtraExplanationResult.Error(TIMEOUT_MESSAGE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Extra explanation failed", e)
            ExtraExplanationResult.Error(formatUserError(e))
        }
    }

    override suspend fun evaluateStepOnScreen(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>,
        screenPackage: String?
    ): StepEvaluationResult {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return StepEvaluationResult.NotConfigured(MISSING_API_KEY_MESSAGE)
        }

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
            val rawJson = requestWithFallback(apiKey, AiModelChannel.EVALUATION, prompt)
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
            StepEvaluationResult.Error(TIMEOUT_MESSAGE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Screen evaluation failed", e)
            StepEvaluationResult.Error(formatUserError(e))
        }
    }

    override suspend fun reportOptionNotFound(
        taskRequest: String,
        step: TaskStep,
        visibleElements: List<ScreenElementSnapshot>,
        screenPackage: String?
    ): OptionNotFoundResult {
        val apiKey = apiKeyProvider().trim()
        if (apiKey.isEmpty()) {
            return OptionNotFoundResult.NotConfigured(MISSING_API_KEY_MESSAGE)
        }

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
            val rawJson = requestWithFallback(apiKey, AiModelChannel.NOT_FOUND, prompt)
            if (rawJson.isBlank()) {
                return OptionNotFoundResult.Error("لم تصل إجابة من Gemini.")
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
            OptionNotFoundResult.Error(TIMEOUT_MESSAGE)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Option-not-found guidance failed", e)
            OptionNotFoundResult.Error(formatUserError(e))
        }
    }

    private suspend fun requestWithFallback(
        apiKey: String,
        channel: AiModelChannel,
        prompt: String
    ): String {
        val requestJson = buildRequestBody(channel, prompt)
        return withTimeout(MAX_TOTAL_TIMEOUT_MS) {
            runWithFallback(
                primaryAttempt = { executeHttpCall(PRIMARY_MODEL, apiKey, requestJson) },
                fallbackAttempt = { executeHttpCall(FALLBACK_MODEL, apiKey, requestJson) }
            )
        }
    }

    private fun buildRequestBody(channel: AiModelChannel, prompt: String): String {
        if (channel == AiModelChannel.CONNECTION_TEST) {
            return JSONObject().apply {
                put(
                    "contents",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    )
                )
            }.toString()
        }

        val schema = when (channel) {
            AiModelChannel.PLAN -> planSchemaJson
            AiModelChannel.EXPLANATION -> explanationSchemaJson
            AiModelChannel.EVALUATION -> evaluationSchemaJson
            AiModelChannel.NOT_FOUND -> notFoundSchemaJson
            AiModelChannel.CONNECTION_TEST -> explanationSchemaJson
        }
        return JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put(
                    "parts",
                    JSONArray().put(JSONObject().put("text", SYSTEM_PROMPT))
                )
            )
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                )
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("responseMimeType", "application/json")
                    .put("responseSchema", schema)
                    .put("maxOutputTokens", 4096)
            )
        }.toString()
    }

    private suspend fun executeHttpCall(
        modelName: String,
        apiKey: String,
        requestJson: String
    ): String {
        val response = if (customTransport != null) {
            customTransport.postGenerateContent(modelName, apiKey, requestJson)
        } else {
            performHttpUrlConnectionPost(modelName, apiKey, requestJson)
        }

        if (response.statusCode !in 200..299) {
            val apiErrorMessage = extractApiErrorMessage(response.body)
            throw GeminiHttpException(response.statusCode, apiErrorMessage)
        }

        return extractCandidateJsonText(response.body)
    }

    private suspend fun performHttpUrlConnectionPost(
        modelName: String,
        apiKey: String,
        requestJson: String
    ): GeminiHttpResponse = withContext(Dispatchers.IO) {
        val encodedKey = URLEncoder.encode(apiKey, Charsets.UTF_8.name())
        val endpoint = "$GEMINI_API_BASE/models/$modelName:generateContent?key=$encodedKey"
        val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doInput = true
            doOutput = true
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            setRequestProperty("Accept", "application/json")
        }
        try {
            connection.outputStream.use { out ->
                out.write(requestJson.toByteArray(Charsets.UTF_8))
                out.flush()
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            GeminiHttpResponse(statusCode = code, body = body)
        } finally {
            connection.disconnect()
        }
    }

    private fun extractApiErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        return runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message").orEmpty().trim()
        }.getOrDefault(body.take(200))
    }

    private fun extractCandidateJsonText(body: String): String {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ""

        val root = JSONObject(trimmed)
        val candidates = root.optJSONArray("candidates") ?: return ""
        if (candidates.length() == 0) return ""
        val content = candidates.optJSONObject(0)?.optJSONObject("content") ?: return ""
        val parts = content.optJSONArray("parts") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until parts.length()) {
            val partText = parts.optJSONObject(i)?.optString("text").orEmpty()
            if (partText.isNotEmpty()) {
                sb.append(partText)
            }
        }
        return stripMarkdownCodeFence(sb.toString().trim())
    }

    private fun stripMarkdownCodeFence(raw: String): String {
        if (!raw.startsWith("```")) return raw
        val lines = raw.lines()
        if (lines.size < 2) return raw
        val withoutFirst = lines.drop(1)
        val withoutLast = if (withoutFirst.lastOrNull()?.trim() == "```") {
            withoutFirst.dropLast(1)
        } else {
            withoutFirst
        }
        return withoutLast.joinToString("\n").trim()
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
            if (!isTransientOrModelNotFoundFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient/404 error; falling back", e)
        }
        return fallbackAttempt()
    }

    private fun isTransientOrModelNotFoundFailure(e: Exception): Boolean {
        if (e is SocketTimeoutException) return true
        if (e is GeminiHttpException) {
            return e.statusCode in setOf(404, 429, 500, 502, 503, 504)
        }
        return false
    }

    private fun isInvalidApiKeyHttpError(e: GeminiHttpException): Boolean {
        val msgLower = e.apiMessage.lowercase()
        return e.statusCode == 401 ||
            e.statusCode == 403 ||
            (e.statusCode == 400 && ("api key" in msgLower || "api_key" in msgLower || "invalid" in msgLower))
    }

    private fun formatUserError(e: Exception): String {
        return when (e) {
            is UnknownHostException, is ConnectException, is SocketException ->
                NO_INTERNET_MESSAGE
            is SocketTimeoutException -> TIMEOUT_MESSAGE
            is GeminiHttpException -> when {
                isInvalidApiKeyHttpError(e) -> INVALID_KEY_MESSAGE
                e.statusCode == 429 -> "تم تجاوز حد الاستخدام المؤقت لـ Gemini (429). حاول بعد قليل."
                e.statusCode in 500..599 -> "خادم Gemini غير متاح مؤقتاً (${e.statusCode}). حاول بعد قليل."
                else -> e.apiMessage.takeIf { it.isNotBlank() } ?: "خطأ من Gemini (HTTP ${e.statusCode})"
            }
            is IOException -> NO_INTERNET_MESSAGE
            else -> e.localizedMessage?.takeIf { it.isNotBlank() } ?: "حدث خطأ غير متوقع أثناء الاتصال بـ Gemini."
        }
    }

    private fun formatExactFailureReason(e: Exception): String {
        return when (e) {
            is UnknownHostException, is ConnectException, is SocketException ->
                NO_INTERNET_MESSAGE
            is SocketTimeoutException -> TIMEOUT_MESSAGE
            is GeminiHttpException -> when {
                isInvalidApiKeyHttpError(e) ->
                    "$INVALID_KEY_MESSAGE (HTTP ${e.statusCode}${e.apiMessage.takeIf { it.isNotBlank() }?.let { ": $it" }.orEmpty()})"
                else -> "فشل الاتصال (HTTP ${e.statusCode}): ${e.apiMessage.ifBlank { "استجابة خطأ من الخادم" }}"
            }
            is IOException -> NO_INTERNET_MESSAGE
            else -> e.localizedMessage?.takeIf { it.isNotBlank() } ?: "فشل غير متوقع في الاتصال بـ Gemini."
        }
    }

    companion object {
        private const val TAG = "DirectGeminiPlanner"
        const val MISSING_API_KEY_MESSAGE = "أدخل مفتاح Gemini في الإعدادات أولاً"
        const val INVALID_KEY_MESSAGE = "المفتاح غير صحيح"
        const val NO_INTERNET_MESSAGE = "تحقق من اتصال الإنترنت"
        const val TIMEOUT_MESSAGE = "انتهت مهلة الاتصال بـ Gemini. تحقق من اتصال الإنترنت وحاول مجدداً."
        internal const val PRIMARY_MODEL = "gemini-1.5-flash"
        internal const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
        private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta"
        private const val CONNECT_TIMEOUT_MS = 5_000
        private const val READ_TIMEOUT_MS = 8_000
        private const val PRIMARY_TIMEOUT_MS = 7_500L
        private const val MAX_TOTAL_TIMEOUT_MS = 10_000L
        private val SENSITIVE_ID_TOKENS = listOf("password", "passcode", "pin", "otp", "cvv", "secret")

        private val SYSTEM_PROMPT = """
            أنت مساعد ذكي لتوجيه مستخدمي هواتف أندرويد خطوة بخطوة باللغة العربية الواضحة.
            مبادئ صارمة:
            1. حوّل طلب المستخدم إلى خطوات عملية متتابعة وواضحة ومناسبة لشاشة الهاتف.
            2. لا تفترض أو تخترع وجود زر أو خيار على الشاشة لم يرد في العناصر المرئية المقدمة لك.
            3. إذا لم تتوفر عناصر مرئية أو كانت غير كافية (مثل صفحات الويب أو الشاشات المحمية)، فصرّح بعدم التأكد وقدّم توجيهاً عاماً صادقاً أو اطلب توضيحاً من المستخدم.
            4. حافظ على الخصوصية دائماً ولا تطلب إدخال كلمات المرور أو البيانات السرية في الخطوات.
            5. التزم بصيغة JSON المطلوبة تماماً.
        """.trimIndent()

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
