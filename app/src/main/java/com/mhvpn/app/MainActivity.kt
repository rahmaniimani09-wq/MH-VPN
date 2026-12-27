package com.mhvpn.app

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DatePickerDialog
import android.app.Dialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.text.SpannableString
import android.text.Spanned
import android.text.method.LinkMovementMethod
import android.text.style.URLSpan
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.WeekFields
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_VERSION = "2.1.7"
        private const val TELEGRAM_URL = "https://t.me/mhvpn_official"
        private const val GITHUB_LATEST_API = "https://api.github.com/repos/rahmaniimani09-wq/MH-VPN/releases/latest"
        private const val GITHUB_RELEASES_URL = "https://github.com/rahmaniimani09-wq/MH-VPN/releases"
        /** فاصلهٔ تازه‌سازی خودکار فهرست سرورها هنگام باز شدن برنامه. */
        private const val AUTO_REFRESH_INTERVAL_MS = 2 * 60 * 60 * 1000L
        private const val ANNOUNCEMENT_CHANNEL_ID = "mh_vpn_announcements"
        private const val ANNOUNCEMENT_PREFERENCES = "mh_vpn_announcements"
        private const val KEY_ANNOUNCEMENT_NOTIFICATIONS_ENABLED = "notifications_enabled_v1"
        private const val KEY_ANNOUNCEMENT_FEED_FILTER = "feed_filter_v1"
        private const val KEY_ANNOUNCEMENT_FEED_SORT = "feed_sort_v1"
        private const val KEY_ANNOUNCEMENT_READER_TEXT_SIZE = "reader_text_size_sp_v1"
        private const val INSIGHTS_PREFERENCES = "mh_vpn_insights"
        private const val KEY_INSIGHTS_PERIOD = "selected_period_v1"
        private const val KEY_INSIGHTS_CUSTOM_START = "custom_start_v1"
        private const val KEY_INSIGHTS_CUSTOM_END = "custom_end_v1"
        private const val KEY_INSIGHTS_DAILY_GOAL_MILLIS = "daily_goal_millis_v1"
        private const val READER_TEXT_SIZE_MIN_SP = 12f
        private const val READER_TEXT_SIZE_MAX_SP = 24f
        private const val READER_TEXT_SIZE_DEFAULT_SP = 16f
        private const val READER_TEXT_SIZE_STEP_SP = 2f
        private const val REGION_FAVORITES_PREFERENCES = "mh_vpn_region_favorites"
        private const val KEY_FAVORITE_REGION_CODES = "favorite_region_codes_v1"
        private const val ANNOUNCEMENT_NOTIFICATION_ID = 1
        private const val EXTRA_ANNOUNCEMENT_ID = "announcement_id"
        private const val EXTRA_ANNOUNCEMENT_TITLE = "announcement_title"
        private const val EXTRA_ANNOUNCEMENT_BODY = "announcement_body"
        private const val EXTRA_ANNOUNCEMENT_PUBLISHED_AT = "announcement_published_at"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newCachedThreadPool()

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var splashOverlay: LinearLayout
    private lateinit var splashStatusText: TextView
    private lateinit var splashProgress: ProgressBar
    private var yaldaParticleView: YaldaPomegranateView? = null
    private var yaldaThemeAtBuild = false
    private var activityResumed = false
    private val yaldaBoundaryRunnable = Runnable {
        if (!activityResumed || isFinishing || isDestroyed) return@Runnable
        if (YaldaSeasonalTheme.isActive() != yaldaThemeAtBuild) {
            recreate()
        } else {
            scheduleYaldaBoundaryCheck()
        }
    }

    private lateinit var tvEngineValue: TextView
    private lateinit var tvServerValue: TextView
    private lateinit var tvStatusMain: TextView
    private lateinit var tvDownSpeed: TextView
    private lateinit var tvUpSpeed: TextView
    private lateinit var tvPingValue: TextView
    private lateinit var tvTimerValue: TextView
    private lateinit var tvLogBox: TextView
    private lateinit var logScrollView: ScrollView
    private lateinit var tvLogToggle: TextView
    private lateinit var btnConnectOuter: FrameLayout
    private lateinit var pulseRingView: View
    private lateinit var flagView: FlagLionSunView
    private lateinit var btnSwitchServer: TextView
    private lateinit var speedChartView: SpeedChartView
    private lateinit var announcementsBadge: TextView
    private var announcements: List<AnnouncementsClient.Announcement> = emptyList()
    private var announcementsStale = false
    private var pendingAnnouncementId: String? = null
    private var pendingAnnouncementSnapshot: AnnouncementsClient.Announcement? = null
    private var lastFeedbackState = MhVpnService.currentState

    private var logsExpanded = false
    private var pulseAnimator: AnimatorSet? = null
    private var tgPopupShownForSession: Long = 0L

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            sendServiceAction(MhVpnService.ACTION_CONNECT)
        } else {
            Toast.makeText(this, "اجازه ایجاد اتصال VPN داده نشد.", Toast.LENGTH_SHORT).show()
        }
    }

    private var pendingWireGuardImportMode = WireGuardProfile.MODE

    private val wireGuardImportLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        val targetMode = pendingWireGuardImportMode
        bgExecutor.execute {
            val imported = runCatching {
                val input = contentResolver.openInputStream(uri) ?: error("Missing profile")
                input.use { WireGuardProfile.importProfile(this, it, targetMode) }
            }.isSuccess
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                if (imported) {
                    NetworkSmartAnalyzer.setSavedEngineMode(this, targetMode)
                    refreshUiState()
                }
                Toast.makeText(this, if (imported) "پروفایل ذخیره شد؛ برای استفاده اتصال را دوباره برقرار کنید."
                    else "فایل خوانده نشد یا قالب آن پشتیبانی نمی‌شود.", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        clearLegacyPersonalData()
        createAnnouncementsNotificationChannel()
        captureAnnouncementIntent(intent)
        supportActionBar?.hide()
        yaldaThemeAtBuild = YaldaSeasonalTheme.isActive()
        val systemBarColor = if (yaldaThemeAtBuild) Color.parseColor("#260C17") else Color.parseColor("#0B0F1A")
        window.statusBarColor = systemBarColor
        window.navigationBarColor = systemBarColor

        requestNotificationPermissionIfNeeded()
        setContentView(buildRootLayout())

        MhVpnService.stateListener = { mainHandler.post { refreshUiState() } }
        MhVpnService.logListener = { mainHandler.post { refreshLogBox() } }

        refreshUiState()
        refreshLogBox()
        runSplashPreload()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        captureAnnouncementIntent(intent)
        if (pendingAnnouncementId != null && ::announcementsBadge.isInitialized) {
            refreshAnnouncements()
        }
    }

    private fun clearLegacyPersonalData() {
        val prefs = getSharedPreferences("mh_vpn_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("legacy_personal_data_removed_v1", false)) return
        getSharedPreferences("mh_vpn_personal_configs_v1", Context.MODE_PRIVATE).edit().clear().apply()
        getSharedPreferences("mh_vpn_subscription_v1", Context.MODE_PRIVATE).edit().clear().apply()
        prefs.edit().putBoolean("legacy_personal_data_removed_v1", true).apply()
    }

    override fun onResume() {
        super.onResume()
        activityResumed = true
        if (YaldaSeasonalTheme.isActive() != yaldaThemeAtBuild) {
            recreate()
            return
        }
        scheduleYaldaBoundaryCheck()
        refreshUiState()
        AnnouncementAlertManager.deliverPendingIfReady(this)
        refreshAnnouncements()
    }

    override fun onPause() {
        activityResumed = false
        mainHandler.removeCallbacks(yaldaBoundaryRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(yaldaBoundaryRunnable)
        yaldaParticleView?.visibility = View.GONE
        MhVpnService.stateListener = null
        MhVpnService.logListener = null
        stopPulseAnimation()
        super.onDestroy()
    }

    private fun scheduleYaldaBoundaryCheck() {
        mainHandler.removeCallbacks(yaldaBoundaryRunnable)
        val delay = YaldaSeasonalTheme.millisUntilNextBoundary() ?: return
        mainHandler.postDelayed(yaldaBoundaryRunnable, delay.coerceAtLeast(1L))
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
            }
        }
    }

    private fun createAnnouncementsNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ANNOUNCEMENT_CHANNEL_ID,
                "اعلان‌های MH VPN",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "اعلان‌های تازه منتشرشده در MH VPN"
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun areAnnouncementNotificationsEnabled(): Boolean =
        AnnouncementAlertManager.areNotificationsEnabled(this)

    private fun setAnnouncementNotificationsEnabled(enabled: Boolean) {
        AnnouncementAlertManager.setNotificationsEnabled(this, enabled)
    }

    private fun postAnnouncementNotifications(items: List<AnnouncementsClient.Announcement>) {
        AnnouncementAlertManager.postOrQueue(this, items)
    }

    private fun captureAnnouncementIntent(intent: Intent?) {
        val id = intent?.getStringExtra(EXTRA_ANNOUNCEMENT_ID)?.trim().orEmpty()
        if (id.isBlank()) return
        pendingAnnouncementId = id
        val title = intent.getStringExtra(EXTRA_ANNOUNCEMENT_TITLE).orEmpty()
        val body = intent.getStringExtra(EXTRA_ANNOUNCEMENT_BODY).orEmpty()
        val publishedAt = intent.getStringExtra(EXTRA_ANNOUNCEMENT_PUBLISHED_AT).orEmpty()
        pendingAnnouncementSnapshot = if (title.isNotBlank() && body.isNotBlank()) {
            AnnouncementsClient.Announcement(id, title, body, publishedAt)
        } else {
            null
        }
    }

    private fun openPendingAnnouncement(
        items: List<AnnouncementsClient.Announcement>?,
        isStale: Boolean
    ) {
        val id = pendingAnnouncementId ?: return
        val item = items?.firstOrNull { it.id == id }
            ?: pendingAnnouncementSnapshot?.takeIf { it.id == id }
            ?: return
        val isInFeed = items?.any { it.id == id } == true
        pendingAnnouncementId = null
        pendingAnnouncementSnapshot = null
        announcementsStale = if (isInFeed) isStale else true
        AnnouncementsClient.markRead(this, id, if (isInFeed) items.orEmpty() else listOf(item))
        updateAnnouncementsBadge()
        showAnnouncementDetail(item)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun roundedBg(
        fillColor: Int,
        radiusDp: Int = 18,
        strokeColor: Int? = null,
        strokeDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) setStroke(dp(strokeDp), strokeColor)
    }

    private fun buildRootLayout(): View {
        val rootFrame = FrameLayout(this).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        drawerLayout = DrawerLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        drawerLayout.addView(buildMainContent())
        drawerLayout.addView(buildNavigationDrawer())
        rootFrame.addView(drawerLayout)

        val pomegranateView = YaldaPomegranateView(this).apply {
            visibility = if (YaldaSeasonalTheme.isActive()) View.VISIBLE else View.GONE
        }
        yaldaParticleView = pomegranateView
        rootFrame.addView(
            pomegranateView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        splashOverlay = buildSplashOverlay()
        rootFrame.addView(splashOverlay)

        return rootFrame
    }

    private fun buildSplashOverlay(): LinearLayout {
        val yaldaTheme = YaldaSeasonalTheme.isActive()
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(32), dp(32), dp(32), dp(32))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (yaldaTheme) intArrayOf(
                    Color.parseColor("#10080D"), Color.parseColor("#2A0E1A"), Color.parseColor("#130A11")
                ) else intArrayOf(
                    Color.parseColor("#0B0F1A"), Color.parseColor("#171333"), Color.parseColor("#0B0F1A")
                )
            )
            isClickable = true
            isFocusable = true

            val logoBox = FrameLayout(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(116), dp(116)).apply { bottomMargin = dp(20) }
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (yaldaTheme) intArrayOf(Color.parseColor("#A52D4B"), Color.parseColor("#5B1833"))
                    else intArrayOf(Color.parseColor("#7C69EF"), Color.parseColor("#3B82F6"))
                ).apply { cornerRadius = dp(30).toFloat() }
                addView(TextView(this@MainActivity).apply {
                    text = "MH"
                    textSize = 40f
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                    gravity = Gravity.CENTER
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                })
            }
            addView(logoBox)

            addView(TextView(this@MainActivity).apply {
                text = "MH VPN"
                textSize = 26f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
            })

            addView(TextView(this@MainActivity).apply {
                text = "نسخه $APP_VERSION"
                textSize = 13f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(22))
            })

            addView(TextView(this@MainActivity).apply {
                text = "به یاد جاویدنام‌های ۱۸ و ۱۹ دی"
                textSize = 17.5f
                setTextColor(Color.parseColor("#FDE68A"))
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(14))
            })

            splashProgress = ProgressBar(this@MainActivity, null, android.R.attr.progressBarStyleHorizontal).apply {
                isIndeterminate = false
                max = 100
                progress = 15
                layoutParams = LinearLayout.LayoutParams(dp(240), dp(8)).apply { bottomMargin = dp(14) }
                progressDrawable?.setTint(if (yaldaTheme) Color.parseColor("#E9A868") else Color.parseColor("#8B5CF6"))
            }
            addView(splashProgress)

            splashStatusText = TextView(this@MainActivity).apply {
                text = "در حال بررسی اینترنت و سرورها..."
                textSize = 13f
                setTextColor(Color.parseColor("#CBD5E1"))
                gravity = Gravity.CENTER
            }
            addView(splashStatusText)
        }
    }

    private fun runSplashPreload() {
        val finished = AtomicBoolean(false)

        val progressAnim = ValueAnimator.ofInt(15, 92).apply {
            duration = 2200
            interpolator = DecelerateInterpolator()
            addUpdateListener { splashProgress.progress = it.animatedValue as Int }
            start()
        }

        val dismissSplash = {
            if (finished.compareAndSet(false, true)) {
                progressAnim.cancel()
                splashProgress.progress = 100
                splashStatusText.text = "آماده اتصال"
                splashOverlay.animate()
                    .alpha(0f)
                    .setDuration(300)
                    .withEndAction { splashOverlay.visibility = View.GONE }
                    .start()
            }
        }

        mainHandler.postDelayed({ dismissSplash() }, 2600)

        bgExecutor.execute {
            try {
                FreeOfficialCores.isAborted = false
                val stale = System.currentTimeMillis() - AutoConfigHarvester.lastHarvestAtMs > AUTO_REFRESH_INTERVAL_MS
                val refreshNow = AutoConfigHarvester.lastHarvestedList.isEmpty() ||
                    (NetworkSmartAnalyzer.isAutoRefreshEnabled(this@MainActivity) && stale)
                if (refreshNow) {
                    AutoConfigHarvester.harvestAndRankServers(
                        context = this@MainActivity,
                        preferredCountry = "ALL",
                        filterMode = currentEngineFilterMode(),
                        forceRefresh = true,
                        onProgress = { msg ->
                            mainHandler.post { splashStatusText.text = msg }
                        }
                    )
                }
            } catch (_: Throwable) { }
            mainHandler.postDelayed({ dismissSplash() }, 300)
        }
    }

    private fun currentEngineFilterMode(): String = when (NetworkSmartAnalyzer.getSavedEngineMode(this)) {
        1 -> "REALITY"
        2 -> "CDN_WS"
        4 -> "SINGBOX"
        else -> "ALL"
    }

    private fun buildMainContent(): View {
        val yaldaTheme = YaldaSeasonalTheme.isActive()
        val scroll = ScrollView(this).apply {
            layoutParams = DrawerLayout.LayoutParams(
                DrawerLayout.LayoutParams.MATCH_PARENT,
                DrawerLayout.LayoutParams.MATCH_PARENT
            )
            isFillViewport = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                if (yaldaTheme) intArrayOf(
                    Color.parseColor("#10080D"),
                    Color.parseColor("#26101B"),
                    Color.parseColor("#130A11")
                ) else intArrayOf(
                    Color.parseColor("#0B0F1A"),
                    Color.parseColor("#111827"),
                    Color.parseColor("#0F172A")
                )
            )
        }

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(22))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        val btnMenu = TextView(this).apply {
            text = "☰"
            textSize = 24f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(Color.parseColor("#1E293B"), 14, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            setOnClickListener { drawerLayout.openDrawer(GravityCompat.START) }
        }
        topBar.addView(btnMenu)

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "MH VPN"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })
        titleCol.addView(TextView(this).apply {
            text = "نسخه $APP_VERSION"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        })
        topBar.addView(titleCol)

        val btnCountriesTop = TextView(this).apply {
            text = "🌍"
            textSize = 20f
            gravity = Gravity.CENTER
            background = roundedBg(Color.parseColor("#1E293B"), 14, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            setOnClickListener { showCountryAndServerDialog() }
        }
        topBar.addView(btnCountriesTop)

        val announcementButton = TextView(this).apply {
            text = "🔔"
            textSize = 19f
            gravity = Gravity.CENTER
            contentDescription = "اعلان‌ها"
            background = roundedBg(Color.parseColor("#1E293B"), 14, Color.parseColor("#334155"))
            setOnClickListener { showAnnouncementsDialog() }
        }
        val announcementWrap = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginStart = dp(8) }
            addView(announcementButton, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            ))
        }
        announcementsBadge = TextView(this).apply {
            text = "0"
            textSize = 9.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            minWidth = dp(20)
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#EF4444"))
            }
        }
        announcementWrap.addView(announcementsBadge, FrameLayout.LayoutParams(
            dp(22), dp(22), Gravity.TOP or Gravity.RIGHT
        ).apply {
            topMargin = dp(-2)
            rightMargin = dp(-2)
        })
        topBar.addView(announcementWrap)
        container.addView(topBar)

        val engineCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (yaldaTheme) intArrayOf(Color.parseColor("#42172A"), Color.parseColor("#2D1220"))
                else intArrayOf(Color.parseColor("#1F3150"), Color.parseColor("#17243B"))
            ).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), if (yaldaTheme) Color.parseColor("#794054") else Color.parseColor("#3A4D70"))
            }
            elevation = dp(3).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(20) }
        }

        val engineRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setOnClickListener { showAnimatedEngineSelectorDialog() }
        }
        val engineTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        engineTextCol.addView(TextView(this).apply {
            text = "موتور اتصال (برای تغییر لمس کنید)"
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
        })
        tvEngineValue = TextView(this).apply {
            text = MhVpnService.engineShortName(NetworkSmartAnalyzer.getSavedEngineMode(this@MainActivity))
            textSize = 16f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        }
        engineTextCol.addView(tvEngineValue)
        engineRow.addView(engineTextCol)

        engineRow.addView(TextView(this).apply {
            text = "تغییر ▾"
            textSize = 12f
            setTextColor(if (yaldaTheme) Color.parseColor("#F3C17E") else Color.parseColor("#A78BFA"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(
                if (yaldaTheme) Color.parseColor("#532236") else Color.parseColor("#261F47"),
                12,
                if (yaldaTheme) Color.parseColor("#9A5268") else Color.parseColor("#6D28D9")
            )
        })
        engineCard.addView(engineRow)

        val divider = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)).apply {
                topMargin = dp(12); bottomMargin = dp(10)
            }
            setBackgroundColor(Color.parseColor("#27344D"))
        }
        engineCard.addView(divider)

        val serverRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvServerValue = TextView(this).apply {
            text = "کشور: خودکار (بهترین سرور)"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener {
                when (NetworkSmartAnalyzer.getSavedEngineMode(this@MainActivity)) {
                    5 -> showFirefoxAccountDialog()
                    WireGuardProfile.MODE -> showWireGuardProfileDialog()
                    PublicWireGuardEngine.MODE -> openWireGuardProfileImport(PublicWireGuardEngine.MODE)
                    TunnelBearEngine.MODE -> showTunnelBearLoginDialog()
                    WarpWireGuardEngine.MODE -> showWarpCleanIpScanner()
                    6 -> Toast.makeText(this@MainActivity, "Aether به‌صورت خودکار بهترین سرور کلودفلر را اسکن می‌کند.", Toast.LENGTH_SHORT).show()
                    else -> showCountryAndServerDialog()
                }
            }
        }
        serverRow.addView(tvServerValue)

        btnSwitchServer = TextView(this).apply {
            text = "🔄 سرور بعدی"
            textSize = 12f
            setTextColor(if (yaldaTheme) Color.parseColor("#F2B979") else Color.parseColor("#38BDF8"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = roundedBg(
                if (yaldaTheme) Color.parseColor("#3B1B29") else Color.parseColor("#0F293D"),
                10,
                if (yaldaTheme) Color.parseColor("#875065") else Color.parseColor("#0284C7")
            )
            setOnClickListener {
                when (NetworkSmartAnalyzer.getSavedEngineMode(this@MainActivity)) {
                    5 -> showFirefoxAccountDialog()
                    WireGuardProfile.MODE -> showWireGuardProfileDialog()
                    PublicWireGuardEngine.MODE -> openWireGuardProfileImport(PublicWireGuardEngine.MODE)
                    TunnelBearEngine.MODE -> showTunnelBearLoginDialog()
                    WarpWireGuardEngine.MODE -> showWarpCleanIpScanner()
                    6 -> {
                        if (MhVpnService.currentState == MhVpnService.STATE_CONNECTED) {
                            sendServiceAction(MhVpnService.ACTION_SWITCH_SERVER)
                        } else {
                            showAnimatedEngineSelectorDialog()
                        }
                    }
                    else -> {
                        if (MhVpnService.currentState == MhVpnService.STATE_CONNECTED) {
                            sendServiceAction(MhVpnService.ACTION_SWITCH_SERVER)
                        } else {
                            showCountryAndServerDialog()
                        }
                    }
                }
            }
        }
        serverRow.addView(btnSwitchServer)
        engineCard.addView(serverRow)
        container.addView(engineCard)

        val centerBox = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(250), dp(220)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(8)
            }
        }

        pulseRingView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(210), dp(210), Gravity.CENTER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.TRANSPARENT)
                setStroke(dp(2), Color.parseColor("#475569"))
            }
            alpha = 0.4f
        }
        centerBox.addView(pulseRingView)

        btnConnectOuter = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(176), dp(176), Gravity.CENTER)
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (yaldaTheme) intArrayOf(Color.parseColor("#C13C58"), Color.parseColor("#74243D"))
                else intArrayOf(Color.parseColor("#5D65E9"), Color.parseColor("#2775CE"))
            ).apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(4), if (yaldaTheme) Color.parseColor("#F0C27A") else Color.parseColor("#B9C0FF"))
            }
            elevation = dp(12).toFloat()
            setOnClickListener {
                animate().cancel()
                animate().scaleX(0.96f).scaleY(0.96f).setDuration(85).withEndAction {
                    animate().scaleX(1f).scaleY(1f).setDuration(190)
                        .setInterpolator(OvershootInterpolator(1.1f)).start()
                }.start()
                handleConnectToggle()
            }
        }
        flagView = FlagLionSunView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(148), dp(148), Gravity.CENTER)
        }
        btnConnectOuter.addView(flagView)
        centerBox.addView(btnConnectOuter)
        container.addView(centerBox)

        tvStatusMain = TextView(this).apply {
            text = "برای اتصال لمس کنید"
            textSize = 16f
            setTextColor(Color.parseColor("#E2E8F0"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(18))
        }
        container.addView(tvStatusMain)

        val statsCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), dp(14), dp(10), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (yaldaTheme) intArrayOf(Color.parseColor("#321624"), Color.parseColor("#20121B"))
                else intArrayOf(Color.parseColor("#182740"), Color.parseColor("#171E34"))
            ).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), if (yaldaTheme) Color.parseColor("#593345") else Color.parseColor("#33445F"))
            }
            elevation = dp(2).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        val (downBox, downTv) = createStatCell("↓ دانلود", "0 B/s", "#34D399")
        val (upBox, upTv) = createStatCell("↑ آپلود", "0 B/s", "#60A5FA")
        val (pingBox, pingTv) = createStatCell("اتصال TCP تونل", "—", "#FBBF24")
        val (timeBox, timeTv) = createStatCell("زمان", "00:00", "#C084FC")
        tvDownSpeed = downTv
        tvUpSpeed = upTv
        tvPingValue = pingTv
        tvTimerValue = timeTv

        fun addStatDivider() {
            statsCard.addView(View(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(1), dp(34)).apply {
                    topMargin = dp(2)
                    bottomMargin = dp(2)
                }
                setBackgroundColor(Color.parseColor("#2E3B55"))
            })
        }
        statsCard.addView(downBox)
        addStatDivider()
        statsCard.addView(upBox)
        addStatDivider()
        statsCard.addView(pingBox)
        addStatDivider()
        statsCard.addView(timeBox)
        container.addView(statsCard)

        val diagnosticsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (yaldaTheme) intArrayOf(
                    Color.parseColor("#391827"), Color.parseColor("#28131F"), Color.parseColor("#1B1018")
                ) else intArrayOf(
                    Color.parseColor("#282B59"), Color.parseColor("#1C2945"), Color.parseColor("#17233A")
                )
            ).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), if (yaldaTheme) Color.parseColor("#684052") else Color.parseColor("#495783"))
            }
            elevation = dp(3).toFloat()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val diagnosticsTop = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val diagnosticsTitle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        diagnosticsTitle.addView(TextView(this).apply {
            text = "NETWORK INTELLIGENCE"
            textSize = 9f
            letterSpacing = 0.12f
            setTextColor(if (yaldaTheme) Color.parseColor("#F0B67C") else Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        })
        diagnosticsTitle.addView(TextView(this).apply {
            text = "عیب‌یابی هوشمند اینترنت"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        })
        diagnosticsTop.addView(diagnosticsTitle)
        diagnosticsTop.addView(TextView(this).apply {
            text = "۰۱"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(if (yaldaTheme) Color.parseColor("#FBE4BC") else Color.parseColor("#D6D9FF"))
            background = roundedBg(
                if (yaldaTheme) Color.parseColor("#54263A") else Color.parseColor("#373B70"),
                12
            )
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(34))
        })
        diagnosticsCard.addView(diagnosticsTop)
        diagnosticsCard.addView(TextView(this).apply {
            text = "تاخیر، نوسان، DNS و سرعت را با چند نمونه بررسی کن."
            textSize = 11f
            setTextColor(Color.parseColor("#A5B3CC"))
            setPadding(0, dp(6), 0, dp(12))
        })
        diagnosticsCard.addView(TextView(this).apply {
            text = "شروع تحلیل  →"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                if (yaldaTheme) intArrayOf(Color.parseColor("#A52E4C"), Color.parseColor("#C75A5A"))
                else intArrayOf(Color.parseColor("#7169EF"), Color.parseColor("#4785E9"))
            ).apply { cornerRadius = dp(13).toFloat() }
            setOnClickListener { showSmartDiagnosticsDialog() }
        })
        container.addView(diagnosticsCard)

        val chartCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(8))
            background = roundedBg(
                if (yaldaTheme) Color.parseColor("#1E111A") else Color.parseColor("#131D30"),
                18,
                if (yaldaTheme) Color.parseColor("#49303F") else Color.parseColor("#2D3B56")
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val chartHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chartTitle = TextView(this).apply {
            text = "ترافیک زنده"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E8EEF9"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        chartHeader.addView(chartTitle)
        chartHeader.addView(TextView(this).apply {
            text = "● دانلود   ● آپلود"
            textSize = 9f
            setTextColor(Color.parseColor("#A6B4CD"))
        })
        chartCard.addView(chartHeader)
        speedChartView = SpeedChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(88)
            )
            background = roundedBg(if (yaldaTheme) Color.parseColor("#170D14") else Color.parseColor("#10192A"), 13)
        }
        chartCard.addView(speedChartView)
        container.addView(chartCard)

        val logCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(
                if (yaldaTheme) Color.parseColor("#1C1018") else Color.parseColor("#131B2E"),
                16,
                if (yaldaTheme) Color.parseColor("#45303D") else Color.parseColor("#25314B")
            )
        }

        val logHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        tvLogToggle = TextView(this).apply {
            text = "📋 گزارش زنده اتصال ▾"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                logsExpanded = !logsExpanded
                logScrollView.visibility = if (logsExpanded) View.VISIBLE else View.GONE
                text = if (logsExpanded) "📋 گزارش زنده اتصال ▴" else "📋 گزارش زنده اتصال ▾"
            }
        }
        logHeader.addView(tvLogToggle, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val copyLogButton = TextView(this).apply {
            text = "کپی لاگ"
            textSize = 11.5f
            setTextColor(Color.parseColor("#BFDBFE"))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = roundedBg(
                if (yaldaTheme) Color.parseColor("#3A2430") else Color.parseColor("#1D3152"),
                8
            )
            setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("MH VPN connection log", tvLogBox.text))
                Toast.makeText(this@MainActivity, "گزارش اتصال کپی شد.", Toast.LENGTH_SHORT).show()
            }
        }
        logHeader.addView(copyLogButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginStart = dp(8) })
        logCard.addView(logHeader)

        logScrollView = ScrollView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(135)
            ).apply { topMargin = dp(8) }
        }
        tvLogBox = TextView(this).apply {
            text = "آماده شروع اتصال..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        logScrollView.addView(tvLogBox)
        logCard.addView(logScrollView)
        container.addView(logCard)

        scroll.addView(container)
        return scroll
    }

    private fun createStatCell(label: String, initialValue: String, colorHex: String): Pair<LinearLayout, TextView> {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        box.addView(TextView(this).apply {
            text = label
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
        })
        val valTv = TextView(this).apply {
            text = initialValue
            textSize = 13f
            setTextColor(Color.parseColor(colorHex))
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        box.addView(valTv)
        return box to valTv
    }

    private fun buildNavigationDrawer(): View {
        val drawer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F172A"))
            setPadding(dp(16), dp(36), dp(16), dp(20))
            layoutParams = DrawerLayout.LayoutParams(dp(285), DrawerLayout.LayoutParams.MATCH_PARENT).apply {
                gravity = GravityCompat.START
            }
        }

        drawer.addView(TextView(this).apply {
            text = "MH VPN"
            textSize = 22f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        drawer.addView(TextView(this).apply {
            text = "نسخه $APP_VERSION • کلاینت پرسرعت چندموتوره"
            textSize = 12f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(4), 0, dp(22))
        })

        fun addDrawerItem(title: String, onClick: () -> Unit) {
            drawer.addView(TextView(this).apply {
                text = title
                textSize = 14.5f
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(dp(14), dp(13), dp(14), dp(13))
                background = roundedBg(Color.parseColor("#1E293B"), 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    drawerLayout.closeDrawer(GravityCompat.START)
                    onClick()
                }
            })
        }

        addDrawerItem("🚀 انتخاب موتور اتصال") { showAnimatedEngineSelectorDialog() }
        addDrawerItem("🌍 انتخاب کشور و سرورها") { showCountryAndServerDialog() }
        addDrawerItem("🕘 تاریخچه اتصال") { showVpnSessionHistory() }
        addDrawerItem("📊 آمار اتصال") { showVpnSessionInsights() }
        addDrawerItem("🔬 تست اینترنت و پیشنهاد هوشمند") { showSmartDiagnosticsDialog() }
        addDrawerItem("⚙️ تنظیمات") { showSettingsHubDialog() }
        addDrawerItem("🔄 بررسی آپدیت و درباره برنامه") { showAboutAndUpdateDialog() }
        addDrawerItem("✈️ کانال تلگرام MH VPN") { openUrl(TELEGRAM_URL) }

        return drawer
    }

    private fun handleConnectToggle() {
        when (MhVpnService.currentState) {
            MhVpnService.STATE_CONNECTED, MhVpnService.STATE_CONNECTING -> {
                sendServiceAction(MhVpnService.ACTION_DISCONNECT)
            }
            else -> startConnectFlow()
        }
    }

    private fun openWireGuardProfileImport(mode: Int) {
        if (mode != WireGuardProfile.MODE && mode != PublicWireGuardEngine.MODE) return
        pendingWireGuardImportMode = mode
        wireGuardImportLauncher.launch(arrayOf("*/*"))
    }

    private fun startConnectFlow() {
        val mode = NetworkSmartAnalyzer.getSavedEngineMode(this)
        if (mode == 3) {
            val cfg = FreeOfficialCores.getDnsttConfig(this)
            if (cfg.domain.isBlank() || cfg.publicKey.isBlank()) {
                Toast.makeText(this, "ابتدا دامنه و کلید عمومی DNSTT را وارد کنید.", Toast.LENGTH_LONG).show()
                showDnsttSettingsDialog()
                return
            }
        } else if (mode == 5 && !FirefoxVpnEngine.isLoggedIn(this)) {
            Toast.makeText(this, "ابتدا وارد حساب فایرفاکس (موزیلا) شوید.", Toast.LENGTH_LONG).show()
            showFirefoxAccountDialog()
            return
        } else if ((mode == WireGuardProfile.MODE || mode == PublicWireGuardEngine.MODE) &&
            !WireGuardProfile.isConfigured(this, mode)
        ) {
            Toast.makeText(this, "ابتدا فایل .conf سرور WireGuard را وارد کنید.", Toast.LENGTH_LONG).show()
            openWireGuardProfileImport(mode)
            return
        } else if (mode == TunnelBearEngine.MODE && !TunnelBearEngine.isLoggedIn(this)) {
            Toast.makeText(this, "ابتدا ایمیل و رمز حساب TunnelBear را وارد کنید.", Toast.LENGTH_LONG).show()
            showTunnelBearLoginDialog()
            return
        }
        val prepIntent = VpnService.prepare(this)
        if (prepIntent != null) {
            vpnPermissionLauncher.launch(prepIntent)
        } else {
            sendServiceAction(MhVpnService.ACTION_CONNECT)
        }
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, MhVpnService::class.java).apply { this.action = action }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && action != MhVpnService.ACTION_DISCONNECT) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }

    internal fun refreshUiState() {
        val stateNow = MhVpnService.currentState
        if (stateNow != lastFeedbackState) {
            if (stateNow == MhVpnService.STATE_CONNECTED) {
                Feedback.onConnected(this)
            } else if (stateNow == MhVpnService.STATE_DISCONNECTED) {
                Feedback.onDisconnected(this)
            }
            lastFeedbackState = stateNow
        }

        val mode = NetworkSmartAnalyzer.getSavedEngineMode(this)
        tvEngineValue.text = MhVpnService.engineShortName(mode)

        val savedCountry = NetworkSmartAnalyzer.getSavedRegionFilter(this)
        val pinned = AutoConfigHarvester.pinnedServer
        tvServerValue.text = when {
            MhVpnService.currentState == MhVpnService.STATE_CONNECTED -> "متصل به: ${MhVpnService.activeServerLabel}"
            mode == 5 -> {
                val email = FirefoxVpnEngine.getSavedEmail(this)
                if (email.isNotBlank()) "اکانت موزیلا: $email" else "اکانت موزیلا: وارد نشده (لمس کنید)"
            }
            mode == 6 -> "هسته مستقل Cloudflare WARP / MASQUE"
            mode == WarpWireGuardEngine.MODE -> {
                val ip = WarpWireGuardEngine.cleanIp(this)
                if (!WarpWireGuardEngine.isRegistered(this)) "WARP WireGuard: هنگام اتصال ثبت می‌شود"
                else if (ip != null) "WARP WireGuard • IP انتخابی: $ip"
                else "WARP WireGuard • برای اسکن IP تمیز لمس کنید"
            }
            mode == WireGuardProfile.MODE -> if (WireGuardProfile.isConfigured(this))
                "پروفایل WireGuard شما آماده است" else "بدون پروفایل (لمس کنید)"
            mode == PublicWireGuardEngine.MODE -> PublicWireGuardEngine.load(this)?.let {
                "Public WireGuard • ${it.endpoint}"
            } ?: "فایل .conf سرور عمومی را وارد کنید"
            mode == TunnelBearEngine.MODE -> {
                val email = TunnelBearEngine.getEmail(this)
                if (email.isNotBlank()) "🐻 TunnelBear: $email • ${TunnelBearEngine.getCountry(this).label}"
                else "🐻 TunnelBear: وارد نشده (لمس کنید)"
            }
            pinned != null -> {
                val latency = if (pinned.pingMs > 0) "TCP ${pinned.pingMs}ms" else "UDP • زمان نامشخص"
                "سرور انتخابی: ${pinned.country} • $latency"
            }
            savedCountry != "ALL" -> "کشور انتخابی: $savedCountry"
            else -> "کشور: خودکار (بهترین سرور)"
        }
        btnSwitchServer.text = when (mode) {
            5 -> "🦊 حساب موزیلا"
            6 -> "⚡ اتصال مجدد"
            WarpWireGuardEngine.MODE -> "🔎 اسکن IP تمیز"
            PublicWireGuardEngine.MODE -> "📄 فایل سرور"
            TunnelBearEngine.MODE -> "🐻 حساب TunnelBear"
            WireGuardProfile.MODE -> "🧱 پروفایل"
            else -> "🔄 سرور بعدی"
        }

        when (MhVpnService.currentState) {
            MhVpnService.STATE_CONNECTED -> {
                flagView.setConnectedState(true)
                tvStatusMain.text = "🟢 متصل شد"
                tvStatusMain.setTextColor(Color.parseColor("#34D399"))
                updateConnectRingColor(Color.parseColor("#10B981"))
                startPulseAnimation(Color.parseColor("#10B981"))
                tvDownSpeed.text = formatSpeed(MhVpnService.rxSpeedBps)
                tvUpSpeed.text = formatSpeed(MhVpnService.txSpeedBps)
                if (::speedChartView.isInitialized) {
                    speedChartView.push(MhVpnService.rxSpeedBps, MhVpnService.txSpeedBps)
                }
                tvPingValue.text = if (MhVpnService.livePingMs > 0) "TCP ${MhVpnService.livePingMs}ms" else "—"
                tvTimerValue.text = formatElapsed(MhVpnService.connectedSinceMs)

                val sessionTs = MhVpnService.connectedSinceMs
                if (sessionTs > 0L && sessionTs != tgPopupShownForSession) {
                    tgPopupShownForSession = sessionTs
                    showTelegramJoinPopup()
                }
            }
            MhVpnService.STATE_CONNECTING -> {
                flagView.setConnectedState(false)
                tvStatusMain.text = "⏳ در حال اتصال..."
                tvStatusMain.setTextColor(Color.parseColor("#FBBF24"))
                updateConnectRingColor(Color.parseColor("#F59E0B"))
                startPulseAnimation(Color.parseColor("#F59E0B"))
            }
            else -> {
                flagView.setConnectedState(false)
                tvStatusMain.text = "برای اتصال لمس کنید"
                tvStatusMain.setTextColor(Color.parseColor("#E2E8F0"))
                updateConnectRingColor(Color.parseColor("#64748B"))
                stopPulseAnimation()
                tvDownSpeed.text = "0 B/s"
                tvUpSpeed.text = "0 B/s"
                tvPingValue.text = "—"
                tvTimerValue.text = "00:00"
                if (::speedChartView.isInitialized) speedChartView.reset()
            }
        }
    }

    private fun refreshAnnouncements(
        onLoaded: ((List<AnnouncementsClient.Announcement>?, Boolean) -> Unit)? = null
    ) {
        AnnouncementsClient.fetch(this) { result, newlyObserved ->
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                val displayed = result ?: AnnouncementsClient.cachedAnnouncements(this)
                val isStale = result == null && displayed != null
                if (displayed != null) {
                    announcements = displayed
                    announcementsStale = isStale
                    updateAnnouncementsBadge()
                }
                if (result != null) postAnnouncementNotifications(newlyObserved)
                openPendingAnnouncement(displayed, isStale)
                onLoaded?.invoke(displayed, isStale)
            }
        }
    }

    private fun updateAnnouncementsBadge() {
        if (!::announcementsBadge.isInitialized) return
        val count = AnnouncementsClient.unreadIds(this, announcements).size
        announcementsBadge.visibility = if (count > 0) View.VISIBLE else View.GONE
        announcementsBadge.text = if (count > 9) "9+" else count.toString()
        announcementsBadge.contentDescription = "$count اعلان خوانده‌نشده"
        announcementsBadge.layoutParams?.let { params ->
            params.width = dp(if (count > 9) 27 else 22)
            announcementsBadge.layoutParams = params
        }
    }

    private fun showAnnouncementsDialog() {
        val loading = AlertDialog.Builder(this)
            .setTitle("اعلان‌های MH VPN")
            .setMessage("در حال دریافت اعلان‌ها…")
            .setNegativeButton("بستن", null)
            .create()
        loading.show()

        refreshAnnouncements { items, isStale ->
            if (loading.isShowing) {
                loading.dismiss()
                when {
                    items == null -> AlertDialog.Builder(this)
                        .setTitle("اعلان‌ها")
                        .setMessage("دریافت اعلان‌ها ممکن نشد. دوباره تلاش کنید.")
                        .setPositiveButton("تلاش دوباره") { _, _ -> showAnnouncementsDialog() }
                        .setNegativeButton("بستن", null)
                        .show()
                    else -> {
                        var feedItems: List<AnnouncementsClient.Announcement> = items.orEmpty()
                        var unreadIds = AnnouncementsClient.unreadIds(this, feedItems)
                        var feedStale = isStale
                        val content = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutDirection = View.LAYOUT_DIRECTION_RTL
                            setPadding(dp(18), dp(8), dp(18), dp(8))
                        }
                        var savedItemsForExport = emptyList<AnnouncementsClient.Announcement>()
                        val refreshButton = TextView(this).apply {
                            text = "↻ تازه‌سازی"
                            textSize = 12f
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            setTextColor(Color.parseColor("#C4B5FD"))
                            setPadding(dp(12), dp(8), dp(12), dp(8))
                            background = roundedBg(Color.parseColor("#2D2855"), 10, Color.parseColor("#6D5CE7"))
                        }
                        content.addView(refreshButton, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            dp(36)
                        ).apply { bottomMargin = dp(8) })
                        val exportSavedButton = TextView(this).apply {
                            text = "⇧ اشتراک‌گذاری ذخیره‌ها"
                            textSize = 11.5f
                            typeface = Typeface.DEFAULT_BOLD
                            gravity = Gravity.CENTER
                            setTextColor(Color.parseColor("#C4B5FD"))
                            setPadding(dp(10), dp(7), dp(10), dp(7))
                            background = roundedBg(Color.parseColor("#2D2855"), 10, Color.parseColor("#6D5CE7"))
                            visibility = View.GONE
                            setOnClickListener {
                                if (savedItemsForExport.isEmpty()) {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "در این فهرست اعلانی برای اشتراک‌گذاری نیست.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    return@setOnClickListener
                                }
                                val exportText = savedItemsForExport.joinToString("\n\n────────────────────\n\n") { item ->
                                    val publicationDate = formatAnnouncementPublicationDate(item).ifBlank { "تاریخ نامشخص" }
                                    "${item.title}\nتاریخ انتشار: $publicationDate\n\n${item.body}"
                                }
                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_SUBJECT, "اعلان‌های ذخیره‌شده MH VPN")
                                    putExtra(Intent.EXTRA_TEXT, exportText)
                                }
                                startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری اعلان‌های ذخیره‌شده"))
                            }
                        }
                        content.addView(exportSavedButton, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            dp(36)
                        ).apply { bottomMargin = dp(8) })
                        val searchField = EditText(this).apply {
                            hint = "جست‌وجو در عنوان و متن اعلان‌ها"
                            textSize = 14f
                            setTextColor(Color.parseColor("#E2E8F0"))
                            setHintTextColor(Color.parseColor("#94A3B8"))
                            inputType = InputType.TYPE_CLASS_TEXT
                            isSingleLine = true
                            layoutDirection = View.LAYOUT_DIRECTION_RTL
                            setPadding(dp(12), dp(9), dp(12), dp(9))
                            background = roundedBg(Color.parseColor("#0F172A"), 12, Color.parseColor("#334155"))
                        }
                        content.addView(searchField, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) })
                        val filterRow = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutDirection = View.LAYOUT_DIRECTION_RTL
                        }
                        val filterTopRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutDirection = View.LAYOUT_DIRECTION_RTL
                        }
                        val filterBottomRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutDirection = View.LAYOUT_DIRECTION_RTL
                        }
                        val periodFilterRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            layoutDirection = View.LAYOUT_DIRECTION_RTL
                        }
                        val dateRangeSummary = TextView(this).apply {
                            textSize = 10.5f
                            setTextColor(Color.parseColor("#94A3B8"))
                            setPadding(dp(3), dp(3), dp(3), 0)
                            visibility = View.GONE
                        }
                        filterRow.addView(filterTopRow)
                        filterRow.addView(filterBottomRow, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(5) })
                        filterRow.addView(periodFilterRow, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(5) })
                        filterRow.addView(dateRangeSummary, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ))
                        content.addView(filterRow, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) })
                        val sortingRow = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.CENTER_VERTICAL
                            layoutDirection = View.LAYOUT_DIRECTION_RTL
                        }
                        content.addView(sortingRow, LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) })
                        sortingRow.addView(TextView(this).apply {
                            text = "مرتب‌سازی"
                            textSize = 11f
                            setTextColor(Color.parseColor("#94A3B8"))
                        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)).apply {
                            marginEnd = dp(8)
                        })
                        val feedPreferences = getSharedPreferences(ANNOUNCEMENT_PREFERENCES, Context.MODE_PRIVATE)
                        var selectedFeedSort = feedPreferences.getInt(KEY_ANNOUNCEMENT_FEED_SORT, 0).coerceIn(0, 1)
                        val sortChips = mutableListOf<Pair<Int, TextView>>()
                        var selectedFeedFilter = feedPreferences.getInt(KEY_ANNOUNCEMENT_FEED_FILTER, 0).coerceIn(0, 3)
                        val filterChips = mutableListOf<Pair<Int, TextView>>()
                        var selectedFeedPeriod = 0
                        var selectedCustomDateStart: LocalDate? = null
                        var selectedCustomDateEnd: LocalDate? = null
                        val periodFilterChips = mutableListOf<Pair<Int, TextView>>()
                        var savedIds = AnnouncementsClient.savedIds(this)
                        var savedAnnouncements = AnnouncementsClient.savedAnnouncements(this)

                        val staleNotice = TextView(this).apply {
                            text = "فهرست ذخیره‌شده نمایش داده می‌شود و ممکن است قدیمی باشد."
                            textSize = 11.5f
                            setTextColor(Color.parseColor("#FBBF24"))
                            setPadding(dp(2), 0, dp(2), dp(8))
                            visibility = if (feedStale) View.VISIBLE else View.GONE
                        }
                        content.addView(staleNotice)

                        val emptyState = TextView(this).apply {
                            text = "نتیجه‌ای پیدا نشد."
                            textSize = 13f
                            setTextColor(Color.parseColor("#94A3B8"))
                            gravity = Gravity.CENTER
                            visibility = View.GONE
                            setPadding(dp(8), dp(18), dp(8), dp(18))
                        }
                        content.addView(emptyState)

                        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                        val listScroll = ScrollView(this).apply {
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(280)
                            )
                            addView(rows)
                        }
                        content.addView(listScroll)
                        var feedDialog: AlertDialog? = null
                        var onReaderClosed: () -> Unit = {}
                        val collapsedPublicationDates = mutableSetOf<String>()

                        fun showItem(
                            item: AnnouncementsClient.Announcement,
                            visibleItems: List<AnnouncementsClient.Announcement>,
                            index: Int
                        ) {
                            AnnouncementsClient.markRead(this, item.id, feedItems)
                            announcements = feedItems
                            unreadIds = AnnouncementsClient.unreadIds(this, feedItems)
                            updateAnnouncementsBadge()
                            showAnnouncementDetail(
                                item,
                                onClosed = { onReaderClosed() },
                                navigationItems = visibleItems,
                                currentIndex = index,
                                onNavigate = { nextItem, nextIndex -> showItem(nextItem, visibleItems, nextIndex) }
                            )
                        }

                        fun renderAnnouncements(query: String) {
                            val normalizedQuery = query.trim()
                            val candidateItems = if (selectedFeedFilter == 3) {
                                val byId = linkedMapOf<String, AnnouncementsClient.Announcement>()
                                feedItems.forEach { byId[it.id] = it }
                                savedAnnouncements.forEach { saved ->
                                    if (saved.id !in byId) byId[saved.id] = saved
                                }
                                byId.values.toList()
                            } else {
                                feedItems
                            }
                            val zone = ZoneId.systemDefault()
                            val today = LocalDate.now(zone)
                            val weekStart = today.minusDays(
                                ((today.dayOfWeek.value - WeekFields.of(Locale.getDefault()).firstDayOfWeek.value + 7) % 7).toLong()
                            )
                            val monthStart = today.withDayOfMonth(1)
                            val filteredItems = candidateItems.filter { item ->
                                val matchesFeedFilter = when (selectedFeedFilter) {
                                    1 -> item.id in unreadIds
                                    2 -> item.id !in unreadIds
                                    3 -> item.id in savedIds
                                    else -> true
                                }
                                val matchesQuery = normalizedQuery.isEmpty() ||
                                    item.title.contains(normalizedQuery, ignoreCase = true) ||
                                    item.body.contains(normalizedQuery, ignoreCase = true)
                                val publishedAt = announcementPublishedAt(item)
                                val publicationDate = if (publishedAt == Instant.MIN) null else {
                                    publishedAt.atZone(zone).toLocalDate()
                                }
                                val matchesPeriod = when (selectedFeedPeriod) {
                                    1 -> publicationDate == today
                                    2 -> publicationDate != null && !publicationDate.isBefore(weekStart) && !publicationDate.isAfter(today)
                                    3 -> publicationDate != null && !publicationDate.isBefore(monthStart) && !publicationDate.isAfter(today)
                                    4 -> {
                                        val start = selectedCustomDateStart
                                        val end = selectedCustomDateEnd
                                        publicationDate != null && start != null && end != null &&
                                            !publicationDate.isBefore(start) && !publicationDate.isAfter(end)
                                    }
                                    else -> true
                                }
                                matchesFeedFilter && matchesQuery && matchesPeriod
                            }
                            val matchingItems = if (selectedFeedSort == 0) {
                                filteredItems.sortedByDescending { announcementPublishedAt(it) }
                            } else {
                                filteredItems.sortedBy { announcementPublishedAt(it) }
                            }
                            savedItemsForExport = if (selectedFeedFilter == 3) matchingItems else emptyList()
                            exportSavedButton.visibility = if (selectedFeedFilter == 3) View.VISIBLE else View.GONE
                            rows.removeAllViews()
                            emptyState.text = when {
                                selectedFeedFilter == 3 && selectedFeedPeriod == 0 && normalizedQuery.isEmpty() ->
                                    "اعلان ذخیره‌شده‌ای برای نمایش نیست."
                                selectedFeedFilter == 0 && selectedFeedPeriod == 0 && normalizedQuery.isEmpty() && feedItems.isEmpty() && feedStale ->
                                    "فهرست ذخیره‌شده خالی است و ممکن است با آخرین وضعیت سرور یکسان نباشد."
                                selectedFeedFilter == 0 && selectedFeedPeriod == 0 && normalizedQuery.isEmpty() && feedItems.isEmpty() ->
                                    "در حال حاضر اعلانی منتشر نشده است."
                                else -> "نتیجه‌ای پیدا نشد."
                            }
                            emptyState.visibility = if (matchingItems.isEmpty()) View.VISIBLE else View.GONE
                            listScroll.visibility = if (matchingItems.isEmpty()) View.GONE else View.VISIBLE
                            var currentPublicationDate: String? = null
                            var currentDateRows: LinearLayout? = null
                            matchingItems.forEachIndexed { itemIndex, item ->
                                val publicationDate = formatAnnouncementPublicationDate(item).ifBlank { "نامشخص" }
                                if (publicationDate != currentPublicationDate) {
                                    val dateGroup = LinearLayout(this).apply {
                                        orientation = LinearLayout.VERTICAL
                                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                                    }
                                    val groupRows = LinearLayout(this).apply {
                                        orientation = LinearLayout.VERTICAL
                                    }
                                    var collapsed = publicationDate in collapsedPublicationDates
                                    val heading = TextView(this).apply {
                                        text = "${if (collapsed) "›" else "⌄"} انتشار • $publicationDate"
                                        textSize = 11.5f
                                        typeface = Typeface.DEFAULT_BOLD
                                        setTextColor(Color.parseColor("#A5B4FC"))
                                        setPadding(dp(3), dp(8), dp(3), dp(5))
                                        isClickable = true
                                        isFocusable = true
                                        background = roundedBg(Color.parseColor("#111827"), 9, Color.parseColor("#27344D"))
                                        contentDescription = if (collapsed) {
                                            "باز کردن گروه اعلان‌های $publicationDate"
                                        } else {
                                            "جمع کردن گروه اعلان‌های $publicationDate"
                                        }
                                    }
                                    heading.setOnClickListener {
                                        collapsed = if (collapsed) {
                                            collapsedPublicationDates.remove(publicationDate)
                                            false
                                        } else {
                                            collapsedPublicationDates.add(publicationDate)
                                            true
                                        }
                                        groupRows.visibility = if (collapsed) View.GONE else View.VISIBLE
                                        heading.text = "${if (collapsed) "›" else "⌄"} انتشار • $publicationDate"
                                        heading.contentDescription = if (collapsed) {
                                            "باز کردن گروه اعلان‌های $publicationDate"
                                        } else {
                                            "جمع کردن گروه اعلان‌های $publicationDate"
                                        }
                                    }
                                    dateGroup.addView(heading)
                                    dateGroup.addView(groupRows)
                                    rows.addView(dateGroup, LinearLayout.LayoutParams(
                                        LinearLayout.LayoutParams.MATCH_PARENT,
                                        LinearLayout.LayoutParams.WRAP_CONTENT
                                    ).apply { bottomMargin = dp(6) })
                                    currentPublicationDate = publicationDate
                                    currentDateRows = groupRows
                                    groupRows.visibility = if (collapsed) View.GONE else View.VISIBLE
                                }
                                val isCurrentFeedItem = feedItems.any { it.id == item.id }
                                var rowIsUnread = if (isCurrentFeedItem) {
                                    item.id in unreadIds
                                } else {
                                    !AnnouncementsClient.isRead(this, item.id)
                                }
                                val marker = if (rowIsUnread) "● " else "  "
                                val date = formatAnnouncementPublishedAt(item)
                                val row = LinearLayout(this).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                                    setPadding(dp(13), dp(10), dp(13), dp(10))
                                    background = roundedBg(
                                        Color.parseColor("#1B253B"), 12, Color.parseColor("#334155")
                                    )
                                    isClickable = true
                                    isFocusable = true
                                    setOnClickListener { showItem(item, matchingItems, itemIndex) }
                                }
                                val readToggle = TextView(this@MainActivity).apply {
                                    textSize = 9.5f
                                    typeface = Typeface.DEFAULT_BOLD
                                    gravity = Gravity.CENTER
                                    setPadding(dp(7), dp(6), dp(7), dp(6))
                                    isClickable = true
                                    isFocusable = true
                                }
                                fun updateRowReadToggle() {
                                    readToggle.text = if (rowIsUnread) "● نخوانده" else "✓ خوانده‌شده"
                                    readToggle.contentDescription = if (rowIsUnread) {
                                        "علامت‌گذاری به‌عنوان خوانده‌شده"
                                    } else {
                                        "علامت‌گذاری به‌عنوان خوانده‌نشده"
                                    }
                                    readToggle.setTextColor(
                                        if (rowIsUnread) Color.parseColor("#FCA5A5") else Color.parseColor("#A5B4FC")
                                    )
                                    readToggle.background = roundedBg(
                                        if (rowIsUnread) Color.parseColor("#2B1B2B") else Color.parseColor("#172033"),
                                        9,
                                        if (rowIsUnread) Color.parseColor("#7F1D1D") else Color.parseColor("#334155")
                                    )
                                }
                                updateRowReadToggle()
                                readToggle.setOnClickListener {
                                    if (rowIsUnread) {
                                        AnnouncementsClient.markRead(this@MainActivity, item.id, candidateItems)
                                    } else {
                                        AnnouncementsClient.markUnread(this@MainActivity, item.id)
                                    }
                                    if (isCurrentFeedItem) {
                                        unreadIds = AnnouncementsClient.unreadIds(this@MainActivity, feedItems)
                                        rowIsUnread = item.id in unreadIds
                                        announcements = feedItems
                                    } else {
                                        rowIsUnread = !AnnouncementsClient.isRead(this@MainActivity, item.id)
                                    }
                                    updateRowReadToggle()
                                    updateAnnouncementsBadge()
                                    renderAnnouncements(searchField.text.toString())
                                }
                                row.addView(readToggle, LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    dp(36)
                                ).apply { marginEnd = dp(10) })
                                val rowDetails = LinearLayout(this).apply {
                                    orientation = LinearLayout.VERTICAL
                                }
                                rowDetails.addView(TextView(this@MainActivity).apply {
                                    val bookmarkMarker = if (item.id in savedIds) "🔖 " else ""
                                    text = "$marker$bookmarkMarker${item.title}"
                                    textSize = 14f
                                    setTextColor(Color.WHITE)
                                    typeface = Typeface.DEFAULT_BOLD
                                })
                                rowDetails.addView(TextView(this@MainActivity).apply {
                                    text = if (date.isNotBlank()) "انتشار: $date" else "اعلان"
                                    textSize = 11f
                                    setTextColor(Color.parseColor("#94A3B8"))
                                    setPadding(0, dp(3), 0, 0)
                                })
                                row.addView(rowDetails, LinearLayout.LayoutParams(
                                    0,
                                    LinearLayout.LayoutParams.WRAP_CONTENT,
                                    1f
                                ))
                                currentDateRows?.addView(row, LinearLayout.LayoutParams(
                                    LinearLayout.LayoutParams.MATCH_PARENT,
                                    LinearLayout.LayoutParams.WRAP_CONTENT
                                ).apply { bottomMargin = dp(7) })
                            }
                        }
                        onReaderClosed = {
                            unreadIds = AnnouncementsClient.unreadIds(this, feedItems)
                            savedIds = AnnouncementsClient.savedIds(this)
                            savedAnnouncements = AnnouncementsClient.savedAnnouncements(this)
                            updateAnnouncementsBadge()
                            renderAnnouncements(searchField.text.toString())
                        }

                        fun updateFeedFilterChips() {
                            filterChips.forEach { (filter, chip) ->
                                val selected = filter == selectedFeedFilter
                                chip.background = roundedBg(
                                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                                    10,
                                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                                )
                                chip.setTextColor(
                                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                                )
                                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            }
                        }

                        fun updateFeedPeriodChips() {
                            periodFilterChips.forEach { (period, chip) ->
                                val selected = period == selectedFeedPeriod
                                chip.background = roundedBg(
                                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                                    10,
                                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                                )
                                chip.setTextColor(
                                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                                )
                                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            }
                        }

                        fun addFeedFilterChip(label: String, filter: Int, row: LinearLayout) {
                            val chip = TextView(this).apply {
                                text = label
                                textSize = 10.5f
                                gravity = Gravity.CENTER
                                setPadding(dp(4), dp(5), dp(4), dp(5))
                            }
                            chip.setOnClickListener {
                                selectedFeedFilter = filter
                                feedPreferences.edit().putInt(KEY_ANNOUNCEMENT_FEED_FILTER, filter).apply()
                                updateFeedFilterChips()
                                renderAnnouncements(searchField.text.toString())
                            }
                            filterChips.add(filter to chip)
                            row.addView(chip, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                                if (row.childCount > 0) marginStart = dp(5)
                            })
                        }

                        fun updateCustomDateRangeSummary() {
                            val start = selectedCustomDateStart
                            val end = selectedCustomDateEnd
                            if (selectedFeedPeriod != 4 || start == null || end == null) {
                                dateRangeSummary.visibility = View.GONE
                                return
                            }
                            val formatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
                            dateRangeSummary.text = "بازهٔ انتخاب‌شده: ${formatter.format(start)} تا ${formatter.format(end)}"
                            dateRangeSummary.visibility = View.VISIBLE
                        }

                        fun chooseCustomDateRange() {
                            val initialStart = selectedCustomDateStart ?: LocalDate.now(ZoneId.systemDefault())
                            DatePickerDialog(
                                this,
                                { _, year, month, dayOfMonth ->
                                    val startDate = LocalDate.of(year, month + 1, dayOfMonth)
                                    val initialEnd = selectedCustomDateEnd
                                        ?.takeIf { !it.isBefore(startDate) }
                                        ?: startDate
                                    val endPicker = DatePickerDialog(
                                        this,
                                        { _, endYear, endMonth, endDayOfMonth ->
                                            selectedCustomDateStart = startDate
                                            selectedCustomDateEnd = LocalDate.of(endYear, endMonth + 1, endDayOfMonth)
                                            selectedFeedPeriod = 4
                                            updateFeedPeriodChips()
                                            updateCustomDateRangeSummary()
                                            renderAnnouncements(searchField.text.toString())
                                        },
                                        initialEnd.year,
                                        initialEnd.monthValue - 1,
                                        initialEnd.dayOfMonth
                                    )
                                    endPicker.datePicker.minDate = startDate
                                        .atStartOfDay(ZoneId.systemDefault())
                                        .toInstant()
                                        .toEpochMilli()
                                    endPicker.show()
                                },
                                initialStart.year,
                                initialStart.monthValue - 1,
                                initialStart.dayOfMonth
                            ).show()
                        }

                        fun addFeedPeriodChip(label: String, period: Int) {
                            val chip = TextView(this).apply {
                                text = label
                                textSize = 9.5f
                                gravity = Gravity.CENTER
                                setPadding(dp(2), dp(5), dp(2), dp(5))
                            }
                            chip.setOnClickListener {
                                if (period == 4) {
                                    chooseCustomDateRange()
                                } else {
                                    selectedFeedPeriod = period
                                    updateFeedPeriodChips()
                                    updateCustomDateRangeSummary()
                                    renderAnnouncements(searchField.text.toString())
                                }
                            }
                            periodFilterChips.add(period to chip)
                            periodFilterRow.addView(chip, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                                if (periodFilterRow.childCount > 0) marginStart = dp(3)
                            })
                        }

                        fun updateFeedSortChips() {
                            sortChips.forEach { (sort, chip) ->
                                val selected = sort == selectedFeedSort
                                chip.background = roundedBg(
                                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                                    10,
                                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                                )
                                chip.setTextColor(
                                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                                )
                                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                            }
                        }

                        fun addFeedSortChip(label: String, sort: Int) {
                            val chip = TextView(this).apply {
                                text = label
                                textSize = 10.5f
                                gravity = Gravity.CENTER
                                setPadding(dp(4), dp(5), dp(4), dp(5))
                            }
                            chip.setOnClickListener {
                                selectedFeedSort = sort
                                feedPreferences.edit().putInt(KEY_ANNOUNCEMENT_FEED_SORT, sort).apply()
                                updateFeedSortChips()
                                renderAnnouncements(searchField.text.toString())
                            }
                            sortChips.add(sort to chip)
                            sortingRow.addView(chip, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                                if (sortingRow.childCount > 1) marginStart = dp(5)
                            })
                        }

                        addFeedFilterChip("همه", 0, filterTopRow)
                        addFeedFilterChip("خوانده‌نشده", 1, filterTopRow)
                        addFeedFilterChip("خوانده‌شده", 2, filterBottomRow)
                        addFeedFilterChip("ذخیره‌شده", 3, filterBottomRow)
                        updateFeedFilterChips()
                        addFeedPeriodChip("همه زمان‌ها", 0)
                        addFeedPeriodChip("امروز", 1)
                        addFeedPeriodChip("این هفته", 2)
                        addFeedPeriodChip("این ماه", 3)
                        addFeedPeriodChip("بازه دلخواه", 4)
                        updateFeedPeriodChips()
                        addFeedSortChip("جدیدترین", 0)
                        addFeedSortChip("قدیمی‌ترین", 1)
                        updateFeedSortChips()

                        searchField.addTextChangedListener(object : TextWatcher {
                            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                                renderAnnouncements(s?.toString().orEmpty())
                            }
                            override fun afterTextChanged(s: Editable?) = Unit
                        })
                        renderAnnouncements("")
                        refreshButton.setOnClickListener {
                            refreshButton.isEnabled = false
                            refreshButton.alpha = 0.6f
                            refreshButton.text = "در حال تازه‌سازی…"
                            refreshAnnouncements { refreshedItems, refreshedStale ->
                                if (refreshedItems != null) {
                                    feedItems = refreshedItems
                                    feedStale = refreshedStale
                                } else {
                                    feedStale = true
                                }
                                announcements = feedItems
                                announcementsStale = feedStale
                                unreadIds = AnnouncementsClient.unreadIds(this, feedItems)
                                savedIds = AnnouncementsClient.savedIds(this)
                                savedAnnouncements = AnnouncementsClient.savedAnnouncements(this)
                                updateAnnouncementsBadge()
                                staleNotice.visibility = if (feedStale) View.VISIBLE else View.GONE
                                feedDialog?.setTitle(
                                    if (feedStale) "اعلان‌ها (ممکن است قدیمی باشد)" else "اعلان‌ها"
                                )
                                renderAnnouncements(searchField.text.toString())
                                refreshButton.isEnabled = true
                                refreshButton.alpha = 1f
                                refreshButton.text = "↻ تازه‌سازی"
                            }
                        }

                        feedDialog = AlertDialog.Builder(this)
                            .setTitle(if (isStale) "اعلان‌ها (ممکن است قدیمی باشد)" else "اعلان‌ها")
                            .setView(content)
                            .setPositiveButton("خواندن همه") { _, _ ->
                                AnnouncementsClient.markAllRead(this, feedItems)
                                announcements = feedItems
                                updateAnnouncementsBadge()
                            }
                            .setNegativeButton("بستن", null)
                            .create()
                        feedDialog?.show()
                    }
                }
            }
        }
    }

    private fun announcementPublishedAt(item: AnnouncementsClient.Announcement): Instant =
        runCatching { Instant.parse(item.publishedAt) }.getOrElse {
            runCatching {
                LocalDate.parse(item.publishedAt.take(10))
                    .atStartOfDay(ZoneOffset.UTC)
                    .toInstant()
            }.getOrDefault(Instant.MIN)
        }

    private fun formatAnnouncementPublishedAt(item: AnnouncementsClient.Announcement): String {
        val instant = announcementPublishedAt(item)
        if (instant == Instant.MIN) return ""
        return runCatching {
            DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.getDefault())
                .withZone(ZoneId.systemDefault())
                .format(instant)
        }.getOrDefault("")
    }

    private fun formatAnnouncementPublicationDate(item: AnnouncementsClient.Announcement): String {
        val instant = announcementPublishedAt(item)
        if (instant == Instant.MIN) return ""
        return runCatching {
            DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
                .withZone(ZoneId.systemDefault())
                .format(instant)
        }.getOrDefault("")
    }

    private fun showAnnouncementDetail(
        item: AnnouncementsClient.Announcement,
        onClosed: (() -> Unit)? = null,
        navigationItems: List<AnnouncementsClient.Announcement> = emptyList(),
        currentIndex: Int = -1,
        onNavigate: ((AnnouncementsClient.Announcement, Int) -> Unit)? = null
    ) {
        val darkBackground = Color.parseColor("#0B0F1A")
        val date = formatAnnouncementPublishedAt(item)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(darkBackground))
        var pendingNavigation: Pair<AnnouncementsClient.Announcement, Int>? = null

        val reader = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(12), dp(18), dp(14))
            setBackgroundColor(darkBackground)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val backButton = TextView(this).apply {
            text = "‹ بازگشت"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(9), dp(9), dp(9), dp(9))
            contentDescription = "بازگشت به فهرست اعلان‌ها"
            background = roundedBg(Color.parseColor("#1B253B"), 11, Color.parseColor("#334155"))
            setOnClickListener { dialog.dismiss() }
        }
        header.addView(backButton)
        header.addView(TextView(this).apply {
            text = "MH VPN"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val readerNavigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val previousButton = TextView(this).apply {
            text = "‹ قبلی"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "رفتن به اعلان قبلی"
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(5), dp(7), dp(5), dp(7))
            background = roundedBg(Color.parseColor("#1B253B"), 9, Color.parseColor("#334155"))
        }
        val nextButton = TextView(this).apply {
            text = "بعدی ›"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "رفتن به اعلان بعدی"
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(5), dp(7), dp(5), dp(7))
            background = roundedBg(Color.parseColor("#1B253B"), 9, Color.parseColor("#334155"))
        }
        fun updateReaderNavigation() {
            val hasNavigation = navigationItems.size > 1 && currentIndex in navigationItems.indices
            readerNavigation.visibility = if (hasNavigation) View.VISIBLE else View.GONE
            previousButton.isEnabled = hasNavigation && currentIndex > 0
            nextButton.isEnabled = hasNavigation && currentIndex < navigationItems.lastIndex
            previousButton.alpha = if (previousButton.isEnabled) 1f else 0.45f
            nextButton.alpha = if (nextButton.isEnabled) 1f else 0.45f
        }
        previousButton.setOnClickListener {
            val previousIndex = currentIndex - 1
            if (previousIndex >= 0) {
                pendingNavigation = navigationItems[previousIndex] to previousIndex
                dialog.dismiss()
            }
        }
        nextButton.setOnClickListener {
            val nextIndex = currentIndex + 1
            if (nextIndex < navigationItems.size) {
                pendingNavigation = navigationItems[nextIndex] to nextIndex
                dialog.dismiss()
            }
        }
        readerNavigation.addView(previousButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(36)
        ).apply { marginEnd = dp(4) })
        readerNavigation.addView(nextButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            dp(36)
        ))
        header.addView(readerNavigation)
        updateReaderNavigation()
        reader.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(22) })

        reader.addView(TextView(this).apply {
            text = item.title
            textSize = 24f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        if (date.isNotBlank()) {
            reader.addView(TextView(this).apply {
                text = "تاریخ و زمان انتشار: $date"
                textSize = 12f
                setTextColor(Color.parseColor("#94A3B8"))
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }

        if (announcementsStale) {
            reader.addView(TextView(this).apply {
                text = "این اعلان از داده‌های ذخیره‌شده است و ممکن است قدیمی باشد."
                textSize = 11.5f
                setTextColor(Color.parseColor("#FBBF24"))
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = roundedBg(Color.parseColor("#292417"), 10, Color.parseColor("#665321"))
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) })
        }

        val readerPreferences = getSharedPreferences(ANNOUNCEMENT_PREFERENCES, Context.MODE_PRIVATE)
        var readerTextSizeSp = readerPreferences.getFloat(
            KEY_ANNOUNCEMENT_READER_TEXT_SIZE,
            READER_TEXT_SIZE_DEFAULT_SP
        ).coerceIn(READER_TEXT_SIZE_MIN_SP, READER_TEXT_SIZE_MAX_SP)
        val messageView = TextView(this).apply {
            text = item.body
            textSize = readerTextSizeSp
            setTextColor(Color.parseColor("#D8E0EE"))
            setLineSpacing(dp(5).toFloat(), 1f)
            setPadding(dp(2), dp(4), dp(2), dp(12))
        }
        val textSizeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val textSizeLabel = TextView(this).apply {
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val smallerTextButton = TextView(this).apply {
            text = "A−"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "کوچک‌تر کردن متن اعلان"
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBg(Color.parseColor("#1B253B"), 10, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(38)).apply { marginStart = dp(6) }
        }
        val largerTextButton = TextView(this).apply {
            text = "A+"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "بزرگ‌تر کردن متن اعلان"
            setTextColor(Color.parseColor("#CBD5E1"))
            background = roundedBg(Color.parseColor("#1B253B"), 10, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(38))
        }
        textSizeRow.addView(textSizeLabel)
        textSizeRow.addView(smallerTextButton)
        textSizeRow.addView(largerTextButton)
        fun updateReaderTextSizeControls() {
            messageView.textSize = readerTextSizeSp
            textSizeLabel.text = "اندازه متن • ${readerTextSizeSp.toInt()}"
            smallerTextButton.isEnabled = readerTextSizeSp > READER_TEXT_SIZE_MIN_SP
            largerTextButton.isEnabled = readerTextSizeSp < READER_TEXT_SIZE_MAX_SP
            smallerTextButton.alpha = if (smallerTextButton.isEnabled) 1f else 0.45f
            largerTextButton.alpha = if (largerTextButton.isEnabled) 1f else 0.45f
        }
        smallerTextButton.setOnClickListener {
            readerTextSizeSp = (readerTextSizeSp - READER_TEXT_SIZE_STEP_SP)
                .coerceAtLeast(READER_TEXT_SIZE_MIN_SP)
            readerPreferences.edit().putFloat(KEY_ANNOUNCEMENT_READER_TEXT_SIZE, readerTextSizeSp).apply()
            updateReaderTextSizeControls()
        }
        largerTextButton.setOnClickListener {
            readerTextSizeSp = (readerTextSizeSp + READER_TEXT_SIZE_STEP_SP)
                .coerceAtMost(READER_TEXT_SIZE_MAX_SP)
            readerPreferences.edit().putFloat(KEY_ANNOUNCEMENT_READER_TEXT_SIZE, readerTextSizeSp).apply()
            updateReaderTextSizeControls()
        }
        updateReaderTextSizeControls()
        reader.addView(textSizeRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(4); bottomMargin = dp(6) })
        val readerProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            isIndeterminate = false
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#8B7CF6"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#27344D"))
            contentDescription = "پیشرفت خواندن اعلان"
        }
        reader.addView(readerProgress, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(4)
        ).apply { bottomMargin = dp(7) })
        val messageScroll = ScrollView(this).apply {
            isFillViewport = true
            addView(messageView, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        fun updateReaderProgress() {
            val scrollRange = (messageView.height - messageScroll.height).coerceAtLeast(0)
            val progress = if (scrollRange == 0) {
                readerProgress.max
            } else {
                (messageScroll.scrollY.toFloat() / scrollRange * readerProgress.max)
                    .toInt()
                    .coerceIn(0, readerProgress.max)
            }
            readerProgress.progress = progress
            readerProgress.contentDescription = "پیشرفت خواندن اعلان: ${progress * 100 / readerProgress.max}٪"
        }
        messageScroll.setOnScrollChangeListener { _, _, _, _, _ -> updateReaderProgress() }
        messageScroll.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateReaderProgress() }
        messageView.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateReaderProgress() }
        reader.addView(messageScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        var isSaved = item.id in AnnouncementsClient.savedIds(this)
        fun makeActionButton(label: String, description: String, action: () -> Unit) =
            TextView(this).apply {
                text = label
                contentDescription = description
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#CBD5E1"))
                setPadding(dp(3), dp(8), dp(3), dp(8))
                background = roundedBg(Color.parseColor("#1B253B"), 11, Color.parseColor("#334155"))
                setOnClickListener { action() }
            }
        val actionRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val savedButton = makeActionButton("☆ ذخیره", "ذخیره یا حذف اعلان از ذخیره‌ها") {}
        val reminderButton = makeActionButton("⏰ تنظیم یادآوری", "تنظیم یادآوری برای اعلان ذخیره‌شده") {}
        fun updateReminderAction() {
            reminderButton.visibility = if (isSaved) View.VISIBLE else View.GONE
            val reminder = if (isSaved) AnnouncementReminderManager.reminder(this, item.id) else null
            if (reminder == null) {
                reminderButton.text = "⏰ تنظیم یادآوری"
                reminderButton.contentDescription = "تنظیم یادآوری برای اعلان ذخیره‌شده"
            } else {
                val time = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm", Locale.getDefault())
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(reminder.triggerAtMillis))
                reminderButton.text = "⏰ تغییر یادآوری • $time"
                reminderButton.contentDescription = "یادآوری تنظیم‌شده برای $time؛ برای تغییر لمس کنید"
            }
        }
        fun chooseReminderDate() {
            if (!isSaved) return
            val existingReminder = AnnouncementReminderManager.reminder(this, item.id)
            val initialTime = existingReminder?.triggerAtMillis
                ?.takeIf { it > System.currentTimeMillis() }
                ?: System.currentTimeMillis()
            val initialCalendar = Calendar.getInstance().apply { timeInMillis = initialTime }
            val minDate = Calendar.getInstance().apply {
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis
            DatePickerDialog(
                this,
                { _, year, month, dayOfMonth ->
                    val timeCalendar = existingReminder?.let {
                        Calendar.getInstance().apply { timeInMillis = it.triggerAtMillis }
                    } ?: Calendar.getInstance()
                    TimePickerDialog(
                        this,
                        { _, hourOfDay, minute ->
                            val triggerAtMillis = Calendar.getInstance().apply {
                                set(year, month, dayOfMonth, hourOfDay, minute, 0)
                                set(Calendar.MILLISECOND, 0)
                            }.timeInMillis
                            if (triggerAtMillis <= System.currentTimeMillis()) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "زمان یادآوری باید در آینده باشد.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else if (AnnouncementReminderManager.schedule(this@MainActivity, item, triggerAtMillis)) {
                                updateReminderAction()
                                Toast.makeText(
                                    this@MainActivity,
                                    "یادآوری اعلان تنظیم شد.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                Toast.makeText(
                                    this@MainActivity,
                                    "تنظیم یادآوری ممکن نشد.",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        },
                        timeCalendar.get(Calendar.HOUR_OF_DAY),
                        timeCalendar.get(Calendar.MINUTE),
                        android.text.format.DateFormat.is24HourFormat(this)
                    ).show()
                },
                initialCalendar.get(Calendar.YEAR),
                initialCalendar.get(Calendar.MONTH),
                initialCalendar.get(Calendar.DAY_OF_MONTH)
            ).apply {
                datePicker.minDate = minDate
            }.show()
        }
        reminderButton.setOnClickListener { chooseReminderDate() }
        fun updateSavedAction() {
            savedButton.text = if (isSaved) "★ ذخیره‌شده" else "☆ ذخیره"
            savedButton.setTextColor(
                if (isSaved) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
            )
            savedButton.background = roundedBg(
                if (isSaved) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                11,
                if (isSaved) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
            )
        }
        savedButton.setOnClickListener {
            isSaved = AnnouncementsClient.toggleSaved(this, item)
            if (!isSaved) AnnouncementReminderManager.cancel(this, item.id)
            Toast.makeText(
                this,
                if (isSaved) "اعلان برای بعد ذخیره شد." else "اعلان از ذخیره‌ها حذف شد.",
                Toast.LENGTH_SHORT
            ).show()
            updateSavedAction()
            updateReminderAction()
        }
        fun addActionButton(button: TextView) {
            actionRow.addView(button, LinearLayout.LayoutParams(0, dp(44), 1f).apply {
                marginStart = dp(5)
            })
        }
        updateSavedAction()
        updateReminderAction()
        addActionButton(savedButton)
        addActionButton(makeActionButton("○ نخوانده", "علامت‌گذاری به‌عنوان خوانده‌نشده") {
            AnnouncementsClient.markUnread(this@MainActivity, item.id)
            Toast.makeText(this@MainActivity, "اعلان به‌عنوان خوانده‌نشده علامت خورد.", Toast.LENGTH_SHORT).show()
        })
        addActionButton(makeActionButton("کپی", "کپی متن اعلان") {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText("MH VPN announcement", "${item.title}\n\n${item.body}")
            )
            Toast.makeText(this@MainActivity, "متن اعلان کپی شد.", Toast.LENGTH_SHORT).show()
        })
        addActionButton(makeActionButton("اشتراک‌گذاری", "اشتراک‌گذاری اعلان") {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, item.title)
                putExtra(Intent.EXTRA_TEXT, "${item.title}\n\n${item.body}")
            }
            startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری اعلان"))
        })
        reader.addView(actionRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })
        reader.addView(reminderButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(44)
        ).apply { topMargin = dp(8) })

        dialog.setContentView(reader)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)
        dialog.setOnDismissListener {
            updateAnnouncementsBadge()
            val next = pendingNavigation
            pendingNavigation = null
            if (next != null && onNavigate != null) {
                onNavigate.invoke(next.first, next.second)
            } else {
                onClosed?.invoke()
            }
        }
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(darkBackground))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.window?.statusBarColor = darkBackground
        dialog.window?.navigationBarColor = darkBackground
        linkifyHttpUrls(messageView)
    }

    private fun linkifyHttpUrls(textView: TextView) {
        val text = textView.text
        val linkedText = SpannableString(text)
        Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE).findAll(text).forEach { match ->
            val url = match.value.trimEnd('.', ',', '!', '?', ';', ':')
            if (url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)) {
                val start = match.range.first
                linkedText.setSpan(URLSpan(url), start, start + url.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        textView.text = linkedText
        textView.movementMethod = LinkMovementMethod.getInstance()
        textView.linksClickable = true
    }

    private fun refreshLogBox() {
        val text = if (MhVpnService.logLines.isEmpty()) "آماده شروع اتصال..."
        else MhVpnService.logLines.takeLast(40).joinToString("\n")
        tvLogBox.text = text
        logScrollView.post { logScrollView.fullScroll(View.FOCUS_DOWN) }
    }

    private fun updateConnectRingColor(color: Int) {
        (btnConnectOuter.background as? GradientDrawable)?.setStroke(dp(4), color)
    }

    private fun startPulseAnimation(color: Int) {
        (pulseRingView.background as? GradientDrawable)?.setStroke(dp(3), color)
        if (pulseAnimator?.isRunning == true) return
        val sx = ObjectAnimator.ofFloat(pulseRingView, "scaleX", 0.94f, 1.09f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1100
        }
        val sy = ObjectAnimator.ofFloat(pulseRingView, "scaleY", 0.94f, 1.09f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1100
        }
        val al = ObjectAnimator.ofFloat(pulseRingView, "alpha", 0.75f, 0.15f).apply {
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            duration = 1100
        }
        pulseAnimator = AnimatorSet().apply {
            playTogether(sx, sy, al)
            start()
        }
    }

    private fun stopPulseAnimation() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        pulseRingView.scaleX = 1f
        pulseRingView.scaleY = 1f
        pulseRingView.alpha = 0.35f
    }

    private fun showTelegramJoinPopup() {
        if (isFinishing || isDestroyed) return
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = roundedBg(Color.parseColor("#1D1236"), 26, Color.parseColor("#4C3A85"), 1)
            clipToOutline = true
        }

        val topBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(110)
            )
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#6D5CE7"), Color.parseColor("#A29BFE"))
            ).apply {
                cornerRadii = floatArrayOf(
                    dp(26).toFloat(), dp(26).toFloat(),
                    dp(26).toFloat(), dp(26).toFloat(),
                    0f, 0f, 0f, 0f
                )
            }
            addView(TextView(this@MainActivity).apply {
                text = "✈️"
                textSize = 44f
                gravity = Gravity.CENTER
            })
        }
        card.addView(topBanner)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }

        body.addView(TextView(this).apply {
            text = "اتصال با موفقیت برقرار شد 🎉"
            textSize = 18.5f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        })

        body.addView(TextView(this).apply {
            text = "برای دریافت آخرین آپدیت‌ها و سرورهای پرسرعت، عضو کانال تلگرام MH VPN شوید 💜"
            textSize = 13.8f
            setTextColor(Color.parseColor("#D8D0F0"))
            gravity = Gravity.CENTER
            setLineSpacing(dp(4).toFloat(), 1f)
            setPadding(0, 0, 0, dp(20))
        })

        val btnJoin = TextView(this).apply {
            text = "عضویت در کانال تلگرام"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(13), dp(20), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#7C69EF"), Color.parseColor("#9B8AFB"))
            ).apply { cornerRadius = dp(26).toFloat() }
            setOnClickListener {
                dialog.dismiss()
                openUrl(TELEGRAM_URL)
            }
        }
        body.addView(btnJoin)

        body.addView(TextView(this).apply {
            text = "بستن"
            textSize = 14f
            setTextColor(Color.parseColor("#A59BC4"))
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(8), dp(20), dp(4))
            setOnClickListener { dialog.dismiss() }
        })

        card.addView(body)
        dialog.setContentView(card)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.86).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)

        card.alpha = 0f
        card.translationY = -dp(36).toFloat()
        dialog.show()
        card.animate().alpha(1f).translationY(0f).setDuration(300).setInterpolator(OvershootInterpolator(0.9f)).start()
    }

    private fun showAnimatedEngineSelectorDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val currentMode = NetworkSmartAnalyzer.getSavedEngineMode(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(20), dp(18), dp(18))
            background = roundedBg(Color.parseColor("#131B2E"), 24, Color.parseColor("#334155"))
        }

        root.addView(TextView(this).apply {
            text = "🚀 انتخاب موتور اتصال"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        })

        val engines = listOf(
            Triple(5, "🦊 Firefox VPN", "تونل اختصاصی موزیلا • نیاز به ورود به حساب Firefox"),
            Triple(TunnelBearEngine.MODE, "🐻 OpenVPN سازگار", "اتصال غیررسمی با حساب TunnelBear • ۱۲ میزبان • ابتدا هشدار امنیتی را بخوانید"),
            Triple(WarpWireGuardEngine.MODE, "🌐 WARP over WireGuard", "ثبت دستگاه کلودفلر • اسکن و آزمون خودکار IPهای تمیز"),
            Triple(6, "⚡ Aether (WARP واقعی)", "هسته مستقل و مستقیم کلودفلر با عبور از DPI (بدون سرور شلوغ عمومی)"),
            Triple(0, "Psiphon", "پایدار و همه‌کاره برای استفاده روزمره، وب‌گردی و اینستاگرام"),
            Triple(4, "WARP", "سرعت دانلود بالا و پینگ مناسب برای بازی‌های آنلاین"),
            Triple(1, "Argo", "ضد‌فیلتر پیشرفته برای عبور از محدودیت‌های شدید اپراتورها"),
            Triple(2, "Lantern", "مناسب زمان اختلال شدید شبکه و کندی اینترنت بین‌الملل")
        )

        for ((idx, item) in engines.withIndex()) {
            val (modeId, title, desc) = item
            val selected = (modeId == currentMode)
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedBg(
                    if (selected) Color.parseColor("#241C47") else Color.parseColor("#1B253B"),
                    16,
                    if (selected) Color.parseColor("#8B5CF6") else Color.parseColor("#2E3B55"),
                    if (selected) 2 else 1
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9) }

                addView(TextView(this@MainActivity).apply {
                    text = if (selected) "$title  ✓" else title
                    textSize = 15f
                    setTextColor(if (selected) Color.parseColor("#C4B5FD") else Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                })
                addView(TextView(this@MainActivity).apply {
                    text = desc
                    textSize = 11.5f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(3), 0, 0)
                })

                setOnClickListener {
                    NetworkSmartAnalyzer.setSavedEngineMode(this@MainActivity, modeId)
                    refreshUiState()
                    dialog.dismiss()
                    Toast.makeText(this@MainActivity, "موتور به «$title» تغییر کرد", Toast.LENGTH_SHORT).show()
                }
            }
            card.alpha = 0f
            card.translationY = -dp(20).toFloat()
            root.addView(card)
            card.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay((idx * 40).toLong())
                .setDuration(220)
                .setInterpolator(DecelerateInterpolator())
                .start()
        }

        root.addView(TextView(this).apply {
            text = "⚙️ DNSTT در بخش تنظیمات"
            textSize = 12.2f
            setTextColor(Color.parseColor("#38BDF8"))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(10), dp(10), dp(10))
            background = roundedBg(Color.parseColor("#0F2438"), 12, Color.parseColor("#1E3A5F"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4); bottomMargin = dp(8) }
            setOnClickListener {
                dialog.dismiss()
                showModernSettingsDialog()
            }
        })

        root.addView(TextView(this).apply {
            text = "بستن"
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(2))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        root.translationY = -dp(40).toFloat()
        root.alpha = 0f
        dialog.show()
        root.animate().translationY(0f).alpha(1f).setDuration(240).setInterpolator(DecelerateInterpolator()).start()
    }

    private fun showWarpCleanIpScanner() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }
        val status = TextView(this).apply {
            text = "اسکن TCP/TLS روی پورت ۴۴۳؛ دسترسی WireGuard/UDP هنگام اتصال جداگانه بررسی می‌شود."
            textSize = 12f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(0, 0, 0, dp(10))
        }
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 120
            visibility = View.GONE
        }
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scanButton = TextView(this).apply {
            text = "شروع اسکن IP تمیز"
            textSize = 13.5f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = roundedBg(Color.parseColor("#075985"), 12, Color.parseColor("#0284C7"))
        }
        root.addView(status)
        root.addView(progress, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(5)))
        root.addView(results)
        root.addView(scanButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        val dialog = AlertDialog.Builder(this)
            .setTitle("WARP WireGuard • IP تمیز")
            .setView(root)
            .setNegativeButton("بستن", null)
            .create()

        val clearIp = TextView(this).apply {
            text = "پاک‌کردن انتخاب و استفاده از endpoint اصلی"
            textSize = 12f
            setTextColor(Color.parseColor("#93C5FD"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setOnClickListener {
                WarpWireGuardEngine.clearCleanIp(this@MainActivity)
                refreshUiState()
                dialog.dismiss()
            }
        }

        fun renderResults(items: List<CleanIpResult>) {
            results.removeAllViews()
            items.forEach { item ->
                val row = TextView(this).apply {
                    val selected = WarpWireGuardEngine.cleanIp(this@MainActivity) == item.ip
                    text = "${if (selected) "✓ " else ""}${item.ip}  •  ${item.pingMs} ms"
                    textSize = 13f
                    setTextColor(if (selected) Color.parseColor("#34D399") else Color.parseColor("#E2E8F0"))
                    setPadding(dp(10), dp(9), dp(10), dp(9))
                    background = roundedBg(Color.parseColor("#1B253B"), 10)
                    setOnClickListener {
                        if (WarpWireGuardEngine.setCleanIp(this@MainActivity, item.ip)) {
                            refreshUiState()
                            Toast.makeText(this@MainActivity, "IP انتخاب شد؛ اتصال بعدی آن را روی WireGuard می‌آزماید.", Toast.LENGTH_LONG).show()
                            dialog.dismiss()
                        }
                    }
                }
                results.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(5)
                })
            }
            results.addView(clearIp)
        }

        renderResults(emptyList())
        scanButton.setOnClickListener {
            scanButton.isEnabled = false
            scanButton.text = "در حال اسکن..."
            progress.visibility = View.VISIBLE
            progress.progress = 0
            bgExecutor.execute {
                val found = runCatching {
                    runBlocking {
                        CleanIpScanner.scanMassiveTop10(totalToScan = 120) { scanned, total, foundCount, top ->
                            if (dialog.isShowing) {
                                status.text = "اسکن $scanned از $total • پاسخ‌های قابل‌دسترسی: $foundCount"
                                progress.max = total
                                progress.progress = scanned
                                renderResults(top)
                            }
                        }
                    }
                }.getOrDefault(emptyList())
                if (dialog.isShowing) {
                    WarpWireGuardEngine.setCleanIpCandidates(this@MainActivity, found.map { it.ip })
                }
                mainHandler.post {
                    if (isFinishing || isDestroyed || !dialog.isShowing) return@post
                    progress.visibility = View.GONE
                    scanButton.isEnabled = true
                    scanButton.text = "اسکن دوباره"
                    status.text = if (found.isEmpty()) "IP پاسخ‌گو پیدا نشد. شبکه را بررسی کنید یا از endpoint اصلی استفاده کنید."
                    else "IPهای برتر ذخیره شدند؛ اتصال واقعی WireGuard تا ۳ IP را می‌آزماید و سپس endpoint اصلی را امتحان می‌کند."
                    renderResults(found)
                }
            }
        }
        dialog.setOnDismissListener { CleanIpScanner.stopScan() }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun showModernSettingsDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(20), dp(18), dp(18))
            background = roundedBg(Color.parseColor("#131B2E"), 24, Color.parseColor("#334155"))
        }

        root.addView(TextView(this).apply {
            text = "⚙️ تنظیمات و موتورهای اختصاصی"
            textSize = 17.5f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        })

        val fxLoggedIn = FirefoxVpnEngine.isLoggedIn(this)
        val fxEmail = FirefoxVpnEngine.getSavedEmail(this)
        val fxCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = roundedBg(Color.parseColor("#1F1A24"), 18, Color.parseColor("#EA580C"), 1)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }

            addView(TextView(this@MainActivity).apply {
                text = "🦊 Firefox VPN (موزیلا)"
                textSize = 15f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(this@MainActivity).apply {
                text = if (fxLoggedIn) "🟢 وارد شده: ${fxEmail.ifBlank { "حساب فعال" }}" else "تونل اختصاصی موزیلا • ورود مستقیم با مرورگر درون برنامه"
                textSize = 11.8f
                setTextColor(if (fxLoggedIn) Color.parseColor("#34D399") else Color.parseColor("#CBD5E1"))
                setPadding(0, dp(4), 0, dp(10))
            })

            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(this@MainActivity).apply {
                text = if (fxLoggedIn) "مدیریت حساب" else "ورود به حساب"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = roundedBg(Color.parseColor("#33293D"), 12)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    showFirefoxAccountDialog()
                }
            })
            row.addView(TextView(this@MainActivity).apply {
                text = "اتصال با Firefox"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = roundedBg(Color.parseColor("#EA580C"), 12)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    dialog.dismiss()
                    NetworkSmartAnalyzer.setSavedEngineMode(this@MainActivity, 5)
                    refreshUiState()
                    if (MhVpnService.currentState != MhVpnService.STATE_DISCONNECTED) {
                        sendServiceAction(MhVpnService.ACTION_DISCONNECT)
                    }
                    startConnectFlow()
                }
            })
            addView(row)
        }
        root.addView(fxCard)

        val dnsttCfg = FreeOfficialCores.getDnsttConfig(this)
        val dnsttReady = dnsttCfg.domain.isNotBlank() && dnsttCfg.publicKey.isNotBlank()
        val dnsttCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = roundedBg(Color.parseColor("#162235"), 18, Color.parseColor("#0284C7"), 1)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }

            addView(TextView(this@MainActivity).apply {
                text = "📡 DNSTT (اضطراری اینترنت ملی)"
                textSize = 15f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
            })
            addView(TextView(this@MainActivity).apply {
                text = if (dnsttReady) "🟢 دامنه تنظیم شده: ${dnsttCfg.domain}" else "مخصوص شرایط قطعی اینترنت بین‌الملل • نیاز به دامنه و کلید"
                textSize = 11.8f
                setTextColor(if (dnsttReady) Color.parseColor("#38BDF8") else Color.parseColor("#CBD5E1"))
                setPadding(0, dp(4), 0, dp(10))
            })

            val row = LinearLayout(this@MainActivity).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(TextView(this@MainActivity).apply {
                text = "تنظیمات سرور"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = roundedBg(Color.parseColor("#1E324F"), 12)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    showDnsttSettingsDialog()
                }
            })
            row.addView(TextView(this@MainActivity).apply {
                text = "اتصال با DNSTT"
                textSize = 12.5f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(9), dp(10), dp(9))
                background = roundedBg(Color.parseColor("#0284C7"), 12)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener {
                    dialog.dismiss()
                    NetworkSmartAnalyzer.setSavedEngineMode(this@MainActivity, 3)
                    refreshUiState()
                    if (MhVpnService.currentState != MhVpnService.STATE_DISCONNECTED) {
                        sendServiceAction(MhVpnService.ACTION_DISCONNECT)
                    }
                    startConnectFlow()
                }
            })
            addView(row)
        }
        root.addView(dnsttCard)

        fun addNetSettingBtn(label: String, onClick: () -> Unit) {
            root.addView(TextView(this).apply {
                text = label
                textSize = 13.5f
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedBg(Color.parseColor("#1B253B"), 14, Color.parseColor("#2E3B55"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { onClick() }
            })
        }

        addNetSettingBtn("🌐 تغییر DNS (فعلی: ${NetworkSmartAnalyzer.getCustomDns(this)})") {
            val dnsList = arrayOf("1.1.1.1", "8.8.8.8", "9.9.9.9", "94.140.14.14")
            AlertDialog.Builder(this)
                .setTitle("انتخاب DNS اختصاصی")
                .setItems(dnsList) { _, i ->
                    NetworkSmartAnalyzer.setCustomDns(this, dnsList[i])
                    dialog.dismiss()
                    showModernSettingsDialog()
                    Toast.makeText(this, "DNS روی ${dnsList[i]} تنظیم شد", Toast.LENGTH_SHORT).show()
                }.show()
        }

        addNetSettingBtn("🛡 ضد‌اختلال Psiphon (فعلی: ${fragLabel(NetworkSmartAnalyzer.getXrayFragmentMode(this))})") {
            val opts = arrayOf("خاموش (مستقیم پرسرعت - پیشنهادی)", "استاندارد", "شدید")
            AlertDialog.Builder(this)
                .setTitle("ضد‌اختلال Psiphon")
                .setItems(opts) { _, i ->
                    NetworkSmartAnalyzer.setXrayFragmentMode(this, i)
                    dialog.dismiss()
                    showModernSettingsDialog()
                    Toast.makeText(this, "ذخیره شد ✓", Toast.LENGTH_SHORT).show()
                }.show()
        }

        addNetSettingBtn("🛡 ضد‌اختلال Lantern (فعلی: ${fragLabel(NetworkSmartAnalyzer.getLanternFragmentMode(this))})") {
            val opts = arrayOf("خاموش", "استاندارد", "شدید")
            AlertDialog.Builder(this)
                .setTitle("ضد‌اختلال Lantern")
                .setItems(opts) { _, i ->
                    NetworkSmartAnalyzer.setLanternFragmentMode(this, i)
                    dialog.dismiss()
                    showModernSettingsDialog()
                    Toast.makeText(this, "ذخیره شد ✓", Toast.LENGTH_SHORT).show()
                }.show()
        }

        root.addView(TextView(this).apply {
            text = "بستن"
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(2))
            setOnClickListener { dialog.dismiss() }
        })

        scroll.addView(root)
        dialog.setContentView(scroll)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun promptCoreStepAnswerBlocking(state: FirefoxVpnEngine.CoreSignInState): String? {
        val resultRef = AtomicReference<String?>(null)
        val latch = CountDownLatch(1)
        mainHandler.post {
            if (isFinishing || isDestroyed) {
                latch.countDown()
                return@post
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(20), dp(14), dp(20), dp(8))
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }

            val title: String
            val prompt: String
            val hintText: String
            val numeric: Boolean

            when {
                state.needsCaptcha -> {
                    title = "تایید امنیتی موزیلا (کپچا)"
                    prompt = "حروف داخل تصویر را وارد کنید:"
                    hintText = "کد کپچا"
                    numeric = false
                }
                state.needsTotp -> {
                    title = "کد برنامه Authenticator"
                    prompt = "کد ۶ رقمی برنامه Authenticator را وارد کنید:"
                    hintText = "کد ۶ رقمی"
                    numeric = true
                }
                state.needsUnblock -> {
                    title = "کد رفع مسدودی موزیلا"
                    prompt = "کد Unblock ارسال‌شده به ایمیل ${state.email} را وارد کنید:"
                    hintText = "کد ۸ کاراکتری"
                    numeric = false
                }
                else -> {
                    title = "کد تایید ایمیل موزیلا"
                    prompt = "کد تایید ارسال‌شده به ایمیل ${state.email} را وارد کنید:"
                    hintText = "کد ۶ رقمی"
                    numeric = true
                }
            }

            box.addView(TextView(this).apply {
                text = prompt
                textSize = 13f
                setPadding(0, 0, 0, dp(10))
            })

            if (state.needsCaptcha && state.captcha.isNotBlank()) {
                val b64 = state.captcha.substringAfter("base64,", "")
                val bmp = runCatching {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                }.getOrNull()
                if (bmp != null) {
                    box.addView(ImageView(this).apply {
                        setImageBitmap(bmp)
                        adjustViewBounds = true
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(95)
                        ).apply { bottomMargin = dp(12) }
                    })
                }
            }

            val etAns = EditText(this).apply {
                hint = hintText
                inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            }
            box.addView(etAns)

            AlertDialog.Builder(this)
                .setTitle(title)
                .setView(box)
                .setCancelable(false)
                .setPositiveButton("ارسال") { _, _ ->
                    val raw = etAns.text.toString().trim()
                    val cleaned = if (numeric) FirefoxVpnEngine.normalizeCode(raw) else raw
                    resultRef.set(cleaned.ifBlank { null })
                    latch.countDown()
                }
                .setNegativeButton("انصراف") { _, _ ->
                    resultRef.set(null)
                    latch.countDown()
                }
                .show()
        }
        runCatching { latch.await(3, TimeUnit.MINUTES) }
        return resultRef.get()
    }

    private fun setWebViewProxySafe(address: String?, onDone: () -> Unit) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE)) {
            onDone()
            return
        }
        val mainExec = Executor { mainHandler.post(it) }
        val proxies = ProxyController.getInstance()
        runCatching {
            if (address.isNullOrBlank()) {
                proxies.clearProxyOverride(mainExec, Runnable { onDone() })
            } else {
                proxies.setProxyOverride(
                    ProxyConfig.Builder().addProxyRule(address).build(),
                    mainExec,
                    Runnable { onDone() }
                )
            }
        }.onFailure { onDone() }
    }

    // ===================== ورود با مرورگر از طریق هسته رسمی Arman VPN (ضد خطای ۴۰۶) =====================
    @SuppressLint("SetJavaScriptEnabled")
    private fun showFirefoxBrowserSignInDialog(prefillEmail: String = "") {
        val dialog = Dialog(this, android.R.style.Theme_DeviceDefault_NoActionBar_Fullscreen)
        val closed = AtomicBoolean(false)
        val capturedToken = AtomicReference<String?>(null)
        val activeSignInId = AtomicReference<String?>(null)
        val proxySet = AtomicBoolean(false)
        val tokenRegex = Regex("^[0-9a-f]{64}$")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0B0F1A"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(Color.parseColor("#131B2E"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val tvTitle = TextView(this).apply {
            text = "🦊 ورود با مرورگر موزیلا"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = TextView(this).apply {
            text = "بستن ✕"
            textSize = 13f
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(dp(12), dp(6), dp(12), dp(6))
            background = roundedBg(Color.parseColor("#3B151B"), 10)
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(tvTitle)
        topBar.addView(btnClose)
        root.addView(topBar)

        val tvBanner = TextView(this).apply {
            text = "⏳ در حال آماده‌سازی پروکسی امن ورود موزیلا..."
            textSize = 12f
            setTextColor(Color.parseColor("#FDE68A"))
            setBackgroundColor(Color.parseColor("#1E293B"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
        }
        root.addView(tvBanner)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4))
        }
        root.addView(progress)

        val webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        fun sendReply(id: String, msgId: Any?, command: String, dataJson: String) {
            val idJs = JSONObject.quote(id)
            val msgIdJs = when (msgId) {
                null, JSONObject.NULL -> "null"
                is Number, is Boolean -> msgId.toString()
                else -> JSONObject.quote(msgId.toString())
            }
            val cmdJs = JSONObject.quote(command)
            val js = "window.__armanReply($idJs, $msgIdJs, $cmdJs, $dataJson);"
            mainHandler.post {
                if (!closed.get()) webView.evaluateJavascript(js, null)
            }
        }

        fun followBrowserSessionInCore(email: String, sessionToken: String) {
            mainHandler.post {
                tvBanner.setTextColor(Color.parseColor("#34D399"))
                tvBanner.text = "⏳ نشست دریافت شد! در حال ثبت نهایی در هسته (اگر کد تایید خواست همینجا وارد کنید)..."
                progress.visibility = View.VISIBLE
            }
            bgExecutor.execute {
                val prevId = activeSignInId.getAndSet(null)
                if (!prevId.isNullOrBlank()) FirefoxVpnEngine.cancelSignIn(this@MainActivity, prevId)

                val startRes = FirefoxVpnEngine.startBrowserSignIn(this@MainActivity, email, sessionToken)
                if (startRes.isFailure) {
                    val err = startRes.exceptionOrNull()?.message ?: "خطا در ارسال نشست به هسته"
                    mainHandler.post {
                        if (!closed.get()) {
                            tvBanner.setTextColor(Color.parseColor("#FCA5A5"))
                            tvBanner.text = "✕ $err"
                            progress.visibility = View.GONE
                        }
                    }
                    return@execute
                }

                var state = startRes.getOrThrow()
                activeSignInId.set(state.id)
                var lastAnsweredStep = ""

                val deadline = System.currentTimeMillis() + 180_000L
                while (!closed.get() && activeSignInId.get() == state.id && System.currentTimeMillis() < deadline) {
                    if (state.isDone) {
                        activeSignInId.set(null)
                        FirefoxVpnEngine.syncAccountFromCore(this@MainActivity, state.email.ifBlank { email })
                        mainHandler.post {
                            if (closed.get()) return@post
                            NetworkSmartAnalyzer.setSavedEngineMode(this@MainActivity, 5)
                            refreshUiState()
                            dialog.dismiss()
                            Toast.makeText(this@MainActivity, "ورود به حساب موزیلا با موفقیت انجام شد ✓", Toast.LENGTH_LONG).show()
                        }
                        return@execute
                    }
                    if (state.isFailed) {
                        activeSignInId.set(null)
                        val errMsg = state.error.ifBlank { state.message.ifBlank { "ورود ناموفق بود." } }
                        mainHandler.post {
                            if (!closed.get()) {
                                tvBanner.setTextColor(Color.parseColor("#FCA5A5"))
                                tvBanner.text = "✕ $errMsg"
                                progress.visibility = View.GONE
                            }
                        }
                        return@execute
                    }
                    if (state.needsCaptcha && state.step != lastAnsweredStep) {
                        lastAnsweredStep = state.step
                        val ans = promptCoreStepAnswerBlocking(state)
                        if (ans.isNullOrBlank()) {
                            FirefoxVpnEngine.cancelSignIn(this@MainActivity, state.id)
                            return@execute
                        }
                        val next = FirefoxVpnEngine.answerSignIn(this@MainActivity, state.id, ans)
                        if (next.isSuccess) {
                            state = next.getOrThrow()
                            continue
                        }
                    }

                    try { Thread.sleep(1000) } catch (_: InterruptedException) { return@execute }
                    val polled = FirefoxVpnEngine.getSignInState(this@MainActivity, state.id)
                    if (polled.isSuccess) {
                        state = polled.getOrThrow()
                    }
                }
            }
        }

        val bridge = object {
            @JavascriptInterface
            fun postMessage(raw: String) {
                val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
                if (obj.optString("kind") != "webchannel") return
                val detail = obj.optJSONObject("detail") ?: return
                val id = detail.optString("id", "")
                val msg = detail.optJSONObject("message") ?: return
                if (id.isBlank()) return
                val command = msg.optString("command", "")
                val messageId = if (msg.has("messageId")) msg.get("messageId") else null
                when (command) {
                    "fxaccounts:fxa_status" ->
                        sendReply(id, messageId, command, """{"capabilities":{},"signedInUser":null}""")
                    "fxaccounts:can_link_account" ->
                        sendReply(id, messageId, command, """{"ok":true}""")
                    "fxaccounts:login", "fxaccounts:oauth_login" -> {
                        val data = msg.optJSONObject("data") ?: return
                        val tok = data.optString("sessionToken").ifBlank { data.optString("token") }
                        if (!tokenRegex.matches(tok)) return
                        if (capturedToken.getAndSet(tok) == tok) return
                        val em = data.optString("email", prefillEmail)
                        followBrowserSessionInCore(em, tok)
                    }
                }
            }
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            userAgentString = FirefoxVpnEngine.BROWSER_USER_AGENT
        }
        webView.addJavascriptInterface(bridge, "MhFxaBridge")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                progress.visibility = View.VISIBLE
                view?.evaluateJavascript(FirefoxVpnEngine.WEBCHANNEL_HOOK_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                progress.visibility = View.GONE
                view?.evaluateJavascript(FirefoxVpnEngine.WEBCHANNEL_HOOK_JS, null)
            }
        }

        root.addView(webView)
        dialog.setContentView(root)
        dialog.setOnDismissListener {
            closed.set(true)
            val idToCancel = activeSignInId.getAndSet(null)
            if (proxySet.compareAndSet(true, false)) {
                setWebViewProxySafe(null) {}
            }
            bgExecutor.execute {
                if (!idToCancel.isNullOrBlank()) FirefoxVpnEngine.cancelSignIn(this@MainActivity, idToCancel)
                FirefoxVpnEngine.closeSignInProxy(this@MainActivity)
            }
            runCatching {
                webView.stopLoading()
                webView.destroy()
            }
        }
        dialog.show()

        bgExecutor.execute {
            val proxyAddr = FirefoxVpnEngine.openSignInProxy(this@MainActivity)
            mainHandler.post {
                if (closed.get()) return@post
                tvBanner.text = "ایمیل و رمز حساب موزیلا را وارد کنید؛ پس از ورود، برنامه به‌صورت خودکار متصل می‌شود."
                if (!proxyAddr.isNullOrBlank()) {
                    proxySet.set(true)
                    setWebViewProxySafe(proxyAddr) {
                        if (!closed.get()) webView.loadUrl(FirefoxVpnEngine.buildBrowserLoginUrl(prefillEmail))
                    }
                } else {
                    webView.loadUrl(FirefoxVpnEngine.buildBrowserLoginUrl(prefillEmail))
                }
            }
        }
    }

    private fun showFirefoxAccountDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(22), dp(20), dp(18))
            background = roundedBg(Color.parseColor("#131B2E"), 24, Color.parseColor("#F97316"), 1)
        }

        card.addView(TextView(this).apply {
            text = "🦊 حساب Firefox VPN (موزیلا)"
            textSize = 17.5f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        })

        if (FirefoxVpnEngine.isLoggedIn(this)) {
            val email = FirefoxVpnEngine.getSavedEmail(this).ifBlank { "حساب فعال موزیلا" }
            card.addView(TextView(this).apply {
                text = "🟢 وارد حساب موزیلا شده‌اید:\n$email"
                textSize = 13.5f
                setTextColor(Color.parseColor("#34D399"))
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(12), dp(12), dp(12))
                background = roundedBg(Color.parseColor("#102A24"), 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }
            })

            card.addView(TextView(this).apply {
                text = "اتصال با Firefox VPN"
                textSize = 14f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedBg(Color.parseColor("#EA580C"), 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    NetworkSmartAnalyzer.setSavedEngineMode(this@MainActivity, 5)
                    refreshUiState()
                    dialog.dismiss()
                    startConnectFlow()
                }
            })

            card.addView(TextView(this).apply {
                text = "خروج از حساب موزیلا"
                textSize = 13.5f
                setTextColor(Color.parseColor("#FCA5A5"))
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(10), dp(14), dp(10))
                background = roundedBg(Color.parseColor("#3B151B"), 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    FirefoxVpnEngine.logout(this@MainActivity)
                    refreshUiState()
                    dialog.dismiss()
                    Toast.makeText(this@MainActivity, "از حساب موزیلا خارج شدید.", Toast.LENGTH_SHORT).show()
                }
            })
        } else {
            card.addView(TextView(this).apply {
                text = "🌐 ورود از طریق مرورگر (پیشنهادی - بدون خطای ۴۰۶)"
                textSize = 14f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(13), dp(14), dp(13))
                background = roundedBg(Color.parseColor("#EA580C"), 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4); bottomMargin = dp(12) }
                setOnClickListener {
                    dialog.dismiss()
                    showFirefoxBrowserSignInDialog()
                }
            })

            card.addView(TextView(this).apply {
                text = "— یا ورود مستقیم از طریق هسته —"
                textSize = 11.5f
                setTextColor(Color.parseColor("#94A3B8"))
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, dp(10))
            })

            val etEmail = EditText(this).apply {
                hint = "ایمیل حساب موزیلا (example@gmail.com)"
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.WHITE)
                textSize = 14f
                inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = roundedBg(Color.parseColor("#1E293B"), 12, Color.parseColor("#334155"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val etPassword = EditText(this).apply {
                hint = "رمز عبور حساب موزیلا"
                setHintTextColor(Color.parseColor("#64748B"))
                setTextColor(Color.WHITE)
                textSize = 14f
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = roundedBg(Color.parseColor("#1E293B"), 12, Color.parseColor("#334155"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val tvLoginStatus = TextView(this).apply {
                text = ""
                textSize = 12f
                setTextColor(Color.parseColor("#FBBF24"))
                gravity = Gravity.CENTER
                visibility = View.GONE
                setPadding(0, dp(2), 0, dp(10))
            }

            card.addView(etEmail)
            card.addView(etPassword)
            card.addView(tvLoginStatus)

            val btnLogin = TextView(this).apply {
                text = "ورود مستقیم (فرم)"
                textSize = 13.5f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(11), dp(14), dp(11))
                background = roundedBg(Color.parseColor("#334155"), 14)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            card.addView(btnLogin)

            btnLogin.setOnClickListener {
                val email = etEmail.text.toString().trim()
                val pass = etPassword.text.toString()
                if (email.isBlank() || pass.isBlank()) {
                    tvLoginStatus.visibility = View.VISIBLE
                    tvLoginStatus.text = "ایمیل و رمز عبور را وارد کنید."
                    return@setOnClickListener
                }
                btnLogin.isEnabled = false
                tvLoginStatus.visibility = View.VISIBLE
                tvLoginStatus.setTextColor(Color.parseColor("#FBBF24"))
                tvLoginStatus.text = "⏳ در حال احراز هویت از طریق هسته رسمی موزیلا..."

                bgExecutor.execute {
                    val startRes = FirefoxVpnEngine.startFormSignIn(this@MainActivity, email, pass)
                    if (startRes.isFailure) {
                        val err = startRes.exceptionOrNull()?.message ?: "خطا در ورود"
                        mainHandler.post {
                            btnLogin.isEnabled = true
                            tvLoginStatus.setTextColor(Color.parseColor("#FCA5A5"))
                            tvLoginStatus.text = "✕ $err"
                        }
                        return@execute
                    }
                    var state = startRes.getOrThrow()
                    var lastAnsweredKey = ""
                    val deadline = System.currentTimeMillis() + 180_000L

                    while (!isFinishing && System.currentTimeMillis() < deadline) {
                        if (state.isDone) {
                            FirefoxVpnEngine.syncAccountFromCore(this@MainActivity, state.email.ifBlank { email })
                            mainHandler.post {
                                NetworkSmartAnalyzer.setSavedEngineMode(this@MainActivity, 5)
                                refreshUiState()
                                dialog.dismiss()
                                Toast.makeText(this@MainActivity, "ورود به حساب موزیلا با موفقیت انجام شد ✓", Toast.LENGTH_LONG).show()
                            }
                            return@execute
                        }
                        if (state.isFailed) {
                            val errMsg = state.error.ifBlank { state.message.ifBlank { "ورود ناموفق بود." } }
                            mainHandler.post {
                                btnLogin.isEnabled = true
                                tvLoginStatus.setTextColor(Color.parseColor("#FCA5A5"))
                                tvLoginStatus.text = "✕ $errMsg"
                            }
                            return@execute
                        }
                        if (state.needsAnswer) {
                            val key = "${state.step}:${state.captcha.hashCode()}"
                            if (key != lastAnsweredKey) {
                                lastAnsweredKey = key
                                val ans = promptCoreStepAnswerBlocking(state)
                                if (ans.isNullOrBlank()) {
                                    FirefoxVpnEngine.cancelSignIn(this@MainActivity, state.id)
                                    mainHandler.post {
                                        btnLogin.isEnabled = true
                                        tvLoginStatus.text = "ورود لغو شد."
                                    }
                                    return@execute
                                }
                                val next = FirefoxVpnEngine.answerSignIn(this@MainActivity, state.id, ans)
                                if (next.isSuccess) {
                                    state = next.getOrThrow()
                                    continue
                                }
                            }
                        }
                        try { Thread.sleep(1000) } catch (_: InterruptedException) { return@execute }
                        val polled = FirefoxVpnEngine.getSignInState(this@MainActivity, state.id)
                        if (polled.isSuccess) state = polled.getOrThrow()
                    }
                    mainHandler.post {
                        btnLogin.isEnabled = true
                        tvLoginStatus.setTextColor(Color.parseColor("#FCA5A5"))
                        tvLoginStatus.text = "✕ زمان ورود به پایان رسید؛ از دکمه ورود با مرورگر استفاده کنید."
                    }
                }
            }

            card.addView(TextView(this).apply {
                text = "حساب ندارید؟ ساخت اکانت رایگان در سایت موزیلا"
                textSize = 12f
                setTextColor(Color.parseColor("#38BDF8"))
                gravity = Gravity.CENTER
                setPadding(0, dp(4), 0, dp(8))
                setOnClickListener { openUrl("https://accounts.firefox.com/signup") }
            })
        }

        card.addView(TextView(this).apply {
            text = "بستن"
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(card)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun favoriteRegionCodes(): Set<String> {
        val stored = getSharedPreferences(REGION_FAVORITES_PREFERENCES, Context.MODE_PRIVATE)
            .getStringSet(KEY_FAVORITE_REGION_CODES, emptySet()) ?: emptySet()
        return HashSet(stored)
    }

    private fun toggleFavoriteRegion(regionCode: String): Boolean {
        if (regionCode == "ALL") return false
        val prefs = getSharedPreferences(REGION_FAVORITES_PREFERENCES, Context.MODE_PRIVATE)
        val favoriteCodes = HashSet(prefs.getStringSet(KEY_FAVORITE_REGION_CODES, emptySet()) ?: emptySet())
        val isFavorite = if (favoriteCodes.remove(regionCode)) {
            false
        } else {
            favoriteCodes.add(regionCode)
            true
        }
        prefs.edit().putStringSet(KEY_FAVORITE_REGION_CODES, HashSet(favoriteCodes)).apply()
        return isFavorite
    }

    private fun showVpnSessionHistory() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(14), dp(18), dp(16))
            setBackgroundColor(Color.parseColor("#0B0F1A"))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBlock.addView(TextView(this).apply {
            text = "VPN HISTORY"
            textSize = 9f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        })
        titleBlock.addView(TextView(this).apply {
            text = "تاریخچه اتصال"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(titleBlock)
        header.addView(TextView(this).apply {
            text = "تقویم"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "نمایش تقویم نشست‌ها"
            setTextColor(Color.parseColor("#A5B4FC"))
            setPadding(dp(10), 0, dp(10), 0)
            background = roundedBg(Color.parseColor("#20224A"), 12, Color.parseColor("#6D5CE7"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)).apply {
                marginEnd = dp(8)
            }
            setOnClickListener { showVpnSessionCalendar() }
        })
        header.addView(TextView(this).apply {
            text = "×"
            textSize = 24f
            gravity = Gravity.CENTER
            contentDescription = "بستن تاریخچه اتصال"
            setTextColor(Color.parseColor("#C6D1E5"))
            background = roundedBg(Color.parseColor("#202B43"), 14, Color.parseColor("#3C4B6A"))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { dialog.dismiss() }
        })
        page.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        val searchField = EditText(this).apply {
            hint = "جستجو بر اساس منطقه یا موتور"
            textSize = 13.5f
            setTextColor(Color.parseColor("#E2E8F0"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedBg(Color.parseColor("#111A2B"), 12, Color.parseColor("#334155"))
        }
        page.addView(searchField, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        var selectedSessionDateFilter = "ALL"
        var selectedSessionDurationFilter = "ALL"
        val sessionDateFilterChips = mutableListOf<Pair<String, TextView>>()
        val dateFilterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val dateFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        dateFilterScroll.addView(dateFilterRow)
        page.addView(TextView(this).apply {
            text = "بازهٔ زمانی"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(2), dp(2), dp(5))
        })
        page.addView(dateFilterScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        var sessions = VpnSessionHistory.sessions(this)
        var visibleSessions = sessions
        var selectedEngineFilter = "ALL"
        val engineFilterChips = mutableListOf<Pair<String, TextView>>()
        val engineFilterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val engineFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        engineFilterScroll.addView(engineFilterRow)
        page.addView(TextView(this).apply {
            text = "موتور اتصال"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(2), dp(2), dp(5))
        })
        page.addView(engineFilterScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        var selectedRegionFilter = ""
        val regionFilterChips = mutableListOf<Pair<String, TextView>>()
        val regionFilterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val regionFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        regionFilterScroll.addView(regionFilterRow)
        page.addView(TextView(this).apply {
            text = "منطقه اتصال"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(2), dp(2), dp(5))
        })
        page.addView(regionFilterScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })
        val durationFilterChips = mutableListOf<Pair<String, TextView>>()
        val durationFilterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val durationFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        durationFilterScroll.addView(durationFilterRow)
        page.addView(TextView(this).apply {
            text = "مدت نشست"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), dp(2), dp(2), dp(5))
        })
        page.addView(durationFilterScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })
        val historySummary = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#171B31"), 12, Color.parseColor("#334155"))
        }
        page.addView(historySummary, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        val scroll = ScrollView(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(list)
        page.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        val zone = ZoneId.systemDefault()
        val dateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
        val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).withZone(zone)
        fun formatSessionDuration(durationMillis: Long): String {
            val totalSeconds = durationMillis.coerceAtLeast(0L) / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return when {
                hours > 0L -> "$hours ساعت و $minutes دقیقه"
                minutes > 0L -> "$minutes دقیقه و $seconds ثانیه"
                else -> "$seconds ثانیه"
            }
        }
        val exportButton = TextView(this).apply {
            text = "⇧ صادر کردن تاریخچه"
            textSize = 12.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#20224A"), 12, Color.parseColor("#6D5CE7"))
            contentDescription = "صادر کردن و اشتراک‌گذاری تاریخچه اتصال"
            setOnClickListener {
                if (visibleSessions.isEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        "با فیلترهای فعلی نشست کامل‌شده‌ای برای صادر کردن وجود ندارد.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
                val exportText = visibleSessions.groupBy { session ->
                    Instant.ofEpochMilli(session.startedAtMillis).atZone(zone).toLocalDate()
                }.entries.joinToString("\n\n") { (date, daySessions) ->
                    buildString {
                        append("تاریخ: ${dateFormatter.format(date)}")
                        daySessions.forEach { session ->
                            val startTime = timeFormatter.format(Instant.ofEpochMilli(session.startedAtMillis))
                            val endTime = timeFormatter.format(Instant.ofEpochMilli(session.endedAtMillis))
                            append("\n\nمنطقه: ${session.region}")
                            append("\nموتور: ${session.engine}")
                            append("\nشروع: $startTime")
                            append("\nپایان: $endTime")
                            append("\nمدت: ${formatSessionDuration(session.endedAtMillis - session.startedAtMillis)}")
                        }
                    }
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "تاریخچه نشست‌های MH VPN")
                    putExtra(Intent.EXTRA_TEXT, exportText)
                }
                startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری تاریخچه اتصال"))
            }
        }
        page.addView(exportButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(44)
        ).apply { topMargin = dp(10) })
        val clearHistoryButton = TextView(this).apply {
            text = "پاک کردن تاریخچه"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#2A1822"), 12, Color.parseColor("#714052"))
            contentDescription = "پاک کردن نشست‌های تکمیل‌شده"
        }
        page.addView(clearHistoryButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(42)
        ).apply { topMargin = dp(7) })
        fun renderSessionHistory(query: String) {
            list.removeAllViews()
            scroll.scrollTo(0, 0)
            val normalizedQuery = query.trim()
            val today = LocalDate.now(zone)
            val matchingSessions = sessions.filter { session ->
                val matchesEngine = selectedEngineFilter == "ALL" || session.engine == selectedEngineFilter
                val matchesRegion = selectedRegionFilter.isEmpty() || session.region.trim() == selectedRegionFilter
                val matchesSearch = normalizedQuery.isEmpty() ||
                    session.region.contains(normalizedQuery, ignoreCase = true) ||
                    session.engine.contains(normalizedQuery, ignoreCase = true)
                val sessionDate = Instant.ofEpochMilli(session.startedAtMillis).atZone(zone).toLocalDate()
                val matchesDate = when (selectedSessionDateFilter) {
                    "TODAY" -> sessionDate == today
                    "LAST_7_DAYS" -> !sessionDate.isBefore(today.minusDays(6)) && !sessionDate.isAfter(today)
                    "LAST_30_DAYS" -> !sessionDate.isBefore(today.minusDays(29)) && !sessionDate.isAfter(today)
                    else -> true
                }
                val duration = (session.endedAtMillis - session.startedAtMillis).coerceAtLeast(0L)
                val matchesDuration = when (selectedSessionDurationFilter) {
                    "UNDER_5" -> duration < 5L * 60_000L
                    "5_TO_15" -> duration >= 5L * 60_000L && duration < 15L * 60_000L
                    "15_TO_60" -> duration >= 15L * 60_000L && duration < 60L * 60_000L
                    "60_PLUS" -> duration >= 60L * 60_000L
                    else -> true
                }
                matchesEngine && matchesRegion && matchesSearch && matchesDate && matchesDuration
            }
            visibleSessions = matchingSessions
            val matchingDuration = matchingSessions.sumOf {
                (it.endedAtMillis - it.startedAtMillis).coerceAtLeast(0L)
            }
            historySummary.text = "نتایج فیلترشده: ${matchingSessions.size} نشست • مجموع زمان اتصال: ${formatSessionDuration(matchingDuration)}"
            if (matchingSessions.isEmpty()) {
                list.addView(TextView(this).apply {
                    text = if (sessions.isEmpty()) {
                        "هنوز نشست کامل‌شده‌ای ثبت نشده است."
                    } else {
                        "موردی پیدا نشد."
                    }
                    textSize = 13f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(12), dp(30), dp(12), dp(30))
                })
                return
            }

            val groupedSessions = matchingSessions.groupBy { session ->
                Instant.ofEpochMilli(session.startedAtMillis).atZone(zone).toLocalDate()
            }
            groupedSessions.forEach { (date, daySessions) ->
                list.addView(TextView(this).apply {
                    text = dateFormatter.format(date)
                    textSize = 12.5f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#A5B4FC"))
                    setPadding(dp(3), dp(12), dp(3), dp(8))
                })
                daySessions.forEach { session ->
                    val startTime = timeFormatter.format(Instant.ofEpochMilli(session.startedAtMillis))
                    val endTime = timeFormatter.format(Instant.ofEpochMilli(session.endedAtMillis))
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                        setPadding(dp(14), dp(12), dp(14), dp(12))
                        background = roundedBg(Color.parseColor("#151F33"), 15, Color.parseColor("#2C3B56"))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "نمایش جزئیات نشست ${session.region}"
                        setOnClickListener { showVpnSessionDetail(session) }
                    }
                    val summaryRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                    }
                    summaryRow.addView(TextView(this).apply {
                        text = session.region
                        textSize = 14f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    summaryRow.addView(TextView(this).apply {
                        text = formatSessionDuration(session.endedAtMillis - session.startedAtMillis)
                        textSize = 10.5f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor("#A7F3D0"))
                        setPadding(dp(8), dp(5), dp(8), dp(5))
                        background = roundedBg(Color.parseColor("#16332F"), 9, Color.parseColor("#28574B"))
                    })
                    row.addView(summaryRow)
                    row.addView(TextView(this).apply {
                        text = "موتور: ${session.engine}"
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#AAB7CC"))
                        setPadding(0, dp(7), 0, dp(5))
                    })
                    row.addView(TextView(this).apply {
                        text = "شروع $startTime  •  پایان $endTime"
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#CBD5E1"))
                    })
                    list.addView(row, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(7) })
                }
            }
        }
        fun updateSessionDurationFilterChips() {
            durationFilterChips.forEach { (filter, chip) ->
                val selected = filter == selectedSessionDurationFilter
                chip.setTextColor(
                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                )
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                chip.contentDescription = if (selected) "${chip.text}، انتخاب‌شده" else "فیلتر بر اساس ${chip.text}"
            }
        }
        fun addSessionDurationFilterChip(label: String, filter: String) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedSessionDurationFilter = filter
                    updateSessionDurationFilterChips()
                    renderSessionHistory(searchField.text.toString())
                }
            }
            durationFilterChips.add(filter to chip)
            durationFilterRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                if (durationFilterRow.childCount > 0) marginStart = dp(6)
            })
        }
        addSessionDurationFilterChip("همه", "ALL")
        addSessionDurationFilterChip("کمتر از ۵ دقیقه", "UNDER_5")
        addSessionDurationFilterChip("۵ تا ۱۵ دقیقه", "5_TO_15")
        addSessionDurationFilterChip("۱۵ تا ۶۰ دقیقه", "15_TO_60")
        addSessionDurationFilterChip("۶۰ دقیقه و بیشتر", "60_PLUS")
        updateSessionDurationFilterChips()

        fun updateSessionDateFilterChips() {
            sessionDateFilterChips.forEach { (filter, chip) ->
                val selected = filter == selectedSessionDateFilter
                chip.setTextColor(
                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                )
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                chip.contentDescription = if (selected) "${chip.text}، انتخاب‌شده" else "فیلتر بر اساس ${chip.text}"
            }
        }
        fun addSessionDateFilterChip(label: String, filter: String) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedSessionDateFilter = filter
                    updateSessionDateFilterChips()
                    renderSessionHistory(searchField.text.toString())
                }
            }
            sessionDateFilterChips.add(filter to chip)
            dateFilterRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                if (dateFilterRow.childCount > 0) marginStart = dp(6)
            })
        }
        addSessionDateFilterChip("همه", "ALL")
        addSessionDateFilterChip("امروز", "TODAY")
        addSessionDateFilterChip("۷ روز اخیر", "LAST_7_DAYS")
        addSessionDateFilterChip("۳۰ روز اخیر", "LAST_30_DAYS")
        updateSessionDateFilterChips()

        fun updateEngineFilterChips() {
            engineFilterChips.forEach { (engine, chip) ->
                val selected = engine == selectedEngineFilter
                chip.setTextColor(
                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                )
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                val label = if (engine == "ALL") "همه" else engine
                chip.contentDescription = if (selected) "$label، انتخاب‌شده" else "فیلتر بر اساس $label"
            }
        }
        fun addEngineFilterChip(label: String, engine: String) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedEngineFilter = engine
                    updateEngineFilterChips()
                    renderSessionHistory(searchField.text.toString())
                }
            }
            engineFilterChips.add(engine to chip)
            engineFilterRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                if (engineFilterRow.childCount > 0) marginStart = dp(6)
            })
        }
        addEngineFilterChip("همه", "ALL")
        sessions.asSequence()
            .map { it.engine.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase(Locale.getDefault()) }
            .forEach { engine -> addEngineFilterChip(engine, engine) }
        updateEngineFilterChips()

        fun updateRegionFilterChips() {
            regionFilterChips.forEach { (region, chip) ->
                val selected = region == selectedRegionFilter
                chip.setTextColor(
                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                )
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                val label = if (region.isEmpty()) "همه" else region
                chip.contentDescription = if (selected) "$label، انتخاب‌شده" else "فیلتر بر اساس $label"
            }
        }
        fun addRegionFilterChip(label: String, region: String) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedRegionFilter = region
                    updateRegionFilterChips()
                    renderSessionHistory(searchField.text.toString())
                }
            }
            regionFilterChips.add(region to chip)
            regionFilterRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                if (regionFilterRow.childCount > 0) marginStart = dp(6)
            })
        }
        addRegionFilterChip("همه", "")
        sessions.asSequence()
            .map { it.region.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase(Locale.getDefault()) }
            .forEach { region -> addRegionFilterChip(region, region) }
        updateRegionFilterChips()

        clearHistoryButton.setOnClickListener {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("پاک کردن تاریخچه؟")
                .setMessage("همهٔ نشست‌های تکمیل‌شده حذف می‌شوند. اتصال فعلی در صورت فعال بودن دست‌نخورده می‌ماند.")
                .setNegativeButton("انصراف", null)
                .setPositiveButton("پاک کردن") { _, _ ->
                    VpnSessionHistory.clearCompleted(this@MainActivity)
                    sessions = VpnSessionHistory.sessions(this@MainActivity)
                    selectedEngineFilter = "ALL"
                    engineFilterRow.removeAllViews()
                    engineFilterChips.clear()
                    addEngineFilterChip("همه", "ALL")
                    sessions.asSequence()
                        .map { it.engine.trim() }
                        .filter { it.isNotEmpty() }
                        .distinct()
                        .sortedBy { it.lowercase(Locale.getDefault()) }
                        .forEach { engine -> addEngineFilterChip(engine, engine) }
                    updateEngineFilterChips()
                    selectedRegionFilter = ""
                    regionFilterRow.removeAllViews()
                    regionFilterChips.clear()
                    addRegionFilterChip("همه", "")
                    updateRegionFilterChips()
                    renderSessionHistory(searchField.text.toString())
                    Toast.makeText(
                        this@MainActivity,
                        "تاریخچه نشست‌های تکمیل‌شده پاک شد.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                .show()
        }

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                renderSessionHistory(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        renderSessionHistory("")

        dialog.setContentView(page)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.window?.statusBarColor = Color.parseColor("#0B0F1A")
        dialog.window?.navigationBarColor = Color.parseColor("#0B0F1A")
    }

    private fun showVpnSessionCalendar() {
        val zone = ZoneId.systemDefault()
        val sessions = VpnSessionHistory.sessions(this)
        val sessionsByDate = sessions.groupBy { session ->
            Instant.ofEpochMilli(session.startedAtMillis).atZone(zone).toLocalDate()
        }
        var selectedCalendarEngine = "ALL"
        var renderCalendar: () -> Unit = {}
        val dateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
        val monthFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.getDefault())
        val timeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.getDefault()).withZone(zone)
        var displayedMonth = LocalDate.now(zone).withDayOfMonth(1)
        var selectedDate = LocalDate.now(zone)

        fun formatCalendarSessionDuration(durationMillis: Long): String {
            val totalSeconds = durationMillis.coerceAtLeast(0L) / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return when {
                hours > 0L -> "$hours ساعت و $minutes دقیقه"
                minutes > 0L -> "$minutes دقیقه و $seconds ثانیه"
                else -> "$seconds ثانیه"
            }
        }
        fun sessionsForCalendarMonth(month: LocalDate, engine: String): List<VpnSessionHistory.Session> =
            sessions.filter { session ->
                val startDate = Instant.ofEpochMilli(session.startedAtMillis).atZone(zone).toLocalDate()
                startDate.year == month.year && startDate.month == month.month &&
                    (engine == "ALL" || session.engine == engine)
            }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(14), dp(18), dp(16))
            setBackgroundColor(Color.parseColor("#0B0F1A"))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBlock.addView(TextView(this).apply {
            text = "SESSION CALENDAR"
            textSize = 9f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        })
        titleBlock.addView(TextView(this).apply {
            text = "تقویم نشست‌ها"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(titleBlock)
        header.addView(TextView(this).apply {
            text = "⇧ اشتراک"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "اشتراک‌گذاری گزارش ماه تقویم نشست‌ها"
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(10), 0, dp(10), 0)
            background = roundedBg(Color.parseColor("#20224A"), 12, Color.parseColor("#6D5CE7"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                val monthSessions = sessionsForCalendarMonth(displayedMonth, selectedCalendarEngine)
                if (monthSessions.isEmpty()) {
                    Toast.makeText(
                        this@MainActivity,
                        "در این ماه و با فیلتر فعلی نشست تکمیل‌شده‌ای برای اشتراک‌گذاری وجود ندارد.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
                val exportText = buildString {
                    append("گزارش نشست‌های ${monthFormatter.format(displayedMonth)}")
                    if (selectedCalendarEngine != "ALL") append("\nموتور: $selectedCalendarEngine")
                    monthSessions.groupBy { session ->
                        Instant.ofEpochMilli(session.startedAtMillis).atZone(zone).toLocalDate()
                    }.toSortedMap().forEach { (date, daySessions) ->
                        append("\n\n${dateFormatter.format(date)} • ${daySessions.size} نشست")
                        daySessions.sortedBy { it.startedAtMillis }.forEach { session ->
                            val startTime = timeFormatter.format(Instant.ofEpochMilli(session.startedAtMillis))
                            val endTime = timeFormatter.format(Instant.ofEpochMilli(session.endedAtMillis))
                            append("\n• ${session.region} — ${session.engine}")
                            append("\n  شروع: $startTime • پایان: $endTime")
                            append("\n  مدت: ${formatCalendarSessionDuration(session.endedAtMillis - session.startedAtMillis)}")
                        }
                    }
                }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, "گزارش تقویم نشست‌های MH VPN")
                    putExtra(Intent.EXTRA_TEXT, exportText)
                }
                startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری ماه تقویم نشست‌ها"))
            }
        })
        header.addView(TextView(this).apply {
            text = "‹ بازگشت"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "بازگشت به تاریخچه اتصال"
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(11), 0, dp(11), 0)
            background = roundedBg(Color.parseColor("#20224A"), 12, Color.parseColor("#6D5CE7"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42))
            setOnClickListener { dialog.dismiss() }
        })
        page.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        content.addView(TextView(this).apply {
            text = "موتور اتصال"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), 0, dp(2), dp(5))
        })
        val engineFilterScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val engineFilterRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        engineFilterScroll.addView(engineFilterRow)
        content.addView(engineFilterScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })
        val engineFilterChips = mutableListOf<Pair<String, TextView>>()
        fun updateCalendarEngineChips() {
            engineFilterChips.forEach { (engine, chip) ->
                val selected = engine == selectedCalendarEngine
                chip.setTextColor(
                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                )
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                val label = if (engine == "ALL") "همه" else engine
                chip.contentDescription = if (selected) "$label، انتخاب‌شده" else "فیلتر بر اساس $label"
            }
        }
        fun addCalendarEngineChip(label: String, engine: String) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedCalendarEngine = engine
                    updateCalendarEngineChips()
                    renderCalendar()
                }
            }
            engineFilterChips.add(engine to chip)
            engineFilterRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                if (engineFilterRow.childCount > 0) marginStart = dp(6)
            })
        }
        addCalendarEngineChip("همه", "ALL")
        sessions.asSequence()
            .map { it.engine.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase(Locale.getDefault()) }
            .forEach { engine -> addCalendarEngineChip(engine, engine) }
        updateCalendarEngineChips()

        val calendarCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        val monthNavigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val previousMonthButton = TextView(this).apply {
            text = "‹"
            textSize = 23f
            gravity = Gravity.CENTER
            contentDescription = "رفتن به ماه قبل"
            setTextColor(Color.parseColor("#C4B5FD"))
            background = roundedBg(Color.parseColor("#1B253B"), 10, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(40))
            isClickable = true
            isFocusable = true
        }
        val monthTitle = TextView(this).apply {
            textSize = 15f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nextMonthButton = TextView(this).apply {
            text = "›"
            textSize = 23f
            gravity = Gravity.CENTER
            contentDescription = "رفتن به ماه بعد"
            setTextColor(Color.parseColor("#C4B5FD"))
            background = roundedBg(Color.parseColor("#1B253B"), 10, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(40))
            isClickable = true
            isFocusable = true
        }
        monthNavigation.addView(previousMonthButton)
        monthNavigation.addView(monthTitle, LinearLayout.LayoutParams(
            0,
            LinearLayout.LayoutParams.WRAP_CONTENT,
            1f
        ).apply {
            marginStart = dp(8)
            marginEnd = dp(8)
        })
        monthNavigation.addView(nextMonthButton)
        calendarCard.addView(monthNavigation)
        val monthSummary = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#A7F3D0"))
            setPadding(dp(10), dp(9), dp(10), dp(9))
            background = roundedBg(Color.parseColor("#102A2A"), 11, Color.parseColor("#28524B"))
        }
        calendarCard.addView(monthSummary, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(8)
        })

        val weekdayHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, dp(8), 0, dp(3))
        }
        val firstDayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek
        for (offset in 0..6) {
            val day = java.time.DayOfWeek.of((firstDayOfWeek.value - 1 + offset) % 7 + 1)
            weekdayHeader.addView(TextView(this).apply {
                text = day.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())
                textSize = 9.5f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#94A3B8"))
                layoutParams = LinearLayout.LayoutParams(0, dp(24), 1f)
            })
        }
        calendarCard.addView(weekdayHeader)
        val calendarGrid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        calendarCard.addView(calendarGrid)
        content.addView(calendarCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        val selectedDayTitle = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), 0, dp(2), dp(8))
        }
        content.addView(selectedDayTitle)
        val selectedDaySessions = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#131D30"), 16, Color.parseColor("#33445F"))
        }
        content.addView(selectedDaySessions, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        renderCalendar = {
            monthTitle.text = monthFormatter.format(displayedMonth)
            val monthSessions = sessionsForCalendarMonth(displayedMonth, selectedCalendarEngine)
            val monthDurationMillis = monthSessions.sumOf { session ->
                (session.endedAtMillis - session.startedAtMillis).coerceAtLeast(0L)
            }
            monthSummary.text = "مجموع ماه: ${monthSessions.size} نشست • زمان اتصال: ${formatCalendarSessionDuration(monthDurationMillis)}"
            calendarGrid.removeAllViews()
            val monthStart = displayedMonth.withDayOfMonth(1)
            val leadingDays = (monthStart.dayOfWeek.value - firstDayOfWeek.value + 7) % 7
            val gridStart = monthStart.minusDays(leadingDays.toLong())
            for (week in 0 until 6) {
                val weekRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                }
                for (dayOffset in 0..6) {
                    val date = gridStart.plusDays((week * 7 + dayOffset).toLong())
                    val daySessions = sessionsByDate[date].orEmpty().filter { session ->
                        selectedCalendarEngine == "ALL" || session.engine == selectedCalendarEngine
                    }
                    val isSelected = date == selectedDate
                    val isToday = date == LocalDate.now(zone)
                    val isDisplayedMonth = date.month == displayedMonth.month && date.year == displayedMonth.year
                    val cell = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        background = roundedBg(
                            if (isSelected) Color.parseColor("#2D2855") else Color.parseColor("#111A2B"),
                            9,
                            when {
                                isSelected -> Color.parseColor("#7C69EF")
                                isToday -> Color.parseColor("#34D399")
                                else -> Color.parseColor("#25314B")
                            }
                        )
                        isClickable = true
                        isFocusable = true
                        contentDescription = "${dateFormatter.format(date)}، ${daySessions.size} نشست"
                        setOnClickListener {
                            selectedDate = date
                            displayedMonth = date.withDayOfMonth(1)
                            renderCalendar()
                        }
                    }
                    cell.addView(TextView(this).apply {
                        text = date.dayOfMonth.toString()
                        textSize = 11f
                        gravity = Gravity.CENTER
                        setTextColor(when {
                            isSelected -> Color.WHITE
                            isDisplayedMonth -> Color.parseColor("#E2E8F0")
                            else -> Color.parseColor("#64748B")
                        })
                    })
                    cell.addView(TextView(this).apply {
                        text = daySessions.size.takeIf { it > 0 }?.toString().orEmpty()
                        textSize = 8f
                        gravity = Gravity.CENTER
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(if (isSelected) Color.parseColor("#D9D0FF") else Color.parseColor("#34D399"))
                    })
                    weekRow.addView(cell, LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                        setMargins(dp(2), dp(2), dp(2), dp(2))
                    })
                }
                calendarGrid.addView(weekRow, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(50)
                ))
            }

            selectedDaySessions.removeAllViews()
            val daySessions = sessionsByDate[selectedDate].orEmpty()
                .filter { session -> selectedCalendarEngine == "ALL" || session.engine == selectedCalendarEngine }
                .sortedByDescending { it.startedAtMillis }
            selectedDayTitle.text = "نشست‌های ${dateFormatter.format(selectedDate)} • ${daySessions.size} نشست"
            if (daySessions.isEmpty()) {
                selectedDaySessions.addView(TextView(this).apply {
                    text = "برای این روز نشست تکمیل‌شده‌ای ثبت نشده است."
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(8), dp(14), dp(8), dp(14))
                })
            } else {
                daySessions.forEachIndexed { index, session ->
                    if (index > 0) {
                        selectedDaySessions.addView(View(this).apply {
                            setBackgroundColor(Color.parseColor("#25314B"))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(1)
                            ).apply {
                                topMargin = dp(9)
                                bottomMargin = dp(9)
                            }
                        })
                    }
                    val startTime = timeFormatter.format(Instant.ofEpochMilli(session.startedAtMillis))
                    val endTime = timeFormatter.format(Instant.ofEpochMilli(session.endedAtMillis))
                    val sessionRow = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                        setPadding(dp(8), dp(7), dp(8), dp(7))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "نمایش جزئیات نشست ${session.region}"
                        setOnClickListener { showVpnSessionDetail(session) }
                    }
                    val summaryRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                    }
                    summaryRow.addView(TextView(this).apply {
                        text = session.region
                        textSize = 12.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    summaryRow.addView(TextView(this).apply {
                        text = formatCalendarSessionDuration(session.endedAtMillis - session.startedAtMillis)
                        textSize = 10f
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor("#A7F3D0"))
                    })
                    sessionRow.addView(summaryRow)
                    sessionRow.addView(TextView(this).apply {
                        text = "موتور: ${session.engine}"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#AAB7CC"))
                        setPadding(0, dp(5), 0, dp(3))
                    })
                    sessionRow.addView(TextView(this).apply {
                        text = "شروع $startTime • پایان $endTime"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#CBD5E1"))
                    })
                    selectedDaySessions.addView(sessionRow, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ))
                }
            }
        }
        fun changeDisplayedMonth(monthOffset: Long) {
            displayedMonth = displayedMonth.plusMonths(monthOffset)
            selectedDate = displayedMonth.withDayOfMonth(
                minOf(selectedDate.dayOfMonth, displayedMonth.lengthOfMonth())
            )
            renderCalendar()
        }
        previousMonthButton.setOnClickListener { changeDisplayedMonth(-1L) }
        nextMonthButton.setOnClickListener { changeDisplayedMonth(1L) }
        renderCalendar()

        dialog.setContentView(page)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.window?.statusBarColor = Color.parseColor("#0B0F1A")
        dialog.window?.navigationBarColor = Color.parseColor("#0B0F1A")
    }

    private fun showVpnSessionDetail(session: VpnSessionHistory.Session) {
        val zone = ZoneId.systemDefault()
        val start = Instant.ofEpochMilli(session.startedAtMillis).atZone(zone)
        val end = Instant.ofEpochMilli(session.endedAtMillis).atZone(zone)
        val localDateTimeFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss", Locale.getDefault())
        val totalSeconds = (session.endedAtMillis - session.startedAtMillis).coerceAtLeast(0L) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        val duration = when {
            hours > 0L -> "$hours ساعت و $minutes دقیقه"
            minutes > 0L -> "$minutes دقیقه و $seconds ثانیه"
            else -> "$seconds ثانیه"
        }

        val detailDialog = Dialog(this)
        detailDialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        detailDialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(14), dp(18), dp(16))
            setBackgroundColor(Color.parseColor("#0B0F1A"))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBlock.addView(TextView(this).apply {
            text = "SESSION DETAILS"
            textSize = 9f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        })
        titleBlock.addView(TextView(this).apply {
            text = "جزئیات نشست"
            textSize = 20f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(titleBlock)
        header.addView(TextView(this).apply {
            text = "‹ بازگشت"
            textSize = 12f
            gravity = Gravity.CENTER
            contentDescription = "بازگشت به تاریخچه اتصال"
            setTextColor(Color.parseColor("#C6D1E5"))
            background = roundedBg(Color.parseColor("#202B43"), 12, Color.parseColor("#3C4B6A"))
            setPadding(dp(11), 0, dp(11), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42))
            isClickable = true
            isFocusable = true
            setOnClickListener { detailDialog.dismiss() }
        })
        page.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(0, 0, 0, dp(10))
        }
        val durationCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(17), dp(16), dp(17))
            background = roundedBg(Color.parseColor("#142A2B"), 17, Color.parseColor("#28574B"))
        }
        durationCard.addView(TextView(this).apply {
            text = "مدت اتصال"
            textSize = 11.5f
            setTextColor(Color.parseColor("#A7F3D0"))
        })
        durationCard.addView(TextView(this).apply {
            text = duration
            textSize = 23f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, dp(5), 0, 0)
        })
        details.addView(durationCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(16) })

        fun addDetailRow(label: String, value: String) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundedBg(Color.parseColor("#151F33"), 13, Color.parseColor("#2C3B56"))
            }
            card.addView(TextView(this).apply {
                text = label
                textSize = 10.5f
                setTextColor(Color.parseColor("#94A3B8"))
            })
            card.addView(TextView(this).apply {
                text = value
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#E2E8F0"))
                setPadding(0, dp(4), 0, 0)
            })
            details.addView(card, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(9) })
        }
        addDetailRow("شروع", localDateTimeFormatter.format(start))
        addDetailRow("پایان", localDateTimeFormatter.format(end))
        addDetailRow("منطقه اتصال", session.region)
        addDetailRow("موتور اتصال", session.engine)

        val scroll = ScrollView(this).apply { addView(details) }
        page.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        detailDialog.setContentView(page)
        detailDialog.setCancelable(true)
        detailDialog.setCanceledOnTouchOutside(false)
        detailDialog.show()
        detailDialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))
        detailDialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        detailDialog.window?.statusBarColor = Color.parseColor("#0B0F1A")
        detailDialog.window?.navigationBarColor = Color.parseColor("#0B0F1A")
    }

    private fun showVpnSessionInsights() {
        val sessions = VpnSessionHistory.sessions(this)
        val zone = ZoneId.systemDefault()
        val connectionDates = sessions
            .map { Instant.ofEpochMilli(it.startedAtMillis).atZone(zone).toLocalDate() }
            .distinct()
            .sorted()
        val connectionDateSet = connectionDates.toSet()
        val today = LocalDate.now(zone)
        var currentConnectionStreak = 0
        if (today in connectionDateSet) {
            var streakDate = today
            while (streakDate in connectionDateSet) {
                currentConnectionStreak += 1
                streakDate = streakDate.minusDays(1)
            }
        }
        var longestConnectionStreak = 0
        var runningConnectionStreak = 0
        var previousConnectionDate: LocalDate? = null
        connectionDates.forEach { date ->
            runningConnectionStreak = if (previousConnectionDate?.plusDays(1) == date) {
                runningConnectionStreak + 1
            } else {
                1
            }
            longestConnectionStreak = maxOf(longestConnectionStreak, runningConnectionStreak)
            previousConnectionDate = date
        }
        val totalDuration = sessions.sumOf { (it.endedAtMillis - it.startedAtMillis).coerceAtLeast(0L) }
        val longestSession = sessions.maxByOrNull {
            (it.endedAtMillis - it.startedAtMillis).coerceAtLeast(0L)
        }
        val averageDuration = if (sessions.isEmpty()) 0L else totalDuration / sessions.size
        val sortedSessionDurations = sessions
            .map { (it.endedAtMillis - it.startedAtMillis).coerceAtLeast(0L) }
            .sorted()
        val medianDuration = when {
            sortedSessionDurations.isEmpty() -> 0L
            sortedSessionDurations.size % 2 == 1 -> sortedSessionDurations[sortedSessionDurations.size / 2]
            else -> {
                val middleIndex = sortedSessionDurations.size / 2
                val lowerMiddle = sortedSessionDurations[middleIndex - 1]
                lowerMiddle + (sortedSessionDurations[middleIndex] - lowerMiddle) / 2L
            }
        }

        fun formatInsightDuration(durationMillis: Long): String {
            val totalSeconds = durationMillis.coerceAtLeast(0L) / 1000L
            val days = totalSeconds / 86_400L
            val hours = (totalSeconds % 86_400L) / 3_600L
            val minutes = (totalSeconds % 3_600L) / 60L
            val seconds = totalSeconds % 60L
            return when {
                days > 0L -> "$days روز و $hours ساعت"
                hours > 0L -> "$hours ساعت و $minutes دقیقه"
                minutes > 0L -> "$minutes دقیقه و $seconds ثانیه"
                else -> "$seconds ثانیه"
            }
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(14), dp(18), dp(16))
            setBackgroundColor(Color.parseColor("#0B0F1A"))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBlock.addView(TextView(this).apply {
            text = "VPN INSIGHTS"
            textSize = 9f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        })
        titleBlock.addView(TextView(this).apply {
            text = "آمار اتصال"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(titleBlock)
        val shareInsightsButton = TextView(this).apply {
            text = "اشتراک"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            contentDescription = "اشتراک‌گذاری گزارش آمار اتصال"
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(10), 0, dp(10), 0)
            background = roundedBg(Color.parseColor("#20224A"), 12, Color.parseColor("#6D5CE7"))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(42)).apply {
                marginEnd = dp(8)
            }
        }
        header.addView(shareInsightsButton)
        header.addView(TextView(this).apply {
            text = "×"
            textSize = 24f
            gravity = Gravity.CENTER
            contentDescription = "بستن آمار اتصال"
            setTextColor(Color.parseColor("#C6D1E5"))
            background = roundedBg(Color.parseColor("#202B43"), 14, Color.parseColor("#3C4B6A"))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { dialog.dismiss() }
        })
        page.addView(header, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })

        val scroll = ScrollView(this)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(content)
        page.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            0,
            1f
        ))

        content.addView(TextView(this).apply {
            text = "نمای کلی"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), dp(2), dp(2), dp(8))
        })
        val summaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        fun addSummaryCard(label: String, value: String, accent: String) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(12), dp(7), dp(12))
                background = roundedBg(Color.parseColor("#151F33"), 14, Color.parseColor("#2C3B56"))
            }
            card.addView(TextView(this).apply {
                text = label
                textSize = 10f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#94A3B8"))
            })
            card.addView(TextView(this).apply {
                text = value
                textSize = 13f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(accent))
                setPadding(0, dp(6), 0, 0)
            })
            summaryRow.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                if (summaryRow.childCount > 0) marginStart = dp(7)
            })
        }
        addSummaryCard("نشست‌ها", sessions.size.toString(), "#A5B4FC")
        addSummaryCard("مجموع زمان", formatInsightDuration(totalDuration), "#34D399")
        addSummaryCard("میانگین", formatInsightDuration(averageDuration), "#60A5FA")
        addSummaryCard("میانه", formatInsightDuration(medianDuration), "#FBBF24")
        content.addView(summaryRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(84)
        ).apply { bottomMargin = dp(18) })

        content.addView(TextView(this).apply {
            text = "سلسلهٔ روزهای اتصال"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), 0, dp(2), dp(8))
        })
        val streakRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        fun addStreakCard(label: String, days: Int, accent: String) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(11), dp(8), dp(11))
                background = roundedBg(Color.parseColor("#151F33"), 14, Color.parseColor("#2C3B56"))
            }
            card.addView(TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#94A3B8"))
            })
            card.addView(TextView(this).apply {
                text = "$days روز"
                textSize = 15f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor(accent))
                setPadding(0, dp(5), 0, 0)
            })
            streakRow.addView(card, LinearLayout.LayoutParams(0, dp(76), 1f).apply {
                if (streakRow.childCount > 0) marginStart = dp(8)
            })
        }
        addStreakCard("سلسلهٔ فعلی", currentConnectionStreak, "#34D399")
        addStreakCard("طولانی‌ترین سلسله", longestConnectionStreak, "#A78BFA")
        content.addView(streakRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(76)
        ).apply { bottomMargin = dp(18) })

        val longestSessionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(13), dp(15), dp(13))
            background = roundedBg(Color.parseColor("#1C1B38"), 16, Color.parseColor("#6254C7"))
        }
        longestSessionCard.addView(TextView(this).apply {
            text = "🏆 طولانی‌ترین نشست ثبت‌شده"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#C4B5FD"))
        })
        if (longestSession == null) {
            longestSessionCard.addView(TextView(this).apply {
                text = "هنوز نشست تکمیل‌شده‌ای برای نمایش وجود ندارد."
                textSize = 11.5f
                setTextColor(Color.parseColor("#AAB7CC"))
                setPadding(0, dp(7), 0, 0)
            })
        } else {
            val longestDuration = (longestSession.endedAtMillis - longestSession.startedAtMillis).coerceAtLeast(0L)
            val longestStartDate = Instant.ofEpochMilli(longestSession.startedAtMillis).atZone(zone).toLocalDate()
            val longestDateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
            longestSessionCard.addView(TextView(this).apply {
                text = formatInsightDuration(longestDuration)
                textSize = 17f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                setPadding(0, dp(5), 0, dp(5))
            })
            longestSessionCard.addView(TextView(this).apply {
                text = "تاریخ شروع: ${longestDateFormatter.format(longestStartDate)}\nمنطقه: ${longestSession.region}\nموتور: ${longestSession.engine}"
                textSize = 11f
                setTextColor(Color.parseColor("#AAB7CC"))
                setLineSpacing(dp(2).toFloat(), 1f)
            })
        }
        content.addView(longestSessionCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        val insightsPreferences = getSharedPreferences(INSIGHTS_PREFERENCES, Context.MODE_PRIVATE)
        val savedCustomInsightsStart = insightsPreferences.getString(KEY_INSIGHTS_CUSTOM_START, null)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val savedCustomInsightsEnd = insightsPreferences.getString(KEY_INSIGHTS_CUSTOM_END, null)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val savedInsightsPeriod = insightsPreferences.getInt(KEY_INSIGHTS_PERIOD, 0).coerceIn(0, 3)
        val savedCustomRangeIsValid = savedCustomInsightsStart != null && savedCustomInsightsEnd != null &&
            !savedCustomInsightsEnd.isBefore(savedCustomInsightsStart)
        var selectedInsightsPeriod = if (savedInsightsPeriod == 3 && !savedCustomRangeIsValid) 0 else savedInsightsPeriod
        var selectedCustomInsightsStart = savedCustomInsightsStart
        var selectedCustomInsightsEnd = savedCustomInsightsEnd
        var selectedPeriodStartMillis = 0L
        var selectedPeriodEndMillis = 0L
        var selectedPeriodNowMillis = 0L
        var selectedSessionCountReportLines = emptyList<String>()
        val dailyGoalTargets = listOf(
            "۳۰ دقیقه" to 30L * 60_000L,
            "۱ ساعت" to 60L * 60_000L,
            "۲ ساعت" to 2L * 60L * 60_000L,
            "۴ ساعت" to 4L * 60L * 60_000L
        )
        var selectedDailyGoalMillis = insightsPreferences.getLong(
            KEY_INSIGHTS_DAILY_GOAL_MILLIS,
            dailyGoalTargets[1].second
        ).takeIf { savedGoal -> dailyGoalTargets.any { it.second == savedGoal } }
            ?: dailyGoalTargets[1].second
        val dailyGoalCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        dailyGoalCard.addView(TextView(this).apply {
            text = "هدف زمان اتصال روزانه"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        val dailyGoalSummary = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#A7F3D0"))
            setPadding(0, dp(9), 0, dp(2))
        }
        dailyGoalCard.addView(dailyGoalSummary)
        val dailyGoalProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#34D399"))
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#29364B"))
        }
        dailyGoalCard.addView(dailyGoalProgress, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(10)
        ).apply { topMargin = dp(6) })
        val dailyGoalStatus = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#AAB7CC"))
            setPadding(0, dp(6), 0, dp(8))
        }
        dailyGoalCard.addView(dailyGoalStatus)
        val dailyGoalChips = mutableListOf<Pair<Long, TextView>>()
        val dailyGoalChipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val dailyGoalChipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        dailyGoalChipScroll.addView(dailyGoalChipRow)
        dailyGoalCard.addView(dailyGoalChipScroll)
        fun updateDailyGoalCard() {
            val today = LocalDate.now(zone)
            val todayStartMillis = today.atStartOfDay(zone).toInstant().toEpochMilli()
            val tomorrowStartMillis = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            val nowMillis = System.currentTimeMillis()
            val todayConnectedDuration = sessions.sumOf { session ->
                val start = maxOf(session.startedAtMillis, todayStartMillis)
                val end = minOf(session.endedAtMillis, minOf(tomorrowStartMillis, nowMillis))
                (end - start).coerceAtLeast(0L)
            }
            dailyGoalSummary.text = "امروز: ${formatInsightDuration(todayConnectedDuration)} از ${formatInsightDuration(selectedDailyGoalMillis)}"
            dailyGoalProgress.progress = (
                minOf(todayConnectedDuration, selectedDailyGoalMillis).toDouble() /
                    selectedDailyGoalMillis.toDouble() * dailyGoalProgress.max
                ).toInt().coerceIn(0, dailyGoalProgress.max)
            dailyGoalStatus.text = if (todayConnectedDuration >= selectedDailyGoalMillis) {
                "هدف روزانه تکمیل شده است."
            } else {
                "مانده تا هدف: ${formatInsightDuration(selectedDailyGoalMillis - todayConnectedDuration)}"
            }
            dailyGoalChips.forEach { (goalMillis, chip) ->
                val selected = goalMillis == selectedDailyGoalMillis
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                chip.setTextColor(if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1"))
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.contentDescription = if (selected) "${chip.text}، هدف انتخاب‌شده" else "انتخاب هدف ${chip.text}"
            }
        }
        dailyGoalTargets.forEach { (label, goalMillis) ->
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(11), 0, dp(11), 0)
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedDailyGoalMillis = goalMillis
                    insightsPreferences.edit().putLong(KEY_INSIGHTS_DAILY_GOAL_MILLIS, goalMillis).apply()
                    updateDailyGoalCard()
                }
            }
            dailyGoalChips.add(goalMillis to chip)
            dailyGoalChipRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(34)
            ).apply {
                if (dailyGoalChipRow.childCount > 0) marginStart = dp(6)
            })
        }
        updateDailyGoalCard()
        content.addView(dailyGoalCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        fun persistSelectedInsightsPeriod() {
            insightsPreferences.edit()
                .putInt(KEY_INSIGHTS_PERIOD, selectedInsightsPeriod)
                .apply {
                    selectedCustomInsightsStart?.let { putString(KEY_INSIGHTS_CUSTOM_START, it.toString()) }
                    selectedCustomInsightsEnd?.let { putString(KEY_INSIGHTS_CUSTOM_END, it.toString()) }
                }
                .apply()
        }
        val insightsDateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
        val insightsPeriodChips = mutableListOf<Pair<Int, TextView>>()
        var selectedInsightsEngine = "ALL"
        val insightsEngineChips = mutableListOf<Pair<String, TextView>>()
        fun selectedInsightsEngineLabel(): String =
            if (selectedInsightsEngine == "ALL") "همهٔ موتورها" else selectedInsightsEngine
        fun selectedEngineSessions(): List<VpnSessionHistory.Session> =
            if (selectedInsightsEngine == "ALL") sessions
            else sessions.filter { it.engine == selectedInsightsEngine }
        var renderInsightsPeriod: () -> Unit = {}
        var renderHourlyPatterns: () -> Unit = {}
        var renderWeekdayHourPatterns: () -> Unit = {}
        var renderDurationDistribution: () -> Unit = {}
        var renderRegionBreakdown: () -> Unit = {}
        val insightsPeriodScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val insightsPeriodRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        insightsPeriodScroll.addView(insightsPeriodRow)
        content.addView(TextView(this).apply {
            text = "دورهٔ نمودار"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), 0, dp(2), dp(5))
        })
        content.addView(insightsPeriodScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(12) })
        val insightsCustomRangeSummary = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), 0, dp(2), dp(10))
            visibility = View.GONE
        }
        content.addView(insightsCustomRangeSummary)
        fun customInsightsRangeLabel(): String {
            val start = selectedCustomInsightsStart ?: LocalDate.now(zone)
            val end = selectedCustomInsightsEnd ?: start
            return "${insightsDateFormatter.format(start)} تا ${insightsDateFormatter.format(end)}"
        }
        fun updateInsightsPeriodChips() {
            insightsPeriodChips.forEach { (period, chip) ->
                val selected = period == selectedInsightsPeriod
                chip.setTextColor(
                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                )
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                chip.contentDescription = if (selected) "${chip.text}، انتخاب‌شده" else "نمایش ${chip.text}"
            }
        }
        fun refreshSelectedInsightsPeriod() {
            updateInsightsPeriodChips()
            val customStart = selectedCustomInsightsStart
            val customEnd = selectedCustomInsightsEnd
            if (selectedInsightsPeriod == 3 && customStart != null && customEnd != null) {
                insightsCustomRangeSummary.text = "بازهٔ انتخاب‌شده: ${customInsightsRangeLabel()}"
                insightsCustomRangeSummary.visibility = View.VISIBLE
            } else {
                insightsCustomRangeSummary.visibility = View.GONE
            }
            renderInsightsPeriod()
            renderHourlyPatterns()
            renderWeekdayHourPatterns()
            renderDurationDistribution()
            renderRegionBreakdown()
        }
        fun chooseCustomInsightsDateRange() {
            val today = LocalDate.now(zone)
            val initialStart = selectedCustomInsightsStart ?: today.minusDays(6)
            DatePickerDialog(
                this,
                { _, year, month, dayOfMonth ->
                    val startDate = LocalDate.of(year, month + 1, dayOfMonth)
                    val initialEnd = selectedCustomInsightsEnd?.takeIf { !it.isBefore(startDate) }
                        ?: today.takeIf { !it.isBefore(startDate) }
                        ?: startDate
                    val endPicker = DatePickerDialog(
                        this,
                        { _, endYear, endMonth, endDayOfMonth ->
                            selectedCustomInsightsStart = startDate
                            selectedCustomInsightsEnd = LocalDate.of(endYear, endMonth + 1, endDayOfMonth)
                            selectedInsightsPeriod = 3
                            persistSelectedInsightsPeriod()
                            refreshSelectedInsightsPeriod()
                        },
                        initialEnd.year,
                        initialEnd.monthValue - 1,
                        initialEnd.dayOfMonth
                    )
                    endPicker.datePicker.minDate = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
                    endPicker.show()
                },
                initialStart.year,
                initialStart.monthValue - 1,
                initialStart.dayOfMonth
            ).show()
        }
        fun addInsightsPeriodChip(label: String, period: Int) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (period == 3) {
                        chooseCustomInsightsDateRange()
                    } else {
                        selectedInsightsPeriod = period
                        persistSelectedInsightsPeriod()
                        refreshSelectedInsightsPeriod()
                    }
                }
            }
            insightsPeriodChips.add(period to chip)
            insightsPeriodRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply {
                if (insightsPeriodRow.childCount > 0) marginStart = dp(6)
            })
        }
        addInsightsPeriodChip("۷ روز اخیر", 0)
        addInsightsPeriodChip("۴ هفته اخیر", 1)
        addInsightsPeriodChip("۱۲ هفته اخیر", 2)
        addInsightsPeriodChip("بازه دلخواه", 3)
        updateInsightsPeriodChips()

        val insightsEngineScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val insightsEngineRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        insightsEngineScroll.addView(insightsEngineRow)
        content.addView(TextView(this).apply {
            text = "موتور اتصال"
            textSize = 10.5f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), 0, dp(2), dp(5))
        })
        content.addView(insightsEngineScroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(14) })
        fun updateInsightsEngineChips() {
            insightsEngineChips.forEach { (engine, chip) ->
                val selected = engine == selectedInsightsEngine
                chip.setTextColor(
                    if (selected) Color.parseColor("#C4B5FD") else Color.parseColor("#CBD5E1")
                )
                chip.typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                chip.background = roundedBg(
                    if (selected) Color.parseColor("#2D2855") else Color.parseColor("#1B253B"),
                    10,
                    if (selected) Color.parseColor("#7C69EF") else Color.parseColor("#334155")
                )
                val label = if (engine == "ALL") "همه" else engine
                chip.contentDescription = if (selected) "$label، انتخاب‌شده" else "فیلتر بر اساس $label"
            }
        }
        fun addInsightsEngineChip(label: String, engine: String) {
            val chip = TextView(this).apply {
                text = label
                textSize = 10.5f
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    selectedInsightsEngine = engine
                    updateInsightsEngineChips()
                    refreshSelectedInsightsPeriod()
                }
            }
            insightsEngineChips.add(engine to chip)
            insightsEngineRow.addView(chip, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(36)
            ).apply {
                if (insightsEngineRow.childCount > 0) marginStart = dp(6)
            })
        }
        addInsightsEngineChip("همه", "ALL")
        sessions.asSequence()
            .map { it.engine.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sortedBy { it.lowercase(Locale.getDefault()) }
            .forEach { engine -> addInsightsEngineChip(engine, engine) }
        updateInsightsEngineChips()

        val weeklyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        weeklyCard.addView(TextView(this).apply {
            text = "مدت اتصال روزانه"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        val weeklySubtitle = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, dp(8))
        }
        weeklyCard.addView(weeklySubtitle)
        val weekChart = SessionInsightsWeekChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(154)
            )
        }
        weeklyCard.addView(weekChart)
        val weeklyEmptyState = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(4), 0, dp(2))
            visibility = View.GONE
        }
        weeklyCard.addView(weeklyEmptyState)
        content.addView(weeklyCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        val sessionCountCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(13), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        sessionCountCard.addView(TextView(this).apply {
            text = "تعداد نشست‌ها در هر بازه"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        val sessionCountSubtitle = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(3), 0, dp(8))
        }
        sessionCountCard.addView(sessionCountSubtitle)
        val sessionCountChart = SessionInsightsCountChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(154)
            )
        }
        sessionCountCard.addView(sessionCountChart)
        val sessionCountEmptyState = TextView(this).apply {
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(4), 0, dp(2))
            visibility = View.GONE
        }
        sessionCountCard.addView(sessionCountEmptyState)
        content.addView(sessionCountCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        val comparisonCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        comparisonCard.addView(TextView(this).apply {
            text = "مقایسه با دورهٔ قبل"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        val comparisonCurrentText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#AAB7CC"))
            setPadding(0, dp(8), 0, 0)
        }
        comparisonCard.addView(comparisonCurrentText)
        val comparisonPreviousText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#AAB7CC"))
            setPadding(0, dp(4), 0, 0)
        }
        comparisonCard.addView(comparisonPreviousText)
        val comparisonChangeText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, 0)
        }
        comparisonCard.addView(comparisonChangeText)
        val comparisonPercentageText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, dp(4), 0, 0)
        }
        comparisonCard.addView(comparisonPercentageText)
        val comparisonCurrentSessionCountText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#AAB7CC"))
            setPadding(0, dp(10), 0, 0)
        }
        comparisonCard.addView(comparisonCurrentSessionCountText)
        val comparisonPreviousSessionCountText = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#AAB7CC"))
            setPadding(0, dp(4), 0, 0)
        }
        comparisonCard.addView(comparisonPreviousSessionCountText)
        val comparisonSessionCountChangeText = TextView(this).apply {
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(8), 0, 0)
        }
        comparisonCard.addView(comparisonSessionCountChangeText)
        content.addView(comparisonCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        content.addView(TextView(this).apply {
            text = "تفکیک بر اساس موتور"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), 0, dp(2), dp(8))
        })
        val engineCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        content.addView(engineCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        fun durationInRange(
            session: VpnSessionHistory.Session,
            rangeStartMillis: Long,
            rangeEndMillis: Long,
            nowMillis: Long
        ): Long {
            val start = maxOf(session.startedAtMillis, rangeStartMillis)
            val end = minOf(session.endedAtMillis, minOf(rangeEndMillis, nowMillis))
            return (end - start).coerceAtLeast(0L)
        }
        fun weekdayHourDurationsInRange(
            sourceSessions: List<VpnSessionHistory.Session>,
            rangeStartMillis: Long,
            rangeEndMillis: Long,
            nowMillis: Long
        ): Array<LongArray> {
            val weekdayHourDurations = Array(7) { LongArray(24) }
            sourceSessions.forEach { session ->
                var cursorMillis = maxOf(session.startedAtMillis, rangeStartMillis)
                val sessionEndMillis = minOf(
                    session.endedAtMillis,
                    minOf(rangeEndMillis, nowMillis)
                )
                while (cursorMillis < sessionEndMillis) {
                    val instant = Instant.ofEpochMilli(cursorMillis)
                    val localTime = instant.atZone(zone)
                    val nextLocalHour = localTime.toLocalDateTime()
                        .withMinute(0)
                        .withSecond(0)
                        .withNano(0)
                        .plusHours(1)
                    var segmentEndMillis = nextLocalHour.atZone(zone).toInstant().toEpochMilli()
                    val transitionMillis = zone.rules.nextTransition(instant)?.instant?.toEpochMilli()
                    if (transitionMillis != null && transitionMillis > cursorMillis && transitionMillis < segmentEndMillis) {
                        segmentEndMillis = transitionMillis
                    }
                    if (segmentEndMillis <= cursorMillis) segmentEndMillis = cursorMillis + 1L
                    val intervalEndMillis = minOf(sessionEndMillis, segmentEndMillis)
                    weekdayHourDurations[localTime.dayOfWeek.value - 1][localTime.hour] +=
                        intervalEndMillis - cursorMillis
                    cursorMillis = intervalEndMillis
                }
            }
            return weekdayHourDurations
        }
        fun hourlyDurationsInRange(
            sourceSessions: List<VpnSessionHistory.Session>,
            rangeStartMillis: Long,
            rangeEndMillis: Long,
            nowMillis: Long
        ): LongArray {
            val hourlyDurations = LongArray(24)
            weekdayHourDurationsInRange(sourceSessions, rangeStartMillis, rangeEndMillis, nowMillis).forEach { weekdayDurations ->
                for (hour in 0..23) hourlyDurations[hour] += weekdayDurations[hour]
            }
            return hourlyDurations
        }
        renderInsightsPeriod = {
            val currentToday = LocalDate.now(zone)
            val firstDayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek
            val currentWeekStart = currentToday.minusDays(
                ((currentToday.dayOfWeek.value - firstDayOfWeek.value + 7) % 7).toLong()
            )
            val periodStart = when (selectedInsightsPeriod) {
                1 -> currentWeekStart.minusWeeks(3)
                2 -> currentWeekStart.minusWeeks(11)
                3 -> selectedCustomInsightsStart ?: currentToday.minusDays(6)
                else -> currentToday.minusDays(6)
            }
            val periodEnd = when (selectedInsightsPeriod) {
                3 -> (selectedCustomInsightsEnd ?: currentToday).plusDays(1)
                else -> currentToday.plusDays(1)
            }
            val periodLengthDays = java.time.temporal.ChronoUnit.DAYS.between(periodStart, periodEnd)
                .coerceAtLeast(1L)
            val bucketUnit = when {
                selectedInsightsPeriod == 0 -> 0
                selectedInsightsPeriod in 1..2 -> 1
                periodLengthDays <= 14L -> 0
                periodLengthDays <= 84L -> 1
                periodLengthDays <= 366L -> 2
                else -> 3
            }
            val daily = bucketUnit == 0
            val firstBucketStart = when (bucketUnit) {
                0 -> periodStart
                1 -> periodStart.minusDays(
                    ((periodStart.dayOfWeek.value - firstDayOfWeek.value + 7) % 7).toLong()
                )
                2 -> periodStart.withDayOfMonth(1)
                else -> periodStart.withDayOfYear(1)
            }
            val bucketStarts = mutableListOf<LocalDate>()
            var bucketStart = firstBucketStart
            while (bucketStart.isBefore(periodEnd)) {
                bucketStarts.add(bucketStart)
                bucketStart = when (bucketUnit) {
                    0 -> bucketStart.plusDays(1)
                    1 -> bucketStart.plusWeeks(1)
                    2 -> bucketStart.plusMonths(1)
                    else -> bucketStart.plusYears(1)
                }
            }
            val periodStartMillis = periodStart.atStartOfDay(zone).toInstant().toEpochMilli()
            val periodEndMillis = periodEnd.atStartOfDay(zone).toInstant().toEpochMilli()
            val nowMillis = System.currentTimeMillis()
            val engineSessions = selectedEngineSessions()
            selectedPeriodStartMillis = periodStartMillis
            selectedPeriodEndMillis = periodEndMillis
            selectedPeriodNowMillis = nowMillis
            val bucketFormatter = DateTimeFormatter.ofPattern(
                when (bucketUnit) {
                    0 -> "EEE"
                    1 -> "d/M"
                    2 -> "MMM yy"
                    else -> "yyyy"
                },
                Locale.getDefault()
            )
            val fullDateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
            val chartValues = bucketStarts.map { bucketStart ->
                val bucketEnd = when (bucketUnit) {
                    0 -> bucketStart.plusDays(1)
                    1 -> bucketStart.plusWeeks(1)
                    2 -> bucketStart.plusMonths(1)
                    else -> bucketStart.plusYears(1)
                }
                val bucketStartMillis = maxOf(
                    bucketStart.atStartOfDay(zone).toInstant().toEpochMilli(),
                    periodStartMillis
                )
                val bucketEndMillis = minOf(
                    bucketEnd.atStartOfDay(zone).toInstant().toEpochMilli(),
                    periodEndMillis
                )
                val duration = engineSessions.sumOf { session ->
                    durationInRange(session, bucketStartMillis, bucketEndMillis, nowMillis)
                }
                SessionInsightsWeekChartView.DayValue(bucketFormatter.format(bucketStart), duration)
            }
            weekChart.setDays(chartValues)
            val periodRangeLabel = "${fullDateFormatter.format(periodStart)} تا ${fullDateFormatter.format(periodEnd.minusDays(1))}"
            weeklySubtitle.text = when (selectedInsightsPeriod) {
                1 -> "هفتگی • ۴ هفتهٔ تقویمی اخیر"
                2 -> "هفتگی • ۱۲ هفتهٔ تقویمی اخیر"
                3 -> "$periodRangeLabel • ${when (bucketUnit) {
                    0 -> "روزانه"
                    1 -> "هفتگی"
                    2 -> "ماهانه"
                    else -> "سالانه"
                }}"
                else -> "روزانه • ۷ روز اخیر"
            } + " • ${selectedInsightsEngineLabel()}"
            weekChart.contentDescription = bucketStarts.zip(chartValues).joinToString("، ") { (date, value) ->
                val prefix = when (bucketUnit) {
                    0 -> "روز"
                    1 -> "شروع هفته"
                    2 -> "ماه"
                    else -> "سال"
                }
                "$prefix ${fullDateFormatter.format(date)}: ${formatInsightDuration(value.durationMillis)}"
            }
            weeklyEmptyState.text = "مدت اتصالی در این بازه ثبت نشده است."
            weeklyEmptyState.visibility = if (chartValues.none { it.durationMillis > 0L }) View.VISIBLE else View.GONE

            val sessionCountValues = bucketStarts.map { bucketStart ->
                val bucketEnd = when (bucketUnit) {
                    0 -> bucketStart.plusDays(1)
                    1 -> bucketStart.plusWeeks(1)
                    2 -> bucketStart.plusMonths(1)
                    else -> bucketStart.plusYears(1)
                }
                val bucketStartMillis = maxOf(
                    bucketStart.atStartOfDay(zone).toInstant().toEpochMilli(),
                    periodStartMillis
                )
                val bucketEndMillis = minOf(
                    bucketEnd.atStartOfDay(zone).toInstant().toEpochMilli(),
                    periodEndMillis
                )
                val sessionCount = engineSessions.count { session ->
                    session.startedAtMillis >= bucketStartMillis && session.startedAtMillis < bucketEndMillis
                }
                SessionInsightsCountChartView.BucketValue(bucketFormatter.format(bucketStart), sessionCount)
            }
            selectedSessionCountReportLines = bucketStarts.zip(sessionCountValues).map { (bucketStart, value) ->
                val bucketEnd = when (bucketUnit) {
                    0 -> bucketStart.plusDays(1)
                    1 -> bucketStart.plusWeeks(1)
                    2 -> bucketStart.plusMonths(1)
                    else -> bucketStart.plusYears(1)
                }
                val bucketRangeStart = maxOf(bucketStart, periodStart)
                val bucketRangeEnd = minOf(bucketEnd, periodEnd)
                val bucketLabel = when (bucketUnit) {
                    0 -> "روز ${fullDateFormatter.format(bucketStart)}"
                    1 -> "هفته ${fullDateFormatter.format(bucketRangeStart)} تا ${fullDateFormatter.format(bucketRangeEnd.minusDays(1))}"
                    2 -> "ماه ${bucketFormatter.format(bucketStart)}"
                    else -> "سال ${bucketStart.year}"
                }
                "$bucketLabel — ${value.sessionCount} نشست"
            }
            sessionCountChart.setBuckets(sessionCountValues)
            sessionCountSubtitle.text = weeklySubtitle.text
            sessionCountChart.contentDescription = bucketStarts.zip(sessionCountValues).joinToString("، ") { (date, value) ->
                val prefix = when (bucketUnit) {
                    0 -> "روز"
                    1 -> "شروع هفته"
                    2 -> "ماه"
                    else -> "سال"
                }
                "$prefix ${fullDateFormatter.format(date)}: ${value.sessionCount} نشست"
            }
            sessionCountEmptyState.text = "در این بازه نشستی ثبت نشده است."
            sessionCountEmptyState.visibility = if (sessionCountValues.none { it.sessionCount > 0 }) View.VISIBLE else View.GONE

            val comparisonLengthDays = java.time.temporal.ChronoUnit.DAYS.between(periodStart, periodEnd)
                .coerceAtLeast(1L)
            val previousPeriodStart = periodStart.minusDays(comparisonLengthDays)
            val previousPeriodStartMillis = previousPeriodStart.atStartOfDay(zone).toInstant().toEpochMilli()
            val currentPeriodSessionCount = engineSessions.count { session ->
                session.startedAtMillis >= periodStartMillis && session.startedAtMillis < periodEndMillis
            }
            val previousPeriodSessionCount = engineSessions.count { session ->
                session.startedAtMillis >= previousPeriodStartMillis && session.startedAtMillis < periodStartMillis
            }
            val sessionCountChange = currentPeriodSessionCount - previousPeriodSessionCount
            val signedSessionCountChange = when {
                sessionCountChange > 0 -> "+$sessionCountChange"
                sessionCountChange < 0 -> "−${-sessionCountChange}"
                else -> "0"
            }
            val previousPeriodDuration = engineSessions.sumOf { session ->
                durationInRange(session, previousPeriodStartMillis, periodStartMillis, nowMillis)
            }
            val currentPeriodDuration = engineSessions.sumOf { session ->
                durationInRange(session, periodStartMillis, periodEndMillis, nowMillis)
            }
            val durationChange = currentPeriodDuration - previousPeriodDuration
            val signedDurationChange = when {
                durationChange > 0L -> "+${formatInsightDuration(durationChange)}"
                durationChange < 0L -> "−${formatInsightDuration(-durationChange)}"
                else -> formatInsightDuration(0L)
            }
            comparisonCurrentText.text = "دورهٔ انتخاب‌شده (${selectedInsightsEngineLabel()}): ${formatInsightDuration(currentPeriodDuration)}"
            comparisonPreviousText.text = "دورهٔ قبل: ${formatInsightDuration(previousPeriodDuration)}"
            comparisonChangeText.text = "تغییر زمان اتصال: $signedDurationChange"
            comparisonChangeText.setTextColor(
                when {
                    durationChange > 0L -> Color.parseColor("#34D399")
                    durationChange < 0L -> Color.parseColor("#FCA5A5")
                    else -> Color.parseColor("#CBD5E1")
                }
            )
            comparisonPercentageText.text = if (previousPeriodDuration == 0L) {
                "درصد تغییر قابل محاسبه نیست؛ دورهٔ قبل بدون اتصال بوده است."
            } else {
                val percentageChange = durationChange.toDouble() / previousPeriodDuration.toDouble() * 100.0
                "تغییر درصدی: ${String.format(Locale.getDefault(), "%+.1f%%", percentageChange)}"
            }
            comparisonCurrentSessionCountText.text = "نشست‌های دورهٔ انتخاب‌شده: $currentPeriodSessionCount"
            comparisonPreviousSessionCountText.text = "نشست‌های دورهٔ قبل: $previousPeriodSessionCount"
            comparisonSessionCountChangeText.text = "تغییر تعداد نشست‌ها: $signedSessionCountChange نشست"
            comparisonSessionCountChangeText.setTextColor(
                when {
                    sessionCountChange > 0 -> Color.parseColor("#34D399")
                    sessionCountChange < 0 -> Color.parseColor("#FCA5A5")
                    else -> Color.parseColor("#CBD5E1")
                }
            )

            val periodSessions = engineSessions.filter { session ->
                session.startedAtMillis < periodEndMillis && session.endedAtMillis >= periodStartMillis
            }
            val engineGroups = periodSessions.groupBy { it.engine }
                .map { (engine, engineSessions) ->
                    Triple(
                        engine,
                        engineSessions.size,
                        engineSessions.sumOf { session ->
                            durationInRange(session, periodStartMillis, periodEndMillis, nowMillis)
                        }
                    )
                }
                .sortedByDescending { it.third }
            val periodTotalDuration = engineGroups.sumOf { it.third }
            engineCard.removeAllViews()
            if (engineGroups.isEmpty()) {
                engineCard.addView(TextView(this).apply {
                    text = "در این بازه نشست کامل‌شده‌ای وجود ندارد."
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(12), 0, dp(12))
                })
            } else {
                val engineColors = listOf("#A78BFA", "#34D399", "#60A5FA", "#FBBF24", "#F472B6")
                engineGroups.forEachIndexed { index, (engine, engineCount, engineDuration) ->
                    val engineAverageDuration = if (engineCount > 0) engineDuration / engineCount else 0L
                    if (index > 0) {
                        engineCard.addView(View(this).apply {
                            setBackgroundColor(Color.parseColor("#25314B"))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(1)
                            ).apply {
                                topMargin = dp(11)
                                bottomMargin = dp(11)
                            }
                        })
                    }
                    val engineRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                    }
                    engineRow.addView(TextView(this).apply {
                        text = engine
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    engineRow.addView(TextView(this).apply {
                        text = "$engineCount نشست"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#94A3B8"))
                    })
                    engineCard.addView(engineRow)
                    val engineProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = if (periodTotalDuration > 0L) {
                            ((engineDuration.toDouble() / periodTotalDuration.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                        } else 0
                        progressTintList = android.content.res.ColorStateList.valueOf(
                            Color.parseColor(engineColors[index % engineColors.size])
                        )
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(
                            Color.parseColor("#25314B")
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(7)
                        ).apply {
                            topMargin = dp(8)
                            bottomMargin = dp(5)
                        }
                    }
                    engineCard.addView(engineProgress)
                    engineCard.addView(TextView(this).apply {
                        text = "مدت اتصال: ${formatInsightDuration(engineDuration)}"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#AAB7CC"))
                    })
                    engineCard.addView(TextView(this).apply {
                        text = "میانگین مدت هر نشست: ${formatInsightDuration(engineAverageDuration)}"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#AAB7CC"))
                        setPadding(0, dp(3), 0, 0)
                    })
                }
            }
        }
        val durationBands = listOf(
            "کمتر از ۵ دقیقه",
            "۵ تا ۱۵ دقیقه",
            "۱۵ تا ۳۰ دقیقه",
            "۳۰ دقیقه تا ۱ ساعت",
            "۱ تا ۳ ساعت",
            "۳ ساعت و بیشتر"
        )
        fun durationBandIndex(durationMillis: Long): Int = when {
            durationMillis < 5L * 60_000L -> 0
            durationMillis < 15L * 60_000L -> 1
            durationMillis < 30L * 60_000L -> 2
            durationMillis < 60L * 60_000L -> 3
            durationMillis < 3L * 60L * 60_000L -> 4
            else -> 5
        }
        shareInsightsButton.setOnClickListener {
            val periodSessions = selectedEngineSessions().filter { session ->
                session.startedAtMillis < selectedPeriodEndMillis &&
                    session.endedAtMillis >= selectedPeriodStartMillis
            }
            val periodDurationSessions = selectedEngineSessions().filter { session ->
                session.startedAtMillis >= selectedPeriodStartMillis &&
                    session.startedAtMillis < selectedPeriodEndMillis
            }
            val engineGroups = periodSessions.groupBy { it.engine }
                .map { (engine, engineSessions) ->
                    Triple(
                        engine,
                        engineSessions.size,
                        engineSessions.sumOf { session ->
                            durationInRange(
                                session,
                                selectedPeriodStartMillis,
                                selectedPeriodEndMillis,
                                selectedPeriodNowMillis
                            )
                        }
                    )
                }
                .sortedByDescending { it.third }
            val regionGroups = periodSessions.groupBy { it.region }
                .map { (region, regionSessions) ->
                    Triple(
                        region,
                        regionSessions.size,
                        regionSessions.sumOf { session ->
                            durationInRange(
                                session,
                                selectedPeriodStartMillis,
                                selectedPeriodEndMillis,
                                selectedPeriodNowMillis
                            )
                        }
                    )
                }
                .sortedByDescending { it.third }
            val hourlyDurations = hourlyDurationsInRange(
                selectedEngineSessions(),
                selectedPeriodStartMillis,
                selectedPeriodEndMillis,
                selectedPeriodNowMillis
            )
            val busiestHourDuration = hourlyDurations.maxOrNull() ?: 0L
            val busiestHourLabels = if (busiestHourDuration <= 0L) {
                "در این دوره زمان اتصالی ثبت نشده است."
            } else {
                hourlyDurations.indices
                    .filter { hourlyDurations[it] == busiestHourDuration }
                    .joinToString("، ") { hour -> "${hour.toString().padStart(2, '0')}:00" }
            }
            val periodDurationBandCounts = IntArray(durationBands.size)
            periodDurationSessions.forEach { session ->
                val duration = (session.endedAtMillis - session.startedAtMillis).coerceAtLeast(0L)
                periodDurationBandCounts[durationBandIndex(duration)] += 1
            }
            val periodLabel = when (selectedInsightsPeriod) {
                1 -> "۴ هفتهٔ اخیر"
                2 -> "۱۲ هفتهٔ اخیر"
                3 -> "بازهٔ دلخواه"
                else -> "۷ روز اخیر"
            }
            val reportDateFormatter = DateTimeFormatter.ofPattern("yyyy/MM/dd", Locale.getDefault())
            val rangeStart = Instant.ofEpochMilli(selectedPeriodStartMillis).atZone(zone).toLocalDate()
            val rangeEnd = Instant.ofEpochMilli(
                (selectedPeriodEndMillis - 1L).coerceAtLeast(selectedPeriodStartMillis)
            ).atZone(zone).toLocalDate()
            val reportText = buildString {
                appendLine("گزارش آمار اتصال MH VPN")
                appendLine("دورهٔ انتخاب‌شده: $periodLabel")
                appendLine("موتور انتخاب‌شده: ${selectedInsightsEngineLabel()}")
                appendLine("بازه: ${reportDateFormatter.format(rangeStart)} تا ${reportDateFormatter.format(rangeEnd)}")
                appendLine()
                appendLine("تعداد نشست‌ها به تفکیک بازه")
                if (selectedSessionCountReportLines.isEmpty()) {
                    appendLine("نشستی در این دوره ثبت نشده است.")
                } else {
                    selectedSessionCountReportLines.forEach { appendLine("• $it") }
                }
                appendLine()
                appendLine("خلاصهٔ کل")
                appendLine("نشست‌های تکمیل‌شده: ${sessions.size}")
                appendLine("مجموع زمان اتصال: ${formatInsightDuration(totalDuration)}")
                appendLine("میانگین زمان هر نشست: ${formatInsightDuration(averageDuration)}")
                appendLine()
                appendLine("توزیع مدت نشست‌های شروع‌شده در دورهٔ انتخاب‌شده")
                durationBands.forEachIndexed { index, label ->
                    appendLine("• $label — ${periodDurationBandCounts[index]} نشست")
                }
                appendLine()
                appendLine("تفکیک موتور در دورهٔ انتخاب‌شده")
                if (engineGroups.isEmpty()) {
                    appendLine("نشست تکمیل‌شده‌ای در این دوره وجود ندارد.")
                } else {
                    engineGroups.forEach { (engine, count, duration) ->
                        val averageDuration = if (count > 0) duration / count else 0L
                        appendLine(
                            "• $engine — $count نشست، مدت اتصال: ${formatInsightDuration(duration)}، " +
                                "میانگین هر نشست: ${formatInsightDuration(averageDuration)}"
                        )
                    }
                }
                appendLine()
                appendLine("تفکیک منطقه در دورهٔ انتخاب‌شده")
                if (regionGroups.isEmpty()) {
                    appendLine("نشست تکمیل‌شده‌ای در این دوره وجود ندارد.")
                } else {
                    regionGroups.forEach { (region, count, duration) ->
                        val averageDuration = if (count > 0) duration / count else 0L
                        appendLine(
                            "• $region — $count نشست، مدت اتصال: ${formatInsightDuration(duration)}، " +
                                "میانگین هر نشست متداخل: ${formatInsightDuration(averageDuration)}"
                        )
                    }
                }
                appendLine()
                appendLine("تفکیک زمان اتصال بر اساس ساعت محلی")
                appendLine("بیشترین زمان اتصال: $busiestHourLabels")
                for (hour in 0..23) {
                    val nextHour = (hour + 1) % 24
                    appendLine(
                        "${hour.toString().padStart(2, '0')}:00–${nextHour.toString().padStart(2, '0')}:00 — " +
                            formatInsightDuration(hourlyDurations[hour])
                    )
                }
            }
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "گزارش آمار اتصال MH VPN")
                putExtra(Intent.EXTRA_TEXT, reportText)
            }
            startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری آمار اتصال"))
        }
        renderInsightsPeriod()

        content.addView(TextView(this).apply {
            text = "تفکیک بر اساس منطقه"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), 0, dp(2), dp(8))
        })
        val regionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        val regionSubtitle = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(8))
        }
        renderRegionBreakdown = {
            regionCard.removeAllViews()
            regionSubtitle.text = when (selectedInsightsPeriod) {
                1 -> "۴ هفتهٔ تقویمی اخیر • نشست‌های تکمیل‌شده"
                2 -> "۱۲ هفتهٔ تقویمی اخیر • نشست‌های تکمیل‌شده"
                3 -> "${customInsightsRangeLabel()} • نشست‌های تکمیل‌شده"
                else -> "۷ روز اخیر • نشست‌های تکمیل‌شده"
            } + " • ${selectedInsightsEngineLabel()}"
            regionCard.addView(regionSubtitle)

            val regionGroups = selectedEngineSessions().filter { session ->
                session.startedAtMillis < selectedPeriodEndMillis &&
                    session.endedAtMillis > selectedPeriodStartMillis
            }
                .groupBy { it.region }
                .map { (region, regionSessions) ->
                    Triple(
                        region,
                        regionSessions.size,
                        regionSessions.sumOf { session ->
                            durationInRange(
                                session,
                                selectedPeriodStartMillis,
                                selectedPeriodEndMillis,
                                selectedPeriodNowMillis
                            )
                        }
                    )
                }
                .sortedByDescending { it.third }

            if (regionGroups.isEmpty()) {
                regionCard.addView(TextView(this).apply {
                    text = "در این بازه نشست تکمیل‌شده‌ای برای تفکیک منطقه وجود ندارد."
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(12), 0, dp(12))
                })
            } else {
                val periodTotalDuration = regionGroups.sumOf { it.third }
                val regionColors = listOf("#38BDF8", "#34D399", "#A78BFA", "#FBBF24", "#F472B6")
                regionGroups.forEachIndexed { index, (region, regionCount, regionDuration) ->
                    if (index > 0) {
                        regionCard.addView(View(this).apply {
                            setBackgroundColor(Color.parseColor("#25314B"))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(1)
                            ).apply {
                                topMargin = dp(11)
                                bottomMargin = dp(11)
                            }
                        })
                    }
                    val regionRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                    }
                    regionRow.addView(TextView(this).apply {
                        text = region
                        textSize = 12f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.WHITE)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    regionRow.addView(TextView(this).apply {
                        text = "$regionCount نشست"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#94A3B8"))
                    })
                    regionCard.addView(regionRow)
                    val regionProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = if (periodTotalDuration > 0L) {
                            ((regionDuration.toDouble() / periodTotalDuration.toDouble()) * 100.0)
                                .toInt().coerceIn(0, 100)
                        } else 0
                        progressTintList = android.content.res.ColorStateList.valueOf(
                            Color.parseColor(regionColors[index % regionColors.size])
                        )
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(
                            Color.parseColor("#25314B")
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(7)
                        ).apply {
                            topMargin = dp(8)
                            bottomMargin = dp(5)
                        }
                    }
                    regionCard.addView(regionProgress)
                    regionCard.addView(TextView(this).apply {
                        text = "مدت اتصال: ${formatInsightDuration(regionDuration)}"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#AAB7CC"))
                    })
                    val regionAverageDuration = if (regionCount > 0) regionDuration / regionCount else 0L
                    regionCard.addView(TextView(this).apply {
                        text = "میانگین مدت در بازه برای هر نشست: ${formatInsightDuration(regionAverageDuration)}"
                        textSize = 10.5f
                        setTextColor(Color.parseColor("#AAB7CC"))
                        setPadding(0, dp(3), 0, 0)
                    })
                }
            }
        }
        content.addView(regionCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })
        renderRegionBreakdown()

        content.addView(TextView(this).apply {
            text = "اتصال بر اساس ساعت شبانه‌روز"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), 0, dp(2), dp(8))
        })
        val hourlyCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        val hourlySubtitle = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(8))
        }
        renderHourlyPatterns = {
            hourlyCard.removeAllViews()
            hourlySubtitle.text = when (selectedInsightsPeriod) {
                1 -> "۴ هفتهٔ تقویمی اخیر • نشست‌های تکمیل‌شده • زمان محلی"
                2 -> "۱۲ هفتهٔ تقویمی اخیر • نشست‌های تکمیل‌شده • زمان محلی"
                3 -> "${customInsightsRangeLabel()} • نشست‌های تکمیل‌شده • زمان محلی"
                else -> "۷ روز اخیر • نشست‌های تکمیل‌شده • زمان محلی"
            } + " • ${selectedInsightsEngineLabel()}"
            hourlyCard.addView(hourlySubtitle)
            val hourlyDurations = hourlyDurationsInRange(
                selectedEngineSessions(),
                selectedPeriodStartMillis,
                selectedPeriodEndMillis,
                selectedPeriodNowMillis
            )
            val busiestDuration = hourlyDurations.maxOrNull() ?: 0L
            if (busiestDuration <= 0L) {
                hourlyCard.addView(TextView(this).apply {
                    text = "زمان اتصالی برای تفکیک در این دوره ثبت نشده است."
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(12), 0, dp(12))
                })
            } else {
                val busiestHours = hourlyDurations.indices.filter { hourlyDurations[it] == busiestDuration }
                val busiestLabels = busiestHours.joinToString("، ") { hour ->
                    "${hour.toString().padStart(2, '0')}:00"
                }
                hourlyCard.addView(TextView(this).apply {
                    text = "بیشترین زمان اتصال: $busiestLabels"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#67E8F9"))
                    setPadding(0, 0, 0, dp(8))
                })
                for (hour in 0..23) {
                    val duration = hourlyDurations[hour]
                    val isBusiest = duration == busiestDuration
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(dp(8), dp(6), dp(8), dp(6))
                        if (isBusiest) {
                            background = roundedBg(Color.parseColor("#172B40"), 9, Color.parseColor("#28516A"))
                        }
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply {
                            topMargin = dp(2)
                            bottomMargin = dp(2)
                        }
                    }
                    val rowHeader = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                    }
                    rowHeader.addView(TextView(this).apply {
                        val nextHour = (hour + 1) % 24
                        text = "${hour.toString().padStart(2, '0')}:00–${nextHour.toString().padStart(2, '0')}:00"
                        textSize = 10.5f
                        typeface = if (isBusiest) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        setTextColor(if (isBusiest) Color.WHITE else Color.parseColor("#CBD5E1"))
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    rowHeader.addView(TextView(this).apply {
                        text = formatInsightDuration(duration)
                        textSize = 10f
                        setTextColor(Color.parseColor("#AAB7CC"))
                    })
                    row.addView(rowHeader)
                    row.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = ((duration.toDouble() / busiestDuration.toDouble()) * 100.0).toInt().coerceIn(0, 100)
                        progressTintList = android.content.res.ColorStateList.valueOf(
                            Color.parseColor(if (isBusiest) "#22D3EE" else "#5B7CFA")
                        )
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(
                            Color.parseColor("#25314B")
                        )
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(6)
                        ).apply { topMargin = dp(5) }
                    })
                    hourlyCard.addView(row)
                }
            }
        }
        renderHourlyPatterns()
        content.addView(hourlyCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        content.addView(TextView(this).apply {
            text = "الگوی اتصال بر اساس روز و ساعت"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), 0, dp(2), dp(8))
        })
        val weekdayHourCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        val weekdayHourSubtitle = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(8))
        }
        renderWeekdayHourPatterns = {
            weekdayHourCard.removeAllViews()
            weekdayHourSubtitle.text = when (selectedInsightsPeriod) {
                1 -> "۴ هفتهٔ تقویمی اخیر • نشست‌های تکمیل‌شده • زمان محلی"
                2 -> "۱۲ هفتهٔ تقویمی اخیر • نشست‌های تکمیل‌شده • زمان محلی"
                3 -> "${customInsightsRangeLabel()} • نشست‌های تکمیل‌شده • زمان محلی"
                else -> "۷ روز اخیر • نشست‌های تکمیل‌شده • زمان محلی"
            } + " • ${selectedInsightsEngineLabel()}"
            weekdayHourCard.addView(weekdayHourSubtitle)
            val weekdayHourDurations = weekdayHourDurationsInRange(
                selectedEngineSessions(),
                selectedPeriodStartMillis,
                selectedPeriodEndMillis,
                selectedPeriodNowMillis
            )
            var busiestDuration = 0L
            weekdayHourDurations.forEach { dayDurations ->
                dayDurations.forEach { duration ->
                    if (duration > busiestDuration) busiestDuration = duration
                }
            }
            if (busiestDuration <= 0L) {
                weekdayHourCard.addView(TextView(this).apply {
                    text = "نشست تکمیل‌شده‌ای برای این دوره ثبت نشده است."
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(12), 0, dp(12))
                })
            } else {
                val firstDayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek
                val weekdayOrder = (0..6).map { offset ->
                    java.time.DayOfWeek.of((firstDayOfWeek.value - 1 + offset) % 7 + 1)
                }
                val busiestLabels = weekdayOrder.flatMap { day ->
                    (0..23).mapNotNull { hour ->
                        if (weekdayHourDurations[day.value - 1][hour] == busiestDuration) {
                            val hourLabel = "${hour.toString().padStart(2, '0')}:00"
                            "${day.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())} $hourLabel"
                        } else null
                    }
                }
                weekdayHourCard.addView(TextView(this).apply {
                    text = "بیشترین زمان اتصال (${formatInsightDuration(busiestDuration)}): ${busiestLabels.joinToString("، ")}"
                    textSize = 11f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#67E8F9"))
                    setPadding(0, 0, 0, dp(8))
                })
                val matrixScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                }
                val matrix = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                }
                val hourHeader = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                }
                hourHeader.addView(TextView(this).apply {
                    text = "روز"
                    textSize = 9f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    layoutParams = LinearLayout.LayoutParams(dp(42), dp(22))
                })
                for (hour in 0..23) {
                    hourHeader.addView(TextView(this).apply {
                        text = if (hour % 3 == 0) hour.toString().padStart(2, '0') else ""
                        textSize = 8.5f
                        gravity = Gravity.CENTER
                        setTextColor(Color.parseColor("#94A3B8"))
                        layoutParams = LinearLayout.LayoutParams(dp(18), dp(22))
                    })
                }
                matrix.addView(hourHeader)
                weekdayOrder.forEach { day ->
                    val dayRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_LTR
                    }
                    dayRow.addView(TextView(this).apply {
                        text = day.getDisplayName(java.time.format.TextStyle.SHORT, Locale.getDefault())
                        textSize = 9f
                        gravity = Gravity.CENTER_VERTICAL
                        setTextColor(Color.parseColor("#CBD5E1"))
                        layoutParams = LinearLayout.LayoutParams(dp(42), dp(20))
                    })
                    for (hour in 0..23) {
                        val duration = weekdayHourDurations[day.value - 1][hour]
                        val relativeDuration = duration.toDouble() / busiestDuration.toDouble()
                        val cellColor = when {
                            duration <= 0L -> "#1B2538"
                            relativeDuration >= 0.8 -> "#22D3EE"
                            relativeDuration >= 0.45 -> "#1685A1"
                            else -> "#28516A"
                        }
                        val nextHour = (hour + 1) % 24
                        dayRow.addView(TextView(this).apply {
                            contentDescription = "${day.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault())}, " +
                                "${hour.toString().padStart(2, '0')}:00 تا ${nextHour.toString().padStart(2, '0')}:00، " +
                                formatInsightDuration(duration)
                            isFocusable = true
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                            background = roundedBg(Color.parseColor(cellColor), 4)
                            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                                marginStart = dp(1)
                                marginEnd = dp(1)
                            }
                        })
                    }
                    matrix.addView(dayRow, LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        dp(20)
                    ))
                }
                matrixScroll.addView(matrix)
                weekdayHourCard.addView(matrixScroll)
                weekdayHourCard.addView(TextView(this).apply {
                    text = "هر خانه یک ساعت است؛ رنگ روشن‌تر یعنی مدت اتصال بیشتر."
                    textSize = 10f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(8), 0, 0)
                })
            }
        }
        renderWeekdayHourPatterns()
        content.addView(weekdayHourCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        content.addView(TextView(this).apply {
            text = "توزیع مدت نشست‌ها"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#E2E8F0"))
            setPadding(dp(2), 0, dp(2), dp(8))
        })
        val durationDistributionCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131D30"), 17, Color.parseColor("#33445F"))
        }
        val durationDistributionSubtitle = TextView(this).apply {
            textSize = 10.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(8))
        }
        renderDurationDistribution = {
            durationDistributionCard.removeAllViews()
            durationDistributionSubtitle.text = when (selectedInsightsPeriod) {
                1 -> "نشست‌هایی که در ۴ هفتهٔ تقویمی اخیر شروع شده‌اند"
                2 -> "نشست‌هایی که در ۱۲ هفتهٔ تقویمی اخیر شروع شده‌اند"
                3 -> "نشست‌هایی که در بازهٔ ${customInsightsRangeLabel()} شروع شده‌اند"
                else -> "نشست‌هایی که در ۷ روز اخیر شروع شده‌اند"
            } + " • ${selectedInsightsEngineLabel()}"
            durationDistributionCard.addView(durationDistributionSubtitle)

            val periodSessions = selectedEngineSessions().filter { session ->
                session.startedAtMillis >= selectedPeriodStartMillis &&
                    session.startedAtMillis < selectedPeriodEndMillis
            }
            if (periodSessions.isEmpty()) {
                durationDistributionCard.addView(TextView(this).apply {
                    text = "در این بازه نشست تکمیل‌شده‌ای برای توزیع وجود ندارد."
                    textSize = 11.5f
                    gravity = Gravity.CENTER
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(0, dp(12), 0, dp(12))
                })
            } else {
                val durationBandCounts = IntArray(durationBands.size)
                periodSessions.forEach { session ->
                    val duration = (session.endedAtMillis - session.startedAtMillis).coerceAtLeast(0L)
                    durationBandCounts[durationBandIndex(duration)] += 1
                }
                val largestBandCount = durationBandCounts.maxOrNull() ?: 0
                durationBands.forEachIndexed { index, label ->
                    if (index > 0) {
                        durationDistributionCard.addView(View(this).apply {
                            setBackgroundColor(Color.parseColor("#25314B"))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dp(1)
                            ).apply {
                                topMargin = dp(9)
                                bottomMargin = dp(9)
                            }
                        })
                    }
                    val bandRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutDirection = View.LAYOUT_DIRECTION_RTL
                    }
                    bandRow.addView(TextView(this).apply {
                        text = label
                        textSize = 11.5f
                        setTextColor(Color.WHITE)
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    bandRow.addView(TextView(this).apply {
                        text = "${durationBandCounts[index]} نشست"
                        textSize = 10.5f
                        typeface = Typeface.DEFAULT_BOLD
                        setTextColor(Color.parseColor("#A5B4FC"))
                    })
                    durationDistributionCard.addView(bandRow)
                    durationDistributionCard.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = 100
                        progress = if (largestBandCount > 0) {
                            ((durationBandCounts[index].toDouble() / largestBandCount.toDouble()) * 100.0)
                                .toInt().coerceIn(0, 100)
                        } else 0
                        progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#A78BFA"))
                        progressBackgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#25314B"))
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dp(6)
                        ).apply { topMargin = dp(7) }
                    })
                }
            }
        }
        content.addView(durationDistributionCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })
        renderDurationDistribution()

        dialog.setContentView(page)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.parseColor("#0B0F1A")))
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        dialog.window?.statusBarColor = Color.parseColor("#0B0F1A")
        dialog.window?.navigationBarColor = Color.parseColor("#0B0F1A")
    }

    private fun showCountryAndServerDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(18), dp(16), dp(16))
            background = roundedBg(Color.parseColor("#131B2E"), 22, Color.parseColor("#334155"))
        }

        root.addView(TextView(this).apply {
            text = "🌍 انتخاب کشور و سرورها"
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        })

        val searchField = EditText(this).apply {
            hint = "جستجوی کشور یا منطقه"
            textSize = 14f
            setTextColor(Color.parseColor("#E2E8F0"))
            setHintTextColor(Color.parseColor("#94A3B8"))
            inputType = InputType.TYPE_CLASS_TEXT
            isSingleLine = true
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            background = roundedBg(Color.parseColor("#0F172A"), 12, Color.parseColor("#334155"))
        }
        root.addView(searchField, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(10) })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                (resources.displayMetrics.heightPixels * 0.58).toInt()
            )
        }
        val listCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(listCol)
        root.addView(scroll)

        fun populateList() {
            listCol.removeAllViews()
            val savedCountry = NetworkSmartAnalyzer.getSavedRegionFilter(this)
            val countries = listOf(
                "ALL" to "🌐 خودکار (بهترین و سریع‌ترین سرور)",
                "آلمان" to "🇩🇪 آلمان",
                "هلند" to "🇳🇱 هلند",
                "آمریکا" to "🇺🇸 آمریکا",
                "انگلیس" to "🇬🇧 انگلیس",
                "فرانسه" to "🇫🇷 فرانسه",
                "فنلاند" to "🇫🇮 فنلاند",
                "ترکیه" to "🇹🇷 ترکیه",
                "امارات" to "🇦🇪 امارات",
                "کانادا" to "🇨🇦 کانادا",
                "سنگاپور" to "🇸🇬 سنگاپور"
            )
            val query = searchField.text.toString().trim()
            val matchingCountries = countries.filter { it.second.contains(query, ignoreCase = true) }
            val favoriteCodes = favoriteRegionCodes()
            val favoriteCountries = matchingCountries.filter { it.first != "ALL" && it.first in favoriteCodes }
            val servers = AutoConfigHarvester.lastHarvestedList
            val matchingServers = servers.filter { it.country.contains(query, ignoreCase = true) }

            if (query.isNotBlank() && matchingCountries.isEmpty() && matchingServers.isEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "موردی پیدا نشد."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(16), dp(8), dp(16))
                })
                return
            }

            fun addCountryRow(key: String, label: String) {
                val isSelected = savedCountry == key && AutoConfigHarvester.pinnedServer == null
                val row = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    setPadding(dp(12), dp(6), dp(8), dp(6))
                    background = roundedBg(
                        if (isSelected) Color.parseColor("#14332A") else Color.parseColor("#1E293B"),
                        12
                    )
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        AutoConfigHarvester.pinnedServer = null
                        NetworkSmartAnalyzer.setSavedRegionFilter(this@MainActivity, key)
                        refreshUiState()
                        dialog.dismiss()
                        Toast.makeText(this@MainActivity, "انتخاب شد: $label", Toast.LENGTH_SHORT).show()
                    }
                }
                row.addView(TextView(this@MainActivity).apply {
                    text = if (isSelected) "$label  ✓" else label
                    textSize = 13.5f
                    setTextColor(if (isSelected) Color.parseColor("#34D399") else Color.WHITE)
                    typeface = if (isSelected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                })
                if (key != "ALL") {
                    val isFavorite = key in favoriteCodes
                    row.addView(TextView(this@MainActivity).apply {
                        text = if (isFavorite) "★" else "☆"
                        textSize = 21f
                        gravity = Gravity.CENTER
                        setTextColor(
                            if (isFavorite) Color.parseColor("#FBBF24") else Color.parseColor("#94A3B8")
                        )
                        contentDescription = if (isFavorite) "حذف $label از موردعلاقه‌ها" else "افزودن $label به موردعلاقه‌ها"
                        background = roundedBg(Color.parseColor("#0F172A"), 10, Color.parseColor("#334155"))
                        setOnClickListener {
                            val nowFavorite = toggleFavoriteRegion(key)
                            populateList()
                            Toast.makeText(
                                this@MainActivity,
                                if (nowFavorite) "$label به موردعلاقه‌ها اضافه شد." else "$label از موردعلاقه‌ها حذف شد.",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }, LinearLayout.LayoutParams(dp(42), dp(40)).apply { marginStart = dp(8) })
                }
                listCol.addView(row, LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) })
            }

            if (query.isBlank() || favoriteCountries.isNotEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "کشورهای موردعلاقه"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#FBBF24"))
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(4), 0, dp(8))
                })
                if (favoriteCountries.isEmpty()) {
                    listCol.addView(TextView(this).apply {
                        text = "هنوز کشوری به موردعلاقه‌ها اضافه نشده است."
                        textSize = 11.5f
                        setTextColor(Color.parseColor("#94A3B8"))
                        setPadding(dp(4), 0, dp(4), dp(8))
                    })
                } else {
                    favoriteCountries.forEach { (key, label) -> addCountryRow(key, label) }
                }
            }

            if (query.isBlank() || matchingCountries.isNotEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "انتخاب سریع بر اساس کشور:"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#A78BFA"))
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(4), 0, dp(8))
                })
                matchingCountries.forEach { (key, label) -> addCountryRow(key, label) }
            }

            val visibleServers = if (query.isBlank()) servers.take(25) else matchingServers.take(25)
            if (query.isBlank() || matchingServers.isNotEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "سرورهای زنده کشف‌شده (${if (query.isBlank()) servers.size else matchingServers.size} سرور):"
                    textSize = 12.5f
                    setTextColor(Color.parseColor("#38BDF8"))
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(0, dp(12), 0, dp(8))
                })
            }

            if (query.isBlank() && servers.isEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "هنوز فهرستی دریافت نشده؛ دکمهٔ به‌روزرسانی را بزنید."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(6), dp(4), dp(6), dp(10))
                })
            } else {
                for (srv in visibleServers) {
                    val isPinned = AutoConfigHarvester.pinnedServer?.id == srv.id
                    val latency = if (srv.pingMs > 0) "TCP ${srv.pingMs}ms" else "UDP • زمان نامشخص"
                    listCol.addView(TextView(this).apply {
                        text = "${srv.country}  •  $latency" +
                                if (isPinned) "  ✓" else ""
                        textSize = 12.5f
                        setTextColor(if (isPinned) Color.parseColor("#FBBF24") else Color.parseColor("#E2E8F0"))
                        setPadding(dp(12), dp(9), dp(12), dp(9))
                        background = roundedBg(Color.parseColor("#1A2438"), 10)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(5) }
                        setOnClickListener {
                            AutoConfigHarvester.pinnedServer = srv
                            refreshUiState()
                            dialog.dismiss()
                            Toast.makeText(this@MainActivity, "سرور انتخاب شد: ${srv.country}", Toast.LENGTH_SHORT).show()
                        }
                    })
                }
            }
        }

        populateList()
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                populateList()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }

        val btnRefresh = TextView(this).apply {
            text = "🔄 به‌روزرسانی و سنجش اتصال"
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#2563EB"), 12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
            setOnClickListener {
                text = "⏳ در حال دریافت و سنجش..."
                isEnabled = false
                val modeFilter = currentEngineFilterMode()
                bgExecutor.execute {
                    var count = 0
                    try {
                        FreeOfficialCores.isAborted = false
                        AutoConfigHarvester.clearDeadList(this@MainActivity)
                        val fresh = AutoConfigHarvester.harvestAndRankServers(
                            context = this@MainActivity,
                            preferredCountry = "ALL",
                            filterMode = modeFilter,
                            forceRefresh = true
                        ) {}
                        count = fresh.size
                    } catch (_: Throwable) { }
                    mainHandler.post {
                        text = "🔄 به‌روزرسانی و سنجش اتصال"
                        isEnabled = true
                        populateList()
                        if (count > 0) {
                            Toast.makeText(this@MainActivity, "$count سرور تازه آماده شد ✓", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@MainActivity, "سروری دریافت نشد؛ اتصال اینترنت را چک کنید.", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
        }
        btnRow.addView(btnRefresh)

        btnRow.addView(TextView(this).apply {
            text = "بستن"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = roundedBg(Color.parseColor("#1E293B"), 12)
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(btnRow)

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun showSettingsHubDialog() {
        data class SettingEntry(val icon: String, val title: String, val description: String, val action: () -> Unit)
        val items = listOf(
            SettingEntry("🧩", "تقسیم تونل", "انتخاب برنامه‌هایی که از VPN عبور کنند") { showSplitTunnelDialog() },
            SettingEntry("📡", "اشتراک با کامپیوتر", "استفاده از تونل روی شبکهٔ محلی") { showLanShareDialog() },
            SettingEntry("⚖", "بالانسر چندسروره", "انتخاب خودکار مسیر سالم‌تر") { showBalancerDialog() },
            SettingEntry("🛡", "مسدودسازی تبلیغات", "فیلتر تبلیغات و ردیاب‌ها") { showAdBlockDialog() },
            SettingEntry("↻", "تازه‌سازی سرورها", "به‌روزرسانی خودکار فهرست سرورها") { showAutoRefreshDialog() },
            SettingEntry("🛡", "گزارش‌های عیب‌یابی", "ارسال اختیاری گزارش‌های حداقلی؛ خاموش پیش‌فرض") { showDiagnosticsConsentDialog() },
            SettingEntry("◖))", "لرزش و صدای اتصال", "تنظیم بازخورد هنگام اتصال و قطع") { showFeedbackSettingsDialog() },
            SettingEntry("⚙", "موتورها و DNS", "Firefox، DNSTT و تنظیمات DNS") { showModernSettingsDialog() },
            SettingEntry("🧱", "پروفایل WireGuard", "انتخاب یا حذف فایل .conf شخصی") { showWireGuardProfileDialog() },
            SettingEntry("🐻", "حساب TunnelBear", "ایمیل، رمز و انتخاب کشور سرور") { showTunnelBearLoginDialog() }
        )
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(17), dp(18), dp(17), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#131D32"), Color.parseColor("#0D1424"))
            ).apply {
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.parseColor("#344260"))
            }
        }
        val heading = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBlock.addView(TextView(this).apply {
            text = "PREFERENCES"
            textSize = 9f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        })
        titleBlock.addView(TextView(this).apply {
            text = "تنظیمات"
            textSize = 21f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        })
        heading.addView(titleBlock)
        heading.addView(TextView(this).apply {
            text = "×"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C6D1E5"))
            background = roundedBg(Color.parseColor("#202B43"), 14, Color.parseColor("#3C4B6A"))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { dialog.dismiss() }
        })
        page.addView(heading)
        page.addView(TextView(this).apply {
            text = "مدیریت قابلیت‌های اتصال در یکجا"
            textSize = 12f
            setTextColor(Color.parseColor("#8F9EB8"))
            setPadding(0, dp(5), 0, dp(14))
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val announcementNotificationsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = roundedBg(Color.parseColor("#18243A"), 17, Color.parseColor("#2A3955"))
        }
        announcementNotificationsRow.addView(TextView(this).apply {
            text = "🔔"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#B8C4FF"))
            background = roundedBg(Color.parseColor("#273458"), 13)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(11) }
        })
        val announcementNotificationsCopy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        announcementNotificationsCopy.addView(TextView(this).apply {
            text = "اعلان‌های تازه"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        announcementNotificationsCopy.addView(TextView(this).apply {
            text = "نمایش اعلان سیستمی هنگام انتشار خبر جدید"
            textSize = 10.5f
            setTextColor(Color.parseColor("#8291AB"))
            setPadding(0, dp(3), 0, 0)
        })
        announcementNotificationsRow.addView(announcementNotificationsCopy)
        val announcementNotificationsSwitch = Switch(this).apply {
            isChecked = areAnnouncementNotificationsEnabled()
            contentDescription = "اعلان‌های تازه"
            setOnCheckedChangeListener { _, enabled ->
                setAnnouncementNotificationsEnabled(enabled)
                Toast.makeText(
                    this@MainActivity,
                    if (enabled) "اعلان‌های تازه روشن شد" else "اعلان‌های تازه خاموش شد",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
        announcementNotificationsRow.addView(announcementNotificationsSwitch)
        announcementNotificationsRow.setOnClickListener {
            announcementNotificationsSwitch.isChecked = !announcementNotificationsSwitch.isChecked
        }
        list.addView(announcementNotificationsRow, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        val quietHours = AnnouncementAlertManager.quietHours(this)
        val quietHoursCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(11), dp(11), dp(11), dp(11))
            background = roundedBg(Color.parseColor("#18243A"), 17, Color.parseColor("#2A3955"))
        }
        val quietHoursHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        quietHoursHeader.addView(TextView(this).apply {
            text = "🌙"
            textSize = 20f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#B8C4FF"))
            background = roundedBg(Color.parseColor("#273458"), 13)
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(11) }
        })
        val quietHoursCopy = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        quietHoursCopy.addView(TextView(this).apply {
            text = "ساعات سکوت"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        })
        quietHoursCopy.addView(TextView(this).apply {
            text = "اعلان‌های تازه در این بازه پس از پایان ارسال می‌شوند"
            textSize = 10.5f
            setTextColor(Color.parseColor("#8291AB"))
            setPadding(0, dp(3), 0, 0)
        })
        quietHoursHeader.addView(quietHoursCopy)
        val quietHoursSwitch = Switch(this).apply {
            isChecked = quietHours.enabled
            contentDescription = "فعال‌سازی ساعات سکوت اعلان‌ها"
        }
        quietHoursSwitch.setOnCheckedChangeListener { _, enabled ->
            AnnouncementAlertManager.setQuietHoursEnabled(this@MainActivity, enabled)
            Toast.makeText(
                this@MainActivity,
                if (enabled) "ساعات سکوت روشن شد" else "ساعات سکوت خاموش شد",
                Toast.LENGTH_SHORT
            ).show()
        }
        quietHoursHeader.addView(quietHoursSwitch)
        quietHoursCard.addView(quietHoursHeader)
        val quietHoursTimeButton = TextView(this).apply {
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C4B5FD"))
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBg(Color.parseColor("#202B43"), 10, Color.parseColor("#3C4B6A"))
        }
        fun updateQuietHoursTimeButton() {
            val current = AnnouncementAlertManager.quietHours(this@MainActivity)
            fun formatMinuteOfDay(value: Int) = String.format(
                Locale.getDefault(),
                "%02d:%02d",
                value / 60,
                value % 60
            )
            quietHoursTimeButton.text = "بازهٔ سکوت • ${formatMinuteOfDay(current.startMinute)} تا ${formatMinuteOfDay(current.endMinute)}"
        }
        updateQuietHoursTimeButton()
        quietHoursTimeButton.setOnClickListener {
            val current = AnnouncementAlertManager.quietHours(this@MainActivity)
            TimePickerDialog(
                this@MainActivity,
                { _, startHour, startMinute ->
                    TimePickerDialog(
                        this@MainActivity,
                        { _, endHour, endMinute ->
                            AnnouncementAlertManager.setQuietHoursTimes(
                                this@MainActivity,
                                startHour * 60 + startMinute,
                                endHour * 60 + endMinute
                            )
                            updateQuietHoursTimeButton()
                        },
                        current.endMinute / 60,
                        current.endMinute % 60,
                        true
                    ).show()
                },
                current.startMinute / 60,
                current.startMinute % 60,
                true
            ).show()
        }
        quietHoursCard.addView(quietHoursTimeButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            dp(38)
        ).apply { topMargin = dp(9) })
        list.addView(quietHoursCard, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        for ((icon, title, description, action) in items) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(11), dp(11), dp(11), dp(11))
                background = roundedBg(Color.parseColor("#18243A"), 17, Color.parseColor("#2A3955"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }
            row.addView(TextView(this).apply {
                text = icon
                textSize = 20f
                gravity = Gravity.CENTER
                setTextColor(Color.parseColor("#B8C4FF"))
                background = roundedBg(Color.parseColor("#273458"), 13)
                layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(11) }
            })
            val copy = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            copy.addView(TextView(this).apply {
                text = title
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
            })
            copy.addView(TextView(this).apply {
                text = description
                textSize = 10.5f
                setTextColor(Color.parseColor("#8291AB"))
                setPadding(0, dp(3), 0, 0)
            })
            row.addView(copy)
            row.addView(TextView(this).apply {
                text = "‹"
                textSize = 24f
                setTextColor(Color.parseColor("#7787A2"))
                setPadding(dp(5), 0, dp(2), 0)
            })
            list.addView(row)
        }
        scroll.addView(list)
        page.addView(scroll)
        page.addView(TextView(this).apply {
            text = "بستن"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#8E9BB1"))
            setPadding(dp(12), dp(10), dp(12), dp(2))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(page)
        dialog.setCancelable(true)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            (resources.displayMetrics.heightPixels * 0.82).toInt()
        )
    }

    private fun showSmartDiagnosticsDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(22), dp(20), dp(18))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#121B31"), Color.parseColor("#0D1425"))
            ).apply {
                cornerRadius = dp(28).toFloat()
                setStroke(dp(1), Color.parseColor("#344260"))
            }
        }

        val brand = TextView(this).apply {
            text = "MH  /  NETWORK LAB"
            textSize = 10f
            letterSpacing = 0.12f
            setTextColor(Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        }
        page.addView(brand)
        page.addView(TextView(this).apply {
            text = "تحلیل عمیق اینترنت"
            textSize = 23f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(5), 0, dp(4))
        })
        page.addView(TextView(this).apply {
            text = "سنجش چندنمونه‌ای اتصال، پایداری، TLS، DNS و سرعت دانلود"
            textSize = 12f
            setTextColor(Color.parseColor("#9BAAC4"))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, 0, 0, dp(18))
        })

        val scanCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(16))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#263766"), Color.parseColor("#20214A"), Color.parseColor("#17233A"))
            ).apply {
                cornerRadius = dp(22).toFloat()
                setStroke(dp(1), Color.parseColor("#53658F"))
            }
        }
        scanCard.addView(TextView(this).apply {
            text = "◉   اسکن زندهٔ شبکه"
            textSize = 15f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
        })
        val status = TextView(this).apply {
            text = "آماده‌سازی آزمون‌ها..."
            textSize = 13f
            setTextColor(Color.parseColor("#D5DEF2"))
            setPadding(0, dp(14), 0, dp(8))
        }
        scanCard.addView(status)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            progress = 0
            progressDrawable?.setTint(Color.parseColor("#8B9BFF"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(7)
            ).apply { topMargin = dp(2); bottomMargin = dp(8) }
        }
        scanCard.addView(progress)
        val percent = TextView(this).apply {
            text = "۰٪"
            textSize = 11f
            setTextColor(Color.parseColor("#A5B4FC"))
            gravity = Gravity.END
        }
        scanCard.addView(percent)
        page.addView(scanCard)

        page.addView(TextView(this).apply {
            text = "میانهٔ نمونه‌ها برای کاهش اثر جهش‌های لحظه‌ای محاسبه می‌شود. تأخیر تونل از اتصال TCP سنجیده می‌شود، نه از زمان بارگذاری صفحه."
            textSize = 11f
            setTextColor(Color.parseColor("#8291AB"))
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(dp(2), dp(14), dp(2), dp(16))
        })

        val close = TextView(this).apply {
            text = "بستن"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C7D2FE"))
            setPadding(dp(14), dp(11), dp(14), dp(11))
            background = roundedBg(Color.parseColor("#222B43"), 14, Color.parseColor("#3B4968"))
            setOnClickListener { dialog.dismiss() }
        }
        page.addView(close)

        dialog.setContentView(page)
        dialog.setCancelable(true)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.92).toInt(),
            (resources.displayMetrics.heightPixels * 0.72).toInt()
        )

        bgExecutor.execute {
            val report = try {
                NetworkSmartAnalyzer.runFullDiagnostics(this) { step, value ->
                    mainHandler.post {
                        if (dialog.isShowing) {
                            status.text = step
                            progress.progress = value
                            percent.text = "$value٪"
                        }
                    }
                }
            } catch (_: Throwable) {
                null
            }
            mainHandler.post {
                if (isFinishing || isDestroyed || !dialog.isShowing) return@post
                if (report == null) {
                    status.text = "تست کامل نشد؛ اتصال اینترنت را بررسی و دوباره تلاش کن."
                    progress.progress = 0
                    percent.text = "—"
                } else {
                    dialog.dismiss()
                    showDiagnosticsReportDialog(report)
                }
            }
        }
    }

    private fun showDiagnosticsReportDialog(report: NetworkSmartAnalyzer.DiagnosticsReport) {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(16), dp(16), dp(14))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#111B30"), Color.parseColor("#0C1322"))
            ).apply {
                cornerRadius = dp(26).toFloat()
                setStroke(dp(1), Color.parseColor("#344260"))
            }
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val titleBlock = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleBlock.addView(TextView(this).apply {
            text = "NETWORK REPORT"
            textSize = 9.5f
            letterSpacing = 0.14f
            setTextColor(Color.parseColor("#A5B4FC"))
            typeface = Typeface.DEFAULT_BOLD
        })
        titleBlock.addView(TextView(this).apply {
            text = "گزارش هوشمند شبکه"
            textSize = 19f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(3), 0, 0)
        })
        header.addView(titleBlock)
        header.addView(TextView(this).apply {
            text = "×"
            textSize = 24f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#C6D1E5"))
            background = roundedBg(Color.parseColor("#202B43"), 14, Color.parseColor("#3C4B6A"))
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
            setOnClickListener { dialog.dismiss() }
        })
        page.addView(header)

        val verdictColors = when (report.verdictLevel) {
            NetworkSmartAnalyzer.Level.GOOD -> intArrayOf(Color.parseColor("#12483F"), Color.parseColor("#183B4A"))
            NetworkSmartAnalyzer.Level.WARN -> intArrayOf(Color.parseColor("#55401C"), Color.parseColor("#352C38"))
            NetworkSmartAnalyzer.Level.BAD -> intArrayOf(Color.parseColor("#522B3B"), Color.parseColor("#30223A"))
            NetworkSmartAnalyzer.Level.INFO -> intArrayOf(Color.parseColor("#263B64"), Color.parseColor("#242D50"))
        }
        val verdict = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR, verdictColors).apply {
                cornerRadius = dp(20).toFloat()
                setStroke(dp(1), levelColor(report.verdictLevel))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(14); bottomMargin = dp(10) }
        }
        verdict.addView(TextView(this).apply {
            text = "●  نتیجهٔ تحلیل"
            textSize = 10.5f
            setTextColor(levelColor(report.verdictLevel))
            typeface = Typeface.DEFAULT_BOLD
        })
        verdict.addView(TextView(this).apply {
            text = report.verdictTitle
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(5), 0, dp(4))
        })
        verdict.addView(TextView(this).apply {
            text = report.reason
            textSize = 12f
            setTextColor(Color.parseColor("#D0D9E9"))
            setLineSpacing(dp(3).toFloat(), 1f)
        })
        page.addView(verdict)

        val scroll = ScrollView(this).apply {
            isFillViewport = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val metricsColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(2), 0, dp(6))
        }
        var lastGroup = ""
        for (metric in report.metrics) {
            if (metric.group != lastGroup) {
                lastGroup = metric.group
                metricsColumn.addView(TextView(this).apply {
                    text = when (metric.group) {
                        "تأخیر" -> "◌   تأخیر و پایداری"
                        "کیفیت" -> "↗   کیفیت و سرعت"
                        "DNS" -> "⌁   سامانهٔ نام دامنه"
                        else -> "◉   ${metric.group}"
                    }
                    textSize = 12f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#9EAECA"))
                    setPadding(dp(2), dp(12), dp(2), dp(7))
                })
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                setPadding(dp(12), dp(11), dp(12), dp(11))
                background = roundedBg(Color.parseColor("#172238"), 16, Color.parseColor("#2A3955"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7) }
            }
            val marker = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(levelColor(metric.level))
                }
                layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(10) }
            }
            card.addView(marker)
            val copy = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            copy.addView(TextView(this).apply {
                text = metric.title
                textSize = 12.5f
                setTextColor(Color.parseColor("#E8EEF9"))
                typeface = Typeface.DEFAULT_BOLD
            })
            if (metric.hint.isNotBlank()) {
                copy.addView(TextView(this).apply {
                    text = metric.hint
                    textSize = 9.5f
                    setTextColor(Color.parseColor("#8291AB"))
                    setPadding(0, dp(3), 0, 0)
                })
            }
            card.addView(copy)
            card.addView(TextView(this).apply {
                text = metric.value
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(levelColor(metric.level))
                setPadding(dp(8), 0, 0, 0)
            })
            metricsColumn.addView(card)
        }
        metricsColumn.addView(TextView(this).apply {
            text = "زمان‌های تأخیر، اتصال TCP به مقصد را می‌سنجند؛ پینگ ICMP نیستند. نتیجه با VPN روشن، وضعیت مسیر فعال را بازتاب می‌دهد."
            textSize = 10f
            setTextColor(Color.parseColor("#7787A2"))
            setLineSpacing(dp(2).toFloat(), 1f)
            setPadding(dp(2), dp(8), dp(2), dp(4))
        })
        scroll.addView(metricsColumn)
        page.addView(scroll)

        val apply = TextView(this).apply {
            text = "اعمال پیشنهادها"
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(dp(14), dp(13), dp(14), dp(13))
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.parseColor("#7068F5"), Color.parseColor("#4185F4"))
            ).apply { cornerRadius = dp(15).toFloat() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener {
                NetworkSmartAnalyzer.setSavedEngineMode(this@MainActivity, report.recommendedEngine)
                NetworkSmartAnalyzer.setXrayFragmentMode(this@MainActivity, report.recommendedFragment)
                NetworkSmartAnalyzer.setLanternFragmentMode(this@MainActivity, report.recommendedFragment)
                NetworkSmartAnalyzer.setCustomDns(this@MainActivity, report.recommendedDns)
                dialog.dismiss()
                refreshUiState()
                Toast.makeText(this@MainActivity, "تنظیمات پیشنهادی اعمال شد", Toast.LENGTH_SHORT).show()
            }
        }
        page.addView(apply)
        page.addView(TextView(this).apply {
            text = "بستن"
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(Color.parseColor("#8E9BB1"))
            setPadding(dp(12), dp(9), dp(12), dp(2))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(page)
        dialog.setCancelable(true)
        dialog.show()
        dialog.window?.setLayout(
            (resources.displayMetrics.widthPixels * 0.94).toInt(),
            (resources.displayMetrics.heightPixels * 0.88).toInt()
        )
    }

    private fun levelColor(level: NetworkSmartAnalyzer.Level): Int = when (level) {
        NetworkSmartAnalyzer.Level.GOOD -> Color.parseColor("#34D399")
        NetworkSmartAnalyzer.Level.WARN -> Color.parseColor("#FBBF24")
        NetworkSmartAnalyzer.Level.BAD -> Color.parseColor("#F87171")
        NetworkSmartAnalyzer.Level.INFO -> Color.parseColor("#CBD5E1")
    }

    private fun showDnsttSettingsDialog() {
        val cfg = FreeOfficialCores.getDnsttConfig(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        layout.addView(TextView(this).apply {
            text = "DNSTT برای شرایط قطعی اینترنت جهانی (اینترنت ملی) طراحی شده است. مشخصات سرور خود را وارد کنید:"
            textSize = 12.5f
            setPadding(0, 0, 0, dp(12))
        })

        val etDomain = EditText(this).apply {
            hint = "دامنه NS (مثال: t.example.com)"
            setText(cfg.domain)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        val etPubKey = EditText(this).apply {
            hint = "کلید عمومی Public Key (هگز ۶۴ کاراکتری)"
            setText(cfg.publicKey)
            inputType = InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        }
        val etResolver = EditText(this).apply {
            hint = "DNS Resolver (پیش‌فرض: AUTO یا IP دلخواه)"
            setText(cfg.resolver)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }

        layout.addView(etDomain)
        layout.addView(etPubKey)
        layout.addView(etResolver)

        AlertDialog.Builder(this)
            .setTitle("📡 تنظیمات DNSTT")
            .setView(layout)
            .setPositiveButton("ذخیره و انتخاب DNSTT") { _, _ ->
                FreeOfficialCores.saveDnsttConfig(
                    this,
                    etDomain.text.toString(),
                    etPubKey.text.toString(),
                    etResolver.text.toString().ifBlank { "AUTO" }
                )
                NetworkSmartAnalyzer.setSavedEngineMode(this, 3)
                refreshUiState()
                Toast.makeText(this, "تنظیمات DNSTT ذخیره شد ✓", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun fragLabel(mode: Int): String = when (mode) {
        0 -> "خاموش"
        1 -> "استاندارد"
        else -> "شدید"
    }

    private fun showAboutAndUpdateDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(22), dp(20), dp(18))
            background = roundedBg(Color.parseColor("#131B2E"), 24, Color.parseColor("#334155"))
        }

        card.addView(TextView(this).apply {
            text = "درباره MH VPN"
            textSize = 19f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
        })

        card.addView(TextView(this).apply {
            text = "نسخه فعلی: $APP_VERSION\nچندموتوره پرسرعت (Aether WARP • Psiphon • WARP • Argo • Lantern • Firefox • DNSTT • WireGuard)\nمجوز: GNU AGPL v3 • © MH VPN"
            textSize = 12.2f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(16))
        })

        val updateStatusTv = TextView(this).apply {
            text = "برای بررسی انتشار نسخه جدید در گیت‌هاب دکمه زیر را بزنید."
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = roundedBg(Color.parseColor("#1B253B"), 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        card.addView(updateStatusTv)

        val btnDownloadApk = TextView(this).apply {
            text = "⬇️ دانلود مستقیم آپدیت (سازگار با ADM)"
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#10B981"), 14)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        card.addView(btnDownloadApk)

        val btnCheckUpdate = TextView(this).apply {
            text = "🔄 بررسی نسخه جدید"
            textSize = 14f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#6D28D9"), 14)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        card.addView(btnCheckUpdate)

        btnCheckUpdate.setOnClickListener {
            btnCheckUpdate.isEnabled = false
            updateStatusTv.text = "⏳ در حال بررسی آخرین نسخه از گیت‌هاب..."
            btnDownloadApk.visibility = View.GONE

            bgExecutor.execute {
                val res = checkGithubLatestRelease()
                mainHandler.post {
                    btnCheckUpdate.isEnabled = true
                    if (res == null) {
                        updateStatusTv.text = "✕ خطا در اتصال به گیت‌هاب. اینترنت یا VPN را بررسی کنید."
                    } else if (isNewerVersion(res.versionTag, APP_VERSION)) {
                        updateStatusTv.text = "🎉 نسخه جدید ${res.versionTag} منتشر شده است!\nبرای دانلود مستقیم با ADM یا مرورگر دکمه سبز زیر را بزنید."
                        btnDownloadApk.visibility = View.VISIBLE
                        btnDownloadApk.setOnClickListener {
                            openUrl(res.apkUrl.ifBlank { GITHUB_RELEASES_URL })
                        }
                    } else {
                        updateStatusTv.text = "✅ برنامه شما به‌روز است (نسخه $APP_VERSION آخرین نسخه موجود است)."
                    }
                }
            }
        }

        card.addView(TextView(this).apply {
            text = "✈️ عضویت در کانال تلگرام MH VPN"
            textSize = 13.5f
            setTextColor(Color.parseColor("#A78BFA"))
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#1E1B3A"), 12, Color.parseColor("#4C1D95"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
            setOnClickListener { openUrl(TELEGRAM_URL) }
        })

        card.addView(TextView(this).apply {
            text = "بستن"
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(card)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private data class ReleaseInfo(val versionTag: String, val apkUrl: String)

    private fun checkGithubLatestRelease(): ReleaseInfo? {
        return try {
            val client = OkHttpClient.Builder()
                .connectTimeout(7, TimeUnit.SECONDS)
                .readTimeout(8, TimeUnit.SECONDS)
                .build()
            val req = Request.Builder()
                .url(GITHUB_LATEST_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MH-VPN/$APP_VERSION")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                val tag = json.optString("tag_name", "").trim()
                var apkUrl = ""
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.optJSONObject(i) ?: continue
                        val dl = asset.optString("browser_download_url", "")
                        if (dl.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = dl
                            break
                        }
                    }
                }
                if (tag.isBlank()) null else ReleaseInfo(tag, apkUrl)
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun isNewerVersion(remoteTag: String, localVer: String): Boolean {
        val rParts = remoteTag.removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val lParts = localVer.removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Throwable) {
            Toast.makeText(this, "مرورگر یا برنامه مناسب یافت نشد.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun formatSpeed(bps: Long): String {
        return when {
            bps >= 1024 * 1024 -> String.format("%.1f MB/s", bps / (1024.0 * 1024.0))
            bps >= 1024 -> String.format("%.1f KB/s", bps / 1024.0)
            else -> "$bps B/s"
        }
    }

    private fun formatElapsed(sinceMs: Long): String {
        if (sinceMs <= 0L) return "00:00"
        val sec = ((System.currentTimeMillis() - sinceMs) / 1000L).coerceAtLeast(0L)
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) String.format("%02d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    // ── امکانات نسخهٔ ۲.۱.۰ ─────────────────────────────────────────────────────────

    private fun showWireGuardProfileDialog() {
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(20), dp(18), dp(16))
            background = roundedBg(Color.parseColor("#131B2E"), 24, Color.parseColor("#334155"))
        }

        root.addView(TextView(this).apply {
            text = "🧱 پروفایل WireGuard"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        })

        root.addView(TextView(this).apply {
            text = "فایل .conf خودتان را انتخاب کنید. اتصال مستقیم و بدون سرور عمومی برقرار می‌شود."
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        })

        val configured = WireGuardProfile.isConfigured(this)
        root.addView(TextView(this).apply {
            text = if (configured) "وضعیت: پروفایل ذخیره شده ✓" else "وضعیت: پروفایلی ذخیره نشده"
            textSize = 13.5f
            setTextColor(if (configured) Color.parseColor("#34D399") else Color.parseColor("#FBBF24"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        })

        fun actionCard(title: String, enabled: Boolean, onClick: () -> Unit): LinearLayout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
                gravity = Gravity.CENTER
                background = roundedBg(
                    Color.parseColor("#1B253B"), 16, Color.parseColor("#2E3B55")
                )
                alpha = if (enabled) 1f else 0.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9) }
                addView(TextView(this@MainActivity).apply {
                    text = title
                    textSize = 14.5f
                    setTextColor(Color.WHITE)
                    gravity = Gravity.CENTER
                    typeface = Typeface.DEFAULT_BOLD
                })
                setOnClickListener {
                    if (enabled) {
                        dialog.dismiss()
                        onClick()
                    }
                }
            }

        root.addView(actionCard("📂 انتخاب فایل .conf", true) {
            openWireGuardProfileImport(WireGuardProfile.MODE)
        })
        root.addView(actionCard("🗑 حذف پروفایل ذخیره‌شده", configured) {
            WireGuardProfile.remove(this)
            Toast.makeText(this, "پروفایل حذف شد", Toast.LENGTH_SHORT).show()
            showWireGuardProfileDialog()
        })
        root.addView(actionCard("بستن", true) { })

        dialog.setContentView(root)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.90).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun showTunnelBearLoginDialog() {
        TunnelBearAccountScreen(this).show()
    }

    private fun showToggleDialog(
        title: String,
        message: String,
        current: Boolean,
        onApply: (Boolean) -> Unit
    ) {
        val status = if (current) "روشن" else "خاموش"
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("$message\n\nوضعیت فعلی: $status")
            .setPositiveButton(if (current) "خاموش کن" else "روشن کن") { _, _ ->
                onApply(!current)
            }
            .setNegativeButton("بستن", null)
            .show()
    }

    private fun showAdBlockDialog() {
        showToggleDialog(
            "🛡 مسدودسازی تبلیغات",
            "دامنه‌های تبلیغاتی و ردیاب داخل هستهٔ اتصال مسدود می‌شوند. برای اعمال، اتصال را دوباره برقرار کن.",
            AdBlock.isEnabled(this)
        ) { enabled ->
            AdBlock.setEnabled(this, enabled)
            val text = if (enabled) "مسدودسازی تبلیغات روشن شد" else "مسدودسازی تبلیغات خاموش شد"
            Toast.makeText(this, text, Toast.LENGTH_LONG).show()
        }
    }

    private fun showBalancerDialog() {
        showToggleDialog(
            "⚖ بالانسر چندسروره",
            "در موتور WARP چند سرور سالم هم‌زمان داخل هسته قرار می‌گیرند. اگر سرور فعال وسط کار افت کند، ترافیک بدون قطع شدن VPN روی سرور بعدی می‌رود.",
            NetworkSmartAnalyzer.isBalancerEnabled(this)
        ) { enabled ->
            NetworkSmartAnalyzer.setBalancerEnabled(this, enabled)
            val text = if (enabled) "بالانسر روشن شد" else "بالانسر خاموش شد"
            Toast.makeText(this, "$text • برای اعمال، اتصال را دوباره برقرار کن", Toast.LENGTH_LONG).show()
        }
    }

    private fun showAutoRefreshDialog() {
        showToggleDialog(
            "🔄 تازه‌سازی خودکار سرورها",
            "وقتی برنامه باز می‌شود و آخرین تازه‌سازی بیش از ۲ ساعت قبل بوده، فهرست سرورها در پس‌زمینه دوباره خوانده می‌شود تا اتصال بعدی از سرورهای جدیدتر شروع کند.",
            NetworkSmartAnalyzer.isAutoRefreshEnabled(this)
        ) { enabled ->
            NetworkSmartAnalyzer.setAutoRefreshEnabled(this, enabled)
            val text = if (enabled) "تازه‌سازی خودکار روشن شد" else "تازه‌سازی خودکار خاموش شد"
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showDiagnosticsConsentDialog() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        val toggle = Switch(this).apply {
            text = "ارسال گزارش‌های حداقلی"
            textSize = 14f
            setTextColor(Color.WHITE)
            isChecked = DiagnosticsReporter.isEnabled(this@MainActivity)
        }
        content.addView(toggle)
        content.addView(TextView(this).apply {
            text = "با فعال‌سازی، نسخهٔ برنامه، موتور، نتیجه، کد خطای عمومی و مدت اتصال ارسال می‌شود. گزارش‌ها شامل متن لاگ، ایمیل یا اطلاعات حساب، رمز یا کلید، IP، پروفایل VPN، مقصدهای مرور یا محتوای ترافیک نیستند. در نبود اینترنت، حداکثر ۲۴ ساعت در گوشی صف می‌مانند؛ با خاموش‌کردن، صف پاک و ارسال‌های بعدی متوقف می‌شوند."
            textSize = 12f
            setTextColor(Color.parseColor("#AAB7CC"))
            setPadding(0, dp(12), 0, 0)
        })
        toggle.setOnCheckedChangeListener { _, enabled ->
            DiagnosticsReporter.setEnabled(this, enabled)
            Toast.makeText(
                this,
                if (enabled) "ارسال گزارش‌های حداقلی فعال شد" else "ارسال خاموش شد و گزارش‌های صف‌شده پاک شدند",
                Toast.LENGTH_LONG
            ).show()
        }
        AlertDialog.Builder(this)
            .setTitle("گزارش‌های عیب‌یابی")
            .setView(content)
            .setPositiveButton("بستن", null)
            .show()
    }

    private fun showFeedbackSettingsDialog() {
        val options = arrayOf("لرزش هنگام اتصال و قطع", "صدای اتصال و قطع")
        val checked = booleanArrayOf(
            Feedback.isHapticEnabled(this),
            Feedback.isSoundEnabled(this)
        )
        AlertDialog.Builder(this)
            .setTitle("🎚 لرزش و صدا")
            .setMultiChoiceItems(options, checked) { _, which, isChecked ->
                checked[which] = isChecked
            }
            .setPositiveButton("ذخیره") { _, _ ->
                Feedback.setHapticEnabled(this, checked[0])
                Feedback.setSoundEnabled(this, checked[1])
                Toast.makeText(this, "تنظیمات ذخیره شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showSplitTunnelDialog() {
        Toast.makeText(this, "در حال خواندن فهرست برنامه‌ها...", Toast.LENGTH_SHORT).show()
        bgExecutor.execute {
            val pm = packageManager
            val apps = try {
                val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(launcher, 0)
                    .mapNotNull { it.activityInfo?.applicationInfo }
                    .distinctBy { it.packageName }
                    .filter { it.packageName != packageName }
                    .map { info ->
                        val label = runCatching {
                            pm.getApplicationLabel(info).toString()
                        }.getOrDefault(info.packageName)
                        label to info.packageName
                    }
                    .sortedBy { it.first }
            } catch (_: Throwable) {
                emptyList()
            }
            mainHandler.post { buildSplitTunnelDialog(apps) }
        }
    }

    private fun buildSplitTunnelDialog(apps: List<Pair<String, String>>) {
        if (apps.isEmpty()) {
            Toast.makeText(this, "فهرست برنامه‌ها خوانده نشد", Toast.LENGTH_SHORT).show()
            return
        }
        var mode = SplitTunnel.mode(this)
        val selected = HashSet(SplitTunnel.packages(this))

        fun modeTitle(value: Int): String = when (value) {
            SplitTunnel.MODE_EXCLUDE -> "حالت: برنامه‌های انتخاب‌شده بدون VPN"
            SplitTunnel.MODE_INCLUDE -> "حالت: فقط برنامه‌های انتخاب‌شده با VPN"
            else -> "حالت: همهٔ برنامه‌ها از VPN عبور می‌کنند"
        }

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        val modeText = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#7DD3FC"))
            typeface = Typeface.DEFAULT_BOLD
            text = modeTitle(mode)
            setPadding(dp(2), dp(2), dp(2), dp(6))
            setOnClickListener {
                mode = (mode + 1) % 3
                text = modeTitle(mode)
            }
        }
        root.addView(modeText)
        root.addView(TextView(this).apply {
            text = "برای تغییر حالت لمس کن، سپس برنامه‌ها را تیک بزن."
            textSize = 11f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(dp(2), 0, dp(2), dp(10))
        })

        val boxes = ArrayList<Pair<String, android.widget.CheckBox>>()
        for ((label, pkg) in apps) {
            val box = android.widget.CheckBox(this).apply {
                text = label
                textSize = 12.5f
                setTextColor(Color.parseColor("#E2E8F0"))
                isChecked = selected.contains(pkg)
            }
            boxes.add(pkg to box)
            root.addView(box)
        }
        scroll.addView(root)

        AlertDialog.Builder(this)
            .setTitle("🧩 تقسیم تونل")
            .setView(scroll)
            .setPositiveButton("ذخیره") { _, _ ->
                SplitTunnel.setMode(this, mode)
                val chosen = boxes.filter { it.second.isChecked }.map { it.first }.toSet()
                SplitTunnel.setPackages(this, chosen)
                Toast.makeText(
                    this,
                    "تقسیم تونل ذخیره شد • ${SplitTunnel.modeLabel(this)}",
                    Toast.LENGTH_LONG
                ).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    private fun showLanShareDialog() {
        val running = LanShare.isRunning
        val socksPort = MhVpnService.activeSocksPort
        val address = LanShare.addressForShare()

        val message = buildString {
            appendLine("یک پروکسی روی شبکهٔ محلی باز می‌شود تا کامپیوتر یا تبلت هم از اینترنت VPN استفاده کند.")
            appendLine()
            if (running) {
                appendLine("وضعیت: فعال ✅")
                appendLine("پورت: ${LanShare.port}")
                appendLine()
                appendLine("در کامپیوتر: Settings ← Network ← Proxy ← Manual")
                append("HTTP Proxy: ${address ?: "IP گوشی"}")
            } else {
                appendLine("وضعیت: خاموش")
                append("برای فعال کردن، اول VPN را وصل کن.")
            }
        }

        val builder = AlertDialog.Builder(this)
            .setTitle("📡 اشتراک با کامپیوتر")
            .setMessage(message)
            .setNeutralButton("کپی آدرس") { _, _ ->
                val text = LanShare.addressForShare()
                if (text.isNullOrBlank()) {
                    Toast.makeText(this, "آدرس محلی پیدا نشد", Toast.LENGTH_SHORT).show()
                } else {
                    runCatching {
                        val clipboard = getSystemService(android.content.ClipboardManager::class.java)
                        clipboard?.setPrimaryClip(
                            android.content.ClipData.newPlainText("MH VPN", text)
                        )
                    }
                    Toast.makeText(this, "آدرس کپی شد: $text", Toast.LENGTH_LONG).show()
                }
            }
            .setNegativeButton("بستن", null)

        if (running) {
            builder.setPositiveButton("توقف اشتراک") { _, _ ->
                LanShare.stop()
                Toast.makeText(this, "اشتراک متوقف شد", Toast.LENGTH_SHORT).show()
            }
        } else {
            builder.setPositiveButton("شروع اشتراک") { _, _ ->
                if (MhVpnService.currentState != MhVpnService.STATE_CONNECTED || socksPort <= 0) {
                    Toast.makeText(this, "اول VPN را وصل کن", Toast.LENGTH_LONG).show()
                } else if (LanShare.start(socksPort)) {
                    Toast.makeText(
                        this,
                        "اشتراک فعال شد: ${LanShare.addressForShare() ?: "IP گوشی"}:${LanShare.port}",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    Toast.makeText(this, "راه‌اندازی پروکسی ناموفق بود", Toast.LENGTH_LONG).show()
                }
            }
        }
        builder.show()
    }

    private class FlagLionSunView(context: Context) : View(context) {
        private val clipPath = Path()
        private val clipRect = RectF()
        private val grayFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
        private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            colorFilter = grayFilter
        }
        private val greenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#239F40") }
        private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F8FAFC") }
        private val redPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#DA0000") }
        private val dstRect = RectF()
        private val srcRect = Rect()
        private var isConnectedVisual = false

        private val flagBitmap: Bitmap? = run {
            val resId = context.resources.getIdentifier("flag_lion_sun", "drawable", context.packageName)
            if (resId != 0) {
                try { BitmapFactory.decodeResource(context.resources, resId) } catch (_: Throwable) { null }
            } else null
        }

        fun setConnectedState(connected: Boolean) {
            if (isConnectedVisual == connected) return
            isConnectedVisual = connected
            bitmapPaint.colorFilter = if (connected) null else grayFilter
            greenPaint.color = if (connected) Color.parseColor("#239F40") else Color.parseColor("#6B7280")
            whitePaint.color = if (connected) Color.parseColor("#F8FAFC") else Color.parseColor("#D1D5DB")
            redPaint.color = if (connected) Color.parseColor("#DA0000") else Color.parseColor("#4B5563")
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            val corner = h / 2f

            canvas.save()
            clipPath.reset()
            clipRect.set(0f, 0f, w, h)
            clipPath.addRoundRect(clipRect, corner, corner, Path.Direction.CW)
            canvas.clipPath(clipPath)

            val bmp = flagBitmap
            if (bmp != null) {
                val viewAspect = w / h
                val bmpAspect = bmp.width.toFloat() / bmp.height.toFloat()
                if (bmpAspect > viewAspect) {
                    val cropW = (bmp.height * viewAspect).toInt().coerceIn(1, bmp.width)
                    val left = (bmp.width - cropW) / 2
                    srcRect.set(left, 0, left + cropW, bmp.height)
                } else {
                    val cropH = (bmp.width / viewAspect).toInt().coerceIn(1, bmp.height)
                    val top = (bmp.height - cropH) / 2
                    srcRect.set(0, top, bmp.width, top + cropH)
                }
                dstRect.set(0f, 0f, w, h)
                canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint)
            } else {
                canvas.drawRect(0f, 0f, w, h / 3f, greenPaint)
                canvas.drawRect(0f, h / 3f, w, 2f * h / 3f, whitePaint)
                canvas.drawRect(0f, 2f * h / 3f, w, h, redPaint)
            }

            canvas.restore()
        }
    }
}
