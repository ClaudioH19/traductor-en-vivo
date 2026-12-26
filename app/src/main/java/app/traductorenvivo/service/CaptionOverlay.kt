package app.traductorenvivo.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import app.traductorenvivo.R

/** Subtítulo flotante sobre otras apps. Se arrastra para moverlo. Usar solo desde el hilo principal. */
class CaptionOverlay(private val context: Context) {
    private val windows = context.getSystemService(WindowManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var view: TextView? = null
    private val params = LayoutParams(
        LayoutParams.WRAP_CONTENT,
        LayoutParams.WRAP_CONTENT,
        LayoutParams.TYPE_APPLICATION_OVERLAY,
        LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        y = context.resources.getDimensionPixelSize(R.dimen.caption_bottom)
    }

    /** Sin permiso para mostrarse sobre otras apps no hace nada. */
    fun show(text: String) {
        if (!Settings.canDrawOverlays(context)) return
        val current = view ?: create()
        current.maxWidth = context.resources.displayMetrics.widthPixels * 9 / 10
        current.text = text
        if (view == null) {
            try {
                windows.addView(current, params)
            } catch (e: RuntimeException) {
                // El permiso puede retirarse en cualquier momento.
                Log.w("CaptionOverlay", "No se pudo mostrar el subtítulo", e)
                return
            }
            view = current
        }
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed(::hide, VISIBLE_MS)
    }

    fun hide() {
        handler.removeCallbacksAndMessages(null)
        view?.let(windows::removeViewImmediate)
        view = null
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility") // Es la raíz de la ventana y solo se arrastra.
    private fun create(): TextView {
        val caption = LayoutInflater.from(context).inflate(R.layout.caption_overlay, null) as TextView
        var grabbedAt = 0f
        caption.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> grabbedAt = params.y + event.rawY
                MotionEvent.ACTION_MOVE -> {
                    params.y = (grabbedAt - event.rawY).toInt().coerceAtLeast(0)
                    windows.updateViewLayout(caption, params)
                }
            }
            true
        }
        return caption
    }

    private companion object {
        const val VISIBLE_MS = 10_000L
    }
}
