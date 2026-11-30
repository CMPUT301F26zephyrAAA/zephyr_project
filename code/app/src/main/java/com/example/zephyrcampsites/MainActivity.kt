// Initializes the account and forwards lottery win notification taps to navigation.
package com.example.zephyrcampsites

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableStateOf
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import com.google.android.gms.location.LocationServices

private const val ACCESSIBILITY_MODE_KEY = "accessibilityMode"

class MainActivity : ComponentActivity() {
    private val accountsController = AccountsController()
    private val currentAccount = mutableStateOf<Account?>(null)
    private val accessibilityMode = mutableStateOf(false)
    private val accountLoading = mutableStateOf(true)
    private val profileDeletionInProgress = mutableStateOf(false)
    private val adminRefreshInProgress = mutableStateOf(false)
    private var adminRefreshVersion = 0

    // AI Citation [AI-53]
    // OpenAI, Codex, US 01.03.01, 2026-11-28. Handles push permission and activity intents.
    // See the team AI Documentation Google Doc.
    private val lotteryWinDestination = mutableStateOf<LotteryWinDestination?>(null)
    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            currentAccount.value?.let { LotteryWinPush.register(applicationContext, it.id) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        lotteryWinDestination.value = if (savedInstanceState == null) {
            LotteryWinDestination.fromIntent(intent)
        } else {
            LotteryWinDestination.parse(
                savedInstanceState.getString("lotteryWinAccount"),
                savedInstanceState.getString("lotteryWinLottery")
            )
        }
        val locationClient = LocationServices.getFusedLocationProviderClient(this)

        enableEdgeToEdge()
        initializeUser()

        val preferences = getPreferences(MODE_PRIVATE)
        accessibilityMode.value = preferences.getBoolean(ACCESSIBILITY_MODE_KEY, false)
        setContent {
            ZephyrCampsitesTheme(accessibilityMode = accessibilityMode.value) {
                CampsitesNavigation(
                    activityContext = this@MainActivity,
                    locationClient = locationClient,
                    accountsController = accountsController,
                    currentAccount = currentAccount,
                    accountLoading = accountLoading,
                    accessibilityMode = accessibilityMode,
                    onAccessibilityModeChanged = { enabled ->
                        accessibilityMode.value = enabled
                        preferences.edit().putBoolean(ACCESSIBILITY_MODE_KEY, enabled).apply()
                    },
                    profileDeletionInProgress = profileDeletionInProgress,
                    adminRefreshInProgress = adminRefreshInProgress,
                    onRetryAccount = { initializeUser() },
                    onFinishActivity = { finish() },
                    lotteryWinDestination = lotteryWinDestination.value,
                    onLotteryWinHandled = { lotteryWinDestination.value = null },
                    onEntrantHome = ::requestLotteryNotificationPermission
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        lotteryWinDestination.value = LotteryWinDestination.fromIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("lotteryWinAccount", lotteryWinDestination.value?.accountId)
        outState.putString("lotteryWinLottery", lotteryWinDestination.value?.lotteryId)
    }

    override fun onStart() {
        super.onStart()
        val account = currentAccount.value ?: return
        if (accountLoading.value || profileDeletionInProgress.value) {
            return
        }
        LotteryWinPush.register(applicationContext, account.id)

        val version = ++adminRefreshVersion
        adminRefreshInProgress.value = true
        accountsController.refreshAdminAccess(account.id) { isAdmin ->
            if (version != adminRefreshVersion) {
                return@refreshAdminAccess
            }
            val latestAccount = currentAccount.value
            if (!profileDeletionInProgress.value && latestAccount?.id == account.id) {
                currentAccount.value = latestAccount.withVerifiedAdminRole(isAdmin)
            }
            adminRefreshInProgress.value = false
        }
    }

    // [AI-03] OpenAI, ChatGPT, assistance with account initialization and callbacks.
    private fun initializeUser() {
        accountLoading.value = true

        accountsController.initializeAccount(
            onSuccess = { account ->
                LotteryWinPush.updatePreference(applicationContext, account)
                LotteryWinPush.register(applicationContext, account.id)
                currentAccount.value = account
                accountLoading.value = false
            },
            onError = { exception ->
                currentAccount.value = null
                accountLoading.value = false

                Toast.makeText(
                    this,
                    "Failed to load account: ${exception.message}",
                    Toast.LENGTH_LONG
                ).show()
            }
        )
    }

    /** Prompts once when an opted-in entrant opens their menu on Android 13 or later. */
    private fun requestLotteryNotificationPermission(account: Account) {
        if (!account.notificationsEnabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val preferences = getPreferences(MODE_PRIVATE)
        if (!preferences.getBoolean("askedForLotteryNotifications", false)) {
            preferences.edit().putBoolean("askedForLotteryNotifications", true).apply()
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
