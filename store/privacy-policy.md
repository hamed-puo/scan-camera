# سیاست حریم خصوصی «اسکن شبکه»

آخرین به‌روزرسانی: ۱۷ آذر ۱۴۰۵

«اسکن شبکه» (Network Scan) ابزاری برای تکنسین‌های شبکه و دوربین مداربسته است. این اپ هیچ حساب کاربری، تبلیغات یا ابزار آمار و ردیابی ندارد.

## چه اطلاعاتی و کجا
- **شبکهٔ محلی:** اپ برای پیدا کردن دستگاه‌ها، فقط با دستگاه‌های همان شبکه‌ای که گوشی به آن وصل است ارتباط می‌گیرد: مودم، دوربین و ضبط‌کننده. نتیجهٔ اسکن فقط روی صفحه نمایش داده می‌شود و به جایی ارسال نمی‌شود.
- **رمز دوربین‌ها:** فقط اگر گزینهٔ «به خاطر بسپار» را روشن کنید، نام کاربری و رمز روی همین گوشی ذخیره می‌شود. ذخیره با رمزنگاری AES و کلید محافظت‌شدهٔ اندروید (Android Keystore) انجام می‌شود. رمزها هرگز از گوشی خارج نمی‌شوند، جز برای ورود به همان دستگاهی که برایش وارد کرده‌اید.
- **تست اینترنت و بخش WAN:** فقط وقتی این بخش‌ها را باز کنید، اپ برای بررسی اتصال به این سرویس‌های عمومی درخواست می‌فرستد:
  - connectivitycheck.gstatic.com، cp.cloudflare.com، msftconnecttest.com و captive.apple.com
  - ipwho.is و ip-api.com، برای نمایش آی‌پی عمومی و اپراتور
  - api6.ipify.org و v6.ident.me، برای IPv6
  - و برای اندازه‌گیری پینگ: google.com، aparat.com، digikala.com، 1.1.1.1 و 8.8.8.8

  مثل هر ارتباط اینترنتی، این سرویس‌ها آی‌پی عمومی شما را می‌بینند. اپ هیچ اطلاعات دیگری برایشان نمی‌فرستد.
- **نام اپراتور سیم‌کارت:** فقط روی صفحه نشان داده می‌شود و ارسال نمی‌شود.

## دسترسی‌ها
اپ فقط به اینترنت، وضعیت شبکه و وای‌فای، و Multicast (برای پیدا کردن دستگاه‌ها) دسترسی دارد. به مکان، مخاطبین، فایل‌ها، میکروفون و دوربین گوشی دسترسی ندارد.

## حذف اطلاعات
با پاک کردن اطلاعات اپ از تنظیمات اندروید، یا حذف اپ، همهٔ رمزهای ذخیره‌شده پاک می‌شوند.

## تماس
hamedpurmoharam@gmail.com

---

# Privacy policy — Network Scan

Network Scan has no accounts, ads, analytics or tracking.

- **Local network:** it talks only to devices on the network the phone is connected to (router, cameras, recorders). Scan results stay on the screen and are not sent anywhere.
- **Camera passwords:** they are saved only when "Remember" is on, on this phone only. They are encrypted with AES under an Android Keystore key, and leave the phone only to log in to the device they belong to.
- **Internet test and WAN tab:** only when you open them, the app contacts these public services:
  - connectivity checks: gstatic, Cloudflare, Microsoft and Apple
  - ipwho.is and ip-api.com, for the public IP and operator
  - api6.ipify.org and v6.ident.me, for IPv6
  - latency targets: google.com, aparat.com, digikala.com, 1.1.1.1 and 8.8.8.8

  Like any internet connection, these services see your public IP. Nothing else is sent to them.
- **Permissions:** internet, network/Wi-Fi state and multicast only. No location, contacts, storage, microphone or camera.
- **Deleting data:** clearing the app's data or uninstalling it removes all saved passwords.
- **Contact:** hamedpurmoharam@gmail.com
