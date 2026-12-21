# NetKit — design systém M3 („Čistý UniFi“)

Závazný podklad pro vzhled aplikace od M3. Vzor: [prototyp](design/prototyp-m3.html), směr
„Čistý UniFi“. Rozhodnutí: interní záznam 15. Kde se prototyp
a tento dokument liší, platí tento dokument. Hodnoty px z prototypu = dp/sp v Compose.

## 1. Principy

- **Ploché vrstvy místo rámečků.** Karty nemají okraj ani stín. Odlišují se jen tónem
  povrchu (`surface` > `surface2` > `surface3`). Oddělovač řádků je velmi jemný (`divider`).
- **Data jsou hlavní obsah.** Velká tabulární čísla, jednotky menší a tlumené. Text jen tam,
  kde nese informaci. Vysvětlivka nejvýše jedna na obrazovku a sbalená (`InfoNote`).
- **Jedna úroveň přepínačů** na obrazovce. Druhou volbu (který graf) dělá výběr metriky
  (karty s hodnotou), ne další segmentový přepínač.
- **Mono písmo jen pro strojové hodnoty:** IP, MAC, BSSID, porty v textu a terminál.
  Čísla měření jsou v Manrope s tabulárními číslicemi.
- **Žádné VERSALKY s prostrkáním**, žádné emoji, žádné barevné proužky na okraji karet.
- **Stav kódovat tvarem i barvou:** tečka + štítek, sémantické barvy ok/warn/err
  oddělené od akcentu.

## 2. Barvy (tokeny `NetKitColors`)

Názvy tokenů v Compose zůstávají jako dnes, kde to jde. Nové tokeny jsou označené (nový).

Režim volí uživatel v Nastavení (zadání 46): Systém (výchozí, `isSystemInDarkTheme()`), Světlý,
Tmavý; `SettingsHost` předá výsledek do `NetKitTheme(darkTheme = …)` a ikonám systémových lišt.
Widgety na ploše mají od zadání 55 vlastní styl per widget (Systémový, Tmavý NetKit, Světlý, Průhledný),
nezávislý na režimu a schématu aplikace — viz §10. Barevná schémata a Čistě černá (zadání 55) popisuje §2.1;
tabulka níže je výchozí schéma *NetKit*.

| Token | Tmavý | Světlý | Použití |
|---|---|---|---|
| `background` | `#0C131A` | `#EEF3F6` | pozadí obrazovky |
| `surface` | `#141E28` | `#FFFFFF` | karta (Panel) |
| `surface2` | `#1A2633` | `#F1F5F8` | vnořené prvky: dlaždice, segment, chipy, ikony |
| `surface3` | `#22303E` | `#E3EAEF` | stopa měřidla, aktivní volba v malém přepínači, progress track |
| `divider` (nový) | `#FFFFFF` 5 % | `#0C2D41` 6 % | oddělovač řádků, mřížka grafu |
| `text` | `#E8F1F5` | `#0B1A24` | hlavní text, hodnoty |
| `muted` | `#93A6B3` | `#4E6372` | popisky, sekundární text |
| `dim` | `#5F7380` | `#7C8E9A` ¹ | rysky os, doprovodné ikony, neaktivní prvky |
| `accent` | `#2DD4BF` | `#0A7166` | primární akce, signál, vybraná záložka |
| `accentInk` | `#04201C` | `#FFFFFF` | text na `accent` |
| `accentSoft` | accent 12 % | accent 10 % | tonální tlačítko, indikátor v navigaci, štítek |
| `info` | `#4C9DFF` | `#1F6EBF` ¹ | příjem/stahování, latence internetu, roaming |
| `violet` (nový) | `#B69CFF` | `#6E4FD0` | odesílání (druhá série vedle `info`) |
| `ok` | `#3DDC97` | `#117C57` ¹ | dobrý stav |
| `warn` | `#F5B544` | `#975F00` ¹ | varování, změna kanálu |
| `err` | `#F2706B` | `#C04039` ¹ | chyba, ztráta paketů |
| `navBackground` (nový) | `#101922` | `#FFFFFF` | spodní navigace |
| `terminalBackground`/`terminalText` | `#05090C` / `#B8F5E9` | stejné (terminál je vždy tmavý) | SSH terminál |

`*Soft` varianty sémantických barev = barva s 14–15 % krytím v tmavém režimu, ve světlém
10 % (`0x1A`, stejně jako `accentSoft`). Světlý režim musí splnit kontrast WCAG AA: text
4,5:1 na `surface` i `background`, čáry grafů a ikony 3:1. Ověřuje
`python3 -I tools/check_contrast.py` (parsuje tokeny z `ui/theme`, nenulový návratový kód
při selhání): `text`/`muted` na `surface`, `background` a `surface2` ≥ 4,5. Pro `dim` na `surface` a `background` platí ≥ 3:1. Dále se ověřují
sémantické barvy jako text na `surface` ≥ 4,5 a jako čára ≥ 3; text štítku na jeho `*Soft`
podkladu nad `surface` ≥ 4,5; `accentInk` na `accent` a terminál ≥ 4,5.

Při kontrole UI použij pro sekundární text nesoucí informaci `muted` (≥ 4,5:1).
Patří sem popisky hodnot a jednotek, čísla na stupnici měření, souhrny běhů,
nedostupné výsledky, vysvětlení chyb a popisky dostupných akcí. Chybový text může
použít také `err` na `surface`. Token `dim` slouží pro nepodstatné prvky, například
rysky os, doprovodné šipky a vypnuté ovládací prvky.

¹ Upraveno v B1 (2026-10-27) proti prototypu, aby světlý režim prošel kontrolou. Původní
hodnoty a důvod: `dim` `#7E909C` měl na `background` 2,96:1 (< 3); `warn` `#A86A00` měl
jako text na `surface` 4,44:1; štítky `info`/`ok`/`warn`/`err` na 14–15% podkladu měly
3,7–4,2:1. Oprava: podklad `*Soft` ve světlém režimu snížen na 10 % a barvy minimálně
ztmaveny (`info` `#1F6FC0`, `ok` `#12805A`, `warn` `#A86A00`, `err` `#C2413A` → hodnoty
v tabulce). Odstín zůstal, změna je pod hranicí běžné rozlišitelnosti kromě `warn`
(o ~10 % tmavší). Tmavý režim prošel beze změny.

### 2.1 Barevná schémata, Dynamické a Čistě černá (zadání 55 §3, D33)

Nastavení → Vzhled: Motiv (Systém / Světlý / Tmavý) + **Barevné schéma** + **Čistě černá**. Volba se
uloží do `AppSettings.colorScheme` / `pureBlack` (DataStore, záloha konfigurace, sekce Nastavení) a
projeví se hned (`SettingsHost` → `NetKitTheme(darkTheme, colorScheme, pureBlack)`), bez restartu.
Výběr ukazuje u každého schématu miniaturu obrazovky (pozadí, karta, text, `muted`, `accent`, `ok`)
v aktuálním režimu včetně Čistě černé.

Pravidlo: schéma mění jen **neutrální vrstvy** (`background`, `surface*`, `border`, `divider`, `text`,
`muted`, `dim`, `navBackground`) a **akcent** (`accent`, `accentInk`, `accentSoft`). Sémantické barvy
`info`, `violet`, `ok`, `warn`, `err` (+ `*Soft`) a terminál jsou ve všech schématech hodnoty NetKit,
takže kvalita signálu, série grafů a stavy znamenají všude totéž (`ColorSchemesTest`). Akcent má
odstín mimo sémantické barvy: jantarový akcent byl zamítnut (splýval by s `warn`), fialový také
(splýval by s `violet` = odesílání).

| Schéma | Akcent tmavý / světlý | Pozadí / karta tmavé | Pozadí / karta světlé | Charakter |
|---|---|---|---|---|
| NetKit (výchozí) | `#2DD4BF` / `#0A7166` | `#0C131A` / `#141E28` | `#EEF3F6` / `#FFFFFF` | tabulka výše |
| Oceán | `#22D3EE` / `#0E7490` | `#07111F` / `#0D1B2C` | `#EDF3F9` / `#FFFFFF` | námořnická modrá, azurový akcent (≈ 188°, `info` ≈ 213°) |
| Orchidej | `#F27FD3` / `#A12F7C` | `#120D14` / `#1C1520` | `#F6F0F5` / `#FFFFFF` | švestkové tóny, růžovofialový akcent (≈ 318°, `err` ≈ 2°, `violet` ≈ 255°) |
| Grafit | `#E4E4E7` / `#27272A` | `#0E0E10` / `#18181B` | `#F1F1F3` / `#FFFFFF` | neutrální šedá, akromatický akcent |
| Dynamické | `primary` tapety | `surface` / `surfaceContainer` | `surfaceContainer` / `surfaceContainerLowest` | Material You, Android 12+ |

Úplné hodnoty všech tokenů jsou v `androidApp/.../ui/theme/ColorSchemes.kt` (literály, které čte
kontrolní skript). Světlé karty jsou ve všech schématech bílé, aby sémantické barvy měly stejný
kontrast jako v NetKit.

**Dynamické** (`dynamicDark/LightColorScheme`, API 31+): z tapety se berou neutrální vrstvy, text,
obrysy a akcent (`primary`/`onPrimary`); sémantické barvy zůstávají NetKit. Pod Androidem 12 je
volba ve výběru vidět, ale je neaktivní s vysvětlením „Vyžaduje Android 12 nebo novější“; uložené
Dynamické (např. ze zálohy z novějšího telefonu) se tam vykreslí jako NetKit (`AppColorScheme.effective`).
Kontrast Dynamického nejde ověřit staticky (závisí na tapetě) — patří do fyzického checklistu.

**Čistě černá** (AMOLED): jen v tmavém režimu (`pureBlackActive`); `background` a `navBackground`
jsou `#000000`, karty a vnořené vrstvy si nechají tón schématu, aby vrstvení (§1) zůstalo čitelné.
Ve světlém režimu volba čeká a popisek říká „Projeví se jen v tmavém režimu“.

**Okno a studený start (audit V13):** `windowBackground` ve stylech sleduje noční režim systému.
Na Androidu 12+ proto `SettingsHost` předá motiv systému (`UiModeManager.setApplicationNightMode`:
Systém = `MODE_NIGHT_AUTO`, Světlý = `NO`, Tmavý = `YES`; trvalé pro aplikaci, změna znovu vytvoří
aktivitu) a pro Čistě černou nastaví motiv startovního okna `Theme.NetKit.PureBlack` (`values-night`:
černé `windowBackground`; `SplashScreen.setSplashScreenTheme`). Obojí se volá jen při změně
(poslední předaná hodnota v `SharedPreferences` `window-appearance`). Pozadí okna za Compose obsahem
se za běhu nastaví na `background` aktivního schématu. Android 10–11 tyto API nemá: startovní okno
tam dál sleduje systém (otevřený bod). Schémata se v pozadí okna liší jen nepatrně od NetKit, proto
mají jen Čistě černá vlastní styl.

**Kontrast:** `python3 -I tools/check_contrast.py` čte všechny palety `val <Schéma>(Dark|Light)NetKitColors`
z adresáře `ui/theme` a pro každé schéma ověří světlou, tmavou a čistě černou variantu stejnými
pravidly jako výše (44 kontrol na variantu včetně čar signálu a událostí nad pásmy kvality). Widgety (`netKitMaterialColorScheme(dark)`) dál
používají NetKit; schéma aplikace na ně nemá vliv, styly widgetů řeší řez S1.

Série v grafech: první série `accent` (signál, brána) nebo `info` (příjem, internet), druhá
`violet` (odesílání) **čárkovaná**, aby se lišila i bez barvy. Lichoběžníky spektra používají
paletu `WifiChartPalette`, která se sladí s tokeny.

## 3. Typografie

Písma (OFL, přibalená variabilní TTF v `res/font/`): **Manrope** (`NetKitFonts.sans`),
**JetBrains Mono** (`NetKitFonts.mono`). Geist byl odstraněn v B1 (zdroje a SHA-256 v `docs/zavislosti.md`).

| Styl | Velikost/řádek | Řez | Poznámka |
|---|---|---|---|
| `screenTitle` | 26/30 | 700, −0,02 em | nadpis obrazovky (např. „Example-WiFi“, „Spektrum“) |
| `subtitle` | 13/18 | 500 | pod nadpisem, `muted` |
| `panelTitle` | 15/20 | 700 | název karty |
| `body` | 14/20 | 500 | běžný text, řádek klíč–hodnota |
| `label` | 12,5/16 | 500–600 | popisek nad hodnotou, `muted`, věta (ne versalky) |
| `value` | 17/22 | 700, tnum | hodnota v dlaždici, výběr metriky |
| `metric` | 19/24 | 700, tnum | hodnota fáze speed testu |
| `gauge` | 38/40 | 700, −0,03 em, tnum | dBm v měřidle |
| `hero` | 46/48 | 700, −0,035 em, tnum | rychlost pod ciferníkem |
| `unit` | 11,5/14 | 600 | jednotka za hodnotou, `muted` |
| `tag` | 12/16 | 600 | štítky, chipy |
| `nav` | 11,5/14 | 700 | popisek ve spodní navigaci |
| `address` | 0,92× okolí | JetBrains Mono 400–500 | IP, MAC, BSSID |
| `terminal` | 12,5/20 (8–24 nastavitelné) | JetBrains Mono 400 | SSH terminál |

Tabulární číslice: `fontFeatureSettings = "tnum"` ve všech číselných stylech. Velikosti v sp,
rozvržení musí unést `font_scale` 1,3 bez oříznutí (viz §7).

**Záporné hodnoty v měřidle (dBm):** číslice jsou centrované a znaménko mínus je
předsazené vlevo mimo centrování. Mínus má řez 500 a krytí 72 %. Znaménko se nevypouští.

## 4. Tvary, rozestupy, rozvržení

- **Rádiusy:** karta 16, vnořený prvek 12, tlačítko 12, malé tlačítko 10, štítek 8,
  pilulka/chip 999.
- **Rozestupy:** okraj obrazovky 16, mezera mezi kartami 16, vnitřní odsazení karty 20, mezera
  uvnitř karty 14. Mřížka po 4.
- **Hlavička obrazovky:** nadpis a podtitul vlevo, vpravo jedna akce (primární malé
  tlačítko nebo ikona 40×40 na `surface2`). Výška ≥ 52.
- **Dlaždice hodnot:** 3 v řadě s mezerou 8 na `surface2`. Šířky podle obsahu (např. PHY 1fr,
  IPv4 1,45fr, brána 1,45fr, celá adresa). Hodnota se nikdy nezkracuje třemi tečkami, při nedostatku
  místa se řada zalomí.
- **Řádky klíč–hodnota:** výška obsahu + 9 nahoře a dole, oddělovač `divider`, první řádek
  bez oddělovače. Klíč `muted`, hodnota `text` 600 vpravo.
- **Řádek seznamu:** ikona 40×40 (rádius 12, `surface2`) | název 15/650 + podtitul 12,5
  `muted` | koncová hodnota a chevron.
- **Úzký displej / velké písmo:** měřidlo a informace o síti se při šířce karty < 320 dp
  skládají pod sebe (`BoxWithConstraints`). Uzly karty cesty se skládají pod sebe, když se
  kterákoli strojová hodnota (IP, AS) nevejde na jeden řádek svého sloupce, a vždy při
  `font_scale` ≥ 1,3 (M4).

### Rozložení Nástrojů, Spektra a Přehledu

- Segment Nástroje začíná rozcestníkem. Každý nástroj má vlastní ikonu, název v řezu `panelTitle` a jednořádkový popis v řezu `label`. Dlaždice v témže řádku mají společnou výšku podle nejvyšší z nich. Při výšce okna pod 480 dp stojí ikona vedle názvu. Běžící nástroj označuje akcentová tečka a štítek „Probíhá měření“. Pět skupin pokrývá dostupnost, DNS a jména, síť, web a registr a kalkulačky. Nad nimi jsou až tři naposledy otevřené nástroje uložené v předvolbách telefonu. Telefon používá dva sloupce, širší okno další podle místa. Při měřítku písma alespoň 1,3 má mřížka jediný sloupec.
- Šířka okna od 840 dp nebo okno širší než vyšší s výškou pod 480 dp aktivuje dva nezávisle posuvné sloupce. Na Spektru je vlevo graf s volbou pásma, vpravo sítě a zdraví kanálů. Na živém Přehledu jsou vlevo měřidlo a cesta, vpravo graf a latence. Práh 600 dp vybírá umístění systémové navigace aplikace.
- Hlavička Spektra, seznamu Zařízení a Nástrojů zůstává při posunu nahoře. Sbalí se na řádek s názvem a akcemi včetně Nastavení. Pod 480 dp výšky zůstává sbalená i na začátku seznamu. Ve vyšším okně obnoví podtitul při posunu zpět na začátek všech viditelných sloupců. Pokud se po sbalení celý obsah vejde, další tah k začátku hlavičku rozbalí. V detailu nástroje je před názvem zpětná šipka na dlaždici 40 dp s dotykovým cílem 48 dp. Nástroje mají jediný vstup do Nastavení přes ikonu v hlavičce. Přechod je okamžitý i při omezení pohybu.
- Popisek a číselnou hodnotu i číslo s jednotkou spojuje v textových resources nezlomitelná mezera U+00A0. Záporné hodnoty signálu a popisky os používají znaménko minus U+2212.
- Dlaždice nástrojů a hlavička obchůzky mají roli tlačítka. Obchůzka oznamuje stav „Rozbaleno“ nebo „Sbaleno“, během záznamu zůstává rozbalená.

## 5. Komponenty

| Komponenta | Specifikace |
|---|---|
| `SegmentedTabs` | stopa `surface2`, rádius 12, padding 4. **Posuvný indikátor** `surface`, v tmavém režimu `surface3` (vlna 6, V6: `surface` v tmavé stopě splýval), rádius 9, se animuje na vybranou položku. Vybraný text `text`, ostatní `muted`, výška 38. Přepnutí uživatelem dá haptiku `SEGMENT_TICK` (§7). testTagy beze změny. |
| `Panel` / `SectionCard` | `surface`, rádius 16, padding 20, bez okraje a stínu (světlý režim: stín 1 dp s 6 % krytím). |
| Tlačítka | primární (`accent`/`accentInk`), tonální (`accentSoft`/`accent`), neutrální (`surface2`/`text`). Výška 44, malé 36. Ikona 18 + text 14,5/700. Obrysová tlačítka se nepoužívají. |
| `Tag` (dříve `StatusChip`) | rádius 8, padding 4×9, `tag` styl, volitelná tečka 6 dp. Tóny: neutral (`surface2`/`muted`), accent, ok, warn, err, info. Sans, ne mono. |
| `LiveBadge` | štítek „živě · 1 s“ v akcentu s pulzující tečkou (2 s, zvětšující se prstenec). |
| `SignalGauge` | oblouk 240°, poloměr 62, tah 10, kulaté konce. Stopa `surface3`, hodnota v barvě kvality (ok/accent/warn/err). Uvnitř hodnota `gauge` + „dBm“, **pod obloukem** kvalita (13/700 v barvě kvality). Animace oblouku 800 ms. Stupnice `range` (M4): `GaugeRange.WIFI` −90…−30 dBm (RSSI), `GaugeRange.CELLULAR` −140…−44 dBm (RSRP). Bez `range` platí předané `fraction` jako dřív. Místo kvality smí být stav („Režim letadlo“, „Bez SIM“, „Bez služby“) v neutrální barvě. |
| Mobilní měřidlo (M4) | `SignalGauge` s `GaugeRange.CELLULAR` a vedle něj SIM (`label`), operátor (`panelTitle`) a štítky: standard (accent s tečkou), „Data“ (jen při dvou SIM), „Roaming“ (warn). Pod tím dlaždice RSRQ, SINR (dB) a IPv4 mobilní sítě (mono). Další SIM jako řádky SIM. Kvalita podle RSRP: ≥ −80 výborný (ok), ≥ −90 dobrý (accent), ≥ −100 slabší (warn), jinak slabý (err). |
| Karta cesty (M4) | `SectionCard` „Připojení“, vpravo jen menu (ikona s cílem 48 dp, `More`): „Obnovit“ a „Zjišťovat veřejnou IP“ se zaškrtávátkem. Na Přehledu leží **pod hlavním měřidlem** (Wi-Fi i mobilní, vlna 6, V1). Uzly: poskytovatel (`Globe`: jméno, veřejná IPv4, IPv6, „AS…“ v `muted`), přístupový bod (`Router`, jen na Wi-Fi, bez dalšího řádku: pásmo a kanál jsou v podtitulu obrazovky), telefon (`Phone`: „Tento telefon“ a lokální IP). Uzel = kruh 40 na `surface2` s ikonou 20 `muted`, pod ním (nebo vedle něj ve sloupci) název `body` 600 a řádky `label`, IP v mono `text`. Spojovací linka 2 dp `surface3` vede středy ikon; na živé síti nad ní `accent` s krytím 35–75 %, které jemně dýchá (`rememberBreathing`, perioda 2 s, s omezením animací stojí). Stavy uzlu poskytovatele: načítání („zjišťuji veřejnou IP…“), veřejná IP, „za NAT operátora“ (štítek info), „veřejná IP nedostupná“, „zjišťování vypnuto“ a „Bez připojení“; v posledních třech je první úsek linky čárkovaný a nedýchá. IP se nikdy nezkracuje (viz §4). |
| Řádek se dvěma řádky (M4, Latence) | Jako řádek klíč–hodnota, ale pod popiskem (`body`, `muted`) jsou poznámky na samostatných řádcích: `label` v `muted`, strojové hodnoty mono (brána, cíl, resolver DNS, dotazované jméno). Hodnota vpravo nejvýš 55 % šířky, zarovnaná na účaří popisku; mezera 12 dp zůstává i při 360 dp a písmu 1,3. DNS: první poznámka je IP resolveru, nebo „Soukromé DNS · host“, druhá dotazované jméno. |
| Řádek SIM (M4) | „SIM 1 · operátor“ (`body` 600) a pod ním štítky standardu, „Data“ (accent) a „Roaming“ (warn); vpravo „−97 dBm“ (`body` 600) a kvalita (`label` v barvě kvality). Rytmus a oddělovač jako řádek klíč–hodnota. |
| Řádek roamingu (M4) | Vlevo „před 12 s“ (`body`, `muted`) a štítky: změna pásma („2,4 → 5 GHz“), jinak změna kanálu („k. 36 → 100“), a „po výpadku“ (warn); štítky se při úzké šířce zalomí pod čas. Vpravo obě zkrácené BSSID mono na jednom řádku. Na 412 dp nejvýš dva řádky. |
| Výběr metriky | 3 karty `surface2` (rádius 12) s názvem a živou hodnotou. U názvu krátká čárka v barvě série. Vybraná má okraj a podklad z barvy série 9–55 %. Nahrazuje vnitřní segment grafu. |
| `TimeSeriesChart` | viz §6 |
| `SpeedDial` | půlkruh 180°, otočný bod dole uprostřed. Stopa tah 5 `surface3`, průběh v barvě fáze (stahování `info`, odesílání `violet`). 41 rysek (každá 5. hlavní), rozsvícené do aktuální hodnoty. Popisky 0, 10, 50, 100, 250, 500, 1000 na log. stupnici `log10(1+v)/log10(1001)` uvnitř rysek. Tenká ručička (2,2) a kroužek 7 na otočném bodu. **Hodnota pod ciferníkem** (`hero`) + „Mbit/s“ + fáze s barevnou tečkou. Pod tím 3 dlaždice fází (Latence, Stahování, Odesílání) s průběhovou linkou 2 dp dole u aktivní fáze. |
| Tepelný pás kanálů | řada buněk (výška 44, rádius 6, mezera 3) v barvě skóre ok → warn → err. Mezery pásma (UNII) jako čárkovaný obrys. Připojený kanál má tečku nad buňkou. Pod pásem popisky vybraných kanálů a stupnice „volný → rušený“. Klepnutím se vybere kanál a pod pásem se zobrazí jeho detail (DFS, AP v dosahu s RSSI). Nahrazuje seznam desítek řádků. |
| Mřížka portů | 3 sloupce, buňka `surface2` rádius 10: port 15/700 v akcentu + služba 12 `muted`. |
| Identifikace zařízení | řádky jen pro zjištěné údaje. Nezjištěné jedním řádkem „Nezjištěno: mDNS, reverzní DNS“ v `muted`. |
| Tlačítko probuzení (WoL) | kruh 52, `accentSoft`/`accent`. Při čekání rotující prstenec, po úspěchu plný `accent` a štítek „odesláno · odpovídá na 22“. |
| Spodní navigace | `navBackground`, horní linka `divider`, 5 položek. Ikona 22 v pilulce 54×30, vybraná: pilulka `accentSoft` a ikona `accent`, popisek `text`. Ostatní položky mají ikonu `dim` a popisek `muted`. |
| Postranní navigace | Od šířky okna 600 dp `NavigationRail` se stejnými pěti cíli a barvami. Na nízké obrazovce se cíle svisle posouvají. Připojený SSH terminál na šířku využívá celou obsahovou plochu. |
| `StatusBanner` (vlna 6, V5) | podklad `*Soft` tónu, rádius 12, padding 14×12. Vlevo ikona 16 dp v barvě tónu: info = kruh s „i“, varování = trojúhelník s „!“, chyba = kruh s ×, takže stav nenese jen barva. Text `body` (`LiveRegionMode.Polite`). Volitelný **slot akce** pod textem uvnitř banneru: malé tlačítko (např. „Povolit polohu“ tonální, „OK“ / „Zkusit znovu“ neutrální přes přetížení `StatusBanner(text, kind, actionLabel, onAction)`). Samostatné tlačítko pod bannerem se nepoužívá. |
| `NetKitDialog` (vlna 6, V7) | jediný dialog aplikace (`ui/NetKitDialog.kt`): podklad `surface` bez tónového nádechu, tvar karty (rádius 16), titulek `NetKitDialogTitle` (Manrope 700, 20/26), obsah `text`. Tlačítka: potvrzení `PrimaryButton` malé, zrušení `NeutralButton` malé; textová tlačítka se v patě nepoužívají. Destruktivní potvrzení zůstává primární, co se ztratí, říká titulek nebo text. Tag dialogu v `modifier`, tagy uvnitř jsou v debug buildu resource id. |
| Menu položky (vlna 6, V2) | Položka seznamu SSH a WoL: avatar 44 (rádius 12, `surface2`) \| název `panelTitle` + `user@host` (WoL: MAC, cíl, port a stav) \| jedna primární akce (Připojit tonální / kulaté Probudit) a ⋮ (`More`, cíl 48 dp). Ostatní akce jsou v menu `surface2` (rádius 12): Upravit, Přidat na plochu, Nahoru, Dolů a oddělené Smazat (čára `divider`, text a ikona `err`); nedostupná akce je vypnutá (`dim`). **Dlouhý stisk** textové části položky otevře stejné menu s haptikou `LONG_PRESS`. TalkBack dostane akce jako `customActions` s názvem položky („Upravit profil NAS“). Tagy: ⋮ `ssh_more_<id>` / `wol_more_<id>`, položky `ssh_edit_`, `ssh_pin_`, `ssh_up_`, `ssh_down_`, `ssh_delete_` a `wol_edit_`, `wol_pin_`, `wol_up_`, `wol_down_`, `device_delete_`. |
| Řádek AP ve Spektru (vlna 6, V3) | vlevo `MarkerGlyph` (tvar a barva stopy v grafu, stejně jako v legendě; AP mimo graf má neutrální tečku 6 dp) \| SSID, štítky, výrobce, kanál · šířka · zabezpečení \| **pevný pravý sloupec RSSI** (min. 64 dp, roste s písmem): hodnota `value` v barvě kvality jako měřidlo (ok/accent/warn/err) + „dBm“ a pod ní 4 signálové čárky vyplněné podle kvality (`surface3` zbytek) \| chevron rozbalení (otočení 90°). Stejný sloupec má hlavička skupiny ESS. |
| Ikona typu zařízení (vlna 6, V4) | Řádek a detail v Zařízení: ikona podle odhadu `lanDeviceKind` (sdílený kód): UPnP deviceType, pak služby mDNS, otevřené porty, NetBIOS jméno. Ikony `Router`, `Printer`, `Tv`, `Speaker`, `Nas`, `Camera`, `Phone`, `Computer`, obecné `Device`. Typ je jen ikona, text ho jako fakt neuvádí. |
| `InfoNote` | ikona info `dim` + text 13 `muted`, rozbalení animované (`animateContentSize`). |
| `EmptyState` | ikona 32 v kruhu `surface2`, krátká věta a primární akce pod ní (např. „Přidat zařízení“). |

## 6. Grafy

- **Osa x podle času**, ne podle indexu vzorku. Okno (výchozí 5 min) **vždy vyplní celou
  šířku**. Před začátkem dat je prázdno vlevo, nové vzorky přibývají vpravo. Popisky času
  dole: „teď“, „−1 min“, …
- **Osa y vlevo** s popisky v `muted` 11, mřížka jen vodorovná (`divider`). Jednotka je
  v legendě nebo v hlavičce, ne pod osou. Rozsah: signál Wi-Fi −90…−30 dBm pevně, mobilní
  −140…−44 dBm, ostatní
  automaticky na „hezké“ maximum (1, 2, 2,5, 5 × 10ⁿ) s rezervou 15 %.
- **Série:** čára 2,2 dp (druhá série 1,8 dp čárkovaná 5/4), výplň pod první sérií gradient
  25 % → 0 %, koncový bod kroužek 3,6 dp s vnitřní tečkou v barvě pozadí. Žádná záře.
- **Události:** svislá čárkovaná čára (3/3) v barvě typu: roaming `info`, ztráta paketů `err`,
  změna kanálu/BSSID `warn`; u mobilního signálu (M4) přepnutí datové SIM `info` a změna
  standardu (LTE ↔ 5G) `warn`. V malém grafu tečka nahoře, v rozbaleném navíc popisek
  v pilulce.
- **Mobilní signál (M4):** RSRP datové SIM na stejné časové ose jako Wi-Fi, pevný rozsah
  −140…−44 dBm, popisky −140, −120, −100, −80, −60. Modem hlásí změnu nejvýš jednou za 3 s,
  čára je proto schodovitá.
- **Rozbalený graf** (na šířku, podle Claude Design, V-11):
  - **Hlavička:** kulaté zavření 40 a název s podtitulem (síť, kanál). Vpravo pilulky
    metriky (Signál / Provoz / Latence), okno 1 / 5 / 15 min a zoom „− 1,0× +“ (1–10×).
  - **Tělo:** graf v kartě `surface` a vedle něj sloupec 212 dp:
    - nápověda „Táhněte po grafu pro odečet. Sevřením nebo kolečkem přiblížíte.“;
    - pro každou sérii karta s min / průměr / max za viditelné okno;
    - seznam událostí v okně (tečka, název, čas „−12:42“).
  - **Gesta:** tažení jedním prstem ukáže kurzor (svislá čára, body na sériích, bublina
    s časem a hodnotami, případně událost). Dva prsty zoom a posun. Posun je omezený na
    dostupnou historii (15 min).
- **Historie:** živý monitor drží 15 min (900 vzorků), ohraničeno, neukládá se na disk.

- **Pásma signálu** mají 6% krytí tónů kvality. Hranice odpovídají klasifikaci RSSI u Wi-Fi a aktuální technologii datové SIM. Křivka a značky událostí se kreslí nad podkladem. Ve Spektru mají místo nejvýše tři celé SSID nad vrcholy podle síly signálu a volného místa.
- **Historie rychlosti** používá společnou osu v Mbit/s, dvojice sloupců pro příjem a odesílání a textový výpis jednotlivých měření s časem. Odesílání odlišuje také obrys sloupce.

## 7. Pohyb

| Token | Hodnota | Použití |
|---|---|---|
| `fast` | 180 ms, FastOutSlowIn | barva, stisk, přepnutí štítku |
| `base` | 320 ms, cubic(0,2; 0,8; 0,2; 1) | posuvný indikátor segmentu, vstup obsahu (fade + posun 6 dp), přechod záložek |
| `value` | 600 ms, ease-out cubic | dojíždění čísel (`AnimatedNumber`) |
| `gauge` | 800 ms, cubic(0,2; 0,8; 0,2; 1) | oblouk měřidla a ciferníku |
| `pulse` | 2 s, společný krok 100 ms (10 změn/s, limit 15/s) | Tečka „živě“ po 70 % periody odpočívá. Linky karty cesty dýchají 1 s tam a 1 s zpět. Zarovnání na stejný čas omezuje překreslování Přehledu v klidu. |
| `spin` | 1 s lineárně | čekání u WoL |

- **Omezení animací:** `Settings.Global.ANIMATOR_DURATION_SCALE == 0` nebo
  „Odstranit animace“ znamená, že vše skočí rovnou na cíl a pulz ani rotace neběží
  (`LocalReduceMotion`).
- Animace běží jen na viditelné obrazovce. Při `ON_PAUSE` se nekonečné animace zastaví.
- **Položky seznamů** (vlna 6, V8): `animateListItem()` (`ui/motion/ListMotion.kt`) nad
  `Modifier.animateItem` na Přehledu, v Zařízení, Nástrojích a WoL: vstup `base` (fade), posun `base`,
  odchod `fast`. S omezením animací položka nemá animaci vůbec.
- **Haptika** (vlna 6, V8): `rememberNetKitHaptics()` (`ui/Haptics.kt`) přes `View.performHapticFeedback`,
  takže platí systémové „Odezva při dotyku“; vlastní přepínač aplikace nemá. Pod API 30 je CONFIRM `VIRTUAL_KEY` a REJECT `LONG_PRESS`, pod API 34 je SEGMENT_TICK `CLOCK_TICK` (`hapticConstant`). Jen tyto okamžiky:
  `CONFIRM` — probuzené zařízení odpovědělo (WoL), dokončený test rychlosti, dokončený ručně spuštěný
  sken Zařízení; `REJECT` — selhání téhož (neodeslaný paket, bez odpovědi, test selhal; zrušení
  uživatelem je tiché); `SEGMENT_TICK` — přepnutí `SegmentedTabs` uživatelem; `LONG_PRESS` — dlouhý
  stisk položky a kopírování. `HapticOnChange` reaguje jen na změnu během zobrazení, návrat ke
  starému výsledku je tichý.
- Žádné paralaxy, částice ani skeleton shimmer. Jediný „shimmer“ je průběhový pruh
  hledání zařízení.

## 8. Texty

- Krátké věty bez výplně. Popisek říká, co hodnota je („Brána“, „Ztráta paketů“), ne jak
  vznikla.
- Vysvětlení metod (TTL+ICMP, lichoběžníky ze skenu, OUI databáze, LibreSpeed vs. NDT7)
  patří do jedné sbalené `InfoNote` na konci obrazovky nebo do detailu, ne ke každé
  položce.
- Stavové štítky malými písmeny („živě · 1 s“, „připojeno“, „spí“), tlačítka slovesem
  („Skenovat“, „Spustit test“, „Probudit“).
- Opakující se poznámky (např. „Výrobce z OUI není dostupný…“ u každé sítě) se odstraní.
- Všechny texty v resources, výchozí čeština, angličtina připravená. Při úpravě textu se
  upraví obě jazykové verze.

### TalkBack při měření

Gestem pro nadpisy lze procházet názvy obrazovek a sekcí. Datové řádky výsledků DNS, Web/TLS a RDAP používají `SectionCard(heading = false)`. Banner a stav běhu
používají `LiveRegionMode.Polite`. Po dokončení TalkBack přečte výsledek v jazyce aplikace.
Číselný postup zůstává na obrazovce. Když uživatel přejde ve stejném seznamu k výsledkům
mimo stavový řádek, dokončení oznámí aktivní obrazovka jednou.

Při zaměření časového grafu čte TalkBack minimum, maximum a hodnotu na pravém okraji
zobrazeného okna pro každou sérii včetně jednotek. Prázdná série a chybějící poslední
vzorek mají vlastní slovní popis. Přepínače a tlačítka ovládání grafu mají dotykovou plochu alespoň 48 × 48 dp.

Výjimkou je souvislý pás zdraví kanálů. Buňky mají minimální šířku 8 dp, aby na telefonu
bylo vidět celé běžné pásmo a tažením šel vybrat kanál. Pokud se pás nevejde ani při
tomto minimu, lze jej vodorovně posunout a kanál vybrat klepnutím. TalkBack má pro každý
kanál samostatný sémantický uzel s číslem, hodnocením, stavem výběru a akcí pro výběr.
Uživatel může přejít gestem na sousední kanál a aktivovat jej dvojklepem.

## 9. Ověření vzhledu

Screenshoty z emulátoru `netkit-api35` (`artifacts/m3/shots/`) pro každou obrazovku:
- tmavý a světlý režim;
- šířka 360 a 412 dp, `font_scale` 1,0 a 1,3;
- rozbalený graf na šířku;
- animace vypnuté.

Kontrola proti prototypu a tomuto dokumentu:
- nic oříznutého ani překrytého;
- hodnoty bez tří teček;
- kontrast podle §2 a §2.1 (všechna statická schémata a Čistě černá skriptem, Dynamické na zařízení);
- hierarchie: jeden přepínač, jedna akce v hlavičce.

## 10. Widgety na ploše (zadání 55, D33)

Implementace a API: `docs/funkce/widgety.md`. Komponenty jsou v `androidApp/.../widget/WidgetUi.kt`.

**Styly.** Systémový (API 31+ dynamické barvy Material You přes `GlanceTheme`, starší paleta NetKit podle
režimu systému), Tmavý NetKit (pozadí `surface` `#141E28`), Světlý (`surface` `#FFFFFF`), Průhledný
(tmavé sklo: tmavý `surface` s krytím 0–100 % po 10, výchozí 60 %, světlý text v obou režimech systému). Texty a kontejnery z tokenů §2 (`text`, `muted`,
`surface2`/`surface3`, `accent`, `accentInk`); tóny kvality `ok` / `warn` / `err` jako v aplikaci, kvalita vždy barvou **i** slovem.
Mimo tokeny stylů nejsou ve widgetech žádné barvy.

**Typografie.** Glance (RemoteViews) vlastní fonty nepodporuje, proto widgety používají systémový
sans-serif (texty, hodnoty) a monospace (IP adresy) — pravidlo Manrope + JetBrains Mono z §3 pro widgety
neplatí. Velikosti (`WidgetType`): hlavní hodnota 30 sp (4×2), 26 sp (2×2), 18–20 sp (jeden řádek),
titulek 14, tělo 13, štítek 12, drobný text 11 sp.

**Tvary a rozestupy.** Vnější rohy `android.R.dimen.system_app_widget_background_radius` (launcher je
oříznutím sjednotí), vnitřní 10 dp; okraj 12 dp (2×1 8 dp, 4×2 10 dp). Dotykové cíle ≥ 48 dp (kulaté
ikonové akce mají menší kresbu uvnitř 48 dp plochy).

**Komponenty.** Hlavička (ikona v dlaždici, titulek, podtitulek, akce vpravo), hlavní hodnota s jednotkou,
štítek kvality (tečka + slovo), řádek (ikona, štítek, hodnota), dlaždice mřížky, kulaté a široké tlačítko.
Celý widget má jeden TalkBack popis se souhrnem hodnot.

**Velikosti.** Pět tříd: 2×1, 4×1, 2×2, 4×2, 4×3 (`WidgetSizeClass`); každá má vlastní rozvržení bez
prázdných ploch, řádky podle priority. Ověření: galerie stylů × velikostí ve fázi `netstatus-widget`
(`artifacts/vlna6/S1/`); na telefonu `docs/testovani.md` §35.

**Seznamové widgety (S4: WoL – více zařízení, SSH, Dostupnost cílů).** Řádek ≥ 48 dp (kontejner `surface2`,
vnitřní roh 10 dp, mezera 3–4 dp): ikona typu nebo tečka tónu, název (tělo, tučně), podřádek se stavem (štítek,
barva tónu) a případně kulatá akce. Výška widgetu se dělí mezi řádky; co se nevejde, nahradí řádek „+N další
v aplikaci“ a hlavička se ukáže, jen když zbude místo (`widgetListLayout`). Úzké výšky (2×1, 4×1) mají
místo řádků čipy. Doplňkové výškové body 180 a 250 dp (`WIDGET_LIST_BREAKPOINTS`). Ověření: fáze
`action-widgets` (`artifacts/vlna6/S4/`), telefon `docs/testovani.md` §36.

**S3 (Mobilní síť, Veřejná IP).** Bez nových komponent; nová ikona `ic_widget_copy` (vlastní tahová kresba
dvou překrytých listů, 24 dp, stejná tloušťka jako ostatní ikony widgetů) pro kopírování adresy. Statický
`previewLayout` Mobilní sítě potřebuje tón `warn` jako resource: `@color/widget_warn` je kopie tokenu `warn`
z §2 (světlý `#975F00`, tmavý `#F5B544`), žádná nová barva. „Obnovení se nezdařilo“ u Veřejné IP je tón `err`
s textem. Ověření galerií ve fázi `net-widgets` (`artifacts/vlna6/S3/`); na telefonu §37.
