package com.example.agent

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.widget.Toast
import com.example.MainActivity
import com.example.data.entity.CommandLog
import com.example.data.repository.CommandLogRepository
import com.example.service.ZeroTapAccessibilityService
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object AgentCoordinator {
    private const val TAG = "AgentCoordinator"

    private val moshi: Moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    private val _isExecuting = MutableStateFlow(false)
    val isExecuting: StateFlow<Boolean> = _isExecuting.asStateFlow()

    private val _currentStatus = MutableStateFlow("Idle")
    val currentStatus: StateFlow<String> = _currentStatus.asStateFlow()

    private val _executionSteps = MutableStateFlow<List<String>>(emptyList())
    val executionSteps: StateFlow<List<String>> = _executionSteps.asStateFlow()

    fun executeLogCommand(
        context: Context,
        rawPrompt: String,
        userApiKey: String?,
        repository: CommandLogRepository,
        onComplete: () -> Unit = {}
    ) {
        if (_isExecuting.value) {
            Toast.makeText(context, "An action is already in execution", Toast.LENGTH_SHORT).show()
            return
        }

        CoroutineScope(Dispatchers.Main).launch {
            _isExecuting.value = true
            _currentStatus.value = "Analyzing screen context..."
            _executionSteps.value = listOf("Step: Scanning screen elements...")

            val accessibilityService = ZeroTapAccessibilityService.instance
            val screenFields = if (accessibilityService != null) {
                accessibilityService.extractScreenNodes().map { node ->
                    "Text: '${node.text}' | Clickable: ${node.isClickable} | ID: '${node.viewId}'"
                }
            } else {
                emptyList()
            }

            Log.d(TAG, "Starting LLM parse with prompt: '$rawPrompt', visible nodes: ${screenFields.size}")
            
            _currentStatus.value = "Calling LLM Agent..."
            val actionPlan = withContext(Dispatchers.IO) {
                GeminiAgentParser.parseCommand(rawPrompt, screenFields, userApiKey)
            }

            if (actionPlan.isEmpty() || (actionPlan.size == 1 && actionPlan.first().action == "WAIT" && actionPlan.first().param == "0")) {
                val errorMsg = actionPlan.firstOrNull()?.reason ?: "Invalid response schema returned"
                _currentStatus.value = "Failed: $errorMsg"
                _isExecuting.value = false
                _executionSteps.value = listOf("Execution aborted: $errorMsg")
                
                // Record failure block in DB
                repository.insertLog(
                    CommandLog(
                        commandText = rawPrompt,
                        parsedActionsJson = "[]",
                        status = "FAILED",
                        errorMessage = errorMsg
                    )
                )
                onComplete()
                return@launch
            }

            _executionSteps.value = actionPlan.map { "⚙️ ${it.action} [${it.param}]: ${it.reason}" }

            val listType = Types.newParameterizedType(List::class.java, AgentAction::class.java)
            val jsonString = moshi.adapter<List<AgentAction>>(listType).toJson(actionPlan)
            val logId = repository.insertLog(
                CommandLog(
                    commandText = rawPrompt,
                    parsedActionsJson = jsonString,
                    status = "RUNNING"
                )
            )

            // Dynamic Step-by-Step Execution
            var stepIndex = 0
            var executionFailed = false
            var failureMessage: String? = null

            for (action in actionPlan) {
                if (accessibilityService == null && action.action != "LAUNCH_APP" && action.action != "WAIT") {
                    executionFailed = true
                    failureMessage = "Accessibility service is not actively running."
                    break
                }

                _currentStatus.value = "Steps (${stepIndex + 1}/${actionPlan.size}): Running ${action.action}"
                Log.d(TAG, "Running step: ${action.action} with parameter: ${action.param}")

                var stepSucceeded = false
                when (action.action.uppercase()) {
                    "LAUNCH_APP" -> {
                        stepSucceeded = withContext(Dispatchers.Main) {
                            launchApp(context, action.param)
                        }
                    }
                    "CLICK_TEXT" -> {
                        if (accessibilityService != null) {
                            stepSucceeded = suspendCancellableCoroutine { continuation ->
                                accessibilityService.clickText(action.param) { result ->
                                    if (continuation.isActive) {
                                        continuation.resume(result)
                                    }
                                }
                            }
                        }
                    }
                    "INPUT_TEXT" -> {
                        if (accessibilityService != null) {
                            stepSucceeded = suspendCancellableCoroutine { continuation ->
                                accessibilityService.inputText(action.param) { result ->
                                    if (continuation.isActive) {
                                        continuation.resume(result)
                                    }
                                }
                            }
                        }
                    }
                    "SCROLL_DOWN" -> {
                        if (accessibilityService != null) {
                            stepSucceeded = suspendCancellableCoroutine { continuation ->
                                accessibilityService.scrollScreen("DOWN") { result ->
                                    if (continuation.isActive) {
                                        continuation.resume(result)
                                    }
                                }
                            }
                        }
                    }
                    "SCROLL_UP" -> {
                        if (accessibilityService != null) {
                            stepSucceeded = suspendCancellableCoroutine { continuation ->
                                accessibilityService.scrollScreen("UP") { result ->
                                    if (continuation.isActive) {
                                        continuation.resume(result)
                                    }
                                }
                            }
                        }
                    }
                    "WAIT" -> {
                        val duration = action.param.toLongOrNull() ?: 2000L
                        delay(duration)
                        stepSucceeded = true
                    }
                    "GLOBAL_BACK" -> {
                        stepSucceeded = accessibilityService?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) ?: false
                    }
                    "GLOBAL_HOME" -> {
                        stepSucceeded = accessibilityService?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) ?: false
                    }
                    else -> {
                        stepSucceeded = true // Unknown action, bypass with safe status
                    }
                }

                if (!stepSucceeded && (action.action == "CLICK_TEXT" || action.action == "INPUT_TEXT")) {
                    // Fail gracefully on target lookup
                    executionFailed = true
                    failureMessage = "Unable to execute step: can't find or click text '${action.param}' on active viewport screen."
                    break
                }

                stepIndex++
                // Update database progress log
                repository.updateLog(
                    CommandLog(
                        id = logId,
                        commandText = rawPrompt,
                        parsedActionsJson = jsonString,
                        currentStepIndex = stepIndex,
                        status = "RUNNING"
                    )
                )

                // Standard delay between actions for system updates
                delay(1500)
            }

            // Mark database and StateFlow statuses as completed
            if (executionFailed) {
                _currentStatus.value = "Execution Failed"
                repository.updateLog(
                    CommandLog(
                        id = logId,
                        commandText = rawPrompt,
                        parsedActionsJson = jsonString,
                        currentStepIndex = stepIndex,
                        status = "FAILED",
                        errorMessage = failureMessage
                    )
                )
                Toast.makeText(context, failureMessage ?: "Action execution failed", Toast.LENGTH_LONG).show()
            } else {
                _currentStatus.value = "Success! Action complete"
                repository.updateLog(
                    CommandLog(
                        id = logId,
                        commandText = rawPrompt,
                        parsedActionsJson = jsonString,
                        currentStepIndex = stepIndex,
                        status = "SUCCESS"
                    )
                )
                Toast.makeText(context, "Action plan successful!", Toast.LENGTH_SHORT).show()
            }

            _isExecuting.value = false
            onComplete()
        }
    }

    private fun launchApp(context: Context, nameOrPackage: String): Boolean {
        val pm = context.packageManager
        val packageName = when (nameOrPackage.lowercase()) {
            "instagram", "com.instagram.android" -> "com.instagram.android"
            "whatsapp", "com.whatsapp" -> "com.whatsapp"
            "youtube", "com.google.android.youtube" -> "com.google.android.youtube"
            "maps", "google maps", "com.google.android.apps.maps" -> "com.google.android.apps.maps"
            "chrome", "google chrome", "com.android.chrome" -> "com.android.chrome"
            else -> nameOrPackage
        }

        return try {
            val intent = pm.getLaunchIntentForPackage(packageName)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                true
            } else {
                // Fallback to searching Google Search web intent if package is not installed on system emulator
                val webSearchIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://www.google.com/search?q=$nameOrPackage")).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(webSearchIntent)
                true
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not launch package: $packageName", e)
            false
        }
    }
}
