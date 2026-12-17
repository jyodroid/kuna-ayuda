package com.jyodroid.kunasismoayuda.ui.platform

import androidx.compose.runtime.Composable

// Desktop has no push channel.
actual fun createPushMessaging(): PushMessaging = UnsupportedPush

@Composable
actual fun rememberNotificationPermission(onResult: (granted: Boolean) -> Unit): NotificationPermission =
    NoNotificationPermission
