package com.mhvpn.app

import android.Manifest
import android.animation.AnimatorSet
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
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
import android.webkit.JavascriptInterface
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
import androidx.webkit.WebViewFeature
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class MainActivity : AppCompatActivity() {

    companion object {
        private const val APP_VERSION = "2.1.0"
        private const val TELEGRAM_URL = "https://t.me/mhvpn_official"
        private const val GITHUB_LATEST_API = "https://api.github.com/repos/rahmaniimani09-wq/MH-VPN/releases/latest"
        private const val GITHUB_RELEASES_URL = "https://github.com/rahmaniimani09-wq/MH-VPN/releases"
        /** فاصلهٔ تازه‌سازی خودکار فهرست سرورها هنگام باز شدن برنامه. */
        private const val AUTO_REFRESH_INTERVAL_MS = 2 * 60 * 60 * 1000L
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val bgExecutor = Executors.newCachedThreadPool()

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var splashOverlay: LinearLayout
    private lateinit var splashStatusText: TextView
    private lateinit var splashProgress: ProgressBar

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
    private var lastFeedbackState = MhVpnService.currentState

    private var logsExpanded = false
    private var pulseAnimator: AnimatorSet? = null
    private var tgPopupShownForSession: Long = 0L

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pending = pendingPersonal
            pendingPersonal = null
            if (pending != null) {
                connectPersonal(pending)
            } else {
                sendServiceAction(MhVpnService.ACTION_CONNECT)
            }
        } else {
            pendingPersonal = null
            Toast.makeText(this, "اجازه ایجاد اتصال VPN داده نشد.", Toast.LENGTH_SHORT).show()
        }
    }

    /** کانفیگ شخصی‌ای که منتظر اجازهٔ VPN است. */
    private var pendingPersonal: PersonalConfigs.Item? = null
    private val personalPingStates = HashMap<String, Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        window.statusBarColor = Color.parseColor("#0B0F1A")
        window.navigationBarColor = Color.parseColor("#0B0F1A")

        requestNotificationPermissionIfNeeded()
        setContentView(buildRootLayout())
        SubscriptionFeed.init(this)

        MhVpnService.stateListener = { mainHandler.post { refreshUiState() } }
        MhVpnService.logListener = { mainHandler.post { refreshLogBox() } }

        refreshUiState()
        refreshLogBox()
        runSplashPreload()
    }

    override fun onResume() {
        super.onResume()
        refreshUiState()
    }

    override fun onDestroy() {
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
                intArrayOf(Color.parseColor("#0B0F1A"), Color.parseColor("#171333"), Color.parseColor("#0B0F1A"))
            )
            isClickable = true
            isFocusable = true

            val logoBox = FrameLayout(this@MainActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(116), dp(116)).apply { bottomMargin = dp(20) }
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(Color.parseColor("#7C69EF"), Color.parseColor("#3B82F6"))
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
                progressDrawable?.setTint(Color.parseColor("#8B5CF6"))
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
        val scroll = ScrollView(this).apply {
            layoutParams = DrawerLayout.LayoutParams(
                DrawerLayout.LayoutParams.MATCH_PARENT,
                DrawerLayout.LayoutParams.MATCH_PARENT
            )
            isFillViewport = true
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(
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
        container.addView(topBar)

        val engineCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = roundedBg(Color.parseColor("#192236"), 20, Color.parseColor("#2E3B55"))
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
            setTextColor(Color.parseColor("#A78BFA"))
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = roundedBg(Color.parseColor("#261F47"), 12, Color.parseColor("#6D28D9"))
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
                    6 -> Toast.makeText(this@MainActivity, "Aether به‌صورت خودکار بهترین سرور کلودفلر را اسکن می‌کند.", Toast.LENGTH_SHORT).show()
                    else -> showCountryAndServerDialog()
                }
            }
        }
        serverRow.addView(tvServerValue)

        btnSwitchServer = TextView(this).apply {
            text = "🔄 سرور بعدی"
            textSize = 12f
            setTextColor(Color.parseColor("#38BDF8"))
            setPadding(dp(10), dp(5), dp(10), dp(5))
            background = roundedBg(Color.parseColor("#0F293D"), 10, Color.parseColor("#0284C7"))
            setOnClickListener {
                when (NetworkSmartAnalyzer.getSavedEngineMode(this@MainActivity)) {
                    5 -> showFirefoxAccountDialog()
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
            layoutParams = LinearLayout.LayoutParams(dp(250), dp(192)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(10)
            }
        }

        pulseRingView = View(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(234), dp(172), Gravity.CENTER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(86).toFloat()
                setColor(Color.TRANSPARENT)
                setStroke(dp(3), Color.parseColor("#475569"))
            }
            alpha = 0.4f
        }
        centerBox.addView(pulseRingView)

        btnConnectOuter = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(208), dp(148), Gravity.CENTER)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(74).toFloat()
                setColor(Color.parseColor("#1E293B"))
                setStroke(dp(4), Color.parseColor("#64748B"))
            }
            elevation = dp(10).toFloat()
            setOnClickListener { handleConnectToggle() }
        }
        flagView = FlagLionSunView(this).apply {
            layoutParams = FrameLayout.LayoutParams(dp(192), dp(132), Gravity.CENTER)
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
            background = roundedBg(Color.parseColor("#192236"), 18, Color.parseColor("#2E3B55"))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }

        val (downBox, downTv) = createStatCell("↓ دانلود", "0 B/s", "#34D399")
        val (upBox, upTv) = createStatCell("↑ آپلود", "0 B/s", "#60A5FA")
        val (pingBox, pingTv) = createStatCell("پینگ", "—", "#FBBF24")
        val (timeBox, timeTv) = createStatCell("زمان", "00:00", "#C084FC")
        tvDownSpeed = downTv
        tvUpSpeed = upTv
        tvPingValue = pingTv
        tvTimerValue = timeTv

        statsCard.addView(downBox)
        statsCard.addView(upBox)
        statsCard.addView(pingBox)
        statsCard.addView(timeBox)
        container.addView(statsCard)

        speedChartView = SpeedChartView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(84)
            ).apply { bottomMargin = dp(14) }
            background = roundedBg(Color.parseColor("#131B2E"), 16, Color.parseColor("#25314B"))
        }
        container.addView(speedChartView)

        val logCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = roundedBg(Color.parseColor("#131B2E"), 16, Color.parseColor("#25314B"))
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
        logCard.addView(tvLogToggle)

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
        addDrawerItem("🎯 سابسکریپشن شخصی") { showPersonalSubscriptionDialog() }
        addDrawerItem("🧩 تقسیم تونل (انتخاب برنامه‌ها)") { showSplitTunnelDialog() }
        addDrawerItem("📡 اشتراک با کامپیوتر (هات‌اسپات)") { showLanShareDialog() }
        addDrawerItem("⚖ بالانسر چندسروره") { showBalancerDialog() }
        addDrawerItem("🛡 مسدودسازی تبلیغات") { showAdBlockDialog() }
        addDrawerItem("🎚 لرزش و صدای اتصال") { showFeedbackSettingsDialog() }
        addDrawerItem("🔄 تازه‌سازی خودکار سرورها") { showAutoRefreshDialog() }
        addDrawerItem("🔬 تست اینترنت و پیشنهاد هوشمند") { showSmartDiagnosticsDialog() }
        addDrawerItem("⚙️ تنظیمات (Firefox • DNSTT • DNS)") { showModernSettingsDialog() }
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

    private fun refreshUiState() {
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
            pinned != null -> "سرور انتخابی: ${pinned.country} (${pinned.pingMs}ms)"
            savedCountry != "ALL" -> "کشور انتخابی: $savedCountry"
            else -> "کشور: خودکار (بهترین سرور)"
        }
        btnSwitchServer.text = when (mode) {
            5 -> "🦊 حساب موزیلا"
            6 -> "⚡ اتصال مجدد"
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
                tvPingValue.text = if (MhVpnService.livePingMs > 0) "${MhVpnService.livePingMs}ms" else "—"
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
                    text = "هنوز لیستی دریافت نشده؛ دکمه «به‌روزرسانی و پینگ زنده» را بزنید."
                    textSize = 12f
                    setTextColor(Color.parseColor("#94A3B8"))
                    setPadding(dp(6), dp(4), dp(6), dp(10))
                })
            } else {
                for (srv in servers.take(25)) {
                    val isPinned = AutoConfigHarvester.pinnedServer?.id == srv.id
                    listCol.addView(TextView(this).apply {
                        text = "${srv.country}  •  ${srv.pingMs}ms" +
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
            text = "🔄 به‌روزرسانی و پینگ زنده"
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
                text = "⏳ در حال دریافت و پینگ..."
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
                        text = "🔄 به‌روزرسانی و پینگ زنده"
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

    private fun showSmartDiagnosticsDialog() {
        val progressDialog = AlertDialog.Builder(this)
            .setTitle("🔬 آنالیز دقیق اینترنت")
            .setMessage("در حال بررسی شبکه داخلی، اینترنت بین‌الملل، نوسان خط (Jitter)، تست اختلال و مقایسه DNSها...\n\nلطفاً ۳ تا ۵ ثانیه صبر کنید.")
            .setCancelable(false)
            .create()
        progressDialog.show()

        bgExecutor.execute {
            val report = NetworkSmartAnalyzer.runFullDiagnostics(this)
            mainHandler.post {
                progressDialog.dismiss()
                AlertDialog.Builder(this)
                    .setTitle("گزارش کامل آنالیز اینترنت")
                    .setMessage(report.summaryText)
                    .setPositiveButton("اعمال تنظیمات پیشنهادی") { _, _ ->
                        NetworkSmartAnalyzer.setSavedEngineMode(this, report.recommendedEngine)
                        NetworkSmartAnalyzer.setXrayFragmentMode(this, report.recommendedFragment)
                        NetworkSmartAnalyzer.setLanternFragmentMode(this, report.recommendedFragment)
                        NetworkSmartAnalyzer.setCustomDns(this, report.recommendedDns)
                        refreshUiState()
                        Toast.makeText(this, "تنظیمات پیشنهادی با موفقیت اعمال شد ✓", Toast.LENGTH_SHORT).show()
                    }
                    .setNegativeButton("بستن", null)
                    .show()
            }
        }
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

    private fun showSubscriptionDialog() {
        val current = SubscriptionFeed.getUrl(this)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        layout.addView(TextView(this).apply {
            text = "لینک سابسکریپشن خودت را وارد کن (vless / vmess / trojan / ss). سرورهای این لینک اول از همه برای اتصال امتحان می‌شوند."
            textSize = 12.5f
            setPadding(0, 0, 0, dp(12))
        })

        val etUrl = EditText(this).apply {
            hint = "https://example.com/sub"
            setText(current)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        layout.addView(etUrl)

        AlertDialog.Builder(this)
            .setTitle("🎯 لینک سابسکریپشن")
            .setView(layout)
            .setPositiveButton("ذخیره و دریافت") { _, _ ->
                SubscriptionFeed.setUrl(this, etUrl.text.toString())
                Toast.makeText(this, "در حال دریافت سرورها...", Toast.LENGTH_SHORT).show()
                bgExecutor.execute {
                    val count = SubscriptionFeed.refresh(this)
                    mainHandler.post {
                        val msg = if (count > 0) "$count سرور از سابسکریپشن ذخیره شد ✓"
                        else "دریافت سابسکریپشن ناموفق بود؛ لینک را بررسی کن"
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    }
                }
            }
            .setNeutralButton("حذف") { _, _ ->
                SubscriptionFeed.clear(this)
                Toast.makeText(this, "سابسکریپشن حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    /**
     * بخش کانفیگ‌های شخصی — کاملاً جدا از موتورهای برنامه.
     *
     * کاربر کانفیگ خودش را وارد یا ایمپورت می‌کند و فقط با همان وصل می‌شود؛ هیچ‌کدام از
     * این کانفیگ‌ها به لیست سرورهای موتورهای اصلی اضافه نمی‌شود.
     */
    private fun showPersonalSubscriptionDialog() {
        val items = PersonalConfigs.items(this)
        val shareUrl = PersonalConfigs.getShareUrl(this)
        val updatedAt = PersonalConfigs.lastUpdatedAt(this)
        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(20), dp(18), dp(16))
            background = roundedBg(Color.parseColor("#131B2E"), 24, Color.parseColor("#334155"))
        }

        root.addView(TextView(this).apply {
            text = "🎯 مدیریت کانفیگ‌های شخصی"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(6))
        })
        root.addView(TextView(this).apply {
            text = "کانفیگ‌های این بخش مستقل‌اند و فقط با همان کانفیگ انتخابی وصل می‌شوی؛ به موتورهای اصلی اضافه نمی‌شوند."
            textSize = 11.8f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10))
        })
        val sourceHost = runCatching { Uri.parse(shareUrl).host }.getOrNull().orEmpty()
        root.addView(TextView(this).apply {
            val sourceText = if (shareUrl.isBlank()) "اشتراک خودکار: تنظیم نشده"
                else "اشتراک: ${sourceHost.ifBlank { "لینک ذخیره‌شده" }}"
            val updatedText = if (updatedAt > 0L) {
                " • آخرین به‌روزرسانی: ${android.text.format.DateFormat.format("yyyy/MM/dd HH:mm", updatedAt)}"
            } else ""
            text = sourceText + updatedText
            textSize = 10.8f
            setTextColor(Color.parseColor("#7DD3FC"))
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(4), dp(4), dp(12))
        })

        fun actionButton(label: String, bg: Int, onClick: () -> Unit) = TextView(this).apply {
            text = label
            textSize = 12.2f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(7), dp(10), dp(7), dp(10))
            background = roundedBg(bg, 12)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(7) }
            setOnClickListener {
                dialog.dismiss()
                onClick()
            }
        }
        fun confirmRemove(item: PersonalConfigs.Item) {
            AlertDialog.Builder(this@MainActivity)
                .setTitle("حذف کانفیگ")
                .setMessage("«${item.label}» حذف شود؟")
                .setPositiveButton("حذف") { _, _ ->
                    PersonalConfigs.removeAt(this@MainActivity, item.uri)
                    personalPingStates.remove(item.uri)
                    Toast.makeText(this@MainActivity, "کانفیگ حذف شد", Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                    showPersonalSubscriptionDialog()
                }
                .setNegativeButton("انصراف", null)
                .show()
        }

        val importRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        importRow.addView(actionButton("افزودن دستی", Color.parseColor("#10B981")) { showAddPersonalConfigDialog() })
        importRow.addView(actionButton("ایمپورت از لینک", Color.parseColor("#0284C7")) { showImportPersonalLinkDialog() })
        importRow.addView(actionButton("از کلیپ‌بورد", Color.parseColor("#C026D3")) { importPersonalFromClipboard() })
        root.addView(importRow)

        val manageRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        manageRow.addView(actionButton(
            if (shareUrl.isBlank()) "تنظیم اشتراک" else "به‌روزرسانی اشتراک",
            Color.parseColor("#7C3AED")
        ) {
            if (shareUrl.isBlank()) showImportPersonalLinkDialog() else downloadPersonalSubscription(shareUrl)
        })
        manageRow.addView(actionButton("پینگ همه", Color.parseColor("#0369A1")) { pingAllPersonalConfigs(items) })
        root.addView(manageRow)

        root.addView(TextView(this).apply {
            text = if (items.isEmpty()) "هنوز کانفیگی اضافه نکرده‌ای." else "کانفیگ‌ها (${items.size}) — اتصال، پینگ و حذف با مدیریت جداگانه"
            textSize = 12.2f
            setTextColor(Color.parseColor("#CBD5E1"))
            setPadding(dp(2), dp(16), dp(2), dp(8))
        })

        for (item in items) {
            val status = personalPingStates[item.uri]
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(11), dp(12), dp(10))
                background = roundedBg(Color.parseColor("#1B253B"), 14, Color.parseColor("#2E3B55"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }
            card.addView(TextView(this).apply {
                text = item.label
                textSize = 13.5f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
            })
            card.addView(TextView(this).apply {
                val where = if (item.host.isBlank()) "کانفیگ شخصی" else item.host + ":" + item.port
                text = item.scheme.uppercase() + " • " + where
                textSize = 11f
                setTextColor(Color.parseColor("#94A3B8"))
                setPadding(0, dp(3), 0, dp(5))
            })
            card.addView(TextView(this).apply {
                text = when {
                    status == null -> "Ping TCP: بررسی نشده"
                    status == -1L -> "Ping TCP در دسترس نیست • پروتکل UDP"
                    status == 0L -> "Ping TCP: بدون پاسخ"
                    else -> "Ping TCP: ${status}ms"
                }
                textSize = 11.2f
                setTextColor(when {
                    status == null -> Color.parseColor("#94A3B8")
                    status == -1L -> Color.parseColor("#FBBF24")
                    status == 0L -> Color.parseColor("#F87171")
                    else -> Color.parseColor("#34D399")
                })
                setPadding(0, 0, 0, dp(8))
            })
            val itemActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            itemActions.addView(actionButton("اتصال", Color.parseColor("#059669")) {
                connectPersonal(item)
            })
            itemActions.addView(actionButton("اندازه‌گیری Ping", Color.parseColor("#0369A1")) {
                pingPersonalConfig(item)
            })
            itemActions.addView(TextView(this).apply {
                text = "حذف"
                textSize = 12.2f
                setTextColor(Color.WHITE)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(7), dp(10), dp(7), dp(10))
                background = roundedBg(Color.parseColor("#B91C1C"), 12)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { confirmRemove(item) }
            })
            card.addView(itemActions)
            card.setOnClickListener {
                dialog.dismiss()
                connectPersonal(item)
            }
            card.setOnLongClickListener {
                confirmRemove(item)
                true
            }
            root.addView(card)
        }

        root.addView(TextView(this).apply {
            text = "بستن"
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, dp(2))
            setOnClickListener { dialog.dismiss() }
        })

        scroll.addView(root)
        dialog.setContentView(scroll)
        dialog.window?.setLayout((resources.displayMetrics.widthPixels * 0.92).toInt(), ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.show()
    }

    private fun pingPersonalConfig(item: PersonalConfigs.Item) {
        Toast.makeText(this, "در حال اندازه‌گیری Ping...", Toast.LENGTH_SHORT).show()
        bgExecutor.execute {
            val ping = PersonalConfigs.ping(item)
            mainHandler.post {
                personalPingStates[item.uri] = ping
                showPersonalSubscriptionDialog()
            }
        }
    }

    private fun pingAllPersonalConfigs(items: List<PersonalConfigs.Item>) {
        if (items.isEmpty()) {
            Toast.makeText(this, "ابتدا کانفیگ وارد کن", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "در حال بررسی Ping کانفیگ‌ها...", Toast.LENGTH_SHORT).show()
        bgExecutor.execute {
            val results = PersonalConfigs.pingAll(items)
            mainHandler.post {
                personalPingStates.putAll(results)
                val reachable = results.values.count { it > 0L }
                Toast.makeText(this, "پاسخ TCP از $reachable کانفیگ دریافت شد", Toast.LENGTH_LONG).show()
                showPersonalSubscriptionDialog()
            }
        }
    }

    private fun downloadPersonalSubscription(url: String) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) {
            Toast.makeText(this, "لینک اشتراک خالی است", Toast.LENGTH_SHORT).show()
            return
        }
        PersonalConfigs.setShareUrl(this, cleanUrl)
        Toast.makeText(this, "در حال دریافت و همگام‌سازی اشتراک...", Toast.LENGTH_SHORT).show()
        bgExecutor.execute {
            val count = try {
                val client = okhttp3.OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(10, TimeUnit.SECONDS)
                    .callTimeout(15, TimeUnit.SECONDS)
                    .followRedirects(true)
                    .build()
                val req = okhttp3.Request.Builder()
                    .url(cleanUrl)
                    .header("User-Agent", "MH-VPN/2.1.0")
                    .build()
                client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) -1
                    else PersonalConfigs.addFromBody(this, resp.body?.string().orEmpty(), cleanUrl)
                }
            } catch (_: Throwable) {
                -1
            }
            mainHandler.post {
                val message = when {
                    count > 0 -> "اشتراک به‌روز شد؛ $count کانفیگ دریافت شد ✓"
                    count == 0 -> "اشتراک دریافت شد اما کانفیگ معتبری نداشت"
                    else -> "به‌روزرسانی ناموفق بود؛ لینک یا اتصال اینترنت را بررسی کن"
                }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                showPersonalSubscriptionDialog()
            }
        }
    }

    /** افزودن دستی کانفیگ: چند لینک یا کل فایل کانفیگ. */
    private fun showAddPersonalConfigDialog() {
        val input = EditText(this).apply {
            hint = "vless://...\nvmess://...\nss://..."
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            textDirection = View.TEXT_DIRECTION_LTR
        }
        AlertDialog.Builder(this)
            .setTitle("افزودن کانفیگ شخصی")
            .setMessage("یک یا چند لینک کانفیگ را بچسبان (vless / vmess / trojan / ss / hysteria2 / tuic).")
            .setView(input)
            .setPositiveButton("افزودن") { _, _ ->
                val added = PersonalConfigs.addFromText(this, input.text.toString())
                val msg = if (added > 0) "$added کانفیگ اضافه شد ✓" else "کانفیگ معتبری پیدا نشد"
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                showPersonalSubscriptionDialog()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    /** ایمپورت گروهی از یک لینک (سابسکریپشن شخصی یا کانفیگ‌های عمومی). */
    private fun showImportPersonalLinkDialog() {
        val current = PersonalConfigs.getShareUrl(this)
        val input = EditText(this).apply {
            hint = "https://example.com/sub"
            setText(current)
            inputType = InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this)
            .setTitle("ایمپورت یا تنظیم اشتراک")
            .setMessage("لینک سابسکریپشن را وارد کن؛ کانفیگ‌ها در همین بخش شخصی می‌مانند و بعداً با «به‌روزرسانی اشتراک» همگام می‌شوند.")
            .setView(input)
            .setPositiveButton("دریافت و ذخیره لینک") { _, _ ->
                val url = input.text.toString().trim()
                if (url.isBlank()) {
                    Toast.makeText(this, "لینک خالی است", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                downloadPersonalSubscription(url)
            }
            .setNeutralButton("حذف همه") { _, _ ->
                PersonalConfigs.clear(this)
                personalPingStates.clear()
                Toast.makeText(this, "همهٔ کانفیگ‌های شخصی حذف شد", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("انصراف", null)
            .show()
    }

    /** اتصال با یک کانفیگ شخصی انتخاب‌شده؛ مسیر جدا از موتورها. */
    private fun connectPersonal(item: PersonalConfigs.Item) {
        val prep = VpnService.prepare(this)
        if (prep != null) {
            pendingPersonal = item
            vpnPermissionLauncher.launch(prep)
            return
        }
        val intent = Intent(this, MhVpnService::class.java).apply {
            action = MhVpnService.ACTION_CONNECT_PERSONAL
            putExtra(MhVpnService.EXTRA_PERSONAL_URI, item.uri)
            putExtra(MhVpnService.EXTRA_PERSONAL_LABEL, item.label)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
        Toast.makeText(this, "اتصال با: ${item.label}", Toast.LENGTH_SHORT).show()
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
            text = "نسخه فعلی: $APP_VERSION\nچندموتوره پرسرعت (Aether WARP • Psiphon • WARP • Argo • Lantern • Firefox • DNSTT)\nمجوز: GNU AGPL v3 • © MH VPN"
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

    /** افزودن کانفیگ شخصی از کلیپ‌بورد، بدون نیاز به تایپ دستی. */
    private fun importPersonalFromClipboard() {
        val text = try {
            val clipboard = getSystemService(android.content.ClipboardManager::class.java)
            val clip = clipboard?.primaryClip
            if (clip != null && clip.itemCount > 0) {
                clip.getItemAt(0).coerceToText(this).toString()
            } else ""
        } catch (_: Throwable) {
            ""
        }
        if (text.isBlank()) {
            Toast.makeText(this, "کلیپ‌بورد خالی است", Toast.LENGTH_SHORT).show()
            return
        }
        val added = PersonalConfigs.addFromText(this, text)
        val message = if (added > 0) "$added کانفیگ از کلیپ‌بورد اضافه شد ✓" else "کانفیگ معتبری در کلیپ‌بورد نبود"
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        showPersonalSubscriptionDialog()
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
