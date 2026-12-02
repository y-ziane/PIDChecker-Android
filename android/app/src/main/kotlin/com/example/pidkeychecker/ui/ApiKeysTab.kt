package com.example.pidkeychecker.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pidkeychecker.core.ApiKeyRecord
import com.example.pidkeychecker.core.ApiRole
import com.example.pidkeychecker.ui.theme.FluentAccent
import com.example.pidkeychecker.ui.theme.FluentBrandBg
import com.example.pidkeychecker.ui.theme.FluentDanger
import com.example.pidkeychecker.ui.theme.FluentMuted
import com.example.pidkeychecker.ui.theme.FluentStroke
import com.example.pidkeychecker.ui.theme.FluentSuccess
import com.example.pidkeychecker.ui.theme.FluentSurface
import com.example.pidkeychecker.ui.theme.FluentText
import com.example.pidkeychecker.ui.theme.FluentText2
import com.example.pidkeychecker.ui.theme.FluentWarning

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ApiKeysTab(
    state: AppUiState,
    viewModel: AppViewModel,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current

    PageHeader(
        title = "API Keys",
        subtitle = "Opaque bearer tokens. Only a SHA-256 hash is stored; the token is shown once.",
    )

    // Create card
    FluentCard {
        FluentTextField(
            value = state.keyName,
            onValueChange = viewModel::onKeyNameChange,
            label = "Name",
            placeholder = "e.g. billing-service",
        )

        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Role",
                    style = MaterialTheme.typography.labelMedium,
                    color = FluentMuted,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (role in ApiRole.entries) {
                        val selected = state.keyRole == role
                        OutlinedButton(
                            onClick = { viewModel.onKeyRoleChange(role) },
                            shape = RoundedCornerShape(4.dp),
                            border = BorderStroke(1.dp, if (selected) FluentAccent else FluentStroke),
                            colors = ButtonDefaults.outlinedButtonColors(
                                containerColor = if (selected) FluentBrandBg.copy(alpha = 0.45f) else Color.Transparent,
                                contentColor = if (selected) FluentText else FluentText2,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                        ) {
                            Text(role.wire, fontSize = 13.sp)
                        }
                    }
                }
            }

            FluentTextField(
                value = state.keyDays,
                onValueChange = viewModel::onKeyDaysChange,
                label = "Expires (days)",
                placeholder = "never",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(12.dp))

        FluentPrimaryButton(
            label = "Generate key",
            onClick = viewModel::createApiKey,
            enabled = state.keyName.trim().isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        )
    }

    state.keyError?.let { err ->
        FluentCard {
            Text(text = err, style = MaterialTheme.typography.bodySmall, color = FluentDanger)
        }
    }

    state.newToken?.let { token ->
        FluentCard {
            Text(
                text = "New API key — copy it now, it will not be shown again",
                style = MaterialTheme.typography.titleMedium,
                color = FluentWarning,
            )
            Spacer(Modifier.height(8.dp))
            FluentConsoleBox(text = token)
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FluentPrimaryButton(
                    label = "Copy",
                    onClick = {
                        copyToClipboard(context, "PID API Key", token)
                        onShowMessage("API key copied to clipboard")
                    },
                )
                FluentSecondaryButton(
                    label = "Done",
                    onClick = viewModel::dismissNewToken,
                )
            }
        }
    }

    // List card
    FluentCard {
        if (state.apiKeys.isEmpty()) {
            Text(
                text = "No API keys yet.",
                style = MaterialTheme.typography.bodySmall,
                color = FluentMuted,
            )
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                state.apiKeys.forEachIndexed { idx, key ->
                    ApiKeyRow(
                        record = key,
                        even = idx % 2 == 0,
                        onRevoke = { viewModel.revokeApiKey(key.id) },
                        onDelete = { viewModel.deleteApiKey(key.id) },
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ApiKeyRow(
    record: ApiKeyRecord,
    even: Boolean,
    onRevoke: () -> Unit,
    onDelete: () -> Unit,
) {
    val bg = if (even) Color(0xFF262626) else FluentSurface
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .background(bg)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = record.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = FluentText,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
            when {
                record.revoked -> PillBadge("revoked", FluentDanger)
                record.isActive() -> PillBadge("active", FluentSuccess)
                else -> PillBadge("expired", FluentWarning)
            }
            PillBadge(record.role.wire, FluentAccent)
        }

        val expPart = record.expiresDate()?.let { " · expires $it" }.orEmpty()
        Text(
            text = "${record.prefix}… · created ${record.createdDate()} · last used ${record.lastUsedLabel()} · ${record.requests} requests$expPart",
            fontSize = 12.sp,
            color = FluentMuted,
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FluentSecondaryButton(
                label = "Revoke",
                onClick = onRevoke,
                enabled = !record.revoked,
            )
            FluentDangerButton(
                label = "Delete",
                onClick = onDelete,
            )
        }
    }
}
