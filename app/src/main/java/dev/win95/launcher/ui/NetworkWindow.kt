package dev.win95.launcher.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dev.win95.launcher.LauncherViewModel
import dev.win95.launcher.bridge.BridgeState
import dev.win95.launcher.remote.PcLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Shows the code grouped in fours without the dashes being part of what's typed. */
private val CodeDashes = VisualTransformation { text ->
    val length = text.length
    val shown = PcLink.groupCode(text.text)
    TransformedText(
        AnnotatedString(shown),
        object : OffsetMapping {
            override fun originalToTransformed(offset: Int) =
                if (offset == 0) 0 else (offset + (offset - 1) / 4).coerceAtMost(shown.length)

            override fun transformedToOriginal(offset: Int) = (offset - offset / 5).coerceIn(0, length)
        },
    )
}

/**
 * Network Neighborhood: the one place for the PC. Connect to it once; from then on the PC can arrange
 * this phone, and the phone can see and control the PC.
 */
@Composable
internal fun NetworkContent(vm: LauncherViewModel, close: () -> Unit) {
    var browser by remember { mutableStateOf(false) }
    val maxHeight = (LocalConfiguration.current.screenHeightDp - 210).coerceAtLeast(130).dp

    Column(Modifier.fillMaxWidth().heightIn(max = maxHeight).verticalScroll(rememberScrollState())) {
        BridgeStatus(vm)
        val linked = vm.linkedPc
        LaunchedEffect(linked) { if (linked == null) { vm.loadAwayPc(); vm.checkAwayPc() } }
        LaunchedEffect(Unit) { vm.loadWake() }
        if (linked != null) {
            LinkedContent(vm, linked)
            vm.wakeName?.let { WakeContent(vm, it) }
        } else {
            vm.awayPc?.let { AwayContent(vm, it) }
            vm.wakeName?.let { WakeContent(vm, it) }
            PickPc(vm)
        }
        Announce(vm.linkError)
        vm.linkError?.let {
            Spacer(Modifier.height(6.dp))
            W95Text(it, size = 13.sp, color = Color(0xFFB00000), maxLines = 4)
        }
        Spacer(Modifier.height(8.dp))
        W95Checkbox(browser, "Use a web browser instead", { browser = it })
        if (browser) BrowserBridge(vm)
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        W95Button(onClick = close, minWidth = 76.dp) { W95Text("Close") }
    }
}

/** Why a switched-on PC connection isn't open right now, or why it went off. Nothing while all is well. */
@Composable
private fun BridgeStatus(vm: LauncherViewModel) {
    val state = vm.bridgeState
    val text = when (state) {
        BridgeState.ON -> null
        BridgeState.OFF -> vm.bridgeError?.takeIf { it != vm.linkError }
        BridgeState.WAITING -> "Disconnected. Reconnects when the phone is back on your Wi-Fi."
        BridgeState.OTHER_NETWORK -> "Disconnected: this is a different network. Reconnects when the phone is back on your own."
        BridgeState.RECONNECTING -> "Reconnecting..."
        BridgeState.STOPPED -> "Disconnected: couldn't reconnect to your PC. Check that Win95 Launcher Bridge is running on it, or choose Use here if this is your own Wi-Fi."
        BridgeState.UNSURE -> "Disconnected. This looks like your Wi-Fi, but the phone can't be sure. Use the PC connection here?"
    }
    Announce(text)
    if (text == null) return
    W95Text(text, size = 13.sp, color = if (state == BridgeState.OFF) Color(0xFFB00000) else W95.Black, maxLines = 4)
    if (state != BridgeState.OFF) {
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
            W95Button(onClick = { vm.toggleBridge(false) }, minWidth = 76.dp) { W95Text("Turn off") }
            when (state) {
                BridgeState.STOPPED -> {
                    W95Button(onClick = { vm.toggleBridge(true) }, minWidth = 76.dp) { W95Text("Use here") }
                    W95Button(onClick = { vm.retryBridge() }, minWidth = 76.dp) { W95Text("Try again") }
                }
                BridgeState.UNSURE -> W95Button(onClick = { vm.toggleBridge(true) }, minWidth = 76.dp) { W95Text("Use here") }
                else -> {}
            }
        }
    }
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun LinkedContent(vm: LauncherViewModel, pc: LauncherViewModel.LinkedPc) {
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        PixelIcon(Art.remotePc, 32.dp)
        Spacer(Modifier.width(10.dp))
        W95Text(
            "Connected to ${pc.name}.\n" +
                if (vm.bridgeClients > 0) "The PC is showing this phone." else "Open Win95 Launcher Bridge on the PC to arrange this phone.",
            size = 13.sp,
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(8.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        W95Button(onClick = { vm.unlinkPc() }, minWidth = 76.dp) { W95Text("Disconnect") }
        W95Button(onClick = { vm.controlPc() }, isDefault = true) { W95Text("Control PC") }
    }
    Spacer(Modifier.height(10.dp))
    W95Text("To control this phone from the PC, press Control Phone there, then this, and scan its code:", size = 13.sp, maxLines = 4)
    Spacer(Modifier.height(4.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        W95Button(onClick = { vm.openPcControlSettings() }) { W95Text("Let PC control phone...") }
    }
}

/** The PC paired earlier, reachable over the internet. */
@Composable
private fun AwayContent(vm: LauncherViewModel, pc: LauncherViewModel.AwayPc) {
    val online = vm.awayOnline
    Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
        PixelIcon(Art.remotePc, 32.dp)
        Spacer(Modifier.width(10.dp))
        W95Text(
            if (vm.pcForgot) "${pc.name}: reconnect on Wi-Fi\nIt has forgotten this phone. Press Connect below."
            else "${pc.name}: " + when (online) {
                null -> "checking..."
                true -> "online"
                false -> "offline"
            } + (vm.awayError?.let { "\n$it" } ?: ""),
            size = 13.sp,
            maxLines = 4,
            modifier = Modifier.weight(1f),
        )
    }
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        W95Button(onClick = { vm.forgetPc() }, minWidth = 0.dp) { W95Text("Forget") }
        W95Button(onClick = { vm.checkAwayPc() }, minWidth = 0.dp) { W95Text("Refresh") }
        W95Button(onClick = { vm.controlAwayPc() }, enabled = online == true, isDefault = true) {
            W95Text("Control PC", color = if (online == true) W95.Black else W95.Shadow)
        }
    }
    Spacer(Modifier.height(10.dp))
}

/** Wake-on-LAN, for a PC that is asleep or off. */
@Composable
private fun WakeContent(vm: LauncherViewModel, name: String) {
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
        W95Button(onClick = { vm.wakePc() }, minWidth = 0.dp) { W95Text("Wake up $name") }
    }
    Announce(vm.wakeNote)
    vm.wakeNote?.let {
        Spacer(Modifier.height(4.dp))
        W95Text(it, size = 13.sp, maxLines = 3)
    }
    Spacer(Modifier.height(8.dp))
}

/** Pick the computer on your Wi-Fi and type its code (once). */
@Composable
private fun PickPc(vm: LauncherViewModel) {
    var found by remember { mutableStateOf<List<PcLink.Pc>?>(null) }
    var search by remember { mutableIntStateOf(0) }
    var address by remember { mutableStateOf(vm.pcAddress) }
    var code by remember { mutableStateOf(PcLink.typedCode(vm.pcCode)) }
    var scanError by remember { mutableStateOf<String?>(null) }
    var typing by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current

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
        // Only one PC, and not the one in the box (nothing yet, or its address changed): pick it.
        if (result.size == 1 && result.none { "${it.host}:${it.port}" == address }) address = "${result[0].host}:${result[0].port}"
    }

    // Google's scanner: it uses the camera in its own screen, so the launcher needs no permission.
    fun scan() {
        scanError = null
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { result ->
                val invite = PcLink.parseInvite(result.rawValue.orEmpty())
                if (invite == null) {
                    scanError = "That isn't the code from Win95 Launcher Bridge."
                } else {
                    address = "${invite.host}:${invite.port}"
                    code = invite.code
                    vm.linkPc(address, invite.name, invite.host, invite.port, invite.code)
                }
            }
            .addOnFailureListener {
                scanError = "Couldn't open the scanner. Try again in a minute, or type the code below."
                typing = true
            }
    }

    W95Text("On the PC, open Win95 Launcher Bridge and tick \"Allow\". Then:", size = 13.sp, maxLines = 3)
    Spacer(Modifier.height(6.dp))
    W95Button(onClick = { scan() }, enabled = !vm.linking, isDefault = true, modifier = Modifier.fillMaxWidth()) {
        W95Text(if (vm.linking) "Connecting..." else "Scan QR code")
    }
    Announce(scanError)
    scanError?.let {
        Spacer(Modifier.height(4.dp))
        W95Text(it, size = 13.sp, color = Color(0xFFB00000), maxLines = 3)
    }
    Spacer(Modifier.height(6.dp))
    // A failed try from the scan has to show its way out too.
    if (!typing && vm.linkError == null) {
        W95Button(onClick = { typing = true }, modifier = Modifier.fillMaxWidth()) { W95Text("No camera? Type the code") }
        return
    }

    W95Text("Or pick it from this Wi-Fi:", size = 13.sp)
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
                "None found. On the PC, open Win95 Launcher Bridge and tick \"Allow\", then Search again.",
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
                        .press(role = Role.RadioButton) {
                            address = value
                        }
                        .semantics { selected = picked }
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
    W95Text("Address:", size = 13.sp, modifier = Modifier.unread())
    W95TextField(address, { address = it }, Modifier.fillMaxWidth(), label = "PC address")
    Spacer(Modifier.height(6.dp))
    W95Text("Pairing code shown on the PC:", size = 13.sp, modifier = Modifier.unread())
    // Always capitals, and the dashes appear by themselves.
    W95TextField(
        code,
        { code = PcLink.typedCode(it) },
        Modifier.fillMaxWidth(),
        keyboard = KeyboardOptions(
            capitalization = KeyboardCapitalization.Characters,
            autoCorrectEnabled = false,
            keyboardType = KeyboardType.Ascii,
        ),
        visual = CodeDashes,
        label = "Pairing code shown on the PC",
    )
    Spacer(Modifier.height(10.dp))

    val target = PcLink.parseAddress(address)
    val ready = target != null && code.length == PcLink.CODE_LENGTH && !vm.linking
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
        W95Button(onClick = { search++ }, minWidth = 0.dp) { W95Text("Search again") }
        W95Button(
            onClick = {
                target?.let { (host, port) ->
                    val name = found?.firstOrNull { it.host == host }?.name ?: host
                    vm.linkPc(address, name, host, port, code)
                }
            },
            enabled = ready,
            minWidth = 76.dp,
        ) { W95Text(if (vm.linking) "Connecting..." else "Connect", color = if (ready) W95.Black else W95.Shadow) }
    }
}

/** For a PC without the desktop app: its browser opens the address and code shown here. */
@Composable
private fun BrowserBridge(vm: LauncherViewModel) {
    LaunchedEffect(vm.bridgeEnabled) { vm.refreshBridgeAddress() }
    W95Checkbox(vm.bridgeState != BridgeState.OFF, "Allow", { vm.toggleBridge(it) })

    if (vm.bridgeEnabled) {
        Spacer(Modifier.height(6.dp))
        Column(Modifier.fillMaxWidth().bevel(raised = false, fill = W95.White).padding(10.dp)) {
            W95Text("Open this in your PC's browser", size = 12.sp, color = W95.Shadow)
            val alias = vm.bridgeAlias
            val port = vm.bridgeAddress.substringAfterLast(':', "")
            if (alias != null && !vm.bridgeAddress.startsWith("(")) {
                W95Text("http://$alias:$port", size = 17.sp, bold = true, maxLines = 2)
                W95Text("or http://" + vm.bridgeAddress, size = 13.sp, maxLines = 2)
            } else {
                W95Text(
                    if (vm.bridgeAddress.startsWith("(")) vm.bridgeAddress else "http://" + vm.bridgeAddress,
                    size = 17.sp, bold = true, maxLines = 2,
                )
            }
            Spacer(Modifier.height(8.dp))
            W95Text("Any browser on a PC on this Wi-Fi", size = 12.sp, color = W95.Shadow, maxLines = 2)
            Spacer(Modifier.height(8.dp))
            W95Text("Pairing code", size = 12.sp, color = W95.Shadow)
            W95Text(vm.bridgeToken, size = 22.sp, bold = true, modifier = Modifier.readAs(spelled(vm.bridgeToken)))
            Spacer(Modifier.height(8.dp))
            W95Text(
                if (vm.bridgeClients == 0) "No PC connected." else "${vm.bridgeClients} PC connected.",
                size = 13.sp,
            )
        }
        Spacer(Modifier.height(8.dp))
        W95Text("Name for this phone (optional; only you see it)", size = 12.sp, maxLines = 2)
        Spacer(Modifier.height(4.dp))
        var name by remember { mutableStateOf(vm.aliasName) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            W95TextField(name, { name = it }, Modifier.weight(1f), onDone = { vm.setAlias(name) }, label = "Name for this phone")
            Spacer(Modifier.width(4.dp))
            W95Text(".local")
            Spacer(Modifier.width(6.dp))
            W95Button(onClick = { vm.setAlias(name) }) { W95Text("Set") }
        }
        Spacer(Modifier.height(8.dp))
        W95Text(
            "Only use this on a network you trust. The connection is not encrypted, so it closes " +
                "when the phone leaves this network, and turns off if no PC connects for 30 minutes.",
            size = 12.sp,
            maxLines = 5,
        )
    }
}
