package com.example.agent

import android.util.Log
import com.example.BuildConfig
import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

@JsonClass(generateAdapter = true)
data class AgentAction(
    val action: String, // LAUNCH_APP, CLICK_TEXT, INPUT_TEXT, SCROLL_DOWN, SCROLL_UP, WAIT, GLOBAL_BACK, GLOBAL_HOME
    val param: String,  // Target text, package name, input text value, etc.
    val reason: String  // Simple text explanation of why this action is chosen
)

object GeminiAgentParser {
    private const val TAG = "GeminiAgentParser"

    private val moshi: Moshi = Moshi.Builder()
        .add(KotlinJsonAdapterFactory())
        .build()

    suspend fun parseCommand(
        prompt: String,
        screenElements: List<String>,
        userApiKey: String? = null
    ): List<AgentAction> {
        // Use user-provided API key from BYOK settings or fall back to BuildConfig's key
        val apiKey = if (!userApiKey.isNullOrBlank()) userApiKey else BuildConfig.GEMINI_API_KEY
        
        if (apiKey.isBlank() || apiKey == "MY_GEMINI_API_KEY") {
            Log.e(TAG, "Gemini API Key is not set or is placeholder")
            return listOf(
                AgentAction(
                    action = "WAIT",
                    param = "0",
                    reason = "Please enter a valid Gemini API Key in Settings to get started."
                )
            )
        }

        val screenContext = if (screenElements.isNotEmpty()) {
            "Active screen elements currently visible:\n" + screenElements.joinToString("\n") { "- $it" }
        } else {
            "No elements captured. The screen might be loading or the app has just launched."
        }

        val promptBody = """
            User Request: "$prompt"
            
            $screenContext
            
            Convert the User Request into an execution plan containing a JSON list of step-by-step UI automation actions.
            You can select from these valid actions:
            1. {"action": "LAUNCH_APP", "param": "app_name_or_package", "reason": "why"}
               Important app names/packages map to:
               - Instagram: "com.instagram.android"
               - WhatsApp: "com.whatsapp"
               - YouTube: "com.google.android.youtube"
               - Maps: "com.google.android.apps.maps"
               - Chrome: "com.android.chrome"
            2. {"action": "CLICK_TEXT", "param": "Text visible on screen", "reason": "why"} -> Only use text that is actually in the 'Active screen elements visible' list if provided.
            3. {"action": "INPUT_TEXT", "param": "text to type", "reason": "why"} -> Enter text into a field.
            4. {"action": "SCROLL_DOWN", "param": "", "reason": "why"}
            5. {"action": "SCROLL_UP", "param": "", "reason": "why"}
            6. {"action": "WAIT", "param": "milliseconds", "reason": "why"} -> E.g., wait 2000 ms.
            7. {"action": "GLOBAL_BACK", "param": "", "reason": "why"}
            8. {"action": "GLOBAL_HOME", "param": "", "reason": "why"}

            Return raw JSON list of these action objects only. Keep it efficient, maximum 4-6 actions to complete the immediate user intent.
        """.trimIndent()

        val systemInstruction = """
            You are ZeroTap Android AI, a highly experienced mobile automation controller.
            You must analyze the user command and current screen context, and generate a sequence of accurate device-level actions.
            You MUST return a JSON list of instruction objects with fields 'action', 'param', and 'reason'.
        """.trimIndent()

        val request = GenerateContentRequest(
            contents = listOf(Content(parts = listOf(Part(text = promptBody)))),
            systemInstruction = Content(parts = listOf(Part(text = systemInstruction))),
            generationConfig = GenerationConfig(
                responseFormat = ResponseFormat(
                    text = ResponseFormatText(
                        mimeType = "application/json",
                        schema = mapOf("type" to "ARRAY")
                    )
                ),
                temperature = 0.2f
            )
        )

        val listType = Types.newParameterizedType(List::class.java, AgentAction::class.java)
        val adapter = moshi.adapter<List<AgentAction>>(listType)

        return try {
            val response = RetrofitClient.service.generateContent(apiKey, request)
            val jsonText = response.candidates.firstOrNull()?.content?.parts?.firstOrNull()?.text
            if (!jsonText.isNullOrBlank()) {
                Log.d(TAG, "Raw response from Gemini:\n$jsonText")
                adapter.fromJson(jsonText) ?: emptyList()
            } else {
                emptyList()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error executing Gemini parsing call", e)
            listOf(
                AgentAction(
                    action = "WAIT",
                    param = "0",
                    reason = "Failed to communicate with Gemini API: ${e.message}"
                )
            )
        }
    }
}
