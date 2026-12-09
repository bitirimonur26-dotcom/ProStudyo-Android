# Pro Stüdyo — Samsung SM-T113 (Android 8.1.0) Kurulum Rehberi

Bu proje **Samsung Galaxy Tab 3 Lite VE (SM-T113)**, **Android 8.1.0 (API 27)**, **1 GB RAM** ve **Google Play Services / Samsung Apps olmayan** (F-Droid + Aurora Store) ortam için sıfırdan optimize edilmiştir.

## 1. Bulutta Otomatik APK Üretme (PC'de Android Studio Gerekmez)
1. Bu ZIP arşivini masaüstüne çıkar (`ProStudyo-Android` klasörü).
2. GitHub'da yeni bir depo aç (ör. `ProStudyo-Android`).
3. Klasör içinde PowerShell / Terminal açıp aşağıdaki komutları çalıştır:
   ```powershell
   git init
   git branch -M main
   git add .
   git commit -m "ProStudyo Android v1.0 - SM-T113 Karaoke & Studio"
   git remote add origin https://github.com/bitirimonur26-dotcom/ProStudyo-Android.git
   git push -u origin main --force
   ```
4. GitHub'da **Actions** sekmesine gir → `Build ProStudyo Android APK (SM-T113)` işinin yeşil tik almasını bekle (~2 dakika).
5. İşin içine girip alttaki **Artifacts → ProStudyo-SM-T113-APK** dosyasını indir ve içindeki `app-debug.apk` dosyasını çıkar.

## 2. Samsung SM-T113 Tablete Kurulum
- **Yöntem A (USB / microSD — En Kolay):**
  1. `app-debug.apk` dosyasını USB kablo veya microSD kart ile tabletin `Download` klasörüne at.
  2. Tablette Dosya Yöneticisi'nden `app-debug.apk` dosyasına dokun.
  3. Android 8.1.0 "Bilinmeyen kaynaklardan yükleme izni" isterse **Ayarlar → Bu kaynağa izin ver** seçeneğini açıp geri dön ve **Yükle** de.
- **Yöntem B (PC'den ADB ile Tek Komut):**
  ```powershell
  adb install -r app-debug.apk
  ```

## 3. İlk Açılış Doğrulama Adımları
1. Uygulamayı aç ve **Depolama (Müzik)** iznini onayla; **Kütüphane → Tara** ile cihazdaki MP3/WAV/FLAC dosyalarını gör.
2. Parçayı başlat: Varsayılan olarak **Karaoke: Kapalı** ve **Ses Dalgası geniş** görünür; dalga üzerine dokunup ileri/geri sarmayı test et.
3. **Karaoke → Aç** düğmesine bas: Karaoke penceresi genişleyip senkronize sözleri gösterecek, ses dalgası otomatik daralacak; **Vokal Bastır** ile karaoke modunu test et.
