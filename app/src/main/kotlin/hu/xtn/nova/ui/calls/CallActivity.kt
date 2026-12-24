package hu.xtn.nova.ui.calls

import android.Manifest
import android.app.KeyguardManager
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.Rational
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import hu.xtn.nova.R
import hu.xtn.nova.call.Call
import hu.xtn.nova.call.CallPhase
import hu.xtn.nova.container
import hu.xtn.nova.data.ThemeMode
import hu.xtn.nova.group.GroupRequestRefused
import hu.xtn.nova.ui.LocalSession
import hu.xtn.nova.ui.theme.NovaTheme
import kotlinx.coroutines.launch
import java.io.IOException

/** Shows the current call, also above the lock screen and as a small window above other apps. */
class CallActivity : ComponentActivity() {
    private val calls get() = container.session.value?.calls
    private var isSmall by mutableStateOf(false)

    /** Goes on once the user has decided about the permissions. */
    private var onPermitted: (() -> Unit)? = null
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (isGranted(Manifest.permission.RECORD_AUDIO)) onPermitted?.invoke()
        else Toast.makeText(this, R.string.microphone_needed, Toast.LENGTH_SHORT).show()
        onPermitted = null
        finishWithoutCall()
    }
    private var isStarting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val transparent = android.graphics.Color.TRANSPARENT
        enableEdgeToEdge(SystemBarStyle.dark(transparent), SystemBarStyle.dark(transparent))
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        showAboveLockScreen()
        val session = container.session.value ?: return finish()
        setContent {
            val settings by container.settings.settings.collectAsStateWithLifecycle()
            NovaTheme(settings.copy(theme = ThemeMode.DARK)) {
                CompositionLocalProvider(LocalSession provides session) {
                    val call by session.calls.current.collectAsStateWithLifecycle()
                    val shown = call
                    if (shown != null) {
                        CallScreen(shown, isSmall, onAnswer = { answer(shown, it) }, onCamera = { switchCamera(shown, it) }, onLeave = ::leave)
                        LaunchedEffect(shown) { shown.state.collect(::offerSmallWindow) }
                    }
                    LaunchedEffect(shown == null) { finishWithoutCall() }
                }
            }
        }
        if (savedInstanceState == null) handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        val isVideo = intent.getBooleanExtra(IS_VIDEO, false)
        when (intent.action) {
            DIAL -> withPermissions(isVideo) { dial(intent.getLongExtra(CHAT_ID, 0), isVideo) }
            ANSWER -> calls?.current?.value?.let { answer(it, isVideo) }
        }
    }

    private fun dial(chatId: Long, isVideo: Boolean) {
        val session = container.session.value ?: return
        isStarting = true
        lifecycleScope.launch {
            try {
                session.database.chats().find(chatId)?.let { session.calls.start(it, isVideo) }
            } catch (failure: IOException) {
                fail(failure)
            } catch (failure: GroupRequestRefused) {
                fail(failure)
            } finally {
                isStarting = false
                finishWithoutCall()
            }
        }
    }

    /** Asks for the call itself, as a call that has just begun may not be on the screen yet. */
    private fun finishWithoutCall() {
        if (calls?.current?.value == null && onPermitted == null && !isStarting) finish()
    }

    private fun fail(failure: Exception) {
        Log.w("Nova", "the call cannot be started", failure)
        Toast.makeText(this, R.string.call_failed, Toast.LENGTH_SHORT).show()
    }

    private fun answer(call: Call, isVideo: Boolean) = withPermissions(isVideo) { call.answer(isVideo) }

    private fun switchCamera(call: Call, isOn: Boolean) = if (isOn) withPermissions(true) { call.setCamera(true) } else call.setCamera(false)

    private fun withPermissions(isVideo: Boolean, action: () -> Unit) {
        val missing = buildList {
            add(Manifest.permission.RECORD_AUDIO)
            if (isVideo) add(Manifest.permission.CAMERA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) add(Manifest.permission.BLUETOOTH_CONNECT)
        }.filterNot(::isGranted)
        if (missing.isEmpty()) return action()
        onPermitted = action
        getSystemService<KeyguardManager>()?.requestDismissKeyguard(this, null) // the question is not shown above the lock screen
        permissions.launch(missing.toTypedArray())
    }

    private fun isGranted(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun showAboveLockScreen() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
    }

    private fun showsVideo() = calls?.current?.value?.state?.value?.let { state ->
        state.phase == CallPhase.CONNECTED && (state.camera != null || state.people.any { it.video != null })
    } == true

    private fun smallWindow(isAutomatic: Boolean) = PictureInPictureParams.Builder().setAspectRatio(Rational(9, 16)).apply {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setAutoEnterEnabled(isAutomatic)
    }.build()

    private fun offerSmallWindow(@Suppress("UNUSED_PARAMETER") state: hu.xtn.nova.call.CallState) {
        if (hasSmallWindow()) setPictureInPictureParams(smallWindow(isAutomatic = showsVideo()))
    }

    private fun hasSmallWindow() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    /** The call goes on. */
    private fun leave() {
        if (!(showsVideo() && hasSmallWindow() && enterPictureInPictureMode(smallWindow(isAutomatic = true)))) moveTaskToBack(true)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && showsVideo() && hasSmallWindow()) enterPictureInPictureMode(smallWindow(true))
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        isSmall = isInPictureInPictureMode
    }

    companion object {
        private const val DIAL = "dial"
        private const val ANSWER = "answer"
        private const val CHAT_ID = "chat"
        private const val IS_VIDEO = "video"

        fun show(context: Context): Intent = Intent(context, CallActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        fun answer(context: Context, isVideo: Boolean): Intent = show(context).setAction(ANSWER).putExtra(IS_VIDEO, isVideo)

        fun dial(context: Context, chatId: Long, isVideo: Boolean) =
            context.startActivity(show(context).setAction(DIAL).putExtra(CHAT_ID, chatId).putExtra(IS_VIDEO, isVideo))
    }
}
