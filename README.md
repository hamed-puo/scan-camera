# اسکن شبکه (Network Scan)

جعبه‌ابزار اندرویدی برای تکنسین‌های شبکه و دوربین مداربسته.

- اسکن شبکهٔ وای‌فای و شناسایی نوع دستگاه‌ها (دوربین، NVR/DVR، مودم، گوشی، کامپیوتر، پرینتر…) و نامشان (DHCP مودم، Bonjour، NetBIOS، UPnP)
- پیدا کردن دوربین‌ها و ضبط‌کننده‌ها: ONVIF، Hikvision SADP، Dahua، XMEye، Uniview، Tiandy
- تصویر زندهٔ RTSP با Media3 و VLC، ورود ONVIF، تنظیمات و PTZ
- اطلاعات مودم (UPnP IGD)، تست اینترنت، و بخش WAN: آی‌پی عمومی، اپراتور، تشخیص CGNAT و NAT دوبل، پینگ داخلی و بین‌الملل
- رمز دستگاه‌ها فقط با اجازهٔ کاربر، جدا برای هر شبکه، با AES-GCM و کلید Android Keystore روی خود گوشی ذخیره می‌شود

دسترسی‌ها: اینترنت، وضعیت شبکه و وای‌فای، Multicast. بدون مکان، مخاطبین، فایل‌ها و دوربین گوشی.
[سیاست حریم خصوصی](store/privacy-policy.md)

---

An Android toolkit for network and CCTV technicians: LAN scan with device type and name detection, camera/NVR discovery (ONVIF, SADP, Dahua, XMEye, Uniview, Tiandy), RTSP live view (Media3 + libVLC), ONVIF settings and PTZ, router info over UPnP, an internet test and a WAN tab (public IP, ISP, CGNAT/double-NAT detection, latency). Saved logins are per network and encrypted with an Android Keystore key.

## Build

Requires JDK 17 and the Android SDK (min SDK 26, target 36).

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

A release build reads its signing config from `../release-key/keystore.properties` (outside the repo), or from the file given with `-PreleaseKeyProps=<path>`. Without it, the release APK comes out unsigned; the `staging` build type is the same code signed with the debug key.
