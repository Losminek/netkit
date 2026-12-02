package cz.netkit.app.ssh

import android.app.Activity
import android.app.KeyguardManager
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.*
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.withResumed
import kotlinx.coroutines.launch
import cz.netkit.app.R
import cz.netkit.app.ui.*
import cz.netkit.shared.ssh.SshUnlock

@Suppress("DEPRECATION") // Android 10 cannot combine STRONG and DEVICE_CREDENTIAL in BiometricPrompt.
@Composable
internal fun SshLockHost(access: SshAccess, modifier: Modifier, content: @Composable () -> Unit) {
    val activity = LocalActivity.current as FragmentActivity
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var credentialAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val scope = rememberCoroutineScope()
    fun finish(success: Boolean) {
        val action = pending ?: return
        if (!success) { pending = null; return }
        scope.launch {
            activity.lifecycle.withResumed {
                if (pending === action && !activity.isFinishing) {
                    pending = null
                    action()
                }
            }
        }
    }
    val credential = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        val request = credentialAction
        credentialAction = null
        if (request != null && pending === request) finish(it.resultCode == Activity.RESULT_OK)
    }
    DisposableEffect(access, activity) {
        val title = activity.getString(R.string.ssh_unlock)
        val manager = BiometricManager.from(activity)
        fun unavailable() {
            finish(false)
            Toast.makeText(activity, R.string.ssh_auth_unavailable, Toast.LENGTH_LONG).show()
        }
        fun confirmCredential() {
            val guard = activity.getSystemService(KeyguardManager::class.java)
            val intent = if (guard.isDeviceSecure) guard.createConfirmDeviceCredentialIntent(title, null) else null
            if (intent == null) unavailable() else {
                credentialAction = pending
                try { credential.launch(intent) }
                catch (_: android.content.ActivityNotFoundException) { credentialAction = null; unavailable() }
            }
        }
        val biometric = BiometricPrompt(activity, activity.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = finish(true)
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (pending == null) return
                val useCredential = Build.VERSION.SDK_INT == 29 && errorCode in setOf(
                    BiometricPrompt.ERROR_NEGATIVE_BUTTON, BiometricPrompt.ERROR_LOCKOUT,
                    BiometricPrompt.ERROR_LOCKOUT_PERMANENT, BiometricPrompt.ERROR_HW_UNAVAILABLE,
                )
                if (useCredential) confirmCredential()
                else {
                    finish(false)
                    Toast.makeText(activity, errString, Toast.LENGTH_SHORT).show()
                }
            }
        })
        access.prompt = { action ->
            if (pending == null) {
                pending = action
                scope.launch {
                    activity.lifecycle.withResumed {
                        if (pending !== action || activity.isFinishing) return@withResumed
                        val combined = Build.VERSION.SDK_INT >= 30
                        val allowed = if (combined) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_STRONG
                        if (manager.canAuthenticate(allowed) == BiometricManager.BIOMETRIC_SUCCESS) {
                            val info = BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(allowed)
                            if (!combined) info.setNegativeButtonText(activity.getString(R.string.ssh_device_credential))
                            biometric.authenticate(info.build())
                        } else if (!combined) confirmCredential() else unavailable()
                    }
                }
            }
        }
        onDispose {
            access.prompt = null
            credentialAction = null
            if (pending != null) { pending = null; biometric.cancelAuthentication() }
            access.leave()
        }
    }
    val grant by access.state.collectAsState()
    val holder = rememberSaveableStateHolder()
    if (grant.canView(SystemClock.elapsedRealtime())) holder.SaveableStateProvider("content") { content() }
    else Column(modifier.padding(Spacing.normal), verticalArrangement = Arrangement.spacedBy(Spacing.normal)) {
        ScreenHeader(stringResource(R.string.ssh_lock_title))
        PrimaryButton(stringResource(R.string.ssh_unlock), onClick = { access.protect { } },
            modifier = Modifier.testTag("ssh_unlock"))
    }
}

@Composable
internal fun SshLockSettings(access: SshAccess, grant: SshUnlock) {
    var menu by remember { mutableStateOf(false) }
    CheckRow(grant.enabled, stringResource(R.string.ssh_lock_title)) { access.setEnabled(it) }
    if (grant.enabled) Box {
        NeutralButton(stringResource(R.string.ssh_lock_duration, grant.minutes), onClick = { menu = true })
        NetKitMenu(expanded = menu, onDismiss = { menu = false }) {
            (0..15).forEach { minutes ->
                DropdownMenuItem(text = { Text(if (minutes == 0) stringResource(R.string.ssh_lock_each) else stringResource(R.string.ssh_lock_minutes, minutes)) },
                    onClick = { menu = false; access.setMinutes(minutes) })
            }
        }
    }
}
