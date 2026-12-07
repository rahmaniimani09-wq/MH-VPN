# MH-VPN

کلاینت اندروید چندموتوره و پرسرعت برای عبور از محدودیت‌های شبکه، همراه با بیلد خودکار از طریق GitHub Actions.

## موتورهای اتصال پشتیبانی‌شده
- **Aether (WARP):** هسته مستقل کلودفلر برای عبور از DPI
- **Firefox VPN:** تونل اختصاصی موزیلا با احراز هویت داخلی
- **Psiphon / Xray:** اتصال پایدار برای استفاده روزمره همراه با قابلیت Fragment
- **Sing-box (WARP):** مناسب سرعت بالا و پینگ پایدار
- **Argo:** عبور از محدودیت‌های شدید اپراتورها
- **Lantern:** مناسب زمان اختلال شبکه
- **DNSTT:** تونل DNS اضطراری برای شرایط قطعی اینترنت بین‌الملل

## ساختار کلی پروژه
- `app/src/main/java/com/mhvpn/app/MainActivity.kt` — رابط کاربری اصلی، مدیریت تنظیمات و صفحات ورود
- `app/src/main/java/com/mhvpn/app/MhVpnService.kt` — سرویس VpnService اندروید و مدیریت تونل (`hev-socks5-tunnel`)
- `app/src/main/java/com/mhvpn/app/FirefoxVpnEngine.kt` — مدیریت هسته `libarmanvpn.so` و احراز هویت موزیلا
- `app/src/main/java/com/mhvpn/app/NetworkSmartAnalyzer.kt` — تست هوشمند شبکه و انتخاب خودکار بهترین موتور
- `.github/workflows/` — اسکریپت‌های کامپایل هسته‌ها و ساخت خودکار نسخه Release APK


## مجوز
این پروژه تحت مجوز **GNU Affero General Public License v3.0** منتشر می‌شود (فایل `LICENSE`). شرط‌های انتساب تکمیلی طبق بند ۷ همین مجوز در فایل `NOTICE` آمده‌اند.
