package com.jyodroid.kunasismoayuda.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jyodroid.kunasismoayuda.resources.Res
import com.jyodroid.kunasismoayuda.resources.community_beta_notice
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The note at the top of a community-content list (aid board, Lost & Found, "I'm safe"): [unverified]
 * says the content is community-made — shown in EVERY country, Colombia included, since direct posts are
 * never reviewed anywhere — and, in a trial country ([Country.beta]), a second line that there are no local
 * moderators yet. Rendered as the first list item so it scrolls away instead of pinning screen space, and
 * AFTER the message in the empty/error states ([CenteredState]'s notice slot) so the state comes first.
 */
@Composable
fun CommunityNotice(
    unverified: StringResource,
    trialCountry: Boolean,
    modifier: Modifier = Modifier,
    /** Center inside a centred empty/error state; start-aligned (null) in a list. */
    textAlign: TextAlign? = null,
) {
    Column(modifier) {
        Text(
            text = stringResource(unverified),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = textAlign,
        )
        if (trialCountry) {
            Text(
                text = stringResource(Res.string.community_beta_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
                textAlign = textAlign,
            )
        }
    }
}
