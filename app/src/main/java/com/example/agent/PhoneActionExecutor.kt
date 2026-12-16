package com.example.agent

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.model.InstalledAppInfo
import java.util.UUID
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

class PhoneActionExecutor(private val context: Context) {

    private data class LaunchableAppRecord(
        val info: InstalledAppInfo,
        val activityName: String
    )

    private fun queryLaunchableRecords(): List<LaunchableAppRecord> {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PackageManager.MATCH_ALL
        } else {
            0
        }
        return pm.queryIntentActivities(mainIntent, flags)
            .mapNotNull { info ->
                val act = info.activityInfo ?: return@mapNotNull null
                val pkg = act.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifEmpty { pkg }
                LaunchableAppRecord(
                    info = InstalledAppInfo(packageName = pkg, label = label),
                    activityName = act.name
                )
            }
            .distinctBy { it.info.packageName }
            .sortedBy { it.info.label.lowercase() }
    }

    fun loadLaunchableApps(): List<InstalledAppInfo> =
        queryLaunchableRecords().map { it.info }

    fun launchApp(packageOrName: String): Pair<Boolean, String> {
        val query = packageOrName.trim()
        if (query.isEmpty()) return false to "Missing app name or package"

        val pm = context.packageManager
        // 1. Exact package match
        pm.getLaunchIntentForPackage(query)?.let { direct ->
            direct.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return tryLaunch(direct, "Launched $query")
        }

        // 2. Fuzzy / normalized / alias match across all installed launcher apps
        val records = queryLaunchableRecords()
        val matchedInfo = findBestMatchingApp(records.map { it.info }, query)
        val matchedRecord = matchedInfo?.let { info ->
            records.firstOrNull { it.info.packageName == info.packageName }
        }

        if (matchedRecord != null) {
            val launchIntent = pm.getLaunchIntentForPackage(matchedRecord.info.packageName)
                ?: Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    setClassName(matchedRecord.info.packageName, matchedRecord.activityName)
                }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            return tryLaunch(launchIntent, "Launched ${matchedRecord.info.label} (${matchedRecord.info.packageName})")
        }

        // 3. Standard Android system category & action fallbacks
        resolveAliasFallbackIntent(query.lowercase())?.let { aliasIntent ->
            aliasIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val (ok, msg) = tryLaunch(aliasIntent, "Opened $query")
            if (ok) return true to msg
        }

        return false to "App not found on device: $query"
    }

    fun callContact(recipient: String): Pair<Boolean, String> {
        val who = recipient.trim()
        if (who.isEmpty()) return false to "Missing recipient name or phone number."

        val literal = ContactsLookupHelper.extractPhoneNumberIfLiteral(who)
        if (literal == null && !ContactsLookupHelper.hasContactsPermission(context)) {
            return false to "Contacts permission required to call '$who' by name (or speak the phone number)."
        }

        val resolved = ContactsLookupHelper.resolveContactOrNumber(context, who)
            ?: return false to "No contact or phone number found for '$who'."

        val hasCallPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) ==
            PackageManager.PERMISSION_GRANTED
        val action = if (hasCallPerm) Intent.ACTION_CALL else Intent.ACTION_DIAL
        val intent = Intent(action, Uri.parse("tel:${Uri.encode(resolved.second)}")).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val mode = if (hasCallPerm) "Calling" else "Dialing"
        return tryLaunch(intent, "$mode ${resolved.first} (${resolved.second})")
    }

    suspend fun sendDirectSms(recipient: String?, body: String?): Pair<Boolean, String> {
        val who = recipient?.trim().orEmpty()
        val message = body?.trim().orEmpty()
        if (who.isEmpty()) return false to "Missing SMS recipient name or phone number."
        if (message.isEmpty()) return false to "Missing SMS message body."

        val literal = ContactsLookupHelper.extractPhoneNumberIfLiteral(who)
        if (literal == null && !ContactsLookupHelper.hasContactsPermission(context)) {
            return false to "Contacts permission is required to look up '$who', or provide their phone number directly."
        }

        val resolved = ContactsLookupHelper.resolveContactOrNumber(context, who)
            ?: return false to "No saved phone number found in Contacts for '$who'."

        val hasSmsPerm = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasSmsPerm) {
            return false to "Send SMS permission is required for direct texting. Grant it in Setup."
        }

        val smsManager = resolveDefaultSmsManager()
            ?: return false to "SMS service unavailable on this device."

        val sentAction = "com.example.FREEFALL_SMS_SENT_${UUID.randomUUID()}"
        val sentDeferred = CompletableDeferred<Int>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (!sentDeferred.isCompleted) {
                    sentDeferred.complete(resultCode)
                }
            }
        }

        return try {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(sentAction),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )

            val sentIntent = Intent(sentAction).setPackage(context.packageName)
            val sentPending = PendingIntent.getBroadcast(
                context,
                sentAction.hashCode(),
                sentIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_ONE_SHOT
            )

            val parts = smsManager.divideMessage(message)
            if (parts.size > 1) {
                val sentIntents = ArrayList<PendingIntent?>(parts.size).apply {
                    add(sentPending)
                    repeat(parts.size - 1) { add(null) }
                }
                smsManager.sendMultipartTextMessage(resolved.second, null, parts, sentIntents, null)
            } else {
                smsManager.sendTextMessage(resolved.second, null, message, sentPending, null)
            }

            val resultCode = withTimeoutOrNull(4500L) { sentDeferred.await() }
            when (resultCode) {
                null -> true to "SMS queued to ${resolved.first} (${resolved.second})"
                Activity.RESULT_OK -> true to "Sent SMS to ${resolved.first} (${resolved.second})"
                SmsManager.RESULT_ERROR_RADIO_OFF -> false to "Mobile radio is off (Airplane Mode?). Could not send SMS."
                SmsManager.RESULT_ERROR_NO_SERVICE -> false to "No cellular service available to send SMS."
                SmsManager.RESULT_ERROR_NULL_PDU -> false to "SMS PDU encoding failed."
                else -> false to "Carrier failed to send SMS (code $resultCode)."
            }
        } catch (e: Exception) {
            Log.e(TAG, "Direct SMS dispatch failed", e)
            false to (e.localizedMessage ?: "Failed to send SMS to ${resolved.first}")
        } finally {
            runCatching { context.unregisterReceiver(receiver) }
        }
    }

    private fun resolveDefaultSmsManager(): SmsManager? {
        val defaultSubId = SmsManager.getDefaultSmsSubscriptionId()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val base = context.getSystemService(SmsManager::class.java) ?: return null
            if (defaultSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                runCatching { base.createForSubscriptionId(defaultSubId) }.getOrNull() ?: base
            } else {
                base
            }
        } else {
            @Suppress("DEPRECATION")
            if (defaultSubId != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                runCatching { SmsManager.getSmsManagerForSubscriptionId(defaultSubId) }.getOrNull()
                    ?: SmsManager.getDefault()
            } else {
                SmsManager.getDefault()
            }
        }
    }

    fun openWhatsApp(recipient: String?, message: String?): Pair<Boolean, String> {
        val pm = context.packageManager
        val waPkg = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { pkg ->
            pm.getLaunchIntentForPackage(pkg) != null
        } ?: return false to "WhatsApp is not installed on this device"

        val who = recipient?.trim().orEmpty()
        if (who.isNotEmpty()) {
            val resolved = ContactsLookupHelper.resolveContactOrNumber(context, who)
            val digitsOnly = resolved?.second?.filter { it.isDigit() }?.takeIf { it.length >= 7 }
            if (digitsOnly != null) {
                val encodedMsg = message?.let { Uri.encode(it) }.orEmpty()
                val url = if (encodedMsg.isNotEmpty()) {
                    "https://api.whatsapp.com/send?phone=$digitsOnly&text=$encodedMsg"
                } else {
                    "https://api.whatsapp.com/send?phone=$digitsOnly"
                }
                val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                    setPackage(waPkg)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                val (ok, msg) = tryLaunch(intent, "Opened WhatsApp chat with ${resolved.first}")
                if (ok) return true to msg
            }
        }
        return launchApp(waPkg)
    }

    fun sendSmsDraft(recipient: String?, body: String?): Pair<Boolean, String> {
        val who = recipient?.trim().orEmpty()
        val resolved = if (who.isNotEmpty()) ContactsLookupHelper.resolveContactOrNumber(context, who) else null
        val target = resolved?.second ?: ""
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(target)}")).apply {
            if (!body.isNullOrBlank()) {
                putExtra("sms_body", body)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryLaunch(intent, "Opened SMS composer for ${resolved?.first ?: "recipient"}")
    }

    fun sendEmail(recipient: String?, subject: String?, body: String?): Pair<Boolean, String> {
        val resolvedEmail = recipient?.let { ContactsLookupHelper.resolveEmailByNameOrAddress(context, it) }
        val uriBuilder = StringBuilder("mailto:")
        if (!resolvedEmail.isNullOrBlank()) {
            uriBuilder.append(Uri.encode(resolvedEmail))
        }
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse(uriBuilder.toString())).apply {
            if (!subject.isNullOrBlank()) putExtra(Intent.EXTRA_SUBJECT, subject)
            if (!body.isNullOrBlank()) putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryLaunch(intent, "Opened email composer${resolvedEmail?.let { " to $it" }.orEmpty()}")
    }

    fun openSettingsPanel(target: String?): Pair<Boolean, String> {
        val normalized = target.orEmpty().lowercase().trim()
        val action = when {
            "wifi" in normalized || "wi-fi" in normalized -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_WIFI
                else Settings.ACTION_WIFI_SETTINGS
            }
            "internet" in normalized || "network" in normalized || "mobile data" in normalized -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_INTERNET_CONNECTIVITY
                else Settings.ACTION_WIRELESS_SETTINGS
            }
            "bluetooth" in normalized -> Settings.ACTION_BLUETOOTH_SETTINGS
            "volume" in normalized -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Settings.Panel.ACTION_VOLUME
                else Settings.ACTION_SOUND_SETTINGS
            }
            "sound" in normalized -> Settings.ACTION_SOUND_SETTINGS
            "display" in normalized || "brightness" in normalized -> Settings.ACTION_DISPLAY_SETTINGS
            "battery" in normalized -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "location" in normalized -> Settings.ACTION_LOCATION_SOURCE_SETTINGS
            "apps" in normalized -> Settings.ACTION_APPLICATION_SETTINGS
            "accessibility" in normalized -> Settings.ACTION_ACCESSIBILITY_SETTINGS
            "notification" in normalized -> Settings.ACTION_NOTIFICATION_ASSISTANT_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        val intent = Intent(action).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        val (ok, msg) = tryLaunch(intent, "Opened settings ($normalized)")
        if (ok) return true to msg
        val fallback = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
        return tryLaunch(fallback, "Opened System Settings")
    }

    fun openUrl(rawUrl: String): Pair<Boolean, String> {
        val normalized = if (rawUrl.startsWith("http://") || rawUrl.startsWith("https://")) {
            rawUrl
        } else {
            "https://$rawUrl"
        }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(normalized)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return tryLaunch(intent, "Opened URL $normalized")
    }

    private fun resolveAliasFallbackIntent(lowerQuery: String): Intent? {
        return when {
            "camera" in lowerQuery -> Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            "clock" in lowerQuery || "alarm" in lowerQuery -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            "browser" in lowerQuery || "chrome" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_BROWSER)
            "calculator" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALCULATOR)
            "calendar" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CALENDAR)
            "contact" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_CONTACTS)
            "email" in lowerQuery || "mail" in lowerQuery || "gmail" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)
            "gallery" in lowerQuery || "photo" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
            "message" in lowerQuery || "sms" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MESSAGING)
            "music" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MUSIC)
            "map" in lowerQuery -> Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_MAPS)
            "dialer" in lowerQuery || "phone" in lowerQuery -> Intent(Intent.ACTION_DIAL)
            "setting" in lowerQuery -> Intent(Settings.ACTION_SETTINGS)
            else -> null
        }
    }

    private fun tryLaunch(intent: Intent, successMessage: String): Pair<Boolean, String> {
        return try {
            context.startActivity(intent)
            true to successMessage
        } catch (e: Exception) {
            Log.e(TAG, "Failed launching intent: $successMessage", e)
            false to (e.localizedMessage ?: "No app available to handle action")
        }
    }

    companion object {
        private const val TAG = "PhoneActionExecutor"

        private val BRAND_ALIASES = mapOf(
            "twitter" to listOf("x", "twitter"),
            "yt" to listOf("youtube"),
            "ytmusic" to listOf("youtube music"),
            "wa" to listOf("whatsapp"),
            "whatsapp" to listOf("whatsapp", "whatsapp business"),
            "insta" to listOf("instagram"),
            "ig" to listOf("instagram"),
            "fb" to listOf("facebook"),
            "tg" to listOf("telegram"),
            "playstore" to listOf("google play store", "play store", "com.android.vending"),
            "appstore" to listOf("google play store", "play store", "com.android.vending"),
            "mail" to listOf("gmail", "email", "outlook"),
            "pics" to listOf("photos", "gallery"),
            "pictures" to listOf("photos", "gallery"),
            "text" to listOf("messages", "messaging"),
            "sms" to listOf("messages", "messaging"),
            "dialer" to listOf("phone", "dialer"),
            "browser" to listOf("chrome", "browser", "firefox", "edge")
        )

        fun findBestMatchingApp(apps: List<InstalledAppInfo>, rawQuery: String): InstalledAppInfo? {
            val query = rawQuery.trim()
            if (query.isEmpty()) return null
            val lower = query.lowercase()
            val compact = lower.replace(Regex("[^a-z0-9]"), "")
            val tokens = lower.split(Regex("[^a-z0-9]+")).filter { it.length >= 2 }

            // Exact package or exact label
            apps.firstOrNull { it.packageName.equals(query, ignoreCase = true) }?.let { return it }
            apps.firstOrNull { it.label.equals(query, ignoreCase = true) }?.let { return it }

            // Space/punctuation-stripped exact match (e.g. "whats app" -> "WhatsApp", "you tube" -> "YouTube")
            if (compact.isNotEmpty()) {
                apps.firstOrNull {
                    it.label.lowercase().replace(Regex("[^a-z0-9]"), "") == compact
                }?.let { return it }
            }

            // Brand / common alias expansion
            BRAND_ALIASES[compact]?.forEach { alias ->
                apps.firstOrNull {
                    it.label.equals(alias, ignoreCase = true) ||
                        it.packageName.equals(alias, ignoreCase = true) ||
                        it.label.lowercase().contains(alias)
                }?.let { return it }
            }

            // Prefix, contains, multi-token, and package match
            apps.firstOrNull { it.label.lowercase().startsWith(lower) }?.let { return it }
            apps.firstOrNull { it.label.lowercase().contains(lower) }?.let { return it }
            if (tokens.isNotEmpty()) {
                apps.firstOrNull { app ->
                    tokens.all { tok ->
                        app.label.lowercase().contains(tok) || app.packageName.lowercase().contains(tok)
                    }
                }?.let { return it }
            }
            apps.firstOrNull { it.packageName.lowercase().contains(lower) }?.let { return it }

            // Speech typo fallback via Levenshtein distance <= 1 on label >= 4 chars
            if (compact.length >= 4) {
                apps.firstOrNull { app ->
                    val appCompact = app.label.lowercase().replace(Regex("[^a-z0-9]"), "")
                    appCompact.length >= 4 && ContactsLookupHelper.levenshtein(appCompact, compact) <= 1
                }?.let { return it }
            }
            return null
        }
    }
}
