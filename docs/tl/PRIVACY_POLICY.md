# Patakaran sa Privacy para sa GraffitiXR

**Huling Na-update:** 2026-12-25

Binuo ng HereLiesAZ ang GraffitiXR app bilang source-available na app (tingnan ang LICENSE at docs/LICENSING.md ng repository para sa mga tuntunin). Ang SERBISYONG ito ay ibinibigay ng HereLiesAZ nang walang bayad at nilayon para sa paggamit kung ano man.

Ginagamit ang page na ito upang ipaalam sa mga bisita ang tungkol sa aming mga patakaran sa pangongolekta, paggamit, at pagsisiwalat ng Personal na Impormasyon kung may nagpasya na gamitin ang aming Serbisyo.

Kung pipiliin mong gamitin ang aming Serbisyo, sumasang-ayon ka sa pangongolekta at paggamit ng impormasyon kaugnay ng patakarang ito. Ang Personal na Impormasyon na aming kinokolekta ay ginagamit para sa pagbibigay at pagpapabuti ng Serbisyo. Hindi namin gagamitin o ibabahagi ang iyong impormasyon sa sinuman maliban sa inilarawan sa Patakaran sa Privacy na ito.

## Koleksyon at Paggamit ng Impormasyon

Para sa isang mas mahusay na karanasan, habang ginagamit ang aming Serbisyo, maaari naming hilingin sa iyo na magbigay sa amin ng ilang personal na nakakapagpakilalang impormasyon, kabilang ngunit hindi limitado sa:

* **Data ng Camera:** Nangangailangan ang app ng access sa camera ng iyong device upang ipakita ang view ng Augmented Reality (AR), Overlay mode, at para kumuha ng mga larawan para sa mga target ng proyekto. Lokal na pinoproseso ang data ng camera sa iyong device at hindi ipinapadala sa aming mga server maliban kung tahasan mong pipiliin na magbahagi ng project file. Sa AR mode, sangkot ang Google sa dalawang bagay: pinoproseso ng ARCore ang data ng camera para subaybayan ang device, at nagpapadala ang Cloud Anchors ng data ng mga visual na katangian ng iyong pader sa Google (tingnan ang “Cloud Anchors” sa ibaba).
* **Storage / Mga Larawan:** Walang hinihinging pahintulot sa storage ang app. Ang mga larawang idinadagdag mo ay dumarating sa pamamagitan ng photo picker o file picker ng Android system, na nagbibigay sa app ng access lamang sa file na pinili mo. Ang mga proyekto ay sine-save sa pribadong storage ng app, at ang mga na-export na larawan ay sine-save sa photo gallery ng iyong device.
* **Data ng Lokasyon (Opsyonal):** Humihingi lamang ang app ng pahintulot sa lokasyon kapag sinimulan mong kumuha ng AR target. Kung ibibigay mo ito, itinatala ng capture record ng target na iyon kung saan ito kinuha (latitude, longitude, altitude at katumpakan). Lokal itong sine-save sa project file at aalis lamang sa iyong device kung ikaw mismo ang magbabahagi o mag-e-export ng project file na iyon. Hindi ito kailanman ipinapadala ng Link (pagbabahagi ng session sa pangalawang device): natatanggap ng kabilang device ang proyekto nang walang anumang lokasyon.

## Mga Ulat ng Pag-crash

Ang inilabas na app ay hindi kailanman nag-a-upload ng crash report. Kung mag-crash ito o makabawi mula sa internal na error, isang ulat ang isinusulat sa pansamantalang file sa iyong device, at sa susunod mong pagbukas ay may dialog na nag-aalok ng **I-share ang report**. Walang ipinapadala hangga't hindi mo ito ginagamit, at ikaw ang pipili kung saan ito pupunta (mail, chat at iba pa).

Nilalaman ng ulat:

*   kung ang pag-crash ay pumatay sa app o nabawi (nahuli at nagpatuloy ang app);
*   ang petsa at oras ng pag-crash;
*   ang manufacturer at modelo ng iyong device, at ang bersyon ng iyong Android;
*   ang pangalan ng bersyon ng app;
*   ang stack trace ng exception; at
*   hanggang sa huling 1,000 linya ng sariling logcat output ng app (limitado lamang sa proseso ng app na ito — hindi ang buong-sistemang log).

Ang mga developer (debug) build lang ang may dagdag na opsyonal na pag-upload sa **Settings > Mga ulat ng pag-crash** (naka-off bilang default, at nangangailangan ng GitHub token na ikaw mismo ang maglalagay). Kapag naka-on, isinasampa ang ulat bilang **pampublikong isyu** sa github.com/HereLiesAz/GraffitiXR na makikita ng kahit sino.

## Mga Tagabigay ng Serbisyo

Maaari kaming gumamit ng mga third-party na kumpanya at indibidwal dahil sa mga sumusunod na dahilan:

* Upang mapadali ang aming Serbisyo;
* Upang ibigay ang Serbisyo sa ngalan namin;
* Upang magsagawa ng mga serbisyong nauugnay sa Serbisyo;o
* Upang tulungan kami sa pagsusuri kung paano ginagamit ang aming Serbisyo.

Ang pag-isolate ng paksa (pag-alis ng background) ay gumagamit ng **U²-Net**, isang modelong kasama na sa app, nang buo sa iyong device. Walang dina-download para dito at walang larawang lumalabas sa device.

Ang iginuhit na **Mga linya** ay gumagamit ng dalawa pang modelo (Informative Drawings, mga 34 MB sa kabuuan) na wala sa app. Sa unang beses na buksan mo ang Mga linya, o buksan ang pag-aaral habang nagpipinta, magtatanong ang app; kung pumayag ka, ida-download ang mga ito mula sa huggingface.co. Walang dalang impormasyon tungkol sa iyo o sa iyong mga proyekto ang mga kahilingan; gaya ng anumang web request, nakikita ng server ang iyong IP address. Pagkatapos ay tumatakbo ang mga ito nang buo sa iyong device, offline.

Sa mga device na sumusuporta rito, tumatakbo ang AR mode sa **Google Play Services for AR (ARCore)**, na ibinibigay ng Google LLC at saklaw ng [Patakaran sa Privacy ng Google](https://policies.google.com/privacy). Pinoproseso ng ARCore ang mga frame ng camera at ang data ng mga motion sensor para subaybayan ang device; tingnan ang [mga kinakailangan sa privacy ng ARCore](https://developers.google.com/ar/develop/privacy-requirements) ng Google para sa kinokolekta nito. Sa mga device na walang ARCore, sariling tracking ng app ang ginagamit at hindi kailanman kasali ang ARCore.

## Cloud Anchors

Sa mga device na sinusuportahan ng ARCore ang Cloud Anchors, kapag namarkahan mo na ang mga gilid ng iyong pader (**Balangkas ng ibabaw**) at may mapagkakatiwalaang anchor ang AR, nagho-host ang app ng isang ARCore **Cloud Anchor** para sa susunod na pagbisita ay maibalik ang mga gilid sa dati nilang puwesto. Ang pag-host ay nagpapadala sa Google ng data ng mga visual na katangian ng pader na iyon, mula sa nakikita ng camera. Kapag binuksan mong muli ang isang proyektong may naka-host na anchor, hinihiling ng app sa ARCore na i-resolve ito, na muling nagpapadala ng visual na data ng camera sa Google.

Walang mangyayari sa mga ito hangga't hindi mo pinapayagan. Magtatanong ang app sa unang beses na markahan mo ang mga gilid ng pader, at sa **Settings → Privacy → Cloud Anchors** ay maaari mo itong patayin kahit kailan. Hinihiling ng app na itago ang anchor nang 1 araw, o 365 araw sa mga build na may ARCore API key, at sine-save ang ID ng anchor sa project file. Tingnan ang [mga kinakailangan sa privacy ng ARCore](https://developers.google.com/ar/develop/privacy-requirements) at ang [Patakaran sa Privacy](https://policies.google.com/privacy) ng Google.

## Mga Update

Tumitingin ang app ng mas bagong bersyon tuwing magsisimula ito, at walang setting na nagpapatay nito. Ang na-install mula sa Google Play ay nagtatanong sa Google Play gamit ang in-app update API nito. Ang anumang ibang pag-install ay humihingi sa GitHub (api.github.com) ng pampublikong listahan ng release ng proyektong ito. Walang dalang anuman tungkol sa iyong mga proyekto ang kahilingan; tulad ng anumang web request, nakikita ng server ang iyong IP address. Kung may mas bagong bersyon, magpapakita ang app ng dialog, at walang dina-download o ini-install hangga't hindi mo piniling pumunta roon.

Mayroon ding **Buksan ang pahina ng mga release** sa Settings screen, na nagbubukas ng github.com/HereLiesAz/GraffitiXR/releases sa iyong browser.

## Seguridad

Pinahahalagahan namin ang iyong tiwala sa pagbibigay sa amin ng iyong Personal na Impormasyon, kaya nagsusumikap kaming gumamit ng mga paraan na tinatanggap sa komersyo upang maprotektahan ito. Ngunit tandaan na walang paraan ng paghahatid sa internet, o paraan ng electronic storage na 100% secure at maaasahan, at hindi namin magagarantiya ang ganap na seguridad nito.

## Mga Link sa Iba Pang Mga Site

Ang Serbisyong ito ay maaaring maglaman ng mga link sa ibang mga site. Kung mag-click ka sa isang link ng third-party, ididirekta ka sa site na iyon. Tandaan na ang mga panlabas na site na ito ay hindi namin pinapatakbo. Samakatuwid, mariing ipinapayo namin sa iyo na suriin ang Patakaran sa Privacy ng mga website na ito. Wala kaming kontrol at walang pananagutan para sa nilalaman, mga patakaran sa privacy, o mga kasanayan ng anumang mga site o serbisyo ng third-party.

## Privacy ng mga Bata

Ang Mga Serbisyong ito ay hindi tumutugon sa sinumang wala pang 13 taong gulang. Hindi namin sinasadyang nangongolekta ng personal na nakakapagpakilalang impormasyon mula sa mga batang wala pang 13 taong gulang. Kung sakaling matuklasan namin na ang isang batang wala pang 13 taong gulang ay nagbigay sa amin ng personal na impormasyon, agad naming tinanggal ito sa aming mga server. Kung ikaw ay isang magulang o tagapag-alaga at alam mo na ang iyong anak ay nagbigay sa amin ng personal na impormasyon, mangyaring makipag-ugnayan sa amin upang magawa namin ang mga kinakailangang aksyon.

## Mga Pagbabago sa Patakaran sa Privacy na Ito

Maaari naming i-update ang aming Patakaran sa Privacy paminsan-minsan. Kaya, pinapayuhan kang suriin ang pahinang ito pana-panahon para sa anumang mga pagbabago. Aabisuhan ka namin ng anumang mga pagbabago sa pamamagitan ng pag-post ng bagong Patakaran sa Privacy sa pahinang ito.

Ang patakarang ito ay may bisa noong 2024-01-01

## Makipag-ugnayan sa Amin

Kung mayroon kang anumang mga tanong o mungkahi tungkol sa aming Patakaran sa Privacy, huwag mag-atubiling makipag-ugnayan sa amin sa https://github.com/HereLiesAz/GraffitiXR/issues.

---
*Na-update ang dokumentasyon noong 2026-09-04: itinama ang seksyong Data ng Log, na naglalarawan sa crash data bilang awtomatikong kinokolekta at walang pahintulot — sa totoo lang, nangangailangan ang app ng tahasang opt-in (Settings > Crash reports, naka-off bilang default) bago umalis sa device ang anumang crash report, at isinasampa ang ulat bilang isang pampublikong GitHub issue, hindi ipinapadala sa "aming mga server." Binigyan ng sariling seksyon ang dating hindi-nailathalang GitHub API update-check disclosure at nilinaw na user-initiated ito (ang "Suriin ang mga update" na button sa Settings), hindi awtomatiko. Pinalitan din ang lumang "Open Source" na claim ng tamang "source-available" na paglalarawan. Naunang update: 2026-03-17, sa panahon ng muling pagdidisenyo ng website at yugto ng pagsasama ng Stencil Mode.*

*Na-update ang dokumentasyon noong 2026-12-25: isiniwalat ang pag-host at pag-resolve ng ARCore Cloud Anchors; itinama ang seksyon ng mga update (tumitingin ang app sa pagsisimula) at ng mga ulat ng pag-crash (hindi nag-a-upload ang mga inilabas na bersyon).*

*In-update noong 2026-12-29: naka-off ang Cloud Anchors hangga't hindi mo pinapayagan.*
