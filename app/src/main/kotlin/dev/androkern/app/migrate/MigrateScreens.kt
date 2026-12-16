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
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.installer.migrate.Estimate
import dev.androkern.installer.migrate.Item
import dev.androkern.installer.migrate.Selection
import dev.androkern.installer.migrate.Sensitive

/** The "Move to another device" flow, one screen per [Step] (design boards PhoneMigrate* and TabletMigrate*). */
@Composable
fun MigrateFlow(c: MigrateController, onClose: () -> Unit) {
    val ui = c.ui
    Column(Modifier.fillMaxWidth().widthIn(max = 560.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        when (ui.step) {
            Step.ChooseRole -> ChooseRole(c, onClose)
            Step.SendWaiting -> SendWaiting(ui, c)
            Step.ReceiveEntry -> ReceiveEntry(ui, c)
            Step.Connecting -> Working("Connecting…", "Looking for the other device on this network.", c::cancel)
            Step.Confirm -> ConfirmWords(ui, c)
            Step.Choose -> Choose(ui, c)
            Step.WaitingForChoice -> Working("Waiting for ${ui.peer?.name ?: "the other device"}", "The old device is choosing what to bring.", c::cancel)
            Step.PlanAsk -> PlanAsk(ui, c)
            Step.Progress -> Progress(ui, c)
            Step.Interrupted -> Interrupted(ui, c)
            Step.Done -> Done(ui, c, onClose)
            Step.Error -> ErrorScreen(ui, c, onClose)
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
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { HexLoader(72.dp) }
    AkButton("Cancel", onCancel, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun ChooseRole(c: MigrateController, onClose: () -> Unit) {
    Title("Move to another device", "Bring your Linux setup to a new phone or tablet over your Wi-Fi. Nothing goes through the internet or any server.")
    AkCard {
        Text("This is the old device", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Show a code on this device and send your files. This device is only read, never changed.", color = Ak.colors.muted, fontSize = 14.sp)
        AkButton("Transfer to another device", { c.chooseRole(Role.Sender) }, Modifier.fillMaxWidth())
    }
    AkCard {
        Text("This is the new device", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text("Enter the code from the old device. Your current files here are kept aside until you delete them.", color = Ak.colors.muted, fontSize = 14.sp)
        AkButton("Receive from another device", { c.chooseRole(Role.Receiver) }, Modifier.fillMaxWidth(), BtnKind.Outline)
    }
    Note("Both devices need AndroKern, the same Wi-Fi, and should stay plugged in with the screen on. Close terminals first.")
    AkButton("Close", onClose, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun SendWaiting(ui: MigrateUi, c: MigrateController) {
    val col = Ak.colors
    Title("Pair the new device", "On the new device choose Receive, then scan this code or type the digits.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { QrImage(ui.qr, 200.dp) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        ui.code.forEachIndexed { i, ch ->
            if (i == 3) Text("", Modifier.padding(horizontal = 4.dp))
            Text("$ch", fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 30.sp, color = col.text, textAlign = TextAlign.Center,
                modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(col.surf2).padding(horizontal = 10.dp, vertical = 8.dp))
        }
    }
    Text("${MigrateText.clock(ui.secondsLeft)} until the code expires", color = col.amber, fontFamily = MonoFamily, fontSize = 13.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Note("Address ${ui.address}. If the new device cannot find this one, type this address there. A hotspot on either device works too.")
    AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun ReceiveEntry(ui: MigrateUi, c: MigrateController) {
    var address by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    Title("Receive from another device", "Open Transfer on the old device, then enter what it shows.")
    if (ui.discovered.isNotEmpty()) AkCard {
        Text("Devices found", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        ui.discovered.forEach { d ->
            Text("${d.deviceName}  ${d.host}:${d.port}", color = if (address == "${d.host}:${d.port}") Ak.colors.acc else Ak.colors.text, fontFamily = MonoFamily, fontSize = 13.sp,
                modifier = Modifier.fillMaxWidth().clickable { address = "${d.host}:${d.port}" }.padding(vertical = 10.dp))
        }
    } else Note("Looking for devices on this network… You can also type the address shown on the old device.")
    OutlinedTextField(address, { address = it.trim() }, Modifier.fillMaxWidth(), label = { Text("Address (host:port)") }, singleLine = true)
    OutlinedTextField(code, { code = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth(), label = { Text("6-digit code") }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
    if (c.scanner.available) AkButton("Scan the QR code", { c.scanner.scan { text -> dev.androkern.installer.migrate.PairingPayload.parse(text)?.let { p -> c.startReceive("", "", p) } } }, Modifier.fillMaxWidth(), BtnKind.Tonal)
    else Note("Scanning the QR code is not available in this version: use the code above. Typed codes show four words to compare instead of three.")
    AkButton("Connect", { c.startReceive(address, code) }, Modifier.fillMaxWidth(), enabled = code.length == 6 && address.isNotEmpty())
    AkButton("Back", c::back, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun ConfirmWords(ui: MigrateUi, c: MigrateController) {
    val col = Ak.colors
    val me = c.deviceInfo.name; val other = ui.peer?.name ?: "other device"
    val (from, to) = if (ui.role == Role.Sender) me to other else other to me
    Title("Check the words", MigrateText.checkLine(from, to, ui.words))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)) {
        ui.words.forEach { w -> Text(w, color = col.acc, fontFamily = MonoFamily, fontWeight = FontWeight.Bold, fontSize = 20.sp, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(col.accTint).padding(horizontal = 14.dp, vertical = 10.dp)) }
    }
    Note("If the words differ on the two screens, someone else may be in between: tap They do not match.", warn = true)
    ui.notes.forEach { Note(it) }
    if (ui.localConfirmed) { Note("Waiting for the other device to confirm…"); AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Tonal) }
    else {
        AkButton("They match", { c.confirmWords(true) }, Modifier.fillMaxWidth())
        AkButton("They do not match", { c.confirmWords(false); c.cancel() }, Modifier.fillMaxWidth(), BtnKind.Danger)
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
    if (inv == null) { Working("Looking at your files…", "Measuring what can be brought.", c::cancel); return }
    var sel by remember { mutableStateOf(ui.selection ?: Selection.default()) }
    var error by remember { mutableStateOf<String?>(null) }
    fun toggle(i: Item, on: Boolean) {
        var items = if (on) sel.items + i else sel.items - i
        if (on && i == Item.SYSTEM_FULL) items -= Item.PACKAGE_LIST
        if (on && i == Item.PACKAGE_LIST) items -= Item.SYSTEM_FULL
        sel = sel.copy(items = items)
    }
    fun payload(): Long = sel.items.sumOf { inv.itemBytes[it] ?: 0L } - (if (Item.HOME in sel.items) sel.homeExcludes.sumOf { ex -> inv.homeFolders.firstOrNull { it.first == ex }?.second ?: 0L } else 0L) + sel.sensitive.sumOf { inv.sensitiveBytes[it] ?: 0L }
    Title("What to bring", "Sizes are before sending. The new device checks it has room before anything starts.")
    AkCard {
        inv.itemBytes.forEach { (item, size) ->
            CheckRow(item.title, when (item) {
                Item.SYSTEM_FULL -> "Everything installed, including your password hash. Same processor type only."
                Item.PACKAGE_LIST -> "The new device reinstalls the same packages fresh. Smaller, works across Debian versions."
                Item.DOTFILES -> "zsh, Oh My Zsh, Powerlevel10k and other config, without your documents."
                else -> null
            }, size, item in sel.items) { toggle(item, it) }
        }
        if (Item.HOME in sel.items && inv.homeFolders.isNotEmpty()) {
            Text("Folders in your home", color = Ak.colors.muted, fontSize = 12.sp, fontFamily = MonoFamily)
            inv.homeFolders.forEach { (path, size) -> CheckRow(path.substringAfter('/'), null, size, path !in sel.homeExcludes) { on -> sel = sel.copy(homeExcludes = if (on) sel.homeExcludes - path else sel.homeExcludes + path) } }
        }
    }
    if (inv.sensitiveBytes.isNotEmpty()) AkCard {
        Text("Sensitive items", color = Ak.colors.amber, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text("Off by default. Only bring them if you trust this network and the new device.", color = Ak.colors.muted, fontSize = 13.sp)
        inv.sensitiveBytes.forEach { (s, size) -> CheckRow(s.title, s.warning, size, s in sel.sensitive, warn = true) { on -> sel = sel.copy(sensitive = if (on) sel.sensitive + s else sel.sensitive - s) } }
    }
    val bytes = payload().coerceAtLeast(0)
    Note("About ${MigrateText.size(bytes)}, around ${MigrateText.eta(Estimate.seconds(bytes)).removeSuffix(" left")} at typical Wi-Fi speed. Large homes: untick folders you do not need.")
    error?.let { Note(it, warn = true) }
    AkButton("Start transfer", { error = c.select(sel) }, Modifier.fillMaxWidth())
    AkButton("Cancel", c::cancel, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun PlanAsk(ui: MigrateUi, c: MigrateController) {
    val p = ui.plan
    Title("Receive from ${ui.peer?.name ?: "the other device"}?", p?.let { "${MigrateText.size(it.payloadBytes)} in ${it.fileCount} files." })
    Note("Your current files here are kept as *.before-restore until you delete them. Nothing is replaced until everything arrived and checked out.")
    ui.space?.let { Note("Free space ${MigrateText.size(it.free)}, needed about ${MigrateText.size(it.needed)}.", warn = !it.ok) }
    AkButton("Start receiving", { c.acceptPlan(true) }, Modifier.fillMaxWidth(), enabled = ui.space?.ok != false)
    AkButton("Decline", { c.acceptPlan(false) }, Modifier.fillMaxWidth(), BtnKind.Danger)
}

@Composable private fun Progress(ui: MigrateUi, c: MigrateController) {
    val col = Ak.colors
    Title(if (ui.paused) "Paused" else if (ui.total == 0L) "Waiting for the new device" else "Transferring", ui.peer?.let { "with ${it.name}" })
    AkBar(ui.fraction)
    if (ui.total > 0) Text("${MigrateText.size(ui.done)} of ${MigrateText.size(ui.total)}  ${MigrateText.speed(ui.bytesPerSecond)}  ${MigrateText.eta(ui.etaSeconds)}", color = col.muted, fontFamily = MonoFamily, fontSize = 12.sp)
    if (ui.peerPaused) Note("The other device paused the transfer.")
    if (ui.total > 0 && ui.done >= ui.total) Note("Verifying and putting everything in place on the new device…")
    Note("Keep both screens on if you can. The transfer keeps going with the screen off.")
    AkButton(if (ui.paused) "Resume" else "Pause", c::togglePause, Modifier.fillMaxWidth(), BtnKind.Tonal)
    AkButton("Cancel transfer", c::cancel, Modifier.fillMaxWidth(), BtnKind.Danger)
}

@Composable private fun Interrupted(ui: MigrateUi, c: MigrateController) {
    Title("Connection interrupted", "The transfer continues where it stopped as soon as the devices see each other again. Stay on the same Wi-Fi.")
    if (ui.reconnectAttempt > 0) Text("Trying again (${ui.reconnectAttempt})…", color = Ak.colors.muted, fontSize = 13.sp)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) { HexLoader(64.dp) }
    AkButton("Cancel transfer", c::cancel, Modifier.fillMaxWidth(), BtnKind.Danger)
    if (ui.role == Role.Receiver) AkButton("Cancel and discard what arrived", { c.discardPartial(); c.cancel() }, Modifier.fillMaxWidth(), BtnKind.Tonal)
}

@Composable private fun Done(ui: MigrateUi, c: MigrateController, onClose: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) { Pill("Done", PillKind.Good); Text("Transfer complete", color = Ak.colors.text, fontWeight = FontWeight.Bold, fontSize = 22.sp) }
    Text("${MigrateText.size(ui.total)} moved and verified (checksum).", color = Ak.colors.muted, fontSize = 14.sp)
    if (ui.role == Role.Receiver) {
        if (ui.keptPrevious.isNotEmpty()) Note("Your earlier files are kept: ${ui.keptPrevious.joinToString(", ")}. Delete them from Backups when you are happy.")
        Note("If you brought the package list, reinstall from it in a terminal. Restart your terminals to use the new files.")
    } else Note("Nothing was changed on this device.")
    AkButton("Done", { c.back(); onClose() }, Modifier.fillMaxWidth())
}

@Composable private fun ErrorScreen(ui: MigrateUi, c: MigrateController, onClose: () -> Unit) {
    val e = ui.error ?: ErrorInfo(ErrorKind.Other, "Something went wrong", "")
    Title(e.title, e.body)
    Note("Nothing was changed on the new device by this attempt.")
    when (e.kind) {
        ErrorKind.UpdateApp -> Note("Update AndroKern on the device that is behind, then start again.")
        else -> {}
    }
    AkButton("Start again", c::back, Modifier.fillMaxWidth())
    AkButton("Close", { c.back(); onClose() }, Modifier.fillMaxWidth(), BtnKind.Tonal)
}
