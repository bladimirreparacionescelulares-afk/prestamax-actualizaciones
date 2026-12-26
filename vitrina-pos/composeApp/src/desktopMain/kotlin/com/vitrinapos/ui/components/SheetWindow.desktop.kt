package com.vitrinapos.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.window.DialogProperties

internal actual fun sheetDialogProperties(): DialogProperties = DialogProperties(usePlatformDefaultWidth = false)

@Composable
internal actual fun SheetWindowSetup() {}

@androidx.compose.runtime.Composable
internal actual fun activityNavBottom(): androidx.compose.ui.unit.Dp = androidx.compose.ui.unit.Dp(0f)
