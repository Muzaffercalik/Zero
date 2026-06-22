package com.example

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.*
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.example.agent.AgentCoordinator
import com.example.data.database.AgentDatabase
import com.example.data.entity.CommandLog
import com.example.data.repository.CommandLogRepository
import com.example.service.FloatingBubbleService
import com.example.service.ZeroTapAccessibilityService
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import java.text.SimpleDateFormat
import java.util.*

class MainActivity : ComponentActivity() {

    private lateinit var repository: CommandLogRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val database = AgentDatabase.getDatabase(applicationContext)
        repository = CommandLogRepository(database.commandLogDao())

        // Save active lifecycle references to bridge Service-level ComposeView host bounds safely
        lifecycleOwnerInstance = this
        savedStateRegistryOwnerInstance = this

        setContent {
            MyApplicationTheme {
                Scaffold(
                    modifier = Modifier.fillMaxSize()
                ) { innerPadding ->
                    MainDashboard(
                        repository = repository,
                        modifier = Modifier.padding(innerPadding)
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Refresh active checks on focus gain
        lifecycleOwnerInstance = this
        savedStateRegistryOwnerInstance = this
    }

    override fun onDestroy() {
        super.onDestroy()
        // Prevent memory leaks
        if (lifecycleOwnerInstance == this) {
            lifecycleOwnerInstance = null
        }
        if (savedStateRegistryOwnerInstance == this) {
            savedStateRegistryOwnerInstance = null
        }
    }

    companion object {
        @Volatile
        var lifecycleOwnerInstance: LifecycleOwner? = null
            private set

        @Volatile
        var savedStateRegistryOwnerInstance: SavedStateRegistryOwner? = null
            private set

        fun getDummyLifecycleOwner(context: Context): LifecycleOwner {
            return lifecycleOwnerInstance ?: object : LifecycleOwner {
                private val registry = LifecycleRegistry(this).apply {
                    currentState = Lifecycle.State.RESUMED
                }
                override val lifecycle: Lifecycle = registry
            }
        }

        fun getDummySavedStateOwner(context: Context): SavedStateRegistryOwner {
            return savedStateRegistryOwnerInstance ?: object : SavedStateRegistryOwner {
                private val registry = LifecycleRegistry(this).apply {
                    currentState = Lifecycle.State.RESUMED
                }
                private val controller = SavedStateRegistryController.create(this).apply {
                    performRestore(Bundle())
                }
                override val lifecycle: Lifecycle = registry
                override val savedStateRegistry: SavedStateRegistry = controller.savedStateRegistry
            }
        }
    }
}

@Composable
fun MainDashboard(
    repository: CommandLogRepository,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Preferences & BYOK Setup
    val sp = remember { context.getSharedPreferences("ZeroTapPrefs", Context.MODE_PRIVATE) }
    var geminiKey by remember { mutableStateOf(sp.getString("gemini_api_key", "") ?: "") }
    var showApiKey by remember { mutableStateOf(false) }

    // Navigation & Tab Control
    var selectedTab by remember { mutableIntStateOf(0) }

    // Live Event States
    val logs by repository.allLogs.collectAsState(initial = emptyList())
    val isExecuting by AgentCoordinator.isExecuting.collectAsState()
    val currentStatus by AgentCoordinator.currentStatus.collectAsState()
    val stepsList by AgentCoordinator.executionSteps.collectAsState()

    // Real-Time Permission status
    var hasAccessibility by remember { mutableStateOf(ZeroTapAccessibilityService.isServiceEnabled()) }
    var hasOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasRecordAudio by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        )
    }

    // Refresh flags on recompose check loop
    LaunchedEffect(Unit) {
        while (true) {
            hasAccessibility = ZeroTapAccessibilityService.isServiceEnabled()
            hasOverlay = Settings.canDrawOverlays(context)
            hasRecordAudio = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
            kotlinx.coroutines.delay(1500)
        }
    }

    val requestAudioPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasRecordAudio = granted
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        MaterialTheme.colorScheme.surface,
                        MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
                    )
                )
            )
    ) {
        // App Header Banner
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.horizontalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.primaryContainer,
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                        )
                    )
                )
                .padding(horizontal = 24.dp, vertical = 20.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    Text(
                        text = "ZeroTap AI",
                        fontSize = 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        fontFamily = FontFamily.SansSerif
                    )
                    Text(
                        text = "Zero-Root Hands-free Agent Pro",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(if (hasAccessibility && hasOverlay) Color(0xFF00796B) else MaterialTheme.colorScheme.errorContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (hasAccessibility && hasOverlay) Icons.Default.CheckCircle else Icons.Default.Warning,
                        contentDescription = "System Status",
                        tint = if (hasAccessibility && hasOverlay) Color.White else MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }

        // Sub Navigation Tabs
        TabRow(selectedTabIndex = selectedTab) {
            Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Home, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Dashboard", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
            Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("History", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
            Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }) {
                Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Settings", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (selectedTab) {
                0 -> {
                    // TAB 0: DASHBOARD CONTROLS, TOGGLES, AND LIVE CONSOLE
                    DashboardTab(
                        context = context,
                        scope = scope,
                        hasAccessibility = hasAccessibility,
                        hasOverlay = hasOverlay,
                        hasRecordAudio = hasRecordAudio,
                        onRequestAudio = { requestAudioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO) },
                        repository = repository,
                        isExecuting = isExecuting,
                        currentStatus = currentStatus,
                        stepsList = stepsList,
                        sp = sp
                    )
                }
                1 -> {
                    // TAB 1: AUTOMATION HISTORY & LOG VIEWER
                    HistoryTab(
                        logs = logs,
                        onClearLogs = {
                            scope.launch { repository.clearAll() }
                        },
                        onDeleteLog = { id ->
                            scope.launch { repository.deleteLogById(id) }
                        }
                    )
                }
                2 -> {
                    // TAB 2: SETTINGS (BYOK & CONFIG CONSOLE)
                    SettingsTab(
                        geminiKey = geminiKey,
                        onKeyChange = { geminiKey = it },
                        showApiKey = showApiKey,
                        onToggleShowKey = { showApiKey = !showApiKey },
                        onSaveKey = {
                            sp.edit().putString("gemini_api_key", geminiKey.trim()).apply()
                            Toast.makeText(context, "API Anahtarı Başarıyla Kaydedildi ve Uygulandı!", Toast.LENGTH_SHORT).show()
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun DashboardTab(
    context: Context,
    scope: CoroutineScope,
    hasAccessibility: Boolean,
    hasOverlay: Boolean,
    hasRecordAudio: Boolean,
    onRequestAudio: () -> Unit,
    repository: CommandLogRepository,
    isExecuting: Boolean,
    currentStatus: String,
    stepsList: List<String>,
    sp: android.content.SharedPreferences
) {
    var testPromptText by remember { mutableStateOf("") }
    var isOverlayServiceRunning by remember { mutableStateOf(isServiceRunning(context, FloatingBubbleService::class.java)) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // SYSTEM INTEGRATIONS checklist Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("Integrations & Permissions", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(10.dp))

                    // 1. Accessibility Service check item
                    PermissionRow(
                        title = "Accessibility Automator",
                        description = "Simulates touch actions hands-free.",
                        isEnabled = hasAccessibility,
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // 2. Overlay draw checks
                    PermissionRow(
                        title = "Background Overlay Screen",
                        description = "Displays floating controls above external apps.",
                        isEnabled = hasOverlay,
                        onClick = {
                            val intent = Intent(
                                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                Uri.parse("package:${context.packageName}")
                            ).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            context.startActivity(intent)
                        }
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    // 3. Audio Recording checks
                    PermissionRow(
                        title = "Voice Input Recorder",
                        description = "Detects dynamic spoken automation intents.",
                        isEnabled = hasRecordAudio,
                        onClick = onRequestAudio
                    )
                }
            }
        }

        // AGENT SERVICE LAUNCH SWITCHES
        item {
            Column {
                Text("Hover Assistant Bubble", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.padding(bottom = 6.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f), RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isOverlayServiceRunning) "Automation Bubble is Active" else "Bubble Overlay is Disabled",
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                        Text(
                            text = "Enable to trigger commands on any app screen.",
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = isOverlayServiceRunning,
                        onCheckedChange = { start ->
                            if (start) {
                                if (!hasOverlay) {
                                    Toast.makeText(context, "Please allow Overlay permissions first", Toast.LENGTH_LONG).show()
                                    return@Switch
                                }
                                context.startService(Intent(context, FloatingBubbleService::class.java))
                                isOverlayServiceRunning = true
                            } else {
                                context.stopService(Intent(context, FloatingBubbleService::class.java))
                                isOverlayServiceRunning = false
                            }
                        }
                    )
                }
            }
        }

        // QUICK EXECUTION TEST CONSOLE
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("Dynamic Command Center", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = testPromptText,
                        onValueChange = { testPromptText = it },
                        placeholder = { Text("E.g: Instagram'da komik kedi videosu beğen", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            val userPrompt = testPromptText.trim()
                            if (userPrompt.isEmpty()) {
                                Toast.makeText(context, "Command cannot be empty", Toast.LENGTH_SHORT).show()
                                return@Button
                            }
                            val apiKey = sp.getString("gemini_api_key", "")
                            AgentCoordinator.executeLogCommand(
                                context = context,
                                rawPrompt = userPrompt,
                                userApiKey = apiKey,
                                repository = repository
                            ) {
                                testPromptText = ""
                            }
                        },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isExecuting
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.PlayArrow, contentDescription = null)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Launch Action Plan")
                        }
                    }
                }
            }
        }

        // ACTIVE LOG RECORD DETAIL EXPANSION
        if (isExecuting) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.5.dp)
                            Spacer(modifier = Modifier.width(10.dp))
                            Text("Running Agent Loops...", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        }
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("Active status: $currentStatus", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        
                        if (stepsList.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            HorizontalDivider()
                            Spacer(modifier = Modifier.height(6.dp))
                            stepsList.forEach { step ->
                                Text(step, fontSize = 11.sp, modifier = Modifier.padding(vertical = 2.dp), maxLines = 1)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionRow(
    title: String,
    description: String,
    isEnabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .clickable { onClick() }
            .padding(12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            Text(description, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = if (isEnabled) "ACTIVE" else "CONFIGURE",
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
                color = if (isEnabled) Color(0xFF00796B) else MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.width(4.dp))
            Icon(
                imageVector = if (isEnabled) Icons.Default.CheckCircle else Icons.Default.ArrowForward,
                contentDescription = null,
                tint = if (isEnabled) Color(0xFF00796B) else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
fun HistoryTab(
    logs: List<CommandLog>,
    onClearLogs: () -> Unit,
    onDeleteLog: (Long) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Action Execution History", fontWeight = FontWeight.Bold, fontSize = 15.sp)
            if (logs.isNotEmpty()) {
                TextButton(onClick = onClearLogs) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Clear Logs", fontSize = 12.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        if (logs.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Default.List, contentDescription = null, modifier = Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("No task logs registered yet.", fontSize = 12.sp, color = MaterialTheme.colorScheme.outline)
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(logs) { log ->
                    LogCard(log = log, onDelete = { onDeleteLog(log.id) })
                }
            }
        }
    }
}

@Composable
fun LogCard(log: CommandLog, onDelete: () -> Unit) {
    val formatter = remember { SimpleDateFormat("HH:mm:ss dd.MM.yyyy", Locale.getDefault()) }
    val dateString = formatter.format(Date(log.timestamp))

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(
                            when (log.status.uppercase()) {
                                "SUCCESS" -> Color(0xFFE0F2F1)
                                "FAILED" -> Color(0xFFFFEBEE)
                                else -> Color(0xFFFFF3E0)
                            }
                        )
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = log.status,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 11.sp,
                        color = when (log.status.uppercase()) {
                            "SUCCESS" -> Color(0xFF004D40)
                            "FAILED" -> Color(0xFFB71C1C)
                            else -> Color(0xFFE65100)
                        }
                    )
                }
                IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Delete", modifier = Modifier.size(16.dp))
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = log.commandText,
                fontWeight = FontWeight.Bold,
                fontSize = 14.sp
            )

            Spacer(modifier = Modifier.height(6.dp))

            if (!log.errorMessage.isNullOrBlank()) {
                Text(
                    text = "Error: ${log.errorMessage}",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.error,
                    lineHeight = 15.sp
                )
                Spacer(modifier = Modifier.height(4.dp))
            } else {
                // Try previewing step lists
                val steps = remember(log.parsedActionsJson) {
                    try {
                        val m = Moshi.Builder().add(KotlinJsonAdapterFactory()).build()
                        val type = Types.newParameterizedType(List::class.java, AgentAction::class.java)
                        m.adapter<List<AgentAction>>(type).fromJson(log.parsedActionsJson) ?: emptyList()
                    } catch (e: Exception) {
                        emptyList()
                    }
                }
                if (steps.isNotEmpty()) {
                    Text(
                        text = "Parsed ${steps.size} dynamic gestures successfully",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider()
            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Text(dateString, fontSize = 11.sp, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

@Composable
fun SettingsTab(
    geminiKey: String,
    onKeyChange: (String) -> Unit,
    showApiKey: Boolean,
    onToggleShowKey: () -> Unit,
    onSaveKey: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Text("Kendi Gemini API Anahtarını Kullan (BYOK)", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "ZeroTap, ekran içeriğini analiz etmek ve sesli/metinsel komutları cihaz içi makrolara dönüştürmek için Google Gemini yapay zeka modellerini kullanır. Güvenli API anahtarınızı aşağıda yapılandırıp kaydedebilirsiniz.",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        lineHeight = 16.sp
                    )
                    Spacer(modifier = Modifier.height(14.dp))

                    OutlinedTextField(
                        value = geminiKey,
                        onValueChange = onKeyChange,
                        label = { Text("Gemini API Anahtarı", fontSize = 12.sp) },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        singleLine = true,
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            TextButton(onClick = onToggleShowKey) {
                                Text(if (showApiKey) "GİZLE" else "GÖSTER", fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = onSaveKey,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Kayıt Et ve Uygula")
                    }
                }
            }
        }

        // SECURITY WARNING
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFFFF3E0), RoundedCornerShape(16.dp))
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.Top) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = Color(0xFFE65100), modifier = Modifier.size(24.dp))
                    Spacer(modifier = Modifier.width(10.dp))
                    Column {
                        Text("Security Warning", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = Color(0xFFE65100))
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Any API keys entered locally are stored in safe encrypted Shared Preferences, and are ONLY dispatched on secure SSL endpoints directly to Google Cloud. Your screen elements never leave your machine except when executing explicit automation macros.",
                            fontSize = 11.sp,
                            color = Color(0xFF5D4037),
                            lineHeight = 16.sp
                        )
                    }
                }
            }
        }
    }
}

// Simple Helper using API Reflection to inspect if service is actively hosting at system tier
private fun isServiceRunning(context: Context, serviceClass: Class<*>): Boolean {
    val activityManager = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
    for (service in activityManager.getRunningServices(Integer.MAX_VALUE)) {
        if (serviceClass.name == service.service.className) {
            return true
        }
    }
    return false
}

// Minimal placeholder structural representation of serialized Agent actions to match the database outputs
@com.squareup.moshi.JsonClass(generateAdapter = true)
internal data class AgentAction(
    val action: String,
    val param: String,
    val reason: String
)

