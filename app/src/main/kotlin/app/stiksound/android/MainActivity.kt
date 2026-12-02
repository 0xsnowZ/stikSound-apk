package app.stiksound.android

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.IntentCompat
import app.stiksound.core.ui.theme.StikSoundTheme
import app.stiksound.feature.editor.EditorRoute
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private var incomingUri by mutableStateOf<Uri?>(null)
    private var incomingText by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)

        if (savedInstanceState == null) {
            extractIncomingIntent(intent)
        }

        setContent {
            StikSoundTheme {
                EditorRoute(
                    appVersion = BuildConfig.VERSION_NAME,
                    allowFlavorUpdateCheck = BuildConfig.ALLOW_GITHUB_UPDATE_CHECK,
                    incomingUri = incomingUri,
                    incomingText = incomingText,
                    onConsumeIncoming = {
                        incomingUri = null
                        incomingText = null
                    },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractIncomingIntent(intent)
    }

    private fun extractIncomingIntent(intent: Intent?) {
        if (intent == null) return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val streamUri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)
                if (streamUri != null) {
                    incomingUri = streamUri
                    incomingText = null
                } else if (!sharedText.isNullOrBlank()) {
                    incomingUri = null
                    incomingText = sharedText
                }
            }

            Intent.ACTION_VIEW -> {
                val viewUri = intent.data
                if (viewUri != null) {
                    incomingUri = viewUri
                    incomingText = null
                }
            }
        }
    }
}
