# NetKit — plán

**Stav 2026-10-27:** návrh po dotazníku s správcem. Rozhodnutí D1–D25 jsou schválená
a neotevírají se znovu. Změnit je může jen správce výslovně. D9–D12 (veřejná publikace)
přibyla 2026-10-27 po researchi, viz [distribuce.md](distribuce.md); D12 mění D4.
**Realizace publikace je odložená** (správce 2026-10-27: „tyto věci aktuálně řešit nebudeme“);
rozhodnutí D9–D12 a dokumentace zůstávají jako podklad, nic z nich se neprovádí bez nového pokynu.

## 1. Cíl

Jedna vlastní aplikace pro Android, která u správce nahradí čtyři aplikace a doplní to, co
free verze nedávají:

| Dnešní aplikace | Co z ní správce používá | Kde to žije v NetKit |
|---|---|---|
| Network Analyzer (free) | info o Wi-Fi, sken LAN, ping | [lan-scanner](funkce/lan-scanner.md), [wifi-analyzer](funkce/wifi-analyzer.md) |
| WiFiman | podrobné skenování signálu | [wifi-analyzer](funkce/wifi-analyzer.md) |
| ConnectBot | rychlé SSH z telefonu | [ssh](funkce/ssh.md) |
| Wake-on-LAN | probuzení stroje v LAN | [wol](funkce/wol.md) |

Kritérium úspěchu M1: správce týden nepoužije žádnou ze čtyř původních aplikací pro běžné
úkony (viz „Co zůstává mimo“).

## 2. Pevná rozhodnutí

| # | Rozhodnutí | Důvod / poznámka |
|---|---|---|
| D1 | Android nativně: Kotlin + Jetpack Compose. minSdk 29, compileSdk/targetSdk 35 (od D41 37.1/36). Primární testovací telefon s HyperOS na Androidu 15. | Wi-Fi scan, kanály a šířka pásma, soketové operace a SSH jsou závislé na nativním Android API. minSdk 29 pokryje běžné telefony kolegů a vynechá legacy větve (Wi-Fi 6 info je od API 30, řeší se runtime kontrolou). |
| D2 | KMP-ready: `:shared` (Kotlin Multiplatform, `commonMain` bez `java.*`) + `:androidApp`. V M1 se deklaruje jen `androidTarget()` a `jvm()` (pro rychlé testy). iOS targety se nedeklarují. | Na Linuxu Kotlin/Native pro Apple nejde sestavit; deklarace by přidala šum a stahování toolchainu. Disciplína „commonMain bez JVM“ se hlídá grepem, takže přidání iOS později není přepis. |
| D3 | M1 obsahuje všechny čtyři funkce. Pořadí implementace: WoL → LAN → Wi-Fi → SSH. | WoL je nejmenší, otestuje celý řetězec. SSH je nejnáročnější (terminál + bezpečnost), proto až poslední. |
| D4 | Distribuce: sideload/GitHub Releases pro správce. Později kolegové (open-source nebo vlastní web). Žádný Google Play v1. **Změněno 2026-10-27: viz D9–D12** (veřejné GitHub Releases + web; Play jako fáze 2 po stabilním vydání). | Play má přísnou politiku na polohu a Wi-Fi scan. Bez Play odpadá review. |
| D5 | Vývoj a build na build-host, headless SDK a AVD z REX Mobile. Codex builduje z CLI a testuje v emulátoru `rex-api35`. Claude revidoval, správce testuje na telefonu. | Toolchain už existuje (viz `toolchain.md`). Emulátor nepodporuje reálný Wi-Fi/LAN, proto je fyzický test povinná brána. |
| D6 | Název a složka `NetKit`, repo `Losminek/netkit` (privátní) po správcově potvrzení. Application ID výchozí `cz.netkit.app` (změna před prvním release je levná, potom ne). | Repo je zatím lokální. |
| D7 | Závislosti jen s permisivní licencí (Apache-2.0, MIT, BSD). | Chrání možnost otevřít repo. |
| D8 | Agent do fyzického telefonu nic neinstaluje: `adb` jen s `-s emulator-*`. | Stejné pravidlo jako REX Mobile. |
| D9 | Veřejná distribuce v1 = GitHub Releases (podepsané APK) + stránka projektu na webu živnosti. Repo bude veřejné pod Apache-2.0 a vznikne **čistým exportem bez historie** (ne přepisem historie stávajícího repa). | Historie a `prace/`, `prompty/` obsahují osobní identifikátory, interní hostname, privátní IP a cesty; čistý export je bezpečnější než force push. Veřejné repo s licencí odemyká IzzyOnDroid. |
| D10 | Aktualizace v appce ve dvou krocích: **v1** tlačítko „Zkontrolovat aktualizace“ jen otevře stránku Releases (`ACTION_VIEW`, bez síťového kódu a bez nových oprávnění); **v2** až poběží web, appka přečte `latest.json` (OkHttp, timeout, limit velikosti, whitelist URL, jen oznámení). **Žádná samoinstalace**, `REQUEST_INSTALL_PACKAGES` zůstává zakázané. | Nejmenší útočná plocha a privacy; samoinstalace kolidují s politikou Play a zbytečně varují uživatele. |
| D11 | Release APK podepisuje správce **lokálně** (`apksigner`), klíč je offline mimo repo. CI sestaví jen nepodepsané APK a `SHA256SUMS` do draftu releasu. `applicationId` `cz.netkit.app` se po prvním veřejném vydání nemění. Rozhodnutí o Play App Signing (vlastní klíč přes PEPK vs. klíč Googlu) se odkládá do přípravy Play. | Klíč a ID tvoří identitu aplikace, jejich změna znamená novou identitu a novou registraci u Google developer verification. |
| D12 | **Mění D4:** Google Play je fáze 2, až po stabilním GitHub release a dokončeném fyzickém testu M3. iOS se **zatím nedělá**; podmínky znovuotevření jsou v [ios.md](ios.md). | Play vyžaduje targetSdk 36, closed test s 12 testery po 14 dní a náležitosti obchodníka (viz [publikace-play.md](publikace-play.md)). iOS: Wi-Fi scan nejde, správce nemá Mac ani iPhone, SSH je největší položka. |
| D13 | (2026-10-28) Potvrzuje D9: APK ze **veřejného repa a GitHub Releases**, web na soubory jen odkazuje. | Plán: interní záznam 25. |
| D14 | (2026-10-28) **Mění D10:** kontrola aktualizací už ve verzi 1.0.0 přes `latest.json` z webu (nejvýš 1× za 24 h, karta „Dostupná verze“, vypínač, instalace ručně přes prohlížeč). Krok v1 „jen proklik“ odpadá. Samoinstalace a `REQUEST_INSTALL_PACKAGES` dál ne. | správce chce chování jako u checker.zelina.eu; `latest.json` generuje build webu, ne dotaz aplikace na GitHub API. |
| D15 | (2026-10-28) Web živnosti na **Cloudflare (z GitHubu)**, HTML/CSS + Python; stránka NetKitu v portfoliu se stažením aktuální verze. | Build webu při vydání přečte GitHub release a vygeneruje stránku i `latest.json`. |
| D16 | (2026-10-28) První veřejná verze **1.0.0**, po fyzickém testu M3 a M4. | Čistý start pro web, IzzyOnDroid i pozdější Play. |
| D17 | (2026-10-28) Stránka a `latest.json` na `https://www.<doména>/netkit`. **2026-10-31:** `https://www.daniel.losak.cz/netkit` (`netkitWebBase`), zásady na `/netkit/privacy` jsou zdrojem pravdy. | Adresa se zapéká do aplikace; po vydání se nemění. |
| D18 | (2026-10-28) Soukromé repo se přejmenuje na `Losminek/netkit-dev`, veřejné čisté repo bude `Losminek/netkit` (provést až v F2 na výslovný pokyn). | Veřejné repo dostane přirozené jméno, historie zůstane soukromá. |
| D19 | (2026-10-28) Android developer verification: rozhodnutí odloženo, 1.0.0 může vyjít bez registrace. | Pro ČR/EU zatím není datum povinnosti. |
| D20 | (2026-10-28) Preset `rychlost.zelina.eu` zůstává ve veřejné verzi (správce ověří souhlas provozovatele). | |
| D21 | (2026-10-28) Debug build jako `cz.netkit.app.dev` vedle release `cz.netkit.app`. | Release klíč ≠ debug klíč; bez suffixu by každý přechod znamenal odinstalaci a ztrátu dat. |
| D22 | (2026-10-29) **Záloha kontroly aktualizací na GitHubu:** aplikace se ptá `<web>/latest.json`, při chybě, jiném stavu než 200 nebo neplatném obsahu `github.com/Losminek/netkit/releases/latest/download/latest.json`. Přesměrování jen na povolené hosty GitHubu (nejvýš 3 skoky). | Adresa webu je zapečená v aplikaci; změna domény nebo výpadek webu by jinak odřízly starší instalace. Cena: druhý příjemce v privacy policy. |
| D23 | (2026-10-29) **Mění D14/D15:** `latest.json` vzniká jednou při podpisu (`tools/sign_release.sh`), je assetem release a `publish.yml` ho ověří. Web (`Losminek/osobni-web`, Astro na **Cloudflare Workers**, ne Pages) ho kopíruje; build webu spouští `repository_dispatch` `netkit-release` (token `WEB_DISPATCH_TOKEN` v environmentu `release`). Stránku `/netkit` renderuje web, generátor z F5 odstraněn. | Jeden ověřený zdroj pro aplikaci i web; deploy hook Pages pro Workers neplatí. |
| D24 | (2026-10-29) **GitHub Pro:** zkušební běh release workflow na soukromém repu (draft a tag poté smazat), ruleset `main` (zákaz force push a smazání), environment `release` (tagy `v*`; povinný schvalovatel u soukromého repa na Pro nejde, HTTP 422, doplnit po zveřejnění repa), CI na PR (informativní). Ruleset `main-integrita` už existoval. | Workflow nikdy neběžela; povinné PR by rozbilo sync timer, který pushuje na `main`. Zkušební běh 2026-10-29 viz distribuce §8. |
| D25 | (2026-10-29) Před publikací **bezpečnostní revize** Codex Security (`gpt-6.1-sol`: threat model, hloubkový sken, validace) a **právní checklist** (GDPR, ePrivacy, Play, licence v binárce, CRA, identifikace podnikatele) s oficiálními zdroji. | Veřejné vydání pod jménem podnikatele; nález P1/P2 vydání blokuje. |
| D26 | (2026-10-31) **Mění D23 (spouštěč):** build webu spouští **Deploy Hook Workers Builds** (`osobni-web`, větev `main`), URL v secretu `OSOBNI_WEB_DEPLOY_HOOK` (environment `release`). `publish.yml` po ověření release hook zavolá a až 15 min čeká na `<web>/latest.json` s novou verzí; první publikovaný release hook přeskočí (web přepne `netkitReleased` vlastním PR). `repository_dispatch` a `WEB_DISPATCH_TOKEN` odstraněny, žádný Cloudflare token v GitHubu. | Web nemá deploy job ani token v GitHubu (interní záznam). Rotace = smazat hook, vytvořit nový, vyměnit secret. |
| D27 | (2026-10-31) **Výjimka z D16:** 1.0.0 vychází před fyzickým testem M3/M4; správce ho provede nad vydaným release APK a nález řeší opravná verze 1.0.x. | Rozhodnutí správce; aplikace prošla emulátorem, CI a revizemi, release podpis je potřeba ověřit stejně jen na vydaném APK. |
| D28 | (2026-10-31) **Mění D12 (iOS):** iOS se začíná stavět. SwiftUI nad `:shared` (XCFramework), MVP včetně SSH (ping, porty, DNS, mDNS, info o Wi-Fi, speedtest, WoL, SSH), Android beze změny. Vývoj ve **veřejném** `Losminek/netkit-ios` (čistý export, jen syntetická data), protože standardní macOS runnery jsou ve veřejných repech zdarma; po auditu přenos do `netkit-dev` přes PR a archivace repa. Apple účet, TestFlight a test na zařízení mimo rozsah (rozhodne správce později). Interní zadání 28. | xtool (Linux) zamítnut: nepřeloží Kotlin `:shared`, Xcode SDK licencované jen pro Apple hardware, bez simulátoru (ověřeno 2026-10-31, `docs/ios.md` §7). Veřejné repo nejde zpětně „očistit“, proto čisté od začátku. |
| D29 | (2026-12-01) **Mění „mimo rozsah“ (widgety, zkratky):** widgety, zkratky aplikace a Quick Settings dlaždice jsou v rozsahu (vlna 1 podle interního návrhu vylepšení 37): WoL widget, statické a připnuté zkratky, dlaždice „Signál Wi-Fi“, widget stavu sítě z posledního měření v popředí. Hranice: bez `ACCESS_BACKGROUND_LOCATION` (SSID ve widgetu jen volitelně z popředí), bez síťového dotazu a periodické práce na pozadí, bez foreground service; akce z exportovaného intentu jen po klepnutí uživatele. Osa spektra 2,4 GHz vždy 1–14 s okrajem (jako WiFiman). Interní zadání 34–37. | Rozhodnutí správce 2026-12-01. Android widgetům bez polohy na pozadí SSID nedá (ověřeno 2026-12-01, prace/37 §9); polohu na pozadí aplikace nežádá (bezpecnost.md). |
| D30 | (2026-12-01) **Výjimka z D16 (jako D27):** dokončit vlny 1–3 z interního návrhu vylepšení 37 včetně nezávislých revizí, emulátorových ověření a CI, a pak rovnou vydat release **bez předchozího fyzického testu**; správce testuje přímo oficiální vydané APK a nálezy řeší opravná verze. Podpis release a tag dělá správce (D22). | Rozhodnutí správce 2026-12-01. Riziko: chování HyperOS (widgety, pozadí, USB-OTG) se ověří až na vydané verzi. |
| D31 | (2026-12-01) **Release po vlnách 1–5:** verze **2.0.0** (versionCode 20000). Claude smí v noci dojít ve veřejném `Losminek/netkit` až po nepodepsaný draft: čistý export → PR → merge → tag `v2.0.0` → `release.yml` draft. Podpis (`tools/sign_release.sh … --upload`, hesla keystoru interaktivně) a publikaci draftu dělá správce. Vlna 5 navíc: detail mobilní buňky (`getAllCellInfo`) **jen lokálně** v UI (mění dřívější rozhodnutí `docs/funkce/mobilni-sit.md:53`), zadání 53. | Rozhodnutí správce 2026-12-01 večer před odchodem; audit funkcí interní záznam 50. |
| D32 | (2026-12-02) **Výjimka z D7 jen pro data Unicode:** tabulka šířek znaků terminálu (`TerminalWidth.kt`) odvozená z Unicode Character Database (`EastAsianWidth.txt`, `extracted/DerivedGeneralCategory.txt`) smí být v repu a v aplikaci pod **Unicode License V3** (SPDX `Unicode-3.0`, schválená OSI). Podmínky: atribuce v `NOTICE` (a jeho kopii v APK), plné znění licence v APK (`androidApp/src/main/assets/licenses/unicode-LICENSE.txt`, položka `unicode-data` v O aplikaci → Licence open source) a v iOS seznamu licencí, protože iOS terminál používá stejnou tabulku ze `:shared`. Výjimka se nevztahuje na kód ani jiná data Unicode, nová položka pod jinou licencí potřebuje vlastní rozhodnutí. | Rozhodnutí správce 2026-12-02 před vydáním 2.0.0. Licence je permisivní (podmínkou je přiložit copyright a povolení); bez tabulky by se terminál rozcházel s šířkami serveru u CJK a emoji. Evidence: [zavislosti.md §15](zavislosti.md#15-terminál-xterm-zadání-43-ověřeno-2026-12-02). |
| D33 | (2026-12-02) **Vlna 6 – widgety a vzhledy, release 2.1.0:** 2.0.1 se nevydává; 2.1.0 (versionCode 20100) obsahuje zadání 54 (SINR) a vlnu 6: náhledy widgetů ve výběru, předělání Stav sítě a WoL (SSID, veřejná IP), nové widgety Mobilní síť, Veřejná IP, Dostupnost cílů, Rychlost, SSH a WoL pro více zařízení; styly widgetů (Systémový/Tmavý/Světlý/Průhledný) a barevná schémata aplikace (NetKit, Dynamické, další palety, Čistě černá). Bez nových oprávnění bez souhlasu koordinátora; noční běh: implementace Claude subagenti, revize Codex, Claude smí dojít po nepodepsaný draft (jako D31). Zadání 55. | Rozhodnutí správce 2026-12-02 večer po prohlídce widgetů na telefonu. |
| D34 | (2026-12-03) **Oprava 2.1.1 po fyzickém testu 2.1.0:** karta Přehledu v 5G NSA ukazuje obě nohy (LTE a 5G NR, každá z jednoho čtení `SignalStrength`), měřidlo zůstává NR první se štítkem rádia; widget Mobilní síť doplní SINR z LTE se štítkem; detail buňky NR souseda nepřesouvá, NR měření bez identity buňky ukáže samostatně (zadání 56). Widget Mobilní síť ukáže **pásmo obsluhující buňky** ze `ServiceState` (jen doložené pásmo jednoho rádia, žádné NR pásmo NSA nohy, bez `CellInfo` mimo detail, bez nového oprávnění); snímek nese jen identifikátor pásma, žádný ARFCN/PCI/ECI/TAC. Mění D31 jen v tom, že pásmo se ukazuje mimo detail (zadání 57). Zásady (oddíly 2 a 7) se před vydáním 2.1.1 aktualizují nejdřív na webu. **Release 2.1.1** (versionCode 20101) obsahuje zadání 56 a 57; Claude smí dojít po nepodepsaný draft jako u D31/D33, podpis, převod zásad na web a publikaci dělá správce (rozhodnutí 2026-12-03 večer). | Rozhodnutí správce 2026-12-03 po screenshotech z testovacího telefonu (dvě SIM, 5G NSA); druhý názor Codex read-only téhož dne. |
| D35 | (2026-12-18) **Vlna 7 po revizi 69:** kola „terén“, víceřádkové vložení a DNS na zvolený server, řízená diagnostika a vizuální kolo (interní revize 69). Každé kolo má vlastní větev, nezávislou revizi a po ní průběžný merge do `main` v `netkit-dev`; veřejné repo a release se tím nemění. Aktualizace závislostí a targetSdk 36 až po funkčních kolech. Workflow `iOS` se na konci vlny **nespouští**: překlad sdíleného kódu pro iOS zůstane NOT RUN, dokud správce nerozhodne jinak. | Rozhodnutí správce 2026-12-18 nad otázkami revize 69 §6. |
| D36 | (2026-12-18) **Mění politiku SSH algoritmů (`bezpecnost.md` §5):** výchozí stav zůstává přísný. Jednotlivý SSH profil smí mít výslovně zapnutou volbu slabých algoritmů pro staré prvky (např. `diffie-hellman-group14-sha1`, `ssh-rsa`) se štítkem „slabé“ a varováním; smí se importovat klíč RSA 2048. Při změně hostu, portu nebo uživatele u profilu s uloženým heslem editor upozorní, že se heslo použije i pro nový cíl, a nabídne ho smazat. | Rozhodnutí správce 2026-12-18. Riziko: u takto označených spojení slabší výměna klíčů a SHA-1 podpisy. |
| D37 | (2026-12-18) **Nové oprávnění `CHANGE_WIFI_MULTICAST_STATE`** pro ruční hledání zařízení MikroTik (MNDP, UDP 5678) a Ubiquiti (UDP 10001) na vlastní Wi-Fi. Důvod a úroveň ochrany se zapíší do `bezpecnost.md` před merge. | Rozhodnutí správce 2026-12-18 (otevřená otázka F3 auditu 66). |
| D38 | (2026-12-19) **WoL přes VPN, mění „Schválenou politiku VPN“ (`bezpecnost.md`):** zařízení s vlastním cílem smí mít výslovně zapnutou volbu „Povolit VPN“. Cíl v podsíti aktuální Wi-Fi jde přes Wi-Fi, jiný cíl jen přes aktivní VPN; bez VPN se nic neodešle. Platí pro aplikaci i widget. Zařízení bez volby se nemění: dál jen Wi-Fi mimo VPN. | Rozhodnutí správce 2026-12-19. Riziko: cizí Wi-Fi se stejnou podsítí dostane paket místo tunelu. |
| D39 | (2026-12-19) **Trvalý soupis zařízení v síti:** ukládá se jen u sítě, kde ho uživatel zapne („Pamatovat zařízení“). Po dokončeném skenu se uloží IP, zjištěné jméno, MAC (je-li známá), první a poslední výskyt, k tomu vlastní název a poznámka; ukazuje nová a chybějící zařízení. Nic neběží na pozadí. Soupis je volitelná sekce konfigurační zálohy. | Rozhodnutí správce 2026-12-19. Riziko: osobní údaje, i ze sítí zákazníků; proto souhlas pro každou síť a mazání po síti i celé. |
| D40 | (2026-12-19) **Vydání 2.2.0** (versionCode 20200) obsahuje vlnu 7 a zadání 77 a 78. Bez předchozího fyzického testu (jako D30): po nezávislé revizi, emulátoru a CI vznikne nepodepsaný draft ve veřejném repu; podpis a zveřejnění dělá správce a testuje až vydané APK z webu, nálezy půjdou do 2.2.1. Aktualizace závislostí a targetSdk 36 až po vydání. | Rozhodnutí správce 2026-12-19 (upřesněno téhož dne: test až na vydané verzi). Riziko: vlna 7 ani nové funkce před vydáním na telefonu neběžely. |
| D41 | (2026-12-20) **Aktualizace knihoven a targetSdk 36, mění D1:** minSdk 29 zůstává, `compileSdk 37.1`, `targetSdk 36`. Tři samostatné etapy: Gradle 9.7.0 + AGP 9.3.1 + Kotlin 2.4.21, potom AndroidX a ostatní knihovny, nakonec targetSdk 36 po běhu na emulátoru API 36. Verze se berou z dokumentovaných rozsahů kompatibility, ne automaticky nejnovější. Verze aplikace se tím nemění. | Pokyn správce 2026-12-20. Riziko: velká změna Compose a R8 bez testu na telefonu; workflow `iOS` se pouští až jednou před vydáním. |
| D42 | (2026-12-21) **Vydání Androidu je nezávislé na kontrolách iOS.** Před příštím iOS kolem je povinný překlad s Kotlinem 2.4.21 a aktualizovanými knihovnami ve workflow `iOS`. Jeho stav je **NOT RUN**. | Pokyn správce 2026-12-21. iOS nyní nelze vydat. Tím se mění podmínka z D41 pro vydání Androidu. |
| D43 | (2026-12-21) **Vydání Androidu 2.2.1** (versionCode 20201). Po revizi a kontrolách vznikne ve veřejném repu nepodepsaný draft. Správce APK podepíše a zveřejní, fyzický test provede až nad vydaným APK jako u D40. | Pokyn správce 2026-12-21. Riziko: aplikace s targetSdk 36, aktualizovanými knihovnami a upraveným živým ukazatelem dosud neběžela na telefonu. |

## 3. Rozsah M1

### V rozsahu

- **Wake-on-LAN**: uložená zařízení (název, MAC, broadcast adresa, port), odeslání magic
  packetu, volitelně opakování a kontrola probuzení pingem. Zástupce na plochu až M2.
- **LAN skener**: discovery hostů v podsíti, ping se statistikou, traceroute, TCP port scan
  (preset portů + rozsah), reverzní DNS, mDNS služby. MAC a výrobce (OUI) hostů je na Androidu
  10+ obvykle nedostupný; OUI se používá pro BSSID Wi-Fi AP a ručně zadané MAC
  ([lan-scanner.md](funkce/lan-scanner.md) §2).
- **Wi-Fi analyzér**: seznam AP (SSID, BSSID, RSSI, kanál, šířka, pásmo 2.4/5/6 GHz,
  zabezpečení, standard), graf obsazení kanálů, časový graf signálu vybrané sítě,
  doporučení nejméně zatíženého kanálu, info o aktuálním připojení (rychlost linku,
  frekvence, IP, gateway, DNS).
- **SSH klient**: profily hostů, heslo a klíč (Ed25519/RSA/ECDSA), `known_hosts` s TOFU
  a varováním při změně klíče, terminálový emulátor s funkčními klávesami (Ctrl, Esc, Tab,
  šipky), více relací.
- Společné: navigace čtyř záložek, tmavé a světlé téma, česká a anglická lokalizace
  připravená, export dat (zařízení WoL, profily SSH bez hesel) do JSON.

### Mimo rozsah M1

- Port forwarding, SFTP, jump host, SSH agent forwarding (roadmapa po M1).
- Zátěžové testy rychlosti (speedtest), IPv6 scan celé podsítě, Bluetooth, NFC.
- Služba na pozadí / periodické skenování na pozadí / notifikace.
- Cloudová synchronizace, účty, telemetrie, reklamy.
- iOS (viz [ios.md](ios.md)), vlastní ikona před M2. Widgety a zástupce na plochu: plánováno od D29 (zadání 36, 37).
- Google Play (fáze 2 podle D12, viz [publikace-play.md](publikace-play.md)).

## 4. Milníky

| Milník | Výstup | Brána přijetí |
|---|---|---|
| **M0 + M1a** | Gradle KMP kostra (`:shared`, `:androidApp`), navigace čtyř záložek, funkční Wake-on-LAN včetně perzistence a testů | AC z interní pracovní záznam, revize Claude, fyzický WoL test správce |
| **M1b** | LAN skener, ping, traceroute, port scan | AC z promptu 02, revize, fyzický test na doma LAN |
| **M1c** | Wi-Fi analyzér | AC z promptu 03, revize, fyzický test (reálný scan, throttling vypnutý) |
| **M1d** | SSH klient | AC z promptu 04, revize se zaměřením na bezpečnost, test proti reálným strojům |
| **M2** | Integrace (WoL z LAN skeneru, otevřít SSH z hostu), polish, release podpis správcovým klíčem, GitHub Release | správce potvrdí použitelnost |
| **Veřejné vydání v1** | Čistý veřejný export, LICENSE/NOTICE, podepsané APK v GitHub Release, About s odkazem na Releases, privacy policy, stránka na webu živnosti | Fyzický test M3 hotový, kontroly z [distribuce.md](distribuce.md) §8, správce podepíše a zveřejní |
| Google Play (fáze 2) | targetSdk 36, flavory, AAB, closed test, produkce | po veřejném vydání v1 a výslovném pokynu, viz `publikace-play.md` |
| iOS spike | Zatím se nedělá (D12), znovuotevření podle `ios.md` | viz `ios.md` |

Prompty 02–05 se píšou až po revizi předchozího řezu. Zadání vychází ze skutečného stavu kódu
a z poznatků fyzického testu.

## 5. Rizika a otevřené body

| Riziko | Dopad | Opatření |
|---|---|---|
| Android škrtí Wi-Fi scan (4 / 2 min pro foreground app, Android 9+) | WifiMan-like živý graf se neobnovuje | Dokumentovat, v UI hlásit stáří dat; návod na vypnutí „Wi-Fi scan throttling“ ve Vývojářských možnostech; ověřit chování na HyperOS na telefonu |
| Android 10+ blokuje `/proc/net/arp` a neumí raw ICMP bez rootu | Discovery je pomalejší a méně přesné než Network Analyzer | Kombinace TCP probe na běžné porty + ICMP přes `InetAddress.isReachable`/`ping` binárku + mDNS; v dokumentaci přiznat limity; MAC zjistit jen tam, kde je k dispozici |
| Emulátor nemá reálný Wi-Fi ani LAN | Část funkcí nejde ověřit mimo telefon | `testovani.md` rozděluje, co dokáže emulátor/JVM a co správce; fyzický checklist je součástí každého řezu |
| SSH knihovna a terminálová komponenta: licence a údržba | Zdržení nebo nutnost vlastní implementace | Rešerše v M0/M1d s ověřením licence a poslední aktivity; fallback: Apache MINA SSHD nebo sshj + vlastní jednoduchý emulátor |
| Skenování cizích sítí | Právní a etické riziko | Varování v UI, scan defaultně jen vlastní podsíť telefonu, bez brute force |
| Udržitelnost KMP | iOS později může být nákladnější, než se zdá | Hlídat disciplínu commonMain; iOS spike samostatně po M2 |
| Výrobcovské chování HyperOS (úsporný režim, background limit) | Dlouhé skeny mohou být zabity | Skeny jen na popředí, stav v ViewModelu; měřit na telefonu |

## 6. Co zůstává mimo (až do rozhodnutí)

Pokud po M1 něco z původních aplikací chybí (např. rozšířené statistiky signálu, export do CSV,
widget), zapíše se to do `README.md` jako požadavek M2+ a správce rozhodne.
