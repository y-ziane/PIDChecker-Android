package com.example.pidkeychecker.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pidkeychecker.core.KeyChecker
import com.example.pidkeychecker.core.KeyReport
import com.example.pidkeychecker.ui.theme.FluentAccent
import com.example.pidkeychecker.ui.theme.FluentDanger
import com.example.pidkeychecker.ui.theme.FluentMuted
import com.example.pidkeychecker.ui.theme.FluentStrokeSubtle
import com.example.pidkeychecker.ui.theme.FluentSuccess
import com.example.pidkeychecker.ui.theme.FluentSurface
import com.example.pidkeychecker.ui.theme.FluentText
import com.example.pidkeychecker.ui.theme.FluentText2
import com.example.pidkeychecker.ui.theme.FluentWarning
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BatchCheckTab(
    state: AppUiState,
    viewModel: AppViewModel,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val maxBatch = state.config.checker.maxBatchSize

    PageHeader(
        title = "Batch Check",
        subtitle = "Offline validation runs in parallel; MAK counts are fetched in combined requests.",
    )

    FluentCard {
        FluentTextField(
            value = state.batchInput,
            onValueChange = viewModel::onBatchInputChange,
            placeholder = "Paste keys or any text containing keys — they are detected automatically",
            singleLine = false,
            minLines = 5,
            maxLines = 8,
            monospace = true,
        )

        Spacer(Modifier.height(10.dp))

        Text(
            text = "${state.batchDetectedCount} key(s) detected (max $maxBatch)",
            style = MaterialTheme.typography.bodySmall,
            color = if (state.batchDetectedCount > maxBatch) FluentWarning else FluentMuted,
        )

        Spacer(Modifier.height(10.dp))

        FluentSwitchRow(
            label = "Online MAK check",
            checked = state.onlineCheck,
            onCheckedChange = viewModel::onOnlineCheckChange,
        )

        Spacer(Modifier.height(10.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentPrimaryButton(
                label = if (state.batchRunning) "Checking…" else "Check All",
                onClick = viewModel::startBatchCheck,
                enabled = !state.dbLoading && !state.batchRunning && state.batchDetectedCount > 0,
            )
            FluentSecondaryButton(
                label = "Paste",
                onClick = {
                    val clip = readClipboardText(context)
                    if (clip.isNullOrBlank()) {
                        onShowMessage("Clipboard is empty")
                    } else {
                        viewModel.onBatchInputChange(clip)
                    }
                },
            )
            FluentSecondaryButton(
                label = "Clear",
                onClick = viewModel::onBatchClear,
                enabled = state.batchInput.isNotEmpty() || state.batchResults.isNotEmpty(),
            )
            if (state.batchResults.isNotEmpty()) {
                FluentSecondaryButton(
                    label = "Copy CSV",
                    onClick = {
                        copyToClipboard(context, "PID Batch CSV", viewModel.batchCsv())
                        onShowMessage("CSV copied to clipboard")
                    },
                )
                FluentSecondaryButton(
                    label = "Share CSV",
                    onClick = {
                        shareText(context, "PID Key Checker Batch Results.csv", viewModel.batchCsv())
                    },
                )
            }
        }
    }

    if (state.batchRunning) {
        val done = state.batchResults.size
        val total = state.batchTotal.coerceAtLeast(1)
        val progress = (done.toFloat() / total.toFloat()).coerceIn(0f, 1f)
        FluentCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Checking… $done / ${state.batchTotal} keys",
                    style = MaterialTheme.typography.bodyMedium,
                    color = FluentText,
                )
                Text(
                    text = "${(progress * 100f).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = FluentMuted,
                )
            }
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(
                progress = { progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(RoundedCornerShape(2.dp)),
                color = FluentAccent,
                trackColor = FluentStrokeSubtle,
            )
        }
    }

    val selectedReport = state.selectedBatchIdx?.let { state.batchResults.getOrNull(it) }
    if (selectedReport != null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Selected key",
                style = MaterialTheme.typography.titleMedium,
                color = FluentText,
            )
            FluentSecondaryButton(
                label = "Close",
                onClick = { viewModel.onSelectBatchResult(null) },
            )
        }
        ReportCard(
            report = selectedReport,
            onCopyReport = {
                copyToClipboard(context, "PID Key Report", KeyChecker.renderText(selectedReport))
                onShowMessage("Report copied to clipboard")
            },
        )
    }

    if (state.batchResults.isNotEmpty()) {
        val valid = state.batchResults.count { it.valid }
        val blocked = state.batchResults.count { it.blocked }
        val invalid = state.batchResults.size - valid

        FluentCard {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "${state.batchResults.size} results",
                    style = MaterialTheme.typography.titleMedium,
                    color = FluentText,
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
                PillBadge("$valid valid", FluentSuccess)
                PillBadge("$blocked blocked", FluentDanger)
                PillBadge("$invalid invalid", FluentWarning)
            }
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Tap a key to view its full report.",
                    style = MaterialTheme.typography.bodySmall,
                    color = FluentMuted,
                )
                if (!state.batchRunning && state.batchElapsedMs > 0) {
                    Text(
                        text = String.format(Locale.US, "%.1f ms", state.batchElapsedMs),
                        style = MaterialTheme.typography.bodySmall,
                        color = FluentMuted,
                    )
                }
            }
            Spacer(Modifier.height(10.dp))

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                state.batchResults.forEachIndexed { idx, r ->
                    BatchResultRow(
                        report = r,
                        even = idx % 2 == 0,
                        selected = state.selectedBatchIdx == idx,
                        onClick = { viewModel.onSelectBatchResult(if (state.selectedBatchIdx == idx) null else idx) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BatchResultRow(
    report: KeyReport,
    even: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val bg = when {
        selected -> Color(0xFF343A42)
        even -> Color(0xFF262626)
        else -> FluentSurface
    }
    val border = if (selected) FluentAccent else Color.Transparent
    val makLabel = when {
        report.activation?.remaining != null -> "MAK: ${report.activation.remaining}"
        report.activation?.errorCode != null -> "MAK: ${report.activation.errorCode}"
        report.activationError != null -> "MAK: err"
        else -> null
    }
    val desc = report.details?.description?.takeIf { it.isNotEmpty() } ?: report.message

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .border(if (selected) 1.dp else 0.dp, border, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = report.key ?: report.input,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = FluentText,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            StatusBadge(report)
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = desc,
                style = MaterialTheme.typography.bodySmall,
                color = FluentText2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val meta = listOfNotNull(
                report.details?.keyType?.takeIf { it.isNotEmpty() },
                makLabel,
            ).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = meta,
                    fontSize = 11.sp,
                    color = FluentMuted,
                    maxLines = 1,
                )
            }
        }
    }
}
