package dev.androkern.app.migrate

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexLoader
import dev.androkern.app.ui.HexLoopVariant
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.HexStateMark
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.SectionLabel
import dev.androkern.app.ui.StageRow
import dev.androkern.app.ui.StageState
import dev.androkern.installer.migrate.Estimate
import dev.androkern.installer.migrate.Item
import dev.androkern.installer.migrate.Selection
import dev.androkern.installer.migrate.Sensitive

/** Where the flow cannot navigate itself: the host (Settings) wires these. Null hides the button. */
class MigrateHooks(val openStorage: (() -> Unit)? = null, val checkUpdates: (() -> Unit)? = null, val openTerminal: (() -> Unit)? = null)

/** The "Move to another device" flow, one screen per [Step] (design boards PhoneMigrate* and TabletMigrate*). */
@Composable
fun MigrateFlow(c: MigrateController, onClose: () -> Unit, hooks: MigrateHooks = MigrateHooks()) {
    val ui = c.ui
    Column(Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (ui.step) {
            Step.ChooseRole -> ChooseRole(c, onClose)
            Step.SendWaiting -> SendWaiting(ui, c)
            Step.ReceiveEntry -> ReceiveEntry(ui, c)
            Step.Connecting -> Connecting(ui, c)
            Step.Confirm -> ConfirmWords(ui, c)
            Step.Choose -> Choose(ui, c)
            Step.WaitingForChoice -> Working("Waiting for ${ui.peer?.name ?: "the other device"}", "The old device is choosing what to bring.", c::cancel)
            Step.PlanAsk -> PlanAsk(ui, c)
            Step.Progress -> Progress(ui, c)
            Step.Interrupted -> Interrupted(ui, c)
            Step.Done -> Done(ui, c, onClose, hooks)
            Step.Error -> ErrorScreen(ui, c, onClose, hooks)
        }
    }
}

/** The two device chips of the design: this device and the other one, with a caption each ("Sending"/"Receiving", "This device"/"Other device"). */
@Composable private fun DeviceChips(me: String, other: String, meCaption: String, otherCaption: String) {
    val col = Ak.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((i, p) in listOf(me to meCaption, other to otherCaption).withIndex()) {
            Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(col.surf).padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(p.first, color = col.text, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, maxLines = 1)
                Text(p.second, color = col.muted, fontSize = 12.sp)
            }
            if (i == 0) Text("\u2194", color = col.muted, fontSize = 18.sp)
        }
    }
}

@Composable private fun Title(t: String, sub: String? = null) {
    val c = Ak.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t, color = c.text, fontWeight = FontWeight.Bold, fontSize = 22.sp)
        if (sub != null) Text(sub, color = c.muted, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

@Composable private fun Note(text: String, warn: Boolean = false) {
    val c = Ak.colors
    Text(text, color = if (warn) c.amber else c.muted, fontSize = 13.sp, lineHeight = 19.sp,
        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(c.surf).padding(12.dp))
}

@Composable private fun Working(title: String, sub: String, onCancel: () -> Unit) {
    Title(title, sub)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { HexLoader(72.dp, HexLoopVariant.Pulse) }
    AkButton("Cancel", onCancel, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun Connecting(ui: MigrateUi, c: MigrateController) {
    val found = ui.peer?.name
    Title(if (ui.role == Role.Receiver) "Receive a setup" else "Send my setup", "Looking on your Wi-Fi\u2026")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { HexLoader(72.dp, HexLoopVariant.Pulse) }
    AkCard {
        StageRow(if (found != null) "Found $found" else "Finding the other device", if (found != null) StageState.Done else StageState.Active)
        StageRow("Secure connection", if (found != null) StageState.Done else StageState.Pending, "checking the code")
        StageRow("Compare words", StageState.Pending)
    }
    AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun ChooseRole(c: MigrateController, onClose: () -> Unit) {
    Title("Move to another device", "Send your files and settings to a new phone or tablet, directly over your Wi-Fi. Nothing goes through the internet or any server.")
    AkCard {
        Text("Send my setup", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("This is the device that has your data. You choose what to send. It is only read, never changed.", color = Ak.colors.muted, fontSize = 14.sp)
        AkButton("Send my setup", { c.chooseRole(Role.Sender) }, Modifier.fillMaxWidth())
    }
    AkCard {
        Text("Receive a setup", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("This is the new device. It waits for a code from the old one. Your current files here are kept aside until you delete them.", color = Ak.colors.muted, fontSize = 14.sp)
        AkButton("Receive a setup", { c.chooseRole(Role.Receiver) }, Modifier.fillMaxWidth(), BtnKind.Outline)
    }
    Note("Both devices need AndroKern, a compatible version, and the same Wi-Fi. Keep them plugged in for large transfers, and close terminals first.")
    AkButton("Close", onClose, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun SendWaiting(ui: MigrateUi, c: MigrateController) {
    val col = Ak.colors
    Title("Send my setup")
    DeviceChips(c.deviceInfo.name, ui.peer?.name ?: "Waiting\u2026", "This device", "Other device")
    Text("On the new device choose Receive a setup, then scan this code or type the digits.", color = col.muted, fontSize = 14.sp, lineHeight = 20.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { QrImage(ui.qr, 200.dp) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        ui.code.forEachIndexed { i, ch ->
            if (i == 3) Text("", Modifier.padding(horizontal = 4.dp))
            Text("$ch", fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = col.text, textAlign = TextAlign.Center,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(col.surf2).padding(horizontal = 10.dp, vertical = 8.dp))
        }
    }
    Text("${MigrateText.clock(ui.secondsLeft)} until the code expires", color = col.amber, fontFamily = MonoFamily, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Text("Waiting for the other device\u2026", color = col.muted, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Note("Address ${ui.address}. If the new device cannot find this one, type this address there. A hotspot on either device works too.")
    AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun ReceiveEntry(ui: MigrateUi, c: MigrateController) {
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    Title("Receive a setup", "Scan or type the code. Open Move to another device on the old device, choose Send my setup, and scan the code it shows.")
    if (c.scanner.available) AkButton("Scan the QR code", { c.scanner.scan { text -> dev.androkern.installer.migrate.PairingPayload.parse(text)?.let { p -> c.startReceive("", "", p) } } }, Modifier.fillMaxWidth(), BtnKind.Tonal)
    else Note("Scanning the QR code is not available in this version: type the code below. Typed codes show four words to compare instead of three.")
    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(), label = { Text("or type the 6-digit code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
    if (ui.discovered.isNotEmpty()) AkCard {
        Text("Devices found on your Wi-Fi", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        ui.discovered.forEach { d ->
            Text("${d.deviceName}  ${d.host}:${d.port}", color = if (address == "${d.host}:${d.port}") Ak.colors.acc else Ak.colors.text, fontFamily = MonoFamily, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clickable { address = "${d.host}:${d.port}" }.padding(vertical = 10.dp))
        }
    } else Note("Looking for devices on this network\u2026 You can also type the address shown on the old device.")
    OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Address (host:port)") }, singleLine = true)
    AkButton("Find the other device", { c.startReceive(address, code) }, Modifier.fillMaxWidth(), enabled = code.length == 6 && address.isNotEmpty())
    AkButton("Back", c::back, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun ConfirmWords(ui: MigrateUi, c: MigrateController) {
    val col = Ak.colors
    val me = c.deviceInfo.name; val other = ui.peer?.name ?: "other device"
    val sending = ui.role == Role.Sender
    Title("Check the other device", "Do the words match?")
    DeviceChips(me, other, if (sending) "Sending" else "Receiving", if (sending) "Receiving" else "Sending")
    Text("Both screens must show exactly the same ${if (ui.words.size == 4) "four" else "three"} words before anything is sent. If not, stop: someone else may be on your network.", color = col.muted, fontSize = 14.sp, lineHeight = 20.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        ui.words.forEach { w -> Text(w, color = col.acc, fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(col.accTint).padding(horizontal = 14.dp, vertical = 10.dp)) }
    }
    Note("Nothing is sent until both devices confirm.", warn = false)
    ui.notes.forEach { Note(it) }
    if (ui.localConfirmed) { Note("Waiting for the other device to confirm\u2026"); AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Tonal) }
    else {
        AkButton("Confirm: they match", { c.confirmWords(true) }, Modifier.fillMaxWidth())
        AkButton("These don't match", { c.confirmWords(false); c.cancel() }, Modifier.fillMaxWidth(), BtnKind.Danger)
    }
}

@Composable private fun CheckRow(title: String, sub: String?, size: Long?, on: Boolean, enabled: Boolean = true, warn: Boolean = false, onChange: (Boolean) -> Unit) {
    val col = Ak.colors
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!on) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Checkbox(on, { onChange(it) }, enabled = enabled, colors = CheckboxDefaults.colors(checkedColor = col.acc, checkmarkColor = col.accInk, uncheckedColor = col.line))
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) col.text else col.muted, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            if (sub != null) Text(sub, color = if (warn) col.amber else col.muted, fontSize = 12.5.sp, lineHeight = 17.sp)
        }
        if (size != null) Text(MigrateText.size(size), color = col.muted, fontFamily = MonoFamily, fontSize = 13.sp)
    }
}

@Composable private fun Choose(ui: MigrateUi, c: MigrateController) {
    val inv = ui.inventory
    if (inv == null) { Working("Looking at your files\u2026", "Measuring what can be brought.", c::cancel); return }
    var sel by remember { mutableStateOf(ui.selection ?: Selection.default()) }
    var error by remember { mutableStateOf<String?>(null) }
    var askKeys by remember { mutableStateOf<Sensitive?>(null) }
    fun toggle(i: Item, on: Boolean) {
        var items = if (on) sel.items + i else sel.items - i
        if (on && i == Item.SYSTEM_FULL) items -= Item.PACKAGE_LIST
        if (on && i == Item.PACKAGE_LIST) items -= Item.SYSTEM_FULL
        sel = sel.copy(items = items)
    }
    fun payload(): Long = sel.items.sumOf { inv.itemBytes[it] ?: 0L } - (if (Item.HOME in sel.items) sel.homeExcludes.sumOf { ex -> inv.homeFolders.firstOrNull { it.first == ex }?.second ?: 0L } else 0L) + sel.sensitive.sumOf { inv.sensitiveBytes[it] ?: 0L }
    Title("Choose what to send", "Sizes are before sending. The new device checks it has room before anything starts.")
    AkCard {
        inv.itemBytes.forEach { (item, size) ->
            CheckRow(item.title, when (item) {
                Item.SYSTEM_FULL -> "Everything installed, including your password hash. Same processor type only."
                Item.PACKAGE_LIST -> "The new device reinstalls the same packages fresh. Smaller, works across Debian versions."
                Item.DOTFILES -> "zsh, Oh My Zsh, Powerlevel10k and other config, without your documents."
                Item.HOME -> if (inv.homeFolders.isNotEmpty()) "${inv.homeFolders.count { it.first !in sel.homeExcludes }} of ${inv.homeFolders.size} folders picked" else null
                else -> null
            }, size, item in sel.items) { toggle(item, it) }
        }
        if (Item.HOME in sel.items && inv.homeFolders.isNotEmpty()) {
            SectionLabel("Pick folders")
            inv.homeFolders.forEach { (path, size) -> CheckRow(path.substringAfter('/'), null, size, path !in sel.homeExcludes) { on -> sel = sel.copy(homeExcludes = if (on) sel.homeExcludes - path else sel.homeExcludes + path) } }
            Text("Hidden files (dotfiles) are always included with Shell and dotfiles.", color = Ak.colors.muted, fontSize = 12.sp)
        }
    }
    if (inv.sensitiveBytes.isNotEmpty()) AkCard {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Sensitive items", color = Ak.colors.amber, fontWeight = FontWeight.Bold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Pill(if (sel.sensitive.isEmpty()) "off" else "on", if (sel.sensitive.isEmpty()) PillKind.Neutral else PillKind.Warn)
        }
        Text("Off by default. Only bring them if you trust this network and the new device. The other device must confirm.", color = Ak.colors.muted, fontSize = 13.sp)
        inv.sensitiveBytes.forEach { (s, size) -> CheckRow(s.title, s.warning, size, s in sel.sensitive, warn = true) { on -> if (on) askKeys = s else sel = sel.copy(sensitive = sel.sensitive - s) } }
    }
    val bytes = payload().coerceAtLeast(0)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Ak.colors.surf).padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Column { SectionLabel("Total"); Text(MigrateText.size(bytes), color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 20.sp) }
        Column(horizontalAlignment = Alignment.End) { SectionLabel("Time"); Text("about ${MigrateText.eta(Estimate.seconds(bytes)).removeSuffix(" left")}", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 20.sp) }
    }
    Note("Typical Wi-Fi speed is assumed. Large homes: untick folders you do not need.")
    error?.let { Note(it, warn = true) }
    AkButton("Start sending", { error = c.select(sel) }, Modifier.fillMaxWidth())
    AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Tonal)
    askKeys?.let { s ->
        AlertDialog(onDismissRequest = { askKeys = null }, containerColor = Ak.colors.surf, titleContentColor = Ak.colors.text, textContentColor = Ak.colors.muted, shape = RoundedCornerShape(24.dp),
            title = { Text("Send your private keys?") },
            text = { Text("${s.title} are part of this: SSH keys, GPG keys and browser profiles (saved logins) are sensitive. They are sent encrypted, but anyone who confirms the transfer on the new device gets them. Only continue if the new device is yours.") },
            confirmButton = { AkButton("Include private keys", { sel = sel.copy(sensitive = sel.sensitive + s); askKeys = null }, Modifier.widthIn(min = 120.dp), BtnKind.Danger) },
            dismissButton = { AkButton("Leave them out", { askKeys = null }, Modifier.widthIn(min = 120.dp), BtnKind.Tonal) })
    }
}

@Composable private fun PlanAsk(ui: MigrateUi, c: MigrateController) {
    val p = ui.plan
    Title("Receive from ${ui.peer?.name ?: "the other device"}?", p?.let { "${MigrateText.size(it.payloadBytes)} in ${it.fileCount} files." })
    Note("Your current files here are kept as *.before-restore until you delete them. Nothing is replaced until everything arrived and checked out.")
    ui.space?.let { Note("The new device has ${MigrateText.size(it.free)} free; about ${MigrateText.size(it.needed)} needed${if (it.ok) ": enough." else "."}", warn = !it.ok) }
    AkButton("Start receiving", { c.acceptPlan(true) }, Modifier.fillMaxWidth(), enabled = ui.space?.ok != false)
    AkButton("Decline", { c.acceptPlan(false) }, Modifier.fillMaxWidth(), BtnKind.Danger)
}

@Composable private fun Progress(ui: MigrateUi, c: MigrateController) {
    val col = Ak.colors
    val sending = ui.role == Role.Sender
    var confirmCancel by remember { mutableStateOf(false) }
    Title(if (ui.total == 0L) "Waiting for the ${if (sending) "new" else "old"} device" else if (sending) "Sending your setup" else "Receiving your setup")
    DeviceChips(c.deviceInfo.name, ui.peer?.name ?: "other device", if (sending) "Sending" else "Receiving", if (sending) "Receiving" else "Sending")
    AkCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("${ui.percent}%", color = col.text, fontWeight = FontWeight.Bold, fontSize = 34.sp)
            Text(if (ui.paused) "paused" else MigrateText.speed(ui.bytesPerSecond), color = if (ui.paused) col.amber else col.muted, fontFamily = MonoFamily, fontSize = 13.sp)
        }
        AkBar(ui.fraction)
        if (ui.total > 0) Text("${MigrateText.size(ui.done)} of ${MigrateText.size(ui.total)}  \u00b7  ${if (ui.paused) "resume when ready" else MigrateText.eta(ui.etaSeconds)}", color = col.muted, fontFamily = MonoFamily, fontSize = 12.sp)
    }
    if (ui.peerPaused) Note("The other device paused the transfer.")
    if (ui.total > 0 && ui.done >= ui.total) Note("Verifying and putting everything in place on the new device\u2026")
    Note(if (sending) "Keep this screen on if you can. A notification keeps the transfer running if you switch apps." else "Files are checked as they arrive and only put in place at the end, so a cancel leaves the new device untouched.")
    AkButton(if (ui.paused) "Resume" else "Pause", c::togglePause, Modifier.fillMaxWidth(), BtnKind.Tonal)
    AkButton("Cancel transfer", { confirmCancel = true }, Modifier.fillMaxWidth(), BtnKind.Danger)
    if (confirmCancel) AlertDialog(onDismissRequest = { confirmCancel = false }, containerColor = col.surf, titleContentColor = col.text, textContentColor = col.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Cancel the transfer?") },
        text = { Text(if (sending) "Nothing has been changed on the new device, and your data here is untouched. You can start again later; finished parts are not reused." else "Nothing has been changed on this device. You can start again later; finished parts are not reused.") },
        confirmButton = { AkButton("Cancel transfer", { confirmCancel = false; c.cancel() }, Modifier.widthIn(min = 120.dp), BtnKind.Danger) },
        dismissButton = { AkButton(if (sending) "Keep sending" else "Keep receiving", { confirmCancel = false }, Modifier.widthIn(min = 120.dp), BtnKind.Tonal) })
}

@Composable private fun Interrupted(ui: MigrateUi, c: MigrateController) {
    val where = if (ui.total > 0) "The Wi-Fi dropped at ${ui.percent}% (${MigrateText.size(ui.done)} of ${MigrateText.size(ui.total)}). " else ""
    Title("Connection lost", where + "When the devices see each other again the transfer continues from where it stopped; nothing is sent twice. Stay on the same Wi-Fi.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { HexStateMark(HexState.Paused, 64.dp) }
    Text(if (ui.reconnectAttempt > 0) "Retrying\u2026 attempt ${ui.reconnectAttempt}" else "Waiting for the other device\u2026", color = Ak.colors.muted, fontFamily = MonoFamily, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    AkButton("Cancel transfer", c::cancel, Modifier.fillMaxWidth(), BtnKind.Danger)
    if (ui.role == Role.Receiver) AkButton("Cancel and discard what arrived", { c.discardPartial(); c.cancel() }, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun Done(ui: MigrateUi, c: MigrateController, onClose: () -> Unit, hooks: MigrateHooks) {
    val col = Ak.colors
    var confirmDelete by remember { mutableStateOf(false) }
    val receiver = ui.role == Role.Receiver
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { HexStateMark(HexState.Done, 36.dp); Pill("Done", PillKind.Good); Text(if (receiver) "Your setup arrived" else "Transfer complete", color = col.text, fontWeight = FontWeight.Bold, fontSize = 22.sp) }
    Text(MigrateText.doneLine(ui.total, ui.durationSeconds), color = col.muted, fontSize = 14.sp)
    if (receiver) {
        if (ui.keptPrevious.isNotEmpty()) Note("Your previous data on this device is kept as ${ui.keptPrevious.joinToString(", ")} until you delete it.")
        Note("Next: open the terminal, or set up the desktop add-on from Home. If you brought the package list, reinstall from it in a terminal. Restart your terminals to use the new files.")
    } else Note("Nothing was deleted or changed on this device. You can keep using it, or wipe it later from Settings.")
    if (receiver) hooks.openTerminal?.let { open -> AkButton("Open terminal", { c.back(); onClose(); open() }, Modifier.fillMaxWidth()) }
    if (receiver && ui.keptPrevious.isNotEmpty()) AkButton("Delete the previous data", { confirmDelete = true }, Modifier.fillMaxWidth(), BtnKind.Danger)
    AkButton("Done", { c.back(); onClose() }, Modifier.fillMaxWidth(), if (receiver && hooks.openTerminal != null) BtnKind.Tonal else BtnKind.Primary)
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false }, containerColor = col.surf, titleContentColor = col.text, textContentColor = col.muted, shape = RoundedCornerShape(24.dp),
        title = { Text("Delete the previous data?") },
        text = { Text("${ui.keptPrevious.joinToString(", ")} holds what was on this device before the transfer. Once deleted it cannot be brought back.") },
        confirmButton = { AkButton("Delete", { confirmDelete = false; c.deleteKept() }, Modifier.widthIn(min = 120.dp), BtnKind.Danger) },
        dismissButton = { AkButton("Keep it", { confirmDelete = false }, Modifier.widthIn(min = 120.dp), BtnKind.Tonal) })
}

@Composable private fun ErrorScreen(ui: MigrateUi, c: MigrateController, onClose: () -> Unit, hooks: MigrateHooks) {
    val col = Ak.colors
    val e = ui.error ?: ErrorInfo(ErrorKind.Other, "Something went wrong", "")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        val soft = e.kind == ErrorKind.Retry || e.kind == ErrorKind.NewCode
        HexStateMark(if (soft) HexState.Paused else HexState.Failed, 36.dp)
        Pill("Problem", if (soft) PillKind.Warn else PillKind.Bad)
    }
    Title(e.title, e.body)
    if (e.kind == ErrorKind.NoSpace && e.needed > 0) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        for ((label, v) in listOf("Needed" to e.needed, "Free here" to e.free)) Column(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(col.surf).padding(12.dp)) {
            SectionLabel(label); Text(MigrateText.size(v), color = if (label == "Needed") col.text else col.red, fontWeight = FontWeight.Bold, fontSize = 20.sp)
        }
    }
    Note("Nothing was changed on the new device by this attempt.")
    if (e.kind == ErrorKind.UpdateApp) Note("Update AndroKern on the device that is behind, then start again. Or send only your files, not the system.")
    when (e.kind) {
        ErrorKind.NewCode -> AkButton("Get a new code", c::back, Modifier.fillMaxWidth())
        ErrorKind.NoSpace -> {
            AkButton("Choose what to send again", c::back, Modifier.fillMaxWidth())
            hooks.openStorage?.let { open -> AkButton("Open Storage settings", { c.back(); onClose(); open() }, Modifier.fillMaxWidth(), BtnKind.Tonal) }
        }
        ErrorKind.UpdateApp -> {
            hooks.checkUpdates?.let { open -> AkButton("Check for updates", { c.back(); onClose(); open() }, Modifier.fillMaxWidth()) }
            AkButton("Start again", c::back, Modifier.fillMaxWidth(), if (hooks.checkUpdates != null) BtnKind.Tonal else BtnKind.Primary)
        }
        ErrorKind.Retry -> AkButton(if (e.title.startsWith("That code")) "Type it again" else "Start again", c::back, Modifier.fillMaxWidth())
        else -> AkButton("Start again", c::back, Modifier.fillMaxWidth())
    }
    AkButton(if (e.kind == ErrorKind.NewCode || e.kind == ErrorKind.NoSpace) "Back" else "Close", { c.back(); onClose() }, Modifier.fillMaxWidth(), BtnKind.Tonal)
}
