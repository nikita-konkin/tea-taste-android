package ru.teaform.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import ru.teaform.app.R
import ru.teaform.app.data.SyncState

/** Names how far the app gets on its way to the server. */
internal enum class Link(val brief: Int, val full: Int, val icon: ImageVector) {
    CHECKING(R.string.link_checking, R.string.link_checking, Icons.Rounded.CloudSync),
    ONLINE(R.string.link_online, R.string.link_online_long, Icons.Rounded.CloudDone),
    NO_INTERNET(R.string.link_no_internet, R.string.offline, Icons.Rounded.WifiOff),
    NO_SERVER(R.string.link_no_server, R.string.link_no_server_long, Icons.Rounded.CloudOff),
}

internal fun link(online: Boolean, answering: Boolean?) = when {
    !online -> Link.NO_INTERNET
    answering == null -> Link.CHECKING
    answering -> Link.ONLINE
    else -> Link.NO_SERVER
}

/** Shows the connection in the top bar and explains it when pressed. */
@Composable
internal fun LinkStatus(link: Link, status: SyncState?, check: suspend () -> Unit) {
    var explained by rememberSaveable { mutableStateOf(false) }
    val large = LocalDensity.current.fontScale > 1.4f
    val broken = link == Link.NO_INTERNET || link == Link.NO_SERVER
    val color = if (broken) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    TextButton({ explained = true }, Modifier.testTag("linkStatus").semantics { liveRegion = LiveRegionMode.Polite }) {
        Icon(link.icon, stringResource(link.brief).takeIf { large }, Modifier.size(if (large) 28.dp else 20.dp), color)
        if (!large) {
            Spacer(Modifier.size(6.dp))
            Text(stringResource(link.brief), color = color, maxLines = 1)
        }
    }
    if (explained) LinkSheet(link, status, check) { explained = false }
}

@Composable
private fun LinkSheet(link: Link, status: SyncState?, check: suspend () -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    PickerSheet(stringResource(R.string.link_title), close) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(link.icon, null)
                Text(stringResource(link.full), style = MaterialTheme.typography.bodyLarge)
            }
            Text(lastSync(status), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (link == Link.ONLINE) ErrorText(status?.error)
        }
        SheetButtons {
            SideButton(stringResource(R.string.cancel), run = close)
            MainButton(
                MainAction(stringResource(R.string.link_check), "checkLink", enabled = !checking && link != Link.NO_INTERNET) {
                    checking = true
                    scope.launch {
                        try {
                            check()
                        } finally {
                            checking = false
                        }
                    }
                },
            )
        }
    }
}
