# Sesli Okuyucu 0.1
**Durum: derlenmedi ve cihazda test edilmedi.**

## APK üretme
1. Klasörü Android Studio'da açın (JDK 17, Android SDK 35). İlk eşitleme internet ister.
2. Build > Build APK(s). Çıktı: app/build/outputs/apk/debug/app-debug.apk
3. APK'yı telefona kopyalayıp kurun.

## Kullanım
Yeni Kitap Ekle > kitaba dokunun > Oynat. Cümleye dokunmak o cümleye atlar.
Türkçe ses: Ses ayarları > Ses verisi yükle.

## Test sonuçları
Şartnamedeki 14 senaryonun hiçbiri çalıştırılmadı. İlk denemede: uçak modunda TXT/DOCX/PDF ekleme,
kapatıp açınca devam, ekran kapalıyken okuma, ses değiştirme, büyük dosya.

## Bilinen kısıtlar / eksikler
- OCR, metin arama, cümle işaretleme, istatistikler, ayrı ana sayfa ve genel ayarlar ekranı yok.
- Room, Hilt, DataStore, MVVM katmanları yok (SharedPreferences kullanılıyor).
- Kitap yazarı ve kapağı gösterilmiyor.
- Android ses API'si cinsiyet bilgisi vermez; erkek/kadın etiketi doğrulanamaz.
- Ses sayısı cihazdaki TTS motoruna bağlıdır; 3 ses garanti edilemez.
- Duraklatıp devam edince geçerli cümle baştan okunur.
- PDF paragraf ayrımı yaklaşıktır. Çok büyük metinler belleğe tek parça yüklenir.
