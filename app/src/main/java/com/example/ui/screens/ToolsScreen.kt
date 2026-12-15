package com.example.ui.screens

import android.content.Intent
import android.os.Environment
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Archive
import com.example.file.CodingProjectSummary
import com.example.data.db.GrantedFolderEntity
import com.example.file.FileReference
import com.example.localization.LocalAppStrings
import com.example.research.ResearchStatus
import com.example.research.SearchResultItem
import com.example.research.WebViewSessionState
import com.example.tool.engine.ToolCategory
import com.example.tool.engine.ToolManifest
import com.example.ui.AudioStudioUiState
import com.example.ui.TerminalStudioUiState
import com.example.ui.components.AgentScrollableTabRow
import com.example.ui.components.AgentTabItem
import com.example.ui.components.rememberFullStorageAccessLauncher
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAgentColors

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun ToolsScreen(
    tools: List<ToolManifest>,
    disabledToolIds: Set<String>,
    hasFullStorageAccess: Boolean,
    deviceRootFolders: List<FileReference>,
    grantedFolders: List<GrantedFolderEntity>,
    codingProjects: List<CodingProjectSummary> = emptyList(),
    codingProjectsRootPath: String = "/storage/emulated/0/MyPersonalAgent/Projects",
    selectedProjectTree: Pair<String, String>? = null,
    webSessionState: WebViewSessionState,
    webTestResults: Pair<ResearchStatus, List<SearchResultItem>>?,
    toolInspectorOutput: String?,
    audioStudioState: AudioStudioUiState,
    terminalStudioState: TerminalStudioUiState = TerminalStudioUiState(),
    onBuildAllFilesAccessIntent: () -> Intent,
    onRefreshCapabilities: () -> Unit,
    onRefreshCodingProjects: () -> Unit = {},
    onInspectProjectTree: (String) -> Unit = {},
    onDismissProjectTree: () -> Unit = {},
    onExportProjectZip: (String) -> Unit = {},
    onRemoveSafFolder: (GrantedFolderEntity) -> Unit,
    onRunToolManually: (toolId: String, jsonArgs: String) -> Unit,
    onRunWebSearchTest: (String) -> Unit,
    onGenerateSpeech: (text: String, useLite: Boolean) -> Unit,
    onPlayAudio: () -> Unit,
    onStopAudio: () -> Unit,
    onRunTerminalCommand: (String) -> Unit = {},
    onClearTerminalConsole: () -> Unit = {},
    onResetTerminalSession: () -> Unit = {},
    onRequestTerminalSuggestions: (String) -> Unit = {},
    onSaveTerminalLog: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var selectedTab by remember { mutableIntStateOf(0) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf<ToolCategory?>(null) }
    var inspectTool by remember { mutableStateOf<ToolManifest?>(null) }

    val launchFullStorageAccess = rememberFullStorageAccessLauncher(
        buildIntent = onBuildAllFilesAccessIntent,
        onPermissionResult = onRefreshCapabilities
    )

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isCompactPhone = maxWidth < 360.dp
        val isTablet = maxWidth >= 600.dp
        val horizontalPad = if (isCompactPhone) 10.dp else 16.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 920.dp)
        ) {
            AgentScrollableTabRow(
                selectedTabIndex = selectedTab,
                tabs = listOf(
                    AgentTabItem(label = strings.toolsTitle),
                    AgentTabItem(label = strings.codingProjectsTitle),
                    AgentTabItem(label = strings.terminalConsoleTitle),
                    AgentTabItem(label = strings.grantedFolders),
                    AgentTabItem(label = strings.webSessionViewer),
                    AgentTabItem(label = strings.audioMusicStudio)
                ),
                onSelectTab = {
                    selectedTab = it
                    if (it == 1) onRefreshCodingProjects()
                }
            )

            when (selectedTab) {
                0 -> {
                    val filtered = remember(tools, searchQuery, selectedCategory) {
                        tools.filter { t ->
                            (selectedCategory == null || t.category == selectedCategory) &&
                                (searchQuery.isBlank() || t.displayName.contains(searchQuery, true) ||
                                    t.toolId.contains(searchQuery, true) || t.description.contains(searchQuery, true))
                        }
                    }
                    val pairedRows = remember(filtered, isTablet) {
                        if (isTablet) filtered.chunked(2) else filtered.map { listOf(it) }
                    }
                    Column(modifier = Modifier.fillMaxSize()) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text(strings.searchTools) },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = horizontalPad, vertical = 8.dp)
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(horizontal = horizontalPad),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = selectedCategory == null,
                                onClick = { selectedCategory = null },
                                label = { Text(strings.allCategories) }
                            )
                            ToolCategory.entries.forEach { cat ->
                                FilterChip(
                                    selected = selectedCategory == cat,
                                    onClick = { selectedCategory = cat },
                                    label = { Text(cat.name) }
                                )
                            }
                        }
                        LazyColumn(
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(pairedRows, key = { row -> row.joinToString("_") { it.toolId } }) { rowItems ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    rowItems.forEach { tool ->
                                        val enabled = tool.toolId !in disabledToolIds
                                        ToolRegistryCard(
                                            tool = tool,
                                            enabled = enabled,
                                            onClick = { inspectTool = tool },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    if (isTablet && rowItems.size == 1) {
                                        Spacer(Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    CodingProjectsTab(
                        projects = codingProjects,
                        rootPath = codingProjectsRootPath,
                        horizontalPad = horizontalPad,
                        onRefresh = onRefreshCodingProjects,
                        onInspectTree = onInspectProjectTree,
                        onExportZip = onExportProjectZip
                    )
                }

                2 -> {
                    TerminalConsoleTab(
                        terminalState = terminalStudioState,
                        hasFullStorageAccess = hasFullStorageAccess,
                        horizontalPad = horizontalPad,
                        onRunCommand = onRunTerminalCommand,
                        onClearConsole = onClearTerminalConsole,
                        onResetSession = onResetTerminalSession,
                        onRequestSuggestions = onRequestTerminalSuggestions,
                        onSaveLog = onSaveTerminalLog
                    )
                }

                3 -> {
                    val rootPath = remember {
                        runCatching { Environment.getExternalStorageDirectory().absolutePath }
                            .getOrDefault("/storage/emulated/0")
                    }
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "full_storage_card") {
                            Card(
                                shape = RoundedCornerShape(14.dp),
                                colors = CardDefaults.cardColors(
                                    containerColor = if (hasFullStorageAccess) {
                                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
                                    } else {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    }
                                ),
                                border = BorderStroke(
                                    1.dp,
                                    if (hasFullStorageAccess) agentColors.verified.copy(alpha = 0.55f) else agentColors.cardBorder
                                ),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(
                                    modifier = Modifier.padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(
                                            imageVector = if (hasFullStorageAccess) Icons.Default.CheckCircle else Icons.Default.FolderOpen,
                                            contentDescription = null,
                                            tint = if (hasFullStorageAccess) agentColors.verified else MaterialTheme.colorScheme.primary
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = if (hasFullStorageAccess) strings.fullStorageEnabledStatus else strings.grantedFolders,
                                            style = MaterialTheme.typography.titleSmall,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = if (hasFullStorageAccess) strings.permissionGranted else strings.permissionNotGranted,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = if (hasFullStorageAccess) agentColors.verified else agentColors.warning
                                        )
                                    }
                                    Text(
                                        text = rootPath,
                                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    Button(
                                        onClick = launchFullStorageAccess,
                                        modifier = Modifier.fillMaxWidth().testTag("grant_saf_folder_button")
                                    ) {
                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text(if (hasFullStorageAccess) strings.manageStorageAccess else strings.grantFolderAccess)
                                    }
                                }
                            }
                        }

                        if (!hasFullStorageAccess) {
                            item(key = "no_folders") {
                                Text(
                                    text = strings.noFoldersGranted,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 6.dp)
                                )
                            }
                        } else if (deviceRootFolders.isNotEmpty()) {
                            items(deviceRootFolders, key = { it.uriOrPath }) { dir ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, agentColors.cardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.FolderOpen,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(dir.displayName, style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                text = "Read: ${dir.canRead} • Write: ${dir.canWrite}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (dir.canRead) agentColors.verified else agentColors.destructive
                                            )
                                            Text(
                                                text = dir.uriOrPath,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        if (grantedFolders.isNotEmpty()) {
                            items(grantedFolders, key = { it.id }) { folder ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    border = BorderStroke(1.dp, agentColors.cardBorder),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(folder.displayName, style = MaterialTheme.typography.titleSmall)
                                            Text(
                                                text = "Read: ${folder.canRead} • Write: ${folder.canWrite}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (folder.canRead) agentColors.verified else agentColors.destructive
                                            )
                                            Text(
                                                text = folder.uriString,
                                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                                color = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                        IconButton(onClick = { onRemoveSafFolder(folder) }) {
                                            Icon(Icons.Default.Delete, contentDescription = strings.delete, tint = agentColors.destructive)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                4 -> {
                    var query by remember { mutableStateOf("") }
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = horizontalPad, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            border = BorderStroke(1.dp, agentColors.cardBorder),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text(strings.webSessionViewer, style = MaterialTheme.typography.titleSmall)
                                }
                                Text("Engine: ${webSessionState.engineId} • Active: ${webSessionState.isActive}")
                                if (webSessionState.currentUrl.isNotBlank()) {
                                    Text(webSessionState.currentUrl, style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily))
                                }
                                webSessionState.lastStatus?.let {
                                    Text("Last Status: ${it.name}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                                }
                                if (webSessionState.isActive) {
                                    LinearProgressIndicator(progress = { webSessionState.progress / 100f }, modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }

                        if (isCompactPhone) {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    label = { Text(strings.searchTools) },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Button(
                                    onClick = { onRunWebSearchTest(query) },
                                    enabled = query.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(strings.runToolTest)
                                }
                            }
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedTextField(
                                    value = query,
                                    onValueChange = { query = it },
                                    label = { Text(strings.searchTools) },
                                    singleLine = true,
                                    modifier = Modifier.weight(1f)
                                )
                                Button(
                                    onClick = { onRunWebSearchTest(query) },
                                    enabled = query.isNotBlank()
                                ) {
                                    Text(strings.runToolTest)
                                }
                            }
                        }

                        webTestResults?.let { (status, items) ->
                            Text("Status: ${status.name} (${items.size})", style = MaterialTheme.typography.labelLarge)
                            items.forEach { r ->
                                Surface(
                                    shape = RoundedCornerShape(10.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(modifier = Modifier.padding(10.dp)) {
                                        Text("${r.rank}. ${r.title}", style = MaterialTheme.typography.titleSmall)
                                        Text(r.destinationUrl, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        if (r.snippet.isNotBlank()) Text(r.snippet, style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }
                    }
                }

                5 -> {
                    var ttsText by remember { mutableStateOf("") }

                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = horizontalPad, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        // TTS Card
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.RecordVoiceOver, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(8.dp))
                                    Text("Text-to-Speech (On-Device)", style = MaterialTheme.typography.titleSmall)
                                }
                                OutlinedTextField(
                                    value = ttsText,
                                    onValueChange = { ttsText = it },
                                    label = { Text(strings.ttsPromptHint) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Text(
                                    text = "Engine: Android TextToSpeech (WAV output)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { onGenerateSpeech(ttsText, false) },
                                    enabled = !audioStudioState.isGeneratingTts && ttsText.isNotBlank(),
                                    modifier = Modifier.fillMaxWidth().testTag("generate_tts_button")
                                ) {
                                    Text(strings.generateSpeech)
                                }
                            }
                        }

                        if (audioStudioState.statusNote != null || audioStudioState.lastAudioPath != null) {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.AudioFile, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(8.dp))
                                        Text(audioStudioState.lastModelUsed.orEmpty(), style = MaterialTheme.typography.titleSmall)
                                    }
                                    audioStudioState.statusNote?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall)
                                    }
                                    if (audioStudioState.lastAudioPath != null) {
                                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Button(onClick = onPlayAudio, enabled = !audioStudioState.isPlaying) {
                                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(strings.playAudio)
                                            }
                                            OutlinedButton(onClick = onStopAudio, enabled = audioStudioState.isPlaying) {
                                                Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(strings.stopAudio)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    inspectTool?.let { tool ->
        var argsJson by remember(tool.toolId) {
            mutableStateOf(
                if (tool.toolId == "terminal_exec") "{\n  \"command\": \"pwd && ls -l\"\n}" else "{}"
            )
        }
        AlertDialog(
            onDismissRequest = { inspectTool = null },
            title = { Text(tool.displayName) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(tool.description, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = "Risk: ${tool.riskLevel.name} • Category: ${tool.category.name}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedTextField(
                        value = argsJson,
                        onValueChange = { argsJson = it },
                        label = { Text("JSON Arguments") },
                        minLines = 2,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (!toolInspectorOutput.isNullOrBlank()) {
                        HorizontalDivider()
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = agentColors.codeBackground,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = toolInspectorOutput,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { onRunToolManually(tool.toolId, argsJson) }) {
                    Text(strings.runToolTest)
                }
            },
            dismissButton = {
                TextButton(onClick = { inspectTool = null }) { Text(strings.close) }
            }
        )
    }

    selectedProjectTree?.let { (projName, treeText) ->
        AlertDialog(
            onDismissRequest = onDismissProjectTree,
            title = { Text("${strings.projectTreePreviewTitle}: $projName") },
            text = {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = agentColors.codeBackground,
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .horizontalScroll(rememberScrollState())
                    ) {
                        Text(
                            text = treeText,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { onExportProjectZip(projName) }) {
                    Text(strings.exportProjectZip)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissProjectTree) {
                    Text(strings.close)
                }
            }
        )
    }
}

@Composable
private fun CodingProjectsTab(
    projects: List<CodingProjectSummary>,
    rootPath: String,
    horizontalPad: androidx.compose.ui.unit.Dp,
    onRefresh: () -> Unit,
    onInspectTree: (String) -> Unit,
    onExportZip: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val clipboard = LocalClipboardManager.current

    LaunchedEffect(Unit) {
        onRefresh()
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "projects_root_header") {
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = strings.codingProjectsRootLabel,
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(onClick = onRefresh, modifier = Modifier.minimumInteractiveComponentSize()) {
                            Icon(Icons.Default.Refresh, contentDescription = strings.refreshModels)
                        }
                        IconButton(
                            onClick = { clipboard.setText(AnnotatedString(rootPath)) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = strings.copy)
                        }
                    }
                    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                        Text(
                            text = rootPath,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        if (projects.isEmpty()) {
            item(key = "no_projects") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    border = BorderStroke(1.dp, agentColors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = strings.noCodingProjectsYet,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
        } else {
            items(projects, key = { it.name }) { proj ->
                Card(
                    onClick = { onInspectTree(proj.name) },
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    border = BorderStroke(1.dp, agentColors.cardBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("coding_project_card_${proj.name}")
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(8.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(proj.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${proj.fileCount} ${strings.projectFilesCountSuffix} • ${formatProjectSize(proj.totalBytes)} • ${proj.detectedStacks.joinToString(", ")}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            IconButton(
                                onClick = { clipboard.setText(AnnotatedString(proj.absolutePath)) },
                                modifier = Modifier.minimumInteractiveComponentSize()
                            ) {
                                Icon(Icons.Default.ContentCopy, contentDescription = strings.copy)
                            }
                        }
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            Text(
                                text = proj.absolutePath,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onInspectTree(proj.name) }) {
                                Text(strings.projectTreePreviewTitle)
                            }
                            Button(onClick = { onExportZip(proj.name) }) {
                                Icon(Icons.Default.Archive, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(strings.exportProjectZip)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun formatProjectSize(bytes: Long): String = when {
    bytes < 1024 -> "$bytes B"
    bytes < 1024 * 1024 -> "${bytes / 1024} KB"
    else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
}

@Composable
private fun ToolRegistryCard(
    tool: ToolManifest,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val agentColors = LocalAgentColors.current
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, agentColors.cardBorder),
        modifier = modifier.testTag("tool_registry_card_${tool.toolId}")
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = tool.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    text = if (enabled) tool.lifecycleStatus.name else "DISABLED",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (enabled) agentColors.verified else agentColors.destructive
                )
            }
            Text(
                text = "${tool.toolId} • ${tool.riskLevel.name}${if (tool.offlineCapable) " • Offline" else ""}",
                style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = tool.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun TerminalConsoleTab(
    terminalState: TerminalStudioUiState,
    hasFullStorageAccess: Boolean,
    horizontalPad: androidx.compose.ui.unit.Dp,
    onRunCommand: (String) -> Unit,
    onClearConsole: () -> Unit,
    onResetSession: () -> Unit,
    onRequestSuggestions: (String) -> Unit,
    onSaveLog: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val clipboard = LocalClipboardManager.current
    val listState = rememberLazyListState()

    var commandField by remember { mutableStateOf(TextFieldValue("")) }
    var historyIndex by remember(terminalState.history) { mutableIntStateOf(-1) }
    var draftBeforeHistory by remember { mutableStateOf("") }

    val presets = remember {
        listOf(
            "pwd && ls -la",
            "tree -L 2",
            "du -h -d 1",
            "sslcheck github.com",
            "nc 1.1.1.1 443",
            "curl -s https://api.github.com/zen",
            "tar -czf backup.tar.gz *.txt",
            "help"
        )
    }

    val quickKeys = remember {
        listOf(
            "~/" to "~/",
            "\$STORAGE/" to "/storage/emulated/0/",
            "|" to " | ",
            "&&" to " && ",
            ">" to " > ",
            ">>" to " >> ",
            "\$( )" to "\$()",
            "curl -L " to "curl -L ",
            "| jq ." to " | jq .",
            "| grep -i " to " | grep -i "
        )
    }

    LaunchedEffect(terminalState.entries.size) {
        if (terminalState.entries.isNotEmpty()) {
            listState.animateScrollToItem(terminalState.entries.lastIndex)
        }
    }

    fun updateFieldAndSuggest(updated: TextFieldValue) {
        commandField = updated
        historyIndex = -1
        onRequestSuggestions(updated.text)
    }

    fun insertSnippetAtCursor(snippet: String) {
        val text = commandField.text
        val start = commandField.selection.min.coerceIn(0, text.length)
        val end = commandField.selection.max.coerceIn(0, text.length)
        val newText = text.substring(0, start) + snippet + text.substring(end)
        val cursorTarget = if (snippet == "\$()") start + 2 else start + snippet.length
        updateFieldAndSuggest(TextFieldValue(newText, TextRange(cursorTarget)))
    }

    fun applyAutocompleteSuggestion(suggestion: String) {
        val text = commandField.text
        val lastSpaceIdx = text.lastIndexOf(' ')
        val prefix = if (lastSpaceIdx >= 0) text.substring(0, lastSpaceIdx + 1) else ""
        val trailing = if (lastSpaceIdx >= 0) text.substring(lastSpaceIdx + 1) else text
        val replacement = if (trailing.contains('/') && !suggestion.contains('/')) {
            val dirPart = trailing.substringBeforeLast('/') + "/"
            dirPart + suggestion
        } else {
            suggestion
        }
        val nextText = prefix + replacement
        updateFieldAndSuggest(TextFieldValue(nextText, TextRange(nextText.length)))
    }

    fun submitCurrentCommand() {
        val toRun = commandField.text
        if (toRun.isBlank() || terminalState.isRunning) return
        commandField = TextFieldValue("")
        historyIndex = -1
        draftBeforeHistory = ""
        onRequestSuggestions("")
        onRunCommand(toRun)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = horizontalPad, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surfaceVariant,
            border = BorderStroke(1.dp, agentColors.cardBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Terminal,
                    contentDescription = strings.terminalConsoleTitle,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "agent-sh : ${terminalState.cwd}",
                        style = MaterialTheme.typography.labelLarge.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = if (hasFullStorageAccess) "~ + /storage/emulated/0/*" else "~ (Workspace sandbox)",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (hasFullStorageAccess) agentColors.verified else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onSaveLog,
                    enabled = terminalState.entries.isNotEmpty(),
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("terminal_save_log_button")
                ) {
                    Icon(Icons.Default.Save, contentDescription = strings.saveTerminalLog)
                }
                IconButton(
                    onClick = onResetSession,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = strings.resetSession)
                }
                IconButton(
                    onClick = onClearConsole,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Icon(Icons.Default.ClearAll, contentDescription = strings.clearMemory)
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            presets.forEach { preset ->
                FilterChip(
                    selected = false,
                    onClick = {
                        updateFieldAndSuggest(TextFieldValue(preset, TextRange(preset.length)))
                    },
                    label = {
                        Text(
                            text = preset,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily)
                        )
                    }
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = agentColors.codeBackground,
            border = BorderStroke(1.dp, agentColors.cardBorder),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                if (terminalState.entries.isEmpty()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text(
                            text = "$ help",
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Run curl (-F multipart / -C resume), wget (-c / -i), nc, sslcheck, ping, dns, tar/gzip, zip/unzip, sed, awk, cut, sort, uniq, tr, diff, tree, du, jq, $(...) substitution, or pipelines directly in the sandbox.",
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(12.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        items(terminalState.entries, key = { it.id }) { entry ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "${entry.cwdBefore} $ ${entry.command}",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = JetBrainsMonoFontFamily,
                                            fontWeight = FontWeight.Bold
                                        ),
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(6.dp),
                                        color = if (entry.exitCode == 0) {
                                            agentColors.verified.copy(alpha = 0.18f)
                                        } else {
                                            agentColors.destructive.copy(alpha = 0.18f)
                                        }
                                    ) {
                                        Text(
                                            text = "exit ${entry.exitCode} • ${entry.durationMs}ms",
                                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = if (entry.exitCode == 0) agentColors.verified else agentColors.destructive,
                                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = {
                                            clipboard.setText(
                                                AnnotatedString(
                                                    buildString {
                                                        appendLine("$ ${entry.command}")
                                                        if (entry.stdout.isNotBlank()) appendLine(entry.stdout)
                                                        if (entry.stderr.isNotBlank()) appendLine(entry.stderr)
                                                    }
                                                )
                                            )
                                        },
                                        modifier = Modifier.size(32.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentCopy,
                                            contentDescription = strings.copy,
                                            modifier = Modifier.size(15.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.horizontalScroll(rememberScrollState())) {
                                    if (entry.stdout.isNotBlank()) {
                                        Text(
                                            text = entry.stdout,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    if (entry.stderr.isNotBlank()) {
                                        Text(
                                            text = entry.stderr,
                                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                                            color = agentColors.destructive
                                        )
                                    }
                                }
                                HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.45f))
                            }
                        }
                    }
                }
            }
        }

        if (terminalState.suggestions.isNotEmpty()) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = strings.terminalSuggestions + ":",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    terminalState.suggestions.forEach { suggestion ->
                        SuggestionChip(
                            onClick = { applyAutocompleteSuggestion(suggestion) },
                            label = {
                                Text(
                                    text = suggestion,
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily)
                                )
                            }
                        )
                    }
                }
            }
        }

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                quickKeys.forEach { (label, snippet) ->
                    Surface(
                        onClick = { insertSnippetAtCursor(snippet) },
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        border = BorderStroke(1.dp, agentColors.cardBorder),
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = {
                    val hist = terminalState.history
                    if (hist.isEmpty()) return@IconButton
                    val nextIdx = if (historyIndex == -1) {
                        draftBeforeHistory = commandField.text
                        hist.lastIndex
                    } else {
                        (historyIndex - 1).coerceAtLeast(0)
                    }
                    historyIndex = nextIdx
                    val cmd = hist[nextIdx]
                    commandField = TextFieldValue(cmd, TextRange(cmd.length))
                    onRequestSuggestions(cmd)
                },
                enabled = terminalState.history.isNotEmpty(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("terminal_history_up_button")
            ) {
                Icon(Icons.Default.KeyboardArrowUp, contentDescription = strings.previousCommand)
            }
            IconButton(
                onClick = {
                    val hist = terminalState.history
                    if (historyIndex < 0) return@IconButton
                    if (historyIndex >= hist.lastIndex) {
                        historyIndex = -1
                        commandField = TextFieldValue(draftBeforeHistory, TextRange(draftBeforeHistory.length))
                        onRequestSuggestions(draftBeforeHistory)
                    } else {
                        val nextIdx = historyIndex + 1
                        historyIndex = nextIdx
                        val cmd = hist[nextIdx]
                        commandField = TextFieldValue(cmd, TextRange(cmd.length))
                        onRequestSuggestions(cmd)
                    }
                },
                enabled = historyIndex >= 0,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("terminal_history_down_button")
            ) {
                Icon(Icons.Default.KeyboardArrowDown, contentDescription = strings.nextCommand)
            }
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                OutlinedTextField(
                    value = commandField,
                    onValueChange = { next -> updateFieldAndSuggest(next) },
                    placeholder = {
                        Text(
                            text = strings.terminalPlaceholder,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitCurrentCommand() }),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("terminal_command_input")
                )
            }
            Button(
                onClick = { submitCurrentCommand() },
                enabled = !terminalState.isRunning && commandField.text.isNotBlank(),
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("terminal_run_button")
            ) {
                if (terminalState.isRunning) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(strings.runCommand)
                }
            }
        }
    }
}
