package com.example.permission

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.data.db.GovernanceDao
import com.example.data.db.GrantedFolderEntity
import com.example.settings.AgentSettingsState
import com.example.settings.ApprovalMode
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolManifest
import kotlinx.coroutines.flow.Flow
import java.util.UUID

data class CapabilityPermissionStatus(
    val id: String,
    val title: String,
    val description: String,
    val isEssential: Boolean,
    val isGranted: Boolean,
    val apiNote: String,
    val runtimePermission: String? = null,
    val runtimePermissions: List<String> = emptyList()
) {
    val allRuntimePermissions: List<String>
        get() = runtimePermissions.ifEmpty { listOfNotNull(runtimePermission) }
}

sealed class PermissionEvaluation {
    data object Allowed : PermissionEvaluation()
    data class NeedsUserApproval(
        val riskLevel: RiskLevel,
        val reason: String
    ) : PermissionEvaluation()
    data class MissingAndroidPermission(
        val missingPermissions: List<String>,
        val requiresSafFolder: Boolean,
        val guidance: String
    ) : PermissionEvaluation()
    data class Blocked(val reason: String) : PermissionEvaluation()
}

class PermissionManager(
    private val context: Context,
    private val governanceDao: GovernanceDao
) {
    val grantedFoldersFlow: Flow<List<GrantedFolderEntity>> = governanceDao.observeGrantedFolders()

    fun androidApiLevel(): Int = Build.VERSION.SDK_INT

    fun hasRuntimePermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
    }

    fun hasAllFilesAccess(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        } else {
            hasRuntimePermission(Manifest.permission.READ_EXTERNAL_STORAGE) &&
                hasRuntimePermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    fun buildAllFilesAccessIntent(): Intent {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val appSpecific = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${context.packageName}")
            )
            if (appSpecific.resolveActivity(context.packageManager) != null) {
                appSpecific
            } else {
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
            }
        } else {
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${context.packageName}")
            )
        }
    }

    fun buildAppDetailsSettingsIntent(): Intent {
        return Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${context.packageName}")
        )
    }

    fun getMissingRuntimePermissions(): List<String> {
        return getCapabilityStatuses()
            .filter { !it.isGranted }
            .flatMap { it.allRuntimePermissions }
            .distinct()
    }

    fun areAllPermissionsGranted(): Boolean {
        return getCapabilityStatuses().all { it.isGranted }
    }

    fun getCapabilityStatuses(): List<CapabilityPermissionStatus> {
        val sdk = Build.VERSION.SDK_INT
        val notifPermission = if (sdk >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.POST_NOTIFICATIONS
        } else null
        val notifGranted = notifPermission == null || hasRuntimePermission(notifPermission)
        val micGranted = hasRuntimePermission(Manifest.permission.RECORD_AUDIO)
        val contactsGranted = hasRuntimePermission(Manifest.permission.READ_CONTACTS)
        val calendarGranted = hasRuntimePermission(Manifest.permission.READ_CALENDAR) &&
            hasRuntimePermission(Manifest.permission.WRITE_CALENDAR)
        val fullStorageGranted = hasAllFilesAccess()

        return listOf(
            CapabilityPermissionStatus(
                id = "ai_core",
                title = "AI Core & Multi-Provider",
                description = "Communicates securely over HTTPS with Gemini & user-configured providers.",
                isEssential = true,
                isGranted = true,
                apiNote = "API $sdk (INTERNET install-time)"
            ),
            CapabilityPermissionStatus(
                id = "web_research",
                title = "WebView Research Browser",
                description = "Searches public web engines via isolated Android WebView without Search API keys.",
                isEssential = true,
                isGranted = true,
                apiNote = "API $sdk (Scoped WebView)"
            ),
            CapabilityPermissionStatus(
                id = "full_storage",
                title = "Full Mobile Storage Access (All Files)",
                description = "Grants direct access to entire device shared storage (Downloads, Documents, Media, Folders) + app workspace.",
                isEssential = true,
                isGranted = fullStorageGranted,
                apiNote = if (sdk >= Build.VERSION_CODES.R) {
                    "Android 11+ MANAGE_EXTERNAL_STORAGE (Required)"
                } else {
                    "Android <=10 External Storage (Required)"
                },
                runtimePermission = if (sdk < Build.VERSION_CODES.R) {
                    Manifest.permission.WRITE_EXTERNAL_STORAGE
                } else null,
                runtimePermissions = if (sdk < Build.VERSION_CODES.R) {
                    listOf(
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                    )
                } else emptyList()
            ),
            CapabilityPermissionStatus(
                id = "contacts",
                title = "Contacts Lookup",
                description = "Required for reading phone contacts when executing contact lookup tools.",
                isEssential = true,
                isGranted = contactsGranted,
                apiNote = "READ_CONTACTS (Required)",
                runtimePermission = Manifest.permission.READ_CONTACTS,
                runtimePermissions = listOf(Manifest.permission.READ_CONTACTS)
            ),
            CapabilityPermissionStatus(
                id = "calendar",
                title = "Calendar Events",
                description = "Required for reading and creating calendar events on your device.",
                isEssential = true,
                isGranted = calendarGranted,
                apiNote = "READ_CALENDAR & WRITE_CALENDAR (Required)",
                runtimePermission = Manifest.permission.READ_CALENDAR,
                runtimePermissions = listOf(
                    Manifest.permission.READ_CALENDAR,
                    Manifest.permission.WRITE_CALENDAR
                )
            ),
            CapabilityPermissionStatus(
                id = "notifications",
                title = "Background Execution & Task Notifications",
                description = "Required for persistent background execution status, task completion alerts, and approval prompts.",
                isEssential = true,
                isGranted = notifGranted,
                apiNote = if (sdk >= 33) "Android 13+ POST_NOTIFICATIONS (Required)" else "Enabled by default (<API 33)",
                runtimePermission = notifPermission,
                runtimePermissions = listOfNotNull(notifPermission)
            ),
            CapabilityPermissionStatus(
                id = "microphone",
                title = "Microphone (Voice & Audio)",
                description = "Required for voice input and audio capabilities.",
                isEssential = true,
                isGranted = micGranted,
                apiNote = "RECORD_AUDIO (Required)",
                runtimePermission = Manifest.permission.RECORD_AUDIO,
                runtimePermissions = listOf(Manifest.permission.RECORD_AUDIO)
            )
        )
    }

    fun hasAnyPersistedFolder(): Boolean {
        return hasAllFilesAccess() || context.contentResolver.persistedUriPermissions.any { it.isReadPermission }
    }

    suspend fun registerPersistedFolder(uri: Uri, displayName: String) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(uri, flags)
        }.onFailure {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        val persisted = context.contentResolver.persistedUriPermissions.firstOrNull { it.uri == uri }
        val canRead = persisted?.isReadPermission ?: true
        val canWrite = persisted?.isWritePermission ?: false
        val entity = GrantedFolderEntity(
            id = UUID.nameUUIDFromBytes(uri.toString().toByteArray()).toString(),
            uriString = uri.toString(),
            displayName = displayName.ifBlank { uri.lastPathSegment ?: "Granted Folder" },
            canRead = canRead,
            canWrite = canWrite,
            grantedAt = System.currentTimeMillis(),
            lastVerifiedAt = System.currentTimeMillis()
        )
        governanceDao.upsertGrantedFolder(entity)
    }

    suspend fun removeGrantedFolder(id: String, uriString: String) {
        runCatching {
            val uri = Uri.parse(uriString)
            context.contentResolver.releasePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        }
        governanceDao.deleteGrantedFolder(id)
    }

    suspend fun refreshPersistedFolders() {
        val activeUris = context.contentResolver.persistedUriPermissions.associateBy { it.uri.toString() }
        val stored = governanceDao.getGrantedFoldersSnapshot()
        stored.forEach { folder ->
            val active = activeUris[folder.uriString]
            if (active == null) {
                governanceDao.upsertGrantedFolder(folder.copy(canRead = false, canWrite = false))
            } else {
                governanceDao.upsertGrantedFolder(
                    folder.copy(
                        canRead = active.isReadPermission,
                        canWrite = active.isWritePermission,
                        lastVerifiedAt = System.currentTimeMillis()
                    )
                )
            }
        }
    }

    suspend fun evaluateToolExecution(
        manifest: ToolManifest,
        settings: AgentSettingsState,
        targetPathOrScope: String = ""
    ): PermissionEvaluation {
        if (manifest.toolId in settings.disabledToolIds) {
            return PermissionEvaluation.Blocked("Tool '${manifest.toolId}' is disabled in Settings -> Tools.")
        }

        val missingAndroid = manifest.requiredAndroidPermissions.filter { perm ->
            if (perm == Manifest.permission.POST_NOTIFICATIONS && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                false
            } else {
                !hasRuntimePermission(perm)
            }
        }
        if (missingAndroid.isNotEmpty()) {
            return PermissionEvaluation.MissingAndroidPermission(
                missingPermissions = missingAndroid,
                requiresSafFolder = false,
                guidance = "Grant ${missingAndroid.joinToString()} in Android permissions to run ${manifest.displayName}."
            )
        }

        if (manifest.requiresSafFolder && targetPathOrScope.startsWith("content://")) {
            val hasUri = context.contentResolver.persistedUriPermissions.any {
                targetPathOrScope.startsWith(it.uri.toString()) || it.uri.toString() == targetPathOrScope
            }
            if (!hasUri) {
                return PermissionEvaluation.MissingAndroidPermission(
                    missingPermissions = emptyList(),
                    requiresSafFolder = true,
                    guidance = "SAF folder access was not granted or was revoked. Select a folder via SAF."
                )
            }
        }

        // Enforce risk-based internal approval policy
        return when (settings.approvalMode) {
            ApprovalMode.ASK_EVERY_TIME -> {
                if (manifest.riskLevel == RiskLevel.READ_ONLY) {
                    PermissionEvaluation.Allowed
                } else {
                    PermissionEvaluation.NeedsUserApproval(
                        riskLevel = manifest.riskLevel,
                        reason = "Approval policy is set to Ask Every Time."
                    )
                }
            }
            ApprovalMode.TRUSTED_OPERATIONS -> {
                if (manifest.riskLevel in setOf(RiskLevel.READ_ONLY, RiskLevel.LOW_RISK)) {
                    PermissionEvaluation.Allowed
                } else {
                    PermissionEvaluation.NeedsUserApproval(
                        riskLevel = manifest.riskLevel,
                        reason = "${manifest.riskLevel.name} operation requires user confirmation."
                    )
                }
            }
            ApprovalMode.CUSTOM_POLICY -> {
                if (manifest.riskLevel == RiskLevel.DESTRUCTIVE || manifest.riskLevel == RiskLevel.HIGH_RISK) {
                    // Destructive/High risk always require explicit confirmation unless explicitly trusted
                    if (manifest.toolId in settings.customTrustedToolIds && manifest.riskLevel != RiskLevel.DESTRUCTIVE) {
                        PermissionEvaluation.Allowed
                    } else {
                        PermissionEvaluation.NeedsUserApproval(
                            riskLevel = manifest.riskLevel,
                            reason = "Custom policy requires approval for ${manifest.riskLevel.name}."
                        )
                    }
                } else if (manifest.riskLevel == RiskLevel.READ_ONLY || manifest.toolId in settings.customTrustedToolIds) {
                    PermissionEvaluation.Allowed
                } else {
                    PermissionEvaluation.NeedsUserApproval(
                        riskLevel = manifest.riskLevel,
                        reason = "Tool not marked trusted in Custom Policy."
                    )
                }
            }
        }
    }
}
