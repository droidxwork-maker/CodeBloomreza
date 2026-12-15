package com.example.ui.screens

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.localization.AppLanguage
import com.example.localization.LocalAppStrings
import com.example.permission.CapabilityPermissionStatus
import com.example.ui.components.rememberFullStorageAccessLauncher
import com.example.ui.theme.LocalAgentColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    currentLanguage: AppLanguage,
    capabilities: List<CapabilityPermissionStatus>,
    allPermissionsGranted: Boolean,
    missingRuntimePermissions: List<String>,
    isPermissionGateOnly: Boolean = false,
    onSelectLanguage: (AppLanguage) -> Unit,
    onBuildAllFilesAccessIntent: () -> Intent,
    onBuildAppSettingsIntent: () -> Intent,
    onPermissionResult: () -> Unit,
    onContinue: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var hasAttemptedRuntimeGrant by rememberSaveable { mutableStateOf(false) }

    val launchFullStorageAccess = rememberFullStorageAccessLauncher(
        buildIntent = onBuildAllFilesAccessIntent,
        onPermissionResult = onPermissionResult
    )

    val runtimePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        hasAttemptedRuntimeGrant = true
        onPermissionResult()
    }

    val appSettingsLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onPermissionResult()
    }

    val grantedCount = capabilities.count { it.isGranted }
    val totalCount = capabilities.size.coerceAtLeast(1)
    val needsFullStorage = capabilities.any { it.id == "full_storage" && !it.isGranted }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isCompactPhone = maxWidth < 360.dp
        val pad = if (isCompactPhone) 14.dp else 22.dp

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(pad),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 720.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (!isPermissionGateOnly) {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.AutoAwesome,
                                    contentDescription = strings.appName,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(30.dp)
                                )
                                Spacer(Modifier.width(10.dp))
                                Text(
                                    text = strings.onboardingTitle,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            Text(
                                text = strings.onboardingSubtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = strings.developerAttribution,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Text(
                        text = strings.appLanguage,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = currentLanguage == lang,
                                onClick = { onSelectLanguage(lang) },
                                label = { Text(if (lang == AppLanguage.SYSTEM_DEFAULT) strings.systemDefault else lang.nativeLabel) },
                                modifier = Modifier.testTag("onboarding_lang_${lang.name.lowercase()}")
                            )
                        }
                    }
                }

                // Mandatory All-Permissions Readiness Gate Banner
                val bannerColor = if (allPermissionsGranted) {
                    agentColors.verified.copy(alpha = 0.12f)
                } else {
                    agentColors.warning.copy(alpha = 0.12f)
                }
                val bannerBorder = if (allPermissionsGranted) {
                    agentColors.verified.copy(alpha = 0.5f)
                } else {
                    agentColors.warning.copy(alpha = 0.5f)
                }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = bannerColor,
                    border = BorderStroke(1.dp, bannerBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mandatory_permissions_banner")
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = if (allPermissionsGranted) Icons.Default.CheckCircle else Icons.Default.Shield,
                                contentDescription = strings.mandatoryPermissionsTitle,
                                tint = if (allPermissionsGranted) agentColors.verified else agentColors.warning
                            )
                            Text(
                                text = strings.mandatoryPermissionsTitle,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "$grantedCount / $totalCount ${strings.permissionsProgressLabel}",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (allPermissionsGranted) agentColors.verified else agentColors.warning
                            )
                        }

                        LinearProgressIndicator(
                            progress = { grantedCount.toFloat() / totalCount.toFloat() },
                            color = if (allPermissionsGranted) agentColors.verified else agentColors.warning,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                        )

                        if (!allPermissionsGranted) {
                            Text(
                                text = strings.allPermissionsRequiredBanner,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (missingRuntimePermissions.isNotEmpty()) {
                                    Button(
                                        onClick = {
                                            hasAttemptedRuntimeGrant = true
                                            runtimePermissionLauncher.launch(missingRuntimePermissions.toTypedArray())
                                        },
                                        modifier = Modifier.testTag("onboarding_grant_all_button")
                                    ) {
                                        Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.grantAllPermissions)
                                    }
                                }
                                if (needsFullStorage) {
                                    FilledTonalButton(
                                        onClick = launchFullStorageAccess,
                                        modifier = Modifier.testTag("onboarding_grant_all_storage_button")
                                    ) {
                                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.grantFolderAccess)
                                    }
                                }
                                if (hasAttemptedRuntimeGrant && missingRuntimePermissions.isNotEmpty()) {
                                    OutlinedButton(
                                        onClick = { appSettingsLauncher.launch(onBuildAppSettingsIntent()) },
                                        modifier = Modifier.testTag("onboarding_open_app_settings_button")
                                    ) {
                                        Icon(Icons.Default.Settings, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(strings.openAppSettings)
                                    }
                                }
                            }
                        }
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = strings.capabilityReadiness,
                        style = MaterialTheme.typography.titleMedium
                    )
                }

                capabilities.forEach { cap ->
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        border = BorderStroke(
                            1.dp,
                            if (cap.isGranted) agentColors.verified.copy(alpha = 0.45f) else agentColors.warning.copy(alpha = 0.55f)
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(cap.title, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        text = "${strings.essentialPermissions} • ${cap.apiNote}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (cap.isGranted) MaterialTheme.colorScheme.primary else agentColors.warning
                                    )
                                }
                                if (cap.isGranted) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = strings.permissionGranted,
                                        tint = agentColors.verified
                                    )
                                } else {
                                    Icon(
                                        imageVector = Icons.Default.Lock,
                                        contentDescription = strings.permissionNotGranted,
                                        tint = agentColors.warning
                                    )
                                }
                            }
                            Text(
                                text = cap.description,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            if (!cap.isGranted) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (cap.id == "full_storage") {
                                        OutlinedButton(
                                            onClick = launchFullStorageAccess,
                                            modifier = Modifier.testTag("onboarding_grant_saf_button")
                                        ) {
                                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(strings.grantFolderAccess)
                                        }
                                    } else if (cap.allRuntimePermissions.isNotEmpty()) {
                                        OutlinedButton(
                                            onClick = {
                                                hasAttemptedRuntimeGrant = true
                                                runtimePermissionLauncher.launch(cap.allRuntimePermissions.toTypedArray())
                                            },
                                            modifier = Modifier.testTag("onboarding_grant_${cap.id}_button")
                                        ) {
                                            Text(strings.grantPermission)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = onContinue,
                    enabled = allPermissionsGranted,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .testTag("onboarding_get_started_button"),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(
                        imageVector = if (allPermissionsGranted) Icons.Default.CheckCircle else Icons.Default.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (allPermissionsGranted) strings.getStarted else strings.allPermissionsRequiredWarning,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
