package com.example.tail

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModelProvider
import com.example.tail.data.debug.OWN_PACKAGE
import com.example.tail.data.debug.DevRepository
import com.example.tail.data.debug.DevRoute
import com.example.tail.ui.dev.DevPopupSheet
import com.example.tail.ui.dev.DevPopupViewModel
import com.example.tail.ui.dev.DevPopupViewModelFactory
import com.example.tail.ui.dev.DevSideKey
import com.example.tail.ui.dev.DevStart
import com.example.tail.ui.theme.TailTheme

/**
 * The dev popup: a sheet over whichever app was in front — one of the
 * user's own apps when the side key was held there, Tail when its bubble
 * was tapped. The activity itself is transparent and in a task of its own,
 * so the app behind stays exactly where it was and is back the moment the
 * sheet closes.
 *
 * Started by [DevSideKey] (the side key) and the debug bubble; not exported.
 */
class DevPopupActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Transparent and edge to edge: the sheet pads itself for the nav bar and the keyboard.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)    // the sheet draws its own scrim

        val start = startFrom(intent)
        val repo = DevRepository.get(applicationContext)
        val vm: DevPopupViewModel = ViewModelProvider(this, DevPopupViewModelFactory(repo, start))[DevPopupViewModel::class.java]

        setContent {
            TailTheme(darkTheme = true) {
                DevPopupSheet(
                    vm = vm,
                    onClose = { finish() },
                    onQuickCapture = {
                        // In this popup's place, and marked so the side key's rule does not send it back here.
                        startActivity(
                            Intent(this, MediaCaptureActivity::class.java).apply {
                                action = DevSideKey.ACTION_MEDIA_CAPTURE
                                putExtra(DevSideKey.EXTRA_STRAIGHT_TO_CAPTURE, true)
                            }
                        )
                        finish()
                    }
                )
            }
        }
    }

    companion object {
        private const val EXTRA_PACKAGE = "dev_package"
        private const val EXTRA_ACTIVITY = "dev_activity"
        private const val EXTRA_ROUTE = "dev_route"

        /** The popup for [start]: an app and where in it the user was. */
        fun intent(context: Context, start: DevStart): Intent =
            Intent(context, DevPopupActivity::class.java).apply {
                putExtra(EXTRA_PACKAGE, start.packageName)
                start.activityClass?.let { putExtra(EXTRA_ACTIVITY, it) }
                start.route?.let { putExtra(EXTRA_ROUTE, it) }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }

        /** What the intent says; Tail and its current screen when it says nothing. */
        private fun startFrom(intent: Intent): DevStart {
            val packageName = intent.getStringExtra(EXTRA_PACKAGE).takeUnless { it.isNullOrBlank() } ?: OWN_PACKAGE
            val activityClass = intent.getStringExtra(EXTRA_ACTIVITY)?.takeUnless { it.isBlank() }
            val route = intent.getStringExtra(EXTRA_ROUTE)?.takeUnless { it.isBlank() }
                ?: if (packageName == OWN_PACKAGE) DevRoute.current else null
            return DevStart(packageName, activityClass, route)
        }
    }
}
