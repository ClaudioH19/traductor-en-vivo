package app.traductorenvivo.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager

/** Batería y temperatura en un momento. */
data class Health(val batteryPercent: Int, val charging: Boolean, val celsius: Double, val thermalStatus: Int) {
    companion object {
        fun read(context: Context): Health {
            // Sin receptor, Android devuelve el último aviso de batería.
            val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            fun value(key: String) = battery?.getIntExtra(key, 0) ?: 0
            return Health(
                batteryPercent = value(BatteryManager.EXTRA_LEVEL) * 100 /
                    value(BatteryManager.EXTRA_SCALE).coerceAtLeast(1),
                charging = value(BatteryManager.EXTRA_PLUGGED) != 0,
                celsius = value(BatteryManager.EXTRA_TEMPERATURE) / 10.0,
                thermalStatus = context.getSystemService(PowerManager::class.java).currentThermalStatus,
            )
        }

        fun describe(thermalStatus: Int): String = when (thermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "normal"
            PowerManager.THERMAL_STATUS_LIGHT -> "algo tibio"
            PowerManager.THERMAL_STATUS_MODERATE -> "caliente"
            else -> "muy caliente, Android está bajando el rendimiento"
        }
    }
}
