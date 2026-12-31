package com.mhvpn.app

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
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
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_VERSION = BuildConfig.VERSION_NAME
        private const val TELEGRAM_URL = "https://t.me/mhvpn_official"
        private const val GITHUB_LATEST_API = "https://api.github.com/repos/rahmaniimani09-wq/MH-VPN/releases/latest"
        private const val GITHUB_RELEASES_URL = "https://github.com/rahmaniimani09-wq/MH-VPN/releases"
        /** فاصلهٔ تازه‌سازی خودکار فهرست سرورها هنگام باز بودن برنامه. */
        private const val AUTO_REFRESH_INTERVAL_MS = 10 * 60 * 1000L
        /** در بازگشت به برنامه، اگر فهرست از این مدت قدیمی‌تر باشد در پس‌زمینه تازه می‌شود. */
        private const val RESUME_REFRESH_INTERVAL_MS = 3 * 60 * 1000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newCachedThreadPool()
    private val serverRefreshRunning = AtomicBoolean(false)
    private val backgroundRefreshRunnable = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed) return
            maybeRefreshServersInBackground(force = false)
            mainHandler.postDelayed(this, AUTO_REFRESH_INTERVAL_MS)
        }
    }

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var splashOverlay: LinearLayout
    private lateinit var splashStatusText: TextView
    private lateinit var splashProgress: ProgressBar
    private lateinit var btnBellTop: TextView
    private lateinit var tvEngineValue: TextView
    private lateinit var tvServerValue: TextView
    private lateinit var tvStatusMain: TextView
    private lateinit var tvDownSpeed: TextView
    private lateinit var tvUpSpeed: TextView
    private lateinit var tvPingValue: TextView
    private lateinit var tvTimerValue: TextView
    private lateinit var tvLogBox: TextView
    private lateinit var mainPageScroll: ScrollView
    private lateinit var logScrollView: ScrollView
    private lateinit var tvLogToggle: TextView
    private lateinit var btnConnectOuter: FrameLayout
    private lateinit var pulseRingView: View
    private lateinit var flagView: FlagLionSunView
    private lateinit var btnSwitchServer: TextView
    private lateinit var speedChartView: SpeedChartView
    private var lastFeedbackState = MhVpnService.currentState

    private var logsExpanded = false
    private var logAutoScroll = true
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
        clearRetiredTunnelData()
        supportActionBar?.hide()
        val systemBarColor = Color.parseColor("#0B0F1A")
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

    private fun clearLegacyPersonalData() {
        val prefs = getSharedPreferences("mh_vpn_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("legacy_personal_data_removed_v1", false)) return
        getSharedPreferences("mh_vpn_personal_configs_v1", Context.MODE_PRIVATE).edit().clear().apply()
        getSharedPreferences("mh_vpn_subscription_v1", Context.MODE_PRIVATE).edit().clear().apply()
        prefs.edit().putBoolean("legacy_personal_data_removed_v1", true).apply()
    }

    private fun clearRetiredTunnelData() {
        val prefs = getSharedPreferences("mh_vpn_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("retired_tunnel_data_removed_v1", false)) return
        getSharedPreferences("mh_vpn_tunnelbear_v1", Context.MODE_PRIVATE).edit().clear().apply()
        runCatching { java.io.File(noBackupFilesDir, "tunnelbear").deleteRecursively() }
        prefs.edit().putBoolean("retired_tunnel_data_removed_v1", true).apply()
    }

    override fun onResume() {
        super.onResume()
        refreshUiState()
        mainHandler.removeCallbacks(backgroundRefreshRunnable)
        maybeRefreshServersInBackground(force = false)
        mainHandler.postDelayed(backgroundRefreshRunnable, AUTO_REFRESH_INTERVAL_MS)
    }

    override fun onPause() {
        mainHandler.removeCallbacks(backgroundRefreshRunnable)
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(backgroundRefreshRunnable)
        MhVpnService.stateListener = null
        MhVpnService.logListener = null
        stopPulseAnimation()
        super.onDestroy()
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

        splashOverlay = buildSplashOverlay()
        rootFrame.addView(splashOverlay)

        return rootFrame
    }

    private fun buildSplashOverlay(): LinearLayout {
        val yaldaTheme = false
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
        val ownsRefresh = serverRefreshRunning.compareAndSet(false, true)

        fun updateSplash(message: String, percent: Int) {
            mainHandler.post {
                if (finished.get() || isFinishing || isDestroyed) return@post
                splashStatusText.text = message
                splashProgress.progress = percent.coerceIn(0, 100)
            }
        }

        fun dismissSplash(finalMessage: String) {
            mainHandler.post {
                if (finished.compareAndSet(false, true)) {
                    splashProgress.progress = 100
                    splashStatusText.text = finalMessage
                    splashOverlay.animate()
                        .alpha(0f)
                        .setDuration(300)
                        .withEndAction { splashOverlay.visibility = View.GONE }
                        .start()
                }
            }
        }

        splashProgress.progress = 2
        splashStatusText.text = "در حال بررسی فهرست سرورها..."
        if (!ownsRefresh) {
            updateSplash("فهرست سرورها در حال به‌روزرسانی است...", 65)
            mainHandler.postDelayed({ dismissSplash("آماده اتصال") }, 650)
            return
        }

        bgExecutor.execute {
            var finalMessage = "آماده اتصال"
            try {
                FreeOfficialCores.isAborted = false
                val stale = AutoConfigHarvester.lastHarvestAtMs <= 0L ||
                    System.currentTimeMillis() - AutoConfigHarvester.lastHarvestAtMs > RESUME_REFRESH_INTERVAL_MS
                val refreshNow = AutoConfigHarvester.lastHarvestedList.isEmpty() ||
                    (NetworkSmartAnalyzer.isAutoRefreshEnabled(this@MainActivity) && stale)
                if (refreshNow) {
                    val result = AutoConfigHarvester.harvestAndRankServers(
                        context = this@MainActivity,
                        preferredCountry = "ALL",
                        filterMode = currentEngineFilterMode(),
                        forceRefresh = true,
                        onProgress = { msg ->
                            mainHandler.post {
                                if (!finished.get() && !isFinishing && !isDestroyed) {
                                    splashStatusText.text = msg
                                }
                            }
                        },
                        onProgressDetail = { msg, percent ->
                            updateSplash(msg, percent)
                        }
                    )
                    finalMessage = if (result.isNotEmpty()) {
                        "✓ ${result.size} سرور برتر آماده شد • ${AutoConfigHarvester.lastHarvestHealthyCount} سرور سالم"
                    } else {
                        "فعلاً سروری دریافت نشد؛ منابع بعداً دوباره بررسی می‌شوند"
                    }
                } else {
                    val count = AutoConfigHarvester.lastHarvestedList.size
                    updateSplash("✓ فهرست سرورها تازه است ($count سرور)", 100)
                    finalMessage = "آماده اتصال • $count سرور در حافظه"
                }
            } catch (t: Throwable) {
                finalMessage = "خطا در دریافت سرورها: ${t.message ?: t.javaClass.simpleName}"
            } finally {
                serverRefreshRunning.set(false)
            }
            mainHandler.postDelayed({ dismissSplash(finalMessage) }, 350)
        }
    }

    private fun maybeRefreshServersInBackground(force: Boolean) {
        if (isFinishing || isDestroyed) return
        if (MhVpnService.currentState != MhVpnService.STATE_DISCONNECTED) return
        if (!force && !NetworkSmartAnalyzer.isAutoRefreshEnabled(this)) return
        val age = System.currentTimeMillis() - AutoConfigHarvester.lastHarvestAtMs
        val needsRefresh = AutoConfigHarvester.lastHarvestedList.isEmpty() ||
            AutoConfigHarvester.lastHarvestAtMs <= 0L ||
            age > RESUME_REFRESH_INTERVAL_MS
        if (!force && !needsRefresh) return
        if (!serverRefreshRunning.compareAndSet(false, true)) return

        bgExecutor.execute {
            try {
                if (MhVpnService.currentState != MhVpnService.STATE_DISCONNECTED) return@execute
                AutoConfigHarvester.harvestAndRankServers(
                    context = this@MainActivity,
                    preferredCountry = "ALL",
                    filterMode = currentEngineFilterMode(),
                    forceRefresh = true,
                    onProgress = { msg ->
                        MhVpnService.appendLog("🔄 تازه‌سازی سرورها: $msg")
                    }
                )
            } catch (_: Throwable) {
            } finally {
                serverRefreshRunning.set(false)
            }
        }
    }

    private fun currentEngineFilterMode(): String = when (NetworkSmartAnalyzer.getSavedEngineMode(this)) {
        1 -> "REALITY"
        2 -> "CDN_WS"
        4 -> "SINGBOX"
        else -> "ALL"
    }

    private fun buildMainContent(): View {
        val yaldaTheme = false
        mainPageScroll = ScrollView(this).apply {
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

        btnBellTop = TextView(this).apply {
            text = "📰"
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = roundedBg(Color.parseColor("#1E293B"), 14, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply { marginEnd = dp(8) }
            setOnClickListener { showNewsCenterDialog() }
        }
        topBar.addView(btnBellTop)

        val btnCountriesTop = TextView(this).apply {
            text = "🌍"
            textSize = 20f
            gravity = Gravity.CENTER
            background = roundedBg(Color.parseColor("#1E293B"), 14, Color.parseColor("#334155"))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
            setOnClickListener { showCountryAndServerDialog() }
        }
        topBar.addView(btnCountriesTop)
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
                    WarpWireGuardEngine.MODE -> showWarpCleanIpScanner()
                    6 -> Toast.makeText(this@MainActivity, "Aether به‌صورت خودکار بهترین سرور کلودفلر را اسکن می‌کند.", Toast.LENGTH_SHORT).show()
                    TorVpnEngine.MODE -> Toast.makeText(this@MainActivity, "Tor از پل‌های obfs4 داخلی استفاده می‌کند.", Toast.LENGTH_SHORT).show()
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

        tvLogToggle = TextView(this).apply {
            text = "📋 گزارش زنده اتصال ▾"
            textSize = 13f
            setTextColor(Color.parseColor("#94A3B8"))
            typeface = Typeface.DEFAULT_BOLD
            setOnClickListener {
                val previousPageScroll = mainPageScroll.scrollY
                logsExpanded = !logsExpanded
                logScrollView.visibility = if (logsExpanded) View.VISIBLE else View.GONE
                text = if (logsExpanded) "📋 گزارش زنده اتصال ▴" else "📋 گزارش زنده اتصال ▾"
                if (logsExpanded) {
                    // Scroll only the log box to the newest line; the outer VPN page stays where it was.
                    logAutoScroll = true
                    logScrollView.post {
                        followLogsToBottom()
                        mainPageScroll.scrollTo(0, previousPageScroll)
                    }
                    mainPageScroll.post {
                        mainPageScroll.scrollTo(0, previousPageScroll)
                        mainPageScroll.postOnAnimation {
                            mainPageScroll.scrollTo(0, previousPageScroll)
                        }
                    }
                }
            }
        }
        logCard.addView(tvLogToggle)

        val logActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        logActions.addView(TextView(this).apply {
            text = "📋 کپی کامل گزارش"
            textSize = 11.5f
            setTextColor(Color.parseColor("#BFDBFE"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(Color.parseColor("#0F293D"), 10, Color.parseColor("#0284C7"))
            setOnClickListener { copyLogsToClipboard() }
        })
        logActions.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        })
        logActions.addView(TextView(this).apply {
            text = "🧹 پاک کردن"
            textSize = 11.5f
            setTextColor(Color.parseColor("#FCA5A5"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(Color.parseColor("#3B1B29"), 10, Color.parseColor("#7F1D1D"))
            setOnClickListener {
                MhVpnService.clearLogs()
                refreshLogBox()
                Toast.makeText(this@MainActivity, "گزارش پاک شد", Toast.LENGTH_SHORT).show()
            }
        })
        logCard.addView(logActions)

        logScrollView = ScrollView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(185)
            ).apply { topMargin = dp(8) }
            setOnScrollChangeListener { view, _, scrollY, _, _ ->
                val childHeight = (view as ScrollView).getChildAt(0)?.height ?: 0
                val distanceFromBottom = childHeight - (scrollY + view.height)
                logAutoScroll = distanceFromBottom <= dp(24)
            }
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                false
            }
        }
        tvLogBox = TextView(this).apply {
            text = "آماده شروع اتصال..."
            textSize = 11.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            setLineSpacing(dp(3).toFloat(), 1f)
            setTextIsSelectable(true)
        }
        logScrollView.addView(tvLogBox)
        logCard.addView(logScrollView)
        container.addView(logCard)

        mainPageScroll.addView(container)
        return mainPageScroll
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
        addDrawerItem("📰 اخبار کانال MH VPN") { showNewsCenterDialog() }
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
        } else if (mode == DxtunEngine.MODE) {
            // dxtun is a built-in tunnel engine; no extra configuration needed.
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

    private fun isLogAtBottom(): Boolean {
        if (!::logScrollView.isInitialized) return true
        val childHeight = logScrollView.getChildAt(0)?.height ?: return true
        val distanceFromBottom = childHeight - (logScrollView.scrollY + logScrollView.height)
        return distanceFromBottom <= dp(24)
    }

    private fun scrollLogsToBottom() {
        if (!::logScrollView.isInitialized) return
        val childHeight = logScrollView.getChildAt(0)?.height ?: return
        val target = (childHeight - logScrollView.height).coerceAtLeast(0)
        if (logScrollView.scrollY != target) {
            logScrollView.scrollTo(0, target)
        }
    }

    private fun followLogsToBottom() {
        if (!::logScrollView.isInitialized) return
        logScrollView.post {
            if (!logAutoScroll) return@post
            scrollLogsToBottom()
            logScrollView.postOnAnimation {
                if (logAutoScroll) scrollLogsToBottom()
            }
        }
    }

    private fun refreshLogBox() {
        if (!::tvLogBox.isInitialized) return
        val text = if (MhVpnService.logLines.isEmpty()) "آماده شروع اتصال..."
        else MhVpnService.logLines.joinToString("\n")
        val followTail = logsExpanded && (logAutoScroll || isLogAtBottom())
        tvLogBox.text = text
        if (::logScrollView.isInitialized && followTail) {
            logAutoScroll = true
            followLogsToBottom()
        }
    }

    private fun copyLogsToClipboard() {
        val allLogs = if (MhVpnService.logLines.isEmpty()) "گزارشی برای کپی وجود ندارد."
        else MhVpnService.logLines.joinToString("\n")
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("MH VPN connection log", allLogs))
        Toast.makeText(this, "${MhVpnService.logLines.size} خط گزارش کپی شد", Toast.LENGTH_SHORT).show()
    }

    private fun showNewsCenterDialog() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(16), dp(18), dp(14))
            background = roundedBg(Color.parseColor("#131B2E"), 22, Color.parseColor("#334155"))
        }
        root.addView(TextView(this).apply {
            text = "📰 اخبار و اطلاعیه‌ها"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(6))
        })
        root.addView(TextView(this).apply {
            text = "آخرین خبرهای MH VPN"
            textSize = 11.5f
            setTextColor(Color.parseColor("#94A3B8"))
            setPadding(0, 0, 0, dp(10))
        })

        val status = TextView(this).apply {
            textSize = 12.5f
            setTextColor(Color.parseColor("#CBD5E1"))
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(18), dp(8), dp(18))
        }
        val progress = ProgressBar(this).apply { visibility = View.GONE }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val listScroll = ScrollView(this).apply {
            addView(list)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(330)
            )
        }
        root.addView(progress, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { gravity = Gravity.CENTER })
        root.addView(status)
        root.addView(listScroll)

        val dialog = AlertDialog.Builder(this).setView(root).create()
        fun render(result: Result<List<NewsCenter.Item>>) {
            progress.visibility = View.GONE
            list.removeAllViews()
            val items = result.getOrNull()
            when {
                result.isFailure -> status.text = "خبرها دریافت نشد؛ اتصال را بررسی و دوباره تلاش کنید."
                items.isNullOrEmpty() -> status.text = "فعلاً خبری برای نمایش نیست."
                else -> {
                    status.text = ""
                    items.forEach { item ->
                        val card = LinearLayout(this@MainActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            setPadding(dp(12), dp(11), dp(12), dp(10))
                            background = roundedBg(Color.parseColor("#1B253B"), 14, Color.parseColor("#2E3B55"))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply { bottomMargin = dp(8) }
                        }
                        card.addView(TextView(this@MainActivity).apply {
                            text = item.body
                            textSize = 13f
                            setTextColor(Color.WHITE)
                            setTextIsSelectable(true)
                            setLineSpacing(dp(3).toFloat(), 1f)
                        })
                        if (item.publishedAt > 0L) {
                            card.addView(TextView(this@MainActivity).apply {
                                text = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault())
                                    .format(Date(item.publishedAt))
                                textSize = 10.5f
                                setTextColor(Color.parseColor("#94A3B8"))
                                setPadding(0, dp(7), 0, 0)
                            })
                        }
                        list.addView(card)
                    }
                }
            }
        }
        fun refresh() {
            status.text = "در حال دریافت خبرها..."
            progress.visibility = View.VISIBLE
            list.removeAllViews()
            NewsCenter.fetch { result ->
                mainHandler.post {
                    if (!isFinishing && !isDestroyed && dialog.isShowing) render(result)
                }
            }
        }
        val automaticRefresh = object : Runnable {
            override fun run() {
                if (dialog.isShowing && !isFinishing && !isDestroyed) {
                    refresh()
                    mainHandler.postDelayed(this, 120_000L)
                }
            }
        }

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        actions.addView(TextView(this).apply {
            text = "تازه‌سازی"
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundedBg(Color.parseColor("#4338CA"), 12, Color.parseColor("#6366F1"))
            setOnClickListener { refresh() }
        })
        actions.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        actions.addView(TextView(this).apply {
            text = "بستن"
            textSize = 13f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { dialog.dismiss() }
        })
        root.addView(actions)
        dialog.setOnDismissListener { mainHandler.removeCallbacks(automaticRefresh) }
        dialog.show()
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        refresh()
        mainHandler.postDelayed(automaticRefresh, 120_000L)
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
            Triple(5, "🦊 Firefox VPN", "تونل موزیلا • نیاز به ورود به حساب Firefox"),
            Triple(TorVpnEngine.MODE, "🧅 Tor (OnionHop)", "پل‌های obfs4 • تونل IPv4 • UDP و IPv6 عبور نمی‌کنند"),
            Triple(DxtunEngine.MODE, "🔧 dxtun (Tunnel)", "هستهٔ Go split-tunnel • کمک به بهبود اتصال"),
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
            text = "⚙️ تنظیمات و موتورها"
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
                text = if (fxLoggedIn) "🟢 وارد شده: ${fxEmail.ifBlank { "حساب فعال" }}" else "تونل موزیلا • ورود مستقیم با مرورگر درون برنامه"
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

        fun handleWebChannelMessage(raw: String) {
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

        fun isAllowedFirefoxPage(url: String?): Boolean {
            val uri = runCatching { Uri.parse(url ?: "") }.getOrNull() ?: return false
            return uri.scheme.equals("https", ignoreCase = true) &&
                uri.host.equals("accounts.firefox.com", ignoreCase = true) &&
                (uri.port == -1 || uri.port == 443) && uri.userInfo == null
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            userAgentString = FirefoxVpnEngine.BROWSER_USER_AGENT
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                webView,
                "MhFxaBridge",
                setOf("https://accounts.firefox.com"),
                object : WebViewCompat.WebMessageListener {
                    override fun onPostMessage(
                        view: WebView,
                        message: WebMessageCompat,
                        sourceOrigin: Uri,
                        isMainFrame: Boolean,
                        replyProxy: androidx.webkit.JavaScriptReplyProxy
                    ) {
                        if (!isMainFrame || !sourceOrigin.scheme.equals("https", true) ||
                            !sourceOrigin.host.equals("accounts.firefox.com", true) ||
                            (sourceOrigin.port != -1 && sourceOrigin.port != 443)
                        ) return
                        handleWebChannelMessage(message.data ?: return)
                    }
                }
            )
        } else {
            tvBanner.text = "نسخهٔ WebView این گوشی از پل امن ورود پشتیبانی نمی‌کند؛ آن را به‌روزرسانی کنید."
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest): Boolean =
                !isAllowedFirefoxPage(request.url.toString())

            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean =
                !isAllowedFirefoxPage(url)

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                if (!isAllowedFirefoxPage(url)) {
                    view?.stopLoading()
                    return
                }
                progress.visibility = View.VISIBLE
                view?.evaluateJavascript(FirefoxVpnEngine.WEBCHANNEL_HOOK_JS, null)
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (!isAllowedFirefoxPage(url)) return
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

            listCol.addView(TextView(this).apply {
                text = "انتخاب سریع بر اساس کشور:"
                textSize = 12.5f
                setTextColor(Color.parseColor("#A78BFA"))
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(4), 0, dp(8))
            })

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

            for ((key, label) in countries) {
                val isSel = (savedCountry == key && AutoConfigHarvester.pinnedServer == null)
                listCol.addView(TextView(this).apply {
                    text = if (isSel) "$label  ✓" else label
                    textSize = 13.5f
                    setTextColor(if (isSel) Color.parseColor("#34D399") else Color.WHITE)
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = roundedBg(
                        if (isSel) Color.parseColor("#14332A") else Color.parseColor("#1E293B"),
                        12
                    )
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                    setOnClickListener {
                        AutoConfigHarvester.pinnedServer = null
                        NetworkSmartAnalyzer.setSavedRegionFilter(this@MainActivity, key)
                        refreshUiState()
                        dialog.dismiss()
                        Toast.makeText(this@MainActivity, "انتخاب شد: $label", Toast.LENGTH_SHORT).show()
                    }
                })
            }

            val servers = AutoConfigHarvester.lastHarvestedList
            listCol.addView(TextView(this).apply {
                text = "سرورهای زنده کشف‌شده (${servers.size} سرور):"
                textSize = 12.5f
                setTextColor(Color.parseColor("#38BDF8"))
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(12), 0, dp(8))
            })

            if (servers.isEmpty()) {
                listCol.addView(TextView(this).apply {
                    text = "هنوز فهرستی دریافت نشده؛ دکمهٔ به‌روزرسانی را بزنید."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(6), dp(4), dp(6), dp(10))
                })
            } else {
                for (srv in servers.take(25)) {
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
                            forceRefresh = true,
                            onProgress = {}
                        )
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
            SettingEntry("◖))", "لرزش و صدای اتصال", "تنظیم بازخورد هنگام اتصال و قطع") { showFeedbackSettingsDialog() },
            SettingEntry("⚙", "موتورها و DNS", "Firefox، DNSTT و تنظیمات DNS") { showModernSettingsDialog() },
            SettingEntry("🧱", "پروفایل WireGuard", "انتخاب یا حذف فایل .conf شخصی") { showWireGuardProfileDialog() }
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
