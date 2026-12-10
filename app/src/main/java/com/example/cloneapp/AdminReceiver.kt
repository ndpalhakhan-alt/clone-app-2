package com.example.cloneapp

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter

const val ACTION_CLONE = "com.example.cloneapp.CLONE"

class AdminReceiver : DeviceAdminReceiver() {

    override fun onProfileProvisioningComplete(context: Context, intent: Intent) {
        val dpm = context.getSystemService(DevicePolicyManager::class.java)
        val admin = ComponentName(context, AdminReceiver::class.java)

        dpm.setProfileName(admin, "Clone Space")

        val filter = IntentFilter(ACTION_CLONE)
        filter.addCategory(Intent.CATEGORY_DEFAULT)
        dpm.addCrossProfileIntentFilter(
            admin, filter,
            DevicePolicyManager.FLAG_PARENT_CAN_ACCESS_MANAGED
        )

        dpm.setProfileEnabled(admin)
    }
}
