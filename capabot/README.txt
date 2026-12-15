ÇAPA BOTU - Fabric 1.21.6 (sadece istemci)

NE YAPAR
Etrafındaki (4.4 blok menzil) toprak ve iri taneli toprak bloklarını çapalar. İri taneli toprak
önce toprağa, sonra tarım toprağına dönüştüğü için iki kez çapalanır. Çevrede çapalanacak blok
kalmayınca yürüyerek (aynı seviyede) toprak arar. Ulaşılabilir toprak kalmayınca durur ve
elindeki çapayı yere bırakır.
Sohbete hiçbir şey yazmaz.

KULLANIM
- Hotbar'a bir çapa koy (bot kendisi seçer).
- F4: başlat / durdur
- F12: hız değiştir (1x -> 2x -> 3x -> 1x), ekranda "Hız: 2x" yazar.
  (Tuşlar: Ayarlar > Kontroller > Çapa Botu, istediğin tuşa değiştirebilirsin)
- Hız çapalama aralığını kısaltır (delay / hız). Yürüme hızı değişmez, düşme güvenliği için.
  Hızlı tıklama sunucunun spam korumasını tetikleyebilir, sorun olursa 1x'e dön.
- Üstü boş olmayan blok (ekin, eşya vb.) çapalanmaz.
- Kırılabilir çapa 2 kullanım kalınca durur, çapayı bırakmaz. Kırılmaz çapada bu kontrol yoktur.
- Bir menü açıkken bekler.

SIRALI (YILAN) MOD  (config: snake=true, right=true)
- Alanın içinde, şerit yönüne (bakış yönüne) dönük dur ve F4'e bas.
- Bot önce geri ve yan tarafa gidip alanın köşesini bulur, sonra şerit şerit (yılan gibi) çapalar:
  her şeritte 3 blok ilerler, menzildeki her şeyi çapalar, şerit bitince 6 blok yana kayıp ters yönde döner.
- Şeritler bitince, atlanan blok kaldıysa en yakın topraktan başlayarak onları da temizler.
- right=false yaparsan şeritler sola doğru ilerler.

YÜRÜME VE DÜŞMEME GÜVENLİĞİ
- Sadece altı sağlam bloklu hücrelerden yürür (boşluk, su, lav, ateş, magma, buz üstünden yürümez).
- Kenarda çömelerek yürür (çömelen oyuncu kenardan düşmez).
- Kaygan zemin (buz) olan yerlere yürümez, kayıp düşme riski var.
- Yükseklik aniden düşerse kendini durdurur. Yukarı/aşağı basamak çıkmaz, aynı seviyede kalır.

AYAR: config/capabot.txt  ->  delay | grass | radius | snake | right | walk | searchradius

KURULUM: golembot ile aynı (GitHub derlemesi). Jar'ı ~/.minecraft/mods içine koy, Fabric API ile birlikte.
