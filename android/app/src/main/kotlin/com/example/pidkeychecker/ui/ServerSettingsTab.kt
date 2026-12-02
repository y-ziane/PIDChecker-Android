package com.example.pidkeychecker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pidkeychecker.ui.theme.FluentAccent
import com.example.pidkeychecker.ui.theme.FluentDanger
import com.example.pidkeychecker.ui.theme.FluentMuted
import com.example.pidkeychecker.ui.theme.FluentStrokeSubtle
import com.example.pidkeychecker.ui.theme.FluentSuccess
import com.example.pidkeychecker.ui.theme.FluentText
import com.example.pidkeychecker.ui.theme.FluentText2

@Composable
fun ServerSettingsTab(
    state: AppUiState,
    viewModel: AppViewModel,
) {
    val f = state.form

    PageHeader(
        title = "Server & Settings",
        subtitle = "Run the embedded REST API on this device and configure checker, cache, and catalog sync.",
    )

    // Server status card
    FluentCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (state.serverRunning && state.serverAddress != null) {
                    PillBadge("Running on http://${state.serverAddress}", FluentSuccess)
                    state.serverLanHint?.let { lan ->
                        Text(
                            text = "LAN: http://$lan/api/v1",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = FluentAccent,
                        )
                    }
                } else {
                    PillBadge("Stopped", FluentMuted)
                }
            }
            Spacer(Modifier.width(8.dp))
            if (state.serverRunning) {
                FluentDangerButton(
                    label = "Stop server",
                    onClick = viewModel::stopServer,
                    enabled = !state.serverBusy,
                )
            } else {
                FluentPrimaryButton(
                    label = "Start server",
                    onClick = viewModel::startServer,
                    enabled = !state.serverBusy && !state.dbLoading,
                )
            }
        }
    }

    state.serverError?.let { err ->
        FluentCard {
            Text(text = err, style = MaterialTheme.typography.bodySmall, color = FluentDanger)
        }
    }

    // REST server settings
    FluentCard {
        Text("REST server", style = MaterialTheme.typography.titleMedium, color = FluentText)
        Spacer(Modifier.height(10.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FluentTextField(
                value = f.host,
                onValueChange = { v -> viewModel.updateForm { it.copy(host = v) } },
                label = "Host (0.0.0.0 for LAN)",
                placeholder = "127.0.0.1",
                monospace = true,
                modifier = Modifier.weight(1.4f),
            )
            FluentTextField(
                value = f.port,
                onValueChange = { v -> viewModel.updateForm { it.copy(port = v) } },
                label = "Port",
                placeholder = "8080",
                monospace = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(10.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FluentTextField(
                value = f.maxBatch,
                onValueChange = { v -> viewModel.updateForm { it.copy(maxBatch = v) } },
                label = "Max batch size",
                placeholder = "500",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            FluentTextField(
                value = f.rpm,
                onValueChange = { v -> viewModel.updateForm { it.copy(rpm = v) } },
                label = "Rate limit (req/min)",
                placeholder = "120",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            FluentTextField(
                value = f.burst,
                onValueChange = { v -> viewModel.updateForm { it.copy(burst = v) } },
                label = "Burst",
                placeholder = "30",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(0.8f),
            )
        }

        Spacer(Modifier.height(10.dp))

        FluentSwitchRow(
            label = "Rate limiting",
            checked = f.rateLimit,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(rateLimit = v) } },
        )
        FluentSwitchRow(
            label = "Require API key",
            checked = f.requireAuth,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(requireAuth = v) } },
        )
        FluentSwitchRow(
            label = "Allow CORS (browsers)",
            checked = f.cors,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(cors = v) } },
        )
        FluentSwitchRow(
            label = "Start server when app opens",
            checked = f.autostart,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(autostart = v) } },
        )
    }

    // Checker settings
    FluentCard {
        Text("Checker", style = MaterialTheme.typography.titleMedium, color = FluentText)
        Spacer(Modifier.height(10.dp))

        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FluentTextField(
                value = f.cacheTtl,
                onValueChange = { v -> viewModel.updateForm { it.copy(cacheTtl = v) } },
                label = "Cache lifetime (sec)",
                placeholder = "3600",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
            FluentTextField(
                value = f.cacheMax,
                onValueChange = { v -> viewModel.updateForm { it.copy(cacheMax = v) } },
                label = "Cache size (entries)",
                placeholder = "100000",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(10.dp))

        FluentSwitchRow(
            label = "Cache check results",
            checked = f.cacheEnabled,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(cacheEnabled = v) } },
        )
        FluentSwitchRow(
            label = "Online MAK check by default",
            checked = f.onlineCheck,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(onlineCheck = v) } },
        )
        FluentSwitchRow(
            label = "Auto-add keys Microsoft reports blocked",
            checked = f.recordBlocked,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(recordBlocked = v) } },
        )
        FluentSwitchRow(
            label = "Auto-add keys from revoked ranges",
            checked = f.recordRevoked,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(recordRevoked = v) } },
        )

        Spacer(Modifier.height(8.dp))
        HorizontalDivider(color = FluentStrokeSubtle, thickness = 1.dp)
        Spacer(Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "${state.cacheCount} cached result(s)",
                style = MaterialTheme.typography.bodySmall,
                color = FluentMuted,
            )
            FluentSecondaryButton(
                label = "Clear cache",
                onClick = viewModel::clearCache,
                enabled = state.cacheCount > 0,
            )
        }
    }

    // Catalog sync card
    FluentCard {
        Text("pkeyconfig catalog", style = MaterialTheme.typography.titleMedium, color = FluentText)
        Spacer(Modifier.height(8.dp))
        FluentSwitchRow(
            label = "Sync catalog updates automatically",
            checked = f.catalogSync,
            onCheckedChange = { v -> viewModel.updateForm { it.copy(catalogSync = v) } },
        )
        Spacer(Modifier.height(6.dp))
        val ver = state.dbStats?.catalogVersion ?: 0
        Text(
            text = "Catalog v$ver · source: ${state.config.catalog.url}",
            style = MaterialTheme.typography.bodySmall,
            color = FluentMuted,
        )
        Spacer(Modifier.height(10.dp))
        FluentSecondaryButton(
            label = if (state.catalogSyncing) "Syncing…" else "Sync now",
            onClick = { viewModel.syncCatalog(manual = true) },
            enabled = !state.catalogSyncing && !state.dbLoading,
        )
    }

    // Save button
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FluentPrimaryButton(
            label = "Save settings",
            onClick = viewModel::saveSettings,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = "Checker settings apply immediately; server settings apply on the next server start.",
            style = MaterialTheme.typography.bodySmall,
            color = FluentMuted,
        )
    }

    // Endpoints reference card
    val base = "http://${state.config.server.host}:${state.config.server.port}/api/v1"
    val endpoints = listOf(
        Triple("GET", "/health", "status, database stats"),
        Triple("GET", "/check/{key}?online=true", "check one key"),
        Triple("POST", "/check", "{\"key\": \"...\", \"online\": true}"),
        Triple("POST", "/check/batch", "{\"keys\": [...]} — up to max batch size"),
        Triple("GET", "/errors/{code}", "explain an activation error code"),
        Triple("GET", "/blocklist/{key}", "blocked-key lookup"),
        Triple("POST", "/blocklist", "admin: {\"keys\": [...], \"note\": \"...\"}"),
        Triple("POST", "/blocklist/remove", "admin: {\"keys\": [...]}"),
        Triple("GET/POST", "/apikeys", "admin: list / create API keys"),
    )
    FluentCard {
        Text("Endpoints", style = MaterialTheme.typography.titleMedium, color = FluentText)
        Spacer(Modifier.height(4.dp))
        Text(
            text = "Base URL: $base · Authenticate with Authorization: Bearer pkc_… or X-API-Key: pkc_…",
            style = MaterialTheme.typography.bodySmall,
            color = FluentMuted,
        )
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((method, path, desc) in endpoints) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = method,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp,
                            color = FluentAccent,
                            modifier = Modifier.width(68.dp),
                        )
                        Text(
                            text = path,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.sp,
                            color = FluentText2,
                        )
                    }
                    Text(
                        text = desc,
                        fontSize = 11.sp,
                        color = FluentMuted,
                    )
                }
            }
        }
    }
}
