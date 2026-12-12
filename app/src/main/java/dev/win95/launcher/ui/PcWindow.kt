package dev.win95.launcher.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.remote.PcLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Network Neighborhood > Remote PC: pick the computer on your Wi-Fi, type its pairing code once, and control it. */
@Composable
fun RemotePcContent(vm: LauncherViewModel, close: () -> Unit) {
    var found by remember { mutableStateOf<List<PcLink.Pc>?>(null) }
    var search by remember { mutableIntStateOf(0) }
    var address by remember { mutableStateOf(vm.pcAddress) }
    var code by remember { mutableStateOf(vm.pcCode) }

    LaunchedEffect(search) {
        found = null
        val result = withContext(Dispatchers.IO) {
            try {
                PcLink.discover()
            } catch (_: Exception) {
                emptyList()
            }
        }
        found = result
        // Only one PC and nothing typed yet: pick it.
        if (address.isBlank() && result.size == 1) address = "${result[0].host}:${result[0].port}"
    }

    W95Text("Computers on this Wi-Fi:", size = 13.sp)
    Spacer(Modifier.height(4.dp))
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp, max = 140.dp)
            .bevel(raised = false, fill = W95.White)
            .padding(4.dp)
            .verticalScroll(rememberScrollState())
    ) {
        val list = found
        when {
            list == null -> W95Text("Searching...", size = 13.sp)
            list.isEmpty() -> W95Text(
                "None found. On the PC, open Phone Remote Control and tick \"Allow\", then Search again.",
                size = 13.sp,
                maxLines = 4,
            )
            else -> list.forEach { pc ->
                val value = "${pc.host}:${pc.port}"
                val picked = address == value
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(if (picked) LocalW95Theme.current.highlight else W95.White)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {
                            address = value
                        }
                        .padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PixelIcon(Art.computer, 24.dp)
                    Spacer(Modifier.width(8.dp))
                    W95Text("${pc.name}  (${pc.host})", size = 13.sp, color = if (picked) W95.White else W95.Black)
                }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    W95Text("Address:", size = 13.sp)
    W95TextField(address, { address = it }, Modifier.fillMaxWidth())
    Spacer(Modifier.height(6.dp))
    W95Text("Pairing code shown on the PC:", size = 13.sp)
    W95TextField(code, { code = it }, Modifier.fillMaxWidth())
    Spacer(Modifier.height(10.dp))

    val target = PcLink.parseAddress(address)
    val ready = target != null && PcLink.normalizeCode(code).length == PcLink.CODE_LENGTH
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        W95Button(onClick = { search++ }, minWidth = 0.dp) { W95Text("Search again") }
        W95Button(
            onClick = { target?.let { vm.connectPc(address, it.first, it.second, code) } },
            enabled = ready,
            isDefault = true,
            minWidth = 76.dp,
        ) { W95Text("Connect", color = if (ready) W95.Black else W95.Shadow) }
        W95Button(onClick = close, minWidth = 0.dp) { W95Text("Close") }
    }
    Box(Modifier.height(2.dp))
}
