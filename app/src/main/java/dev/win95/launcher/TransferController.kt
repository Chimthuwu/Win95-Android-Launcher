package dev.win95.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import dev.win95.launcher.bridge.Bridge
import dev.win95.launcher.bridge.BridgeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The Copying... windows: which operations there are, opening and cancelling them, and Update All. */
class TransferController(private val vm: LauncherViewModel, private val bridge: () -> Bridge?) {
    val log = Transfers()

    /** What the windows draw: [log], a few times a second at most. */
    var list by mutableStateOf<List<Transfer>>(emptyList())
        private set

    /** The PC stopped syncing because the user cancelled; Update All goes on. */
    var paused by mutableStateOf(false)

    init {
        vm.viewModelScope.launch {
            // A StateFlow only keeps the newest, so waiting here skips what came in between.
            log.all.collect {
                list = it
                delay(150)
            }
        }
        vm.viewModelScope.launch {
            while (true) {
                delay(15_000)
                if (log.all.value.any { it.active }) log.expire()
            }
        }
    }

    operator fun get(id: String) = list.firstOrNull { it.id == id }
    fun show(id: String) = vm.openWindow(WinKind.Copying(id))

    /** My Briefcase > Update All. */
    fun updateAll() {
        if (vm.bridgeState == BridgeState.OFF) {
            vm.message("My Briefcase", "The PC connection is off.\n\nTurn it on in Network Neighborhood, then press Update All again.", MsgIcon.Warning)
            return
        }
        val b = bridge()
        val pc = b?.files?.tracker?.briefcasePeer()
        if (b == null || pc == null) {
            log.begin(Transfer(Transfers.SYNC_WAITING, TransferKind.Sync, TransferPhase.Waiting, canCancel = true))
            refresh()
            show(Transfers.SYNC_WAITING)
        } else ask(b, pc.syncId, pc.reports)
    }

    private fun ask(b: Bridge, id: String, reports: Boolean) {
        if (!reports) {
            b.askSync(id)
            vm.message(
                "My Briefcase",
                "The PC was asked to synchronize.\n\nThis version of the PC app can't say how far it is. Files it copies are shown in My Briefcase.",
            )
            return
        }
        log.begin(Transfer(id, TransferKind.Sync, canCancel = true))
        paused = false
        refresh()
        show(id)
        b.askSync(id)
    }

    /** A PC's My Briefcase connected: do what was asked while there was none. */
    fun briefcaseConnected(id: String, reports: Boolean) {
        if (log[Transfers.SYNC_WAITING]?.active != true) return
        val b = bridge() ?: return
        val open = vm.windows.indexOfFirst { it.kind == WinKind.Copying(Transfers.SYNC_WAITING) }
        if (!reports) {
            log.remove(Transfers.SYNC_WAITING)
            if (open >= 0) vm.windows.removeAt(open)
            refresh()
            return ask(b, id, false)
        }
        log.rename(Transfers.SYNC_WAITING, id)
        log.update(id) { if (it.phase == TransferPhase.Waiting) it.copy(phase = TransferPhase.Preparing) else it }
        paused = false
        refresh()
        // The window goes along, wherever it is; one that was closed stays closed.
        if (open >= 0) {
            if (vm.windows.any { it.kind == WinKind.Copying(id) }) vm.windows.removeAt(open)
            else vm.windows[open] = vm.windows[open].copy(kind = WinKind.Copying(id))
        }
        b.askSync(id)
    }

    fun cancel(id: String) {
        if (!log.cancel(id)) return
        when {
            id == Transfers.SYNC_WAITING -> log.finish(id, TransferPhase.Cancelled, "Cancelled. The PC still synchronizes by itself when it is connected.")
            id == Transfers.UPDATE -> Unit // the download looks at it (WindowsUpdate)
            id.startsWith(Transfers.SYNC) -> bridge()?.cancelSync(id, log[id]?.run.orEmpty())
            else -> bridge()?.files?.cancel(id)
        }
        refresh()
    }

    /** Shows a change the user made at once, without the wait of the loop above. */
    fun refresh() {
        list = log.all.value
    }
}
