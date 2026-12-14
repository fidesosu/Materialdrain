package tools.senko.materialdrain.settings.ui

import tools.senko.materialdrain.ui.components.ButtonSpinner
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import tools.senko.materialdrain.auth.ApiKeySource
import androidx.compose.ui.res.stringResource
import tools.senko.materialdrain.R

/** Username/password login, e-mail login link and second factor. */
@Composable
fun SettingsEnvironment.LoginSection() {
    val authState by authViewModel.uiState.collectAsState()
    var username by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var totp by rememberSaveable { mutableStateOf("") }
    var pastedLink by rememberSaveable { mutableStateOf("") }

    // Never keep credentials around once they were used
    LaunchedEffect(authState.loggedInUser) {
        if (authState.loggedInUser != null) {
            password = ""
            totp = ""
            pastedLink = ""
        }
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        val canSubmit = !authState.isBusy && username.isNotBlank()
        OutlinedTextField(
            value = username,
            onValueChange = { username = it },
            label = { Text(stringResource(R.string.settings_username_or_e_mail_address)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email, imeAction = ImeAction.Next)
        )
        Spacer(modifier = Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(stringResource(R.string.settings_password)) },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = {
                if (canSubmit && password.isNotEmpty()) authViewModel.login(username, password, totp)
            })
        )
        if (authState.otpRequired) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = totp,
                onValueChange = { totp = it.filter { c -> c.isDigit() }.take(6) },
                label = { Text(stringResource(R.string.settings_one_time_password_2fa)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword)
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { authViewModel.login(username, password, totp) },
                enabled = canSubmit && password.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                if (authState.isBusy) ButtonSpinner(18.dp) else Text(stringResource(R.string.settings_log_in))
            }
            TextButton(
                onClick = { authViewModel.login(username, "", "") },
                enabled = canSubmit
            ) { Text(stringResource(R.string.settings_e_mail_me_a_login)) }
        }

        if (authState.loginLinkSent) {
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedTextField(
                value = pastedLink,
                onValueChange = { pastedLink = it },
                label = { Text(stringResource(R.string.settings_login_link_from_the_e)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(8.dp))
            Button(
                onClick = { authViewModel.completeLinkLogin(username, pastedLink, password, totp) },
                enabled = canSubmit && pastedLink.isNotBlank(),
                modifier = Modifier.fillMaxWidth()
            ) { Text(stringResource(R.string.settings_finish_login)) }
        }
        AuthMessages()
    }
}

/** The API key entered by hand, with its own Save button. */
@Composable
fun SettingsEnvironment.ApiKeySection(showMessages: Boolean = false) {
    val authState by authViewModel.uiState.collectAsState()
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = apiKeyInput,
                onValueChange = { onApiKeyInputChange(it) },
                label = { Text(stringResource(R.string.settings_pixeldrain_api_key)) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace)
            )
            OutlinedButton(onClick = { authViewModel.saveApiKey(apiKeyInput) }) { Text(stringResource(R.string.settings_save)) }
        }
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = when (authState.activeSource) {
                ApiKeySource.LOGIN -> stringResource(R.string.settings_used_after_you_log_out)
                ApiKeySource.MANUAL -> stringResource(R.string.settings_logging_in_overrides_it)
                ApiKeySource.NONE -> stringResource(R.string.settings_make_one_on_pixeldrain_com)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth()
        )
        // Where a login form is on the page too, it shows them
        if (showMessages) AuthMessages()
    }
}

@Composable
private fun SettingsEnvironment.AuthMessages() {
    val authState by authViewModel.uiState.collectAsState()
    authState.errorMessage?.let {
        Spacer(modifier = Modifier.height(8.dp))
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
    }
    authState.infoMessage?.let {
        Spacer(modifier = Modifier.height(8.dp))
        Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth())
    }
}
