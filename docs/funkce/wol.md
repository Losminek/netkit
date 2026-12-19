# Funkce: Wake-on-LAN

**Stav:** specifikace pro M0 + M1a (první svislý řez). Náhrada aplikace Wake-on-LAN.

## 1. Co umí

- Seznam uložených zařízení: název, MAC, cílová adresa, UDP port, volitelně IP/hostname
  pro kontrolu probuzení, poznámka.
- Odeslání magic packetu jedním klepnutím; zpětná vazba (odesláno / chyba / zařízení odpovídá).
- Automatická broadcast adresa podle aktuální sítě telefonu (IP + prefix → `x.y.z.255`),
  ruční přepis, nebo limited broadcast `255.255.255.255`.
- Volitelné opakování (např. 3× po 250 ms) a kontrola probuzení (ping nebo TCP probe po N s).
- Přidání, úprava, smazání, řazení; export a import seznamu do JSON (bez tajemství)
  a import/export CSV ve formátu aplikace Wake On Lan (Mike Webb).

Zástupce na plochu, widget a napojení na LAN skener přibyly v zadání 36 (§ 7 níže); SecureOn heslo
(4/6 B za paketem) v zadání 39 (§ SecureOn níže). Mimo rozsah: WoL přes internet s port-forwardem (jde pokrýt tím, že
cíl může být hostname/veřejná IP a port; dokumentace ovšem nic o veřejných adresách neobsahuje).

## 2. Technické detaily

- **Magic packet** = 6× `0xFF` + 16× opakovaný 6bajtový MAC = **102 B**. Čistá funkce v `commonMain`
  s testy.
- **MAC parser** přijímá `AA:BB:CC:DD:EE:FF`, `AA-BB-…`, `AABB.CCDD.EEFF` a `AABBCCDDEEFF`
  (bez rozlišení velikosti písmen), odmítá nesprávnou délku, nehexadecimální znaky
  a víceznakové oddělovače. Multicast/broadcast MAC jako cíl odmítnout (varování).
- **Port:** výchozí UDP 9 (alternativně 7). Povolit 1–65535.
- **Odeslání (Android):** UDP socket je vázaný na vybranou síť přes `Network.bindSocket`. Výchozí
  cesta včetně DNS je Wi-Fi mimo VPN. Výjimku pro vlastní cíl popisuje oddíl [WoL přes VPN](#wol-přes-vpn-d38).
- **Broadcast adresa:** z `LinkProperties` (IP + prefix). Výpočet v `commonMain`, vstup je
  `(ip, prefix)`, výstup adresa; test na `/24`, `/16`, `/25`, `/30`, `/31`, `/32`.
- Oprávnění: `INTERNET`, `ACCESS_WIFI_STATE`. `CHANGE_WIFI_MULTICAST_STATE` WoL nepotřebuje
  (odesílání, ne příjem). Další nepřidávat.
- Android nepotřebuje `ACCESS_FINE_LOCATION` pro zjištění IP/prefixu z `LinkProperties`
  (ověřit; SSID ne).

### WoL přes VPN (D38)

Na Androidu lze u **vlastního cíle** zapnout **Povolit VPN**. Automatický i omezený broadcast a všechna zařízení
s vypnutou volbou používají výhradně Wi-Fi mimo VPN, včetně DNS. U zařízení s povolenou VPN platí:

| Vlastní cíl po případném překladu | Výsledek |
|---|---|
| IPv4 patří do aktuální podsítě Wi-Fi, včetně jejího broadcastu | Přes Wi-Fi i při připojené VPN |
| Ostatní IPv4, včetně situace bez Wi-Fi | Přes aktivní VPN aplikace, i nad mobilními daty |
| Cíl mimo Wi-Fi a VPN není aktivní | VPN není připojená |
| VPN má trasy a cíl nemá použitelnou trasu | VPN nemá trasu k cíli |

Jméno cíle překládá DNS aktivní VPN, při její absenci DNS Wi-Fi. Výsledek překladu určuje cestu a zůstává stejný pro celou
sérii. Předkontrola a kontrola probuzení používají síť paketu. Při zániku sítě se série zastaví. Karta i oba widgety
uvádějí použitou cestu. Odeslání znamená předání paketu systému, odpověď sondy potvrzuje dosažitelnost zařízení v okamžiku kontroly.

Automatický broadcast lokální Wi-Fi tunelem neprojde. Pro vzdálenou podsíť zadejte její směrovaný broadcast,
který musí vzdálený router povolit, nebo IPv4 vypnutého stroje se statickým ARP na routeru.
Překrývající se podsíť jiné Wi-Fi má před tunelem přednost. [Bezpečnostní dopad](../bezpecnost.md#schválená-politika-vpn).

JSON i konfigurační záloha uchovávají `allowVpn: true`. Vypnutá volba se vynechá a chybějící pole znamená vypnuto.
Import před potvrzením ukáže počet příchozích zařízení s povolenou VPN. CSV volbu ztrácí.
Přepnutí zachová vazbu hesla SecureOn, ale zruší rozběhnutou sérii widgetu.

## 3. Datový model

```text
WolDevice(id, name, mac, targetMode: AUTO_BROADCAST | LIMITED_BROADCAST | CUSTOM, customTarget?,
          port = 9, probeHost?, probePort?, note?, createdAt, updatedAt, allowVpn = false)
```

Perzistence viz [architektura.md](../architektura.md) §5; zařízení nejsou tajná, ale patří
mezi osobní údaje sítě (MAC), proto platí `allowBackup=false`.

## 4. UI

- Seznam karet: název, MAC (zkráceně), stav posledního odeslání, tlačítko „Probudit“.
- Přidat/upravit: pole s validací MAC v reálném čase, přepínač cíle (auto / limited / vlastní),
  port, volitelná kontrola probuzení.
- Chyby lidsky: „Telefon není připojen k Wi-Fi“, „Neplatné MAC“, „Odeslání selhalo: <důvod>“.

## 5. Kritéria funkce (podklad pro AC v promptech)

- Magic packet pro známý MAC je přesně 102 B se správným obsahem (unit test).
- Parser přijme čtyři formáty a odmítne neplatné vstupy (unit test, tabulka případů).
- Broadcast adresa pro vzorové (ip, prefix) odpovídá referenčním hodnotám (unit test).
- Odeslání na `10.0.2.2:9` z emulátoru zachytí UDP listener na hostu s 102 B a správným MAC.
- Zařízení přežije restart aplikace.
- **Fyzický test (správce):** zapnutý stroj s WoL v BIOSu a OS se vypne, aplikace jej probudí;
  ověřit i s aktivními mobilními daty (paket jde přes Wi-Fi).

## 6. Doplnění D-4 (2026-10-26, čeká runtime a fyzický test)

Schéma2 přidává repeatCount (výchozí3, rozsah1–10), repeatIntervalMs (250,
50–2000), probeEnabled (false) a probeDelaySeconds (20,1–120). Čtení schématu1
přidá tyto výchozí hodnoty, ostatní data zachová; další zápis/export je schema2.
Staré uložené probeHost/probePort samy kontrolu nezapínají.

Jedna operace vybere síť jednou a všechny pakety i pozdější DNS/TCP/ICMP
kontrola použijí stejnou Network. Žádný fallback. TCP OPEN i RST potvrzují,
že zařízení odpovídá; timeout sám neznamená vypnuté zařízení. Zákaz ICMP, ztráta sítě nebo
chyba resolveru mají stav kontrola nedostupná, nikoli vypnuté zařízení.
Kontrola je zrušitelná; zrušení po odeslání nemění odeslané pakety na chybu.

Pořadí je uložené jako pořadí seznamu; řazení podle názvu a ruční nahoru/dolů
jsou persistované operace. Editace zařízení zachovává jeho pozici.
SAF JSON import validuje celý soubor (UTF-8, schema1/2, jedinečná ID, všechny
položky, limit1MiB), potom ukáže náhled přidávaných/přepisovaných zařízení. Až potvrzení
uloží atomicky celý výsledek; odmítnutí nic nemění. Export generuje snapshot
při návratu ze SAF, limit platí také pro výsledek sloučení. Při chybě exportu
se aplikace pokusí odstranit neúplný dokument; provider může odstranění odmítnout.

Testy: WolRevisionTest (migrace, import/limit, merge, opakování/probe cancellation),
DeviceSerializerTest a dosavadní controller testy. Skutečné výsledky viz report06.

### Import z cizího souboru (R4, 2026-10-26)

Import má vlastní striktní validaci bez výjimky pro starší data: název nejvýše
100 znaků, poznámka 1000, cílový host a probeHost 253 (i neaktivní pole), ID
`[A-Za-z0-9._-]{1,64}`, createdAt/updatedAt nezáporné. Validace rozsahů a adres
zůstává. Čtení vlastního staršího úložiště dál toleruje původní delší název či
poznámku; export takového záznamu jej nemění, nový import jej ale odmítne.
Názvy/cíle/poznámky na kartě mají omezený počet řádků s výpustkou.

Jediný úvodní UTF-8 BOM je povolen. UI rozlišuje velikost, kódování, formát,
schéma, neznámé pole, duplicitní ID a neplatný záznam. Dvě různá ID se stejnou
MAC zůstanou povolena s upozorněním v náhledu (normalizované formáty MAC).
Žádný záznam se potichu nezahodí. `WolImportLimitsTest` zahrnuje i 900kB legacy
název, meze a obejití přes nepoužívané cílové pole; výsledky viz report08.


### Dokončení interakcí po revizi07 (LW3–5/8/9/14)

Před odesláním proběhne jediná kontrola odpovědi s limitem1,5s na již vybrané
síti. Pokud zařízení odpoví, UI výslovně uvede, že odpovídalo **před odesláním**;
požadované WoL pakety se přesto odešlou. Jinak po odeslání začne samostatná
zrušitelná kontrola: opakuje pokus přibližně po2s (plus trvání sondy), do celkového
deadlinu. `probeDelaySeconds` zůstává názvem pole schema2 pro kompatibilitu,
ale nově znamená **dobu ověřování**, ne prodlevu jediné kontroly; výchozí20s,
rozsah1–120s. Jednotlivý pokus se vejde do zbývajícího deadlinu (nejvýše5s).
Monotónní čas dodává Android `SystemClock.elapsedRealtime`, testy virtuální hodiny.

`probingDeviceId` je oddělený od `sendingDeviceId`: během kontroly lze přidat,
upravit, smazat či řadit zařízení. Karta ukazuje „Kontroluji…“ a zrušení kontroly.
Nové probouzení zruší předchozí kontrolu. Probe používá neměnný snapshot zařízení
(a vybrané sítě); změna/smazání či přepsání záznamu kontrolu zneplatní. Pozdní
výsledek se nemůže připsat změněnému záznamu ani obnovit smazanou kartu.
Odeslané pakety zůstávají odeslanými i při zrušení následné kontroly. Text chybějící
odpovědi připomíná, že zařízení může být zapnuté; nedostupnost sond není odpověď.

Řazení názvů na Androidu používá injektovaný `Collator(cs)` s nerozlišováním
velikosti písmen a kanonickou normalizací; shodu rozhodne ID. Ruční přesun
nahoru/dolů se nadále ukládá. JVM test se skutečným `Collator` zahrnuje českou
abecedu včetně „ch“, diakritiky a kombinované podoby znaku; společný test ověřuje
použití komparátoru, shody a platné/neplatné ruční přesuny.

Náhled importu je posuvný a obsahuje název, MAC, režim/cíl, port, případnou kontrolu
a jméno přepisovaného záznamu. Vlastní cíle mimo RFC1918 a dosud nepřeložená DNS
jména mají upozornění; náhled kvůli tomu neprovádí DNS dotaz ani síťovou sondu.
Duplicitní MAC pod různými ID zůstává upozorněním, nikoli tichým zahozením.

Přenos má tlačítko Zrušit, které ruší coroutine a stávající stream/`CancellationSignal`.
Zrušený import se nepřijme, u exportu se aplikace pokusí odstranit neúplný dokument.
Provider může odmítnout úklid nebo opožděně dokončit vlastní operaci, proto nelze
zaručit jeho chování. Zprávu lze skrýt a začátek nového přenosu ji vyčistí.
Odmítnutí importu kvůli rozepsanému formuláři/odesílání má vlastní důvod; systémový
picker bez dostupné Activity je zachycen s lokalizovanou hláškou.

Checkbox kontroly a jeho popisek tvoří jednu přepínací oblast s rolí Checkbox,
nejméně48dp. Seznam i formulář mají `contentPadding` a společné `Spacing`.
Accessibility resource ID v dialozích jsou zapnutá jen v debug buildu.

Testy: `WakeProbePolicyTest`, `WolInteractionRevisionTest`, aktualizované scénáře
`WolRevisionTest`, `WolNameOrderTest` a dosavadní `BoundedStreamIoTest`.
Výsledky buildů/runtime a SHA dokládá report08, tato specifikace není PASS.
Zdroje ověřené2026-10-26:
[Collator](https://developer.android.com/reference/java/text/Collator),
[SystemClock.elapsedRealtime](https://developer.android.com/reference/android/os/SystemClock#elapsedRealtime()),
[Compose checkbox semantics](https://developer.android.com/develop/ui/compose/accessibility/api-defaults),
[ActivityNotFoundException](https://developer.android.com/reference/android/content/ActivityNotFoundException).


### Import CSV (Wake On Lan, Mike Webb)

`decodeWolImportAny(bytes, now)` rozpozná JSON podle prvního nebílého znaku `{`;
ostatní vstup zpracuje jako CSV. CSV podporuje UTF-8 s volitelným BOM, LF/CRLF,
uvozovky, zdvojené uvozovky i čárky a nové řádky uvnitř polí. Limit je 1 MiB,
500 datových záznamů včetně skupin (bez hlavičky) a 1000 znaků na dekódované pole.
Sloupce se hledají podle hlavičky; další sloupce se ignorují, krátké řádky mají
chybějící pole prázdná. Neplatná syntaxe či chybějící povinný sloupec odmítne celý soubor.

| CSV | NetKit |
|---|---|
| `machine_id` | Číslice → stabilní ID `webb-<id>` (nejvýše 59 číslic) |
| `machine_name`, `machine_mac` | Oříznutý název do 100 znaků, MAC normalizovaná stávajícím parserem |
| `machine_broadcastip`, `machine_port` | Vlastní IPv4 cíl (`CUSTOM`), UDP port 1–65535 |
| `machine_ping_port`, `machine_ip` | −1/0 vypne kontrolu; platná IPv4 zařízení se uloží jako host kontroly i tak (export ji vrátí). 1–65535 zapne TCP kontrolu na platné IPv4 zařízení |
| `group_id`, `group_name` | Skupinový řádek má prázdné `machine_id`; poznámka `Skupina: <oříznutý název>`, bez skupiny `null` |
| `machine_sort` | Číselné pořadí; jinak index datového záznamu od nuly, shody zachovají pořadí souboru |
| `secure_on` | Nepřenáší se; vrací se pouze počet zařízení s neprázdnou hodnotou |

Časy vytvoření i úpravy se nastaví na okamžik importu. Barva, SSID a pořadí skupin
se ignorují. Opakovaný import aktualizuje shodná ID přes stávající `mergeWolDevices`;
pozice již uložených zařízení při sloučení zůstávají zachované.

Neplatné zařízení se vrací v `skipped` jako název a důvod enum, ostatní zařízení lze
importovat. Duplicitní ID v CSV přeskočí pozdější jinak platný záznam. Příliš dlouhá
výsledná poznámka se také hlásí jako přeskočený záznam. Bez jediného platného zařízení
import skončí `INVALID_DEVICE`. Výsledný seznam prochází `validateImportedDevices`.

**SecureOn NetKit nepodporuje.** Heslo se nedává do modelu, úložiště, logu ani výjimky.
`secureOnDropped` počítá všechny řádky zařízení s neprázdným heslem, včetně přeskočených.
Náhled má `skippedCount` a `secureOnDropped`; CS/EN texty jsou připravené v
`wol_import_csv.xml`. Jejich zobrazení a MIME typy pickeru doplní Claude při integraci
souběžné úpravy obrazovky. CSV import tedy zatím není ověřený uživatelský tok v UI.

### Export CSV (Wake On Lan, Mike Webb)

`encodeWolCsvExport(devices, groupOf, defaultGroup)` vrací UTF-8 bez BOM, s LF
za každým záznamem. Všechna pole včetně hlavičky jsou v uvozovkách; vnitřní uvozovky
se zdvojují, čárky i nové řádky zůstávají uvnitř pole. Hlavička má přesně 14 sloupců
v pořadí původního exportu Webb.

`wolGroupFromNote(note, prefix)` rozpozná přesný lokalizovaný prefix na začátku
poznámky (např. `Skupina:` nebo `Group:`), ořízne mezery kolem názvu skupiny
a pro prázdný název či cizí poznámku vrátí `null`. Volající předá výsledek přes
`groupOf`; chybějící či prázdná skupina použije `defaultGroup`. Skupiny mají ID
a pořadí od nuly podle prvního výskytu. Každý skupinový řádek má 12 polí:
sedm prázdných, ID, název, pořadí a dvě prázdná. Hned pod ním následují jeho zařízení.

| NetKit | CSV |
|---|---|
| `id` | Číselný suffix `webb-<n>` se zachová; ostatní ID dostanou nejnižší volné číslo od nuly. Původní čísla se rezervují předem; číselné aliasy jako `00`/`0` dostanou při kolizi nové ID. |
| `name`, `mac`, `port` | `machine_name`, MAC velkými písmeny s `:`, `machine_port` |
| `CUSTOM` / ostatní režimy | `machine_broadcastip` = `customTarget` / `255.255.255.255` |
| Pořadí ve vstupním seznamu | `machine_sort` od nuly, nezávisle na seskupení řádků |
| Skupina | `group_id`; `group_name` a `group_sort` jsou v řádku zařízení prázdné |
| `probeHost` | `machine_ip`, nebo prázdné pole |
| `probeEnabled` a `probePort` | `machine_ping_port` = port při zapnuté kontrole s portem, jinak `-1` |
| Konstanty | `machine_colour` = `#33B5E5`; `secure_on` a `machine_ping_ssid` vždy prázdné |

Poznámka se nepřenáší, pouze skupina odvozená z ní. CSV vynechá také počet
a interval opakování, dobu kontroly, automatický výpočet broadcastu a volbu Povolit VPN.
Zapnutá ICMP kontrola bez portu se převede na vypnutou kontrolu. Zpětný import
nastaví výchozí opakování/zpoždění, nové časy, cíl `CUSTOM` a skupinu jako poznámku;
nové řádky v názvech převede na mezery a při vypnuté kontrole zahodí její host/port.
Pro úplnou zálohu nastavení slouží JSON.

Zpětný CSV import má nadále své limity (včetně 500 zařízení **a skupin dohromady**)
a přijímá jen IPv4 cíle a IPv4 hosty aktivní TCP kontroly. Export adresy opisuje,
neprovádí DNS překlad; hostname proto stávající CSV import odmítne. Prázdný seznam
vytvoří pouze hlavičku, kterou import odmítne pro absenci zařízení.
Napojení exportu do menu doplní Claude. Import výsledného souboru v aplikaci
Wake On Lan na fyzickém telefonu musí ověřit správce; samotný round-trip v NetKitu
kompatibilitu s aplikací Webb nedokazuje.

## SecureOn (zadání 39, 2026-12-01)

- Volitelné heslo karty za magic packetem: **6 B** zapsaných jako MAC (`11:22:33:44:55:66`,
  i s `-`) nebo **4 B** jako IPv4 (`192.0.2.1`); paket má pak **108 B**, resp. 106 B
  (`parseSecureOn`, `secureOnMagicPacket` v `commonMain`; původní `magicPacket` 102 B beze změny,
  i kvůli Swift exportu).
- Heslo **není v `WolDevice`**: drží ho `WolSecureOnStore` (Android: `AndroidWolSecureOnStore`
  nad `AndroidSecretStore`, jmenný prostor `wol`, AES-GCM, Keystore). Proto ho JSON ani Webb CSV
  export nikdy neobsahuje a import JSON s polem `secureOn` skončí jako neznámé pole. CSV import
  sloupec `secure_on` dál zahazuje a počet ukáže (stávající `secureOnDropped`).
- **Vazba na zařízení (revize 39/1):** záznam trezoru nese heslo a `secureOnBinding` zařízení
  (normalizovaná MAC, režim cíle, vlastní cíl, port). Heslo se při odeslání použije jen při shodě
  vazby (`secureOnPasswordFor`), takže zařízení nahrazené pod stejným ID cizí MAC/cílem staré heslo
  nedostane. Import, který nahradí zařízení (nebo přidá ID už v trezoru), heslo těchto ID zahodí
  **až po** uložení seznamu. Vlastní úprava MAC/cíle ve formuláři uložené heslo převáže **před**
  uložením seznamu; selže-li pak uložení seznamu, převázání se vrátí (rollback). Formát trezoru je v2
  (v1 existovala jen v nevydané větvi).
- **Fail-closed (revize 39/2):** chráněné zařízení (v trezoru je pro jeho ID záznam, bylo chráněné při
  posledním čtení, nebo trezor nejde přečíst), jehož heslo nejde získat nebo nesedí vazba, se
  **neprobudí**: `SendFailure.SECURE_ON_UNAVAILABLE`, hláška „SecureOn heslo nedostupné — zadejte ho
  znovu“. Formulář u záznamu s cizí vazbou upozorní; nové heslo ho nahradí, uložení bez hesla ho smaže.
- **Revize 39/3:** převázat lze jen heslo, jehož vazba odpovídala konfiguraci zařízení v okamžiku
  otevření editoru (pozůstatek importu se nikdy nepřeváže). Po každém uloženém seznamu se příznaky
  shody přepočítají z trezoru a nového seznamu, i když selže následná úprava trezoru. Zápis trezoru
  + uložení seznamu + případný rollback běží `NonCancellable` s limitem 10 s na krok, takže zrušení
  obrazovky nenechá trezor a seznam v rozporu.
- Formulář: sekce SecureOn s maskovaným polem. U uloženého hesla se hodnota nikdy nenačte
  zpět: prázdné pole = ponechat, nové = nahradit, zaškrtnutí „Odebrat uložené heslo“ = smazat.
  Smazání zařízení heslo odstraní až po úspěšném uložení seznamu (při chybě zůstane osiřelé heslo,
  ne zařízení bez hesla); osiřelé záznamy se ořežou při dalším zápisu.
- Odeslání: `WolController.wake` načte heslo těsně před odesláním. Když šifrované úložiště
  nejde přečíst a zařízení heslo mít může (bylo v seznamu při načtení, nebo úložiště nešlo
  přečíst ani tehdy), odeslání skončí chybou (`SendFailure.IO`) místo paketu bez hesla.
- **Widget a společné odeslání (po sloučení zadání 36):** `sendWolWake` má parametr `secureOn`
  (heslo se zjistí po výběru sítě, před prvním paketem; paket `secureOnMagicPacket`). Aplikace
  (`WolController`) i widget (`runWolWidgetWake` → `secureOnPassword`) používají
  `secureOnPasswordForSend` nad stejným šifrovaným úložištěm: vázané heslo → 108/106 B, cizí vazba →
  `SECURE_ON_UNAVAILABLE` bez paketu (widget ukáže „SecureOn heslo nedostupné“). Widget nezná, která
  zařízení jsou chráněná, proto při nečitelném úložišti blokuje vždy. Identita widgetu `wolDeviceKey`
  (ID + MAC + čas vytvoření) a vazba hesla (MAC + cíl + port) se doplňují: import se stejným ID a jinou
  MAC/časem widget odmítne jako jiné zařízení, změnu cíle/portu bez převázání zablokuje vazba hesla.
- **Revize 39/4:** `WolDevice.secureOnRequired` (netajný trvalý příznak v seznamu zařízení i v JSON
  exportu/importu) říká, že zařízení heslo vyžaduje — nezávisle na tom, zda ho úložiště právě vydá. Nastaví
  ho zadané heslo, zruší jen úmyslné „Odebrat uložené heslo“. Aplikace i widget s ním blokují i tehdy,
  když záznam z čitelného úložiště zmizí. Nečitelné úložiště se novým heslem přepíše jen tehdy, když
  žádné jiné zařízení heslo nevyžaduje (jinak chyba uložení, nic se tiše neztratí). Widget si při
  odesílání drží otisk konfigurace (`wolDeviceBindingKey`, hash MAC/cíle/portu); změna cíle/portu během
  série (synchronizace widgetu) zruší rezervaci, zvýší revizi a další zápis paketu guard odmítne.
- Ověření: `commonTest` `WolSecureOnTest` (108/106 B, parser, trezor, export/import bez hesla,
  controller), loopback listener `tools/testsrv/wol_listener.py --secureon <hex> --count 1`
  ověří 108 B a heslo netiskne; emulátorová fáze `wol-secureon`.

## 7. Widget, pinned zkratka a WoL z LAN skeneru (zadání 36, 2026-12-01)

**Use-case.** `sendWolWake` (`shared/.../wol/WolWake.kt`) vybírá síť a cíl paketu
(auto broadcast / ruční cíl / `255.255.255.255`), opakování a odeslání; bez kontroly probuzení
a bez UI stavu. `WolController.wake` ho volá a předkontrolu „už odpovídá“ provádí v háčku
`beforeSend` na stejném místě jako dřív (stávající testy beze změny očekávání).

**Widget (Jetpack Glance 1.2.0).** Po umístění na plochu se otevře výběr zařízení
(`WolWidgetConfigActivity`). Widget ukazuje název, tlačítko „Probudit“ a stav: „Připraveno“,
„Odesílám…“, „Odesláno HH:MM“, „Není Wi-Fi“, „Nelze určit broadcast“, „Odeslání selhalo“,
„Zařízení smazáno, klepněte pro výběr“ (bez tlačítka). MAC na plochu nejde. Klepnutí na název otevře
WoL záložku se zvýrazněným zařízením; u smazaného nebo nenastaveného widgetu výběr zařízení.
Odeslání běží v receiveru Glance se společným limitem 8 s od klepnutí (včetně načtení a zápisu stavu);
tlačítko nese v data URI vlastního `PendingIntent`u ID widgetu, klíč zařízení a revizi vykreslení, takže dvojí klepnutí pošle jednu sérii a tlačítko
vykreslené pro jiné zařízení se odmítne; po změně výběru během odesílání se série zastaví. Opakování se zkrátí na rozpětí nejvýš 4 s
(`wolWidgetRepeatCount`, např. 10× po 2 s → 3×). Kontrola probuzení se ve widgetu nedělá.
Bez periodické aktualizace; přejmenování a smazání zařízení v aplikaci widget překreslí.

**Pinned zkratka.** Menu ⋮ na kartě zařízení → „Přidat na plochu“ (jen když spouštěč umí připnout).
Zkratka otevře WoL záložku se zvýrazněným zařízením, paket nepošle. Zkratka, widget i cíl navigace nesou
neprůhledný klíč zařízení (ID + MAC + čas vytvoření), ne ID. Smazání nebo nahrazení zařízení (stejné ID,
jiná MAC/čas, např. CSV import) zkratku zakáže s hláškou, přejmenování změní popisek.

**Z LAN skeneru.** V detailu zařízení je „Probudit: <název>“ pro uložené WoL zařízení s `probeHost`
rovným adrese hosta. Jen když žádné nemá přesnou adresu, rozhodují názvy hosta (NetBIOS/mDNS/PTR, bez
ohledu na velikost písmen a příponu `.local`) — jsou ze sítě a nesmí přebít adresu. Více kandidátů =
tlačítko pro každého s názvem skutečného cíle. Jinak „Přidat do WoL“ otevře formulář s názvem, IP v poli kontroly probuzení
a MAC z NetBIOS, pokud ji host poslal. **MAC z NetBIOS:** NBSTAT odpověď nese ve statistice 6B
UNIT_ID; Windows tam dává MAC adaptéru, Samba obvykle nuly. Nenulová unicast hodnota se nabídne,
uživatel ji potvrdí uložením formuláře. Jinak se MAC zadává ručně: Android 10+ aplikacím nedovolí
číst ARP tabulku ([změny soukromí Androidu 10](https://developer.android.com/about/versions/10/privacy/changes)).

Bezpečnost a exportované komponenty: [bezpecnost.md § Zkratky, dlaždice a WoL widget](../bezpecnost.md).
