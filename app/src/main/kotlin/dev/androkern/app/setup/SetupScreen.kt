package dev.androkern.app.setup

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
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
private fun SetupForm(onInstall: (InstallRequest) -> Unit, modifier: Modifier) {
    var user by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var shell by remember { mutableStateOf(LoginShell.ZSH) }
    var tried by remember { mutableStateOf(false) }

    val userError = Accounts.validateUsername(user)
    val pwError = Accounts.validatePassword(pw)
    val matchError = if (pw != pw2) "The passwords do not match." else null
    val valid = userError == null && pwError == null && matchError == null

    Column(modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Set up your Linux", style = MaterialTheme.typography.headlineMedium)
        Text("This installs Debian into the app (about 300 MB, one time) and creates your account. " +
            "Everything stays on this device. The password is used for sudo inside Linux and is never stored by the app.",
            style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(user, { user = it.trim() }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            isError = tried && userError != null, supportingText = { if (tried && userError != null) Text(userError) })
        OutlinedTextField(pw, { pw = it }, label = { Text("Password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = tried && pwError != null,
            supportingText = { (if (tried) pwError else null)?.let { Text(it) } ?: Accounts.passwordHint(pw)?.let { Text(it) } })
        OutlinedTextField(pw2, { pw2 = it }, label = { Text("Repeat password") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            isError = tried && matchError != null, supportingText = { if (tried && matchError != null) Text(matchError) })

        Text("Shell", style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            ShellChoice("zsh (recommended)", "Oh My Zsh, autosuggestions, syntax highlighting, fzf, z and the Powerlevel10k theme.", shell == LoginShell.ZSH) { shell = LoginShell.ZSH }
            ShellChoice("bash", "Plain bash. Smaller and faster to install.", shell == LoginShell.BASH) { shell = LoginShell.BASH }
        }
        Text("The desktop (XFCE) is a separate, optional step later.", style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.height(4.dp))
        Button(onClick = {
            tried = true
            if (valid) onInstall(InstallRequest(user, pw.toCharArray(), shell))
        }) { Text("Install") }
    }
}

@Composable
private fun ShellChoice(title: String, detail: String, selected: Boolean, onSelect: () -> Unit) {
    Row(Modifier.fillMaxWidth().selectable(selected, onClick = onSelect, role = Role.RadioButton).padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        RadioButton(selected, onClick = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(detail, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun InstallProgress(c: InstallController, modifier: Modifier) {
    Column(modifier.widthIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Installing", style = MaterialTheme.typography.headlineMedium)
        for (s in InstallStage.values()) {
            val mark = when { s in c.finished -> "✓"; s == c.stage -> "…"; else -> "·" }
            Text("$mark  ${s.title}", style = if (s == c.stage) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium)
        }
        if (c.bytesTotal > 0) {
            LinearProgressIndicator(progress = { (c.bytesDone.toFloat() / c.bytesTotal).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
            Text("${c.bytesDone / 1_000_000} / ${c.bytesTotal / 1_000_000} MB", style = MaterialTheme.typography.bodySmall)
        } else if (c.phase is InstallPhase.Running) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
        if (c.lastLine.isNotEmpty()) Text(c.lastLine, style = MaterialTheme.typography.bodySmall, maxLines = 2)
        if (c.phase is InstallPhase.Running) OutlinedButton(onClick = c::cancel) { Text("Cancel (you can resume later)") }
    }
}

@Composable
private fun InstallFailed(message: String, onRetry: () -> Unit, modifier: Modifier) {
    Column(modifier.widthIn(max = 560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("The install did not finish", style = MaterialTheme.typography.headlineMedium)
        Text(message, color = MaterialTheme.colorScheme.error)
        Text("Nothing is lost: finished steps are kept, so trying again continues where it stopped.", style = MaterialTheme.typography.bodyMedium)
        Button(onClick = onRetry) { Text("Back to setup") }
    }
}
