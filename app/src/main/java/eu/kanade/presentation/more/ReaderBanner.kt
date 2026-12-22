package eu.kanade.presentation.more

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.unity3d.ads.IUnityAdsInitializationListener
import com.unity3d.ads.IUnityAdsLoadListener
import com.unity3d.ads.IUnityAdsShowListener
import com.unity3d.ads.UnityAds
import com.unity3d.ads.UnityAdsShowOptions
import com.unity3d.services.banners.BannerView
import com.unity3d.services.banners.UnityBannerSize
import eu.kanade.tachiyomi.BuildConfig
import kotlinx.coroutines.delay

// Komiku Reader: one shared session, no automatic full-screen retries.
internal object ReaderAds {
    private val main = Handler(Looper.getMainLooper())
    private val loaded = mutableSetOf<String>()
    private val loading = mutableSetOf<String>()
    private var starting = false
    private var showing = false
    private var lastBreak = SystemClock.elapsedRealtime()
    private var advances = 0
    var initialized by mutableStateOf(false)
        private set
    var until by mutableLongStateOf(0L)
        private set

    private fun prefs(context: Context) = context.getSharedPreferences("reader_bonus", Context.MODE_PRIVATE)

    fun start(context: Context) {
        until = prefs(context).getLong("until", 0L).takeIf { it > System.currentTimeMillis() } ?: 0L
        if (until > System.currentTimeMillis() || starting || showing) return
        if (initialized) {
            load(BuildConfig.READER_REWARD)
            load(BuildConfig.READER_INTERSTITIAL)
            return
        }
        starting = true
        UnityAds.initialize(
            context.applicationContext,
            BuildConfig.READER_GAME,
            !BuildConfig.READER_LIVE || BuildConfig.BUILD_TYPE != "release" || BuildConfig.DEBUG,
            object : IUnityAdsInitializationListener {
                override fun onInitializationComplete() {
                    main.post {
                        initialized = true
                        starting = false
                        load(BuildConfig.READER_REWARD)
                        load(BuildConfig.READER_INTERSTITIAL)
                    }
                }
                override fun onInitializationFailed(error: UnityAds.UnityAdsInitializationError?, message: String?) {
                    main.post { starting = false }
                }
            },
        )
    }

    private fun load(id: String) {
        if (id in loaded || !loading.add(id)) return
        UnityAds.load(id, object : IUnityAdsLoadListener {
            override fun onUnityAdsAdLoaded(placementId: String) {
                main.post { loading.remove(id); loaded.add(id) }
            }
            override fun onUnityAdsFailedToLoad(placementId: String, error: UnityAds.UnityAdsLoadError, message: String) {
                main.post { loading.remove(id) }
            }
        })
    }

    fun next(activity: Activity, proceed: () -> Unit) {
        start(activity)
        if (showing) return
        if (until > System.currentTimeMillis() || ++advances < 3 ||
            SystemClock.elapsedRealtime() - lastBreak < 180_000 || loaded.isEmpty()
        ) {
            proceed()
            return
        }
        advances = 0
        lastBreak = SystemClock.elapsedRealtime()
        val reward = BuildConfig.READER_REWARD
        val regular = BuildConfig.READER_INTERSTITIAL
        if (reward !in loaded) {
            show(activity, regular, proceed)
            return
        }
        val normal = regular in loaded
        android.app.AlertDialog.Builder(activity)
            .setTitle("Lanjut ke bab berikutnya?")
            .setMessage("Tonton video sampai selesai untuk 30 menit tanpa iklan. Tidak perlu mengeklik iklan.")
            .setPositiveButton("Tonton video") { _, _ -> show(activity, reward, proceed) }
            .setNegativeButton(if (normal) "Lanjut dengan iklan biasa" else "Lanjut") { _, _ ->
                if (normal) show(activity, regular, proceed) else proceed()
            }
            .setNeutralButton("Batal", null)
            .show()
    }

    private fun show(activity: Activity, id: String, proceed: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed || showing) return
        if (!loaded.remove(id)) return proceed()
        showing = true
        var done = false
        val app = activity.applicationContext
        fun finish(completed: Boolean) {
            main.post {
                if (done) return@post
                done = true
                showing = false
                lastBreak = SystemClock.elapsedRealtime()
                if (completed && id == BuildConfig.READER_REWARD) {
                    until = System.currentTimeMillis() + 1_800_000L
                    prefs(app).edit().putLong("until", until).apply()
                    Toast.makeText(app, "30 menit tanpa iklan aktif", Toast.LENGTH_SHORT).show()
                }
                if (!activity.isFinishing && !activity.isDestroyed) proceed()
            }
        }
        UnityAds.show(activity, id, UnityAdsShowOptions(), object : IUnityAdsShowListener {
            override fun onUnityAdsShowStart(placementId: String) = Unit
            override fun onUnityAdsShowClick(placementId: String) = Unit
            override fun onUnityAdsShowComplete(placementId: String, state: UnityAds.UnityAdsShowCompletionState) =
                finish(state == UnityAds.UnityAdsShowCompletionState.COMPLETED)
            override fun onUnityAdsShowFailure(placementId: String, error: UnityAds.UnityAdsShowError, message: String) =
                finish(false)
        })
    }
}

@Composable
internal fun ReaderBanner() {
    val context = LocalContext.current
    val until = ReaderAds.until
    LaunchedEffect(until) {
        delay((until - System.currentTimeMillis()).coerceAtLeast(0L))
        ReaderAds.start(context)
    }
    if (!ReaderAds.initialized || until > System.currentTimeMillis()) return
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AndroidView(
            modifier = Modifier.size(320.dp, 50.dp),
            factory = { ctx -> BannerView(ctx, BuildConfig.READER_BANNER, UnityBannerSize(320, 50)).apply { load() } },
            onReset = null,
            onRelease = { it.destroy() },
            update = {},
        )
    }
}
