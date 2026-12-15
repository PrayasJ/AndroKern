package dev.androkern.app.setup

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.androkern.app.ui.Ak
import dev.androkern.app.ui.AkBar
import dev.androkern.app.ui.AkButton
import dev.androkern.app.ui.AkCard
import dev.androkern.app.ui.BtnKind
import dev.androkern.app.ui.HexMark
import dev.androkern.app.ui.LogBox
import dev.androkern.app.ui.StageRow
import dev.androkern.app.ui.StageState
import dev.androkern.installer.InstallRequest
import dev.androkern.installer.InstallStage
import dev.androkern.installer.guest.Accounts
import dev.androkern.installer.guest.LoginShell

/** First run: choose an account and a shell, then watch the base system install. [onDone] is called after a finished install. */
@Composable
fun SetupScreen(controller: InstallController, onDone: () -> Unit, modifier: Modifier = Modifier) {
    when (val p = controller.phase) {
        InstallPhase.Idle -> SetupForm(onInstall = controller::start, modifier)
        InstallPhase.Running -> InstallProgress(controller, modifier)
        is InstallPhase.Failed -> InstallFailed(p.message, onRetry = controller::reset, modifier)
        InstallPhase.Done -> { LaunchedEffect(Unit) { onDone() }; InstallProgress(controller, modifier) }
    }
}

@Composable
private fun field(value: String, onChange: (String) -> Unit, label: String, error: String?, hint: String? = null, password: Boolean = false) {
    val c = Ak.colors
    OutlinedTextField(
        value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = RoundedCornerShape(16.dp),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else KeyboardType.Text),
        isError = error != null, supportingText = { (error ?: hint)?.let { Text(it) } },
        colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = c.acc, unfocusedBorderColor = c.line, focusedLabelColor = c.acc, cursorColor = c.acc,
            focusedContainerColor = c.surf, unfocusedContainerColor = c.surf, errorBorderColor = c.red, errorContainerColor = c.surf),
    )
}

@Composable
private fun SetupForm(onInstall: (InstallRequest) -> Unit, modifier: Modifier) {
    val c = Ak.colors
    var user by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var shell by remember { mutableStateOf(LoginShell.ZSH) }
    var tried by remember { mutableStateOf(false) }

    val userError = Accounts.validateUsername(user)
    val pwError = Accounts.validatePassword(pw)
    val matchError = if (pw != pw2) "The passwords do not match." else null
    val valid = userError == null && pwError == null && matchError == null

    Column(modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HexMark(56.dp)
        Text("Set up your Linux", style = MaterialTheme.typography.headlineMedium)
        Text("This installs Debian into the app (about 300 MB, one time) and creates your account. Everything stays on this device. " +
            "The password is used for sudo inside Linux and is never stored by the app.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        field(user, { user = it.trim() }, "Username", if (tried) userError else null)
        field(pw, { pw = it }, "Password", if (tried) pwError else null, Accounts.passwordHint(pw), password = true)
        field(pw2, { pw2 = it }, "Repeat password", if (tried) matchError else null, password = true)

        Text("Shell", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            ShellChoice("zsh", "Recommended", "Oh My Zsh, autosuggestions, syntax highlighting, fzf, z and the Powerlevel10k theme.", shell == LoginShell.ZSH) { shell = LoginShell.ZSH }
            ShellChoice("bash", null, "Plain bash. Smaller and faster to install.", shell == LoginShell.BASH) { shell = LoginShell.BASH }
        }
        Text("The desktop (XFCE) is a separate, optional step later.", style = MaterialTheme.typography.bodySmall, color = c.muted)
        Spacer(Modifier.height(4.dp))
        AkButton("Install", { tried = true; if (valid) onInstall(InstallRequest(user, pw.toCharArray(), shell)) }, Modifier.fillMaxWidth())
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
                if (badge != null) dev.androkern.app.ui.Pill(badge)
            }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = c.muted)
        }
    }
}

private val STAGE_DETAIL = mapOf(
    InstallStage.PREFLIGHT to null,
    InstallStage.DOWNLOAD to "About 30 MB, checksum verified",
    InstallStage.EXTRACT to null,
    InstallStage.CONFIGURE to null,
    InstallStage.PACKAGES to "git, curl, sudo and your shell",
    InstallStage.ACCOUNT to null,
    InstallStage.SHELL to "Oh My Zsh, plugins, Powerlevel10k (zsh only)",
    InstallStage.FINALIZE to null,
)

@Composable
private fun InstallProgress(ctl: InstallController, modifier: Modifier) {
    val c = Ak.colors
    val stages = InstallStage.values()
    val done = ctl.finished.size
    val current = ctl.stage
    val fraction: Float? = if (current == InstallStage.DOWNLOAD && ctl.bytesTotal > 0) ctl.bytesDone.toFloat() / ctl.bytesTotal else null
    Column(modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        HexMark(80.dp)
        Text("Installing Debian", style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Text("Step ${(done + 1).coerceAtMost(stages.size)} of ${stages.size}", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        AkBar(fraction ?: (done.toFloat() / stages.size).coerceIn(0f, 1f).takeIf { done > 0 })
        Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
            for (s in stages) {
                val st = when { s in ctl.finished -> StageState.Done; s == current -> StageState.Active; else -> StageState.Pending }
                val detail = if (s == InstallStage.DOWNLOAD && st == StageState.Active && ctl.bytesTotal > 0) "${ctl.bytesDone / 1_000_000} of ${ctl.bytesTotal / 1_000_000} MB" else STAGE_DETAIL[s]
                StageRow(s.title, st, detail)
            }
        }
        if (ctl.lastLine.isNotEmpty()) LogBox(ctl.lastLine)
        Text("You can leave the app. The install resumes where it stopped.", style = MaterialTheme.typography.bodySmall, color = c.muted, textAlign = TextAlign.Center)
        if (ctl.phase is InstallPhase.Running) AkButton("Cancel install", ctl::cancel, Modifier.fillMaxWidth(), kind = BtnKind.Tonal)
    }
}

@Composable
private fun InstallFailed(message: String, onRetry: () -> Unit, modifier: Modifier) {
    val c = Ak.colors
    Column(modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        HexMark(56.dp)
        Text("The install did not finish", style = MaterialTheme.typography.headlineMedium)
        AkCard(tint = c.redTint) {
            Text(message, color = c.red, style = MaterialTheme.typography.bodyMedium)
        }
        Text("Nothing is lost: finished steps are kept, so trying again continues where it stopped.", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        AkButton("Back to setup", onRetry, Modifier.fillMaxWidth())
    }
}
