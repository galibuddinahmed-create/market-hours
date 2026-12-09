package com.gahmed.markethours

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** First-launch checklist: everything Android (and Xiaomi in particular) needs for alerts to arrive on time. */
class SetupActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var column: LinearLayout
    private val refreshers = mutableListOf<() -> Unit>()

    private val isXiaomi: Boolean
        get() = listOf(Build.MANUFACTURER, Build.BRAND).any {
            it.lowercase() in setOf("xiaomi", "redmi", "poco")
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        applyAppTheme()
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = column().apply {
            setBackgroundColor(themeColor(R.attr.mhBackground))
        }
        root.addView(topBar("Phone setup") { finish() })

        column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(32))
        }
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            padSystemBarsBottom()
            addView(column)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        val introCard = cardSurface(
            paddingH = 14,
            paddingV = 12,
            fill = themeColor(R.attr.mhBrandSoft),
            stroke = themeColor(R.attr.mhBrandStroke)
        )
        introCard.addView(label(
            "Android phones hold back background apps to save battery – Xiaomi, Redmi and POCO phones " +
                "especially. Do each step below once so alerts arrive on time, even with the screen off. " +
                "You can come back here any time from “Phone setup guide”.",
            13.5f,
            color = themeColor(R.attr.mhTextPrimary)
        ).apply {
            setLineSpacing(0f, 1.25f)
        })
        column.addView(introCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(14)
        })

        var n = 1
        step(n++, "Allow notifications", "Lets the app show alerts, the morning summary and the always-on market status.",
            "Allow notifications", { Notifier.notificationsAllowed(this) }) { requestNotifications() }
        if (!Scheduler.exactAlarmsAllowed(this)) {
            step(n++, "Allow alarms and reminders", "Lets alerts go off at the exact minute. Switch it on for Market Hours.",
                "Open alarm setting", { Scheduler.exactAlarmsAllowed(this) }) { requestExactAlarms() }
        }
        step(n++, "Turn off battery optimisation", "Tap the button, then choose “Allow”.",
            "Turn off optimisation", { ignoringBatteryOptimizations() }) { requestBatteryExemption() }

        if (isXiaomi) {
            step(n++, "Turn on Autostart",
                "Find “Market Hours” in the list and switch it on. This keeps alerts working after a reboot.",
                "Open Autostart", null) { openXiaomiAutostart() }
            step(n++, "Battery saver: No restrictions",
                "On the App info screen tap “Battery saver” (or “Battery”) and choose “No restrictions”.",
                "Open App info", null) { openAppDetails() }
            step(n++, "Pop-up and lock screen",
                "Tap “Alarms” and switch on Floating notifications and Lock screen notifications, so you " +
                    "can tap “Stop alarm”. Do the same for “Session, index and news alerts”. Xiaomi turns these off for new apps.",
                "Open notification settings", null) { openNotificationSettings() }
        } else {
            step(n++, "Allow background activity",
                "On the App info screen open “Battery” and choose “Unrestricted” (or " +
                    "“No restrictions”). If your phone has an “Autostart” or “Allow background " +
                    "activity” switch, turn it on too.",
                "Open App info", null) { openAppDetails() }
        }

        step(n, "Turn up the alarm volume",
            "⏰ alarms ring like an alarm clock, at your phone’s alarm volume – even on silent. " +
                "Make sure the alarm volume slider isn’t at zero.",
            "Open sound settings", { !AlarmService.alarmVolumeIsOff(this) }) { tryStart(Intent(Settings.ACTION_SOUND_SETTINGS)) }

        column.addView(pillButton("Done", primary = true) {
            prefs.setupDone = true
            Scheduler.update(this@SetupActivity)
            finish()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(16)
        })

        // Android 13+: ask for notification permission straight away the first time.
        if (Build.VERSION.SDK_INT >= 33 && !prefs.notificationPermissionAsked &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            prefs.notificationPermissionAsked = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshers.forEach { it() }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshers.forEach { it() }
        Scheduler.update(this)
    }

    private fun step(
        number: Int,
        title: String,
        body: String,
        buttonText: String?,
        isDone: (() -> Boolean)?,
        action: (() -> Unit)?,
    ) {
        val card = cardSurface(paddingH = 14, paddingV = 14)

        val headerRow = row()
        val numBadge = TextView(this).apply {
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        val size = dp(28)
        headerRow.addView(numBadge, LinearLayout.LayoutParams(size, size).apply { rightMargin = dp(10) })

        val titleView = label(title, 16f, bold = true)
        headerRow.addWeighted(titleView)

        val doneBadge = badge("Done", themeColor(R.attr.mhSuccess), themeColor(R.attr.mhSuccessSoft), themeColor(R.attr.mhSuccessStroke)).apply {
            visibility = View.GONE
        }
        headerRow.addView(doneBadge)
        card.addView(headerRow)

        card.addView(label(body, 13.5f, color = themeColor(R.attr.mhTextSecondary), top = 8).apply {
            setLineSpacing(0f, 1.25f)
        })

        var btn: TextView? = null
        if (buttonText != null && action != null) {
            btn = pillButton(buttonText) { action() }
            card.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12)
            })
        }

        val refresh: () -> Unit = {
            val done = isDone?.invoke()
            if (done == true) {
                numBadge.text = "✓"
                numBadge.setTextColor(Color.WHITE)
                numBadge.background = roundedBg(themeColor(R.attr.mhSuccess), radiusDp = 14)
                doneBadge.visibility = View.VISIBLE
                card.background = roundedBg(themeColor(R.attr.mhSurface), radiusDp = 16, strokeColor = themeColor(R.attr.mhSuccessStroke))
                btn?.let {
                    it.setTextColor(themeColor(R.attr.mhTextPrimary))
                    it.background = rippleBg(themeColor(R.attr.mhSurfaceAlt), radiusDp = 12, strokeColor = themeColor(R.attr.mhBorder))
                }
            } else {
                numBadge.text = number.toString()
                numBadge.setTextColor(themeColor(R.attr.mhBrand))
                numBadge.background = roundedBg(themeColor(R.attr.mhBrandSoft), radiusDp = 14, strokeColor = themeColor(R.attr.mhBrandStroke))
                doneBadge.visibility = View.GONE
                card.background = roundedBg(themeColor(R.attr.mhSurface), radiusDp = 16, strokeColor = themeColor(R.attr.mhBorder))
                btn?.let {
                    if (done == false) {
                        it.setTextColor(themeColor(R.attr.mhBrandOn))
                        it.background = rippleBg(themeColor(R.attr.mhBrand), radiusDp = 12)
                    } else {
                        it.setTextColor(themeColor(R.attr.mhTextPrimary))
                        it.background = rippleBg(themeColor(R.attr.mhSurfaceAlt), radiusDp = 12, strokeColor = themeColor(R.attr.mhBorder))
                    }
                }
            }
        }
        refresh()
        refreshers += refresh
        column.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        })
    }

    private fun requestNotifications() {
        if (Notifier.notificationsAllowed(this)) {
            toast("Already allowed ✓")
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !prefs.notificationPermissionAsked &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            prefs.notificationPermissionAsked = true
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        } else {
            openNotificationSettings()
        }
    }

    private fun requestExactAlarms() {
        if (Build.VERSION.SDK_INT < 31) return
        if (!tryStart(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))) {
            openAppDetails()
        }
    }

    private fun ignoringBatteryOptimizations(): Boolean =
        systemService<PowerManager>().isIgnoringBatteryOptimizations(packageName)

    private fun requestBatteryExemption() {
        if (ignoringBatteryOptimizations()) {
            toast("Already done ✓")
            return
        }
        val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        if (!tryStart(ask)) tryStart(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    }

    private fun openXiaomiAutostart() {
        val candidates = listOf(
            Intent().setComponent(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            ),
            Intent("miui.intent.action.OP_AUTO_START").addCategory(Intent.CATEGORY_DEFAULT),
        )
        if (candidates.none { tryStart(it) }) {
            toast("Couldn't open Autostart directly. On App info, look for “Autostart”.")
            openAppDetails()
        }
    }

    private fun openAppDetails() {
        tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    /** The app's notification settings, listing each kind of notification (alarms, alerts, countdown). */
    private fun openNotificationSettings() {
        tryStart(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun tryStart(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }

    private companion object {
        const val REQUEST_NOTIFICATIONS = 1
    }
}
