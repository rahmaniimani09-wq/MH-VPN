package com.mhvpn.app

import android.content.Context

/**
 * مسدودسازی تبلیغات در سطح شبکه.
 *
 * فهرست دامنه‌ها داخل کانفیگ هسته (sing-box یا Xray) به outbound مسدودکننده وصل می‌شود،
 * پس درخواست تبلیغاتی پیش از رسیدن به مقصد دور ریخته می‌شود.
 */
object AdBlock {

    private const val PREFS = "mh_vpn_adblock"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    /** دامنه‌های پرتکرار تبلیغاتی و ردیاب که در بیشتر شبکه‌های تبلیغاتی دیده می‌شوند. */
    private val BASE_DOMAINS: List<String> = listOf(
        "doubleclick.net",
        "googleadservices.com",
        "googlesyndication.com",
        "google-analytics.com",
        "adservice.google.com",
        "pagead2.googlesyndication.com",
        "adsterra.com",
        "adnxs.com",
        "adsrvr.org",
        "adcolony.com",
        "adform.net",
        "adfox.ru",
        "adroll.com",
        "adsafeprotected.com",
        "adscale.de",
        "adsrvr.com",
        "adtech.de",
        "advertising.com",
        "adzerk.net",
        "amazon-adsystem.com",
        "applovin.com",
        "appsflyer.com",
        "branch.io",
        "criteo.com",
        "criteo.net",
        "chartboost.com",
        "connect.facebook.net",
        "imasdk.googleapis.com",
        "inmobi.com",
        "ironsrc.com",
        "kochava.com",
        "leadboltads.net",
        "marketo.net",
        "media.net",
        "mixpanel.com",
        "moatads.com",
        "mopub.com",
        "onesignal.com",
        "openx.net",
        "outbrain.com",
        "pubmatic.com",
        "quantserve.com",
        "rubiconproject.com",
        "scorecardresearch.com",
        "segment.io",
        "smaato.net",
        "smartadserver.com",
        "startappservice.com",
        "supersonicads.com",
        "taboola.com",
        "tapjoy.com",
        "teads.tv",
        "tradedoubler.com",
        "triplelift.com",
        "tune.com",
        "unityads.unity3d.com",
        "vungle.com",
        "zedo.com",
        "zergnet.com",
        "adcolony.net",
        "adap.tv",
        "admob.com",
        "adnium.com",
        "adpushup.com",
        "adskeeper.com",
        "adsymptotic.com",
        "advertserve.com",
        "affiliates.de",
        "bat.bing.com",
        "bidswitch.net",
        "bluekai.com",
        "casalemedia.com",
        "clickagy.com",
        "contextweb.com",
        "conversantmedia.com",
        "crashlytics.com",
        "demdex.net",
        "everesttech.net",
        "exoclick.com",
        "gumgum.com",
        "heapanalytics.com",
        "hotjar.com",
        "indexww.com",
        "inspectlet.com",
        "krxd.net",
        "lijit.com",
        "loopme.me",
        "mgid.com",
        "mookie1.com",
        "newrelic.com",
        "nr-data.net",
        "nrich.ai",
        "omtrdc.net",
        "pinterest-ads.com",
        "popads.net",
        "propellerads.com",
        "rlcdn.com",
        "serving-sys.com",
        "sharethrough.com",
        "sitescout.com",
        "spotxchange.com",
        "tapad.com",
        "tremorhub.com",
        "vidible.tv",
        "yieldmo.com",
        "zemanta.com"
    )

    /** شبکه‌های شناخته‌شدهٔ تبلیغات ویدئویی؛ دامنه‌های میزبان خودِ ویدئو عمداً در فهرست نیستند. */
    private val VIDEO_AD_DOMAINS = listOf(
        "freewheel.tv",
        "fwmrm.net",
        "spotx.tv",
        "springserve.com",
        "innovid.com",
        "aniview.com",
        "smartclip.net",
        "vidoomy.com",
        "lkqd.net",
        "lkqd.com",
        "yume.com",
        "admanmedia.com",
        "adview.com",
        "videoadex.com",
        "video.unrulymedia.com"
    )

    /** دامنه‌های تلگرام از قواعد مسدودسازی مستثنا هستند. */
    val TELEGRAM_EXCLUDED_DOMAINS: List<String> = listOf(
        "t.me",
        "telegram.org",
        "telegram.me",
        "telegram.dog",
        "telegram.space",
        "telegram-cdn.org",
        "telesco.pe",
        "telegra.ph",
        "graph.org"
    )

    val BLOCKED_DOMAINS: List<String> = (BASE_DOMAINS + VIDEO_AD_DOMAINS)
        .filterNot { candidate ->
            TELEGRAM_EXCLUDED_DOMAINS.any { excluded ->
                candidate == excluded || candidate.endsWith(".$excluded")
            }
        }
        .distinct()

    /** Alias retained for callers from older versions. */
    val DOMAINS: List<String> get() = BLOCKED_DOMAINS
}
