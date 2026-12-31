package com.aperture.app.ui.screens.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.aperture.app.data.cloud.AccountSessionState
import com.aperture.app.ui.components.ApertureBrandMark
import com.aperture.app.ui.components.ApertureLoadingIndicator
import com.aperture.app.ui.components.apertureFocusRing
import com.aperture.app.ui.theme.ApertureColors

/**
 * Full-screen login gate. Animelist requires an account: there is no skip or
 * guest entry. Shown whenever there is no valid session (first launch, after
 * logout, after account deletion, or when a saved session expires).
 */
@Composable
fun LoginGateScreen(
    session: AccountSessionState,
    onLoginClick: (email: String, password: String) -> Unit,
    onRegisterClick: (email: String, password: String, displayName: String) -> Unit,
    onForgotPasswordClick: (email: String) -> Unit = {},
    onResetPasswordClick: (token: String, newPassword: String) -> Unit = { _, _ -> },
    initialResetToken: String? = null,
    modifier: Modifier = Modifier,
) {
    // mode: signin / register / forgot / reset (reset via animelist://reset link)
    var mode by remember(initialResetToken) {
        mutableStateOf(if (initialResetToken.isNullOrBlank()) "signin" else "reset")
    }
    val registerMode = mode == "register"
    var confirmPassword by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }
    val busy = session.busy

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(ApertureColors.PureBlack)
            .statusBarsPadding(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 440.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            ApertureBrandMark(iconSize = 72.dp, showText = false)
            Text(
                text = "Animelist",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = ApertureColors.TextPrimary,
                textAlign = TextAlign.Center,
            )
            Text(
                text = when (mode) {
                    "register" -> "Create your account to start watching."
                    "forgot" -> "Enter your account email and we will send a reset link."
                    "reset" -> "Set a new password for your account."
                    else -> "Sign in to continue to Animelist."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = ApertureColors.TextTertiary,
                textAlign = TextAlign.Center,
            )

            Spacer(Modifier.height(6.dp))

            // Sign In / Create Account toggle
            if (mode == "signin" || mode == "register") Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(ApertureColors.CharcoalElevated, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                listOf(false to "Sign In", true to "Create Account").forEach { (isRegister, label) ->
                    val selected = registerMode == isRegister
                    Button(
                        onClick = {
                            mode = if (isRegister) "register" else "signin"
                            localError = null
                        },
                        enabled = !busy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (selected) {
                                ApertureColors.AccentWhite
                            } else {
                                ApertureColors.CharcoalElevated
                            },
                            contentColor = if (selected) {
                                ApertureColors.OnAccent
                            } else {
                                ApertureColors.TextSecondary
                            },
                        ),
                        shape = RoundedCornerShape(11.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 44.dp)
                            .apertureFocusRing(shape = RoundedCornerShape(11.dp))
                            .testTag(if (isRegister) "gate_register_tab" else "gate_sign_in_tab"),
                    ) {
                        Text(label, fontWeight = FontWeight.SemiBold)
                    }
                }
            }

            if (registerMode) {
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it },
                    label = { Text("Your name") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gate_register_name_field"),
                )
            }
            if (mode != "reset") OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email") },
                singleLine = true,
                enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gate_login_email_field"),
            )
            if (mode != "forgot") OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text(if (mode == "reset") "New password" else "Password") },
                singleLine = true,
                enabled = !busy,
                visualTransformation = if (showPassword) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                trailingIcon = {
                    IconButton(onClick = { showPassword = !showPassword }) {
                        Icon(
                            imageVector = if (showPassword) {
                                Icons.Rounded.VisibilityOff
                            } else {
                                Icons.Rounded.Visibility
                            },
                            contentDescription = if (showPassword) {
                                "Hide password"
                            } else {
                                "Show password"
                            },
                        )
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("gate_login_password_field"),
            )

            if (mode == "reset") {
                OutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { confirmPassword = it },
                    label = { Text("Confirm new password") },
                    singleLine = true,
                    enabled = !busy,
                    visualTransformation = if (showPassword) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("gate_reset_confirm_field"),
                )
            }

            val shownError = localError ?: session.errorMessage
            if (!shownError.isNullOrBlank()) {
                Text(
                    text = shownError,
                    style = MaterialTheme.typography.bodySmall,
                    color = ApertureColors.ErrorRed,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            } else if (!session.statusMessage.isNullOrBlank()) {
                Text(
                    text = session.statusMessage,
                    style = MaterialTheme.typography.bodySmall,
                    color = ApertureColors.TextSecondary,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Button(
                onClick = {
                    val cleanEmail = email.trim()
                    localError = when {
                        mode != "reset" &&
                            (!cleanEmail.contains("@") || !cleanEmail.contains(".")) ->
                            "Enter a valid email address."
                        mode != "forgot" && password.length < 8 ->
                            "Password must be at least 8 characters."
                        mode == "reset" && password != confirmPassword ->
                            "New password and confirmation do not match."
                        registerMode && displayName.isBlank() ->
                            "Enter your name."
                        else -> null
                    }
                    if (localError == null) {
                        when (mode) {
                            "register" -> onRegisterClick(cleanEmail, password, displayName.trim())
                            "forgot" -> onForgotPasswordClick(cleanEmail)
                            "reset" -> onResetPasswordClick(initialResetToken.orEmpty(), password)
                            else -> onLoginClick(cleanEmail, password)
                        }
                    }
                },
                enabled = !busy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = ApertureColors.AccentWhite,
                    contentColor = ApertureColors.OnAccent,
                ),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 52.dp)
                    .apertureFocusRing(shape = RoundedCornerShape(14.dp))
                    .testTag("gate_email_sign_in_button"),
            ) {
                if (busy) {
                    ApertureLoadingIndicator(
                        size = 20.dp,
                        color = ApertureColors.OnAccent,
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when (mode) {
                            "register" -> "Creating account..."
                            "forgot" -> "Sending reset link..."
                            "reset" -> "Setting new password..."
                            else -> "Signing in..."
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    Text(
                        when (mode) {
                            "register" -> "Create Account"
                            "forgot" -> "Send reset link"
                            "reset" -> "Set new password"
                            else -> "Sign In"
                        },
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            if (mode == "signin") {
                TextButton(
                    onClick = { mode = "forgot"; localError = null },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag("gate_forgot_password_link"),
                ) { Text("Forgot password?") }
            }
            TextButton(
                onClick = {
                    mode = if (mode == "signin") "register" else "signin"
                    localError = null
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    when (mode) {
                        "register" -> "Already have an account? Sign in"
                        "forgot", "reset" -> "Back to sign in"
                        else -> "New to Animelist? Create account"
                    },
                )
            }

            Text(
                text = "An Animelist account is required to use the app. " +
                    "Your library, history and profiles sync to your account.",
                style = MaterialTheme.typography.labelSmall,
                color = ApertureColors.TextTertiary,
                textAlign = TextAlign.Center,
            )
        }
    }
}
