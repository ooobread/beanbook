package io.github.pintofi.beanbook.app.update

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat

/**
 * Receives status callbacks from Android's [PackageInstaller] for our in-app update session.
 *
 * When Android replies with [PackageInstaller.STATUS_PENDING_USER_ACTION], this receiver opens the
 * system confirmation activity so the user can approve the update explicitly.
 */
class AppUpdateInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm == null) {
                    AppUpdateController.onInstallFailed(status, detail)
                    return
                }
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try {
                    context.startActivity(confirm)
                    AppUpdateController.onInstallPromptOpened()
                } catch (error: ActivityNotFoundException) {
                    Log.w(TAG, "No installer activity available: ${error.message}")
                    AppUpdateController.onInstallFailed(PackageInstaller.STATUS_FAILURE, error.message)
                } catch (error: SecurityException) {
                    Log.w(TAG, "Installer confirmation refused: ${error.message}")
                    AppUpdateController.onInstallFailed(PackageInstaller.STATUS_FAILURE_BLOCKED, error.message)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> AppUpdateController.onInstallSuccess(context)
            PackageInstaller.STATUS_FAILURE_ABORTED -> AppUpdateController.onInstallCancelled()
            else -> AppUpdateController.onInstallFailed(status, detail)
        }
    }

    companion object {
        private const val TAG = "AppUpdateInstaller"
    }
}
