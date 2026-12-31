package dev.teleplex.app.player

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log

/** Android's own switch for "may turn the screen off". It can do nothing else. */
class ScreenOffReceiver : DeviceAdminReceiver()

/** Turns the TV off when the sleep timer ends, if the person allowed it. */
object TvPower {
    private fun manager(context: Context) = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager?
    private fun receiver(context: Context) = ComponentName(context, ScreenOffReceiver::class.java)

    fun allowed(context: Context): Boolean = manager(context)?.isAdminActive(receiver(context)) == true

    /** Opens Android's question. False when this TV doesn't have it. */
    fun ask(context: Context): Boolean = runCatching {
        context.startActivity(
            Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, receiver(context))
                .putExtra(DevicePolicyManager.EXTRA_ADD_EXPLANATION, "Lets the sleep timer and the phone remote turn the TV off. Teleplex can't do anything else with it."),
        )
    }.isSuccess

    fun forbid(context: Context) {
        manager(context)?.removeActiveAdmin(receiver(context))
    }

    /** Without permission the picture just stops, and the TV goes off by its own idle time. */
    fun off(context: Context) {
        if (!allowed(context)) return
        try {
            manager(context)?.lockNow()
        } catch (e: SecurityException) {
            Log.w("Teleplex", "Couldn't turn the TV off", e)
        }
    }
}
