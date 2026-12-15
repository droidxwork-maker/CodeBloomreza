package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.ai.providers.ImageServiceType
import com.example.data.db.ImageServiceEntity
import com.example.localization.LocalAppStrings
import com.example.security.SecurityGuards
import com.example.ui.theme.LocalAgentColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddEditImageServiceDialog(
    initialService: ImageServiceEntity? = null,
    onSave: (
        id: String?,
        type: ImageServiceType,
        displayName: String,
        rawKey: String?,
        baseUrl: String,
        endpointPath: String,
        defaultModelId: String,
        setAsDefault: Boolean
    ) -> Unit,
    onDismiss: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val initialType = remember(initialService?.id) {
        initialService?.serviceType?.let { runCatching { ImageServiceType.valueOf(it) }.getOrNull() }
    }
    var selectedType by remember(initialService?.id) {
        mutableStateOf(initialType ?: ImageServiceType.GEMINI_IMAGE)
    }
    var displayName by remember(initialService?.id) {
        mutableStateOf(initialService?.displayName ?: selectedType.displayName)
    }
    var hasCustomDisplayName by remember(initialService?.id) {
        mutableStateOf(
            initialService != null &&
                initialType != null &&
                initialService.displayName != initialType.displayName
        )
    }
    var rawApiKey by remember(initialService?.id) { mutableStateOf("") }
    var baseUrl by remember(initialService?.id) {
        mutableStateOf(initialService?.baseUrl ?: selectedType.defaultBaseUrl)
    }
    var endpointPath by remember(initialService?.id) {
        mutableStateOf(initialService?.customEndpointPath?.ifBlank { selectedType.defaultEndpointPath } ?: selectedType.defaultEndpointPath)
    }
    var defaultModel by remember(initialService?.id) {
        mutableStateOf(
            initialService?.defaultModelId?.ifBlank { selectedType.defaultModels.firstOrNull().orEmpty() }
                ?: if (selectedType == ImageServiceType.CUSTOM_IMAGE_API) "" else selectedType.defaultModels.first()
        )
    }
    var setAsDefault by remember(initialService?.id) {
        mutableStateOf(initialService?.isDefault ?: true)
    }
    var validationError by remember(initialService?.id) { mutableStateOf<String?>(null) }

    val ltrTextStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(if (initialService != null) strings.editImageService else strings.addImageService)
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Image,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = strings.imageServicesOnlyNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                }

                Text(
                    text = strings.imageServiceTypeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ImageServiceType.entries.forEach { svcType ->
                        FilterChip(
                            selected = selectedType == svcType,
                            onClick = {
                                if (svcType != selectedType) {
                                    val prevType = selectedType
                                    selectedType = svcType
                                    validationError = null
                                    if (!hasCustomDisplayName ||
                                        displayName.isBlank() ||
                                        displayName == prevType.displayName ||
                                        displayName == initialService?.displayName
                                    ) {
                                        displayName = if (svcType == initialType && initialService != null) {
                                            initialService.displayName
                                        } else {
                                            svcType.displayName
                                        }
                                    }
                                    baseUrl = if (svcType == initialType && initialService != null) {
                                        initialService.baseUrl
                                    } else {
                                        svcType.defaultBaseUrl
                                    }
                                    endpointPath = if (svcType == initialType && initialService != null) {
                                        initialService.customEndpointPath.ifBlank { svcType.defaultEndpointPath }
                                    } else {
                                        svcType.defaultEndpointPath
                                    }
                                    defaultModel = if (svcType == initialType && initialService != null) {
                                        initialService.defaultModelId
                                    } else if (svcType == ImageServiceType.CUSTOM_IMAGE_API) {
                                        ""
                                    } else {
                                        svcType.defaultModels.first()
                                    }
                                }
                            },
                            label = { Text(svcType.displayName, style = MaterialTheme.typography.labelSmall) },
                            modifier = Modifier.testTag("image_service_type_${svcType.name.lowercase()}")
                        )
                    }
                }

                OutlinedTextField(
                    value = displayName,
                    onValueChange = {
                        displayName = it
                        hasCustomDisplayName = it.isNotBlank() &&
                            it != selectedType.displayName &&
                            it != initialService?.displayName
                    },
                    label = { Text(strings.connectionName) },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("image_service_name_input")
                )

                val apiKeyHint = if (selectedType == initialType) {
                    initialService?.maskedApiKey?.takeIf { it.isNotBlank() }
                        ?: if (selectedType.requiresApiKey) strings.providerNotConfigured else strings.optionalBadge
                } else {
                    if (selectedType.requiresApiKey) strings.providerNotConfigured else strings.optionalBadge
                }
                val apiKeyLabelText = if (selectedType.requiresApiKey) {
                    "${strings.apiKeyLabel} ($apiKeyHint)"
                } else {
                    "${strings.apiKeyOptionalLabel} ($apiKeyHint)"
                }
                OutlinedTextField(
                    value = rawApiKey,
                    onValueChange = { rawApiKey = it },
                    label = { Text(apiKeyLabelText) },
                    textStyle = ltrTextStyle,
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("image_service_api_key_input")
                )

                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = {
                        baseUrl = it
                        validationError = null
                    },
                    label = { Text(strings.baseUrlLabel) },
                    placeholder = if (selectedType == ImageServiceType.CUSTOM_IMAGE_API) {
                        { Text("https://api.example.com/v1") }
                    } else null,
                    textStyle = ltrTextStyle,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("image_service_base_url_input")
                )

                if (selectedType != ImageServiceType.GEMINI_IMAGE) {
                    OutlinedTextField(
                        value = endpointPath,
                        onValueChange = { endpointPath = it },
                        label = { Text(strings.endpointPathLabel) },
                        textStyle = ltrTextStyle,
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("image_service_endpoint_input")
                    )
                }

                if (selectedType != ImageServiceType.CUSTOM_IMAGE_API && selectedType.defaultModels.isNotEmpty()) {
                    Text(
                        text = strings.defaultModelLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        selectedType.defaultModels.forEach { presetModel ->
                            FilterChip(
                                selected = defaultModel == presetModel,
                                onClick = {
                                    defaultModel = presetModel
                                    validationError = null
                                },
                                label = { Text(presetModel, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                }

                OutlinedTextField(
                    value = defaultModel,
                    onValueChange = {
                        defaultModel = it
                        validationError = null
                    },
                    label = { Text(strings.defaultModelLabel) },
                    placeholder = if (selectedType == ImageServiceType.CUSTOM_IMAGE_API) {
                        { Text("e.g. flux, sdxl, gpt-image-1") }
                    } else null,
                    textStyle = ltrTextStyle,
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("image_service_model_input")
                )

                validationError?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = agentColors.destructive,
                        modifier = Modifier.testTag("image_service_validation_error")
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .clickable { setAsDefault = !setAsDefault }
                ) {
                    Checkbox(checked = setAsDefault, onCheckedChange = { setAsDefault = it })
                    Text(strings.setDefaultProvider, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmedUrl = baseUrl.trim().ifBlank { selectedType.defaultBaseUrl }
                    val allowHttp = selectedType == ImageServiceType.CUSTOM_IMAGE_API
                    if (trimmedUrl.isBlank() ||
                        SecurityGuards.validateWebUrl(trimmedUrl, allowHttpForCustomApi = allowHttp) is SecurityGuards.UrlValidationResult.Invalid
                    ) {
                        validationError = strings.customBaseUrlRequiredError
                        return@Button
                    }
                    val trimmedModel = defaultModel.trim()
                    if (selectedType == ImageServiceType.CUSTOM_IMAGE_API && trimmedModel.isBlank()) {
                        validationError = strings.modelIdRequiredError
                        return@Button
                    }
                    onSave(
                        initialService?.id,
                        selectedType,
                        displayName.trim().ifBlank { selectedType.displayName },
                        rawApiKey.ifBlank { null },
                        trimmedUrl,
                        endpointPath.trim().ifBlank { selectedType.defaultEndpointPath },
                        trimmedModel.ifBlank { selectedType.defaultModels.first() },
                        setAsDefault
                    )
                    onDismiss()
                },
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("save_image_service_button")
            ) {
                Text(strings.save)
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            ) {
                Text(strings.cancel)
            }
        }
    )
}
