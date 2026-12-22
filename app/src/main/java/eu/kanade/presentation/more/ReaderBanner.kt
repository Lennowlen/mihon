package eu.kanade.presentation.more

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.unity3d.ads.IUnityAdsInitializationListener
import com.unity3d.ads.UnityAds
import com.unity3d.services.banners.BannerView
import com.unity3d.services.banners.UnityBannerSize
import eu.kanade.tachiyomi.BuildConfig
import java.util.concurrent.atomic.AtomicBoolean

// Komiku Reader: only an explicitly requested banner, never in the reader or incognito mode.
@Composable
internal fun ReaderBanner() {
    if (BuildConfig.READER_GAME.isBlank() || BuildConfig.READER_BANNER.isBlank()) return
    val context = LocalContext.current
    var requested by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        if (!requested) {
            androidx.compose.material3.TextButton(onClick = { requested = true }) {
                androidx.compose.material3.Text("Tampilkan iklan Unity Ads")
            }
        } else if (failed) {
            androidx.compose.material3.Text("Iklan tidak tersedia")
        } else if (ready) {
            AndroidView(
                modifier = Modifier.size(320.dp, 50.dp),
                factory = { ctx -> BannerView(ctx, BuildConfig.READER_BANNER, UnityBannerSize(320, 50)).apply { load() } },
                onReset = null,
                onRelease = { it.destroy() },
                update = {},
            )
        }
    }
    if (!requested) return
    DisposableEffect(context) {
        val active = AtomicBoolean(true)
        val testMode = !BuildConfig.READER_LIVE || BuildConfig.BUILD_TYPE != "release" || BuildConfig.DEBUG
        UnityAds.initialize(
            context.applicationContext,
            BuildConfig.READER_GAME,
            testMode,
            object : IUnityAdsInitializationListener {
                override fun onInitializationComplete() {
                    if (active.get()) ready = true
                }
                override fun onInitializationFailed(error: UnityAds.UnityAdsInitializationError?, message: String?) {
                    if (active.get()) failed = true
                }
            },
        )
        onDispose { active.set(false) }
    }
}
