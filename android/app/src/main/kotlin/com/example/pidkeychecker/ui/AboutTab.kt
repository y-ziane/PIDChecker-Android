package com.example.pidkeychecker.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.pidkeychecker.R
import com.example.pidkeychecker.ui.theme.FluentAccent
import com.example.pidkeychecker.ui.theme.FluentMuted
import com.example.pidkeychecker.ui.theme.FluentText
import com.example.pidkeychecker.ui.theme.FluentText2

private const val UPSTREAM_URL = "https://github.com/ja7ad/PIDChecker"

@Composable
fun AboutTab(state: AppUiState) {
    val context = LocalContext.current

    FluentCard {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_app_logo),
                contentDescription = "PID Key Checker logo",
                modifier = Modifier.size(64.dp),
            )
            Spacer(Modifier.width(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    text = "PID Key Checker",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = FluentText,
                )
                Text(
                    text = "Version 5.1.0 · Android Port",
                    style = MaterialTheme.typography.bodySmall,
                    color = FluentMuted,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "Original Author: Javad (BlackRouter)",
                    style = MaterialTheme.typography.bodySmall,
                    color = FluentText2,
                )
                Text(
                    text = UPSTREAM_URL,
                    style = MaterialTheme.typography.bodySmall,
                    color = FluentAccent,
                    textDecoration = TextDecoration.Underline,
                    modifier = Modifier.clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UPSTREAM_URL)))
                        }
                    },
                )
            }
        }
    }

    FluentCard {
        Text("About", style = MaterialTheme.typography.titleMedium, color = FluentText)
        Spacer(Modifier.height(6.dp))
        Text(
            text = "Android port of PID Key Checker (ja7ad/PIDChecker). Validates Microsoft Windows, Office, and server product keys offline against the pkeyconfig database, checks remaining MAK activations and blocked status with Microsoft, supports batch checking with CSV export, manages a local blocked-keys database, syncs catalog updates, and hosts an embedded REST API with API key authentication and rate limiting.",
            style = MaterialTheme.typography.bodyMedium,
            color = FluentText2,
        )
    }

    FluentCard {
        Text("Details", style = MaterialTheme.typography.titleMedium, color = FluentText)
        Spacer(Modifier.height(8.dp))
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            ReportFieldRow(
                label = "Build",
                value = "5.1.0 Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            )
            ReportFieldRow(
                label = "ABI",
                value = Build.SUPPORTED_ABIS.firstOrNull() ?: "unknown",
            )
            state.dbStats?.let { st ->
                ReportFieldRow(
                    label = "Database",
                    value = "${st.configurations} products · ${st.files} pkeyconfigs (catalog v${st.catalogVersion}) · ${state.blocklistCount} blocked keys",
                )
            }
            ReportFieldRow(
                label = "Legacy keys",
                value = "Unavailable on Android (requires Windows pidgenx.dll)",
            )
        }
    }
}
