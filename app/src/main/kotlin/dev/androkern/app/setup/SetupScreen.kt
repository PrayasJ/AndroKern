package dev.androkern.app.setup

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexMark
import dev.androkern.app.ui.HexState
import dev.androkern.app.ui.HexStateMark
import dev.androkern.app.ui.LogBox
import dev.androkern.app.ui.MonoFamily
import dev.androkern.app.ui.Pill
import dev.androkern.app.ui.PillKind
import dev.androkern.app.ui.StageRow
import dev.androkern.app.ui.StageState
import dev.androkern.app.ui.StateAction
import dev.androkern.app.ui.StateCard
import dev.androkern.installer.InstallRequest
import dev.androkern.installer.InstallStage
import dev.androkern.installer.guest.Accounts
import dev.androkern.installer.guest.LoginShell
import kotlinx.coroutines.delay

/**
 * What the post-install "Add the desktop?" step needs. [onSetUp] starts the add-on install (the caller owns that);
 * [extra] is the slot for the browser and code editor choice (see the marked spot in [DesktopOfferScreen]).
 */
class DesktopOffer(val diskMb: Int, val ramMb: Int, val onSetUp: () -> Unit, val extra: (@Composable () -> Unit)? = null)

private const val STEPS = 4
private const val WIDE_DP = 840

/**
 * First run, as in the design boards (TabletWelcome, TabletSetup, PhoneInstall, TabletInstall, the state boards):
 * 1 welcome (permissions) → 2 account → 3 install progress → 4 desktop offer. [onDone] is called once the user leaves the
 * last step. Pass null for [welcome] or [desktopOffer] to skip those steps.
 */
@Composable
fun SetupScreen(
    controller: InstallController, onDone: () -> Unit, modifier: Modifier = Modifier,
    welcome: WelcomeState? = null, desktopOffer: DesktopOffer? = null, onShareReport: (() -> Unit)? = null,
) {
    val wide = LocalConfiguration.current.screenWidthDp >= WIDE_DP
    val fill = modifier.fillMaxSize()
    when (val p = controller.phase) {
        InstallPhase.Idle -> {
            var welcomed by rememberSaveable { mutableStateOf(false) }
            if (welcome != null && !welcomed && controller.draftUser.isEmpty()) WelcomeScreen(welcome, wide, onContinue = { welcomed = true }, fill)
            else SetupForm(controller, wide, fill)
        }
        InstallPhase.Running -> InstallProgress(controller, wide, fill)
        is InstallPhase.Failed -> InstallFailedScreen(controller, p.message, onShareReport, fill)
        InstallPhase.Done -> {
            if (desktopOffer == null) { LaunchedEffect(Unit) { onDone() }; InstallProgress(controller, wide, fill) }
            else DesktopOfferScreen(controller, desktopOffer, onDone, fill)
        }
    }
}

// ---------- frames ----------

/** Wide: brand panel on the left, content on the right (TabletSetup). Phone: logo header, then the content (Phone, first run). */
@Composable
private fun SplitFrame(wide: Boolean, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    if (wide) {
        Row(modifier) {
            BrandPanel(Modifier.weight(0.42f).fillMaxHeight())
            Box(Modifier.weight(0.58f).fillMaxHeight().safeDrawingPadding().padding(48.dp), contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
            }
        }
    } else {
        Column(modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { HexMark(36.dp); Wordmark(24) }
            content()
        }
    }
}

@Composable
private fun Wordmark(size: Int) {
    val c = Ak.colors
    Text(buildAnnotatedString {
        withStyle(SpanStyle(color = c.text)) { append("Andro") }
        withStyle(SpanStyle(color = c.acc)) { append("Kern") }
    }, fontSize = size.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.03f * size).sp)
}

private enum class Bullet { Terminal, Desktop, Updates, Privacy }

@Composable
private fun BrandPanel(modifier: Modifier) {
    val c = Ak.colors
    Column(
        modifier.background(Brush.linearGradient(listOf(c.surf, c.deep), Offset.Zero, Offset(900f, 1600f)))
            .drawBehind { drawLine(c.line, Offset(size.width - 1f, 0f), Offset(size.width - 1f, size.height), 1.dp.toPx()) }
            .safeDrawingPadding().padding(horizontal = 48.dp, vertical = 56.dp),
        verticalArrangement = Arrangement.spacedBy(28.dp),
    ) {
        HexMark(150.dp)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Wordmark(40)
            Text("Debian on your device, with a terminal first and a GPU desktop when you want it.", color = c.muted, fontSize = 17.sp, lineHeight = 25.sp)
        }
        Column(verticalArrangement = Arrangement.spacedBy(14.dp), modifier = Modifier.padding(top = 6.dp)) {
            BulletRow(Bullet.Terminal, "Terminal ready in minutes")
            BulletRow(Bullet.Desktop, "Desktop is an optional add-on")
            BulletRow(Bullet.Updates, "Updates never touch your files")
            BulletRow(Bullet.Privacy, "No account, no telemetry")
        }
    }
}

@Composable
private fun BulletRow(kind: Bullet, text: String) {
    val c = Ak.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Canvas(Modifier.size(22.dp)) {
            val u = size.width / 24f
            val st = Stroke(1.8f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
            fun o(x: Float, y: Float) = Offset(x * u, y * u)
            when (kind) {
                Bullet.Terminal -> { drawPath(Path().apply { moveTo(5 * u, 8 * u); lineTo(10 * u, 12 * u); lineTo(5 * u, 16 * u) }, c.acc, style = st); drawLine(c.acc, o(12f, 17f), o(19f, 17f), st.width, StrokeCap.Round) }
                Bullet.Desktop -> { drawRoundRect(c.acc, o(3f, 4f), Size(18 * u, 12 * u), CornerRadius(2 * u), style = st); drawLine(c.acc, o(8f, 20f), o(16f, 20f), st.width, StrokeCap.Round); drawLine(c.acc, o(12f, 16f), o(12f, 20f), st.width, StrokeCap.Round) }
                Bullet.Updates -> { drawCircle(c.acc, 9 * u, o(12f, 12f), style = st); drawPath(Path().apply { moveTo(8 * u, 12.5f * u); lineTo(11 * u, 15.5f * u); lineTo(16 * u, 9 * u) }, c.acc, style = st) }
                Bullet.Privacy -> { drawCircle(c.acc, 9 * u, o(12f, 12f), style = st); drawLine(c.acc, o(6f, 18f), o(18f, 6f), st.width, StrokeCap.Round) }
            }
        }
        Text(text, color = c.text, fontSize = 15.sp)
    }
}

@Composable
private fun StepLabel(step: Int) {
    Text("STEP $step OF $STEPS", color = Ak.colors.muted, fontFamily = MonoFamily, fontSize = 12.sp, letterSpacing = 1.sp)
}

// ---------- 1 welcome ----------

@Composable
private fun WelcomeScreen(w: WelcomeState, wide: Boolean, onContinue: () -> Unit, modifier: Modifier) {
    val c = Ak.colors
    val ctx = LocalContext.current
    SplitFrame(wide, modifier) {
        StepLabel(1)
        Text("Welcome to AndroKern", style = MaterialTheme.typography.headlineMedium)
        Text("Debian Linux on your ${if (wide) "tablet" else "device"}. A terminal in minutes, and a desktop whenever you want one.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        Text("BEFORE WE START", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, letterSpacing = 1.sp, modifier = Modifier.padding(top = 6.dp))
        Text("Two settings keep sessions alive", style = MaterialTheme.typography.titleMedium)
        AkCard {
            WelcomeRow("Notifications", "Android requires one while a session runs.", SetupModel.notificationsLabel(w.notifications), if (w.notifications) PillKind.Good else PillKind.Warn)
            WelcomeRow("Battery", "Allow background use for long installs.", SetupModel.batteryLabel(w.battery), if (w.battery) PillKind.Good else PillKind.Info)
            WelcomeRow("Storage", if (w.storageEnough) "Debian needs about ${w.needMb} MB. You have ${SetupModel.gb(w.freeMb * 1_000_000L)} free." else "Debian needs about ${w.needMb} MB. You have ${SetupModel.gb(w.freeMb * 1_000_000L)} free, which is not enough.",
                SetupModel.storageLabel(w.storageEnough), if (w.storageEnough) PillKind.Good else PillKind.Bad)
        }
        Spacer(Modifier.height(2.dp))
        if (!w.notifications) {
            AkButton("Allow notifications", { w.requestNotifications() }, Modifier.fillMaxWidth())
            AkButton("Skip for now", onContinue, Modifier.fillMaxWidth(), BtnKind.Tonal)
        } else {
            AkButton("Continue", onContinue, Modifier.fillMaxWidth())
        }
        if (!w.battery) AkButton("Allow background use", { w.requestBattery(ctx) }, Modifier.fillMaxWidth(), BtnKind.Outline)
        if (!w.storageEnough) AkButton("Free up space", { openStorageSettings(ctx) }, Modifier.fillMaxWidth(), BtnKind.Outline)
    }
}

@Composable
private fun WelcomeRow(title: String, detail: String, status: String, kind: PillKind) {
    val c = Ak.colors
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = c.text)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
        Pill(status, kind)
    }
}

// ---------- 2 account ----------

@Composable
private fun field(value: String, onChange: (String) -> Unit, label: String, error: String?, hint: String? = null, password: Boolean = false, mono: Boolean = false) {
    val c = Ak.colors
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(16.dp),
        textStyle = if (mono) MaterialTheme.typography.bodyLarge.copy(fontFamily = MonoFamily) else MaterialTheme.typography.bodyLarge,
        visualTransformation = if (password) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Text),
        isError = error != null, supportingText = { (error ?: hint)?.let { Text(it) } },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.acc, unfocusedBorderColor = c.line, focusedLabelColor = c.acc, cursorColor = c.acc,
            focusedContainerColor = c.surf, unfocusedContainerColor = c.surf, errorBorderColor = c.red, errorContainerColor = c.surf),
    )
}

@Composable
private fun SetupForm(ctl: InstallController, wide: Boolean, modifier: Modifier) {
    val c = Ak.colors
    var user by remember { mutableStateOf(ctl.draftUser) }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var shell by remember { mutableStateOf(ctl.draftShell) }
    var tried by remember { mutableStateOf(false) }

    val userError = Accounts.validateUsername(user)
    val pwError = Accounts.validatePassword(pw)
    val matchError = if (pw != pw2) "The passwords do not match." else null
    val valid = userError == null && pwError == null && matchError == null

    SplitFrame(wide, modifier) {
        StepLabel(2)
        Text("Create your account", style = MaterialTheme.typography.headlineMedium)
        Text("This is your Linux user inside Debian. It stays on this device.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        field(user, { user = it.trim() }, "Username", if (tried) userError else null, mono = true)
        field(pw, { pw = it }, "Password", if (tried) pwError else null, Accounts.passwordHint(pw)?.takeIf { pw.isNotEmpty() } ?: "Used for sudo. It is never saved or logged.", password = true)
        field(pw2, { pw2 = it }, "Repeat password", if (tried) matchError else null, password = true)

        Text("Shell", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShellChoice("zsh", "default", "Oh My Zsh, autosuggestions, Powerlevel10k", shell == LoginShell.ZSH) { shell = LoginShell.ZSH }
            ShellChoice("bash", null, "Plain Debian default", shell == LoginShell.BASH) { shell = LoginShell.BASH }
        }
        Spacer(Modifier.height(4.dp))
        AkButton("Install Debian ${ctl.debianVersion}", { tried = true; if (valid) ctl.start(InstallRequest(user, pw.toCharArray(), shell)) }, Modifier.fillMaxWidth())
        Text("About ${ctl.needMb} MB. Terminal only; add the desktop later.", style = MaterialTheme.typography.bodySmall, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun ShellChoice(title: String, badge: String?, detail: String, selected: Boolean, onSelect: () -> Unit) {
    val c = Ak.colors
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth().clip(shape).background(if (selected) c.accTint else c.surf)
            .border(if (selected) 2.dp else 1.dp, if (selected) c.acc else c.line, shape)
            .selectable(selected, onClick = onSelect, role = Role.RadioButton).padding(16.dp),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        RadioButton(selected, onClick = null, colors = RadioButtonDefaults.colors(selectedColor = c.acc, unselectedColor = c.muted))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (badge != null) Pill(badge)
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
}

// ---------- 3 install ----------

@Composable
private fun InstallProgress(ctl: InstallController, wide: Boolean, modifier: Modifier) {
    val c = Ak.colors
    val stages = InstallStage.values()
    val done = ctl.finished.size
    val current = ctl.stage
    val running = ctl.phase is InstallPhase.Running
    val stageFraction: Float? = if (current == InstallStage.DOWNLOAD && ctl.bytesTotal > 0) ctl.bytesDone.toFloat() / ctl.bytesTotal else null
    val overall = SetupModel.overallFraction(ctl.finished, current, stageFraction)
    var now by remember { mutableLongStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(Unit) { while (true) { delay(5_000); now = android.os.SystemClock.elapsedRealtime() } }
    val eta = if (running) SetupModel.etaMinutes(now - ctl.startedAtMs, overall) else null

    val left: @Composable ColumnScope.() -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) {
            HexStateMark(if (running) HexState.Progress else HexState.Done, if (wide) 72.dp else 64.dp, fraction = overall)
            Column {
                Text("Installing Debian", style = if (wide) MaterialTheme.typography.headlineLarge else MaterialTheme.typography.headlineSmall)
                Text(SetupModel.stepLine(done + 1, stages.size, eta), style = MaterialTheme.typography.bodyMedium, color = c.muted)
            }
        }
        AkBar(overall.takeIf { it > 0f })
        Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
            for (s in stages) {
                val fin = s in ctl.finished
                val st = when { fin -> StageState.Done; s == current -> StageState.Active; else -> StageState.Pending }
                StageRow(SetupModel.stageTitle(s, ctl.draftShell), st,
                    SetupModel.stageDetail(s, ctl.draftShell, fin, st == StageState.Active, ctl.freeBytesAtStart, ctl.bytesDone, ctl.bytesTotal))
            }
        }
        if (!wide && ctl.lastLine.isNotEmpty()) LogBox(ctl.log.takeLast(2).joinToString("\n").ifEmpty { ctl.lastLine })
        Text("You can leave the app. The install resumes where it stopped.", style = MaterialTheme.typography.bodySmall, color = c.muted, textAlign = if (wide) TextAlign.Start else TextAlign.Center, modifier = Modifier.fillMaxWidth())
        if (running) AkButton("Cancel install", ctl::cancel, if (wide) Modifier else Modifier.fillMaxWidth(), BtnKind.Tonal)
    }

    if (wide) {
        Row(modifier.safeDrawingPadding()) {
            Column(Modifier.weight(0.42f).fillMaxHeight().padding(48.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(20.dp), content = left)
            Box(Modifier.width(1.dp).fillMaxHeight().background(c.line))
            Column(Modifier.weight(0.58f).fillMaxHeight().padding(48.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("LIVE LOG", color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, letterSpacing = 1.sp)
                val scroll = rememberScrollState()
                LaunchedEffect(ctl.log.size) { scroll.animateScrollTo(scroll.maxValue) }
                Column(Modifier.fillMaxWidth().weight(1f).clip(RoundedCornerShape(14.dp)).background(c.deep).verticalScroll(scroll).padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (l in ctl.log) Text(l, color = c.muted, fontFamily = MonoFamily, fontSize = 12.sp, lineHeight = 18.sp)
                }
            }
        }
    } else {
        Column(modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp).widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp), content = left)
    }
}

// ---------- failures (design: PhoneStates / TabletStates) ----------

@Composable
private fun InstallFailedScreen(ctl: InstallController, message: String, onShareReport: (() -> Unit)?, modifier: Modifier) {
    val c = Ak.colors
    val ctx = LocalContext.current
    val back = StateAction("Back to setup", ctl::reset, BtnKind.Primary)
    Box(modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.Center) {
        when (val f = ctl.failure ?: InstallFailure.Other(message)) {
            is InstallFailure.NoSpace -> StateCard(HexState.Failed, "Not enough space",
                if (f.needMb != null && f.haveMb != null) "Debian needs about ${f.needMb} MB. This device has ${f.haveMb} MB free. Nothing was downloaded."
                else "The device ran out of storage during the download. Free some space and try again; the part already downloaded is kept.",
                listOf(StateAction("Free up space", { openStorageSettings(ctx) }, BtnKind.Primary), StateAction("Check again", ctl::reset)))
            is InstallFailure.Offline -> StateCard(HexState.Paused, "Waiting for network",
                (if (f.percent != null) "Download paused at ${f.percent}%. It resumes from the same spot" else "The download could not start. It continues from the same spot") +
                    " when you are back online. Enter your password again to continue; finished steps are kept.",
                listOf(StateAction("Try now", ctl::reset)))
            InstallFailure.Cancelled -> StateCard(HexState.Paused, "Install cancelled",
                "Finished steps are kept, so installing again continues where it stopped.", listOf(back))
            is InstallFailure.Other -> StateCard(HexState.Failed, "The install did not finish",
                "Nothing is lost: finished steps are kept, so trying again continues where it stopped.",
                listOfNotNull(back, onShareReport?.let { StateAction("Share report", it) }),
                extra = { AkCard(tint = c.redTint, modifier = Modifier.fillMaxWidth()) { Text(f.message, color = c.red, style = MaterialTheme.typography.bodyMedium) } })
        }
    }
}

// ---------- 4 desktop offer ----------

@Composable
private fun DesktopOfferScreen(ctl: InstallController, offer: DesktopOffer, onDone: () -> Unit, modifier: Modifier) {
    val c = Ak.colors
    Box(modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.Center) {
        Column(Modifier.widthIn(max = 480.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                HexStateMark(HexState.Done, 64.dp)
                Column {
                    Text("Terminal is ready", style = MaterialTheme.typography.headlineSmall)
                    Text("Debian ${ctl.debianVersion} · ${if (ctl.draftShell == LoginShell.BASH) "bash" else "zsh"} · ${ctl.draftUser}", color = c.muted, fontFamily = MonoFamily, fontSize = 13.sp)
                }
            }
            StepLabel(4)
            Text("Add the desktop?", style = MaterialTheme.typography.titleLarge)
            Text("A full XFCE desktop. You can add it now or any time from Settings.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
            AkCard {
                for (t in listOf("XFCE desktop and terminal", "X11 app support (Xwayland)", "Audio and fonts")) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        StageRowDot(); Text(t, color = c.text, fontSize = 15.sp)
                    }
                }
                Text("The GPU driver (Turnip + Zink) is a separate optional step in Settings.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                OfferStat(SetupModel.gb(offer.diskMb * 1_000_000L), "download and disk", Modifier.weight(1f))
                OfferStat("${offer.ramMb} MB", "memory while running", Modifier.weight(1f))
            }
            // BROWSER / EDITOR CHOICE goes here: the add-on flow supplies [DesktopOffer.extra] (default browser and code editor
            // pickers) and it is shown between the size tiles and the buttons. Nothing is rendered when it is null.
            offer.extra?.invoke()
            Text("Removing the desktop later never touches your files.", style = MaterialTheme.typography.bodySmall, color = c.muted)
            AkButton("Set up desktop", { offer.onSetUp(); onDone() }, Modifier.fillMaxWidth())
            AkButton("Not now", onDone, Modifier.fillMaxWidth(), BtnKind.Tonal)
        }
    }
}

@Composable
private fun StageRowDot() {
    val c = Ak.colors
    Canvas(Modifier.size(18.dp)) {
        drawCircle(c.acc)
        drawPath(Path().apply { moveTo(size.width * .28f, size.height * .52f); lineTo(size.width * .44f, size.height * .68f); lineTo(size.width * .73f, size.height * .35f) }, c.accInk,
            style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun OfferStat(value: String, label: String, modifier: Modifier) {
    val c = Ak.colors
    Column(modifier.clip(RoundedCornerShape(14.dp)).background(c.surf2).padding(14.dp)) {
        Text(value, style = MaterialTheme.typography.titleLarge, color = c.text)
        Text(label, style = MaterialTheme.typography.bodySmall, color = c.muted)
    }
}
