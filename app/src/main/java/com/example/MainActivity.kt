package com.example

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ai.configureAppCheck
import com.example.ui.FreefallApp
import com.example.ui.MainViewModel
import com.example.ui.theme.FreefallTheme

class MainActivity : ComponentActivity() {

    private var activeViewModel: MainViewModel? = null
    private var pendingMicPromptTrigger = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // STEP 1: Configure App Check with launch intent before any UI or ViewModels
        configureAppCheck(this, intent)

        enableEdgeToEdge()
        if (intent?.getBooleanExtra(EXTRA_REQUEST_MIC, false) == true) {
            pendingMicPromptTrigger.value = true
        }

        setContent {
            val vm: MainViewModel = viewModel()
            activeViewModel = vm
            var pendingEnableWakeWord by remember { mutableStateOf(false) }
            var pendingStartVoice by remember { mutableStateOf(false) }
            val requestMicNow by pendingMicPromptTrigger

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                vm.refreshPermissions()
                vm.refreshWakeListenerAfterPermission()
            }

            val micPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted ->
                vm.refreshPermissions()
                if (granted && pendingStartVoice) {
                    pendingStartVoice = false
                    vm.toggleVoiceInput()
                } else {
                    pendingStartVoice = false
                }
                if (granted && pendingEnableWakeWord) {
                    pendingEnableWakeWord = false
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                        ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
                        PackageManager.PERMISSION_GRANTED
                    ) {
                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                    vm.setWakeWordEnabled(true)
                    vm.refreshWakeListenerAfterPermission()
                } else {
                    pendingEnableWakeWord = false
                }
            }

            val callPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                vm.refreshPermissions()
            }

            val smsPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                vm.refreshPermissions()
            }

            val contactsPermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) {
                vm.refreshPermissions()
            }

            val batchRuntimePermissionsLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestMultiplePermissions()
            ) {
                vm.refreshPermissions()
                vm.refreshWakeListenerAfterPermission()
            }

            val screenCaptureLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.StartActivityForResult()
            ) { result ->
                if (result.resultCode == Activity.RESULT_OK && result.data != null) {
                    vm.attachMediaProjectionToken(result.resultCode, result.data!!)
                    vm.refreshPermissions()
                }
            }

            LaunchedEffect(Unit) {
                val prefs = getSharedPreferences("freefall_prefs", Context.MODE_PRIVATE)
                val alreadyPrompted = prefs.getBoolean("initial_runtime_perms_asked", false)
                if (!alreadyPrompted) {
                    val needed = buildList {
                        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                            add(Manifest.permission.RECORD_AUDIO)
                        }
                        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                            add(Manifest.permission.READ_CONTACTS)
                        }
                        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
                            add(Manifest.permission.CALL_PHONE)
                        }
                        if (ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                            add(Manifest.permission.SEND_SMS)
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(this@MainActivity, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        ) {
                            add(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    }
                    prefs.edit().putBoolean("initial_runtime_perms_asked", true).apply()
                    if (needed.isNotEmpty()) {
                        batchRuntimePermissionsLauncher.launch(needed.toTypedArray())
                    }
                }
            }

            LaunchedEffect(requestMicNow) {
                if (requestMicNow) {
                    pendingMicPromptTrigger.value = false
                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                }
            }

            val hologramTheme by vm.hologramTheme.collectAsStateWithLifecycle()

            FreefallTheme(hologramTheme = hologramTheme) {
                FreefallApp(
                    viewModel = vm,
                    onOpenAccessibilitySettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onOpenAppInfoSettings = {
                        val uri = Uri.fromParts("package", packageName, null)
                        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri))
                    },
                    onOpenOverlaySettings = {
                        val uri = Uri.parse("package:$packageName")
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, uri))
                    },
                    onRequestScreenCapture = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                        val mgr = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                        screenCaptureLauncher.launch(mgr.createScreenCaptureIntent())
                    },
                    onRequestMicPermission = {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onRequestCallPermission = {
                        callPermissionLauncher.launch(Manifest.permission.CALL_PHONE)
                    },
                    onRequestSmsPermission = {
                        smsPermissionLauncher.launch(Manifest.permission.SEND_SMS)
                    },
                    onRequestContactsPermission = {
                        contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                    },
                    onRequestNotificationPermission = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onRequestAllRuntimePermissions = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            add(Manifest.permission.READ_CONTACTS)
                            add(Manifest.permission.SEND_SMS)
                            add(Manifest.permission.CALL_PHONE)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        batchRuntimePermissionsLauncher.launch(perms)
                    },
                    onToggleVoice = {
                        val hasMic = ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            vm.toggleVoiceInput()
                        } else {
                            pendingStartVoice = true
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onStartPushToTalk = {
                        val hasMic = ContextCompat.checkSelfPermission(
                            this,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) {
                            vm.startPushToTalk()
                        } else {
                            pendingStartVoice = true
                            micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        }
                    },
                    onReleasePushToTalk = {
                        vm.releasePushToTalk()
                    },
                    onToggleWakeWord = { enable ->
                        if (!enable) {
                            pendingEnableWakeWord = false
                            vm.setWakeWordEnabled(false)
                        } else {
                            val hasMic = ContextCompat.checkSelfPermission(
                                this,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                            if (hasMic) {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                    ContextCompat.checkSelfPermission(
                                        this,
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) != PackageManager.PERMISSION_GRANTED
                                ) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                vm.setWakeWordEnabled(true)
                                vm.refreshWakeListenerAfterPermission()
                            } else {
                                pendingEnableWakeWord = true
                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }
                    }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        configureAppCheck(this, intent)
        if (intent.getBooleanExtra(EXTRA_REQUEST_MIC, false)) {
            pendingMicPromptTrigger.value = true
        }
    }

    override fun onResume() {
        super.onResume()
        activeViewModel?.refreshPermissions()
    }

    companion object {
        const val EXTRA_REQUEST_MIC = "extra_request_mic"
    }
}
