package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Animation
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatListNumbered
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Summarize
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TravelExplore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.ai.models.ModelCapabilities
import com.example.ai.providers.ImageServiceProtocolHelpers
import com.example.ai.providers.ImageServiceType
import com.example.data.db.ImageServiceEntity
import com.example.data.db.ProviderConnectionEntity
import com.example.data.db.UsageLedgerEntity
import com.example.localization.AppLanguage
import com.example.localization.BidiUtils
import com.example.localization.LocalAppStrings
import com.example.permission.CapabilityPermissionStatus
import com.example.settings.AgentSettingsState
import com.example.settings.ApprovalMode
import com.example.settings.SettingsPreferencesRepository
import com.example.tool.engine.RiskLevel
import com.example.tool.engine.ToolManifest
import com.example.ui.theme.FontScalePreset
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAgentColors
import com.example.ui.theme.ThemeMode
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AiProvidersSubpage(
    connections: List<ProviderConnectionEntity>,
    providerTestStatus: Map<String, String>,
    imageServices: List<ImageServiceEntity>,
    imageServiceTestStatus: Map<String, String>,
    pollinationsActiveModel: String,
    preferPollinationsDefault: Boolean = false,
    onAddProvider: () -> Unit,
    onEditProvider: (ProviderConnectionEntity) -> Unit,
    onSetDefaultProvider: (String) -> Unit,
    onDeleteProvider: (String) -> Unit,
    onTestProvider: (String) -> Unit,
    onRefreshProviderModels: (String) -> Unit,
    onAddImageService: () -> Unit,
    onEditImageService: (ImageServiceEntity) -> Unit,
    onSetDefaultImageService: (String) -> Unit,
    onDeleteImageService: (String) -> Unit,
    onTestImageService: (String) -> Unit,
    onRefreshImageServiceModels: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = strings.chatProvidersSectionTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface
        )

        Button(
            onClick = onAddProvider,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .testTag("add_provider_button")
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(strings.addProviderConnection, fontWeight = FontWeight.SemiBold)
        }

        connections.forEach { conn ->
            val hasWarning = conn.connectionStatus == "NOT_CONFIGURED" || conn.isFlaggedInvalid
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (conn.isDefault) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.16f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                },
                border = BorderStroke(
                    width = if (conn.isDefault) 1.5.dp else 1.dp,
                    color = if (conn.isDefault) MaterialTheme.colorScheme.primary else agentColors.cardBorder
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SettingsIconBadge(
                            icon = Icons.Default.Hub,
                            tint = if (conn.isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = conn.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (conn.isDefault) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Default",
                                        tint = agentColors.verified,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = conn.baseUrl.ifBlank { conn.providerType },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (hasWarning) agentColors.warning.copy(alpha = 0.16f) else agentColors.verified.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = conn.connectionStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasWarning) agentColors.warning else agentColors.verified,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProviderMetaChip(label = conn.defaultModelId)
                        if (conn.fallbackModelId.isNotBlank()) {
                            ProviderMetaChip(label = "Fallback: ${conn.fallbackModelId}")
                        }
                        ProviderMetaChip(label = conn.maskedApiKey)
                    }

                    providerTestStatus[conn.id]?.let { st ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = st,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.45f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TextButton(onClick = { onTestProvider(conn.id) }) {
                                Text(strings.testConnection)
                            }
                            TextButton(onClick = { onRefreshProviderModels(conn.id) }) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(strings.refreshModels)
                            }
                            if (!conn.isDefault) {
                                TextButton(onClick = { onSetDefaultProvider(conn.id) }) {
                                    Text(strings.setDefaultProvider)
                                }
                            }
                        }
                        IconButton(
                            onClick = { onEditProvider(conn) },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = strings.edit, modifier = Modifier.size(18.dp))
                        }
                        if (connections.size > 1) {
                            IconButton(
                                onClick = { onDeleteProvider(conn.id) },
                                modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = strings.delete,
                                    tint = agentColors.destructive,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            color = agentColors.cardBorder.copy(alpha = 0.7f)
        )

        // Dedicated Image Generation Services Section
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp)
            )
            Text(
                text = strings.imageServicesSectionTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.35f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.28f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = strings.imageServicesOnlyNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.padding(12.dp)
            )
        }

        val hasUsableCustomImage = imageServices.any { svc ->
            val type = runCatching { ImageServiceType.valueOf(svc.serviceType) }.getOrNull()
            type != null && svc.baseUrl.isNotBlank() && (!type.requiresApiKey || svc.encryptedApiKey.isNotBlank())
        }
        val isPollinationsActive = preferPollinationsDefault || !hasUsableCustomImage

        // Pollinations.ai keyless fallback status card
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (isPollinationsActive) {
                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.22f)
            } else {
                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
            },
            border = BorderStroke(
                width = if (isPollinationsActive) 1.5.dp else 1.dp,
                color = if (isPollinationsActive) MaterialTheme.colorScheme.secondary else agentColors.cardBorder
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("pollinations_fallback_card")
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingsIconBadge(
                        icon = Icons.Default.AutoAwesome,
                        tint = if (isPollinationsActive) agentColors.verified else MaterialTheme.colorScheme.secondary
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = strings.imageFallbackActiveTitle,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (isPollinationsActive) {
                                Icon(
                                    imageVector = Icons.Default.CheckCircle,
                                    contentDescription = "Active",
                                    tint = agentColors.verified,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                        Text(
                            text = strings.imageFallbackActiveDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    ProviderMetaChip(label = pollinationsActiveModel)
                    ProviderMetaChip(label = "image.pollinations.ai")
                }
                imageServiceTestStatus[ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID]?.let { st ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = st,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        onClick = { onRefreshImageServiceModels(ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID) },
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(strings.refreshModels)
                    }
                    if (hasUsableCustomImage && !isPollinationsActive) {
                        TextButton(
                            onClick = { onSetDefaultImageService(ImageServiceProtocolHelpers.POLLINATIONS_SERVICE_ID) },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("pollinations_set_default_button")
                        ) {
                            Text(strings.setDefaultProvider)
                        }
                    }
                }
            }
        }

        OutlinedButton(
            onClick = onAddImageService,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 52.dp)
                .testTag("add_image_service_button")
        ) {
            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(strings.addImageService, fontWeight = FontWeight.SemiBold)
        }

        imageServices.forEach { svc ->
            val svcType = runCatching { ImageServiceType.valueOf(svc.serviceType) }.getOrNull()
            val isSvcDefault = svc.isDefault && !isPollinationsActive
            val hasWarning = svc.connectionStatus == "NOT_CONFIGURED" ||
                svc.connectionStatus == "AUTHENTICATION_FAILED" ||
                svc.connectionStatus == "CONFIGURATION_ERROR"
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = if (isSvcDefault) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.2f)
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
                },
                border = BorderStroke(
                    width = if (isSvcDefault) 1.5.dp else 1.dp,
                    color = if (isSvcDefault) MaterialTheme.colorScheme.secondary else agentColors.cardBorder
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("image_service_card_${svc.id}")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        SettingsIconBadge(
                            icon = Icons.Default.Image,
                            tint = if (isSvcDefault) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                        )
                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = svc.displayName,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (isSvcDefault) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Default",
                                        tint = agentColors.verified,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                            Text(
                                text = svc.baseUrl.ifBlank { svcType?.displayName ?: svc.serviceType },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (hasWarning) agentColors.warning.copy(alpha = 0.16f) else agentColors.verified.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = svc.connectionStatus,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (hasWarning) agentColors.warning else agentColors.verified,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ProviderMetaChip(label = svc.defaultModelId)
                        ProviderMetaChip(label = svc.maskedApiKey)
                        svcType?.let { ProviderMetaChip(label = it.displayName) }
                    }

                    imageServiceTestStatus[svc.id]?.let { st ->
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = st,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.45f))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        FlowRow(
                            modifier = Modifier.weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            TextButton(
                                onClick = { onTestImageService(svc.id) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Text(strings.testConnection)
                            }
                            TextButton(
                                onClick = { onRefreshImageServiceModels(svc.id) },
                                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                            ) {
                                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(15.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(strings.refreshModels)
                            }
                            if (!isSvcDefault) {
                                TextButton(
                                    onClick = { onSetDefaultImageService(svc.id) },
                                    modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                                ) {
                                    Text(strings.setDefaultProvider)
                                }
                            }
                        }
                        IconButton(
                            onClick = { onEditImageService(svc) },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Icon(Icons.Default.Edit, contentDescription = strings.edit, modifier = Modifier.size(18.dp))
                        }
                        IconButton(
                            onClick = { onDeleteImageService(svc.id) },
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = strings.delete,
                                tint = agentColors.destructive,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProviderMetaChip(label: String) {
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

@Composable
internal fun AppearanceLanguageSubpage(
    settings: AgentSettingsState,
    onOpenLanguagePicker: () -> Unit,
    onSetThemeMode: (ThemeMode) -> Unit,
    onSetFontScale: (FontScalePreset) -> Unit,
    onSetAnimations: (Boolean) -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val currentLanguageLabel = if (settings.language == AppLanguage.SYSTEM_DEFAULT) {
        "${strings.systemDefault} (${AppLanguage.detectDeviceLanguage().nativeLabel})"
    } else {
        settings.language.nativeLabel
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupContainer(title = strings.appLanguage) {
            SettingsValuePickerRow(
                icon = Icons.Default.Language,
                accent = MaterialTheme.colorScheme.secondary,
                title = strings.appLanguage,
                subtitle = strings.settingsTapToSelect,
                currentValue = currentLanguageLabel,
                testTag = "settings_language_picker_row",
                onClick = onOpenLanguagePicker
            )
        }

        SettingsGroupContainer(title = strings.themeMode) {
            Box(modifier = Modifier.padding(12.dp)) {
                ThemeVisualPickerRow(
                    selectedMode = settings.themeMode,
                    lightLabel = strings.themeLight,
                    darkLabel = strings.themeDark,
                    systemLabel = strings.themeSystem,
                    onSelectMode = onSetThemeMode
                )
            }
        }

        SettingsGroupContainer(title = strings.fontSize) {
            Box(modifier = Modifier.padding(12.dp)) {
                FontScaleSegmentedSection(
                    selectedScale = settings.fontScale,
                    smallLabel = strings.fontSmall,
                    mediumLabel = strings.fontMedium,
                    largeLabel = strings.fontLarge,
                    previewText = strings.settingsFontPreviewSample,
                    onSelectScale = onSetFontScale
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.enableAnimations,
                checked = settings.animationsEnabled,
                onCheckedChange = onSetAnimations,
                icon = Icons.Default.Animation,
                accent = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TokenContextSubpage(
    settings: AgentSettingsState,
    activeCaps: ModelCapabilities,
    tokenValidationError: String?,
    usageLedger: List<UsageLedgerEntity>,
    onSaveTokenLimits: (Int, Int) -> Boolean,
    onClearTokenError: () -> Unit,
    onSetAutoSummarize: (Boolean) -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var inputTokensText by remember(settings.maxInputTokens) { mutableStateOf(settings.maxInputTokens.toString()) }
    var outputTokensText by remember(settings.maxOutputTokens) { mutableStateOf(settings.maxOutputTokens.toString()) }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupContainer(title = strings.contextWindowLabel) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    SettingsIconBadge(icon = Icons.Default.Speed, tint = MaterialTheme.colorScheme.primary)
                    Column(modifier = Modifier.weight(1f)) {
                        Text(activeCaps.displayName, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            text = "${strings.contextWindowLabel}: ${activeCaps.contextWindow} • Max Out: ${activeCaps.maxOutputTokens}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                BoxWithConstraints {
                    val stackFields = maxWidth < 400.dp
                    if (stackFields) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = inputTokensText,
                                onValueChange = {
                                    inputTokensText = it
                                    onClearTokenError()
                                },
                                label = { Text("${strings.maxInputTokens} (${strings.minAllowedPrefix} ${activeCaps.minInputTokens})") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("max_input_tokens_field")
                            )
                            OutlinedTextField(
                                value = outputTokensText,
                                onValueChange = {
                                    outputTokensText = it
                                    onClearTokenError()
                                },
                                label = { Text("${strings.maxOutputTokens} (${strings.minAllowedPrefix} ${activeCaps.minOutputTokens})") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("max_output_tokens_field")
                            )
                        }
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = inputTokensText,
                                onValueChange = {
                                    inputTokensText = it
                                    onClearTokenError()
                                },
                                label = { Text("${strings.maxInputTokens} (${strings.minAllowedPrefix} ${activeCaps.minInputTokens})") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("max_input_tokens_field")
                            )
                            OutlinedTextField(
                                value = outputTokensText,
                                onValueChange = {
                                    outputTokensText = it
                                    onClearTokenError()
                                },
                                label = { Text("${strings.maxOutputTokens} (${strings.minAllowedPrefix} ${activeCaps.minOutputTokens})") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                singleLine = true,
                                modifier = Modifier.weight(1f).testTag("max_output_tokens_field")
                            )
                        }
                    }
                }

                val outputPresets = remember(activeCaps.maxOutputTokens) {
                    listOf(4_096, 8_192, 16_384, 32_768).filter { it <= activeCaps.maxOutputTokens }.ifEmpty {
                        listOf(activeCaps.maxOutputTokens)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = strings.quickTokenPresetsLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        outputPresets.forEach { preset ->
                            val selected = outputTokensText.trim().toIntOrNull() == preset
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    outputTokensText = preset.toString()
                                    onClearTokenError()
                                },
                                label = { Text(preset.toString()) },
                                modifier = Modifier.testTag("output_token_preset_$preset")
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = agentColors.warning.copy(alpha = 0.10f),
                    border = BorderStroke(1.dp, agentColors.warning.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth().testTag("token_heavy_workload_advisory")
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Default.WarningAmber,
                            contentDescription = null,
                            tint = agentColors.warning,
                            modifier = Modifier.size(20.dp)
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = strings.tokenHeavyWorkloadAdvisoryTitle,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = strings.tokenHeavyWorkloadAdvisoryDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                tokenValidationError?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = agentColors.destructive)
                }

                Button(
                    onClick = {
                        val inVal = inputTokensText.toIntOrNull() ?: -1
                        val outVal = outputTokensText.toIntOrNull() ?: -1
                        onSaveTokenLimits(inVal, outVal)
                    },
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("save_token_limits_button")
                ) {
                    Text(strings.save)
                }
            }
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.autoSummarize,
                checked = settings.autoSummarizeLongChats,
                onCheckedChange = onSetAutoSummarize,
                icon = Icons.Default.Summarize,
                accent = MaterialTheme.colorScheme.secondary
            )
        }

        val totalIn = usageLedger.sumOf { it.inputTokens }
        val totalOut = usageLedger.sumOf { it.outputTokens }
        SettingsGroupContainer(title = strings.usageLedgerTitle) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    UsageMetricBox(strings.inputTokensLabel, totalIn.toString(), Modifier.weight(1f))
                    UsageMetricBox(strings.outputTokensLabel, totalOut.toString(), Modifier.weight(1f))
                    UsageMetricBox(strings.totalTokensLabel, (totalIn + totalOut).toString(), Modifier.weight(1f))
                }
                if (usageLedger.isNotEmpty()) {
                    HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.5f))
                    usageLedger.take(8).forEach { entry ->
                        val confBadge = if (entry.usageConfidence == "REPORTED") strings.realUsageBadge else strings.estimatedBadge
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = entry.modelId,
                                style = MaterialTheme.typography.labelMedium.copy(fontFamily = JetBrainsMonoFontFamily),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "${entry.inputTokens}+${entry.outputTokens} • $confBadge",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UsageMetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun AgentMemorySubpage(
    settings: AgentSettingsState,
    allTools: List<ToolManifest> = emptyList(),
    onSetApprovalMode: (ApprovalMode) -> Unit,
    onSetAgentLimits: (Int, Int, Boolean) -> Unit,
    onSetRecoveryPreferences: (Boolean, Boolean) -> Unit,
    onSetLongTermMemory: (Boolean) -> Unit,
    onSetToolTrusted: (String, Boolean) -> Unit = { _, _ -> }
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val configurableTools = remember(allTools) {
        allTools.filter { it.riskLevel != RiskLevel.READ_ONLY && it.riskLevel != RiskLevel.DESTRUCTIVE }
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupContainer(title = strings.approvalModeLabel) {
            val modes = listOf(
                Triple(ApprovalMode.ASK_EVERY_TIME, strings.approvalAskEveryTime, strings.approvalAskEveryTimeDesc),
                Triple(ApprovalMode.TRUSTED_OPERATIONS, strings.approvalTrustedOps, strings.approvalTrustedOpsDesc),
                Triple(ApprovalMode.CUSTOM_POLICY, strings.approvalCustomPolicy, strings.approvalCustomPolicyDesc)
            )
            modes.forEachIndexed { idx, (mode, title, desc) ->
                val selected = settings.approvalMode == mode
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 62.dp)
                        .clickable { onSetApprovalMode(mode) }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("approval_mode_${mode.name.lowercase()}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RadioButton(selected = selected, onClick = { onSetApprovalMode(mode) })
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                        )
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                if (idx < modes.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 56.dp),
                        color = agentColors.cardBorder.copy(alpha = 0.5f)
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = settings.approvalMode == ApprovalMode.CUSTOM_POLICY && configurableTools.isNotEmpty()
        ) {
            SettingsGroupContainer(title = strings.customTrustedToolsTitle) {
                Text(
                    text = strings.customTrustedToolsDesc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                )
                HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.5f))
                configurableTools.forEachIndexed { idx, tool ->
                    val isTrusted = tool.toolId in settings.customTrustedToolIds
                    val riskTint = when (tool.riskLevel) {
                        RiskLevel.LOW_RISK -> agentColors.info
                        RiskLevel.MEDIUM_RISK -> agentColors.warning
                        else -> agentColors.destructive
                    }
                    SettingsPreferenceSwitchRow(
                        title = tool.displayName,
                        subtitle = "${tool.toolId} • ${tool.riskLevel.name}",
                        checked = isTrusted,
                        onCheckedChange = { onSetToolTrusted(tool.toolId, it) },
                        icon = Icons.Default.VerifiedUser,
                        accent = riskTint,
                        switchTestTag = "custom_trusted_tool_${tool.toolId}"
                    )
                    if (idx < configurableTools.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 64.dp),
                            color = agentColors.cardBorder.copy(alpha = 0.5f)
                        )
                    }
                }
            }
        }

        SettingsGroupContainer(title = strings.settingsAgentBehavior) {
            SettingsPreferenceSwitchRow(
                title = strings.parallelExecutionLabel,
                checked = settings.allowParallelSafeTools,
                onCheckedChange = { onSetAgentLimits(settings.maxStepsPerTask, settings.maxRetriesPerStep, it) },
                icon = Icons.Default.Tune,
                accent = MaterialTheme.colorScheme.primary
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.autoResumeNetworkSetting,
                checked = settings.autoResumeOnNetwork,
                onCheckedChange = { onSetRecoveryPreferences(it, settings.autoFailoverModel) },
                icon = Icons.Default.CloudOff,
                accent = MaterialTheme.colorScheme.secondary,
                switchTestTag = "settings_auto_resume_network_switch"
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.autoFailoverModelSetting,
                checked = settings.autoFailoverModel,
                onCheckedChange = { onSetRecoveryPreferences(settings.autoResumeOnNetwork, it) },
                icon = Icons.Default.SwapHoriz,
                accent = agentColors.warning,
                switchTestTag = "settings_auto_failover_model_switch"
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.memoryEnabledLabel,
                checked = settings.longTermMemoryEnabled,
                onCheckedChange = onSetLongTermMemory,
                icon = Icons.Default.Memory,
                accent = agentColors.info
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            var draftMaxSteps by remember(settings.maxStepsPerTask) {
                mutableIntStateOf(
                    settings.maxStepsPerTask.coerceIn(
                        SettingsPreferencesRepository.MIN_STEPS_PER_TASK,
                        SettingsPreferencesRepository.MAX_STEPS_PER_TASK
                    )
                )
            }
            var draftMaxRetries by remember(settings.maxRetriesPerStep) {
                mutableIntStateOf(
                    settings.maxRetriesPerStep.coerceIn(
                        SettingsPreferencesRepository.MIN_RETRIES_PER_STEP,
                        SettingsPreferencesRepository.MAX_RETRIES_PER_STEP
                    )
                )
            }
            AgentLimitControlRow(
                icon = Icons.Default.FormatListNumbered,
                accent = MaterialTheme.colorScheme.primary,
                title = strings.maxStepsPerTask,
                subtitle = strings.maxStepsPerTaskDesc,
                value = draftMaxSteps,
                minValue = SettingsPreferencesRepository.MIN_STEPS_PER_TASK,
                maxValue = SettingsPreferencesRepository.MAX_STEPS_PER_TASK,
                testTagPrefix = "settings_max_steps",
                onValueDraftChange = { draftMaxSteps = it },
                onCommitValue = { committed ->
                    draftMaxSteps = committed
                    onSetAgentLimits(committed, draftMaxRetries, settings.allowParallelSafeTools)
                }
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            AgentLimitControlRow(
                icon = Icons.Default.Refresh,
                accent = agentColors.info,
                title = strings.maxRetriesLabel,
                subtitle = strings.maxRetriesDesc,
                value = draftMaxRetries,
                minValue = SettingsPreferencesRepository.MIN_RETRIES_PER_STEP,
                maxValue = SettingsPreferencesRepository.MAX_RETRIES_PER_STEP,
                testTagPrefix = "settings_max_retries",
                onValueDraftChange = { draftMaxRetries = it },
                onCommitValue = { committed ->
                    draftMaxRetries = committed
                    onSetAgentLimits(draftMaxSteps, committed, settings.allowParallelSafeTools)
                }
            )
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = agentColors.warning.copy(alpha = 0.10f),
                border = BorderStroke(1.dp, agentColors.warning.copy(alpha = 0.45f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("agent_behavior_heavy_advisory")
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = Icons.Default.WarningAmber,
                        contentDescription = null,
                        tint = agentColors.warning,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(
                            text = strings.agentBehaviorHeavyAdvisoryTitle,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = strings.agentBehaviorHeavyAdvisoryDesc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AgentLimitControlRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    subtitle: String,
    value: Int,
    minValue: Int,
    maxValue: Int,
    testTagPrefix: String,
    onValueDraftChange: (Int) -> Unit,
    onCommitValue: (Int) -> Unit
) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val clamped = value.coerceIn(minValue, maxValue)
    val totalSteps = (maxValue - minValue - 1).coerceAtLeast(0)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            SettingsIconBadge(icon = icon, tint = accent)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilledTonalIconButton(
                onClick = {
                    if (clamped > minValue) {
                        onCommitValue(clamped - 1)
                    }
                },
                enabled = clamped > minValue,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = accent
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${testTagPrefix}_minus")
            ) {
                Icon(
                    imageVector = Icons.Default.Remove,
                    contentDescription = "$title -1",
                    modifier = Modifier.size(18.dp)
                )
            }

            Surface(
                shape = RoundedCornerShape(12.dp),
                color = accent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, accent.copy(alpha = 0.35f)),
                modifier = Modifier.testTag("${testTagPrefix}_value")
            ) {
                Text(
                    text = BidiUtils.isolateLtrToken("$clamped", isRtl),
                    style = MaterialTheme.typography.titleSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                    fontWeight = FontWeight.Bold,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                )
            }

            FilledTonalIconButton(
                onClick = {
                    if (clamped < maxValue) {
                        onCommitValue(clamped + 1)
                    }
                },
                enabled = clamped < maxValue,
                colors = IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                    contentColor = accent
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("${testTagPrefix}_plus")
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "$title +1",
                    modifier = Modifier.size(18.dp)
                )
            }

            Spacer(Modifier.width(2.dp))

            Column(modifier = Modifier.weight(1f)) {
                Slider(
                    value = clamped.toFloat(),
                    onValueChange = { raw ->
                        onValueDraftChange(raw.roundToInt().coerceIn(minValue, maxValue))
                    },
                    onValueChangeFinished = {
                        onCommitValue(clamped)
                    },
                    valueRange = minValue.toFloat()..maxValue.toFloat(),
                    steps = totalSteps,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("${testTagPrefix}_slider")
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = BidiUtils.isolateLtrToken("$minValue", isRtl),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = BidiUtils.isolateLtrToken("$maxValue", isRtl),
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = JetBrainsMonoFontFamily),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
internal fun WebResearchSubpage(
    settings: AgentSettingsState,
    onSetGoogleSearchGrounding: (Boolean) -> Unit,
    onSetWebResearchSettings: (Boolean, String, Int) -> Unit,
    onOpenSearchEnginePicker: () -> Unit,
    onOpenMaxResultsPicker: () -> Unit,
    onClearResearchCache: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val engineDisplay = when (settings.preferredSearchEngine) {
        "bing" -> "Bing"
        "google" -> "Google"
        else -> "DuckDuckGo"
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupContainer(title = strings.webSearchGrounding) {
            SettingsPreferenceSwitchRow(
                title = strings.googleSearchGroundingTitle,
                subtitle = strings.googleSearchGroundingDesc,
                checked = settings.googleSearchGroundingEnabled,
                onCheckedChange = onSetGoogleSearchGrounding,
                icon = Icons.Default.Public,
                accent = agentColors.verified,
                switchTestTag = "settings_google_search_grounding_switch"
            )
        }

        SettingsGroupContainer(title = strings.settingsWebResearch) {
            SettingsPreferenceSwitchRow(
                title = strings.webResearchEnabled,
                checked = settings.webResearchEnabled,
                onCheckedChange = {
                    onSetWebResearchSettings(it, settings.preferredSearchEngine, settings.maxSearchResults)
                },
                icon = Icons.Default.TravelExplore,
                accent = MaterialTheme.colorScheme.secondary
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsValuePickerRow(
                icon = Icons.Default.Search,
                accent = MaterialTheme.colorScheme.primary,
                title = strings.searchEngineLabel,
                currentValue = engineDisplay,
                testTag = "settings_search_engine_picker_row",
                onClick = onOpenSearchEnginePicker
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsValuePickerRow(
                icon = Icons.Default.FormatListNumbered,
                accent = agentColors.info,
                title = strings.maxSearchResults,
                currentValue = settings.maxSearchResults.toString(),
                testTag = "settings_max_results_picker_row",
                onClick = onOpenMaxResultsPicker
            )
        }

        OutlinedButton(
            onClick = onClearResearchCache,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
        ) {
            Text(strings.clearResearchCache)
        }
    }
}

@Composable
internal fun ToolsControlSubpage(
    allTools: List<ToolManifest>,
    disabledToolIds: Set<String>,
    approvalMode: ApprovalMode = ApprovalMode.TRUSTED_OPERATIONS,
    customTrustedToolIds: Set<String> = emptySet(),
    onSetToolEnabled: (String, Boolean) -> Unit,
    onSetToolTrusted: (String, Boolean) -> Unit = { _, _ -> }
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var query by remember { mutableStateOf("") }
    val filteredTools = remember(allTools, query) {
        if (query.isBlank()) {
            allTools
        } else {
            allTools.filter {
                it.displayName.contains(query, ignoreCase = true) ||
                    it.toolId.contains(query, ignoreCase = true) ||
                    it.riskLevel.name.contains(query, ignoreCase = true)
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(strings.searchTools) },
            leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        )

        if (filteredTools.isEmpty()) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(30.dp)
                    )
                    Text(
                        text = strings.searchTools,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        } else {
            SettingsGroupContainer {
                filteredTools.forEachIndexed { idx, tool ->
                    val enabled = tool.toolId !in disabledToolIds
                    val riskTint = when (tool.riskLevel) {
                        RiskLevel.READ_ONLY -> agentColors.verified
                        RiskLevel.LOW_RISK -> agentColors.info
                        RiskLevel.MEDIUM_RISK -> agentColors.warning
                        RiskLevel.HIGH_RISK, RiskLevel.DESTRUCTIVE -> agentColors.destructive
                    }
                    val supportsTrustToggle = approvalMode == ApprovalMode.CUSTOM_POLICY &&
                        tool.riskLevel != RiskLevel.READ_ONLY &&
                        tool.riskLevel != RiskLevel.DESTRUCTIVE
                    SettingsPreferenceSwitchRow(
                        title = tool.displayName,
                        subtitle = "${tool.toolId} • ${tool.riskLevel.name}",
                        checked = enabled,
                        onCheckedChange = { onSetToolEnabled(tool.toolId, it) },
                        icon = Icons.Default.Tune,
                        accent = riskTint
                    )
                    if (supportsTrustToggle) {
                        val isTrusted = tool.toolId in customTrustedToolIds
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 64.dp, end = 14.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = isTrusted,
                                onClick = { onSetToolTrusted(tool.toolId, !isTrusted) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.VerifiedUser,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                },
                                label = {
                                    Text(if (isTrusted) strings.trustedBadge else strings.askEveryTimeBadge)
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("tools_control_trust_${tool.toolId}")
                            )
                        }
                    }
                    if (idx < filteredTools.lastIndex) {
                        HorizontalDivider(
                            modifier = Modifier.padding(start = 64.dp),
                            color = agentColors.cardBorder.copy(alpha = 0.5f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PermissionsNotificationsSubpage(
    capabilities: List<CapabilityPermissionStatus>,
    settings: AgentSettingsState,
    onLaunchFullStorageAccess: () -> Unit,
    onRequestRuntimePermissions: (Array<String>) -> Unit,
    onSetNotificationSettings: (Boolean, Boolean, Boolean) -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SettingsGroupContainer(title = strings.settingsPermissionsSecurity) {
            capabilities.forEachIndexed { idx, cap ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 60.dp)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    SettingsIconBadge(
                        icon = Icons.Default.VerifiedUser,
                        tint = if (cap.isGranted) agentColors.verified else agentColors.warning
                    )
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(cap.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium)
                        Text(cap.apiNote, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (cap.id == "full_storage") {
                        TextButton(onClick = onLaunchFullStorageAccess) {
                            Text(if (cap.isGranted) strings.manageStorageAccess else strings.grantFolderAccess)
                        }
                    } else if (cap.isGranted) {
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = agentColors.verified.copy(alpha = 0.15f)
                        ) {
                            Text(
                                text = strings.permissionGranted,
                                style = MaterialTheme.typography.labelSmall,
                                color = agentColors.verified,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                    } else if (cap.allRuntimePermissions.isNotEmpty()) {
                        TextButton(onClick = { onRequestRuntimePermissions(cap.allRuntimePermissions.toTypedArray()) }) {
                            Text(strings.grantPermission)
                        }
                    }
                }
                if (idx < capabilities.lastIndex) {
                    HorizontalDivider(
                        modifier = Modifier.padding(start = 64.dp),
                        color = agentColors.cardBorder.copy(alpha = 0.5f)
                    )
                }
            }
        }

        SettingsGroupContainer(title = strings.settingsNotifications) {
            SettingsPreferenceSwitchRow(
                title = strings.settingsNotificationsTaskComplete,
                checked = settings.notifyTaskComplete,
                onCheckedChange = {
                    onSetNotificationSettings(it, settings.notifyTaskFailed, settings.notifyApprovalNeeded)
                },
                icon = Icons.Default.Notifications,
                accent = agentColors.verified
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.settingsNotificationsTaskFailed,
                checked = settings.notifyTaskFailed,
                onCheckedChange = {
                    onSetNotificationSettings(settings.notifyTaskComplete, it, settings.notifyApprovalNeeded)
                },
                icon = Icons.Default.Notifications,
                accent = agentColors.destructive
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.settingsNotificationsApproval,
                checked = settings.notifyApprovalNeeded,
                onCheckedChange = {
                    onSetNotificationSettings(settings.notifyTaskComplete, settings.notifyTaskFailed, it)
                },
                icon = Icons.Default.Security,
                accent = agentColors.warning
            )
        }
    }
}

@Composable
internal fun AboutAppSubpage() {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    Surface(
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, agentColors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    Brush.linearGradient(
                        listOf(
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f),
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.85f)
                        )
                    )
                )
                .padding(24.dp)
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f))
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = strings.appName,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = strings.appName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = "${strings.versionLabel}: 1.0",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    )
                }
                Text(
                    text = "ساخته شده توسط: رضا زنده‌دل",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.SemiBold
                )
                if (!strings.developerAttribution.contains("رضا زنده‌دل")) {
                    Text(
                        text = strings.developerAttribution,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AppAgentSettingsSubpage(
    settings: AgentSettingsState,
    onSetLimits: (Int, Int, Int, Long) -> Unit,
    onSetTokenLimits: (Int, Int) -> Unit,
    onSetBuildDefaults: (Int, Int, String, String) -> Unit,
    onSetToggles: (Boolean, Boolean, Boolean, Boolean) -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    var inputTokensText by remember(settings.appAgentMaxInputTokens) {
        mutableStateOf(settings.appAgentMaxInputTokens.toString())
    }
    var outputTokensText by remember(settings.appAgentMaxOutputTokens) {
        mutableStateOf(settings.appAgentMaxOutputTokens.toString())
    }
    var minSdkText by remember(settings.appAgentDefaultMinSdk) {
        mutableStateOf(settings.appAgentDefaultMinSdk.toString())
    }
    var targetSdkText by remember(settings.appAgentDefaultTargetSdk) {
        mutableStateOf(settings.appAgentDefaultTargetSdk.toString())
    }

    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        // Isolated Studio note card
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                SettingsIconBadge(icon = Icons.Default.Android, tint = MaterialTheme.colorScheme.primary)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = strings.settingsAppAgentTitle,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = strings.appBuilderTokenNoticeBody,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Execution Limits
        SettingsGroupContainer(title = strings.appBuilderExecutionLimitsTitle) {
            AppAgentStepperRow(
                icon = Icons.Default.FormatListNumbered,
                accent = MaterialTheme.colorScheme.primary,
                title = strings.appBuilderMaxStepsLabel,
                valueText = "${settings.appAgentMaxSteps}",
                canDecrement = settings.appAgentMaxSteps > 20,
                canIncrement = settings.appAgentMaxSteps < 300,
                onDecrement = {
                    onSetLimits(
                        (settings.appAgentMaxSteps - 10).coerceAtLeast(20),
                        settings.appAgentMaxRetries,
                        settings.appAgentMaxBuildFixAttempts,
                        settings.appAgentToolTimeoutMs
                    )
                },
                onIncrement = {
                    onSetLimits(
                        (settings.appAgentMaxSteps + 10).coerceAtMost(300),
                        settings.appAgentMaxRetries,
                        settings.appAgentMaxBuildFixAttempts,
                        settings.appAgentToolTimeoutMs
                    )
                },
                testTagPrefix = "app_agent_steps"
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            AppAgentStepperRow(
                icon = Icons.Default.Refresh,
                accent = agentColors.info,
                title = strings.appBuilderMaxRetriesLabel,
                valueText = "${settings.appAgentMaxRetries}",
                canDecrement = settings.appAgentMaxRetries > 1,
                canIncrement = settings.appAgentMaxRetries < 10,
                onDecrement = {
                    onSetLimits(
                        settings.appAgentMaxSteps,
                        (settings.appAgentMaxRetries - 1).coerceAtLeast(1),
                        settings.appAgentMaxBuildFixAttempts,
                        settings.appAgentToolTimeoutMs
                    )
                },
                onIncrement = {
                    onSetLimits(
                        settings.appAgentMaxSteps,
                        (settings.appAgentMaxRetries + 1).coerceAtMost(10),
                        settings.appAgentMaxBuildFixAttempts,
                        settings.appAgentToolTimeoutMs
                    )
                },
                testTagPrefix = "app_agent_retries"
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            AppAgentStepperRow(
                icon = Icons.Default.Build,
                accent = agentColors.warning,
                title = strings.appBuilderMaxFixAttemptsLabel,
                valueText = "${settings.appAgentMaxBuildFixAttempts}",
                canDecrement = settings.appAgentMaxBuildFixAttempts > 1,
                canIncrement = settings.appAgentMaxBuildFixAttempts < 15,
                onDecrement = {
                    onSetLimits(
                        settings.appAgentMaxSteps,
                        settings.appAgentMaxRetries,
                        (settings.appAgentMaxBuildFixAttempts - 1).coerceAtLeast(1),
                        settings.appAgentToolTimeoutMs
                    )
                },
                onIncrement = {
                    onSetLimits(
                        settings.appAgentMaxSteps,
                        settings.appAgentMaxRetries,
                        (settings.appAgentMaxBuildFixAttempts + 1).coerceAtMost(15),
                        settings.appAgentToolTimeoutMs
                    )
                },
                testTagPrefix = "app_agent_fix_attempts"
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            val currentSec = (settings.appAgentToolTimeoutMs / 1000L).toInt().coerceIn(30, 600)
            AppAgentStepperRow(
                icon = Icons.Default.Timer,
                accent = MaterialTheme.colorScheme.secondary,
                title = strings.appBuilderTimeoutSecLabel,
                valueText = "${currentSec}s",
                canDecrement = currentSec > 30,
                canIncrement = currentSec < 600,
                onDecrement = {
                    onSetLimits(
                        settings.appAgentMaxSteps,
                        settings.appAgentMaxRetries,
                        settings.appAgentMaxBuildFixAttempts,
                        ((currentSec - 30).coerceAtLeast(30) * 1000L)
                    )
                },
                onIncrement = {
                    onSetLimits(
                        settings.appAgentMaxSteps,
                        settings.appAgentMaxRetries,
                        settings.appAgentMaxBuildFixAttempts,
                        ((currentSec + 30).coerceAtMost(600) * 1000L)
                    )
                },
                testTagPrefix = "app_agent_timeout"
            )
        }

        // Dedicated App Agent Token Limits
        SettingsGroupContainer(title = strings.appBuilderTokenLimitsTitle) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = inputTokensText,
                        onValueChange = { inputTokensText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(strings.maxInputTokens) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("app_agent_input_tokens_field")
                    )
                    OutlinedTextField(
                        value = outputTokensText,
                        onValueChange = { outputTokensText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(strings.maxOutputTokens) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("app_agent_output_tokens_field")
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(16384 to 16384, 32768 to 32768, 65536 to 32768).forEach { (inVal, outVal) ->
                        FilterChip(
                            selected = settings.appAgentMaxInputTokens == inVal && settings.appAgentMaxOutputTokens == outVal,
                            onClick = {
                                inputTokensText = inVal.toString()
                                outputTokensText = outVal.toString()
                                onSetTokenLimits(inVal, outVal)
                            },
                            label = { Text("${inVal / 1024}K / ${outVal / 1024}K") }
                        )
                    }
                }
                Button(
                    onClick = {
                        val inTok = inputTokensText.toIntOrNull()?.coerceAtLeast(4096) ?: settings.appAgentMaxInputTokens
                        val outTok = outputTokensText.toIntOrNull()?.coerceAtLeast(4096) ?: settings.appAgentMaxOutputTokens
                        onSetTokenLimits(inTok, outTok)
                    },
                    modifier = Modifier
                        .align(Alignment.End)
                        .testTag("app_agent_save_tokens_button")
                ) {
                    Text(strings.save)
                }
            }
        }

        // Default Android Build Config
        SettingsGroupContainer(title = strings.appBuilderDefaultBuildConfigTitle) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedTextField(
                        value = minSdkText,
                        onValueChange = { minSdkText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(strings.appBuilderMinSdk) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = targetSdkText,
                        onValueChange = { targetSdkText = it.filter { ch -> ch.isDigit() } },
                        label = { Text(strings.appBuilderTargetSdk) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }

                Text(
                    text = strings.appBuilderJavaVersion,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("JAVA_8" to "Java 8", "JAVA_11" to "Java 11", "JAVA_17" to "Java 17").forEach { (key, label) ->
                        FilterChip(
                            selected = settings.appAgentDefaultJavaVersion == key,
                            onClick = {
                                val t = targetSdkText.toIntOrNull()?.coerceIn(24, 36) ?: settings.appAgentDefaultTargetSdk
                                val m = minSdkText.toIntOrNull()?.coerceIn(21, t) ?: settings.appAgentDefaultMinSdk
                                onSetBuildDefaults(
                                    m,
                                    t,
                                    key,
                                    settings.appAgentDefaultBuildVariant
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }

                Text(
                    text = strings.appBuilderBuildVariant,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("DEBUG" to strings.appBuilderDebug, "RELEASE" to strings.appBuilderRelease).forEach { (key, label) ->
                        FilterChip(
                            selected = settings.appAgentDefaultBuildVariant == key,
                            onClick = {
                                val t = targetSdkText.toIntOrNull()?.coerceIn(24, 36) ?: settings.appAgentDefaultTargetSdk
                                val m = minSdkText.toIntOrNull()?.coerceIn(21, t) ?: settings.appAgentDefaultMinSdk
                                onSetBuildDefaults(
                                    m,
                                    t,
                                    settings.appAgentDefaultJavaVersion,
                                    key
                                )
                            },
                            label = { Text(label) }
                        )
                    }
                }

                Button(
                    onClick = {
                        val minVal = minSdkText.toIntOrNull()?.coerceIn(21, 36) ?: settings.appAgentDefaultMinSdk
                        val targetVal = targetSdkText.toIntOrNull()?.coerceIn(minVal.coerceAtLeast(24), 36) ?: settings.appAgentDefaultTargetSdk
                        onSetBuildDefaults(
                            minVal,
                            targetVal,
                            settings.appAgentDefaultJavaVersion,
                            settings.appAgentDefaultBuildVariant
                        )
                    },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Text(strings.save)
                }
            }
        }

        // Studio Automation & Isolated Tool Toggles
        SettingsGroupContainer(title = strings.appBuilderTogglesTitle) {
            SettingsPreferenceSwitchRow(
                title = strings.appBuilderAutoBuildAfterEdit,
                checked = settings.appAgentAutoBuildOnFinish,
                onCheckedChange = {
                    onSetToggles(
                        it,
                        settings.appAgentAutoInstallOnSuccess,
                        settings.appAgentTerminalEnabled,
                        settings.appAgentWebSearchEnabled
                    )
                },
                icon = Icons.Default.Build,
                accent = MaterialTheme.colorScheme.primary
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.appBuilderAutoInstallAfterBuild,
                checked = settings.appAgentAutoInstallOnSuccess,
                onCheckedChange = {
                    onSetToggles(
                        settings.appAgentAutoBuildOnFinish,
                        it,
                        settings.appAgentTerminalEnabled,
                        settings.appAgentWebSearchEnabled
                    )
                },
                icon = Icons.Default.Android,
                accent = agentColors.verified
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.appBuilderAllowTerminal,
                checked = settings.appAgentTerminalEnabled,
                onCheckedChange = {
                    onSetToggles(
                        settings.appAgentAutoBuildOnFinish,
                        settings.appAgentAutoInstallOnSuccess,
                        it,
                        settings.appAgentWebSearchEnabled
                    )
                },
                icon = Icons.Default.Terminal,
                accent = agentColors.warning
            )
            HorizontalDivider(
                modifier = Modifier.padding(start = 64.dp),
                color = agentColors.cardBorder.copy(alpha = 0.5f)
            )
            SettingsPreferenceSwitchRow(
                title = strings.appBuilderAllowWebSearch,
                checked = settings.appAgentWebSearchEnabled,
                onCheckedChange = {
                    onSetToggles(
                        settings.appAgentAutoBuildOnFinish,
                        settings.appAgentAutoInstallOnSuccess,
                        settings.appAgentTerminalEnabled,
                        it
                    )
                },
                icon = Icons.Default.TravelExplore,
                accent = agentColors.info
            )
        }
    }
}

@Composable
private fun AppAgentStepperRow(
    icon: ImageVector,
    accent: Color,
    title: String,
    valueText: String,
    canDecrement: Boolean,
    canIncrement: Boolean,
    onDecrement: () -> Unit,
    onIncrement: () -> Unit,
    testTagPrefix: String
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 60.dp)
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        SettingsIconBadge(icon = icon, tint = accent)
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            modifier = Modifier.weight(1f)
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FilledTonalIconButton(
                onClick = onDecrement,
                enabled = canDecrement,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${testTagPrefix}_minus")
            ) {
                Icon(Icons.Default.Remove, contentDescription = null)
            }
            Text(
                text = valueText,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 6.dp)
            )
            FilledTonalIconButton(
                onClick = onIncrement,
                enabled = canIncrement,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("${testTagPrefix}_plus")
            ) {
                Icon(Icons.Default.Add, contentDescription = null)
            }
        }
    }
}

