DEMİR GOLEM BOTU - Fabric 1.21.6 (sadece istemci)

NE YAPAR
Odadaki spawnerları (4.5 blok menzil) bulur, her birine sağ tıklar, depo menüsündeki
"HEPSİNİ TOPLA" butonuna basar, menüyü kapatır, envanterdeki demirleri yere atar ve
depo boşalana kadar tekrar eder. Hepsi bitince ayarlı süre kadar bekleyip yeniden başlar.
Sohbete hiçbir şey yazmaz.

KULLANIM
- Spawner odasının ortasında dur (hepsi 4.5 blok içinde olsun).
- Elinde BOŞ bir slot seçili olsun (spawn yumurtası varsa bot başlamaz).
- F6: başlat / durdur
- F9: hız değiştir (1x -> 2x -> 3x -> 1x). Ekranda "Hız: 2x" yazar.
  (Tuşlar: Ayarlar > Kontroller > Demir Golem Botu)
- İtemlerin gitmesini istediğin yere bir OBSİDYEN bloğu koy. Bot 12 blok içindeki en yakın
  obsidyene bakıp itemleri o yöne atar. Obsidyen yoksa config'teki droptarget'a, o da yoksa
  hafif aşağı atar. Başlarken ekranda "obsidyen bulundu / YOK" yazar.
- Hızlı modlar (2x, 3x) bekleme sürelerini kısaltır. Ping yüksekse menü işlemleri kaçabilir
  ve sunucu hızlı tıklama yüzünden seni atabilir. Sorun çıkarsa 1x'e dön.
- Ayarlar: config/golembot.txt  (atılacak item, bekleme süresi, atma noktası)

KURULUM (blackjack moduyla aynı)
1) sudo apt install openjdk-21-jdk
2) curl -s "https://get.sdkman.io" | bash   (terminali kapat-aç)   sdk install gradle 8.14.3
3) Bu klasörde:  gradle build
4) build/libs/golembot-1.0.0.jar dosyasını ~/.minecraft/mods içine koy (Fabric API ile birlikte)

SORUN ÇIKARSA
Derleme hatası olursa hata satırını gönder. Menü açılmıyorsa ya da buton bulunmuyorsa söyle.
