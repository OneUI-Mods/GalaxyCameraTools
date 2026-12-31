# Galaxy Camera Tools

[日本語](../README.md) · [English](../README.en.md) · [한국어](README.ko.md) · [简体中文](README.zh-CN.md) · [繁體中文](README.zh-TW.md) · [Русский](README.ru.md) · [Português (Brasil)](README.pt-BR.md) · [Bahasa Indonesia](README.id.md) · [Türkçe](README.tr.md) · [Español](README.es.md)

Galaxy Camera Tools; Samsung Kamera, Samsung Capture, Camera Assistant ve Expert RAW uygulamalarını genişleten deneysel bir Vector modülüdür. Her özellik bağımsız olarak açılıp kapatılabilir; ayarlar uygulama ile Camera Assistant arasında senkronize kalır.

En güncel imzalı sürüm APK’larına [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) veya [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases) üzerinden ulaşabilirsiniz.

## Gereksinimler

64 bit ARM (`arm64-v8a`) mimarili bir Galaxy cihaz, Android 15 (API 35) veya üzeri, desteklenen bir root ortamı ve libxposed API 102 destekli Vector gereklidir. Uygulama Android 17’yi (API 37) hedefler.

- **Android 15 / One UI 7 ve Android 16 / One UI 8**: uyumlu Samsung Kamera sürümlerinde başlatma optimizasyonunu, yerleşik deklanşör sesi anahtarını ve Samsung Capture ile kamera ekranı kaydı/ekran görüntüsü sırasındaki zorunlu seslerin bastırılmasını destekler.
- **Android 17 / One UI 9**: yukarıdakilere ek olarak fotoğraf/video geliştirmeleri, Expert RAW, Camera Assistant, Hızlı Panel el feneri ve üçüncü parti uygulamalarda ek Camera2 lenslerini destekler.

## Özellikler

| Özellik | Davranış |
| --- | --- |
| Samsung Kamera başlatma optimizasyonu | Başlatma sırasında gereksiz broadcast receiver kayıtlarını atlar |
| Deklanşör sesi | Samsung Kamera ayarlarında yerleşik deklanşör sesi anahtarını gösterir ve desteklenen sürümlerde zorunlu çalmayı kaldırır; Android 15–17’de Samsung Capture (`com.samsung.android.app.smartcapture`) zorunlu seslerini de bastırır |
| 60 fps fotoğraf önizlemesi | Desteklenen fotoğraf önizlemelerinde yakınlaştırma ve hafif sıcaklık uyarıları sırasında 60 fps istemeye devam eder; yüksek sıcaklıkta varsayılan hıza döner |
| Daha hafif fotoğraf önizlemesi | Kaydedilen fotoğraf çözünürlüğünü koruyarak desteklenen arka kamera fotoğraf önizleme çözünürlüğünü düşürür |
| Etkin lensi göster | Önizlemenin üst kısmında kullanılan fiziksel lensi stok arayüzle uyumlu şekilde dikey ve yatay modlarda gösterir |
| Samsung Kamera lens geçişi | Fotoğraf ve Video modlarında Süper Sabit ve ufuk kilidi dâhil canlı önizlemede akıcı logaritmik yakınlaştırma yapar |
| 3× telefoto lensi hiç kullanma | KernelSU / APatch / Magisk için HAL yardımcı modülü gerekir (uygulama içi kurulum ve otomatik güncelleme desteklenir). 3×’te geniş açı kırpma kullanılır, 5× kullanılabilir kalır. Kapalıyken HAL davranışı %100 stoktur |
| Makro modu | Samsung Kamera’ya yerleşik Makro modu ekler (HAL yardımcı modülü v0.2.45+ gerekir). 0.6× ultra geniş lense sabitlenir, lazer AF’yi korur ve 0.6 / 1 / 2 / 3 / 5 / 10 / 15× kısayollarıyla 15×’e kadar yakınlaştırır |
| Normal videoda 120 fps | Desteklenen arka FHD ve UHD 120 fps kayıt seçeneklerini normal Video moduna ekler |
| Ultra geniş ışık | Arka ultra geniş lenste stok flaş ve video ışığını kullanır |
| Flaş sırasında odak kilidi | Flaş öncesi odak konumunu korur, çekim veya iptal sonrası AF’ye döner |
| Hızlı Panel el feneri | Arka kamera fotoğraf ve normal video kullanımında el fenerini kontrol etmeyi sağlar |
| Expert RAW lens geçişi | Yeni lense yakınlaştırıp uzaklaştırarak akıcı geçiş yapar |
| Üçüncü parti uygulamalarda Camera2 | Desteklenen kamera uygulamalarında ek arka lensleri seçmeyi sağlar |

## Kurulum ve Kullanım

1. [OneUI Mods Manager](https://github.com/OneUI-Mods/OneUIModsManager) veya [GitHub Releases](https://github.com/OneUI-Mods/GalaxyCameraTools/releases) üzerinden imzalı sürüm APK’sını yükleyin.
2. Vector’da Galaxy Camera Tools’u etkinleştirin ve kullanacağınız özelliklere göre aşağıdaki hedefleri seçin.
3. Kurulum veya güncelleme sonrası hedef uygulamaları zorla durdurup yeniden açın. SystemUI seçiliyse SystemUI’yi yeniden yükleyin ([Galaxy Reload](https://github.com/OneUI-Mods/galaxy-reload) kullanabilirsiniz).
4. Galaxy Camera Tools veya Camera Assistant içinden istediğiniz özellikleri açın. Temiz kurulumda tüm kamera anahtarları kapalıdır.

| Özellikler | Vector kapsamı |
| --- | --- |
| Başlatma optimizasyonu, deklanşör sesi, fotoğraf, video, etkin lens, 3× atlama, Makro modu, ultra geniş ışık, odak kilidi | Samsung Kamera |
| Kamera ekran kaydı ve ekran görüntüsü zorunlu ses bastırma | Samsung Capture (`com.samsung.android.app.smartcapture`) |
| Camera Assistant ek ayarları | Camera Assistant |
| RAW lens geçişleri | Expert RAW |
| Hızlı Panel el feneri | Samsung Kamera ve SystemUI |
| Üçüncü parti uygulamalarda ek lensler | Kullanmak istediğiniz her kamera uygulamasını ekleyin |

### 3× Atlama ve Makro Modunu Kullanma

Camera2 aynı arka kamerada geniş açı ve yaklaşık 3× telefoto lens algıladığında ayarlar görünür. Makro ayrıca ultra geniş açı lens gerektirir. Kurulumda ve açılışta CamX SAT ve MCX kitaplıkları doğrulanır. Mevcut yamalar iki telefoto lensli dört kamera için tasarlanmıştır. Uyumsuz HAL özgün davranışını korur.

1. **Kamera** sekmesinin en üstündeki **HAL yardımcı modülü** kartından kurulumu (veya güncellemeyi) başlatın ve root izni verin. Bağımsız ZIP dosyasını KernelSU / APatch / Magisk üzerinden de kurabilirsiniz.
2. İlk kurulum ve her yardımcı modül güncellemesinden sonra cihazı **normal olarak yeniden başlatın**. Etkinleştikten sonra yumuşak yeniden başlatma da desteklenir.
3. Kart etkin durumunu gösterdiğinde **3× telefoto lensi hiç kullanma** veya **Makro modu** seçeneğini açın ve Samsung Kamera’yı yeniden başlatın.

Galaxy Camera Tools açıldığında yerleşik sürüm daha yeniyse yardımcı modülü otomatik günceller. Makro modu için v0.2.45 veya üzeri yardımcı modül ve normal yeniden başlatma gerekir.

### Arayüz, Temalar ve Ayarlar

Android 17’de **Kamera**, **Expert RAW**, **Camera2** ve **Durum ve bilgi** olmak üzere dört sekme bulunur; Android 15 ve 16’da yalnızca Kamera ile Durum ve bilgi görünür. Uygulama Material 3 (açık/koyu) ve **Material You** dinamik renklerini destekler.

- **Deklanşör sesi** için önce Kamera sekmesinde kilidi açın, ardından Samsung Kamera ayarlarından deklanşör sesini değiştirin.
- **Akıcı lens geçişi** Samsung Kamera ve Expert RAW için ayrı ayarlanır ve 60 fps önizleme kapalıyken de çalışır.
- **Ek Camera2 lensleri** için hedef uygulamada kamera izni ve lens seçici bulunmalıdır.
- Ayarlara veya kayıtlı analiz sonuçlarına bağlı işlemler, açılış sonrası **ilk kilit açmayı** sistem bildirimiyle bekler; düzenli yoklama veya ek arka plan servisi kullanmaz.

## Desteklenen Diller

Uygulama aşağıdaki 10 dili tam olarak destekler. Android 13 ve sonrasında Android’in uygulama başına dil ayarlarından (**Ayarlar → Uygulamalar → Galaxy Camera Tools → Dil**) uygulama dilini sistem dilinden bağımsız olarak değiştirebilirsiniz.

- İngilizce (`en`)
- Japonca (`ja`)
- Korece (`ko`)
- Basitleştirilmiş Çince (`zh-CN`)
- Geleneksel Çince (`zh-TW`)
- Rusça (`ru`)
- Portekizce (Brezilya) (`pt-BR`)
- Endonezce (`id`)
- Türkçe (`tr`)
- İspanyolca (`es`)

## Güncellemeler Sonrası Uyumluluk

Hedef bir uygulama güncellendikten sonra önce Galaxy Camera Tools’u açıp hazırlığın bitmesini bekleyin, ardından hedef uygulamayı yeniden açın. Modül sabit derleme listeleri yerine DexKit 2.3.1 ile sınıf, yöntem ve alanları dinamik olarak eşleştirir ve sonuçları sürüm nesillerine göre önbelleğe alır. Benzersiz eşleşme bulunamayan özellikler güvenle atlanır.

## Sınırlamalar ve Kontrol

- 120 fps yalnızca desteklenen arka FHD/UHD 16:9 ayarları içindir (8K, HD, ön kamera veya özel en-boy oranları dâhil değildir).
- 60 fps fotoğraf önizlemesi çözünürlük, ışık, sıcaklık ve kamera işleme koşullarına bağlıdır; Samsung termal korumaları korunur.
- **Daha hafif fotoğraf önizlemesi** yalnızca önizleme çözünürlüğünü düşürür, kaydedilen fotoğraf çözünürlüğünü değiştirmez.
- Hızlı Panel el feneri kameradan çıkıldığında otomatik kapanır; sıcaklık ve pil korumaları korunur.
- Önemli çekimlerden önce kısa bir test kaydı alarak görüntü, ses ve özellikleri doğrulayın.

## Devre Dışı Bırakma ve Kurtarma

Bir özelliği kapatmak için anahtarını kapatıp hedef uygulamayı yeniden açın; tüm modülü durdurmak için Vector’da devre dışı bırakıp hedef süreçleri yeniden yükleyin.

Çökme koruması (**CrashGuard**), modül işleminden sonraki iki dakika içinde üç doğrulanmış çökme tespit ederse o uygulamadaki değişiklikleri askıya alır (normal yeniden başlatmalar ve arka plan ANR’leri sayılmaz). Modül veya hedef uygulama güncellendiğinde otomatik sıfırlanır; **Durum ve bilgi** bölümünden elle de sıfırlanabilir.

## Geliştirme ve Lisans

Sürüm APK’sı yalnızca `arm64-v8a` ve yukarıdaki 10 dili içerir; R8 kod/kaynak küçültme, gereksiz meta veri temizliği ve V2/V3 imzalama ile optimize edilmiştir. Modül kapsam dışındaki yardımcı süreçlerden derhâl ayrılır.

Derleme, tasarım ve doğrulama için [geliştirici kılavuzuna](development.md) ve [derleme ortamına](build-environment.md) bakın. Sorunları cihaz modeli, OS/uygulama sürümleri ve yeniden oluşturma adımlarıyla birlikte [Issues](https://github.com/OneUI-Mods/GalaxyCameraTools/issues) üzerinden bildirin.

Uygulama [MIT License](../LICENSE) ile lisanslanmıştır. **Durum ve bilgi → Açık kaynak lisansları** ekranından lisansları tam ekran arayabilir ve kopyalayabilirsiniz. Samsung ikili dosyaları, görselleri veya kodları dâhil değildir.

[OneUI Mods uygulama kataloğu](https://github.com/OneUI-Mods)

## Geliştirmeye destek olun

Bu projeyi yararlı bulduysanız çalışmalarıma [GitHub Sponsors](https://github.com/sponsors/ryuya0124) üzerinden destek olabilirsiniz.

[![Geliştirmeye destek olun](https://img.shields.io/badge/Sponsor-EA4AAA?style=for-the-badge&logo=githubsponsors&logoColor=white)](https://github.com/sponsors/ryuya0124)
