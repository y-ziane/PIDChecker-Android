package com.example.pidkeychecker.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.pidkeychecker.R
import com.example.pidkeychecker.core.KeyChecker
import com.example.pidkeychecker.ui.theme.FluentAccent
import com.example.pidkeychecker.ui.theme.FluentBg
import com.example.pidkeychecker.ui.theme.FluentDanger
import com.example.pidkeychecker.ui.theme.FluentMuted
import com.example.pidkeychecker.ui.theme.FluentNavBg
import com.example.pidkeychecker.ui.theme.FluentStrokeSubtle
import com.example.pidkeychecker.ui.theme.FluentSuccess
import com.example.pidkeychecker.ui.theme.FluentSurfaceElevated
import com.example.pidkeychecker.ui.theme.FluentText
import com.example.pidkeychecker.ui.theme.FluentText2
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

@Composable
fun MainScreen(
    viewModel: AppViewModel = viewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(viewModel) {
        viewModel.notices.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    val showMessage: (String) -> Unit = { msg ->
        scope.launch { snackbarHostState.showSnackbar(msg) }
    }

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = FluentBg,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            AppHeaderAndTabs(
                state = state,
                onSelectTab = viewModel::selectTab,
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (state.dbError != null && state.activeTab != AppTab.ABOUT) {
                FluentCard {
                    Text(
                        text = "Failed to load database",
                        style = MaterialTheme.typography.titleMedium,
                        color = FluentDanger,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = state.dbError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = FluentText2,
                    )
                }
            } else {
                when (state.activeTab) {
                    AppTab.KEY_CHECKER -> KeyCheckerTab(state, viewModel, showMessage)
                    AppTab.BATCH_CHECK -> BatchCheckTab(state, viewModel, showMessage)
                    AppTab.BLOCKED_KEYS -> BlockedKeysTab(state, viewModel, showMessage)
                    AppTab.SERVER_SETTINGS -> ServerSettingsTab(state, viewModel)
                    AppTab.API_KEYS -> ApiKeysTab(state, viewModel, showMessage)
                    AppTab.ABOUT -> AboutTab(state)
                }
            }
        }
    }
}

@Composable
private fun AppHeaderAndTabs(
    state: AppUiState,
    onSelectTab: (AppTab) -> Unit,
) {
    val nf = remember { NumberFormat.getIntegerInstance(Locale.US) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(FluentNavBg)
            .statusBarsPadding(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(id = R.drawable.ic_app_logo),
                contentDescription = "PID Key Checker logo",
                modifier = Modifier.size(30.dp),
            )
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        text = "PID Key Checker",
                        style = MaterialTheme.typography.titleMedium,
                        color = FluentText,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "v5.1.0",
                        style = MaterialTheme.typography.labelMedium,
                        color = FluentMuted,
                    )
                }
                val subtitle = when {
                    state.dbLoading -> "Loading pkeyconfig database…"
                    state.dbStats != null -> "${nf.format(state.dbStats.configurations)} products · ${state.dbStats.files} pkeyconfigs · ${state.blocklistCount} blocked"
                    else -> "Android Port"
                }
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = FluentMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            if (state.serverRunning) {
                PillBadge("API ●", FluentSuccess)
            }
        }

        // Scrollable Fluent-style tab strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (tab in AppTab.entries) {
                val active = state.activeTab == tab
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(if (active) FluentSurfaceElevated else FluentNavBg)
                        .clickable { onSelectTab(tab) }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = tab.label,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (active) FluentText else FluentText2,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .width(24.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                            .background(if (active) FluentAccent else FluentNavBg),
                    )
                }
            }
        }

        HorizontalDivider(color = FluentStrokeSubtle, thickness = 1.dp)
    }
}

@Composable
private fun KeyCheckerTab(
    state: AppUiState,
    viewModel: AppViewModel,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val canCheck = !state.dbLoading && !state.checking && state.keyInput.trim().isNotEmpty()

    PageHeader(
        title = "Key Checker",
        subtitle = "Detects the product from the key's group ID and validates it against the exact pkeyconfig.",
    )

    FluentCard {
        FluentTextField(
            value = state.keyInput,
            onValueChange = viewModel::onKeyInputChange,
            placeholder = "XXXXX-XXXXX-XXXXX-XXXXX-XXXXX",
            singleLine = true,
            monospace = true,
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Ascii,
                imeAction = ImeAction.Search,
            ),
            keyboardActions = KeyboardActions(
                onSearch = {
                    if (canCheck) {
                        keyboard?.hide()
                        viewModel.checkSingleKey()
                    }
                },
                onDone = {
                    if (canCheck) {
                        keyboard?.hide()
                        viewModel.checkSingleKey()
                    }
                },
            ),
        )

        Spacer(Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FluentSecondaryButton(
                label = "Paste",
                onClick = {
                    val pasted = readClipboardText(context)
                    if (pasted.isNullOrBlank()) {
                        onShowMessage("Clipboard is empty")
                    } else {
                        viewModel.onPasteSingleKey(pasted)
                    }
                },
            )
            if (state.keyInput.isNotEmpty()) {
                FluentSecondaryButton(
                    label = "Clear",
                    onClick = viewModel::onClearSingleKey,
                )
            }
            FluentPrimaryButton(
                label = if (state.checking) "Checking…" else "Check Key",
                onClick = {
                    keyboard?.hide()
                    viewModel.checkSingleKey()
                },
                enabled = canCheck,
                modifier = Modifier.weight(1f),
            )
        }

        Spacer(Modifier.height(10.dp))

        FluentSwitchRow(
            label = "Online MAK count / blocked check",
            checked = state.onlineCheck,
            onCheckedChange = viewModel::onOnlineCheckChange,
        )
    }

    if (state.checking || state.dbLoading) {
        LinearProgressIndicator(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(1.dp)),
            color = FluentAccent,
            trackColor = FluentStrokeSubtle,
        )
    }

    state.report?.let { report ->
        ReportCard(
            report = report,
            onCopyReport = {
                copyToClipboard(context, "PID Key Report", KeyChecker.renderText(report))
                onShowMessage("Report copied to clipboard")
            },
        )
    }
}
