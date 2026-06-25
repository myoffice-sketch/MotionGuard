# 🛡 Motion Guard — Aplikasi Deteksi Gerakan Android

Aplikasi Android yang memantau gerakan lewat kamera secara **diam-diam** di background.
Layar bisa dimatikan, HP akan **bergetar** jika ada gerakan terdeteksi.

---

## 📦 Struktur File

```
MotionGuard/
├── app/
│   ├── build.gradle
│   └── src/main/
│       ├── AndroidManifest.xml
│       ├── java/com/motionguard/
│       │   ├── MainActivity.kt          ← UI utama
│       │   └── MotionDetectionService.kt ← Core: kamera + deteksi + getar
│       └── res/
│           ├── layout/activity_main.xml
│           ├── values/{strings, themes, colors}.xml
│           └── drawable/{card_bg, card_bg_dark}.xml
├── build.gradle
├── settings.gradle
└── gradle.properties
```

---

## 🔧 Cara Build & Install

### Syarat
- Android Studio Hedgehog (2023.1.1) atau lebih baru
- JDK 17+
- Android device / emulator API 26+ (Android 8.0+)

### Langkah
1. Buka Android Studio → **File → Open** → pilih folder `MotionGuard`
2. Tunggu Gradle sync selesai
3. Hubungkan HP Android via USB (aktifkan **Developer Mode** + **USB Debugging**)
4. Klik ▶ **Run** atau `Shift+F10`
5. Di HP → izinkan permission **Kamera** dan **Notifikasi**

---

## 🚀 Cara Pakai

1. Buka **Motion Guard**
2. Atur **Sensitivitas** (slider)
3. Pastikan **📳 Getar** ON
4. Tekan **▶ MULAI MONITORING**
5. Letakkan HP menghadap pintu/area yang ingin dipantau
6. Tekan **📱 Sembunyikan** → minimize app
7. **Matikan layar HP** seperti biasa
8. HP akan **bergetar** jika ada gerakan!

---

## ⚙️ Fitur Teknis

| Fitur | Detail |
|---|---|
| Kamera | Camera2 API, kamera depan/belakang |
| Resolusi frame | 160×120px (ringan, hemat baterai) |
| Algoritma | Perbandingan luminance antar frame (YUV_420_888) |
| Background | Foreground Service (tetap jalan saat layar mati) |
| Getar | VibrationEffect pola pendek (tidak mencolok) |
| Notifikasi | Silent, priority HIGH, tanpa suara |
| Cooldown | 2 detik antar deteksi (anti-spam) |

---

## 🔒 Permission yang Dibutuhkan

- `CAMERA` — untuk akses kamera
- `VIBRATE` — untuk getar
- `FOREGROUND_SERVICE` — agar service jalan di background
- `FOREGROUND_SERVICE_CAMERA` — Android 14+ requirement
- `POST_NOTIFICATIONS` — Android 13+ untuk notifikasi
- `WAKE_LOCK` — agar prosesor tetap aktif

---

## 🐛 Troubleshooting

**Kamera tidak terbuka?**
→ Pastikan izin Kamera sudah diberikan di Settings > Apps > Motion Guard

**HP tidak bergetar?**
→ Pastikan HP tidak dalam mode Do Not Disturb atau silent total

**Service berhenti sendiri?**
→ Di beberapa HP (MIUI, ColorOS, OneUI), matikan "Battery Optimization" untuk Motion Guard:
  Settings → Battery → App Battery Management → Motion Guard → No Restrictions

**Build error `foregroundServiceType`?**
→ Pastikan `targetSdk = 34` dan gradle plugin `8.2.0`
