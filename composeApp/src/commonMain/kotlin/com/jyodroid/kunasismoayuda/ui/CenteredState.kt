package com.jyodroid.kunasismoayuda.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * A list's loading / empty / error state, centred while it fits and **scrollable** when it doesn't (200%
 * font on a small phone under a tall header) — so Retry can never be pushed off screen, and pull-to-refresh
 * (which needs a scrollable child) works here too. Only [status] is a live region, so TalkBack announces
 * the state first; the optional [notice] comes after it and isn't re-announced. [bottomPadding] keeps the
 * content clear of a screen's ExtendedFAB.
 */
@Composable
fun CenteredState(
    bottomPadding: Dp = 88.dp,
    notice: (@Composable () -> Unit)? = null,
    status: @Composable () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val viewport = maxHeight
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .heightIn(min = viewport)
                .padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = bottomPadding),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) { status() }
            notice?.invoke()
        }
    }
}
