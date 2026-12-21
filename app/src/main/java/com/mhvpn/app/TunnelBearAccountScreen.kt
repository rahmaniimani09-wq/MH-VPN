package com.mhvpn.app

import android.app.Dialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * صفحهٔ سازگاری OpenVPN و انتخاب میزبان منتسب به TunnelBear.
 *
 * TunnelBear پیکربندی دستی این روش را رسماً مستند نمی‌کند؛ کاربر باید پیش از ارسال
 * اعتبارنامه‌ها، میزبان‌های OpenVPN را خودش معتبر بداند.
 */
class TunnelBearAccountScreen(private val activity: AppCompatActivity) {

    fun show() {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = LinearLayout.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(20), dp(18), dp(16))
            background = roundedBg()
        }

        root.addView(TextView(activity).apply {
            text = "🐻 حساب TunnelBear"
            textSize = 18f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(8))
        })

        root.addView(TextView(activity).apply {
            text = "این اتصال OpenVPN غیررسمی و بدون پیکربندی مستند TunnelBear است. ایمیل و رمز فقط روی گوشی ذخیره می‌شوند، اما هنگام اتصال به میزبان انتخاب‌شده ارسال خواهند شد؛ فقط اگر به آن اعتماد دارید ادامه دهید."
            textSize = 12.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        })

        val etEmail = EditText(activity).apply {
            hint = "ایمیل حساب TunnelBear"
            setText(TunnelBearEngine.getEmail(activity))
            inputType = InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#0F172A"), 12, Color.parseColor("#2E3B55"))
        }
        root.addView(etEmail, marginParams(dp(8)))

        val etPassword = EditText(activity).apply {
            hint = "رمز حساب TunnelBear"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#64748B"))
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#0F172A"), 12, Color.parseColor("#2E3B55"))
        }
        root.addView(etPassword, marginParams(dp(10)))

        root.addView(TextView(activity).apply {
            text = if (TunnelBearEngine.isLoggedIn(activity)) "وضعیت: حساب ذخیره شده ✓" else "وضعیت: وارد نشده"
            textSize = 13f
            setTextColor(
                if (TunnelBearEngine.isLoggedIn(activity)) Color.parseColor("#34D399")
                else Color.parseColor("#FBBF24")
            )
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(12))
        })

        root.addView(card("✅ ذخیره حساب") {
            val email = etEmail.text.toString().trim()
            val pass = etPassword.text.toString()
            if (email.isBlank() || pass.isBlank()) {
                Toast.makeText(activity, "ایمیل و رمز هر دو لازم است.", Toast.LENGTH_SHORT).show()
            } else {
                TunnelBearEngine.saveAccount(activity, email, pass)
                dialog.dismiss()
                Toast.makeText(activity, "حساب TunnelBear ذخیره شد ✓", Toast.LENGTH_SHORT).show()
                (activity as? MainActivity)?.refreshUiState()
            }
        })

        root.addView(card("🌍 انتخاب کشور سرور (فعلی: ${TunnelBearEngine.getCountry(activity).label})") {
            dialog.dismiss()
            showCountryPicker()
        })

        root.addView(card("🚪 خروج از حساب") {
            TunnelBearEngine.clearAccount(activity)
            dialog.dismiss()
            Toast.makeText(activity, "حساب TunnelBear پاک شد", Toast.LENGTH_SHORT).show()
            (activity as? MainActivity)?.refreshUiState()
        })

        root.addView(TextView(activity).apply {
            text = "بستن"
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(2))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(ScrollView(activity).apply { addView(root) })
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.90).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        dialog.show()
    }

    private fun showCountryPicker() {
        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = LinearLayout.LAYOUT_DIRECTION_RTL
            setPadding(dp(18), dp(20), dp(18), dp(16))
            background = roundedBg()
        }

        root.addView(TextView(activity).apply {
            text = "🌍 کشور سرور TunnelBear"
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(12))
        })

        val current = TunnelBearEngine.getCountry(activity)
        for (country in TunnelBearEngine.COUNTRIES) {
            val selected = country.code == current.code
            root.addView(card(
                if (selected) "${country.label}  ✓" else country.label,
                selected
            ) {
                TunnelBearEngine.setCountry(activity, country.code)
                dialog.dismiss()
                Toast.makeText(activity, "سرور روی ${country.label} تنظیم شد", Toast.LENGTH_SHORT).show()
                (activity as? MainActivity)?.refreshUiState()
            })
        }

        root.addView(TextView(activity).apply {
            text = "بستن"
            textSize = 13.5f
            setTextColor(Color.parseColor("#94A3B8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(2))
            setOnClickListener { dialog.dismiss() }
        })

        dialog.setContentView(ScrollView(activity).apply { addView(root) })
        dialog.window?.setLayout(
            (activity.resources.displayMetrics.widthPixels * 0.90).toInt(),
            (activity.resources.displayMetrics.heightPixels * 0.75).toInt()
        )
        dialog.show()
    }

    private fun card(title: String, selected: Boolean = false, onClick: () -> Unit): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(12))
            gravity = Gravity.CENTER
            background = roundedBg(
                if (selected) Color.parseColor("#241C47") else Color.parseColor("#1B253B"),
                16,
                if (selected) Color.parseColor("#8B5CF6") else Color.parseColor("#2E3B55")
            )
            layoutParams = marginParams(dp(9))
            addView(TextView(activity).apply {
                text = title
                textSize = 14.5f
                setTextColor(if (selected) Color.parseColor("#C4B5FD") else Color.WHITE)
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
            })
            setOnClickListener { onClick() }
        }

    private fun marginParams(bottom: Int) = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = bottom }

    private fun roundedBg(
        color: Int = Color.parseColor("#131B2E"),
        radius: Int = 24,
        stroke: Int = Color.parseColor("#334155")
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int =
        (value * activity.resources.displayMetrics.density).toInt()
}
