package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.TaskAlt
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.data.db.AuditLogEntity
import com.example.data.db.TaskEntity
import com.example.data.db.TaskStepEntity
import com.example.localization.LocalAppStrings
import com.example.ui.components.AgentTabItem
import com.example.ui.components.AgentTabRow
import com.example.ui.theme.JetBrainsMonoFontFamily
import com.example.ui.theme.LocalAgentColors
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TasksScreen(
    tasks: List<TaskEntity>,
    allSteps: List<TaskStepEntity>,
    auditLogs: List<AuditLogEntity>,
    incompleteRecoveryTasks: List<TaskEntity>,
    onPauseTask: (String) -> Unit,
    onResumeRetryTask: (TaskEntity) -> Unit,
    onCancelTask: (String) -> Unit,
    onDismissRecovery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    var selectedTab by remember { mutableIntStateOf(0) }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        val isCompactPhone = maxWidth < 360.dp
        val isLargeTablet = maxWidth >= 840.dp
        val horizontalPad = if (isCompactPhone) 10.dp else 16.dp

        if (isLargeTablet) {
            Row(modifier = Modifier.fillMaxSize()) {
                Column(modifier = Modifier.weight(1.1f).fillMaxHeight()) {
                    Text(
                        text = strings.tasksTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                    HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.35f))
                    TaskListPane(
                        tasks = tasks,
                        allSteps = allSteps,
                        incompleteRecoveryTasks = incompleteRecoveryTasks,
                        horizontalPad = 16.dp,
                        onPauseTask = onPauseTask,
                        onResumeRetryTask = onResumeRetryTask,
                        onCancelTask = onCancelTask,
                        onDismissRecovery = onDismissRecovery,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
                VerticalDivider(color = agentColors.cardBorder.copy(alpha = 0.4f))
                Column(modifier = Modifier.weight(0.9f).fillMaxHeight()) {
                    Text(
                        text = strings.auditLogTitle,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                    HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.35f))
                    AuditLogPane(
                        auditLogs = auditLogs,
                        horizontalPad = 16.dp,
                        modifier = Modifier.weight(1f).fillMaxWidth()
                    )
                }
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .widthIn(max = 820.dp)
            ) {
                AgentTabRow(
                    selectedTabIndex = selectedTab,
                    tabs = listOf(
                        AgentTabItem(label = strings.tasksTitle, testTag = "tasks_tab_dag"),
                        AgentTabItem(label = strings.auditLogTitle, testTag = "tasks_tab_audit")
                    ),
                    onSelectTab = { selectedTab = it }
                )

                if (selectedTab == 0) {
                    TaskListPane(
                        tasks = tasks,
                        allSteps = allSteps,
                        incompleteRecoveryTasks = incompleteRecoveryTasks,
                        horizontalPad = horizontalPad,
                        onPauseTask = onPauseTask,
                        onResumeRetryTask = onResumeRetryTask,
                        onCancelTask = onCancelTask,
                        onDismissRecovery = onDismissRecovery,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AuditLogPane(
                        auditLogs = auditLogs,
                        horizontalPad = horizontalPad,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskListPane(
    tasks: List<TaskEntity>,
    allSteps: List<TaskStepEntity>,
    incompleteRecoveryTasks: List<TaskEntity>,
    horizontalPad: Dp,
    onPauseTask: (String) -> Unit,
    onResumeRetryTask: (TaskEntity) -> Unit,
    onCancelTask: (String) -> Unit,
    onDismissRecovery: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (incompleteRecoveryTasks.isNotEmpty()) {
            item(key = "recovery_card") {
                Card(
                    colors = CardDefaults.cardColors(containerColor = agentColors.warning.copy(alpha = 0.14f)),
                    border = BorderStroke(1.dp, agentColors.warning),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(strings.incompleteTasksBanner, style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onResumeRetryTask(incompleteRecoveryTasks.first()) }) {
                                Text(strings.resumeTask)
                            }
                            TextButton(onClick = onDismissRecovery) {
                                Text(strings.cancel)
                            }
                        }
                    }
                }
            }
        }

        if (tasks.isEmpty()) {
            item(key = "empty_tasks") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.TaskAlt, contentDescription = null, modifier = Modifier.size(44.dp), tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.height(8.dp))
                    Text(strings.noTasksYet, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            items(tasks, key = { it.id }) { task ->
                val steps = allSteps.filter { it.taskId == task.id }.sortedBy { it.stepOrder }
                TaskDagCard(
                    task = task,
                    steps = steps,
                    onPause = { onPauseTask(task.id) },
                    onResume = { onResumeRetryTask(task) },
                    onCancel = { onCancelTask(task.id) }
                )
            }
        }
    }
}

@Composable
private fun AuditLogPane(
    auditLogs: List<AuditLogEntity>,
    horizontalPad: Dp,
    modifier: Modifier = Modifier
) {
    val agentColors = LocalAgentColors.current
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = horizontalPad, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        items(auditLogs, key = { it.id }) { log ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant,
                border = BorderStroke(1.dp, agentColors.cardBorder),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Security, contentDescription = null, modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(6.dp))
                        Text(log.toolId, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(log.riskLevel, style = MaterialTheme.typography.labelSmall, color = agentColors.warning)
                    }
                    Text(
                        text = "${log.permissionDecision} • ${log.resultStatus}",
                        style = MaterialTheme.typography.labelMedium,
                        color = if (log.resultStatus == "VERIFIED") agentColors.verified else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (log.targetScope.isNotBlank()) {
                        Text(log.targetScope, style = MaterialTheme.typography.bodySmall.copy(fontFamily = JetBrainsMonoFontFamily))
                    }
                    Text(log.evidenceSummary, style = MaterialTheme.typography.bodySmall)
                    Text(
                        text = DateFormat.getDateTimeInstance().format(Date(log.timestamp)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun TaskDagCard(
    task: TaskEntity,
    steps: List<TaskStepEntity>,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit
) {
    val strings = LocalAppStrings.current
    val agentColors = LocalAgentColors.current
    val isRunning = task.currentState in setOf("CREATED", "ANALYZING", "DISCOVERING", "PLANNING", "EXECUTING", "VERIFYING", "RETRYING")
    val hasCheckpoint = !task.checkpointJson.isNullOrBlank()
    val canResume = task.currentState in setOf(
        "FAILED",
        "CANCELLED",
        "PARTIALLY_COMPLETED",
        "WAITING_FOR_USER",
        "WAITING_FOR_NETWORK",
        "WAITING_FOR_QUOTA"
    )
    val stateColor = when (task.currentState) {
        "COMPLETED" -> agentColors.verified
        "FAILED", "CANCELLED" -> agentColors.destructive
        "WAITING_FOR_USER", "WAITING_FOR_NETWORK", "WAITING_FOR_QUOTA", "PARTIALLY_COMPLETED", "RETRYING" -> agentColors.warning
        else -> agentColors.info
    }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = BorderStroke(1.dp, stateColor.copy(alpha = 0.45f)),
        modifier = Modifier.fillMaxWidth().testTag("task_card_${task.id}")
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(task.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = "${task.currentState} • ${task.completedSteps}/${task.totalSteps} ${strings.planSteps}",
                        style = MaterialTheme.typography.labelSmall,
                        color = stateColor
                    )
                    if (task.currentStageLabel.isNotBlank() && task.currentState != "COMPLETED") {
                        Text(
                            text = task.currentStageLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (hasCheckpoint && task.currentState != "COMPLETED") {
                        Text(
                            text = "${strings.checkpointSavedPrefix}: ${task.completedSteps}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                if (isRunning) {
                    TextButton(onClick = onPause) {
                        Icon(Icons.Default.Pause, contentDescription = strings.pauseTask, modifier = Modifier.size(16.dp))
                    }
                    TextButton(onClick = onCancel) {
                        Icon(Icons.Default.Cancel, contentDescription = strings.cancelTask, tint = agentColors.destructive, modifier = Modifier.size(16.dp))
                    }
                } else if (canResume) {
                    TextButton(onClick = onResume) {
                        Icon(
                            if (hasCheckpoint) Icons.Default.PlayArrow else Icons.Default.Refresh,
                            contentDescription = if (hasCheckpoint) strings.resumeTask else strings.retryTask,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (hasCheckpoint) strings.resumeTask else strings.retryTask)
                    }
                }
            }

            if (steps.isNotEmpty()) {
                HorizontalDivider(color = agentColors.cardBorder.copy(alpha = 0.4f))
                steps.forEach { step ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = if (step.verificationStatus == "VERIFIED") Icons.Default.CheckCircle else Icons.Default.PlayArrow,
                            contentDescription = null,
                            tint = if (step.verificationStatus == "VERIFIED") agentColors.verified else MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "${step.stepOrder}. ${step.description} (${step.toolId})",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "${step.status} • ${step.verificationStatus}${step.outputSummary?.let { " — $it" }.orEmpty()}",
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
