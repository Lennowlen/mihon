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
import androidx.lifecycle.repeatOnLifecycle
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
    private val loaded = mutableMapOf<String, String>()
    private val loading = mutableSetOf<String>()
    val status = androidx.compose.runtime.mutableStateMapOf<String, String>()
    private val gates = mutableMapOf<String, AdBackoff>()
    fun gate(id: String) = gates.getOrPut(id) { AdBackoff() }
    fun report(id: String, result: String) {
        status[id] = result
        android.util.Log.i("ReaderAds", "$id: $result")
    }
    fun failure(id: String, reason: String) {
        val seconds = gate(id).failed(SystemClock.elapsedRealtime()) / 1000
        report(id, "$reason · jeda ${seconds}s")
    }
    private var starting = false
    private var showing = false
    private var lastBreak: Long? = null
    private var lastOffer: Long? = null
    private var prompt = java.lang.ref.WeakReference<android.app.AlertDialog>(null)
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
        if (gate("SDK").remaining(SystemClock.elapsedRealtime()) > 0) return
        starting = true
        report("SDK", "Inisialisasi")
        UnityAds.initialize(
            context.applicationContext,
            BuildConfig.READER_GAME,
            !BuildConfig.READER_LIVE || BuildConfig.BUILD_TYPE != "release" || BuildConfig.DEBUG,
            object : IUnityAdsInitializationListener {
                override fun onInitializationComplete() {
                    main.post {
                        gate("SDK").reset()
                        report("SDK", "Siap · ${UnityAds.version}")
                        initialized = true
                        starting = false
                        load(BuildConfig.READER_REWARD)
                        load(BuildConfig.READER_INTERSTITIAL)
                    }
                }
                override fun onInitializationFailed(error: UnityAds.UnityAdsInitializationError?, message: String?) {
                    main.post { starting = false; failure("SDK", error.toString()) }
                }
            },
        )
    }

    private fun load(id: String) {
        if (id in loaded || gate(id).remaining(SystemClock.elapsedRealtime()) > 0 || !loading.add(id)) return
        report(id, "Memuat")
        val instance = java.util.UUID.randomUUID().toString()
        val options = com.unity3d.ads.UnityAdsLoadOptions().apply { setObjectId(instance) }
        UnityAds.load(id, options, object : IUnityAdsLoadListener {
            override fun onUnityAdsAdLoaded(placementId: String) {
                main.post { loading.remove(id); loaded[id] = instance; gate(id).reset(); report(id, "Siap") }
            }
            override fun onUnityAdsFailedToLoad(placementId: String, error: UnityAds.UnityAdsLoadError, message: String) {
                val reason = when {
                    message.contains("Object ID cannot be null", true) -> "Object ID kosong"
                    message.contains("Object ID already used", true) -> "Object ID duplikat"
                    message.contains("Placement ID cannot be null", true) -> "Placement ID kosong"
                    else -> error.toString()
                }
                main.post { loading.remove(id); failure(id, reason) }
            }
        })
    }

    fun stripOffer(activity: Activity, stillEligible: () -> Boolean) {
        if (!stillEligible() || showing || prompt.get()?.isShowing == true) return
        start(activity)
        val now = System.currentTimeMillis()
        val reward = BuildConfig.READER_REWARD
        if (reward !in loaded || !ChapterBreak.offerAllowed(now, lastOffer, until)) return
        lastOffer = now
        val button = android.widget.Button(activity).apply {
            text = "Tonton video · 1 menit bebas iklan"
            isAllCaps = false
        }
        val popup = android.widget.PopupWindow(button, -2, -2, false)
        button.setOnClickListener {
            popup.dismiss()
            if (stillEligible() && !showing && until <= System.currentTimeMillis()) {
                show(activity, reward) {}
            }
        }
        popup.showAtLocation(activity.window.decorView, android.view.Gravity.BOTTOM or android.view.Gravity.CENTER_HORIZONTAL, 0,
            (activity.resources.displayMetrics.density * 76).toInt())
        main.postDelayed({ if (popup.isShowing) popup.dismiss() }, 4_000L)
    }

    fun next(activity: Activity, proceed: () -> Unit) {
        start(activity)
        if (showing || prompt.get()?.isShowing == true || activity.isFinishing || activity.isDestroyed) return
        val storage = prefs(activity)
        val wallNow = System.currentTimeMillis()
        val blockedUntil = maxOf(until, storage.getLong("nextBreak", 0L).coerceAtMost(wallNow + ChapterBreak.INTERVAL_MS))
        val reward = BuildConfig.READER_REWARD
        val regular = BuildConfig.READER_INTERSTITIAL
        val normal = ChapterBreak.eligible(wallNow, lastBreak, blockedUntil, regular in loaded)
        if (!ChapterBreak.offerAllowed(wallNow, lastOffer, until) || (!normal && reward !in loaded)) {
            proceed()
            return
        }
        lastOffer = wallNow
        if (reward !in loaded) {
            show(activity, regular, proceed)
            return
        }
        val dialog = android.app.AlertDialog.Builder(activity)
            .setTitle("Buka bab ini?")
            .setMessage("Tonton video sampai selesai untuk 1 menit tanpa iklan. Tidak perlu mengeklik iklan.")
            .setPositiveButton("Tonton video") { _, _ -> show(activity, reward, proceed) }
            .setNegativeButton(if (normal) "Lanjut dengan iklan biasa" else "Lanjut") { _, _ ->
                if (normal) show(activity, regular, proceed) else proceed()
            }
            .setNeutralButton("Batal", null)
            .show()
        prompt = java.lang.ref.WeakReference(dialog)
    }

    private fun show(activity: Activity, id: String, proceed: () -> Unit) {
        if (activity.isFinishing || activity.isDestroyed || showing) return
        val instance = loaded.remove(id) ?: return proceed()
        showing = true
        var done = false
        val app = activity.applicationContext
        fun finish(completed: Boolean) {
            main.post {
                if (done) return@post
                done = true
                showing = false
                report(id, if (completed) "Selesai" else "Dilewati atau gagal")
                val finished = System.currentTimeMillis()
                lastBreak = finished
                lastOffer = finished
                prefs(app).edit().putLong("nextBreak", finished + ChapterBreak.INTERVAL_MS).apply()
                if (completed && id == BuildConfig.READER_REWARD) {
                    until = finished + ChapterBreak.REWARD_MS
                    prefs(app).edit().putLong("until", until).apply()
                    Toast.makeText(app, "1 menit tanpa iklan aktif", Toast.LENGTH_SHORT).show()
                }
                if (!activity.isFinishing && !activity.isDestroyed) proceed()
            }
        }
        val options = UnityAdsShowOptions().apply { setObjectId(instance) }
        UnityAds.show(activity, id, options, object : IUnityAdsShowListener {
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
internal fun ReaderBanner(visible: Boolean) {
    val context = LocalContext.current
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    val until = ReaderAds.until
    val id = BuildConfig.READER_BANNER
    LaunchedEffect(owner, until) {
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            delay((until - System.currentTimeMillis()).coerceAtLeast(0L))
            ReaderAds.start(context)
        }
    }
    if (!ReaderAds.initialized || until > System.currentTimeMillis() || !visible) return
    val activity = androidx.activity.compose.LocalActivity.current ?: return
    val banner = androidx.compose.runtime.remember(activity) { BannerView(activity, id, UnityBannerSize(320, 50)) }
    var state by androidx.compose.runtime.remember(banner) { mutableStateOf("idle") }
    androidx.compose.runtime.DisposableEffect(banner) {
        var alive = true
        banner.listener = object : BannerView.Listener() {
            override fun onBannerLoaded(view: BannerView?) {
                banner.post {
                    if (alive) {
                        ReaderAds.gate(id).reset()
                        ReaderAds.report(id, "Siap")
                        state = "loaded"
                    }
                }
            }
            override fun onBannerFailedToLoad(view: BannerView?, info: com.unity3d.services.banners.BannerErrorInfo?) {
                banner.post {
                    if (alive) {
                        ReaderAds.failure(id, info?.errorCode?.toString() ?: "Gagal")
                        state = "failed"
                    }
                }
            }
        }
        onDispose {
            alive = false
            if (state == "loading") ReaderAds.failure(id, "Dibatalkan")
            if (state == "loaded") ReaderAds.report(id, "Tidak tampil")
            banner.destroy()
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        AndroidView(modifier = Modifier.size(320.dp, 50.dp), factory = { banner }, update = {})
    }
    LaunchedEffect(banner, owner, state) {
        if (state != "idle" && state != "failed") return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.RESUMED) {
            delay(ReaderAds.gate(id).remaining(SystemClock.elapsedRealtime()))
            if (banner.isAttachedToWindow && banner.isShown && ReaderAds.until <= System.currentTimeMillis()) {
                state = "loading"
                ReaderAds.report(id, "Memuat")
                banner.load()
            }
        }
    }
}

@Composable
internal fun ReaderDiagnostics() {
    var expanded by androidx.compose.runtime.remember { mutableStateOf(false) }
    val mode = if (BuildConfig.READER_LIVE && BuildConfig.BUILD_TYPE == "release" && !BuildConfig.DEBUG) "Produksi" else "Uji"
    androidx.compose.material3.TextButton(onClick = { expanded = !expanded }) {
        androidx.compose.material3.Text("Diagnostik iklan · $mode")
    }
    if (expanded) {
        val ids = listOf("SDK", BuildConfig.READER_BANNER, BuildConfig.READER_INTERSTITIAL, BuildConfig.READER_REWARD)
        androidx.compose.material3.Text(ids.joinToString("\n") { "$it: ${ReaderAds.status[it] ?: "Menunggu"}" })
    }
}
