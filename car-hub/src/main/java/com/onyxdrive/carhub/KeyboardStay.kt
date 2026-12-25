package com.onyxdrive.carhub

import android.app.Activity
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.TextView
import java.util.Collections
import java.util.WeakHashMap

/**
 * Ported from AndroidAutoMaker's `KeyboardStay.java` to Kotlin.
 * Prevents the Android Auto / car display soft keyboard from dismissing or entering
 * fullscreen extract mode when typing into WebViews or search bars inside the hub.
 */
class KeyboardStay : ContentProvider() {

    override fun onCreate(): Boolean {
        val app = context?.applicationContext as? Application ?: return true
        app.registerActivityLifecycleCallbacks(Guard)
        return true
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    companion object {
        private val watchedDecorViews: MutableSet<View> =
            Collections.newSetFromMap(WeakHashMap())

        /**
         * Explicitly applies keyboard retention flags and focus editor guards to [activity].
         */
        fun applyTo(activity: Activity, forceApply: Boolean = false) {
            holdWindow(activity, forceApply)
            val decor = activity.window?.decorView ?: return
            if (watchedDecorViews.add(decor)) {
                decor.viewTreeObserver.addOnGlobalFocusChangeListener(
                    ViewTreeObserver.OnGlobalFocusChangeListener { _, newFocus ->
                        disarmEditor(newFocus)
                    }
                )
            }
            disarmEditor(activity.currentFocus)
        }

        private fun holdWindow(activity: Activity, forceApply: Boolean) {
            if (!forceApply && !isCarDisplay(activity)) return
            activity.window?.setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
            )
        }

        private fun disarmEditor(focus: View?) {
            val field = focus as? TextView ?: return
            if (!field.onCheckIsTextEditor()) return
            val options = field.imeOptions
            val next = options or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
            if (next != options) {
                field.imeOptions = next
            }
        }

        internal fun isCarDisplay(activity: Activity): Boolean {
            if (activity is CarHubActivity) return true
            val display = displayOf(activity) ?: return false
            if (display.displayId != Display.DEFAULT_DISPLAY) return true
            return runCatching {
                val name = display.name.orEmpty().lowercase()
                name.contains("gearhead") || name.contains("headless") || name.contains("virtual")
            }.getOrDefault(false)
        }

        private fun displayOf(activity: Activity): Display? = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                activity.display
            } else {
                @Suppress("DEPRECATION")
                activity.windowManager?.defaultDisplay
            }
        }.getOrNull()
    }

    private object Guard : Application.ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            applyTo(activity)
        }

        override fun onActivityStarted(activity: Activity) {
            applyTo(activity)
        }

        override fun onActivityResumed(activity: Activity) {
            applyTo(activity)
        }

        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
