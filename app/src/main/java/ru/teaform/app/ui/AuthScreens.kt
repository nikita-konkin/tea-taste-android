package ru.teaform.app.ui

import android.util.Patterns
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ru.teaform.app.R

private val strongPasswordPattern =
    Regex("^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[!@#\$%^&*()_+\\-=\\[\\]{};'\":|,.<>/?]).{4,30}$")
private val resetTokenPattern = Regex("^[0-9a-fA-F]{64}$")

internal fun isValidStrongPassword(password: String): Boolean = strongPasswordPattern.matches(password)

internal fun isValidResetToken(token: String): Boolean = resetTokenPattern.matches(token.trim())

@Composable
internal fun RegisterScreen(
    busy: Boolean,
    error: String?,
    registrationOpen: Boolean,
    onCheckOpen: () -> Unit,
    onRegister: (name: String, email: String, password: String) -> Unit,
    onSignInWithVk: (() -> Unit)? = null,
    onPrivacy: () -> Unit,
    onBack: () -> Unit,
) {
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) { onCheckOpen() }

    val invalidName = name.trim().length !in 1..30
    val invalidEmail = !Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val invalidPassword = !isValidStrongPassword(password)
    val mismatch = confirmPassword != password

    Page(stringResource(R.string.register_title), back = onBack) { modifier ->
        ScrollPage(modifier) {
            Section(stringResource(R.string.register_title))
            if (!registrationOpen) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        stringResource(R.string.registration_closed),
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                modifier = Modifier.fillMaxWidth().testTag("registerName"),
                label = { Text(stringResource(R.string.name_label)) },
                singleLine = true,
                enabled = registrationOpen && !busy,
                isError = attempted && invalidName,
                supportingText = { if (attempted && invalidName) Text(stringResource(R.string.invalid_name)) },
            )
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                modifier = Modifier.fillMaxWidth().testTag("registerEmail"),
                label = { Text(stringResource(R.string.email)) },
                singleLine = true,
                enabled = registrationOpen && !busy,
                isError = attempted && invalidEmail,
                supportingText = { if (attempted && invalidEmail) Text(stringResource(R.string.invalid_email)) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                modifier = Modifier.fillMaxWidth().testTag("registerPassword"),
                label = { Text(stringResource(R.string.password)) },
                singleLine = true,
                enabled = registrationOpen && !busy,
                isError = attempted && invalidPassword,
                supportingText = { Text(stringResource(R.string.password_rules)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            OutlinedTextField(
                value = confirmPassword,
                onValueChange = { confirmPassword = it },
                modifier = Modifier.fillMaxWidth().testTag("registerConfirmPassword"),
                label = { Text(stringResource(R.string.confirm_password)) },
                singleLine = true,
                enabled = registrationOpen && !busy,
                isError = attempted && mismatch,
                supportingText = { if (attempted && mismatch) Text(stringResource(R.string.passwords_mismatch)) },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            )
            ErrorText(error)
            Button(
                enabled = registrationOpen && !busy,
                modifier = Modifier.fillMaxWidth().testTag("registerSubmit"),
                onClick = {
                    attempted = true
                    if (!invalidName && !invalidEmail && !invalidPassword && !mismatch) {
                        onRegister(name.trim(), email.trim(), password)
                    }
                },
            ) {
                Text(stringResource(R.string.register_action))
            }
            if (onSignInWithVk != null && registrationOpen) {
                OutlinedButton(
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag("registerVk"),
                    onClick = onSignInWithVk,
                ) {
                    Text(stringResource(R.string.sign_in_vk))
                }
            }
            TextButton(onClick = onPrivacy) { Text(stringResource(R.string.privacy_policy)) }
        }
    }
}

@Composable
internal fun ResetPasswordScreen(
    initialToken: String? = null,
    busy: Boolean,
    error: String?,
    statusMessage: String?,
    onRequestReset: (email: String) -> Unit,
    onConfirmReset: (token: String, newPassword: String) -> Unit,
    onBackToSignIn: () -> Unit,
) {
    var confirmMode by rememberSaveable(initialToken) { mutableStateOf(!initialToken.isNullOrBlank()) }
    var email by rememberSaveable { mutableStateOf("") }
    var token by rememberSaveable(initialToken) { mutableStateOf(initialToken.orEmpty()) }
    var newPassword by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var attempted by rememberSaveable { mutableStateOf(false) }

    val invalidEmail = !Patterns.EMAIL_ADDRESS.matcher(email.trim()).matches()
    val invalidToken = !isValidResetToken(token)
    val invalidPassword = !isValidStrongPassword(newPassword)
    val mismatch = confirmPassword != newPassword

    Page(stringResource(R.string.reset_password), back = onBackToSignIn) { modifier ->
        ScrollPage(modifier) {
            Section(stringResource(R.string.reset_password))
            statusMessage?.let { msg ->
                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Text(
                        msg,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                    )
                }
            }

            if (!confirmMode) {
                Text(
                    stringResource(R.string.reset_request_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = email,
                    onValueChange = { email = it },
                    modifier = Modifier.fillMaxWidth().testTag("resetEmail"),
                    label = { Text(stringResource(R.string.email)) },
                    singleLine = true,
                    enabled = !busy,
                    isError = attempted && invalidEmail,
                    supportingText = { if (attempted && invalidEmail) Text(stringResource(R.string.invalid_email)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                )
                ErrorText(error)
                Button(
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag("resetRequestSubmit"),
                    onClick = {
                        attempted = true
                        if (!invalidEmail) onRequestReset(email.trim())
                    },
                ) {
                    Text(stringResource(R.string.send_reset_link))
                }
                TextButton(
                    modifier = Modifier.testTag("switchToResetConfirm"),
                    onClick = {
                        attempted = false
                        confirmMode = true
                    },
                ) {
                    Text(stringResource(R.string.have_reset_token))
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        modifier = Modifier.fillMaxWidth().testTag("resetToken"),
                        label = { Text(stringResource(R.string.reset_token_label)) },
                        singleLine = true,
                        enabled = !busy,
                        isError = attempted && invalidToken,
                        supportingText = { if (attempted && invalidToken) Text(stringResource(R.string.invalid_reset_token)) },
                    )
                    OutlinedTextField(
                        value = newPassword,
                        onValueChange = { newPassword = it },
                        modifier = Modifier.fillMaxWidth().testTag("resetNewPassword"),
                        label = { Text(stringResource(R.string.new_password_label)) },
                        singleLine = true,
                        enabled = !busy,
                        isError = attempted && invalidPassword,
                        supportingText = { Text(stringResource(R.string.password_rules)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    OutlinedTextField(
                        value = confirmPassword,
                        onValueChange = { confirmPassword = it },
                        modifier = Modifier.fillMaxWidth().testTag("resetConfirmPassword"),
                        label = { Text(stringResource(R.string.confirm_password)) },
                        singleLine = true,
                        enabled = !busy,
                        isError = attempted && mismatch,
                        supportingText = { if (attempted && mismatch) Text(stringResource(R.string.passwords_mismatch)) },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    ErrorText(error)
                    Button(
                        enabled = !busy,
                        modifier = Modifier.fillMaxWidth().testTag("resetConfirmSubmit"),
                        onClick = {
                            attempted = true
                            if (!invalidToken && !invalidPassword && !mismatch) {
                                onConfirmReset(token.trim(), newPassword)
                            }
                        },
                    ) {
                        Text(stringResource(R.string.confirm_reset_action))
                    }
                    TextButton(onClick = onBackToSignIn) {
                        Text(stringResource(R.string.back_to_sign_in))
                    }
                }
            }
        }
    }
}
