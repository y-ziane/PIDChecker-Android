package com.example.pidkeychecker.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.pidkeychecker.ui.theme.FluentDanger

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BlockedKeysTab(
    state: AppUiState,
    viewModel: AppViewModel,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val hasInput = state.blockInput.trim().isNotEmpty()

    PageHeader(
        title = "Blocked Keys",
        subtitle = "Keys Microsoft reports as blocked (0x67) or from revoked ranges are recorded automatically (see Server & Settings).",
        trailing = { PillBadge("${state.blocklistCount} keys", FluentDanger) },
    )

    FluentCard {
        FluentTextField(
            value = state.blockInput,
            onValueChange = viewModel::onBlockInputChange,
            placeholder = "One or more keys, one per line (or paste any text)",
            singleLine = false,
            minLines = 5,
            maxLines = 8,
            monospace = true,
        )

        Spacer(Modifier.height(10.dp))

        FluentTextField(
            value = state.blockNote,
            onValueChange = viewModel::onBlockNoteChange,
            placeholder = "Note / source (optional, e.g. ticket #42)",
            singleLine = true,
        )

        Spacer(Modifier.height(12.dp))

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FluentPrimaryButton(
                label = "Add to blocklist",
                onClick = viewModel::blockAdd,
                enabled = hasInput,
            )
            FluentDangerButton(
                label = "Remove",
                onClick = viewModel::blockRemove,
                enabled = hasInput,
            )
            FluentSecondaryButton(
                label = "Look up",
                onClick = viewModel::blockLookup,
                enabled = hasInput,
            )
            FluentSecondaryButton(
                label = "Paste",
                onClick = {
                    val clip = readClipboardText(context)
                    if (clip.isNullOrBlank()) {
                        onShowMessage("Clipboard is empty")
                    } else {
                        viewModel.onBlockInputChange(clip)
                    }
                },
            )
        }
    }

    state.blockStatus?.let { status ->
        FluentCard {
            FluentConsoleBox(text = status)
        }
    }
}
