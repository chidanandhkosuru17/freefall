package com.example.ai

import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.BuildConfig
import com.google.firebase.FirebaseApp
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appcheck.debug.DebugAppCheckProviderFactory
import com.google.firebase.appcheck.recaptcha.RecaptchaAppCheckProviderFactory
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AppCheckInit"

private const val DEBUG_TOKEN_EXTRA = "FIREBASE_APPCHECK_DEBUG_TOKEN"
private const val DEBUG_STORE_PREFIX = "com.google.firebase.appcheck.debug.store."
private const val DEBUG_SECRET_KEY = "com.google.firebase.appcheck.debug.DEBUG_SECRET"
private const val RECAPTCHA_SITE_KEY_RES = "recaptcha_site_key"

private const val FREEFALL_APPCHECK_PREFS = "freefall_appcheck_prefs"
private const val KEY_EXPLICIT_DEBUG_SOURCE = "explicit_debug_source"
private const val KEY_EXPLICIT_DEBUG_TOKEN = "explicit_debug_token"
private const val SOURCE_INTENT = "intent"
private const val SOURCE_MANUAL = "manual"

private val installedMode = AtomicReference<String?>(null)

fun configureAppCheck(
    context: Context,
    intent: Intent?,
    forceReinstall: Boolean = false
) {
    try {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(context)
        }

        val appPrefs = context.getSharedPreferences(FREEFALL_APPCHECK_PREFS, Context.MODE_PRIVATE)
        val intentToken = intent?.getStringExtra(DEBUG_TOKEN_EXTRA)?.trim().orEmpty()

        if (BuildConfig.DEBUG && intentToken.isNotEmpty()) {
            writeSdkDebugSecretSync(context, intentToken)
            appPrefs.edit()
                .putString(KEY_EXPLICIT_DEBUG_SOURCE, SOURCE_INTENT)
                .putString(KEY_EXPLICIT_DEBUG_TOKEN, intentToken)
                .commit()

            if (forceReinstall || installedMode.get() != SOURCE_INTENT) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                installedMode.set(SOURCE_INTENT)
                Log.d(TAG, "App Check debug secret configured from launch Intent extra.")
            }
            return
        }

        val savedSource = appPrefs.getString(KEY_EXPLICIT_DEBUG_SOURCE, null)
        val savedToken = appPrefs.getString(KEY_EXPLICIT_DEBUG_TOKEN, null)?.trim().orEmpty()
        if (BuildConfig.DEBUG && !savedSource.isNullOrBlank() && savedToken.isNotEmpty()) {
            writeSdkDebugSecretSync(context, savedToken)
            if (forceReinstall || installedMode.get() != savedSource) {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                installedMode.set(savedSource)
                Log.d(TAG, "DebugAppCheckProviderFactory installed from explicit $savedSource token.")
            }
            return
        }

        // Physical devices running debug builds without a harness debug token extra should
        // attest via reCAPTCHA Enterprise rather than generating an unregistered random debug UUID.
        val resId = context.resources.getIdentifier(
            RECAPTCHA_SITE_KEY_RES,
            "string",
            context.packageName
        )
        val siteKey = if (resId != 0) context.getString(resId).trim() else ""
        if (siteKey.isNotBlank()) {
            if (forceReinstall || installedMode.get() != "recaptcha") {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    RecaptchaAppCheckProviderFactory.getInstance(siteKey)
                )
                installedMode.set("recaptcha")
                Log.d(TAG, "RecaptchaAppCheckProviderFactory installed.")
            }
            return
        }

        if (BuildConfig.DEBUG) {
            if (forceReinstall || installedMode.get() != "debug_auto") {
                FirebaseAppCheck.getInstance().installAppCheckProviderFactory(
                    DebugAppCheckProviderFactory.getInstance()
                )
                installedMode.set("debug_auto")
                Log.w(TAG, "recaptcha_site_key missing; falling back to DebugAppCheckProviderFactory.")
            }
        } else {
            Log.e(TAG, "recaptcha_site_key string resource missing or blank.")
        }
    } catch (e: Exception) {
        Log.e(TAG, "Failed to initialize Firebase App Check", e)
    }
}

private fun writeSdkDebugSecretSync(context: Context, secret: String) {
    val persistenceKey = FirebaseApp.getInstance().persistenceKey
    val prefs = context.getSharedPreferences(
        "$DEBUG_STORE_PREFIX$persistenceKey",
        Context.MODE_PRIVATE
    )
    // CRITICAL: MUST use commit() synchronously before DebugAppCheckProviderFactory reads it.
    prefs.edit()
        .putString(DEBUG_SECRET_KEY, secret)
        .commit()
}

fun saveManualAppCheckDebugToken(context: Context, token: String): Boolean {
    val cleaned = token.trim()
    if (cleaned.isBlank()) return false
    val appContext = context.applicationContext
    if (FirebaseApp.getApps(appContext).isEmpty()) {
        FirebaseApp.initializeApp(appContext)
    }
    writeSdkDebugSecretSync(appContext, cleaned)
    appContext.getSharedPreferences(FREEFALL_APPCHECK_PREFS, Context.MODE_PRIVATE)
        .edit()
        .putString(KEY_EXPLICIT_DEBUG_SOURCE, SOURCE_MANUAL)
        .putString(KEY_EXPLICIT_DEBUG_TOKEN, cleaned)
        .commit()
    configureAppCheck(appContext, intent = null, forceReinstall = true)
    return true
}

fun clearManualAppCheckDebugToken(context: Context) {
    val appContext = context.applicationContext
    appContext.getSharedPreferences(FREEFALL_APPCHECK_PREFS, Context.MODE_PRIVATE)
        .edit()
        .remove(KEY_EXPLICIT_DEBUG_SOURCE)
        .remove(KEY_EXPLICIT_DEBUG_TOKEN)
        .commit()
    installedMode.set(null)
    configureAppCheck(appContext, intent = null, forceReinstall = true)
}

fun hasManualAppCheckDebugToken(context: Context): Boolean {
    val appPrefs = context.applicationContext.getSharedPreferences(FREEFALL_APPCHECK_PREFS, Context.MODE_PRIVATE)
    return appPrefs.getString(KEY_EXPLICIT_DEBUG_SOURCE, null) == SOURCE_MANUAL &&
        !appPrefs.getString(KEY_EXPLICIT_DEBUG_TOKEN, null).isNullOrBlank()
}

fun getAppCheckProviderLabel(context: Context): String {
    val appPrefs = context.applicationContext.getSharedPreferences(FREEFALL_APPCHECK_PREFS, Context.MODE_PRIVATE)
    return when (installedMode.get() ?: appPrefs.getString(KEY_EXPLICIT_DEBUG_SOURCE, null)) {
        SOURCE_INTENT -> "Debug Token (Launch Extra)"
        SOURCE_MANUAL -> "Debug Token (Custom)"
        "debug_auto" -> "Debug Auto-UUID"
        else -> "reCAPTCHA Enterprise"
    }
}

fun isAppCheckReady(context: Context): Boolean = runCatching {
    FirebaseApp.getApps(context).isNotEmpty() || FirebaseApp.initializeApp(context) != null
}.getOrDefault(false)

suspend fun forceRefreshAppCheckToken(context: Context, intent: Intent? = null): Result<String> {
    configureAppCheck(context.applicationContext, intent, forceReinstall = intent != null)
    val result = withTimeoutOrNull(15_000L) {
        suspendCancellableCoroutine<Result<String>> { cont ->
            try {
                FirebaseAppCheck.getInstance()
                    .getAppCheckToken(true)
                    .addOnSuccessListener { token ->
                        if (cont.isActive) {
                            val value = token.token
                            if (value.isNotBlank()) {
                                Log.d(TAG, "Force-refreshed Firebase App Check token successfully.")
                                cont.resume(Result.success(value))
                            } else {
                                cont.resume(Result.failure(IllegalStateException("App Check returned an empty token.")))
                            }
                        }
                    }
                    .addOnFailureListener { err ->
                        Log.w(TAG, "Force-refreshing App Check token failed", err)
                        if (cont.isActive) cont.resume(Result.failure(err))
                    }
            } catch (e: Exception) {
                Log.e(TAG, "Exception requesting fresh App Check token", e)
                if (cont.isActive) cont.resume(Result.failure(e))
            }
        }
    }
    return result ?: Result.failure(IllegalStateException("Timed out refreshing Firebase App Check token."))
}
