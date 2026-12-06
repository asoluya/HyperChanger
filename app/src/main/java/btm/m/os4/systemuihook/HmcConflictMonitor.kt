// SPDX-License-Identifier: AGPL-3.0-or-later
package btm.m.os4.systemuihook

import android.app.BroadcastOptions
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import org.json.JSONObject

/** Runs outside the media gates so detection also works when every local feature is off. */
object HmcConflictMonitor {
    internal const val STATUS_ACTION = "btm.m.os4.systemuihook.MUSIC_OWNERSHIP"
    private const val POLL_INTERVAL_FAST_MS = 2500L
    private const val POLL_INTERVAL_LONG_MS = 30_000L
    private const val STABLE_POLLS_BEFORE_BACKOFF = 4
    @Volatile internal var policy = MusicLockscreenPolicy()
        private set
    private var context: Context? = null
    private var systemUi = false
    private var installed = false
    private var querying = false
    @Volatile private var localFeaturesActive = false
    @Volatile private var stablePolls = 0
    private val handler = Handler(Looper.getMainLooper())
    private var changed: (() -> Unit)? = null
    private val poll = object : Runnable {
        override fun run() {
            context?.let(::query)
            handler.postDelayed(this, nextPollDelay())
        }
    }

    /**
     * The ordered-broadcast poll stays fast while the ownership state is
     * unconfirmed, while any conflict is present, or while a local music
     * feature needs low-latency yield decisions. Once the state is checked,
     * conflict-free and no local feature is active, back off so the host
     * processes stop waking every few seconds. The poll itself is never
     * removed: conflict detection depends on it.
     */
    private fun nextPollDelay(): Long {
        val conflict = policy.coverConflict || policy.lyricsConflict || policy.capsuleConflict
        if (conflict || !policy.checked || localFeaturesActive) {
            stablePolls = 0
            return POLL_INTERVAL_FAST_MS
        }
        stablePolls += 1
        return if (stablePolls >= STABLE_POLLS_BEFORE_BACKOFF) POLL_INTERVAL_LONG_MS else POLL_INTERVAL_FAST_MS
    }

    /**
     * Called by the runtime bridge whenever the local music-cover features
     * turn on or off. Becoming active re-checks ownership on the fast
     * cadence again, starting immediately.
     */
    fun setLocalFeaturesActive(active: Boolean) {
        val wasActive = localFeaturesActive
        localFeaturesActive = active
        if (active && !wasActive) {
            stablePolls = 0
            if (context != null) {
                handler.removeCallbacks(poll)
                handler.postDelayed(poll, POLL_INTERVAL_FAST_MS)
            }
        }
    }

    internal fun startNow(app: Context, onChanged: () -> Unit) {
        if (installed) return
        installed = true
        systemUi = app.packageName == "com.android.systemui"
        changed = onChanged
        start(app)
    }

    @Synchronized private fun start(app: Context) {
        if (context != null) return
        context = app.applicationContext
        if (systemUi) {
            app.registerReceiver(object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    val uid = sentFromUid
                    val appUid = runCatching { c.packageManager.getPackageUid(BuildConfig.APPLICATION_ID, 0) }.getOrDefault(-2)
                    val wallpaperUid = runCatching { c.packageManager.getPackageUid("com.miui.miwallpaper", 0) }.getOrDefault(-2)
                    if (uid != android.os.Process.myUid() && uid != appUid && uid != wallpaperUid) return
                    if (isOrderedBroadcast) setResultExtras(statusBundle())
                }
            }, IntentFilter(STATUS_ACTION), Context.RECEIVER_EXPORTED)
        }
        handler.post(poll)
    }

    private fun query(ctx: Context) {
        if (querying) return
        querying = true
        var done = false
        val timeout = Runnable {
            if (!done) {
                done = true
                querying = false
            }
        }
        handler.postDelayed(timeout, 1800L)
        val intent = Intent(if (systemUi) "com.os4.musiccover.PROBE" else STATUS_ACTION)
            .setPackage("com.android.systemui").addFlags(Intent.FLAG_RECEIVER_FOREGROUND)
            .putExtra("op", "query")
        try {
            ctx.sendOrderedBroadcast(intent, null, identityOptions(), object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    if (done) return
                    done = true
                    querying = false
                    handler.removeCallbacks(timeout)
                    val b = getResultExtras(false)
                    if (systemUi) {
                        if (b?.getBoolean("alive") == true) {
                            val mini = runCatching { JSONObject(b.getString("minicfg", "{}")) }.getOrNull()
                            publish(MusicLockscreenPolicy(true,
                                b.getBoolean("coverfeature") || b.getBoolean("cover"),
                                b.getBoolean("lyrics", false), mini?.optBoolean("enabled", false) == true))
                        } else if (!policy.checked) {
                            publish(MusicLockscreenPolicy(checked = true))
                        }
                    } else if (b?.getBoolean("checked") == true) {
                        publish(MusicLockscreenPolicy(true, b.getBoolean("coverConflict"),
                            b.getBoolean("lyricsConflict"), b.getBoolean("capsuleConflict")))
                    }
                    // A missing reply never clears an already verified conflict.
                }
            }, handler, 0, null, null)
        } catch (error: Exception) {
            handler.removeCallbacks(timeout)
            querying = false
            ModuleLog.w("MusicConflict", "Ownership query failed", error)
        }
    }

    private fun publish(next: MusicLockscreenPolicy) {
        if (next == policy) return
        HyperMusicCoverRuntimeBridge.beforePolicyChange(policy, next)
        policy = next
        changed?.invoke()
    }

    internal fun statusBundle() = Bundle().apply {
        val p = policy
        putBoolean("checked", p.checked)
        putBoolean("coverConflict", p.coverConflict)
        putBoolean("lyricsConflict", p.lyricsConflict)
        putBoolean("capsuleConflict", p.capsuleConflict)
    }

    internal fun identityOptions(): Bundle = BroadcastOptions.makeBasic().apply {
        setShareIdentityEnabled(true)
    }.toBundle()
}
