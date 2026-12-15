package com.example.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.localization.LocalAppStrings
import com.example.security.SecurityGuards
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAgentColors
import com.example.ui.theme.LocalIsDarkTheme
import kotlinx.coroutines.delay

internal enum class TableAlignment {
    START, CENTER, END
}

internal sealed class MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Paragraph(val text: String) : MdBlock()
    data class BulletItem(val text: String, val indent: Int) : MdBlock()
    data class TaskItem(val checked: Boolean, val text: String, val indent: Int) : MdBlock()
    data class NumberedItem(val number: String, val text: String) : MdBlock()
    data class BlockQuote(val text: String) : MdBlock()
    data class CodeBlock(val language: String, val code: String, val isClosed: Boolean) : MdBlock()
    data class TableBlock(
        val headers: List<String>,
        val alignments: List<TableAlignment>,
        val rows: List<List<String>>
    ) : MdBlock()
    data object Divider : MdBlock()
}

@Composable
fun MarkdownRenderer(
    markdown: String,
    modifier: Modifier = Modifier,
    textColor: Color = MaterialTheme.colorScheme.onSurface
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val context = LocalContext.current
    var pendingExternalUrl by remember { mutableStateOf<String?>(null) }
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        blocks.forEach { block ->
            when (block) {
                is MdBlock.Heading -> {
                    val style = when (block.level) {
                        1 -> MaterialTheme.typography.titleLarge
                        2 -> MaterialTheme.typography.titleMedium
                        3 -> MaterialTheme.typography.titleSmall.copy(fontSize = 15.sp)
                        else -> MaterialTheme.typography.titleSmall
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        InlineFormattedText(
                            raw = block.text,
                            style = style.copy(color = textColor, fontWeight = FontWeight.Bold),
                            onLinkClick = { url -> pendingExternalUrl = url }
                        )
                        if (block.level <= 2) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.primary.copy(
                                    alpha = if (block.level == 1) 0.35f else 0.2f
                                )
                            )
                        }
                    }
                }

                is MdBlock.Paragraph -> {
                    InlineFormattedText(
                        raw = block.text,
                        style = MaterialTheme.typography.bodyLarge.copy(color = textColor),
                        onLinkClick = { url -> pendingExternalUrl = url }
                    )
                }

                is MdBlock.BulletItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indent * 14).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = if (block.indent == 0) "•" else "◦",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        InlineFormattedText(
                            raw = block.text,
                            style = MaterialTheme.typography.bodyLarge.copy(color = textColor),
                            onLinkClick = { url -> pendingExternalUrl = url },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdBlock.TaskItem -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = (block.indent * 14).dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = if (block.checked) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                            contentDescription = null,
                            tint = if (block.checked) agentColors.verified else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .padding(top = 3.dp, end = 8.dp)
                                .size(18.dp)
                        )
                        InlineFormattedText(
                            raw = block.text,
                            style = MaterialTheme.typography.bodyLarge.copy(
                                color = if (block.checked) textColor.copy(alpha = 0.72f) else textColor,
                                textDecoration = if (block.checked) TextDecoration.LineThrough else TextDecoration.None
                            ),
                            onLinkClick = { url -> pendingExternalUrl = url },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdBlock.NumberedItem -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.Top
                    ) {
                        Text(
                            text = "${block.number}.",
                            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(end = 8.dp)
                        )
                        InlineFormattedText(
                            raw = block.text,
                            style = MaterialTheme.typography.bodyLarge.copy(color = textColor),
                            onLinkClick = { url -> pendingExternalUrl = url },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdBlock.BlockQuote -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min)
                            .clip(RoundedCornerShape(10.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                            .border(
                                width = 1.dp,
                                color = agentColors.cardBorder.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.5.dp)
                                .fillMaxHeight()
                                .clip(RoundedCornerShape(2.dp))
                                .background(MaterialTheme.colorScheme.primary)
                        )
                        Spacer(Modifier.width(10.dp))
                        InlineFormattedText(
                            raw = block.text,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontStyle = FontStyle.Italic
                            ),
                            onLinkClick = { url -> pendingExternalUrl = url },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                is MdBlock.CodeBlock -> {
                    MarkdownCodeBlockCard(language = block.language, code = block.code)
                }

                is MdBlock.TableBlock -> {
                    MarkdownTableCard(
                        headers = block.headers,
                        alignments = block.alignments,
                        rows = block.rows,
                        onLinkClick = { url -> pendingExternalUrl = url }
                    )
                }

                MdBlock.Divider -> {
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = agentColors.cardBorder.copy(alpha = 0.5f)
                    )
                }
            }
        }
    }

    pendingExternalUrl?.let { rawUrl ->
        val valid = SecurityGuards.validateWebUrl(rawUrl)
        AlertDialog(
            onDismissRequest = { pendingExternalUrl = null },
            title = { Text("Open External Link") },
            text = {
                Text(
                    when (valid) {
                        is SecurityGuards.UrlValidationResult.Valid -> valid.normalizedUrl
                        is SecurityGuards.UrlValidationResult.Invalid -> "Blocked unsafe link: ${valid.reason}"
                    }
                )
            },
            confirmButton = {
                if (valid is SecurityGuards.UrlValidationResult.Valid) {
                    TextButton(onClick = {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(valid.normalizedUrl)))
                        }
                        pendingExternalUrl = null
                    }) {
                        Text(strings.approve)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingExternalUrl = null }) {
                    Text(strings.cancel)
                }
            }
        )
    }
}

@Composable
private fun MarkdownCodeBlockCard(language: String, code: String) {
    val agentColors = LocalAgentColors.current
    val isDark = LocalIsDarkTheme.current
    val clipboard = LocalClipboardManager.current
    val strings = LocalAppStrings.current
    var copied by remember(code) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1800L)
            copied = false
        }
    }

    val headerBg = if (isDark) Color(0xFF161F2C) else Color(0xFFEAF0F6)
    val gutterBg = if (isDark) Color(0xFF101620) else Color(0xFFF1F5F9)
    val langLabel = remember(language) { formatLanguageDisplayName(language) }
    val lines = remember(code) { code.lines() }
    val lineCount = lines.size
    val showLineNumbers = lineCount >= 2

    val copyBg by animateColorAsState(
        targetValue = if (copied) {
            agentColors.verified.copy(alpha = 0.16f)
        } else {
            MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.55f else 0.9f)
        },
        animationSpec = tween(180),
        label = "copy_pill_bg"
    )

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = agentColors.codeBackground,
        border = BorderStroke(1.dp, agentColors.cardBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("markdown_code_block")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Code block header bar: language badge + line count + copy button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Code,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = langLabel,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = JetBrainsMonoFontFamily,
                                    fontWeight = FontWeight.Bold
                                ),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("markdown_code_language")
                            )
                        }
                    }

                    if (lineCount > 1) {
                        Text(
                            text = "$lineCount ln",
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = JetBrainsMonoFontFamily,
                                fontSize = 11.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                        )
                    }
                }

                Surface(
                    onClick = {
                        clipboard.setText(AnnotatedString(code))
                        copied = true
                    },
                    shape = RoundedCornerShape(8.dp),
                    color = copyBg,
                    border = BorderStroke(
                        1.dp,
                        if (copied) agentColors.verified.copy(alpha = 0.55f) else agentColors.cardBorder
                    ),
                    modifier = Modifier
                        .heightIn(min = 32.dp)
                        .testTag("markdown_copy_code_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            imageVector = if (copied) Icons.Default.Check else Icons.Default.ContentCopy,
                            contentDescription = strings.copy,
                            modifier = Modifier.size(14.dp),
                            tint = if (copied) agentColors.verified else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = if (copied) strings.copied else strings.copy,
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = if (copied) agentColors.verified else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.65f))

            // Code body always renders LTR with optional fixed line-number gutter + horizontal scroll
            val scrollState = rememberScrollState()
            val highlighted = remember(code, language, isDark) {
                highlightCode(code, isDark)
            }
            val codeTextStyle = TextStyle(
                fontFamily = JetBrainsMonoFontFamily,
                fontSize = 12.5.sp,
                lineHeight = 19.sp,
                color = if (isDark) Color(0xFFE2E8F0) else Color(0xFF1E293B)
            )

            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min)
                ) {
                    if (showLineNumbers) {
                        val lineNumbersText = remember(lineCount) {
                            (1..lineCount).joinToString("\n")
                        }
                        Box(
                            modifier = Modifier
                                .fillMaxHeight()
                                .background(gutterBg)
                                .padding(horizontal = 8.dp, vertical = 12.dp)
                        ) {
                            Text(
                                text = lineNumbersText,
                                style = codeTextStyle.copy(
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                                    textAlign = TextAlign.End
                                ),
                                softWrap = false
                            )
                        }
                        VerticalDivider(color = agentColors.cardBorder.copy(alpha = 0.4f))
                    }

                    Text(
                        text = highlighted,
                        style = codeTextStyle,
                        softWrap = false,
                        modifier = Modifier
                            .weight(1f)
                            .horizontalScroll(scrollState)
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    alignments: List<TableAlignment>,
    rows: List<List<String>>,
    onLinkClick: (String) -> Unit
) {
    if (headers.isEmpty()) return
    val agentColors = LocalAgentColors.current
    val isDark = LocalIsDarkTheme.current
    val scrollState = rememberScrollState()

    val headerRowBg = MaterialTheme.colorScheme.primaryContainer.copy(alpha = if (isDark) 0.50f else 0.72f)
    val oddRowBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (isDark) 0.45f else 0.55f)
    val evenRowBg = MaterialTheme.colorScheme.surface.copy(alpha = if (isDark) 0.55f else 0.95f)
    val gridLineColor = agentColors.cardBorder.copy(alpha = 0.5f)

    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val availableWidth = maxWidth
        val colWidths = remember(headers, rows, availableWidth) {
            computeTableColumnWidths(headers, rows, availableWidth)
        }
        val totalTableWidth = colWidths.fold(0.dp) { acc, w -> acc + w }

        Surface(
            shape = RoundedCornerShape(14.dp),
            color = evenRowBg,
            border = BorderStroke(1.dp, agentColors.cardBorder),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("markdown_table_card")
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(scrollState)
                ) {
                    // Header row
                    Row(
                        modifier = Modifier
                            .width(totalTableWidth)
                            .height(IntrinsicSize.Min)
                            .background(headerRowBg)
                    ) {
                        headers.forEachIndexed { colIdx, header ->
                            val align = tableAlignmentToTextAlign(alignments.getOrElse(colIdx) { TableAlignment.START })
                            Box(
                                modifier = Modifier
                                    .width(colWidths[colIdx])
                                    .fillMaxHeight()
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = when (align) {
                                    TextAlign.Center -> Alignment.Center
                                    TextAlign.End -> Alignment.CenterEnd
                                    else -> Alignment.CenterStart
                                }
                            ) {
                                InlineFormattedText(
                                    raw = header,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        textAlign = align
                                    ),
                                    onLinkClick = onLinkClick,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                            if (colIdx < headers.lastIndex) {
                                VerticalDivider(color = gridLineColor)
                            }
                        }
                    }

                    // Body rows
                    rows.forEachIndexed { rowIdx, row ->
                        HorizontalDivider(color = gridLineColor)
                        Row(
                            modifier = Modifier
                                .width(totalTableWidth)
                                .height(IntrinsicSize.Min)
                                .background(if (rowIdx % 2 == 1) oddRowBg else evenRowBg)
                        ) {
                            headers.indices.forEach { colIdx ->
                                val align = tableAlignmentToTextAlign(alignments.getOrElse(colIdx) { TableAlignment.START })
                                Box(
                                    modifier = Modifier
                                        .width(colWidths[colIdx])
                                        .fillMaxHeight()
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    contentAlignment = when (align) {
                                        TextAlign.Center -> Alignment.TopCenter
                                        TextAlign.End -> Alignment.TopEnd
                                        else -> Alignment.TopStart
                                    }
                                ) {
                                    InlineFormattedText(
                                        raw = row.getOrNull(colIdx).orEmpty(),
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            color = MaterialTheme.colorScheme.onSurface,
                                            textAlign = align,
                                            lineHeight = 18.sp
                                        ),
                                        onLinkClick = onLinkClick,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                if (colIdx < headers.lastIndex) {
                                    VerticalDivider(color = gridLineColor.copy(alpha = 0.65f))
                                }
                            }
                        }
                    }
                }

                // Scroll discoverability footer bar shown automatically when table exceeds width
                AnimatedVisibility(visible = scrollState.maxValue > 0) {
                    Column {
                        HorizontalDivider(color = gridLineColor)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surfaceVariant.copy(
                                        alpha = if (isDark) 0.55f else 0.7f
                                    )
                                )
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.TableChart,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Text(
                                    text = "${rows.size} × ${headers.size}",
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = JetBrainsMonoFontFamily,
                                        fontSize = 10.5.sp
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                                    contentDescription = null,
                                    tint = if (scrollState.canScrollBackward) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                                    },
                                    modifier = Modifier.size(15.dp)
                                )
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = null,
                                    tint = if (scrollState.canScrollForward) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f)
                                    },
                                    modifier = Modifier.size(15.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

internal fun computeTableColumnWidths(
    headers: List<String>,
    rows: List<List<String>>,
    availableWidth: Dp
): List<Dp> {
    if (headers.isEmpty()) return emptyList()
    val minCol = 88.dp
    val maxCol = 220.dp
    val baseWidths = headers.indices.map { colIdx ->
        val headerLen = stripMarkdownMarkers(headers[colIdx]).length
        val maxCellLen = rows.maxOfOrNull { row ->
            stripMarkdownMarkers(row.getOrNull(colIdx).orEmpty()).length
        } ?: 0
        val longest = maxOf(headerLen, maxCellLen)
        (longest * 7.8f + 28f).dp.coerceIn(minCol, maxCol)
    }

    val naturalSum = baseWidths.fold(0.dp) { acc, w -> acc + w }
    return if (naturalSum < availableWidth && availableWidth > 0.dp) {
        val extraEach = (availableWidth - naturalSum) / headers.size
        baseWidths.map { it + extraEach }
    } else {
        baseWidths
    }
}

private fun stripMarkdownMarkers(raw: String): String {
    return raw
        .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
        .replace("**", "")
        .replace("~~", "")
        .replace("`", "")
        .replace("*", "")
        .trim()
}

private fun tableAlignmentToTextAlign(align: TableAlignment): TextAlign {
    return when (align) {
        TableAlignment.START -> TextAlign.Start
        TableAlignment.CENTER -> TextAlign.Center
        TableAlignment.END -> TextAlign.End
    }
}

@Suppress("DEPRECATION")
@Composable
private fun InlineFormattedText(
    raw: String,
    style: TextStyle,
    onLinkClick: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val linkColor = MaterialTheme.colorScheme.primary
    val codeBg = LocalAgentColors.current.codeBackground
    val inlineCodeTextColor = if (LocalIsDarkTheme.current) Color(0xFF99F6E4) else Color(0xFF0F766E)
    val annotated = remember(raw, linkColor, codeBg, inlineCodeTextColor) {
        parseInlineMarkdown(raw, linkColor, codeBg, inlineCodeTextColor)
    }
    ClickableText(
        text = annotated,
        style = style,
        modifier = modifier,
        onClick = { offset ->
            annotated.getStringAnnotations(tag = "URL", start = offset, end = offset)
                .firstOrNull()?.let { onLinkClick(it.item) }
        }
    )
}

private fun parseInlineMarkdown(
    text: String,
    linkColor: Color,
    codeBg: Color,
    inlineCodeTextColor: Color
): AnnotatedString {
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            when {
                text.startsWith("**", i) -> {
                    val end = text.indexOf("**", i + 2)
                    if (end > i + 2) {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                            append(text.substring(i + 2, end))
                        }
                        i = end + 2
                    } else {
                        append("**")
                        i += 2
                    }
                }
                text.startsWith("~~", i) -> {
                    val end = text.indexOf("~~", i + 2)
                    if (end > i + 2) {
                        withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                            append(text.substring(i + 2, end))
                        }
                        i = end + 2
                    } else {
                        append("~~")
                        i += 2
                    }
                }
                text[i] == '`' -> {
                    val end = text.indexOf('`', i + 1)
                    if (end > i + 1) {
                        withStyle(
                            SpanStyle(
                                fontFamily = JetBrainsMonoFontFamily,
                                background = codeBg,
                                color = inlineCodeTextColor
                            )
                        ) {
                            append(" ${text.substring(i + 1, end)} ")
                        }
                        i = end + 1
                    } else {
                        append('`')
                        i++
                    }
                }
                text[i] == '[' -> {
                    val closeBracket = text.indexOf(']', i + 1)
                    val openParen = if (closeBracket > 0 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') closeBracket + 1 else -1
                    val closeParen = if (openParen > 0) text.indexOf(')', openParen + 1) else -1
                    if (closeBracket > i && openParen > 0 && closeParen > openParen) {
                        val label = text.substring(i + 1, closeBracket)
                        val url = text.substring(openParen + 1, closeParen).trim()
                        pushStringAnnotation(tag = "URL", annotation = url)
                        withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
                            append(label)
                        }
                        pop()
                        i = closeParen + 1
                    } else {
                        append('[')
                        i++
                    }
                }
                text[i] == '*' -> {
                    val end = text.indexOf('*', i + 1)
                    if (end > i + 1) {
                        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) {
                            append(text.substring(i + 1, end))
                        }
                        i = end + 1
                    } else {
                        append('*')
                        i++
                    }
                }
                else -> {
                    append(text[i])
                    i++
                }
            }
        }
    }
}

internal fun formatLanguageDisplayName(rawLang: String): String {
    return when (rawLang.trim().lowercase()) {
        "" -> "CODE"
        "kt", "kotlin" -> "KOTLIN"
        "py", "python" -> "PYTHON"
        "js", "javascript" -> "JAVASCRIPT"
        "ts", "typescript" -> "TYPESCRIPT"
        "tsx" -> "TSX"
        "jsx" -> "JSX"
        "json", "json5" -> "JSON"
        "sh", "bash", "zsh", "shell" -> "SHELL"
        "yml", "yaml" -> "YAML"
        "md", "markdown" -> "MARKDOWN"
        "cs", "csharp" -> "C#"
        "cpp", "c++" -> "C++"
        else -> rawLang.trim().uppercase()
    }
}

private val CODE_KEYWORDS = setOf(
    "fun", "val", "var", "class", "object", "interface", "suspend", "return", "if", "else",
    "when", "for", "while", "do", "break", "continue", "import", "package", "private",
    "public", "protected", "internal", "override", "data", "sealed", "enum", "companion",
    "in", "is", "as", "try", "catch", "finally", "throw", "def", "async", "await",
    "const", "let", "function", "export", "from", "with", "yield", "lambda", "pass",
    "true", "false", "null", "True", "False", "None", "self", "this", "super", "it",
    "fn", "pub", "mut", "struct", "impl", "type", "SELECT", "FROM", "WHERE", "JOIN",
    "INSERT", "INTO", "VALUES", "UPDATE", "SET", "DELETE", "CREATE", "TABLE", "ORDER",
    "GROUP", "BY", "AND", "OR", "NOT"
)

private fun highlightCode(code: String, isDark: Boolean): AnnotatedString {
    val commentColor = if (isDark) Color(0xFF64748B) else Color(0xFF64748B)
    val stringColor = if (isDark) Color(0xFF34D399) else Color(0xFF059669)
    val jsonKeyColor = if (isDark) Color(0xFF7DD3FC) else Color(0xFF0369A1)
    val keywordColor = if (isDark) Color(0xFF38BDF8) else Color(0xFF0284C7)
    val numberColor = if (isDark) Color(0xFFFBBF24) else Color(0xFFD97706)
    val annotationColor = if (isDark) Color(0xFFC084FC) else Color(0xFF7C3AED)
    val typeColor = if (isDark) Color(0xFF2DD4BF) else Color(0xFF0F766E)

    return buildAnnotatedString {
        var i = 0
        val n = code.length
        while (i < n) {
            when {
                // Block comment /* ... */
                code.startsWith("/*", i) -> {
                    val end = code.indexOf("*/", i + 2).let { if (it < 0) n else it + 2 }
                    withStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic)) {
                        append(code.substring(i, end))
                    }
                    i = end
                }
                // Single-line comment //, #, or SQL --
                code.startsWith("//", i) ||
                    code[i] == '#' ||
                    code.startsWith("--", i) -> {
                    val lineEnd = code.indexOf('\n', i).let { if (it < 0) n else it }
                    withStyle(SpanStyle(color = commentColor, fontStyle = FontStyle.Italic)) {
                        append(code.substring(i, lineEnd))
                    }
                    i = lineEnd
                }
                // Quoted strings "...", '...', `...`
                code[i] == '"' || code[i] == '\'' || code[i] == '`' -> {
                    val quote = code[i]
                    var j = i + 1
                    while (j < n && code[j] != '\n') {
                        if (code[j] == '\\' && j + 1 < n) {
                            j += 2
                            continue
                        }
                        if (code[j] == quote) {
                            j++
                            break
                        }
                        j++
                    }
                    val literal = code.substring(i, j)
                    var lookahead = j
                    while (lookahead < n && code[lookahead] == ' ') lookahead++
                    val isJsonKey = quote == '"' && lookahead < n && code[lookahead] == ':'
                    withStyle(SpanStyle(color = if (isJsonKey) jsonKeyColor else stringColor)) {
                        append(literal)
                    }
                    i = j
                }
                // @Annotation
                code[i] == '@' && i + 1 < n && (code[i + 1].isLetter() || code[i + 1] == '_') -> {
                    var j = i + 1
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    withStyle(SpanStyle(color = annotationColor)) {
                        append(code.substring(i, j))
                    }
                    i = j
                }
                // Numeric literal
                code[i].isDigit() -> {
                    var j = i + 1
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '.' || code[j] == '_')) j++
                    withStyle(SpanStyle(color = numberColor)) {
                        append(code.substring(i, j))
                    }
                    i = j
                }
                // Identifiers & keywords
                code[i].isLetter() || code[i] == '_' -> {
                    var j = i + 1
                    while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                    val ident = code.substring(i, j)
                    when {
                        ident in CODE_KEYWORDS -> {
                            withStyle(SpanStyle(color = keywordColor, fontWeight = FontWeight.SemiBold)) {
                                append(ident)
                            }
                        }
                        ident.first().isUpperCase() && ident.any { it.isLowerCase() } -> {
                            withStyle(SpanStyle(color = typeColor)) {
                                append(ident)
                            }
                        }
                        else -> append(ident)
                    }
                    i = j
                }
                else -> {
                    append(code[i])
                    i++
                }
            }
        }
    }
}

internal fun parseMarkdownBlocks(input: String): List<MdBlock> {
    val lines = input.replace("\r\n", "\n").lines()
    val result = mutableListOf<MdBlock>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        val trimmed = line.trim()

        // Code block (supports ``` and ~~~)
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            val fence = if (trimmed.startsWith("```")) "```" else "~~~"
            val lang = trimmed.removePrefix(fence).trim()
            val sb = StringBuilder()
            var closed = false
            i++
            while (i < lines.size) {
                if (lines[i].trim().startsWith(fence)) {
                    closed = true
                    i++
                    break
                }
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(lines[i])
                i++
            }
            result.add(MdBlock.CodeBlock(lang, sb.toString(), closed))
            continue
        }

        if (trimmed.isEmpty()) {
            i++
            continue
        }

        if (trimmed == "---" || trimmed == "***" || trimmed == "___") {
            result.add(MdBlock.Divider)
            i++
            continue
        }

        // GFM Table detection with alignment parsing
        if (trimmed.contains("|") && i + 1 < lines.size) {
            val sepCells = parseTableSeparator(lines[i + 1])
            if (sepCells != null) {
                val rawHeaders = splitTableRow(trimmed)
                val colCount = maxOf(rawHeaders.size, sepCells.size)
                val headers = List(colCount) { idx -> rawHeaders.getOrElse(idx) { "" } }
                val alignments = List(colCount) { idx -> sepCells.getOrElse(idx) { TableAlignment.START } }
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size) {
                    val rowTrimmed = lines[i].trim()
                    if (rowTrimmed.isEmpty() || !rowTrimmed.contains("|") || rowTrimmed.startsWith("```")) break
                    val cells = splitTableRow(rowTrimmed)
                    rows.add(List(colCount) { idx -> cells.getOrElse(idx) { "" } })
                    i++
                }
                result.add(MdBlock.TableBlock(headers = headers, alignments = alignments, rows = rows))
                continue
            }
        }

        when {
            trimmed.startsWith("#### ") -> {
                result.add(MdBlock.Heading(4, trimmed.removePrefix("#### ").trim()))
                i++
            }
            trimmed.startsWith("### ") -> {
                result.add(MdBlock.Heading(3, trimmed.removePrefix("### ").trim()))
                i++
            }
            trimmed.startsWith("## ") -> {
                result.add(MdBlock.Heading(2, trimmed.removePrefix("## ").trim()))
                i++
            }
            trimmed.startsWith("# ") -> {
                result.add(MdBlock.Heading(1, trimmed.removePrefix("# ").trim()))
                i++
            }
            trimmed.startsWith(">") -> {
                val quoteLines = mutableListOf<String>()
                while (i < lines.size && lines[i].trim().startsWith(">")) {
                    quoteLines.add(lines[i].trim().removePrefix(">").trimStart())
                    i++
                }
                result.add(MdBlock.BlockQuote(quoteLines.joinToString("\n")))
            }
            Regex("^[-*]\\s+\\[[ xX]]\\s+.*").matches(trimmed) -> {
                val indent = ((line.length - trimmed.length) / 2).coerceAtMost(3)
                val checked = trimmed.contains("[x]", ignoreCase = true)
                val body = trimmed.replaceFirst(Regex("^[-*]\\s+\\[[ xX]]\\s+"), "")
                result.add(MdBlock.TaskItem(checked = checked, text = body.trim(), indent = indent))
                i++
            }
            trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                val indent = ((line.length - trimmed.length) / 2).coerceAtMost(3)
                result.add(MdBlock.BulletItem(trimmed.drop(2).trim(), indent))
                i++
            }
            Regex("^\\d+\\.\\s+.*").matches(trimmed) -> {
                val num = trimmed.substringBefore('.')
                val body = trimmed.substringAfter('.').trim()
                result.add(MdBlock.NumberedItem(num, body))
                i++
            }
            else -> {
                val para = StringBuilder(line)
                i++
                while (i < lines.size) {
                    val next = lines[i].trim()
                    if (next.isEmpty() || next.startsWith("```") || next.startsWith("~~~") ||
                        next.startsWith("#") || next.startsWith("- ") || next.startsWith("* ") ||
                        next.startsWith(">") || next == "---" || next == "***" ||
                        Regex("^\\d+\\.\\s+.*").matches(next) ||
                        (next.contains("|") && i + 1 < lines.size && parseTableSeparator(lines[i + 1]) != null)
                    ) break
                    para.append('\n').append(lines[i])
                    i++
                }
                result.add(MdBlock.Paragraph(para.toString()))
            }
        }
    }
    return result
}

private fun splitTableRow(rowLine: String): List<String> {
    var trimmed = rowLine.trim()
    if (trimmed.startsWith("|")) trimmed = trimmed.drop(1)
    if (trimmed.endsWith("|") && !trimmed.endsWith("\\|")) trimmed = trimmed.dropLast(1)

    val cells = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    while (i < trimmed.length) {
        if (trimmed[i] == '\\' && i + 1 < trimmed.length && trimmed[i + 1] == '|') {
            current.append('|')
            i += 2
        } else if (trimmed[i] == '|') {
            cells.add(current.toString().trim())
            current.clear()
            i++
        } else {
            current.append(trimmed[i])
            i++
        }
    }
    cells.add(current.toString().trim())
    return cells
}

private fun parseTableSeparator(line: String): List<TableAlignment>? {
    val trimmed = line.trim()
    if (!trimmed.contains("-")) return null
    val cells = splitTableRow(trimmed)
    if (cells.isEmpty()) return null
    if (!trimmed.contains("|") && cells.size == 1) return null
    val alignments = mutableListOf<TableAlignment>()
    val sepRegex = Regex("^:?-{2,}:?$")
    for (cell in cells) {
        if (!sepRegex.matches(cell)) return null
        val startsColon = cell.startsWith(":")
        val endsColon = cell.endsWith(":")
        alignments.add(
            when {
                startsColon && endsColon -> TableAlignment.CENTER
                endsColon -> TableAlignment.END
                else -> TableAlignment.START
            }
        )
    }
    return alignments
}
