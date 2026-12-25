# Connect — MUHAMMED APPS

Android telefon ile Linux bilgisayarı yerel ağda bağlayan, açık kaynaklı (MIT) uygulama.
Bulut, hesap, ücretli API ve abonelik yoktur.

![Connect Linux arayüzü](docs/linux.png)

## İndirme (deneme sürümü)

Dosyalar [Sürümler](../../releases) sayfasındadır. İki Android seçeneği vardır:

| | `Connect-0.1.0.apk` | `Connect-0.1.0-bildirimsiz.apk` |
|---|---|---|
| Bildirim, SMS ve arama uyarıları, yanıtlama | Var | Yok |
| Dosya, pano, fare/klavye, medya, telefonu bul | Var | Var |
| Play Protect | Kurulumu engelleyebilir | Bildirim erişimi istemez |

İlk sürüm, bildirim erişimini tanımladığı için Google Play Protect tarafından engellenebilir.
Engellenirse bildirimsiz sürümü kullanın; Play Protect'i kapatmanızı önermiyoruz.
Bir sürümden diğerine geçerken eşleşmeler korunur.

Arch Linux için: `connect-muhammedapps-0.1.0-1-any.pkg.tar.zst`

> Uygulama henüz gerçek cihazlarda yeterince denenmedi. Ayrıntı için "Durum" bölümüne bakın.

## Arch Linux: kurulum ve çalıştırma

Hazır paketle:

    sudo pacman -U connect-muhammedapps-0.1.0-1-any.pkg.tar.zst
    connect-app

Paketi kaynaktan üretmek için: `cd linux/packaging && makepkg -si`

Kaynaktan çalıştırmak için:

    sudo pacman -S --needed python pyside6 qt6-svg python-cryptography playerctl wireplumber
    # X11 oturumunda uzaktan giriş:
    sudo pacman -S --needed xdotool
    # Wayland oturumunda uzaktan giriş:
    sudo pacman -S --needed python-evdev

    cd linux
    python -m connect_app      # kurmadan çalıştır
    ./install.sh               # ya da kullanıcı hesabına kur

**Güvenlik duvarı** (kullanıyorsanız): UDP 47800 ve TCP 47801 yerel ağa açık olmalı.

    sudo ufw allow from 192.168.0.0/16 to any port 47800 proto udp
    sudo ufw allow from 192.168.0.0/16 to any port 47801 proto tcp
    # firewalld:
    sudo firewall-cmd --permanent --add-port=47800/udp --add-port=47801/tcp && sudo firewall-cmd --reload

**Wayland'de uzaktan giriş** için bir kez:

    sudo cp packaging/70-connect-uinput.rules /etc/udev/rules.d/
    echo uinput | sudo tee /etc/modules-load.d/uinput.conf
    sudo modprobe uinput && sudo udevadm control --reload && sudo udevadm trigger

Ardından oturumu kapatıp açın. Uygulamada **Ayarlar → fare ve klavye izni** kapalı gelir.

**GNOME:** sistem tepsisi için `gnome-shell-extension-appindicator` kurup etkinleştirin.

## Android: APK üretme

İki arayüz vardır; ağ çekirdeği ve servisler ortaktır:

- **`android/build.sh` (hazır APK bununla üretildi):** Gradle'sız, sade Android görünümleri,
  harici kütüphane yok, targetSdk 33. Kullanım betiğin başında yazar.
  `NOTIFICATIONS=0 ./build.sh` bildirim erişimi istemeyen sürümü üretir: Play Protect, internetten
  yüklenen ve bu erişimi isteyen APK'ları engelleyebilir. Bu sürümde bildirim, SMS ve arama aktarımı yoktur.
- **Gradle projesi (Jetpack Compose):** aşağıdaki yollarla derlenir (GitHub Actions'ta derlendi).


- **Android Studio:** `android/` klasörünü açın → *Build → Build APK(s)*.
- **Komut satırı** (Android SDK kurulu): `cd android && ./gradlew assembleDebug`
- **GitHub Actions:** projeyi bir GitHub deposuna gönderin; *Actions* sekmesindeki
  `connect-debug-apk` çıktısını indirin.

APK: `android/app/build/outputs/apk/debug/app-debug.apk`

## Kullanım
1. Bilgisayarda Connect'i açın. Telefon aynı Wi-Fi'da olsun.
2. Telefonda **Cihazlar → Bağlan → Eşleştir**.
3. İki ekrandaki 6 haneli kod aynıysa her iki tarafta onaylayın.

Keşif çalışmazsa (misafir ağı, istemci yalıtımı) IP adresiyle bağlanın.

## Android izinleri
| İzin | Neden |
|---|---|
| İnternet, ağ/Wi-Fi durumu, multicast | Bilgisayarı bulmak ve bağlanmak (yalnızca yerel ağ) |
| Ön plan servisi (bağlı cihaz) | Arka planda bağlı kalmak |
| Bildirim gösterme | Bağlantı durumu, gelen dosya, telefonu bul |
| Açılışta çalışma | Yalnızca "Başlangıçta çalıştır" açıksa servis başlar |
| Bildirim erişimi (isteğe bağlı, sistem ayarı) | Bildirim, SMS ve arama uyarılarını aktarmak |

SMS, telefon, rehber, konum, kamera ve genel depolama izni istenmez.

Android 13+ üzerinde mağaza dışından kurulan APK'da bildirim erişimi gri görünürse:
*Ayarlar → Uygulamalar → Connect → ⋮ → Kısıtlanmış ayarlara izin ver*.

## Durum (v0.1.0)

### Otomatik testle doğrulandı (Ubuntu 24.04, sanal X11, Android ağ çekirdeği JVM'de)
- TLS bağlantısı, kodla eşleştirme, eşleşmemiş cihazın reddi, eşleşmeyi kaldırma
- Yeniden bağlanınca tekrar onay istenmemesi, iki cihazın aynı anda bağlanması
- İki yönde 5 MB dosya aktarımı ve SHA-256 doğrulaması
- Pano, bağlantı, pil, bildirim, bildirime yanıt, zil komutu mesajları (ağ üzerinden)
- UDP keşif sorgusuna yanıt (aynı makinede)
- X11'de fare hareketi; izin kapalıyken engellenmesi
- Medya/ses komutlarının doğru araca iletilmesi (sahte `playerctl`/`wpctl` ile)
- Otomatik başlatma dosyasının yazılıp silinmesi

### Yazıldı, gerçek cihazda henüz denenmedi
- `build.sh` APK'sı derlendi ve imzası doğrulandı, ama **hiçbir cihazda çalıştırılmadı**
- Jetpack Compose sürümü GitHub Actions'ta derlendi (debug APK); cihazda denenmedi
- Tüm Android arayüzü ve servisleri: keşif, otomatik yeniden bağlanma, paylaş menüsü,
  bildirim aktarımı ve yanıt, arama/SMS uyarıları, pil okuma, zil, dosya kaydetme,
  dokunmatik yüzey, klavye, sunum, medya ekranı, açılışta başlatma
- İki fiziksel cihaz arasında Wi-Fi keşfi
- Arch Linux, KDE Plasma, GNOME, XFCE; sistem tepsisi ve masaüstü bildirimleri
- Wayland/uinput girişi, X11'de tuş ve metin yazma, gerçek medya oynatıcı

### Sınırlar / henüz yok
- SMS gelen kutusu yok; SMS yalnızca bildirim olarak gelir, yanıt ancak bildirim destekliyorsa verilir.
- Aramalar yalnızca bildirilir; yanıtlanamaz veya reddedilemez.
- Android 10+ panoyu arka planda okumaya izin vermez: telefondan gönderim düğmeyle yapılır.
- Wayland'de (özellikle GNOME) otomatik pano gönderimi pencere odakta değilken çalışmayabilir.
- Wayland'de metin yazma pano + Ctrl+V ile yapılır: panonuz değişir, terminallerde çalışmaz.
- Android 8/9'da alınan dosyalar uygulamaya özel klasördedir (kaldırınca silinir).
- Klasör gönderme ve yarım kalan aktarımı sürdürme yok. Yalnızca Türkçe.
- AUR paketi yok.

## Geliştirme
    linux/tests/run.sh     # kotlinc + org.json varsa uçtan uca testler de çalışır

Yapı: `android/`, `linux/`, `protocol/PROTOCOL.md`.
KDE Connect kodu kullanılmamıştır; protokol ona uyumlu değildir.
