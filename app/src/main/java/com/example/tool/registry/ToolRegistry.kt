package com.example.tool.registry

import android.content.Context
import com.example.ai.models.UnifiedToolSchema
import com.example.planning.LazyToolDiscovery
import com.example.planning.ToolCatalogEntry
import com.example.ai.providers.AudioGenerationService
import com.example.ai.providers.ImageGenerationRepository
import com.example.ai.providers.ProviderRepository
import com.example.data.db.ConversationDao
import com.example.data.db.GovernanceDao
import com.example.data.db.MemoryDao
import com.example.data.db.TaskDao
import com.example.file.CodingProjectRepository
import com.example.file.FileAccessRepository
import com.example.permission.PermissionManager
import com.example.research.WebViewResearchEngine
import com.example.settings.SettingsPreferencesRepository
import com.example.tool.engine.AgentTool
import com.example.tool.engine.ToolLifecycleStatus
import com.example.tool.engine.ToolManifest
import com.example.appagent.AppAgentProjectManager
import com.example.tool.impl.ACCESSIBILITY_SCOPED_TOOL_IDS
import com.example.tool.impl.APP_AGENT_ALLOWED_TOOL_IDS
import com.example.tool.impl.APP_AGENT_ONLY_TOOL_IDS
import com.example.tool.impl.APP_AGENT_WEB_TOOL_IDS
import com.example.tool.impl.AgentTerminalEngine
import com.example.tool.impl.CODING_STUDIO_SCOPED_TOOL_IDS
import com.example.tool.impl.GroundedSearchExecutor
import com.example.tool.impl.buildAppAgentTools
import com.example.tool.impl.buildCodingProjectTools
import com.example.tool.impl.buildCompanionActionTools
import com.example.tool.impl.buildDeviceAppIntegrationTools
import com.example.tool.impl.buildDeviceNetworkCalcTools
import com.example.tool.impl.buildFileAndArchiveTools
import com.example.tool.impl.buildMediaDocMemoryScheduleTools
import com.example.tool.impl.buildNetworkAndAiTools
import com.example.tool.impl.buildScreenAgentTools
import com.example.tool.impl.buildTerminalTools
import com.example.tool.impl.buildWebResearchTools

class ToolRegistry(
    appContext: Context,
    fileRepo: FileAccessRepository,
    webEngine: WebViewResearchEngine,
    permissionManager: PermissionManager,
    settingsRepo: SettingsPreferencesRepository,
    memoryDao: MemoryDao,
    conversationDao: ConversationDao,
    governanceDao: GovernanceDao,
    audioService: AudioGenerationService,
    groundedSearchExecutor: GroundedSearchExecutor? = null,
    taskDao: TaskDao? = null,
    val codingProjectRepo: CodingProjectRepository = CodingProjectRepository(fileRepo),
    val terminalEngine: AgentTerminalEngine = AgentTerminalEngine(fileRepo, appContext),
    providerRepository: ProviderRepository? = null,
    imageGenRepository: ImageGenerationRepository? = null,
    val appAgentProjectManager: AppAgentProjectManager = AppAgentProjectManager(appContext, codingProjectRepo, terminalEngine)
) {
    private val toolsMap: LinkedHashMap<String, AgentTool> = linkedMapOf()

    init {
        val all = buildList {
            addAll(buildCodingProjectTools(codingProjectRepo))
            addAll(buildAppAgentTools(appAgentProjectManager))
            addAll(buildFileAndArchiveTools(fileRepo, taskDao))
            addAll(buildWebResearchTools(webEngine, settingsRepo, groundedSearchExecutor))
            addAll(buildDeviceNetworkCalcTools(appContext, permissionManager, fileRepo))
            addAll(buildDeviceAppIntegrationTools(appContext, fileRepo))
            addAll(buildCompanionActionTools(appContext, fileRepo, governanceDao))
            addAll(buildNetworkAndAiTools(fileRepo, providerRepository, imageGenRepository))
            addAll(buildTerminalTools(terminalEngine, fileRepo))
            addAll(buildScreenAgentTools())
            addAll(
                buildMediaDocMemoryScheduleTools(
                    appContext = appContext,
                    fileRepo = fileRepo,
                    memoryDao = memoryDao,
                    conversationDao = conversationDao,
                    governanceDao = governanceDao,
                    audioService = audioService,
                    toolCatalogProvider = { getAllManifests() }
                )
            )
        }
        all.forEach { tool ->
            toolsMap[tool.manifest.toolId] = tool
        }
    }

    fun getAllManifests(includeAppAgent: Boolean = false): List<ToolManifest> =
        toolsMap.values
            .map { it.manifest }
            .filter { includeAppAgent || it.toolId !in APP_AGENT_ONLY_TOOL_IDS }

    fun getTool(toolId: String): AgentTool? = toolsMap[toolId]

    fun getCallableTools(
        disabledToolIds: Set<String>,
        includeCodingStudioTools: Boolean = false,
        includeAccessibilityTools: Boolean = false,
        isAppAgentMode: Boolean = false,
        appAgentTerminalEnabled: Boolean = true,
        appAgentWebSearchEnabled: Boolean = true
    ): List<AgentTool> {
        return toolsMap.values.filter { tool ->
            val id = tool.manifest.toolId
            val st = tool.manifest.lifecycleStatus
            val activeLifecycle = (st == ToolLifecycleStatus.ACTIVE || st == ToolLifecycleStatus.BETA)
            val enabledByUser = id !in disabledToolIds
            if (isAppAgentMode) {
                val allowed = id in APP_AGENT_ALLOWED_TOOL_IDS
                val terminalOk = appAgentTerminalEnabled || id != "terminal_exec"
                val webOk = appAgentWebSearchEnabled || id !in APP_AGENT_WEB_TOOL_IDS
                val studioVisible = includeCodingStudioTools || id !in CODING_STUDIO_SCOPED_TOOL_IDS
                activeLifecycle && enabledByUser && allowed && terminalOk && webOk && studioVisible
            } else {
                val nonAppAgentOnly = id !in APP_AGENT_ONLY_TOOL_IDS
                val studioVisible = includeCodingStudioTools || id !in CODING_STUDIO_SCOPED_TOOL_IDS
                val accessibilityVisible = includeAccessibilityTools || id !in ACCESSIBILITY_SCOPED_TOOL_IDS
                activeLifecycle && enabledByUser && nonAppAgentOnly && studioVisible && accessibilityVisible
            }
        }
    }

    fun toUnifiedSchemas(
        disabledToolIds: Set<String>,
        includeCodingStudioTools: Boolean = false,
        includeAccessibilityTools: Boolean = false,
        isAppAgentMode: Boolean = false,
        appAgentTerminalEnabled: Boolean = true,
        appAgentWebSearchEnabled: Boolean = true
    ): List<UnifiedToolSchema> {
        return getCallableTools(
            disabledToolIds = disabledToolIds,
            includeCodingStudioTools = includeCodingStudioTools,
            includeAccessibilityTools = includeAccessibilityTools,
            isAppAgentMode = isAppAgentMode,
            appAgentTerminalEnabled = appAgentTerminalEnabled,
            appAgentWebSearchEnabled = appAgentWebSearchEnabled
        ).map { tool ->
            UnifiedToolSchema(
                toolId = tool.manifest.toolId,
                description = tool.manifest.description,
                parametersJsonSchema = tool.manifest.inputSchema
            )
        }
    }

    fun toCatalogEntries(
        disabledToolIds: Set<String>,
        includeCodingStudioTools: Boolean = false,
        includeGoogleSearch: Boolean = true,
        includeAccessibilityTools: Boolean = false,
        isAppAgentMode: Boolean = false,
        appAgentTerminalEnabled: Boolean = true,
        appAgentWebSearchEnabled: Boolean = true
    ): List<ToolCatalogEntry> {
        return getCallableTools(
            disabledToolIds = disabledToolIds,
            includeCodingStudioTools = includeCodingStudioTools,
            includeAccessibilityTools = includeAccessibilityTools,
            isAppAgentMode = isAppAgentMode,
            appAgentTerminalEnabled = appAgentTerminalEnabled,
            appAgentWebSearchEnabled = appAgentWebSearchEnabled
        )
            .filter { (!isAppAgentMode && includeGoogleSearch) || it.manifest.toolId != "google_web_search" }
            .map { tool ->
                val m = tool.manifest
                ToolCatalogEntry(
                    toolId = m.toolId,
                    displayName = m.displayName,
                    category = m.category.name,
                    riskLevel = m.riskLevel.name,
                    shortSummary = LazyToolDiscovery.shortSummaryFor(m.toolId, m.description),
                    fullDescription = m.description,
                    parametersSchemaJson = m.inputSchema.toString(),
                    requiredPermissions = m.requiredAndroidPermissions,
                    knownLimitations = m.knownLimitations
                )
            }
    }

    fun getCodingStudioLockedEntries(disabledToolIds: Set<String>): List<ToolCatalogEntry> {
        return toolsMap.values
            .filter { tool ->
                val st = tool.manifest.lifecycleStatus
                val activeLifecycle = (st == ToolLifecycleStatus.ACTIVE || st == ToolLifecycleStatus.BETA)
                activeLifecycle &&
                    tool.manifest.toolId !in disabledToolIds &&
                    tool.manifest.toolId in CODING_STUDIO_SCOPED_TOOL_IDS
            }
            .map { tool ->
                val m = tool.manifest
                ToolCatalogEntry(
                    toolId = m.toolId,
                    displayName = m.displayName,
                    category = m.category.name,
                    riskLevel = m.riskLevel.name,
                    shortSummary = LazyToolDiscovery.shortSummaryFor(m.toolId, m.description),
                    fullDescription = m.description,
                    parametersSchemaJson = m.inputSchema.toString(),
                    requiredPermissions = m.requiredAndroidPermissions,
                    knownLimitations = m.knownLimitations
                )
            }
    }
}
