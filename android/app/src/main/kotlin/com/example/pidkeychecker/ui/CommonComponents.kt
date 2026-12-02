package com.example.pidkeychecker.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pidkeychecker.core.KeyReport
import com.example.pidkeychecker.ui.theme.FluentAccent
import com.example.pidkeychecker.ui.theme.FluentBg
import com.example.pidkeychecker.ui.theme.FluentBrandBg
import com.example.pidkeychecker.ui.theme.FluentConsole
import com.example.pidkeychecker.ui.theme.FluentDanger
import com.example.pidkeychecker.ui.theme.FluentMuted
import com.example.pidkeychecker.ui.theme.FluentPlaceholder
import com.example.pidkeychecker.ui.theme.FluentStroke
import com.example.pidkeychecker.ui.theme.FluentStrokeSubtle
import com.example.pidkeychecker.ui.theme.FluentSuccess
import com.example.pidkeychecker.ui.theme.FluentSurface
import com.example.pidkeychecker.ui.theme.FluentText
import com.example.pidkeychecker.ui.theme.FluentText2
import com.example.pidkeychecker.ui.theme.FluentWarning
import java.util.Locale

@Composable
fun FluentCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = FluentSurface,
        border = BorderStroke(1.dp, FluentStrokeSubtle),
        shadowElevation = 2.dp,
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            content()
        }
    }
}

@Composable
fun FluentConsoleBox(
    text: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(FluentConsole)
            .border(1.dp, FluentStrokeSubtle, RoundedCornerShape(4.dp))
            .padding(10.dp),
    ) {
        SelectionContainer {
            Text(
                text = text,
                fontFamily = FontFamily.Monospace,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = FluentText2,
            )
        }
    }
}

@Composable
fun PageHeader(
    title: String,
    subtitle: String,
    trailing: (@Composable () -> Unit)? = null,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = FluentText,
                modifier = Modifier.weight(1f),
            )
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                trailing()
            }
        }
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = FluentMuted,
        )
    }
}

@Composable
fun FluentPrimaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = FluentBrandBg,
            contentColor = FluentText,
            disabledContainerColor = Color(0xFF333333),
            disabledContentColor = Color(0xFF6B6B6B),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(text = label, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun FluentSecondaryButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, if (enabled) FluentStroke else FluentStrokeSubtle),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = FluentText,
            disabledContentColor = Color(0xFF6B6B6B),
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(text = label, fontSize = 13.sp)
    }
}

@Composable
fun FluentDangerButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(4.dp),
        border = BorderStroke(1.dp, if (enabled) FluentStroke else FluentStrokeSubtle),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = FluentDanger,
            disabledContentColor = Color(0xFF6B6B6B),
        ),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(text = label, fontSize = 13.sp)
    }
}

@Composable
fun FluentTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    label: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 8,
    monospace: Boolean = false,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    Column(modifier = modifier) {
        if (label != null) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = FluentMuted,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = singleLine,
            minLines = minLines,
            maxLines = maxLines,
            placeholder = {
                Text(
                    text = placeholder,
                    fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
                    fontSize = if (monospace) 14.sp else 14.sp,
                    color = FluentPlaceholder,
                )
            },
            textStyle = TextStyle(
                fontFamily = if (monospace) FontFamily.Monospace else FontFamily.SansSerif,
                fontSize = 14.sp,
                color = FluentText,
            ),
            keyboardOptions = keyboardOptions,
            keyboardActions = keyboardActions,
            shape = RoundedCornerShape(4.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = FluentBg,
                unfocusedContainerColor = FluentBg,
                focusedBorderColor = FluentAccent,
                unfocusedBorderColor = FluentStrokeSubtle,
                cursorColor = FluentAccent,
                focusedTextColor = FluentText,
                unfocusedTextColor = FluentText,
            ),
        )
    }
}

@Composable
fun FluentSwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = FluentText2,
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = FluentText,
                checkedTrackColor = FluentBrandBg,
                uncheckedThumbColor = FluentText2,
                uncheckedTrackColor = FluentBg,
                uncheckedBorderColor = FluentStroke,
            ),
        )
    }
}

@Composable
fun StatusBadge(report: KeyReport) {
    when {
        report.blocked -> PillBadge(label = "Blocked", color = FluentDanger)
        report.valid -> PillBadge(label = "Valid", color = FluentSuccess)
        else -> PillBadge(label = report.status.label, color = FluentWarning)
    }
}

@Composable
fun PillBadge(
    label: String,
    color: Color,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(999.dp))
            .padding(horizontal = 10.dp, vertical = 3.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = color,
        )
    }
}

@Composable
fun ReportFieldRow(
    label: String,
    value: String,
    valueColor: Color = FluentText,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = FluentMuted,
            modifier = Modifier.width(118.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            fontFamily = FontFamily.Monospace,
            fontSize = 13.sp,
            lineHeight = 18.sp,
            color = valueColor,
            modifier = Modifier.weight(1f),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ReportCard(
    report: KeyReport,
    onCopyReport: () -> Unit,
) {
    FluentCard {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = report.key ?: report.input,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = FluentText,
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    FlowRow(
                        modifier = Modifier.weight(1f),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusBadge(report)
                        report.details?.keyType?.takeIf { it.isNotEmpty() }?.let { keyType ->
                            PillBadge(label = keyType, color = FluentAccent)
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    FluentSecondaryButton(label = "Copy report", onClick = onCopyReport)
                }

                if (!report.valid) {
                    Text(
                        text = report.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = FluentWarning,
                    )
                }

                report.details?.let { d ->
                    HorizontalDivider(color = FluentStrokeSubtle, thickness = 1.dp)

                    val rows = listOf(
                        "Product" to if (d.product.isNotEmpty()) "${d.product} [${d.category}]" else "",
                        "Description" to d.description,
                        "Edition ID" to d.editionId,
                        "License type" to d.keyType,
                        "Channel" to d.channel,
                        "Part number" to d.partNumber,
                        "Product ID" to d.productId,
                        "Extended PID" to d.extendedPid,
                        "SKU ID" to d.skuId,
                        "Crypto ID" to if (d.cryptoId > 0) "${d.cryptoId} (0x${d.cryptoIdHex})" else "",
                        "Serial" to (d.serial?.toString().orEmpty()),
                        "Security value" to (d.securityValue?.let { "0x$it" }.orEmpty()),
                        "Upgrade" to if (d.upgrade) "Yes" else "",
                        "PKeyConfig" to d.pkeyconfig,
                    )
                    for ((label, value) in rows) {
                        if (value.isNotBlank()) {
                            ReportFieldRow(label = label, value = value)
                        }
                    }

                    if (d.licenseNote.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = d.licenseNote,
                            style = MaterialTheme.typography.bodySmall,
                            color = FluentMuted,
                        )
                    }
                }

                HorizontalDivider(color = FluentStrokeSubtle, thickness = 1.dp)

                val activationText = when {
                    report.activation != null -> {
                        val a = report.activation
                        when {
                            a.remaining != null -> "${a.remaining} activations remaining"
                            a.errorCode != null -> {
                                val note = a.errorMessage?.let { " — $it" }.orEmpty()
                                "Not available (${a.errorCode})$note"
                            }
                            else -> "Not available"
                        }
                    }
                    report.activationError != null -> "Error: ${report.activationError}"
                    !report.onlineRequested -> "Online check disabled"
                    else -> "Not queried (only MAK keys are checked online)"
                }
                ReportFieldRow(label = "Activation count", value = activationText)

                ReportFieldRow(
                    label = "Blocked",
                    value = if (report.blocked) (report.blockedReason ?: "Yes") else "No",
                    valueColor = if (report.blocked) FluentDanger else FluentSuccess,
                )

                val elapsedText = if (report.elapsedUs >= 10_000) {
                    String.format(Locale.US, "%.1f ms", report.elapsedUs / 1000.0)
                } else {
                    "${report.elapsedUs} µs"
                }
                Text(
                    text = if (report.cached) {
                        "Cached result from ${report.formattedCheckedAtLocal()} (checked in $elapsedText)"
                    } else {
                        "Checked in $elapsedText"
                    },
                    fontSize = 11.sp,
                    color = FluentMuted,
                )
            }
        }
    }
}

fun readClipboardText(context: Context): String? {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return null
    val clip = cm.primaryClip ?: return null
    if (clip.itemCount == 0) return null
    return clip.getItemAt(0).coerceToText(context)?.toString()
}

fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(ClipboardManager::class.java) ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}

fun shareText(context: Context, subject: String, text: String) {
    val intent = Intent(Intent.ACTION_SEND).apply {
        type = "text/csv"
        putExtra(Intent.EXTRA_SUBJECT, subject)
        putExtra(Intent.EXTRA_TEXT, text)
    }
    context.startActivity(Intent.createChooser(intent, subject))
}
