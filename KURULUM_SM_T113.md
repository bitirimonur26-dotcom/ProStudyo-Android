# Pro Stüdyo v2.0 — Samsung SM-T113 (Android 8.1.0) Güncelleme & Kurulum

1. Bu ZIP arşivini çıkar (`ProStudyo-Android-v2` klasörü).
2. Klasörde PowerShell aç ve mevcut GitHub depona gönder:
   ```powershell
   git init
   git branch -M main
   git add .
   git commit -m "ProStudyo Android v2.0 - Gercek Dalga, VU Metre, Karaoke 2.0, Notlar"
   git remote remove origin 2>$null
   git remote add origin https://github.com/bitirimonur26-dotcom/ProStudyo-Android.git
   git push -u origin main --force
   ```
3. GitHub **Actions** → `ProStudyo-SM-T113-v2.0-APK` dosyasını indir, içindeki `app-debug.apk` dosyasını SM-T113'ün `Download` klasörüne atıp üzerine yükle (mevcut ayarların korunur).
