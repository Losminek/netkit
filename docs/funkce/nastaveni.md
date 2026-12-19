# Systém a nastavení (zadání 46)

Stav: implementováno 2026-12-01, emulátorová evidence v interním
reportu 51, fyzický checklist v [testovani.md](../testovani.md) §22.

## Obrazovka Nastavení

Podobrazovka Přehledu jako O aplikaci (počet záložek se nemění): menu „⋯“ v hlavičce Přehledu →
**Nastavení** (nad „O aplikaci“); z O aplikaci vede na Nastavení řádek „Aktualizace“. Zpět vrací tam,
odkud se otevřela. Klepnutí na kteroukoli záložku podobrazovky zavře.

**Ze všech záložek (zadání 74).** Terminál (seznam profilů) a WoL mají „Nastavení“ v nabídce ⋮, Spektrum,
Zařízení a Nástroje jako poslední tlačítko hlavičky (`ui/SettingsEntry.kt`, `LocalOpenSettings`). WoL ukáže tlačítko i tehdy,
když se seznam zařízení nenačetl a nabídka chybí. Nad otevřeným terminálem, na zamčené záložce Terminál a v segmentu
Rychlost se nenabízí.

- Otevření je běžné přepnutí na Přehled (`open`), proto platí stejná pravidla: ping a TCP ping běží dál, ostatní běhy
  skončí jako při každé změně záložky (`lanRunSurvivesNavigation`).
- Zpět (tlačítko i systémové gesto) vrátí záložku a segment Zařízení/Nástroje, odkud bylo Nastavení otevřené
  (`shared/nav/SettingsReturn.kt`). Původ přežije otočení a obnovení procesu. Klepnutí na záložku, zkratka, dlaždice
  nebo čip běžícího pingu původ zapomene.

| Sekce | Obsah | Kde je stav |
|---|---|---|
| Vzhled | Motiv: Systém / Světlý / Tmavý (`NetKitTheme(darkTheme = …)`), ikony systémových lišt podle motivu. Barevné schéma (zadání 55 §3): NetKit (výchozí) / Dynamické (Material You, Android 12+, jinak neaktivní s vysvětlením) / Oceán / Orchidej / Grafit, každé s miniaturou v aktuálním režimu; Čistě černá (AMOLED, jen tmavý režim). Změna platí hned, bez restartu; na Androidu 12+ se motiv a černé startovní okno předají systému (studený start bez probliknutí, [design.md](../design.md) §2.1) | `AppSettings.theme`, `colorScheme`, `pureBlack`, DataStore `filesDir/datastore/settings.json`; poslední hodnoty předané systému v `SharedPreferences` `window-appearance` |
| Jazyk | Systém / Čeština / English (Android 13+, `LocaleManager.applicationLocales`); odkaz na systémové nastavení jazyka aplikace. Pod Androidem 13 jen informace, že se jazyk řídí systémem | systém (per-app language), ne DataStore |
| Měření | „Displej zapnutý během měření“, výchozí zapnuto | `AppSettings.keepScreenOn` |
| Souhlasy a online dotazy | Přepínač Online dotazy (veřejná IP a poskytovatel v Přehledu, RDAP v Nástrojích a veřejná IP ve widgetu stavu sítě); Automatické hledání v LAN → Zapomenout (potvrzení, všechny sítě); Upozornění M-Lab (NDT7) → Zobrazit znovu | `overview` SharedPreferences, `lan-devices` SharedPreferences, `speedtest.json` |
| Historie a cíle | Historie rychlosti (LibreSpeed, NDT7) → Smazat; Historie iperf3 → Smazat (obojí s potvrzením a počtem záznamů); Poslední server iperf3 → Zapomenout; Historie cílů nástrojů → Smazat, potvrzení s počtem záznamů, oblíbené zůstávají | `speedtest.json` (`noBackupFilesDir`), `filesDir/datastore/lan-tools.json` |
| Záloha | Řádek „Záloha konfigurace“ otevře zálohu a obnovu (zadání 74, dřív samostatné tlačítko nahoře). Výsledek obnovy po startu zůstává nahoře jako banner | viz [Záloha konfigurace](#záloha-konfigurace) |
| Aktualizace | Přesunutá karta z O aplikaci (přepínač, stav, Zkontrolovat teď, Stáhnout) a poznámka, co kontrola odesílá | beze změny (`update` SharedPreferences) |

Každá akce jde přes ViewModel, který data vlastní (`LanDevicesViewModel.forgetAllConsents`,
`LanViewModel.clearTargetHistory`, `SpeedTestViewModel.clearHistory/forgetIperfTarget/resetNdt7Consent`, `WifiLiveViewModel.setPublicIpLookup`),
takže otevřené obrazovky vidí změnu hned. Celá akce (zápis, změna stavu, zrušení běžících operací) běží
ve `viewModelScope`; Nastavení jen čeká na výsledek, takže odchod z obrazovky nebo
rotace akci nepřeruší v půli (revize kolo 1). Řádek „Poslední server iperf3“ ukazuje uložený cíl
(`SpeedUiState.savedIperfTarget`), ne rozepsaný formulář. Výsledek akce („Hotovo“ / „Nepodařilo se uložit“) je pod
řádkem. Po smazání řádku „Historie cílů nástrojů“ vidí Nástroje změnu přes odběr z DataStore.

Soubor nastavení: přísný JSON (`AppSettingsCodec` v `commonMain`, schéma 1, nejvýš 4 KiB, hloubka JSON
podle `JSON_MAX_DEPTH`); poškozený soubor DataStore nahradí výchozími hodnotami. Pole `colorScheme`
(`NETKIT`, `DYNAMIC`, `OCEAN`, `ORCHID`, `GRAPHITE`) a `pureBlack` přibyla ve 2.1.0 s výchozí hodnotou,
schéma zůstává 1: soubor ze 2.0 se načte jako NetKit bez Čistě černé, starší aplikace nová pole
ignoruje (`ignoreUnknownKeys`). Neznámá hodnota schématu je poškozený soubor (stejně jako neznámý motiv). UI se vykreslí až po
prvním přečtení souboru (`SettingsHost`), aby vynucený motiv neproblikl systémovým.

## Jazyk aplikace (per-app language)

- `androidResources { generateLocaleConfig = true }` + `res/resources.properties`
  (`unqualifiedResLocale=cs`). AGP vygeneruje `LocaleConfig` s `cs` (výchozí) a `en` a doplní
  `android:localeConfig` do sloučeného manifestu (kontroluje `ManifestExportsTest`).
- NetKit je v systémovém seznamu Nastavení → Aplikace → NetKit → Jazyk (Android 13+).
- Volba v aplikaci volá framework `LocaleManager` (bez AppCompat); systém aktivitu znovu vytvoří,
  otevřené Nastavení zůstane (`rememberSaveable`).
- Po změně jazyka se překreslí oba widgety, přejmenuje se existující kanál relací a běžící služba aktualizuje text oznámení.
- Pod Androidem 13 se jazyk řídí systémem: anglický systém → EN, jinak výchozí CS.
- **Generované `values-cs`** (`generate<Varianta>CzechLocaleStrings` v `androidApp/build.gradle.kts`):
  čeština je v nekvalifikovaném `values/`. Při seznamu jazyků (jazyk aplikace `cs` na anglickém systému =
  `[cs,en_US]`, nebo systém `čeština, angličtina`) Android vezme řetězec z kvalifikované shody dalšího jazyka
  (`values-en`) dřív než z výchozích zdrojů. Na emulátoru API 35 byla první aktivita v novém procesu česky,
  ale každá znovu vytvořená (přepnutí jazyka z Nastavení, `CLEAR_TASK`) anglicky. Build proto kopíruje
  všechny překládané `string`/`plurals`/`string-array` z `values/` do vygenerovaného `values-cs`; zdrojem
  textů zůstává `values/`, `translatable="false"` (např. `app_name`, který přepisuje build `dev`) se nekopíruje.
  Nový český text se tedy píše jen do `values/`. Kontrola: `CzechLocaleResourcesTest`.

## Zpět (predictive back)

- `android:enableOnBackInvokedCallback="true"` v `<application>` (systémové animace zpět na Android 13+).
- Zpět z jiné záložky než Přehled přepne na Přehled (`tabBackTarget`); na Přehledu zpět patří systému
  (aplikace odejde na pozadí, Android 12+ ji neukončí).
- Handler záložek se registruje před obrazovkami, takže všechny vnitřní `BackHandler` mají přednost:
  formulář WoL, editor a správa klíčů/snippetů SSH, terminál (dotaz na zavření relace), detail zařízení,
  O aplikaci, licence, Nastavení a dialogy.

## Displej zapnutý během měření

`ui/KeepScreenOn.kt`: `KeepScreenOn(running)` nastaví `View.keepScreenOn` view kompozice (okno aktivity
dostane `FLAG_KEEP_SCREEN_ON`), jen když běží měření, volba je zapnutá a obrazovka je zobrazená. Držitelé
se počítají (`screenOnHolders`), takže končící obrazovka nezruší jinou. Není to wake lock ani nové
oprávnění; funguje jen v popředí. Když displej zhasne (volba vypnutá), NetKit se zastaví a měření
skončí, protože na pozadí neběží (D29).

| Obrazovka | Podmínka |
|---|---|
| Přehled — záznam obchůzky | `walk.status == RECORDING` |
| Rychlost (LibreSpeed, NDT7, iperf3) | `state.running` |
| Nástroje — ping, TCP ping, traceroute a porty | `runStatus == RUNNING`, u obou pingů včetně průběžného běhu |
| SSH | vybraná relace je připojená a terminál je vidět (ne editor, klíče, otisky, snippety) |

## Testy

- `commonTest`: `AppSettingsTest` (motiv, barevné schéma a Čistě černá včetně souboru ze 2.0, pád
  Dynamického na NetKit bez podpory, kodek a odmítnutí poškozeného souboru, jazyk z tagů, zpět,
  podmínka a počítání držitelů), `ConfigurationBackupTest` (schéma a Čistě černá v záloze, starší záloha bez polí = výchozí), `SpeedHistoryClearTest` (mazání po skupinách, cíl iperf3, souhlas NDT7).
- `commonTest`: `SettingsReturnTest` (návrat do každé záložky a segmentu, poškozený původ, ping přežije otevření i návrat).
- JVM: `ColorSchemesTest` (palety všech schémat, stejné sémantické barvy, Čistě černá, Dynamické
  z Material schématu, kontrast textu a grafů, štítky výběru), `WindowAppearanceTest` (noční režim
  aplikace, startovní okno), `BackupRepositoryTest` (schéma projde zálohou až do souboru nastavení),
  `SettingsStoreTest` (DataStore, poškozený/přerostlý soubor, perzistence), `ManifestExportsTest`
  (`enableOnBackInvokedCallback`, `localeConfig`, vygenerované `cs`, `en`), `CzechLocaleResourcesTest`
  (vygenerované `values-cs` = všechny překládané položky `values/`, bez `translatable="false"` a přepisů `dev`).
- Emulátor: fáze `system-settings` (`tools/run_m1_checks.py --phase system-settings --language cs|en`).

## Záloha konfigurace

V Nastavení v sekci Záloha otevřete **Záloha konfigurace**. NetKit přes systémový výběr dokumentů uloží jeden JSON.
Šifrování heslem je předvolené. Vypnutí vyžaduje potvrzení, protože soubor obsahuje i adresy,
uživatelská jména, příkazy a veřejné otisky serverů. Ztracené heslo nelze obnovit.

| Sekce v náhledu | Co se obnoví |
|---|---|
| SSH | Profily a skupiny, režim ověření, spouštěcí příkaz, keepalive a ProxyJump podle pravidel SSH v2. Shoda podle názvu, při změně cíle se odpojí uložené heslo. Export vyžaduje jedinečné názvy SSH profilů. |
| Telnet a sériové profily | Samostatná volba pro každý typ, identita podle ID, včetně skupiny a parametrů linky. Telnet se znovu ptá na přenos bez šifrování. |
| Snippety | Globální i vázané na profil. Nový nebo změněný příkaz vyžaduje ruční Enter. Při samostatné obnově musí odpovídat místní profil a cíl. |
| Přesměrování SSH | Lokální pravidla a dynamický port. Obnovený SOCKS vyžaduje ověření. |
| Důvěryhodné SSH servery | Samostatná volba, výchozí vypnutá. Náhled uvádí otisky. Existující konflikty a dříve odmítnuté endpointy se přeskočí. |
| Wake-on-LAN | Sloučení podle ID. Zůstává požadavek na SecureOn. Heslo pro importovanou kartu zadejte znovu. |
| Předvolby nástrojů a oblíbené cíle | Dvě volby. Parametry pingu, porty, vstup a interpretace masky kalkulátoru. Oblíbené adresy včetně štítků, URL bez query a fragmentu. |
| Servery | Vlastní URL LibreSpeed a poslední host a port iperf3. |
| Nastavení | Motiv, barevné schéma, Čistě černá, displej při měření a jazyk aplikace na systému podporujícím tuto volbu. Záloha ze 2.0 bez schématu obnoví NetKit a vypnutou Čistě černou. |

Při obnově otevřete soubor, u šifrovaného zadejte heslo a zkontrolujte počty nových, změněných
a přeskočených položek. U předvoleb, seznamu oblíbených, serverů a nastavení značí jedna změna
náhradu celé sekce. Před potvrzením lze sekce přepínat nebo operaci zrušit. Po potvrzení se
NetKit zavře. Při dalším spuštění přepne všechny vybrané soubory najednou. Změnu úložiště od náhledu
ohlásí v Nastavení a ponechá dosavadní konfiguraci. Brána SSH chrání také obrazovku zálohy.

## Soupisy zařízení

U každé sítě vidíte popisek, počet zařízení a poslední dokončený sken. V nabídce ⋮ u sítě můžete popisek přejmenovat nebo soupis smazat.
Smazání jednoho soupisu i všech soupisů vyžaduje potvrzení. Zapomenutí souhlasů s automatickým
hledáním ponechá soupisy i jejich vazby. Smazání soupisů ponechá souhlasy s hledáním.

Při exportu můžete přepnout **Soupisy zařízení**. U šifrované zálohy jsou předvolené, u otevřené
je musíte vybrat. Při vynechání soupisů zůstane jejich sekce mimo JSON. Zálohu nastavení dostupných
ve verzi 2.1.1 lze v této verzi načíst. Novější volba SSH „Jen tunel“ má vlastní rozšíření formátu.
Překročení limitu celé zálohy (4 MiB před
šifrováním) export zastaví před výběrem cílového souboru. V náhledu obnovy můžete sekci vynechat.
Starší záloha soupisy ponechá. Obnova slučuje náhodná ID sítí a ID zařízení uvnitř každé sítě,
zachová místní záznamy a vyplněné místní názvy a poznámky. Nově přenesená síť nemá vazbu ani
souhlas v telefonu. V příslušné Wi-Fi otevřete Zařízení → **Pamatovat zařízení v této síti** (při zapnutém ukládání **Soupis zapnutý**) → **Použít uložený soupis…** a vyberte
popisek. Stejné SSID samo o sobě nic nepřiřadí. Při výměně vazby zůstane dosavadní soupis uložený bez přiřazení.
