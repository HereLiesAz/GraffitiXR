# Patakaran sa Privacy ng GraffitiXR

**Huling na-update:** 2026-12-30

**Epektibo:** 2026-12-30

Ginawa ni HereLiesAZ ang GraffitiXR. Libre ito at nababasa ang source code (source-available). Sinasabi ng pahinang ito kung ano ang ginagawa ng app sa iyong impormasyon.

## Sa madaling salita

*   Walang account, walang ads, walang sarili naming analytics, at walang sarili naming server.
*   Hindi namin natatanggap ang iyong mga larawan, proyekto o lokasyon, maliban kung ikaw mismo ang magpadala.
*   May ilang feature na nagpapadala ng data sa Google, GitHub, Hugging Face, ibang telepono o app na pipiliin mo. Nakalista lahat sa ibaba.

## Ang nananatili sa iyong telepono

Nakaimbak ang mga proyekto at setting sa pribadong storage ng app. Nagdadagdag ka ng larawan gamit ang photo o file picker ng Android, o sa pag-share nito sa app; ang pinili mo lang ang ibinibigay ng picker. Ang larawang ginamit bilang disenyo o background ay sine-save bilang bagong larawan, wala ang nakatagong detalye (gaya ng GPS) ng orihinal na file. Sa telepono mo tumatakbo ang pag-alis ng background, gamit ang modelong kasama sa app. Ang malaking disenyo ay itinatago rin sa buong laki, para makita ang detalye kapag hindi gumagalaw ang telepono; tinatanggal din ang mga nakatagong detalye nito.

## Mga pahintulot

*   **Camera:** para sa AR at overlay view, pagkuha ng iyong pader at pag-scan ng Link code.
*   **Lokasyon (opsyonal):** tingnan sa ibaba.
*   **Storage:** sa Android 9 at mas luma lang, hinihingi kapag nag-save ka ng larawan o timelapse sa gallery.
*   **Internet at estado ng network:** para sa mga feature sa ibaba na gumagamit ng network.

## Lokasyon at direksyon

Hinihingi ng app ang lokasyon kapag sinimulan mong kunan ang iyong Doodle sa AR. Gumagana ito kahit wala. Kung papayagan mo, itinatala ng proyekto kung saan kinuha (latitude, longitude, altitude at accuracy). Kinukuha ito ng Android sa Google Play services.

Itinatala rin ng proyekto kung paano hinawakan ang telepono, kasama ang direksyon ng compass.

Inaalis ng **Ibahagi ang proyekto** at Link ang lahat ng lokasyon sa kopyang ipinapadala. Nananatili rito ang direksyon ng compass at mga anggulo ng telepono.

## Google Play Services para sa AR (ARCore)

Tumatakbo ang app na ito sa [Google Play Services para sa AR (ARCore)](https://play.google.com/store/apps/details?id=com.google.ar.core), na ibinibigay ng Google LLC at saklaw ng [Patakaran sa Privacy ng Google](https://policies.google.com/privacy).

Gumagamit ang AR mode ng ARCore sa mga teleponong sumusuporta. Pinoproseso ng ARCore ang mga larawan ng camera at data ng motion sensor para masubaybayan ang telepono. Ayon sa Google, kinokolekta rin nito ang:

*   identifier ng iyong Google account kung naka-sign in ka, o identifier ng device kung hindi;
*   data ng performance at diagnostics tungkol sa app, ARCore at telepono;
*   kung aling mga function ng ARCore ang ginagamit ng app.

Ayon sa Google, ginagamit ito para sukatin ang paggamit at performance at pahusayin ang AR, hindi ibinabahagi sa ikatlong partido, at naka-encrypt habang ipinapadala. Tingnan ang [kinokolekta ng ARCore](https://developers.google.com/ar/develop/play-safety-label) at [kung paano ito hinahawakan ng Google](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

## Cloud Anchors (kung papayagan mo lang)

Ibinabalik ng Cloud Anchors ang mga gilid ng pader mo sa susunod na pagbisita. Nagtatanong ang app sa unang beses na markahan mo ang mga gilid. Hangga't hindi ka pumapayag, walang ipinapadala para rito.

Para mapagana ang session na ito, ipoproseso ng Google ang data ng sensor (hal. camera at lokasyon). [Alamin pa](https://support.google.com/ar?p=how-google-play-services-for-ar-handles-your-data).

*   **Ang ipinapadala:** visual data ng pader mula sa camera, kasama ang posisyon ng telepono kaugnay nito, kapag ginagawa ang anchor at muli kapag hinahanap ito ng app.
*   **Gaano katagal:** ayon sa Google, binubura sa loob ng 24 oras ang visual data na in-upload para gumawa ng anchor. Itinatago ng Google ang anchor na nabuo mula rito. Humihingi ang app ng 1 araw.
*   **Ang ID ng anchor** ay naka-save sa proyekto at kasama sa mga kopyang ibinabahagi mo.
*   **Pag-off:** Settings → Privacy → Cloud Anchors. Ititigil nito ang susunod na paggamit. Hindi nito binubura ang mga nagawa nang anchor, pati ang pagbura ng proyekto; walang button para rito ang app.
*   **Sa labas:** kung pinayagan mo rin ang eksaktong lokasyon at sinusuportahan ito ng telepono, binubuksan ng app ang Geospatial na serbisyo at building geometry ng ARCore. Pinoproseso ng Google ang eksakto mong lokasyon at ang nakikita ng camera para matukoy kung nasaan sa mundo ang pader, at sinasabi nitong maaari nitong itago ang lokasyon nang walang pagkakakilanlan para pahusayin ang mga serbisyo nito. Nase-save ang posisyong iyon sa proyekto; wala ito sa mga kopyang ibinabahagi mo o ipinapadala sa Link. Kapag pinatay mo ang Cloud Anchors, patay rin ito.

## Link (dalawang telepono)

Direktang ikinokonekta ng Link ang dalawang telepono sa iisang Wi-Fi o hotspot. Naka-encrypt ito at walang dumadaan sa server. Nagpapakita ang host ng QR code; sinumang mag-scan nito ay makakasali, kaya ipakita lang sa pinagkakatiwalaan mo.

*   Ipinapadala ng host ang proyekto (walang lokasyon), ang Doodle nito at mga pagbabago, at mga larawan ng camera nito kung gustong makita ng kabilang telepono.
*   Ipinapadala ng kabilang telepono ang mga pagbabago nito. Nagpapadala rin ito ng mga frame ng camera para mas makasubaybay ang host; naka-on ito bilang default. I-off sa teleponong iyon sa Mga setting (**Link: gamitin din ang camera ng teleponong ito**).
*   Maaaring magtabi ng kopya ng proyekto ang kabilang telepono.

## Pagbabahagi at ibang app

Walang mangyayari rito kung hindi mo gagawin.

*   Gumagawa ang **Ibahagi ang proyekto** ng file na may mga larawan, Doodle, setting, direksyon ng compass at ID ng anchor kung mayroon, walang lokasyon. Ikaw ang pipili kung saan ito pupunta.
*   Sine-save sa gallery ang mga na-export na larawan at timelapse video, kung saan makikita ng ibang app na pinayagan mo.
*   Maaaring ipadala ng tool na **Stencil** ang disenyo mo sa hiwalay na app na Stencil Artist. Maaaring magpadala pabalik ng larawan o proyekto ang Stencil Artist at Graffux. May sarili silang patakaran sa privacy.
*   Bumubukas sa browser o store app ang mga link (gaya ng releases page o store page).

## Mga ulat ng pag-crash

Hindi kailanman nag-a-upload ng ulat ng pag-crash ang inilabas na app. Pagkatapos mag-crash, iniaalok nito ang **I-share ang report** sa susunod na pagbukas. Walang ipinapadala kung hindi mo gagamitin, at ikaw ang pipili kung saan. Laman ng ulat ang petsa, modelo ng telepono, bersyon ng Android, bersyon ng app, ang error at hanggang 1,000 linya ng sariling log ng app, na maaaring may mga pangalan ng file at detalye ng proyekto. Hindi isinusulat ng app ang lokasyon mo sa log.

Ang mga developer (debug) build lang ang makakapag-upload ng ulat, kung i-on ito ng developer at maglagay ng GitHub token. Nagiging **pampublikong** issue ito sa GitHub.

## Diagnostics

Kung i-on mo ang **Diagnostics at Awtomatikong Screenshot**, nagse-save ang app sa telepono ng mga screenshot (na maaaring magpakita ng view ng camera) at mga sukat ng tracking. Kinokopya ng **Copy + share report** doon ang text report sa clipboard at pinapayagan kang ipadala ito kasama ng mga file. May modelo ng telepono at bersyon ng Android, walang lokasyon.

## Mga update at download

*   **Pagsusuri ng update:** tuwing bubukas ang app, naghahanap ito ng mas bagong bersyon. Walang setting para patayin ito. Sa Google Play nagtatanong ang install mula sa Google Play; sa GitHub ang iba. Walang ipinapadala tungkol sa mga proyekto mo. Nakikita ng server ang IP address mo, gaya ng anumang web request. Walang ini-install kung hindi mo pipiliin.
*   **Line drawing:** kung i-on mo ang Mga linya (sa mga bersyong mayroon nito), magtatanong muna ang app bago mag-download mula sa huggingface.co ng modelong mga 34 MB. Walang dalang impormasyon tungkol sa iyo o sa mga proyekto mo ang kahilingan; nakikita ng server ang IP address mo. Sa telepono mo na ginagawa ang guhit pagkatapos.

## Backup at bagong telepono

Hindi isinasama ang data ng app sa cloud backup ng Google. Kung lilipat ka ng telepono gamit ang device-to-device transfer ng Android (Android 12 pataas), makokopya ang mga proyekto mo, kasama ang mga lokasyon, at ang mga setting.

## Pagtatago at pagbura

Nananatili ang nasa telepono mo hanggang burahin mo ang proyekto, linisin ang data ng app o i-uninstall ito. Hindi nito inaalis ang mga na-export na file sa gallery, mga kopyang ibinahagi mo at mga kopya sa naka-link na telepono. Wala kaming buburahin, maliban sa ipinadala mo sa amin, gaya ng ulat na nai-post sa GitHub.

## Seguridad

Walang paraan ng pag-iimbak o pagpapadala ng data na lubos na ligtas, at hindi namin ito magagarantiya.

## Mga bata

Hindi para sa mga batang wala pang 13 ang app, at hindi kami sadyang nangongolekta ng personal nilang impormasyon. Kung magulang o tagapag-alaga ka at sa tingin mo ay nagpadala sa amin ng personal na impormasyon ang anak mo, makipag-ugnayan at buburahin namin ang hawak namin.

## Mga pagbabago

Maaari naming i-update ang patakarang ito. Ilalagay ang mga pagbabago sa pahinang ito na may bagong petsa.

## Makipag-ugnayan

Mga tanong o mungkahi: https://github.com/HereLiesAz/GraffitiXR/issues
