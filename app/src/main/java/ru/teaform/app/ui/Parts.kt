package ru.teaform.app.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import ru.teaform.app.R
import kotlin.math.roundToInt

/** Remembers where each part of a long form begins. */
internal class Parts {
    private val places = mutableStateMapOf<Int, Int>()

    fun listed() = places.entries.sortedBy { it.value }.map { it.key to it.value }

    @Composable
    fun Start(title: Int) {
        Section(stringResource(title), Modifier.onPlaced { places[title] = it.positionInParent().y.roundToInt() })
        DisposableEffect(title) { onDispose { places.remove(title) } }
    }
}

/** Opens the list of parts and brings the chosen one to the top. */
@Composable
internal fun PartsButton(parts: Parts, scroll: ScrollState) {
    val scope = rememberCoroutineScope()
    var open by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.testTag("openParts")) { SideButton(stringResource(R.string.sections)) { open = true } }
    if (open) {
        PickerSheet(stringResource(R.string.sections), { open = false }) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                parts.listed().forEach { (title, place) ->
                    OptionRow(stringResource(title), Modifier.testTag("part-${parts.listed().indexOf(title to place)}")) {
                        open = false
                        scope.launch { scroll.animateScrollTo(place) }
                    }
                }
            }
        }
    }
}
