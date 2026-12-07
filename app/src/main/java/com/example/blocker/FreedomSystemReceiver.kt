package com.example.blocker

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.FreedomApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Handles exact AlarmManager triggers for automatic schedule activation/deactivation,
 * reboot recovery (BOOT_COMPLETED / LOCKED_BOOT_COMPLETED), app upgrades, exact alarm
 * permission changes, and system clock/timezone changes.
 */
class FreedomSystemReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val app = context.applicationContext as? FreedomApplication ?: return
        val pendingResult = goAsync()

        val isExactAlarmPermChanged = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED

        CoroutineScope(Dispatchers.IO).launch {
            try {
                when {
                    action == Intent.ACTION_BOOT_COMPLETED ||
                        action == Intent.ACTION_LOCKED_BOOT_COMPLETED ||
                        action == ACTION_QUICKBOOT_POWERON ||
                        action == ACTION_HTC_QUICKBOOT_POWERON -> {
                        app.container.repository.onDeviceBooted()
                    }
                    action == Intent.ACTION_TIME_CHANGED ||
                        action == Intent.ACTION_TIMEZONE_CHANGED ||
                        action == Intent.ACTION_MY_PACKAGE_REPLACED ||
                        action == ACTION_EVALUATE_SESSIONS ||
                        isExactAlarmPermChanged -> {
                        app.container.repository.reconcileSessionState()
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION_EVALUATE_SESSIONS = "com.example.freedom.ACTION_EVALUATE_SESSIONS"
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_HTC_QUICKBOOT_POWERON = "com.htc.intent.action.QUICKBOOT_POWERON"
    }
}
