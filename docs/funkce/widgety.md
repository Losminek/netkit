# Widgety na ploše (zadání 36, 37, 55)

Stav k 2026-12-02 (řez S1 zadání 55, D33). Widgety jsou Jetpack Glance 1.2.0 (RemoteViews), bez periodické
aktualizace, WorkManageru pro data a bez nového oprávnění. Bezpečnost a soukromí: `docs/bezpecnost.md`
(§ Widget stavu sítě, § Zkratky, dlaždice a WoL widget), toky [D15](../public/data-toky.md#d15) a
[D26](../public/data-toky.md#d26). Vzhled: `docs/design.md` §10.

| Widget | Receiver | Velikosti | Konfigurace |
|---|---|---|---|
| Stav sítě | `netstatus.NetStatusWidgetReceiver` | 2×1, 4×1, 2×2, 4×2, 4×3 (výchozí 4×2) | volitelná (`configuration_optional\|reconfigurable`): SSID, veřejná IP, styl |
| Probudit (WoL) | `wol.widget.WolWidgetReceiver` | 2×1, 4×1 (jeden řádek), 2×2 a větší (blok) (výchozí 3×1) | povinná (výběr zařízení) + styl |
| WoL – více zařízení (S4) | `wol.widget.WolMultiWidgetReceiver` | od 2×2 (výška ≥ 110 dp), řádky podle výšky (výchozí 4×2) | povinná (2–4 zařízení) + styl |
| SSH (S4) | `ssh.widget.SshWidgetReceiver` | 2×1, 4×1 (čipy), 2×2 až 4×4 (řádky) (výchozí 4×2) | povinná (1–4 profily SSH/Telnet/USB) + styl; jen domovská obrazovka |
| Rychlost (S4) | `speed.widget.SpeedWidgetReceiver` | 2×1, 4×1, 2×2, 4×2, 4×3 (výchozí 4×1) | volitelná (jen styl) |
| Dostupnost cílů (S4) | `lan.widget.ReachWidgetReceiver` | 2×1, 4×1, 2×2, 4×2, 4×3 (výchozí 4×2) | povinná (1–4 cíle, periodická kontrola) + styl |
| Mobilní síť (S3) | `cellular.widget.CellWidgetReceiver` | 2×1, 4×1, 2×2, 4×2, 4×3 (výchozí 4×2) | volitelná: styl (`widget.NetWidgetConfigActivity`) |
| Veřejná IP (S3) | `publicip.widget.PublicIpWidgetReceiver` | 2×1, 4×1, 2×2, 4×2, 4×3 (výchozí 4×1) | volitelná: styl (`widget.NetWidgetConfigActivity`) |

Řezy S3 (Mobilní síť, Veřejná IP, §11–§13) a S4 (Dostupnost cílů, Rychlost, SSH, WoL – více zařízení, §6–§9) staví na
společném základu níže.

## 1. Společný základ (API pro S3/S4)

### Čistá logika — `shared/src/commonMain/kotlin/cz/netkit/shared/widget/WidgetStyle.kt`

- `enum WidgetStyle(id)`: `SYSTEM` („system“), `DARK`, `LIGHT`, `GLASS`. ID jsou stabilní (ukládají se).
- `WidgetStyleConfig(style = SYSTEM, opacityPercent = 60)`: krytí se normalizuje na 0–100 po 10
  (`normalizedWidgetOpacity`); `backgroundAlpha` = 0.0–1.0; krytí se uplatní jen u `GLASS`.
- `encodeWidgetStyle(config)` → `"glass:40"`; `decodeWidgetStyle(text)` je přísný a při chybě vrátí výchozí styl.
- `enum WidgetTone { GOOD, FAIR, POOR, NEUTRAL, ACCENT, ERROR }` a `widgetTone(SignalQuality)`,
  `widgetTone(CellQuality)` — barva kvality bez Android typů. Kvalita se vždy ukazuje barvou **i** slovem.
- `enum WidgetSizeClass { SMALL, WIDE, SQUARE, LARGE, TALL }`, `WIDGET_SIZE_BREAKPOINTS`
  (SMALL 100×40, WIDE 240×40, SQUARE 100×130, LARGE 240×130, TALL 240×200 dp), `widgetSizeClass(w, h)` vybere
  největší třídu, která se vejde, a `widgetSecondaryRows(size)` (0, 2, 1, 3, 4) = počet doplňkových řádků.
  Nový widget použije stejné třídy, aby se rozvržení všech widgetů chovala stejně.
- WoL: `wolDeviceKind(name)` (`shared/.../wol/WolDeviceKind.kt`) odhadne typ zařízení z názvu (celé slovo,
  bez diakritiky: NAS, server, notebook, TV, konzole, PC) a `wolStatusTone(status)` tón posledního pokusu.

### Android — `androidApp/src/main/kotlin/cz/netkit/app/widget/`

| Soubor | Co poskytuje |
|---|---|
| `WidgetStyleStore.kt` | `WidgetStyleStore(context)`: `style(appWidgetId)`, `setStyle(id, config)`, `defaultStyle()`, `delete(ids)`. SharedPreferences `widget_styles`, klíč `style.<appWidgetId>`; `style.default` = naposledy uložený styl, nový widget s ním začne. Volat `delete` z `onDeleted` receiveru. |
| `WidgetPreviews.kt` | `WidgetStyles.version` (StateFlow) + `WidgetStyles.changed()` po uložení stylu — běžící Glance sezení si styl přečtou znovu. `WidgetPreviews.publishIfNeeded(context)` publikuje generované náhledy (seznam receiverů je v souboru; nový widget se přidá tam). |
| `WidgetUi.kt` | `WidgetTheme(style) { }`, `widgetPalette(style)` → `WidgetPalette` (`background`, `onBackground`, `muted`, `container`, `accent`, `onAccent`, `tone(t)`, `toneSoft(t)`), `applyMutedTextColor` pro ruční RemoteViews (Chronometer), typografie `WidgetType` + `widgetText(...)`, konstanty `WIDGET_PADDING` 12 dp, `WIDGET_INNER_RADIUS` 10 dp, `WIDGET_TOUCH` 48 dp. Komponenty: `WidgetSurface` (pozadí, rohy `system_app_widget_background_radius`, klik, TalkBack popis celého widgetu), `WidgetHeader` (ikona, titulek, podtitulek, akce vpravo), `WidgetIconTile`, `WidgetValue` (hlavní hodnota + jednotka), `QualityChip` (tečka + slovo), `WidgetLine` (ikona, štítek, hodnota), `RowScope.WidgetTile` (dlaždice mřížky), `WidgetIconButton` (kulatá akce, dotyková plocha vždy ≥ 48 dp), `WidgetPrimaryButton` (výrazná akce 48 dp). |
| `WidgetStyleSection.kt` | `WidgetStyleSection(style, onChange, previewWidget, previewSize)` pro konfigurační aktivitu: 4 volby stylu, posuvník krytí (jen sklo, krok 10) a živý náhled `WidgetLivePreview` — skutečný widget složený Glance (`compose(context, size)`) se syntetickými daty nad gradientem tapety. |

Ikony widgetů jsou vektory `res/drawable/ic_widget_*.xml` (24 dp, tónují se `ColorFilter.tint`).
Chybové rozvržení `layout/widget_error.xml` (`GlanceAppWidget(errorUiLayout = …)`).

### Postup pro nový widget (S3/S4)

1. Logika výběru hodnot a řádků podle `WidgetSizeClass` v `shared` + testy v `commonTest`.
2. `class XWidget(previewStyle: WidgetStyleConfig? = null) : GlanceAppWidget(errorUiLayout = R.layout.widget_error)`,
   `sizeMode = SizeMode.Responsive(...)` z `WIDGET_SIZE_BREAKPOINTS`, `previewSizeMode` s 1–2 velikostmi.
   V `provideGlance`: `previewStyle != null` → syntetická data (konfigurační náhled); jinak styl
   `remember(WidgetStyles.version) { WidgetStyleStore(context).style(appWidgetId) }`. `providePreview` kreslí
   syntetická data ve výchozím stylu a **bez běžícího Chronometeru** (náhled ve výběru vydrží dlouho).
3. Obsah zabalit do `WidgetTheme(style) { WidgetSurface(widgetPalette(style), …) }`; barvy jen z palety.
4. Receiver neexportovaný, `onDeleted` → `WidgetStyleStore.delete`. Info XML: `previewLayout`,
   `previewImage` (PNG ze skutečného vykreslení, `res/drawable-nodpi`), `targetCellWidth/Height`,
   `minResizeWidth/Height`, `updatePeriodMillis="0"` (výjimky jen podle D33 §6).
5. Konfigurace: `WidgetStyleSection` + po uložení `WidgetStyleStore.setStyle` a `WidgetStyles.changed()`.
6. Přidat receiver do `WidgetPreviews.publishIfNeeded` a do `ManifestExportsTest`.

## 2. Styly

| Styl | Pozadí | Text | Poznámka |
|---|---|---|---|
| Systémový (výchozí) | API 31+: `GlanceTheme` bez parametrů = dynamické barvy Material You z tapety, den/noc | systémové | API 29–30: paleta NetKit podle režimu systému. Tóny kvality zůstávají NetKit (zelená/žlutá/červená). |
| Tmavý NetKit | token `surface` tmavý `#141E28` | tokeny tmavého motivu | nezávisle na režimu systému |
| Světlý | token `surface` světlý `#FFFFFF` | tokeny světlého motivu | nezávisle na režimu systému |
| Průhledný (sklo) | tmavé sklo: tmavý `surface` s krytím 0–100 % (krok 10, výchozí 60 %) | světlé tokeny tmavého motivu v obou režimech systému (jako popisky launcheru nad tapetou) | kontejnery světlým závojem, viditelné i na 0 %. Sklo podle režimu systému dávalo ve dne tmavý text na tmavou tapetu (zjištěno na emulátoru); na velmi světlé tapetě volte vyšší krytí. |

Styl se ukládá per `appWidgetId` jen v zařízení. **Konfigurační záloha (zadání 51) widgety nezálohuje**
(sekce `BackupSection` widgety neobsahují a ID widgetů se po obnově mění), proto se styl do zálohy nepřidal;
nový widget začne naposledy uloženým stylem.

## 3. Stav sítě (D33 §5)

Obsah podle velikosti (`netStatusView` + `netStatusRows` ve `shared/.../netstatus/NetStatusView.kt`):

| Velikost | Obsah |
|---|---|
| 2×1 (SMALL) | RSSI velkým písmem v barvě kvality + slovo kvality; SSID (nebo „5 GHz · k. 36“) a živé stáří |
| 4×1 (WIDE) | ikona │ SSID + pásmo/kanál/šířka · brána · IP │ RSSI + stáří │ obnovení |
| 2×2 (SQUARE) | hlavička SSID + pásmo, obnovení; RSSI; „● Dobrý · stáří“; 1 řádek (link) |
| 4×2 (LARGE) | hlavička s ikonou, SSID, pásmem, štítkem kvality a obnovením; RSSI se stářím vlevo, 3 řádky vpravo (link ↓/↑, brána, veřejná IP + poskytovatel) |
| 4×3 (TALL) | hlavička; velké RSSI; mřížka 2×2 dlaždic (link, brána, IP, speedtest); stáří |

Bez Wi-Fi (poslední rádio bez Wi-Fi a čerstvá mobilní část) zastoupí Wi-Fi mobilní data datové SIM:
operátor, standard (LTE, 5G NSA/SA), RSRP v barvě kvality, řádek RSRQ · SINR. Zdroj je Přehled v popředí
(`WifiLiveViewModel` → `NetStatusService.offerCell`), widget mobilní síť sám nečte.

Chybějící hodnota má vysvětlení místo prázdného místa (`NetStatusHint`): „SSID: povolte přesnou polohu“,
„SSID: klepněte na obnovení“, u IP „zjišťování vypnuto“ (vypnuté v Přehledu) a „klepněte na obnovení“,
na zamčené obrazovce „skryto na zamčené obrazovce“.

SSID a veřejná IP starší než signál o víc než minutu (obnovení přečetlo signál, ale nové čtení SSID/IP
selhalo nebo bylo redigované a úložiště ponechalo starou hodnotu) nesou vlastní čas: „SSID z 20:39“ na začátku
podtitulku, „IP z 20:39“ jako popisek řádku (nad 12 h i s datem), i v souhrnu pro TalkBack. Stáří hlavní
hodnoty počítá widget z času, ke kterému hodnota patří (`NetStatusView.mainAtMs`): bez Wi-Fi z měření
mobilní sítě, které obnovení nečte, takže hodinu stará mobilní hodnota nikdy neukáže „Obnoveno před 00:00“.
Popisek mobilní hodnoty podle standardu (`cellPrimaryMetric`): RSRP pro LTE/5G, RSCP pro 3G, RSSI pro 2G.

### Oprava: SSID a veřejná IP se nezobrazovaly (2.0.0)

Příčiny (doložené testy v `NetStatusTest` a `NetStatusViewTest`):

1. **Model zahazoval SSID i IP pro malé velikosti.** `netStatusView` je plnil jen pro třídu „MEDIUM“
   (≥ 200×110 dp); každý menší widget — i 4×1 a na HyperOS často i 4×2 s nízkou výškou — je dostal `null`.
   Oprava: SSID ve všech velikostech, IP podle priority řádků (`everySizeClassGetsSsidAndPublicIp`).
2. **Throttling zápisu držel SSID a IP v paměti.** Snímek se zapisuje nejvýš 1× za 30 s; okamžitě jen první
   zápis. Veřejná IP přichází ~1 s po otevření Přehledu a SSID často až s dalším tikem, takže obě čekala
   na dozápis za 30 s v rozsahu procesu — po odchodu z Přehledu HyperOS proces zmrazí nebo ukončí a hodnoty
   se ztratí. Oprava: nové SSID/IP/poskytovatel, změna sítě, nový speedtest, šířka a první brána se zapisují
   hned (`isUrgentNetStatusPatch`); při odchodu z Přehledu `flush()`
   (`publicIpAndLateSsidAreWrittenAtOnceNotAfterTheInterval`, `flushWritesPendingValuesWithoutWaiting`).
3. **Po zapnutí volby nic hodnotu nedoplnilo** do dalšího otevření Přehledu. Oprava: Uložit v konfiguraci
   a ikona obnovení přečtou SSID a veřejnou IP v popředí (níže).
4. **Čtení bez SSID mazalo uložené SSID** — v popředí se ukládá jen přečtené SSID.
5. Veřejná IP vyžaduje i zapnuté zjišťování v Přehledu — nyní to widget řekne („zjišťování vypnuto“).

### Obnovení po klepnutí (průhledná aktivita)

Ikona obnovení spouští přímo (bez trampolíny) neexportovanou `NetStatusRefreshActivity`
(`Theme.Translucent.NoTitleBar`, `noHistory`, mimo poslední aplikace). Aktivita je krátce v popředí:

1. přečte rádio bez polohy (`NetStatusService.refresh`, jako v 2.0),
2. jen se zapnutou volbou SSID a oprávněním `ACCESS_FINE_LOCATION` přečte SSID (`WifiManager.connectionInfo`
   v popředí — systém to zaznamená jako přístup k poloze),
3. jen se zapnutou volbou veřejné IP **a** zapnutým zjišťováním v Přehledu zjistí veřejnou IP a poskytovatele
   stejnou cestou jako Přehled (`PublicIpRepository`, tok D15; limit 12 s v rozsahu procesu),
4. skončí (limit `NET_STATUS_REFRESH_BUDGET_MS`).

Konfigurace po Uložit udělá kroky 2–3 také (SSID čeká nejvýš 3 s). Alternativy a proč ne: poloha na pozadí
(zakázáno D33 §6), WorkManager (nové oprávnění, souhlas koordinátora), trampolína přes receiver (Android 12+
ji blokuje), jen snímek z Přehledu (nedoplní hodnoty po zapnutí volby).

## 4. Probudit (WoL)

Ikona typu zařízení (`wolDeviceKind` z názvu), název, poslední pokus barvou a slovem („Paket odeslán HH:MM“
zeleně, chyby červeně, odesílání akcentem) a výrazná akce: v jednom řádku kulaté tlačítko ⏻ 48 dp
(ikona zařízení od šířky 180 dp), od 2×2 široké tlačítko „Probudit“. Logika odeslání, rezervace a
zastaralých kreseb je beze změny (zadání 36). Varianta *WoL – více zařízení* je řez S4.

## 5. Náhledy ve výběru widgetů

| Mechanismus | Android | Zdroj |
|---|---|---|
| Generované náhledy (`GlanceAppWidget.providePreview` + `GlanceAppWidgetManager.setWidgetPreviews`) | 15+ (API 35) | `WidgetPreviews.publishIfNeeded` při startu aplikace, mimo hlavní vlákno, 1× za versionCode a jazyk pro každý widget zvlášť; omezení četnosti systému (~2/h) — při `RATE_LIMITED` se zkusí při dalším startu |
| `android:previewLayout` | 12+ (API 31) | `layout/widget_preview_netstatus.xml`, `layout/widget_preview_wol.xml`, od S4 i `widget_preview_wol_multi`, `_ssh`, `_speed`, `_reach`, od S3 `widget_preview_cell`, `_publicip` — statická RemoteViews kopie skutečné podoby v tokenech den/noc |
| `android:previewImage` | všechny | `drawable-nodpi/widget_preview_*.png` — skutečné vykreslení (tmavý styl, syntetická data) z emulátoru, fáze `netstatus-widget` (S1) , `action-widgets` (S4) a `net-widgets` (S3) |

HyperOS launcher (testovací telefon) generované náhledy ani `previewLayout` nemusí použít; proto je
`previewImage` povinný. Ověření na telefonu: `docs/testovani.md` §35.

Syntetická data náhledů: SSID `NetKit-5G`, IP `203.0.113.7` a `2001:db8:85a3::8a2e:370:7334` (dokumentační
rozsahy), AS64500 (soukromý rozsah), poskytovatel `EXAMPLE-AS`, operátoři „Operator“ / „Operator 2“, zařízení „PC“.

## 6. WoL – více zařízení (řez S4)

2–4 zařízení pod sebou, řádek ≥ 48 dp: ikona typu (od šířky 180 dp), název, stav posledního pokusu
barvou i slovem a kulaté ⏻. Výška se rozdělí mezi řádky (`widgetListLayout`, řádek 50 dp); co se nevejde,
ukáže řádek „+N další v aplikaci“ (množné číslo podle počtu, `widget_list_more`), hlavička jen když se vejdou všechny řádky. Klepnutí na název otevře
zařízení v záložce WoL (`AppTarget.WolDevice`), ⏻ odešle paket.

- Stav je **per slot** (klíče `wolm_<slot>_*` v Glance preferences): každý řádek má vlastní rezervaci,
  revizi a vazbu na klíč zařízení, takže odeslání na řádku 1 neblokuje řádek 2. Revize se pamatuje i u slotu,
  který po zmenšení výběru vypadl (`nextWolMultiRecords`); po 3 → 2 → 3 zařízeních proto starší tlačítko neprojde. Odeslání je stejná
  sekvence jako u widgetu Probudit (`runWolWidgetWake`: rezervace, kontrola revize, SecureOn, limit 8 s)
  přes neexportovaný `WolMultiWakeReceiver`; data URI `netkit-wol-multi://wake/<id>/<slot>/<klíč>/<revize>`.
- Smazané zařízení: řádek ukáže „Zařízení smazáno“ a klepnutí otevře konfiguraci (nikdy se nepřepne na jiné
  zařízení). Zbylé sloty fungují dál.
- Logika: `shared/.../wol/WolMultiWidget.kt` (výběr 2–4, data URI, synchronizace se seznamem zařízení).

## 7. SSH (řez S4)

1–4 profily (SSH, Telnet, USB konzole). Úzká výška (2×1, 4×1): čipy s ikonou a názvem; od 2×2 řádky
s ikonou, názvem a druhem. Klepnutí otevře NetKit přes `AppTarget.SshProfile(id)` → obvyklé potvrzení
připojení (u konzole dialog konzole). Biometrický zámek D20 platí: MainActivity nejdřív zamkne přístup
(`ssh.access.leave()`), potvrzení se ukáže až po odemknutí.

- Ve stavu widgetu je **jen ID, druh a popisek** (název profilu, max. 32 znaků), nikdy host, uživatel, port
  ani klíč (`encodeSshWidgetSlots`). Popisek se obnoví při změně profilů v aplikaci.
- Jen domovská obrazovka (`widgetCategory="home_screen"`); kdyby ho hostitel přesto ukázal na zamčené
  obrazovce, widget ukáže jen „Skryto na zamčené obrazovce“.
- Smazaný profil: položka „<název>: profil smazán“, klepnutí otevře konfiguraci. Přejmenování a smazání se
  projeví i v běžící Glance relaci (`SshWidgets.version`). Řádek „+N další v aplikaci“ otevře záložku SSH.

## 8. Rychlost (řez S4)

Poslední výsledek z historie rychlosti (`speedtest.json`): ↓/↑ v Mb/s, ping, typ sítě, server (engine)
a datum s časem měření (absolutně: widget nemá periodickou aktualizaci, relativní „před 5 min“ by zůstalo
viset); v 4×3 navíc tři starší měření, každé s vlastním časem. Nový nebo smazaný výsledek se projeví i v běžící
Glance relaci (verze dat `SpeedWidgets.version`, revize S4). Neúplné měření je označené. Žádné SSID (widget je na ploše
vidět bez polohy). Tělo widgetu otevře segment Rychlost (`AppTarget.Speed`), tlačítko ▶ „Spustit test“
otevře aplikaci **a spustí test**.

**Autostart (rozhodnutí S4).** Exportovaná `MainActivity` nesmí na cizí intent spustit měření (spotřeba
dat, provoz k třetí straně). Proto:

1. PendingIntent tlačítka startuje přímo **neexportovanou** `SpeedWidgetLaunchActivity` (průhledná, bez
   historie, bez intent filtru) s data URI `netkit-speed-widget://start/<id>`; aktivita ověří, že ID patří
   providerovi Rychlosti.
2. Ta vydá **jednorázový token** (24 B ze `SecureRandom`, hex, jen v paměti procesu, platnost 15 s,
   `SpeedAutostartTokens`) a otevře `MainActivity` s cílem `speed` a tokenem v extra.
3. `MainActivity` token spotřebuje (porovnání v konstantním čase; každý pokus token zruší) a jen při
   shodě zavolá `SpeedTestViewModel.startFromWidget()` → běžné `start()`: na měřené síti se nejdřív zeptá
   na odhad dat, u M-Lab NDT7 ukáže jednorázové upozornění na otevřená data, jinak spustí test s naposledy
   vybraným serverem.
4. Cizí intent (`cz.netkit.app.action.OPEN` + `speed`, s tokenem nebo bez) jen otevře segment Rychlost.

Po uložení nového výsledku se widget překreslí (`SpeedWidgets.refresh`).

## 9. Dostupnost cílů (řez S4)

1–4 cíle: `host` nebo IP → ICMP ping, `host:port` / `[IPv6]:port` → TCP connect; stejné sondy jako
Nástroje (`LanBackend.pingWithOptions`, `tcpProbe`) vázané na **aktivní síť** (`ToolRoute.active`).
Stavy: Dostupné (+ latence), Odmítnuto, Neodpovídá, Chyba DNS, Bez sítě, Chyba, Nezkontrolováno; tón
barvou i slovem; datum a čas poslední kontroly. Cíle lze vybrat z oblíbených Nástrojů nebo napsat; konfigurace
odmítne 0.0.0.0, broadcast a multicast a připomíná „jen vlastní sítě a zařízení“.

- **Kontrola klepnutím:** klepnutí na widget pošle explicitní broadcast neexportovanému
  `ReachWidgetRefreshReceiver` (data URI `netkit-reach-widget://check/<id>`, kontrola provideru), goAsync,
  celkový limit 8 s, souběžně max. 4 sondy, sonda ~2 s (`runReachCheck`). Během kontroly „Kontroluji…“;
  běžící kontrola (< 15 s) se nespustí podruhé.
- **Periodická kontrola (volitelná, výchozí vypnuto):** `updatePeriodMillis=1800000` (30 min, minimum
  Androidu) platí pro celý provider; `provideGlance` proto sondy pustí jen u instance se zapnutou volbou
  a výsledky starší 25 min. Bez WorkManageru; systém aktualizaci může odložit (Doze).
- Uložené: cíle (`host|port|popisek`), volba, výsledky a čas v Glance preferences instance.

## 10. Náhledy a ověření S4

Generované náhledy (`WidgetPreviews.publishIfNeeded`), `previewLayout` a `previewImage` pro všechny čtyři.
Emulátorová fáze `action-widgets` (`tools/run_m1_checks.py`): galerie 4 styly × velikosti všech čtyř
widgetů s kontrolou textů (syntetická data, nikdy IP, uživatel ani SSID), PNG pro `previewImage` a jedna
skutečná kontrola dostupnosti proti vlastní adrese emulátoru (otevřený port → OK, zavřený → Odmítnuto,
`.invalid` → Chyba DNS, vše v rozpočtu 8 s). Snímky `artifacts/vlna6/S4/`, telefon `docs/testovani.md` §36.

## 11. Mobilní síť (S3, D33 §5)

Logika `shared/.../widget/CellWidget.kt` (snímek, kodek, sloučení, throttling, `cellWidgetView`), testy
`NetWidgetsTest`. Android `androidApp/.../cellular/widget/` (`CellWidget`, `CellWidgetStore`).

| Velikost | Obsah |
|---|---|
| 2×1 | hodnota v barvě kvality, standard (4G/4G+/5G NSA/5G SA/3G/2G), slovo kvality; operátor · živé stáří |
| 4×1 | operátor · standard a hodnota v dBm v prvním řádku, SINR · RSRQ · kvalita a živé stáří ve druhém, obnovení vpravo |
| 2×2 | operátor, standard · SIM · Data, obnovení; hodnota; „● kvalita · stáří“; RSRQ · SINR |
| 4×2, 1 SIM | hlavička (operátor, standard · SIM, štítek kvality, obnovení); hodnota + stáří vlevo, RSRQ / SINR vpravo; bez oprávnění k telefonu výzva „Druhá SIM: povolte…“ |
| 4×2, 2 SIM | titulek a obnovení, datová SIM první. U každé SIM operátor, případné náhradní SINR LTE, hodnota a kvalita. Pod nimi standard · SIM · Data a samostatné živé stáří této SIM |
| 4×3, 1 SIM | hlavička; velká hodnota; dlaždice RSRQ a SINR; výzva; stáří |
| 4×3, 2 SIM | titulek (bez společného stáří); blok na SIM: operátor · standard, „● kvalita · SIM · Data“, hodnota; RSRQ · SINR · vlastní stáří |

- **Hodnota podle RAT měření** (`cellPrimaryMetric` z S1): RSRP jen LTE/NR, RSCP u 3G, RSSI u 2G, jinak jen „dBm“ — u NSA
  bývá měření z LTE kotvy (`signalRat`), standard je přesto „5G NSA“. Kvalita barvou **i** slovem (prahy
  `cellQuality`). **4G+** = agregace nosných (`lteCarrierAggregation`: skrytý typ LTE_CA nebo override LTE_CA /
  LTE Advanced Pro z `TelephonyDisplayInfo`; nové pole `CellularSim.carrierAggregation`).
- **Zdroj SINR.** Chybí-li NR měřidlu SINR, použije se použitelný SINR LTE ze stejného hlášení
  téže SIM. Popisek „SINR LTE“ se zobrazí i v malém widgetu a u dvou SIM a přečte ho TalkBack.
  Snímek zůstává ve schématu 1. Bez pole `sinrRat` platí původní `signalRat`.
  Při sloučení se přenese měření se zdrojem a časem. Změna rádia měřidla nebo zdroje SINR
  vyvolá okamžitý zápis i uvnitř 30s intervalu.
- **Stáří** každé SIM je čas jejího hlášení `SignalStrength` (ne čas zápisu); SIM bez hlášení v novém čtení si
  ponechá starší hodnotu s jejím časem (`mergeCellWidget`).
- **SIM bez hodnoty (zadání 74).** Registrovaná SIM bez dBm nezmizí: řádek ukáže operátora, standard a „signál
  nedostupný“ v neutrálním tónu, bez kvality, RSRQ a SINR. Datová SIM je první i tehdy, když měření má jen druhá, takže
  ji ukáže i 2×1. `moreSims` počítá registrované SIM, které se nevešly. Stáří řádku je čas čtení (`CellWidgetData.atMs`),
  protože právě tehdy hodnota chyběla; stejný čas vstupuje do čerstvosti. Pravidla pro SIM s hodnotou se nemění.
  - Snímek registraci nenese. Za registrovanou se bere SIM s hodnotou nebo se známým standardem (`cellSimRegistered`).
    Samotný operátor nestačí, jeho název se doplňuje i ze SIM (`cellOperatorName`).
  - **Hranice:** na API 29–30 bez `READ_PHONE_STATE` je standard známý jen z měření. Registrovaná SIM bez hodnoty tam
    proto dál vypadá jako neregistrovaná. Registrace jen přes Wi-Fi volání (IWLAN) se za mobilní síť nepočítá.
  - „SIM není v síti“ se ukáže, jen když není registrovaná žádná SIM.
- **Prázdné stavy** s výzvou: zatím bez měření („Klepněte na obnovení“), režim letadlo, bez SIM, bez mobilní sítě,
  starší než 24 h („Starší měření · naposledy …“). Na 2×1 bez hodnoty klepnutí obnoví (jinak otevře Přehled);
  platí to i pro registrovanou SIM se „signál nedostupný“ (`cellWidgetTapRefreshes`) a TalkBack to řekne.
- **Data:** Přehled v popředí (`WifiLiveViewModel` → `CellWidgetStore.offer`, zápis hned při změně struktury,
  jinak max. 1× za 30 s, `flush` při odchodu) a klepnutí na obnovení / Uložit: průhledná
  `NetWidgetActionActivity` spustí `CellularMonitor` nejvýš na 2,5 s (`readCellularOnce`), dokud `cellReadComplete`
  nehlásí u každé SIM přijatý stav služby (i bez kanálu), signál, známý standard a — kde ho systém posílá (API 31+, API 30 s oprávněním) — i display
  info (jinak by signál, který dorazí dřív, uložil „4G“ místo 4G+ / 5G NSA). `TelephonyCallback`
  dodá signál, display info a service state hned po registraci, bez polohy a bez nového oprávnění (API 31+;
  API 29–30 bez `READ_PHONE_STATE` jen standard z měření). Bez `READ_PHONE_STATE` jen datová SIM.
- **Pásmo obsluhující buňky (D34).** Od API 30 přebírá widget z jednoho hlášení
  `ServiceState` kanál a technologii registrované datové, případně hlasové domény WWAN.
  Pokud se rádia obou registrací liší, pásmo se vynechá. NSA ukazuje jen pásmo LTE kotvy.
  Při překryvu rozsahů NR ukáže například „n78?“ a TalkBack přečte „pásmo n78, odhad“.
  Na 2×1 a 4×1 je vidět první SIM, od 4×2 obě. Ve společném řádku s operátorem dostává
  pásmo přednost před dlouhým názvem. Na zamčené obrazovce je pásmo viditelné.
- Snímek schématu 1 ukládá technologii, číslo pásma, příznak odhadu a čas hlášení služby.
  Změna pásma se zapíše hned. Chybějící kanál, ztráta registrace či změna standardu staré
  pásmo zneplatní. Při sloučení se pásmo ze starého snímku nepřebírá. Při vykreslení se
  vynechá i pásmo starší než 24 h. Widget nečte `CellInfo` a neukládá kanál, PCI, ECI/NCI ani TAC.

## 12. Veřejná IP (S3, D33 §5–7)

Logika `shared/.../widget/PublicIpWidget.kt` (snímek, kodek, `publicIpWidgetView`, řádky podle velikosti,
zkrácení IPv6), testy `NetWidgetsTest`. Android `androidApp/.../publicip/widget/` (`PublicIpWidget`,
`PublicIpWidgetStore`).

| Velikost | Obsah |
|---|---|
| 2×1 | adresa (monospace; IPv6 zkrácená) a živé stáří „zjištěno před …“; klepnutí zjistí znovu |
| 4×1 | adresa, samostatný řádek AS a poskytovatele, stáří │ kopírovat │ obnovit |
| 2×2 | „IPv4“/„IPv6“ s tlačítkem kopírovat; adresa; poskytovatel; stáří (klepnutí jinam obnoví) |
| 4×2 | titulek se stářím, kopírovat, obnovit; adresa; řádky Poskytovatel a IPv6 |
| 4×3 | totéž větší + řádek Síť (Wi-Fi / mobilní data / …) a „Obnovení HH:MM se nezdařilo“ |

- **Klepnutí obnoví** (`NetWidgetActionActivity`, dotaz jako Přehled přes `PublicIpRepository` na aktivní síti, limit
  12 s v rozsahu procesu, `PUBLIC_IP_LOOKUP_MS`) — jen se zapnutým „Zjišťovat veřejnou IP“ v Přehledu. Vypnuté: widget ukáže
  „Zjišťování vypnuto · Zapněte … v Přehledu“, klepnutí otevře Přehled a nic se neodešle; uložená kopie se smaže.
- **IP bez poskytovatele (zadání 74).** Limit 12 s je uvnitř společného dotazu (`shared/publicip/PublicIpLookup.kt`),
  stejný pro widget i Přehled. Když na AS a poskytovatele nezbude čas nebo DNS neodpoví, vrátí se a uloží zjištěná IP bez
  poskytovatele. V cache `PublicIpRepository` je označená `providerPending` a nebere se jako čerstvá, takže další dotaz
  poskytovatele doplní. Odpověď „záznam není“ (NXDOMAIN, prázdná) je konečná a cache platí 10 min.
- **Druhá akce zkopíruje** IPv4 (jinak IPv6) do schránky; Android 13+ potvrdí sám, starší toast.
- **Cache:** widget nemá vlastní síťovou cache. Přehled mu předá každý výsledek (i z 10min cache
  `PublicIpRepository`), obnovení Stavu sítě také; klepnutí na widget je vynucené nové zjištění (uživatel ho chce).
  Výsledek klepnutí dostane i Stav sítě, má-li zapnutou volbu IP (jeden dotaz pro oba).
- **Neúspěch** ponechá starší adresu s jejím vlastním stářím a zapíše čas neúspěchu (`publicIpWidgetFailed`).
- **Pořadí výsledků:** výsledek se slučuje pod zámkem souboru (`mergePublicIpWidget`); starší výsledek (cache
  Přehledu po novějším obnovení z widgetu) nepřepíše novější adresu ani pozdější neúspěch.
  - Uložený čas o víc než 60 s v budoucnosti (systémový čas posunutý zpět) se při řazení nebere v úvahu.
    Nový výsledek se přijme a budoucí čas neúspěchu se zahodí. Jinak by snímek, který přežije restart, odmítal
    výsledky, dokud hodiny čas nedoženou.
  - Klepnutí na obnovení ve widgetu (`refreshNow`) je čerstvé z definice: úspěšný výsledek se přijme vždy a
    smaže dřívější neúspěch.
- **Zamčená obrazovka:** „Skryto na zamčené obrazovce“, nic citlivého ani v TalkBack.
- **Běžící relace widgetu** sbírá snímek i stav „Zjišťovat veřejnou IP“ ze `PublicIpWidgetStore` jako živé hodnoty
  (`data`, `lookupEnabled`); vypnutí v Přehledu adresu skryje hned, smazaný snímek se nikdy nenahradí hodnotou načtenou
  při startu relace (revize S3).
- Poskytovatel se zkracuje na 64 znaků (`shortProviderName` vrací až 80; jinak by validace výsledek zahodila).

## 13. Společné pro S3

- Obě konfigurace jsou jedna aktivita `widget.NetWidgetConfigActivity` (druh podle providera ID): informace,
  banner (bez oprávnění k telefonu / zjišťování vypnuto), `WidgetStyleSection` se živým náhledem, Uložit
  (styl + čtení v popředí, aby nový widget nebyl prázdný).
- Živé stáří: `widget/WidgetAge.kt` (`WidgetLiveAge`, Chronometer jako Stav sítě; v náhledech statický text).
- Snímky: `widget/WidgetSnapshotFile.kt` (atomický zápis do `noBackupFilesDir`, přísné dekódování).
  Zápisy Mobilní sítě nesou pořadové číslo z doby vzniku hodnoty (`widget/OrderedWrites.kt`), ověřované pod
  zámkem souboru: starší stav, který dorazí později, nepřepíše novější.
- Emulátorová fáze `net-widgets` (`tools/run_m1_checks.py`): 20 stavů Mobilní sítě (z toho 5 SIM bez hodnoty, zadání 74), 11 Veřejné IP, galerie
  4 styly × 5 velikostí obou widgetů, PNG `previewImage`, obnovení mobilní sítě bez provozu, obnovení IP
  s vypnutým zjišťováním bez provozu a se smazáním kopie. Fyzický checklist `docs/testovani.md` §37.
