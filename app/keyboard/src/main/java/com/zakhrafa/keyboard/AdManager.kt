package com.zakhrafa.keyboard

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdView
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardedAd
import com.google.android.gms.ads.rewarded.RewardedAdLoadCallback
import com.google.android.gms.ads.rewarded.RewardItem
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform

object AdManager {

    private const val BANNER_UNIT_ID = "ca-app-pub-5275292033164657/7539871794"
    private const val INTERSTITIAL_UNIT_ID = "ca-app-pub-5275292033164657/8389919038"
    private const val REWARDED_UNIT_ID = "ca-app-pub-5275292033164657/7364491834"

    private const val INTERSTITIAL_CAP_MS = 5L * 60 * 1000

    private var interstitial: InterstitialAd? = null
    private var rewardedAd: RewardedAd? = null
    private var rewardedLoading = false
    private var rewardedReloadScheduled = false
    private var lastInterstitialShowTime = 0L
    private val mainHandler = Handler(Looper.getMainLooper())
    private var playServicesAvailable = true
    private val rewardedAvailabilityCallbacks = mutableListOf<(Boolean) -> Unit>()

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences("ad_state", Context.MODE_PRIVATE)

    // ─── Consent (Google UMP) ───────────────────────────────────
    // AdMob requires a certified CMP for EEA/UK/CH users. No ad is requested
    // and MobileAds is not started until UMP says canRequestAds().

    private var adsStarted = false
    private var consentGathering = false

    private fun consentInfo(context: Context): ConsentInformation =
        UserMessagingPlatform.getConsentInformation(context.applicationContext)

    /** True once a previous session (or this one) obtained a usable consent state. */
    fun canRequestAds(context: Context): Boolean =
        runCatching { consentInfo(context).canRequestAds() }.getOrDefault(false)

    /**
     * Refreshes consent status and, when required, shows the consent form.
     * Must be called from an Activity (the form needs a window). [onReady]
     * runs on the main thread once ads may be requested; it is not called
     * when the user is in a region that needs consent and none is usable.
     */
    fun gatherConsent(activity: Activity, onReady: () -> Unit) {
        if (consentGathering) return
        consentGathering = true
        val info = consentInfo(activity)
        var readyFired = false
        val startIfAllowed = {
            if (!readyFired && info.canRequestAds()) {
                initialize(activity)
                if (adsStarted) {
                    readyFired = true
                    onReady()
                }
            }
        }
        val finish = {
            consentGathering = false
            startIfAllowed()
        }
        try {
            info.requestConsentInfoUpdate(
                activity,
                ConsentRequestParameters.Builder().build(),
                {
                    if (activity.isFinishing || activity.isDestroyed) {
                        finish()
                    } else {
                        UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { finish() }
                    }
                },
                { finish() } // update failed (e.g. offline): fall back to the last known state
            )
        } catch (_: Exception) {
            finish()
        }
        // Consent from an earlier session lets ads start in parallel with the refresh.
        startIfAllowed()
    }

    fun isPrivacyOptionsRequired(context: Context): Boolean = runCatching {
        consentInfo(context).privacyOptionsRequirementStatus ==
            ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
    }.getOrDefault(false)

    fun showPrivacyOptions(activity: Activity, onDone: () -> Unit = {}) {
        runCatching {
            UserMessagingPlatform.showPrivacyOptionsForm(activity) { onDone() }
        }.onFailure { onDone() }
    }

    private fun canLoad(): Boolean = playServicesAvailable && adsStarted

    fun initialize(context: Context) {
        if (adsStarted) return
        try {
            val appContext = context.applicationContext
            if (!canRequestAds(appContext)) return
            val availability = GoogleApiAvailability.getInstance()
            val resultCode = availability.isGooglePlayServicesAvailable(appContext)
            playServicesAvailable = resultCode == com.google.android.gms.common.ConnectionResult.SUCCESS
            if (playServicesAvailable) {
                MobileAds.initialize(appContext) {}
                adsStarted = true
            }
        } catch (_: Exception) {
            playServicesAvailable = false
        }
    }

    // ─── Premium Styles ─────────────────────────────────────────

    fun isPremiumStyleUnlocked(context: Context, styleName: String): Boolean {
        return prefs(context).getBoolean("premium_$styleName", false)
    }

    fun unlockPremiumStyle(context: Context, styleName: String) {
        prefs(context).edit().putBoolean("premium_$styleName", true).apply()
    }

    // ─── Rewarded Themes ────────────────────────────────────────

    fun isPremiumThemeUnlocked(context: Context, themeName: String): Boolean {
        return prefs(context).getBoolean("theme_$themeName", false)
    }

    fun unlockPremiumTheme(context: Context, themeName: String) {
        prefs(context).edit().putBoolean("theme_$themeName", true).apply()
    }

    // ─── Banner ─────────────────────────────────────────────────

    fun loadBanner(adView: AdView) {
        if (!canLoad()) return
        try {
            adView.loadAd(AdRequest.Builder().build())
        } catch (_: Exception) {}
    }

    // ─── Interstitial ───────────────────────────────────────────

    fun loadInterstitial(context: Context) {
        if (!canLoad()) return
        val appContext = context.applicationContext
        try {
            InterstitialAd.load(appContext, INTERSTITIAL_UNIT_ID, AdRequest.Builder().build(),
                object : InterstitialAdLoadCallback() {
                    override fun onAdLoaded(ad: InterstitialAd) {
                        interstitial = ad
                        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                            override fun onAdDismissedFullScreenContent() {
                                interstitial = null
                                loadInterstitial(appContext)
                            }
                        }
                    }
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        interstitial = null
                        mainHandler.postDelayed({ loadInterstitial(appContext) }, 30_000)
                    }
                })
        } catch (_: Exception) {
            mainHandler.postDelayed({ loadInterstitial(appContext) }, 30_000)
        }
    }

    fun showInterstitialIfReady(activity: Activity): Boolean {
        try {
            if (activity.isFinishing || activity.isDestroyed) return false
            val now = System.currentTimeMillis()
            if (now - lastInterstitialShowTime < INTERSTITIAL_CAP_MS) return false
            val ad = interstitial ?: return false
            lastInterstitialShowTime = now
            ad.show(activity)
            return true
        } catch (_: Exception) {
            interstitial = null
            return false
        }
    }

    // ─── Rewarded ───────────────────────────────────────────────

    /** Starts a background preload; callers that need an answer should use [requestRewarded]. */
    fun loadRewarded(context: Context) {
        loadRewardedInternal(context)
    }

    /**
     * Reports whether a rewarded ad can be shown now. The returned callback cancels
     * delivery, so an Activity that is closing never receives a stale result.
     */
    fun requestRewarded(context: Context, onAvailability: (Boolean) -> Unit): () -> Unit {
        var active = true
        val guardedCallback: (Boolean) -> Unit = { available ->
            if (active) onAvailability(available)
        }
        if (rewardedAd != null) {
            mainHandler.post { guardedCallback(true) }
        } else if (!canLoad()) {
            mainHandler.post { guardedCallback(false) }
        } else {
            rewardedAvailabilityCallbacks += guardedCallback
            loadRewardedInternal(context)
        }
        return {
            active = false
            rewardedAvailabilityCallbacks.remove(guardedCallback)
        }
    }

    private fun loadRewardedInternal(context: Context) {
        if (!canLoad() || rewardedAd != null || rewardedLoading) return
        rewardedLoading = true
        val appContext = context.applicationContext
        try {
            RewardedAd.load(appContext, REWARDED_UNIT_ID, AdRequest.Builder().build(),
                object : RewardedAdLoadCallback() {
                    override fun onAdLoaded(ad: RewardedAd) {
                        rewardedLoading = false
                        rewardedAd = ad
                        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                            override fun onAdDismissedFullScreenContent() {
                                rewardedAd = null
                                loadRewardedInternal(appContext)
                            }

                            override fun onAdFailedToShowFullScreenContent(error: com.google.android.gms.ads.AdError) {
                                rewardedAd = null
                                loadRewardedInternal(appContext)
                            }
                        }
                        notifyRewardedAvailability(true)
                    }
                    override fun onAdFailedToLoad(error: LoadAdError) {
                        rewardedLoading = false
                        rewardedAd = null
                        notifyRewardedAvailability(false)
                        scheduleRewardedReload(appContext)
                    }
                })
        } catch (_: Exception) {
            rewardedLoading = false
            rewardedAd = null
            notifyRewardedAvailability(false)
            scheduleRewardedReload(appContext)
        }
    }

    private fun notifyRewardedAvailability(available: Boolean) {
        val callbacks = rewardedAvailabilityCallbacks.toList()
        rewardedAvailabilityCallbacks.clear()
        callbacks.forEach { callback -> mainHandler.post { callback(available) } }
    }

    private fun scheduleRewardedReload(context: Context) {
        if (!canLoad() || rewardedReloadScheduled) return
        rewardedReloadScheduled = true
        mainHandler.postDelayed({
            rewardedReloadScheduled = false
            loadRewardedInternal(context)
        }, 10_000)
    }

    /**
     * Shows a rewarded ad. [onReward] fires the instant the user earns the reward,
     * which is when we persist the unlock — it must never wait for the dismiss
     * callback, which can lag behind the reward (or be skipped on early close).
     * [onDismissed] fires after the ad leaves the screen so callers can refresh UI
     * without ever finishing an Activity mid-ad. [onFailedToShow] fires when the ad
     * itself could not render, so the caller can offer a truthful retry instead of
     * blaming an early close the user never made.
     */
    fun showRewarded(
        activity: Activity,
        onReward: () -> Unit,
        onDismissed: () -> Unit = {},
        onFailedToShow: (() -> Unit)? = null
    ): Boolean {
        try {
            if (activity.isFinishing || activity.isDestroyed) return false
            val ad = rewardedAd ?: return false
            rewardedAd = null
            // Callbacks must be attached BEFORE show(): a fast dismissal can land
            // before a post-show assignment and swallow the dismiss/fail signals,
            // leaving the unlock screen stuck with no retry.
            ad.fullScreenContentCallback = object : FullScreenContentCallback() {
                override fun onAdDismissedFullScreenContent() {
                    ad.fullScreenContentCallback = null
                    rewardedAd = null
                    loadRewardedInternal(activity.applicationContext)
                    mainHandler.post { runCatching { onDismissed() } }
                }

                override fun onAdFailedToShowFullScreenContent(error: com.google.android.gms.ads.AdError) {
                    ad.fullScreenContentCallback = null
                    rewardedAd = null
                    loadRewardedInternal(activity.applicationContext)
                    mainHandler.post { runCatching { onFailedToShow?.invoke() ?: onDismissed() } }
                }
            }
            ad.show(activity, object : com.google.android.gms.ads.OnUserEarnedRewardListener {
                override fun onUserEarnedReward(rewardItem: RewardItem) {
                    // Persist immediately so the reward survives even if the user
                    // closes the ad the moment it is dismissed.
                    mainHandler.post { runCatching { onReward() } }
                }
            })
            return true
        } catch (_: Exception) {
            rewardedAd = null
            loadRewarded(activity.applicationContext)
            return false
        }
    }

    fun hasRewardedReady(): Boolean = rewardedAd != null
}
