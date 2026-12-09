package de.batterymonitor.app

import android.widget.Toast
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import de.batterymonitor.app.ble.BatteryMonitorState

/** A gesture starts a manual scoped read, never a new battery test.
 * Charts and the horizontal pager also need a vertical nested-scroll source;
 * it consumes no scroll distance, leaving the refresh indicator in control.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Bm2PullToRefresh(
    vm: Bm2ViewModel,
    state: BatteryMonitorState,
    scope: HistorySyncScope,
    german: Boolean,
    modifier: Modifier = Modifier,
    nonScrollingContent: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    fun tr(de: String, en: String) = if (german) de else en
    fun notify(message: String) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    val crankOnly = scope == HistorySyncScope.LATEST_START_ONLY
    val phase by (if (crankOnly) vm.crankManualSync else vm.historyManualSync).collectAsState()
    val active by vm.historySyncSessionActive.collectAsState()
    var requested by remember(vm, vm.preferredAddress, scope) { mutableStateOf(false) }
    var previousCrankRevision by remember(vm, vm.preferredAddress, scope) { mutableLongStateOf(0L) }
    val refreshing = (active && (requested || phase == HistoryManualSyncPhase.CONNECTING ||
        phase == HistoryManualSyncPhase.READING)) ||
        (if (crankOnly) state.crankLoading else state.historyLoading)
    val refresh: () -> Unit = {
        val before = vm.state.value.crankResultRevision
        val blocker = vm.startManualSync(scope)
        if (blocker == HistorySyncBlocker.NONE) {
            previousCrankRevision = before
            requested = true
        } else {
            historySyncBlockerMessage(blocker, german)?.let { notify(it) }
        }
    }

    LaunchedEffect(requested, active, phase) {
        if (requested && !active) {
            requested = false
            when (phase) {
                HistoryManualSyncPhase.SUCCESS -> if (crankOnly && vm.state.value.crankResultRevision == previousCrankRevision) {
                    notify(tr("Keine neue Startkurve verfügbar.", "No new cranking curve available."))
                }
                HistoryManualSyncPhase.ERROR -> notify(tr("Aktualisierung fehlgeschlagen. Bitte erneut versuchen.",
                    "Refresh failed. Please try again."))
                else -> Unit
            }
        }
    }

    val verticalSource = if (nonScrollingContent) {
        Modifier.scrollable(rememberScrollableState { 0f }, Orientation.Vertical)
    } else Modifier
    PullToRefreshBox(
        isRefreshing = refreshing,
        onRefresh = refresh,
        modifier = modifier.semantics {
            customActions = listOf(CustomAccessibilityAction(tr("Aktualisieren", "Refresh")) {
                refresh()
                true
            })
        },
    ) {
        Box(Modifier.fillMaxSize().then(verticalSource)) { content() }
    }
}
