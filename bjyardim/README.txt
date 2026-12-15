BLACKJACK YARDIMCISI - Fabric 1.21.6 (sadece istemci)

NE YAPAR
Masadaki yazılardan (senin kartların ve krupiyenin açık kartı) öneriyi okur ve
ekranın sol üstüne KART ÇEK / DUR / KATLA / BÖL yazar. Otomatik oynamaz.
Kurallar: 6 deste, krupiye yumuşak 17'de durur, katlama ilk iki kartta.

TUŞLAR (Ayarlar > Kontroller > Blackjack Yardımcısı)
  F8   Yardımcıyı aç/kapat (ekranda 2 saniyelik yazı çıkar)
  F10  Otomatik oyunu aç/kapat (her açılışta KAPALI başlar)
  F7   Yakındaki yazıları config/bjyardim-debug.txt dosyasına yazar

TAM OTOMATİK OYUN (F10)
  F10'a basınca bot şunları yapar:
   1) Koltukta değilsen en yakın "BOŞ KOLTUK" yazısına bakıp sağ tıklar ve oturur.
   2) "BAHİSLER AÇIK" mesajı gelince 1-2 saniye bekleyip /bj <miktar> yazar (tam sayı: 10k, 640k, 100m...).
   3) "SIRA SENDE" menüsünde stratejinin dediği butona basar (KART ÇEK / DUR / KATLA / BÖL).
   4) Sonucu oyuncu yazısındaki +30K / -20K değerinden okur, net kâr/zararı tutar.
   5) Sonraki el için bahsi hesaplar ve tekrar eder.
  BAHİS: bankroll=1m yazarsan ana bahis paranın %20'si olur (betpercent=20, 1m için 200k), para
  azaldıkça/arttıkça kendiliğinden küçülür/büyür (hep 10k'nın katı). bankroll=0 ise hep 10k.
  Kayıp limiti: stoploss x ana bahis ile bankroll'un %50'sinden (stoppercent) küçük olanıdır, böylece para bitmez.
  Ana bahis kayıptan sonra: progression=martingale ise kayıptan sonra 2 katı (en fazla 100m),
  kazanınca ana bahse döner. Bahis hiçbir zaman kalan kayıp hakkının yarısını geçmez
  (katlama payı), kayıp limiti (stoploss x ana bahis = 500k) dolunca bot durur.
  Kayıptan sonra bahis büyütmek kazanma şansını artırmaz, sadece dalgalanmayı artırır.
  progression=flat yaparsan hep ana bahis oynar.
  DURMA: kayıp limiti, el limiti (maxhands), bakiye yetersiz mesajı, F10.
  Sohbete hiçbir şey yazılmaz. /bj komutu senin yerine sunucuya gönderilir (sen yazmış gibi).
  Sigorta menüsü gibi tanımadığı bir menüde takılırsa config/bjyardim-menu.txt dosyasına yazar.
  Oturamıyorsa F7'ye basıp config/bjyardim-debug.txt dosyasını gönder (koltuk varlığını arayacağım).

AYAR
  config/bjyardim.txt:  krupiye | autodelay | maxhands | bet=10k | bankroll=0 | betpercent=20 | stoppercent=50 | maxbet=100m | progression=martingale/flat | stoploss=50 | sitbet=true/false | seatoffset=-1.0

Mod sohbete hiçbir şey yazmaz, sunucuya hiçbir şey göndermez. Sadece okur ve
senin ekranına çizer.

KURULUM
1) Java 21:   sudo apt install openjdk-21-jdk
2) Gradle 8.x gerekir (Linux Mint'in apt gradle'ı çok eski):
     curl -s "https://get.sdkman.io" | bash
     (terminali kapatıp aç)  sdk install gradle 8.14.3
3) Bu klasörde:   gradle build
4) Çıkan dosya:   build/libs/bjyardim-1.0.0.jar
5) Jar'ı ~/.minecraft/mods klasörüne koy. Yanında Fabric API (1.21.6) de olmalı.

SORUN ÇIKARSA
- Sürüm hatası: fabricmc.net/develop adresinde 1.21.6'yı seç, gösterdiği
  yarn_mappings / loader_version / fabric_version değerlerini gradle.properties'e yaz.
- Kartlar okunmuyorsa masanın başında F7'ye bas, config/bjyardim-debug.txt dosyasının içeriğini gönder.
