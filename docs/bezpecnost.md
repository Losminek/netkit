# NetKit — bezpečnost a oprávnění

**Stav 2026-10-25:** výchozí model. Každá změna oprávnění nebo způsobu ukládání tajemství se
zapisuje sem (se zdrojem a datem). Aplikace nemá server, účty ani telemetrii.

## 1. Model hrozeb (stručně)

| Hrozba | Dopad | Opatření |
|---|---|---|
| Ztráta/odcizení telefonu | únik SSH klíčů a hesel | klíče a hesla jen v šifrovaném úložišti vázaném na Keystore; zamčený telefon a volitelný zámek SSH podle zadání 50 |
| Škodlivá aplikace na telefonu | čtení dat NetKitu | `allowBackup=false`, data v soukromém úložišti aplikace, žádné exportované komponenty bez důvodu, žádné světově čitelné soubory |
| MITM při SSH | únik přihlášení | ověření host key (TOFU, tvrdé varování při změně), moderní algoritmy |
| Zneužití skeneru | právní a etické riziko | výchozí jen vlastní podsíť, potvrzení pro cizí rozsahy, žádný brute force/exploit/flood |
| Únik při ladění | tajemství v logu | žádné logování hesel, klíčů, příkazů a obsahu terminálu; release bez ladicích logů |
| Kompromitovaná závislost | zadní vrátka | permisivní licence, malé množství závislostí, verifikace závislostí Gradle, review změn lockfile/verification metadat |
| Únik podpisového klíče | zfalšované APK | klíč vlastní správce mimo repo; v repu žádný `.jks`; debug a release podpis oddělený |

## 2. Oprávnění podle funkce

Přidává se až s funkcí, která ji potřebuje. Sloupec „Stav“ je skutečný stav manifestu;
vyplňuje implementátor.

| Oprávnění | Funkce | Proč | Stav |
|---|---|---|---|
| `INTERNET` | WoL, LAN, SSH, rychlostní test, Přehled | UDP magic packet, síťové sondy, DNS, SSH a uživatelem vyžádaný Telnet; M2: HTTPS/WSS rychlostního testu; M4: veřejná IP (HTTPS na `1.1.1.1`) a poskytovatel (DNS TXT); F3: kontrola aktualizací (HTTPS GET `latest.json` z webu projektu), žádné nové oprávnění | M1: přidáno |
| `ACCESS_WIFI_STATE` | Wi-Fi analyzér | stav a výsledky `WifiManager`; WoL samotný jej nepotřebuje | M1c: přidáno |
| `ACCESS_NETWORK_STATE` | WoL, LAN, Wi-Fi | výběr `Network` a čtení `LinkProperties` pro směrování DNS a vázaných soketů | M1: přidáno |
| `cz.netkit.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` | interní AndroidX ochrana | vlastní `signature` oprávnění pro neexportované dynamické receivery na API 29–32 | M1a: vráceno po schválení správce v revizi 02 |
| `CHANGE_WIFI_STATE` | Wi-Fi | uživatelem vyžádané `startScan` | M1c: přidáno |
| `ACCESS_FINE_LOCATION` | Wi-Fi | `startScan` a výsledky skenu vyžadují přesnou polohu i na nových API; runtime žádost až po akci uživatele. Od D31 i podmínka „Detailu buňky“ (`requestCellInfoUpdate`), viz § Detail buňky | M1c: přidáno; zadání 53: nové použití, žádné nové oprávnění |
| `ACCESS_COARSE_LOCATION` | Wi-Fi | na Androidu 12+ se žádá společně s FINE; pouze přibližná poloha scan nepovolí | M1c: přidáno |
| `NEARBY_WIFI_DEVICES` | Wi-Fi | použité scan API potřebuje FINE, toto oprávnění jej nenahrazuje | nepřidáno |
| `CHANGE_WIFI_MULTICAST_STATE` | LAN → Sousedé | Povoluje příjem při ručním hledání na Wi-Fi. `MulticastLock` se drží po dobu hledání (max. 10 s). Dokončení, chyba i zrušení uvolní zámek a oba sockety. | D37, přidáno. Úroveň ochrany `normal`. [Android, ověřeno 2026-12-18](https://developer.android.com/reference/android/Manifest.permission#CHANGE_WIFI_MULTICAST_STATE) |
| `READ_PHONE_STATE` | Přehled: mobilní síť | obě SIM (`getActiveSubscriptionInfoList`), typ sítě (`getDataNetworkType`, `getVoiceNetworkType`) a změna datové SIM; runtime dialog až z karty mobilní sítě (rozhodnutí O-4), viz § Mobilní síť; od D31 i podmínka „Detailu buňky“ | M4: přidáno; zadání 53: nové použití |
| `USE_BIOMETRIC` | Zámek SSH | systémové ověření uživatele, normální oprávnění bez runtime žádosti. Kompatibilní `USE_FINGERPRINT` z AndroidX odstraňuje manifest aplikace od API 29. | zadání 50: přidáno |
| `READ_BASIC_PHONE_STATE` | Přehled: mobilní síť | API 33+, `normal` bez dialogu: jen `getDataNetworkType`/`getVoiceNetworkType` u datové SIM bez `READ_PHONE_STATE` | M4: přidáno |
| `FOREGROUND_SERVICE` | SSH (i SFTP), Telnet a USB konzole na pozadí | vlastní služba `SshSessionService` (D30) pro všechny terminálové relace; dříve odebrané z WorkManageru (zadání 36), viz § SSH na pozadí a § Telnet a USB konzole | zadání 42/44: přidáno |
| `FOREGROUND_SERVICE_SPECIAL_USE` | interaktivní terminál (SSH, Telnet, USB) | typ služby `specialUse` s `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` (Android 14+ vyžaduje oprávnění k typu), viz § SSH na pozadí | zadání 42/44: přidáno |
| `POST_NOTIFICATIONS` | oznámení relací | trvalé oznámení služby s „Odpojit vše“ (API 33+ runtime); dotaz až při prvním připojení, při odmítnutí platí limit 5 min | zadání 42/44: přidáno |

Nikdy nepřidávat (`READ_PHONE_STATE` je od M4 výjimka podle rozhodnutí O-4, viz § Mobilní síť): `READ_PHONE_NUMBERS`, `READ_PRIVILEGED_PHONE_STATE`, `READ_CONTACTS`, `QUERY_ALL_PACKAGES`, `MANAGE_EXTERNAL_STORAGE`,
`ACCESS_BACKGROUND_LOCATION`, `REQUEST_INSTALL_PACKAGES`, `RECORD_AUDIO`, kamera, SMS.

Ověření API 2026-10-25: [`ConnectivityManager`](https://developer.android.com/reference/android/net/ConnectivityManager)
vyžaduje `ACCESS_NETWORK_STATE` pro `getNetworkCapabilities`, `getLinkProperties` i výčet sítí.
WoL nečte SSID/BSSID ani výsledky skenování a nepotřebuje oprávnění k poloze.
[`Network.bindSocket(DatagramSocket)`](https://developer.android.com/reference/android/net/Network#bindSocket(java.net.DatagramSocket))
váže nepřipojený soket na vybranou síť. Snapshot IP/prefixu i soket používají tutéž
`Network`; DNS vlastního hostname rovněž běží přes ni. Chybějící nebo ztracená Wi-Fi
znamená chybu, bez fallbacku na mobilní síť. Timeout zahrnuje DNS i odeslání, zrušení
ruší DNS požadavek a uzavírá soket. Test emulátoru neprokazuje směrování na fyzickém telefonu.

## 3. Konfigurace aplikace

- `android:allowBackup="false"`, `android:dataExtractionRules` vylučuje všechna data;
  `fullBackupContent` neposkytuje nic.
- `android:usesCleartextTraffic="false"` a `networkSecurityConfig` bez výjimek. (SSH, WoL, ping
  a TCP sondy nejsou HTTP a tuto politiku neovlivňují. LibreSpeed a NDT7 používají
  HTTPS/WSS. iperf3 používá přímo TCP, viz § Rychlostní test.) Nešifrované HTTP, které aplikace sama dělá,
  je stažení UPnP popisu zařízení (viz výjimka níže) a výslovně spuštěná diagnostika Web/TLS
  (viz § Ruční diagnostika); konfigurace se kvůli nim **nemění**.

### Ruční diagnostika DNS, Web/TLS a RDAP

Při zadání IP serveru jde dotaz přímo na něj po trase zvolené pro tuto adresu,
nešifrovaně na port 53. Cílový resolver a ostatní účastníci s přístupem k provozu
mohou číst jméno i typ dotazu. Tento režim nepoužívá soukromé DNS systému. NetKit váže
UDP i případný následný TCP socket na tutéž síť. Server zůstává ve stavu obrazovky,
do historie jde pouze dotazovaný cíl. Ručně exportovaný výsledek označuje použitý server.

Při prázdném poli Server systémový resolver dostane jméno a typ na aktivní síti. Samostatné tlačítko s upozorněním
povoluje jeden dodatečný dotaz na podkladové Wi-Fi, kde může jméno uniknout mimo VPN.
DNS parser přijímá nejvýše 65 535 B, 64 otázek a 128 záznamů, u jmen nejvýše 32 skoků.

Web/TLS používá DNS a socket vybrané aktivní sítě bez proxy. Přijímá jen HTTP(S) URL
bez přihlašovacích údajů a fragmentu. Před prvním spojením s hostem vybere z DNS odpovědi
pouze veřejné adresy, pokud jsou k dispozici. Selhání veřejného spojení tak nemůže poslat
zadanou cestu na router. Když jméno vrátí jen neveřejné adresy, sonda ukáže jméno a jednu
IP k potvrzení. Po souhlasu znovu ověří DNS a použije jen schválenou adresu. Změna IP
vyžádá nové rozhodnutí. Výslovně zadaný místní IP literál mimo fake-IP trasu lze měřit přímo.

Pro NAT64 se veřejnost trasy určuje podle vložené IPv4. Sonda zná `64:ff9b::/96` a od
Android API 30 také překladový prefix vybrané sítě. Na API 29 systém vlastní prefix
nezpřístupňuje. Před spojením přes `198.18.0.0/15` (fake-IP) sonda vyžádá souhlas
a upozorní, že skutečný cíl za proxy nelze ověřit. Další krok na témž hostu smí znovu
použít přesnou místní nebo fake-IP adresu předchozího spojení. Pokud při přesměrování
na jiné jméno vrátí DNS pouze fake-IP adresy, sonda vyžádá nový souhlas i pro shodnou IP.
Ostatní přesměrování na jiný host vyžadují výhradně veřejné adresy. Kontrola trasy
se provádí i při změně schématu a opakování přes GET.
HTTP i HTTPS dostanou pouze povolené adresy, hostname zůstává pro Host, SNI a ověření
certifikátu. Každý dokončený krok ukáže IP použitého spojení.

Sonda sleduje nejvýše pět přesměrování. Port smí zůstat stejný nebo přejít na 80 či 443.
Po první změně originu (schéma, host nebo port) používá sonda už jen HEAD. Pokud dostane
405/501, vysvětlí vynechání GET. V tomto případě i při blokaci cíle lze URL předvyplnit
pro nové měření. Odeslání vyžaduje samostatné klepnutí na Spustit.

Každý kontaktovaný server vidí identifikátor `NetKit/<verze>` a požadovanou cestu včetně
parametrů, které mohou obsahovat citlivé údaje. HTTP používá vyhrazenou sondu HTTP/1.x
přes socket s limitem hlaviček 64 KiB. Nešifrovanou URL vidí i uzly po cestě.
Po hlavičkách klient odpověď zavře, tělo nepoužívá. HTTPS používá platformní důvěru
a kontrolu jména v OkHttp. Selhání se vrátí uživateli bez opakování s jiným trust managerem.

RDAP jde po klepnutí přes HTTPS na rdap.org. Před odesláním se kontroluje veřejný
číselný cíl a nastavení zjišťování veřejné IP. Každé přesměrování znovu kontroluje vypínač
a povolí jen HTTPS na standardním portu známého RIR. Odpověď je omezená na 256 KiB a hloubku
16. U těchto nástrojů se do historie neukládá vstup, certifikáty ani kontakty z registru.
Přehled příjemců je v [evidenci toků](public/data-toky.md#d23).

### Výjimka: UPnP popis zařízení přes ruční HTTP/1.0 (M2, 2026-10-26)

UPnP popis (`LOCATION` z odpovědi SSDP) existuje jen jako nešifrované `http://` na zařízení
v LAN; TLS tam není k dispozici. Místo povolení cleartextu v `networkSecurityConfig` (to by
platilo pro celou aplikaci a každou HTTP knihovnu) jde jediný požadavek ručně psaným
`GET … HTTP/1.0` přes holý `Socket` z `Network.socketFactory` vybrané Wi-Fi. Politika
`cleartextTrafficPermitted="false"` platí pro HTTP knihovny aplikace; tento
socket ji záměrně obchází a je proto omezený takto (kód `UpnpProbe.describe`,
pravidla `upnpDescriptionTarget` / `parseHttpResponseBody` / `parseUpnpDescription` v commonMain):

- jen po dokončeném hledání zařízení v rozsahu `lanDevicesRange` (vlastní podsíť ≤ /24)
  a jen pro hosta, který na hledání odpověděl i poslal odpověď SSDP;
- URL musí být `http`, host literál IPv4 **shodný s odesílatelem** SSDP odpovědi a ve vlastní
  podsíti, bez user-info; DNS se neprovádí, přesměrování se nesleduje, jen status 200;
- connect + odeslání + čtení celkem 2 s, odpověď nejvýše 64 KiB, `Connection: close`
  (bez keep-alive), čtení končí s úplnou odpovědí (Content-Length / poslední chunk),
  nedokončená odpověď po 2 s se zahodí, nejvýše 8 souběžně; žádné cookies, hlavičky s údaji uživatele ani tělo
  požadavku;
- XML bez DTD a entit (deklarace `<!DOCTYPE`/`<!ENTITY` dokument odmítne), jen pět
  předdefinovaných a číselné entity, limit hloubky a počtu tagů, hodnoty sanitizované
  (`sanitizeLanText`, 128 znaků); nic se neukládá na disk ani neloguje;
- `presentationURL` se nikdy neotevírá automaticky ani nezkracuje (nad 512 znaků se zahodí);
  tlačítko „Otevřít v prohlížeči“ (ACTION_VIEW, request pak dělá prohlížeč) je jen pro
  `http(s)` s literálem IPv4 ve vlastní podsíti nebo cestu na adrese popisu.

Riziko, které zůstává: obsah popisu je nedůvěryhodný a nešifrovaný (kdokoli v LAN ho může
podvrhnout); zobrazuje se jen jako text. StrictMode `detectCleartextNetwork` by tento socket
nahlásil — v aplikaci zapnutý není.
- Žádná `exported="true"` komponenta kromě launcher aktivity; nové exportované komponenty
  se zdůvodňují zde.
- Release build: `isMinifyEnabled` a `shrinkResources` zvážit (R8), `debuggable=false`.
- `FLAG_SECURE` na terminálu volitelně (viz [ssh.md](funkce/ssh.md)).

M1a odstraňuje ze sloučeného manifestu nepoužívaný exportovaný
`androidx.profileinstaller.ProfileInstallReceiver`. Interní AndroidX startup provider
zůstává neexportovaný. AndroidX Core deklaruje a používá vlastní
`cz.netkit.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` s úrovní `signature`; jeho
původní odstranění je po revizi 02 a výslovném schválení správce zrušeno. Nejde o
systémové runtime oprávnění ani oprávnění k další funkci telefonu. Chrání kompatibilní
registraci neexportovaných receiverů přes `ContextCompat` na API 29–32.

**Historické AC-007 pro M1a [revidováno, schváleno správcem 2026-10-25]:** sloučený manifest obsahuje
`uses-permission` právě pro `android.permission.INTERNET`,
`android.permission.ACCESS_NETWORK_STATE` a vlastní
`cz.netkit.app.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. Obsahuje právě jednu deklaraci
`permission` stejného vlastního názvu s `protectionLevel="signature"`, žádné další.
`allowBackup="false"`, pravidla extrakce vylučují vše, `usesCleartextTraffic="false"`;
jediná komponenta s `exported="true"` je `MainActivity`; `ProfileInstallReceiver`
zůstává odstraněn. Rozšíření M1b–d přidává výše uvedená Wi-Fi oprávnění na výslovný pokyn implementovat všechny funkce; původní množina M1a se proto na nový APK nevztahuje. Ověření: přesné množiny uses-permission/permission a atributy
sloučeného manifestu, příkaz a výstup v navazujícím reportu.

### Schválená politika VPN

D38 (Android, 2026-12-19) ponechává výchozí odesílání a DNS všech zařízení na Wi-Fi mimo VPN.
U vlastního cíle lze výslovně zapnout **Povolit VPN**. Jméno cíle pak překládá resolver aktivní VPN pro tuto aplikaci,
při její absenci resolver Wi-Fi. Pro celou sérii se použije jediná výsledná IPv4. Cíl v prefixu aktuální Wi-Fi včetně
jejího broadcastu má přednostně přímou cestu přes Wi-Fi. **Cizí Wi-Fi se stejnou podsítí tedy může dostat MAC
i případné čitelné heslo SecureOn.** Na důvěryhodnost sítě se z prefixu usuzovat nedá.

Cíl mimo tuto podsíť vyžaduje aktivní VPN. Pokud systém pro VPN uvádí trasy, musí cíl pokrývat. Chybějící VPN nebo
trasa ukončí pokus před odesláním. VPN může používat mobilní data jako podklad. Pakety, předkontrola a následné
TCP/ICMP ověření jsou vázané na zvolenou síť. Při ztrátě sítě se další paket série neodešle. Stejná pravidla platí
pro oba widgety. Systémová politika blokující přímý provoz mimo VPN může odeslání přes Wi-Fi odmítnout.

Pouze testovací APK pro emulátor deklaruje službu chráněnou `android.permission.BIND_VPN_SERVICE`.
Testovací TUN přijímá provoz balíčku `cz.netkit.app` na `198.51.100.0/24`, čte pakety do paměti
a žádné nepředává dál. Přístup k ovládací službě vyžaduje podpisové oprávnění cílové aplikace.

WoL posílá na zvolený cíl 1–10 stejných paketů, ve výchozím nastavení tři po 250 ms. Paket má 102 B, se SecureOn 106 nebo 108 B. Hláška o odeslání
nepotvrzuje probuzení zařízení. Pro prefix `/31` nebo `/32` se automatický directed broadcast
odmítne; aplikace sama nepřepne na limited broadcast. Ruční cíl a limited broadcast jsou
výslovné volby uživatele. Kontrola probuzení, opakování a SAF import/export jsou doplněny podle D-4; DNS jména sondy i vlastní TCP/ICMP kontrola používají síť zvolenou pro paket.

## 4. Tajemství a úložiště

- SSH hesla a privátní klíče: `SecretStore` (AES-GCM, klíč v Android Keystore, preferovat
  StrongBox, jinak TEE; zobrazit v nastavení, jakou úroveň zařízení dalo). Soubory v
  `noBackupFilesDir`. Klíč v Keystore nesmí být exportovatelný.
- Nešifrované: WoL zařízení, profily bez hesel, nastavení, otisky host key. Jsou to osobní
  údaje sítě; zůstávají v soukromém úložišti aplikace.
- Export dat: JSON bez tajemství, jen na akci uživatele a s varováním, kam se soubor uloží.
- Import privátního klíče: kopírování z vybraného souboru do `SecretStore`; původní soubor
  uživatel maže sám (aplikace jej nemaže).


### Implementace SSH úložiště a důvěry (M1d, 2026-10-25)

`AndroidSecretStore` používá AES-256-GCM s novým náhodným 12bajtovým nonce pro každý
zápis. Keystore alias je `netkit.ssh.aes.v1`. Soubor obsahuje verzi formátu, nonce a
ciphertext s autentizačním tagem; identifikátor položky je AAD. Přesunutí ciphertextu
pod jiné ID nebo změna obsahu proto nesmí projít dešifrováním. Zápisy přes `AtomicFile`
a procesový mutex chrání dokončení zápisu a souběžné vytvoření aliasu. Keystore klíč
se neexportuje; po jeho ztrátě není plaintext recovery ani tichý fallback.

StrongBox se zkusí, pokud zařízení hlásí jeho dostupnost; `StrongBoxUnavailableException`
vede k běžnému Keystore. UI klíčů ukazuje skutečně zjištěnou úroveň StrongBox/hardware/software,
ne pouze požadovanou variantu. Software fallback má nižší ochranu při kompromitaci OS.
Biometrické odemykání ani požadavek uživatelské autentizace Keystore nejsou v tomto řezu.
Hesla/passphrase žijí dočasně v paměti formuláře; nejsou v `savedInstanceState`. Pracovní
byte arrays se tam, kde je aplikace vlastní, nulují, ale nejde o záruku vymazání všech
kopií v JVM, Compose a SSH knihovně.

Import čte pouze explicitně vybraný soubor (limit 256 KiB), dešifruje jej s passphrase
v paměti a uloží normalizovaný privátní OpenSSH klíč pouze šifrovaně přes SecretStore.
Původní importovaný soubor se nemaže. DataStore obsahuje veřejná metadata a reference,
nikoli hesla ani privátní klíče. Export profilů vynechává i reference, serverovou důvěru
a metadata uživatelských klíčů. Názvy, adresy a startovací příkazy jsou nešifrovaná
metadata profilu; do startovacího příkazu nepatří tajemství.

Při ruční změně hostu, portu nebo uživatele profilu s uloženým heslem vyžaduje editor
rozhodnutí, pokud zůstává autentizace heslem, „Zapamatovat“ je zapnuté a nové heslo je prázdné.
Ukáže původní i nový cíl. „Ponechat heslo“ dovolí předat původní heslo novému cíli při připojení.
„Smazat heslo“ uloží profil bez reference a teprve poté odstraní nepoužívané heslo z trezoru.
Pokud se mazání přeruší, lokální reference uložená se změnou profilu umožní úklid při dalším načtení.
„Zrušit“ vrátí uživatele do editoru. Host se porovnává bez ohledu na velikost písmen,
uživatelské jméno přesně. Import má vlastní pravidlo pro odpojení hesla při změně cíle.

Před autentizací se server ověří přes `StrictHostKeyChecking=yes` a vlastní repository.
Neznámý server vyžaduje kontrolu SHA256 otisku uživatelem, pak atomické compare-and-insert
uložení pro přesný endpoint. Změněný veřejný klíč se vždy odmítne, i kdyby callback
vrátil souhlas. Reset důvěry je samostatně potvrzená akce v přehledu ověřených serverů
se zavřením relací a varováním před MITM. Autentizační výzvy obsahují lokálně známý
profil a `uživatel@endpoint`; jméno/výzvy dodané serverem jsou oddělené a nepředstavují
důvěryhodnou identitu. Každá výzva má vlastní náhodné request ID, nezávislé na session ID.
Odpověď UI prochází atomickou bránou přiřazenou tomuto ID: opožděné potvrzení či heslo
z prošlého dialogu nesmí dokončit další výzvu jiné relace ani další kolo téže relace.
JSch logování není zapnuté a výjimky se nevypisují do UI ani logu.

SSH používá systémovou výchozí trasu včetně VPN. DNS běží přes `DnsResolver` s `network=null`,
CancellationSignal a časovým limitem; numerické adresy se parsují bez DNS. Toto chování
se liší od výběru cesty WoL podle zařízení a podsítě (D38). Ověření na emulátoru neprokazuje
VPN směrování na fyzickém telefonu.

Oficiální Android zdroje ověřené 2026-10-25:
[Android Keystore](https://developer.android.com/privacy-and-security/keystore),
[StrongBox nastavení](https://developer.android.com/reference/android/security/keystore/KeyGenParameterSpec.Builder#setIsStrongBoxBacked(boolean)),
[DnsResolver](https://developer.android.com/reference/android/net/DnsResolver),
[InetAddresses](https://developer.android.com/reference/android/net/InetAddresses).

## 5. Politika SSH algoritmů

Implementace M1d používá uzavřené allowlisty `shared/.../ssh/SshModels.kt` (`SshAlgorithms`).
Knihovna nesmí nabídnout další výchozí algoritmus ani při chybě kompatibility serveru:

| Kategorie | Povolené hodnoty, v pořadí preference |
|---|---|
| KEX | `curve25519-sha256`, `curve25519-sha256@libssh.org`, `ecdh-sha2-nistp256`, `ecdh-sha2-nistp384`, `ecdh-sha2-nistp521`, `diffie-hellman-group16-sha512`, `diffie-hellman-group14-sha256` |
| Host key a autentizační signatury | `ssh-ed25519`, `ecdsa-sha2-nistp256`, `ecdsa-sha2-nistp384`, `ecdsa-sha2-nistp521`, `rsa-sha2-512`, `rsa-sha2-256` |
| Šifry oběma směry | `aes256-gcm@openssh.com`, `aes128-gcm@openssh.com`, `chacha20-poly1305@openssh.com`, `aes256-ctr`, `aes128-ctr` |
| MAC oběma směry | `hmac-sha2-512-etm@openssh.com`, `hmac-sha2-256-etm@openssh.com`, `hmac-sha2-512`, `hmac-sha2-256` |
| Komprese | `none` |

Na Androidu lze pro jednotlivý profil zapnout **Povolit slabé algoritmy** (D36).
Za výchozí nabídku se připojí pouze následující položky, v uvedeném pořadí.

| Kategorie | Doplnění nabídky |
|---|---|
| KEX | `diffie-hellman-group14-sha1`, `diffie-hellman-group-exchange-sha1` |
| Podpis serveru i klientského klíče | `ssh-rsa` |
| Šifry v obou směrech | `aes128-cbc`, `aes256-cbc` |
| MAC v obou směrech | `hmac-sha1` |

Výjimka umožní staršímu prvku vyjednat SHA-1 při výměně klíčů nebo podpisu RSA,
šifrování CBC či starší MAC. Každý hop ProxyJump používá vlastní profil.
U připnutého RSA klíče stojí `rsa-sha2-512` a `rsa-sha2-256` vždy před SHA-1.
Ověření identity serveru platí i se zapnutou výjimkou. Group1, DSA, 3DES, RC4, MD5
a nešifrovaný provoz jsou vždy zakázané. Hodnota `none` v tabulce vypíná kompresi.

Po neshodě může aplikace doporučit volbu v profilu daného hopu. Sama ji nezapíná
ani spojení neopakuje. V exportu profilů v2 a konfigurační záloze tato volba chybí.
Importované a obnovené SSH profily začínají přísně i při shodě aliasu s místním profilem.
Režim „Jen tunel“ přenáší pouze sekce přesměrování konfigurační zálohy.

Generování uživatelských RSA klíčů používá 3072 bitů. Import přijímá RSA od 2048 bitů,
u délky pod 3072 bitů správce klíčů zobrazuje štítek „slabší“. Délka RSA klíče a podpisový
algoritmus se volí nezávisle. JSch nabízí strict KEX (`enable_strict_kex=yes`), podporu
protistrany nevynucuje.

Ověřeno 2026-12-18. Formát veřejného RSA klíče popisuje [RFC 4253 §6.6](https://datatracker.ietf.org/doc/html/rfc4253#section-6.6),
použití stejného klíče s podpisem SHA-2 [RFC 8332 §3](https://datatracker.ietf.org/doc/html/rfc8332#section-3).

Ověřené zdroje 2026-10-25: [JSch README](https://github.com/mwiede/jsch/tree/jsch-2.28.0),
[konfigurace JSch](https://github.com/mwiede/jsch/blob/jsch-2.28.0/src/main/java/com/jcraft/jsch/JSch.java),
[RSA/SHA-2 v SSH, RFC 8332](https://www.rfc-editor.org/rfc/rfc8332).
BC lightweight implementace Ed25519/XDH jsou zvolené explicitně; neprobíhá výměna
systémového Android cryptographic provideru. Licence a přesné souřadnice viz
[závislosti](zavislosti.md).

## 6. Skenování sítě — etika a právo

- Skenování cizích sítí bez povolení je v mnoha jurisdikcích trestné nebo porušuje podmínky
  poskytovatele. UI to připomíná při prvním spuštění skeneru a při volbě rozsahu mimo podsíť telefonu.
- Aplikace nedává funkce pro: brute force přihlášení, zjišťování zranitelností, DoS, deauth,
  ARP spoofing, zachytávání cizího provozu.
- **Sousedé (D37)** vyšlou po klepnutí na Spustit na Wi-Fi jeden broadcast na každý otevřený protokol.
  Pokud hledání stále běží, po 3 s každý dotaz jednou zopakují (celkem nejvýše čtyři broadcasty, IP TTL 1).
  Odpovědi jsou neověřená oznámení zařízení.
  Parser přijme nejvýše 1500 B na zprávu, hledání skončí nejpozději po 10 s,
  512 datagramech nebo 128 MAC. Akce ping a SSH předvyplní cíl.
- **Automatické hledání zařízení (M2)** běží jen po souhlasu uživatele pro konkrétní síť
  („Je to vaše síť?“), jen ve vlastní podsíti Wi-Fi zúžené na nejvýše /24 a nejvýše jednou za
  5 minut. Souhlas je uložen pod HMAC-SHA256 klíčem (SSID, brána, podsíť) s náhodným klíčem
  instalace v soukromých `SharedPreferences` bez zálohy; do této evidence souhlasů se SSID v čitelné podobě neukládá
  ani neloguje. Bez známého SSID se souhlas neukládá (brána + podsíť nejsou jednoznačné),
  odmítnutí ano. Ruční hledání zůstává vždy dostupné ve stejném rozsahu.
- NetBIOS NBSTAT dotazy (UDP 137, jeden 50B datagram na živý host, timeout 800 ms,
  nejvýše 8 souběžně) používají socket vázaný na vybranou Wi-Fi; odpověď parsuje striktně
  ohraničený parser a jména se sanitizují. **Žádné nové oprávnění**: stačí stávající
  `INTERNET` a `ACCESS_NETWORK_STATE`; SSID se čte jen, pokud už bylo uděleno oprávnění
  k poloze pro Wi-Fi analyzér (Devices o ně samo nežádá). Podrobnosti:
  [lan-scanner.md §6](funkce/lan-scanner.md).
- **Identifikace mDNS a SSDP/UPnP (M2)** navazuje jen na dokončené hledání (automatické se
  souhlasem, nebo ruční) a jen na živé hosty v tomtéž rozsahu; ruší se s hledáním, při
  odchodu z obrazovky, změně Wi-Fi a odvolání souhlasu. Za jedno hledání: mDNS ≈ 2,5 s,
  dvakrát (počet hostů / 32 + 1) datagramů na 224.0.0.251:5353 s TTL 255 (link-local, router
  nepředává); SSDP 2× `M-SEARCH upnp:rootdevice` na 239.255.255.250:1900 s TTL 1, okno 3 s;
  pak nejvýše 8 souběžných HTTP GET popisu (výjimka v §3). Sockety vázané na vybranou Wi-Fi
  (`Network.bindSocket` / `Network.socketFactory`, `IP_MULTICAST_IF` = Wi-Fi), nikdy mobilní
  data. Přijímají se jen odpovědi ze zdrojových adres ve vlastní podsíti a ohraničené
  velikostí (mDNS ≤ 9000 B, SSDP ≤ 4096 B, ≤ 256 datagramů). **Žádné nové oprávnění**
  (bez MulticastLock).

## 7. Co kontrolovat při revizi

Viz [revize.md](revize.md). Zvlášť: nové oprávnění, nové `exported`, logování v kódu SSH,
nové závislosti, nový způsob ukládání a skutečná síťová cesta: WoL a Wi-Fi vázané
nástroje nesmějí tiše přejít na mobilní síť, SSH naopak používá výchozí trasu Androidu
včetně VPN nebo mobilního připojení. Žádný `adb` příkaz v reportu nesmí mířit na fyzický telefon.

### Obnova úložiště po revizi F2

Chyba IO, poškozený obsah a nepodporované schéma mají odlišné hlášky. IO nabízí retry.
U poškození/novějšího schématu lze po samostatném potvrzení původní soubor atomicky
přesunout do unikátního soukromého adresáře `datastore/wol-archive-*` a začít s prázdným
seznamem. Původní bytes se nepřepisují; aplikace ukáže cestu k archivu i po restartu (nejnovější nalezený neprázdný archiv). Chyba archivace
reset neprovede a prázdný adresář po neúspěšném přesunu uklidí. Platný mezitím opravený soubor se neresetuje. Archiv zůstává v sandboxu
aplikace a pod stejným zákazem záloh; nejde o obecnou funkci exportu/importu. U nepodporovaného schématu aplikace nejprve
doporučí aktualizaci; archivace s prázdným seznamem zůstává až sekundární potvrzenou volbou.

## M1b–M1d — rozšíření schválené správcem 2026-10-25

Původní přesná sada AC-007 platila pro WoL. Pro Wi-Fi analyzér jsou nyní přidána
`ACCESS_WIFI_STATE` (čtení scanů/info), `CHANGE_WIFI_STATE` (startScan),
`ACCESS_FINE_LOCATION` (scan výsledky a identifikátory AP) a `ACCESS_COARSE_LOCATION`
(společný runtime dialog s FINE na Androidu 12+). Přibližná poloha ke skenování nestačí.
Žádná poloha na pozadí, aplikace data neodesílá. O oprávnění se žádá až po klepnutí na příslušnou akci. První otevření záložky Spektrum
může s již udělenou přesnou polohou, zapnutou polohou a Wi-Fi a s volným vlastním rozpočtem
jednou spustit stejný sken jako ruční tlačítko. Externí intent tento pokus spotřebuje bez skenu.
`NEARBY_WIFI_DEVICES` se pro startScan/getScanResults nepřidává: tyto metody nadále
vyžadují FINE, nejde o správu Wi-Fi připojení.

Oficiální zdroje ověřené 2026-10-25:
[Wi-Fi scanning](https://developer.android.com/develop/connectivity/wifi/wifi-scan),
[Wi-Fi permissions](https://developer.android.com/develop/connectivity/wifi/wifi-permissions),
[přesná/přibližná poloha](https://developer.android.com/develop/sensors-and-location/location/permissions/runtime).
LAN, SSH a WoL dále používají INTERNET a ACCESS_NETWORK_STATE; interní AndroidX signature
oprávnění zůstává. Žádná nová exportovaná komponenta ani služba na pozadí se nepřidává.

## Revize M1: SSH životní cyklus, vstup a obnova (2026-10-26)

Relace při `onStop` zůstávají otevřené včetně čekajících TOFU/autentizačních dialogů.
Monotónní politika `SshBackgroundPolicy` má limit 300 000 ms (5 minut); kontroluje
vypršení při návratu i při plánovaném timeoutu na pozadí. Explicitní zavření,
ukončení aktivity a `onCleared` relace ukončují. Bez foreground service nelze
zaručit, že OS proces uchová.

Terminál žádá `IME_FLAG_NO_PERSONALIZED_LEARNING`, `TYPE_TEXT_FLAG_NO_SUGGESTIONS`,
bez autocorrect a autofill. Je to požadavek na IME, nikoli záruka chování cizí
klávesnice. Záložní vstup maskuje rozepsaný text. Přepínač zákazu snímků je
v release výchozí zapnutý, v debug vypnutý; aktivuje `FLAG_SECURE` a na API33+
zakazuje recent screenshot.

Keystore alias vzniká pouze pokud neexistuje, nikdy při chybě dešifrování či
chybějícím klíči při čtení ciphertextu. Poškozená SSH metadata lze po potvrzení
archivovat do soukromého adresáře; původní soubor se tiše nepřepisuje.
Poslední odmítnutý host key se uchovává i po zapomenutí důvěry. Algoritmus
připnutého klíče dostává přednost pouze uvnitř původního allowlistu.

Zdroje ověřené 2026-10-26:
[EditorInfo](https://developer.android.com/reference/android/view/inputmethod/EditorInfo#IME_FLAG_NO_PERSONALIZED_LEARNING),
[InputType](https://developer.android.com/reference/android/text/InputType#TYPE_TEXT_FLAG_NO_SUGGESTIONS),
[recents](https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean)),
[FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE),
[JSch Session](https://raw.githubusercontent.com/mwiede/jsch/jsch-2.28.0/src/main/java/com/jcraft/jsch/Session.java).

Wi-Fi/location hardware features jsou explicitně nepovinné v manifestu; aplikace
proto zůstává instalovatelná i bez GPS. Nepřidává se žádné nové oprávnění.


## Uzavírací revize M1 (2026-10-26)

TOFU a autentizační dialog mají samostatný limit180s (`SshPromptPolicy`), celkový
handshake600s počítá s interakcí uživatele. Nejde o prodloužení síťových socket
limitů. Čekající dialog je oznámen i mimo SSH záložku. Reconnect znovu vyžaduje
potvrzení cíle a startovacího příkazu; odmítnutí nezahájí další transport.
Composition se při ztrátě fokusu dokončí bez implicitního Enteru; pravý Alt je
modifikátor rozložení, levý Alt terminálový Meta. Konkrétní IME a BT klávesnice
zbývá ověřit fyzicky. Podrobnosti a veřejné API zdroje: [SSH](funkce/ssh.md).

WoL import vždy používá přísné limity všech polí, i neaktivních; tolerance starých
záznamů platí pouze pro čtení vlastního úložiště. Náhled vypisuje zařízení a cíle,
neprivátní/nevyřešené cíle varují. Kontrola probuzení používá stejnou vybranou
Wi-Fi jako paket, polluje do deadlinu a změna zařízení zneplatní starý výsledek.
Žádné nové oprávnění ani síťová služba nebyly přidány.

Accessibility resource ID odvozená z testTag jsou zveřejněna pouze při
`BuildConfig.DEBUG`. Běžné popisky a sémantika dostupnosti zůstávají v release.


## Rychlostní test (M2, 2026-10-26)

Podrobnosti metody: [speedtest.md](funkce/speedtest.md).

- **Provoz.** Rychlostní test volá HTTPS na zvolený LibreSpeed server
  (`backend/garbage.php`, `empty.php`, `getIP.php`) a pro NDT7 HTTPS na
  `locate.measurementlab.net` + WSS na vrácený server `*.measurement-lab.org`. Jen na
  výslovné „Spustit test“, nic se nespouští automaticky ani na pozadí. Jeden test přenese
  podle rychlosti linky stovky MB až jednotky GB; UI na to upozorňuje. Další HTTPS provoz
  aplikace: veřejná IP (§ Přehled, M4) a kontrola aktualizací (§ Kontrola aktualizací).
- **Aktivní síť (M4, mění původní „jen Wi-Fi“ z M2).** Sokety
  (`OkHttpClient.socketFactory(network.socketFactory)`) i DNS (`Network.getAllByName`) jsou vázané na
  výchozí `Network` z `ActiveNetworkMonitor`: Wi-Fi, mobilní data, ethernet nebo VPN, která aplikaci
  pokrývá. Na měřené síti (mobilní data, měřený hotspot) test začne až po potvrzení odhadu dat. Bez sítě
  test odmítne; ztráta nebo výměna sítě během testu ho ukončí (`NETWORK_LOST`). Klient má
  `Proxy.NO_PROXY`: výchozí `ProxySelector` odpovídá výchozí síti, ne vázané; síť dostupná jen přes HTTP
  proxy test neprojde. Metoda: [speedtest.md](funkce/speedtest.md) §M4.
- **HTTPS/WSS.** Vlastní LibreSpeed URL projde `checkLibreSpeedUrl`: jen `https://`
  (bez schématu se doplní https), bez jména/hesla, query, fragmentu a `..`. NDT7 přijímá
  z locate jen `wss://` na `*.measurement-lab.org`; `ws://` varianty se zahodí. Redirect
  locate API nesmí přejít z https na http. `network_security_config` beze změny.
- **Vlastní iperf3 server (Android).** Ruční start může vytížit celou trasu. Jméno se jednou přeloží
  v aktivní síti. Před TCP spojením se na výslednou IP uplatní pravidla potvrzení cíle LAN.
  Veřejný cíl, privátní adresa mimo připojenou IPv4 podsíť, IPv6 a neznámý prefix vyžadují
  souhlas pro tento běh. Dialog ukazuje číselnou adresu a port. Kontrolní i datové sokety se připojí
  ke stejné IP přes stejnou `Network`. Přechod na jinou výchozí síť měření zruší.
  Protokol přenáší parametry, náhodný testovací obsah a výsledky otevřeným TCP. Cookie spojuje
  streamy jednoho běhu. Server ani klient se jí neověřují. Na nedůvěryhodné trase lze měření
  odposlechnout nebo pozměnit. Klient neposílá hesla ani klíče.
  Limit je 8 streamů, 30 s, 10 s na řídicí krok a 64 KiB na JSON s kontrolou hloubky před dekódováním.
  Funkce používá stávající oprávnění `INTERNET` a `ACCESS_NETWORK_STATE`.
- **Souhlas M-Lab.** M-Lab ukládá a zveřejňuje každý NDT7 test jako otevřená data včetně
  veřejné IP klienta. Před prvním NDT7 testem aplikace zobrazí jednorázové upozornění; až po
  „Rozumím, spustit“ uloží čas potvrzení (`ndt7ConsentMs`) a test spustí. „Zpět“ nic
  neodešle. LibreSpeed upozornění nevyžaduje (server neukládá výsledky do veřejné databáze;
  telemetrie LibreSpeed se nevolá).
- **Soukromí a logy.** `getIP.php` se volá bez `isp=true`, takže LibreSpeed server kvůli
  aplikaci neposílá IP klienta službě ipinfo.io (s `isp=true` by to dělal pro zjištění ISP);
  zobrazí se jen veřejná IP, neukládá ani neloguje.
  `ConnectionInfo` (IP:port klienta) ze zpráv NDT7 se vůbec nedekóduje. Přístupové tokeny
  M-Lab v URL se neukládají a `Ndt7Target.toString()` je skrývá. Host z locate musí být
  platné DNS jméno bez prázdných labelů a cesta musí následovat přímo za autoritou
  (`/` v query se za cestu nepovažuje). Aplikace do logcatu nic
  z testu nepíše.
- **Úložiště.** `noBackupFilesDir/speedtest.json` (atomický zápis přes dočasný soubor):
  posledních 20 výsledků (rychlosti, latence, název serveru, SSID, frekvence, RSSI, PHY),
  čas souhlasu M-Lab, vlastní URL a poslední uživatelem zadaný iperf3 host a port. Mimo zálohu (`allowBackup=false` a no-backup adresář).
  Poškozený soubor → výchozí stav a varování v UI, další zápis ho nahradí.
- **Zdroje a zátěž.** Paměť ohraničená: těla odpovědí čte 64KiB buffer a zahazuje,
  upload opakuje 1MiB náhodný payload, NDT7 upload drží frontu OkHttp pod ~2× velikost
  zprávy (limit OkHttp 16 MiB). Každý krok má timeout (connect/read/write 5 s, probe 2 s,
  NDT7 handshake 10 s, směr nejvýše 15 s) a je zrušitelný: Zastavit, odchod ze segmentu,
  záložky nebo aplikace zavře všechny sokety (`CallRegistry`). Rotace test neruší.
  Během testu neběží živá telemetrie Signálu ani skenery jiných záložek (navigace je ruší).
- **Cizí servery.** Preset `rychlost.zelina.eu` je veřejný LibreSpeed kolegy (Proxmox) a
  spouští se jen na výslovnou volbu; vlastní server zadává uživatel. Test proti serveru
  bez svolení provozovatele aplikace nepodporuje víc než běžný prohlížečový test: jeden
  běh, žádné smyčky ani plánování. Manifest beze změny oprávnění (OkHttp přidal jen
  `meta-data` do existujícího neexportovaného startup provideru).

## Mobilní síť (M4, 2026-10-27)

Rozhodnutí správce O-4 (interní pracovní záznam): karta mobilní sítě v Přehledu ukáže obě SIM
jako WiFiman. Implementace: `androidApp/.../cellular/CellularMonitor.kt`, čistá logika
`shared/.../cellular/Cellular.kt`, popis funkce [mobilni-sit.md](funkce/mobilni-sit.md).

- **Proč `READ_PHONE_STATE` (dangerous, dialog).** Bez něj Android vydá jen datovou SIM
  (`SubscriptionManager.getActiveDataSubscriptionId()`, na API 29 `getDefaultDataSubscriptionId()`);
  seznam aktivních SIM (`getActiveSubscriptionInfoList()`), typ sítě na API 29–32
  (`getDataNetworkType()`) a změnu aktivní datové SIM (`ActiveDataSubscriptionIdListener`)
  vydá jen s ním.
- **Proč `READ_BASIC_PHONE_STATE` (normal, API 33+, bez dialogu).** Stačí na
  `getDataNetworkType()` a `getVoiceNetworkType()`, takže datová SIM ukáže LTE / 5G i bez dialogu.
  Na API 29–32 se ignoruje.
- **Kdy se žádá.** Nikdy při startu. Až z karty mobilní sítě tlačítkem „Povolit zobrazení
  obou SIM“ (`cellularPermissionNeeded(context)` řekne, kdy ho nabídnout: oprávnění chybí,
  telefon má telefonii a má dvě SIM, nebo API < 31). Launcher a dialog dělá UI. Odmítnutí
  nic nerozbije: karta ukáže jen datovou SIM a `phoneStatePermission = false`.
- **Co se čte.** Jméno operátora (`getNetworkOperatorName`, `ServiceState.getOperatorAlphaLong`,
  `getSimOperatorName`, `SubscriptionInfo.getCarrierName`), číslo slotu a `subscriptionId`
  (lokální index Androidu, ne identifikátor karty), typ sítě, `TelephonyDisplayInfo`,
  `SignalStrength` (RSRP/RSRQ/SINR/RSSI, úroveň 0–4), roaming a stav služby z `ServiceState`,
  režim letadlo (`Settings.Global.AIRPLANE_MODE_ON`).
- **Co se nikdy nečte ani nevolá.** Telefonní čísla (`getLine1Number`, `SubscriptionInfo.getNumber`,
  `SubscriptionManager.getPhoneNumber`), IMEI/MEID (`getImei`, `getDeviceId`), IMSI
  (`getSubscriberId`), ICCID (`getSimSerialNumber`, `SubscriptionInfo.getIccId`), MCC/MNC,
  stav hovorů a historie. Cell ID, TAC, PCI, kanál a seznam buněk čte od D31 jen rozbalený
  „Detail buňky“ (§ Detail buňky níže), monitor karty je nečte. Nic z mobilní karty se neukládá
  na disk ani neposílá ven; do logcatu se nepíše.
- **Poloha.** Monitor polohu nežádá. S `ACCESS_FINE_LOCATION` (už je kvůli Wi-Fi) vrací
  `ServiceState` i jméno operátora ze sítě; bez polohy ho Android vynechá a použije se jméno
  z `getNetworkOperatorName`/SIM. `locationPermission` ve stavu je jen informace pro UI.
- **Manifest.** `uses-feature android.hardware.telephony required=false`, protože
  `READ_PHONE_STATE` by jinak implikovalo povinnou telefonii a aplikace musí jít i na tabletu
  bez SIM.
- **Zdroje (ověřeno 2026-10-27):**
  [Manifest.permission](https://developer.android.com/reference/android/Manifest.permission#READ_BASIC_PHONE_STATE),
  [TelephonyManager](https://developer.android.com/reference/android/telephony/TelephonyManager#getDataNetworkType()),
  [SubscriptionManager](https://developer.android.com/reference/android/telephony/SubscriptionManager#getActiveSubscriptionInfoList()),
  [TelephonyCallback.ActiveDataSubscriptionIdListener](https://developer.android.com/reference/android/telephony/TelephonyCallback.ActiveDataSubscriptionIdListener),
  [TelephonyCallback.ServiceStateListener](https://developer.android.com/reference/android/telephony/TelephonyCallback.ServiceStateListener),
  [PhoneStateListener.LISTEN_DISPLAY_INFO_CHANGED](https://developer.android.com/reference/android/telephony/PhoneStateListener#LISTEN_DISPLAY_INFO_CHANGED).

### Detail buňky (zadání 53, D31, 2026-12-01)

Rozhodnutí správce D31 mění dřívější „seznam buněk se nečte“: karta mobilní sítě má pro každou
SIM rozbalitelný „Detail buňky“ (pásmo, EARFCN/NR-ARFCN, PCI, ECI/NCI, TAC, šířka kanálu, timing
advance, RSRP/RSRQ/SINR obsluhující buňky a až 16 sousedních buněk). Kód
`androidApp/.../cellular/CellInfoReader.kt`, `CellDetailViewModel.kt`, UI
`androidApp/.../overview/CellDetailSection.kt`, logika `shared/.../cellular/CellDetail.kt`. Od 2.1.0
(zadání 54) čte detail navíc `getSignalStrength()` téže SIM jen pro doplnění chybějícího SINR;
bez oprávnění, stejný režim „jen v paměti“.

- **Žádné nové oprávnění.** `TelephonyManager.requestCellInfoUpdate` (API 29+) vyžaduje
  `ACCESS_FINE_LOCATION` (už je kvůli Wi-Fi); zadání navíc váže detail na `READ_PHONE_STATE`
  (O-4, už je kvůli obou SIM). Detail se načte jen s **oběma už udělenými** oprávněními; bez nich
  rozbalený detail vysvětlí proč a nabídne stávající toky (dialog polohy jako u Wi-Fi, dialog
  telefonu jako „Zobrazit obě SIM“, po trvalém odmítnutí nastavení aplikace). Sám se neptá.
- **Proč je to citlivé.** Cell ID (ECI/NCI) s TAC a PLMN jde ve veřejných databázích převést
  na polohu s přesností stovek metrů; PCI, ARFCN a timing advance polohu dál upřesňují. Proto
  **jen lokálně**: data žijí jen ve stavu `CellDetailViewModel` (paměť procesu) a v UI;
  nic se neukládá (DataStore, soubor, `SavedStateHandle`, `rememberSaveable` drží jen příznak
  rozbalení), neexportuje, nesdílí, neposílá ani nepíše do logcatu. Sbalení, odscrollování
  nebo pauza aplikace stav dané SIM zahodí. MCC/MNC buňky se nečtou.
- **Diagnostický report (zadání 47) údaje o buňkách NEobsahuje.** Detail je v samostatném
  `CellDetailViewModel`, ne ve `WifiLiveState`/`CellularState`, ze kterých se čte Přehled
  a rychlostní test; report ani export tento ViewModel nečte. Revize 47 to má ověřit.
- **Kdy se čte.** Jen když je rozbalený detail SIM na obrazovce a aplikace je v popředí
  (`LifecycleResumeEffect` → `show`/`hide`), každá SIM nejvýš jednou za 5 s
  (`cellDetailSchedule`), požadavek s limitem 4 s a zrušitelný. `getAllCellInfo` se nepoužívá
  (míchá všechna rádia a pro target API 29+ vrací cache).
- **Co se nečte ani tady.** Telefonní čísla, IMEI, IMSI, ICCID, MCC/MNC, seznam hovorů,
  `PhysicalChannelConfig` (`READ_PRECISE_PHONE_STATE` je privilegované).
- **Zdroje (ověřeno 2026-12-01):**
  [TelephonyManager.requestCellInfoUpdate](https://developer.android.com/reference/android/telephony/TelephonyManager#requestCellInfoUpdate(java.util.concurrent.Executor,%20android.telephony.TelephonyManager.CellInfoCallback)),
  [TelephonyManager.CellInfoCallback](https://developer.android.com/reference/android/telephony/TelephonyManager.CellInfoCallback),
  [CellInfo](https://developer.android.com/reference/android/telephony/CellInfo),
  [CellIdentityLte](https://developer.android.com/reference/android/telephony/CellIdentityLte),
  [CellIdentityNr](https://developer.android.com/reference/android/telephony/CellIdentityNr).

## Veřejná IP a poskytovatel (M4, 2026-10-27)

Rozhodnutí správce O-1 (interní pracovní záznam F5): karta cesty v Přehledu ukáže veřejnou IP
a poskytovatele jako WiFiman. Implementace `androidApp/.../publicip/PublicIpRepository.kt`,
čistá logika `shared/.../publicip/PublicIp.kt` a `shared/.../overview/Overview.kt`.

- **Kdo co vidí.**
  - **Cloudflare** dostane HTTPS požadavek `GET /cdn-cgi/trace` na `1.1.1.1`
    a `[2606:4700:4700::1111]`, a tím vidí veřejnou IPv4 i IPv6 telefonu, čas a User-Agent
    `NetKit/<verze> (Android)`. Nic dalšího se neposílá (žádné cookies, žádný identifikátor).
  - **DNS resolver aktivní sítě** (router, operátor, nebo Soukromé DNS) a **Team Cymru**
    (autoritativní servery `asn.cymru.com`) vidí dotaz TXT se jménem z obrácené veřejné IP
    (`<oktety pozpátku>.origin.asn.cymru.com`) a dotaz `AS<číslo>.asn.cymru.com`. Z dotazu
    je veřejná IP čitelná.
- **Vypínač.** „Zjišťovat veřejnou IP“ v menu karty Připojení (výchozí zapnuto podle O-1).
  Vypnutí okamžitě zruší běžící dotaz (HTTP volání i `CancellationSignal` DNS), smaže výsledek
  z paměti a další dotazy se neposílají ani při změně sítě. Nastavení je v app-private
  SharedPreferences `overview` (zálohy vyloučené jako u všech dat aplikace).
- **Kdy se dotazuje.** Jen při otevřeném Přehledu v popředí: při otevření, při změně aktivní
  sítě (po ustálení 0,8 s) a ručně „Obnovit“. Výsledek drží 10 min v paměti pro danou síť
  (klíč typ + SSID, nebo typ + subscription id SIM; bez nich handle sítě). Výsledek bez poskytovatele,
  protože DNS neodpovědělo nebo došel čas, se z paměti nepoužije a další otevření Přehledu se zeptá znovu
  (zadání 74). V síti, která dotazy na Team Cymru blokuje, proto odejdou dotazy při každém otevření. Na disk se veřejná
  IP ani poskytovatel neukládají a nepíšou se do logcatu.
- **Transport.** HTTPS přes IP literál (certifikát Cloudflare obsahuje IP SAN, ověřuje OkHttp
  bez výjimky z `network_security_config`; cleartext zůstává zakázaný), sokety i DNS vázané na
  aktivní `Network`, `Proxy.NO_PROXY`, bez přesměrování a opakování, limit 5 s na krok a 12 s na celý dotaz, tělo nejvýš
  4 KiB. DNS přes `DnsResolver.rawQuery` s `FLAG_NO_CACHE_LOOKUP`, odpověď se přijme jen se
  stejným ID transakce, přesným jménem a třídou IN/TXT (`txtAnswersFor`, `txtAnswers`).
- **Zdroje a podmínky.** Cloudflare trace je diagnostický endpoint, ne smluvní API
  ([dokumentace](https://developers.cloudflare.com/fundamentals/reference/cdn-cgi-endpoint/));
  při výpadku karta ukáže „veřejná IP nedostupná“. Team Cymru IP-to-ASN je komunitní služba
  bez klíče ([popis](https://www.team-cymru.com/ip-asn-mapping)). Odmítnuté varianty (RIPEstat,
  ipinfo, ip-api, ipapi.co) a důvody: interní pracovní záznam F5. Ověřeno 2026-10-27.

## Veřejné vydání (D9–D12, 2026-10-27)

Rozhodnutí o veřejné distribuci je v [plan.md](plan.md) a [distribuce.md](distribuce.md). Dopady
na bezpečnost a oprávnění:

- **Žádné nové oprávnění kvůli vydání.** (M4 přidává `READ_PHONE_STATE` a `READ_BASIC_PHONE_STATE`
  kvůli kartě mobilní sítě, viz sekce Mobilní síť výše, a dotazy na veřejnou IP; obojí musí být
  v privacy policy a Data safety.) Kontrola aktualizací přes `latest.json` je od 1.0.0 (D14 mění D10),
  politika v sekci Kontrola aktualizací níže; manifest se kvůli ní nemění. `REQUEST_INSTALL_PACKAGES`
  zůstává zakázané: samoinstalace by zvětšila útočnou plochu a kolidovala by s politikou Google Play
  (`publikace-play.md`).
- **Co appka posílá ven (podklad pro privacy policy a Data safety).** DNS dotazy a sondy do cíle, který
  uživatel zadal; WoL a SSH jen na uživatelem zadané cíle; speedtest: LibreSpeed (uživatelem zvolený
  server, preset `rychlost.zelina.eu`) a M-Lab (`locate.measurementlab.net`, NDT7), kterým je vidět
  veřejná IP; iperf3 posílá testovací provoz na uživatelem zadaný server; Přehled: Cloudflare `cdn-cgi/trace` a DNS TXT na `asn.cymru.com` (veřejná IP, vypínač,
  sekce Veřejná IP a poskytovatel výše); kontrola aktualizací: `GET latest.json` z webu projektu (IP,
  čas, User-Agent s verzí; vypínač, sekce Kontrola aktualizací); UPnP popis zařízení přes nešifrované HTTP v LAN (viz výjimka v §3). Ručně spuštěná diagnostika v §3 přidává webové cíle včetně přesměrování, RDAP a volitelný druhý resolver. Aplikace nemá
  telemetrii ani účty. **Nesmí tvrdit „nic neopouští zařízení“.**
- **Co se ukládá lokálně.** DataStore (WoL, SSH metadata, uživatelé, cíle, příkazy, host keys),
  SSH tajemství AES-GCM v Android Keystore v no-backup úložišti, souhlasy LAN v SharedPreferences,
  `speedtest.json` (20 výsledků včetně SSID). Nic z toho nejde do zálohy (`allowBackup=false`).
- **Upozornění na skenování.** Text „skenujte jen vlastní nebo povolené sítě“ je v UI (`LanScreen.kt`)
  a musí být i na stránce projektu a v popisu v obchodě.
- **Podpisový klíč.** Release klíč nikdy není v repu ani v GitHub Secrets (D11); ztráta nebo únik
  znamená novou identitu aplikace.
- **Čistý export.** Veřejné repo vzniká bez historie a bez osobních údajů, hostname, privátních IP
  a absolutních cest (kontroly v `distribuce.md` §8).
- **Zdroj:** audit připravenosti repa (Codex, jen čtení, 2026-10-27), research v
  interní pracovní záznam (interní záznam).

## Kontrola aktualizací (F3, 2026-10-28; záloha GitHub 2026-10-29)

Rozhodnutí D14 (mění D10), D17, D22 a D23, plán vydání (interní záznam).
Implementace `androidApp/.../update/UpdateChecker.kt` (`OkHttpUpdateHttp`) a `UpdateViewModel.kt`, čistá
logika `shared/.../update/UpdateInfo.kt` a `UpdateFetch.kt` (`nextRedirect`, `checkForUpdate`; testy
`UpdateInfoTest`, `UpdateFetchTest`). Schéma `latest.json`: [distribuce.md](distribuce.md) §4.

- **Kam (D22).** Nejdřív `GET <BuildConfig.UPDATE_BASE_URL>/latest.json`, tj.
  `https://www.daniel.losak.cz/netkit/latest.json` (D17); při chybě sítě, stavu jiném než 200, odmítnutém
  přesměrování, těle nad 16 KiB, neplatném UTF-8 nebo dokumentu odmítnutém parserem
  `GET <SOURCE_URL>/releases/latest/download/latest.json`
  (`https://github.com/Losminek/netkit/…`; jen když `SOURCE_URL` je přesně `https://github.com/<owner>/<repo>`).
  Obě adresy jsou zapečené při buildu z `gradle.properties` (`netkitWebBase`, `netkitSourceUrl`). Se zástupnou
  doménou (do 2026-10-31) se web nekontaktuje a release build selže; debug a dev build se pak ptají jen GitHubu.
- **Přesměrování.** OkHttp je nesleduje (`followRedirects(false)`), aplikace je následuje sama: jen
  301/302/303/307/308, nejvýš 3 na zdroj, jen `https`, výchozí port, bez user-info a fragmentu, host se
  porovnává celý (malými písmeny). Web smí přesměrovat jen na vlastní host; GitHub jen na `github.com`,
  `release-assets.githubusercontent.com` a `objects.githubusercontent.com` (řetěz ověřen 2026-10-29:
  `latest/download` → `download/vX.Y.Z` → `release-assets…`).
- **Co se posílá.** Jen GET bez těla, bez cookies (OkHttp bez `CookieJar`), bez identifikátoru zařízení
  nebo instalace, bez parametrů v URL. Hlavičky: `User-Agent: NetKit/<versionName>`,
  `Accept: application/json` a standardní hlavičky OkHttp (`Host`, `Accept-Encoding: gzip`,
  `Connection`). Web (Cloudflare Workers) a při záloze GitHub a jeho úložiště assetů vidí IP adresu
  telefonu, čas a verzi aplikace.
- **Kdy (od 1.1.0).** První `onStart` procesu řeší startovní dialog:
  síťový pokus nejvýš 1× za 60 minut podle posledního pokusu (včetně neúspěšného), jinak
  poslední úspěšná cache. Další `onForeground` zachovávají kontrolu karty nejvýš 1× za 24 h
  (`isUpdateCheckDue`); tato kontrola nikdy neotevře dialog. Posun hodin zpět znamená splatnou
  kontrolu pro oba intervaly. Zrušení při `onStop` ponechá start čekající; úspěšná ruční kontrola
  během čekajícího startu může připravit dialog. Dokončený pokus nebo použití cache start spotřebuje.
  Běžící dotaz se ruší při `onStop` a vypnutí vypínače. Ručně „Zkontrolovat teď“ v O aplikaci
  zůstává bez intervalu, i při vypnutém vypínači. Vypínač blokuje automatické kontroly,
  dialog i kartu. Kontrola aktualizací nepoužívá `WorkManager` ani službu; na pozadí běží jen aktualizace
  WoL widgetu po akci uživatele (Glance přes WorkManager, zadání 36, § Zkratky, dlaždice a WoL widget). Dialog jen při
  kompatibilní dostupné verzi, bez chyby kontroly; Zavřít platí po celý proces,
  Nepřipomínat tuto verzi ukládá dosavadní skryté `versionCode`.
- **Transport.** HTTPS přes výchozí síť a systémové nastavení proxy, certifikát ověřuje OkHttp proti
  systémovým CA (`network_security_config` beze změny, cleartext zakázaný). Limit 5 s na zdroj včetně
  jeho přesměrování (celkem nejvýš 10 s), bez opakování, bez HTTP cache a cookies. Tělo nejvýš
  16 KiB (podle `Content-Length` i při čtení).
- **Validace.** Parser v `shared` odmítne celý dokument při jakékoli chybě (fail closed); odkazy
  (`pageUrl`, `apkUrl`) jen `https` na přesném hostu webu nebo pod `https://github.com/<owner>/<repo>/`
  z platného `SOURCE_URL`, s přesnou velikostí písmen owner/repo. Bez platného `SOURCE_URL` se
  GitHub odkazy nepovolují. Segmenty `.`/`..` (i percent-encoded), zakódované oddělovače a `%25`
  v GitHub cestě se odmítají; user-info, nestandardní port a fragment také. Port 443 je dovolený.
  Odvozený `releasePageUrl` používá stejné repo. Toto omezení odkazů nemění politiku přesměrování
  při **čtení** záložního manifestu výše.
  V buildu bez webu se dobře utvořený odkaz na neznámý host jen zahodí a otevře se `apkUrl`
  nebo stránka release na GitHubu; poškozený odkaz dál odmítne celý dokument. Text poznámek se zbaví řídicích a formátovacích znaků (i bidi) a zkrátí na 500 znaků.
  Před otevřením odkazu se znovu kontroluje `https://`.
- **Co aplikace s výsledkem dělá.** Ukáže startovní dialog a kartu „Dostupná verze X“ a na žádost uživatele otevře
  odkaz v prohlížeči (`ACTION_VIEW`, `CATEGORY_BROWSABLE`). Nic nestahuje ani neinstaluje;
  `REQUEST_INSTALL_PACKAGES` nikdy. Android přijme aktualizaci jen se stejným podpisovým certifikátem **[O]**.
- **Co se ukládá.** App-private SharedPreferences `update` (zálohy vyloučené jako všechna data):
  vypínač (výchozí zapnuto), čas posledního pokusu a posledního úspěchu (`last_success_ms`), zdroj
  poslední odpovědi (`last_source`: `web`/`github`, O aplikaci ukáže „přes GitHub“), poslední platné tělo
  `latest.json` (při každém čtení znovu validované) a `versionCode` skryté karty. Do logcatu se nic nepíše.
- **Testovací větev.** Debug a dev build (ne release, `BuildConfig.DEBUG`) čtou místo sítě soubor
  `files/update-fixture.json` aplikace, pokud existuje (zapsat jde jen přes `run-as` u debuggable buildu).
  Prochází stejným parserem a validací.
- **Riziko a opatření.** Kompromitovaný web nebo DNS může nabídnout falešný odkaz: whitelist hostů
  omezuje cíl na vlastní web a GitHub, instalaci dělá uživatel a Android odmítne aktualizaci s jiným
  podpisem; web i release uvádějí SHA-256 APK a otisk certifikátu. Výpadek webu převezme GitHub;
  falešný web nemůže potlačit zálohu jinak než platným, ale starým `latest.json` (oznámení se zpozdí).
- **Privacy policy a Data safety:** kontrola aktualizací patří mezi odchozí spojení (prompt 22).

## Hloubka JSON a citlivý obsah schránky (zadání 27)

- `shared/json/JsonLimits.kt` měří hloubku kontejnerů jedním průchodem bez rekurze a bez
  vytváření stromu. Limit **16** doplňuje dosavadní velikostní limity. Nejhlubší známé
  vstupní schéma má 4 úrovně (NDT7 locate); závorky v řetězcích včetně escapovaných
  uvozovek se nepočítají. Syntaxi dál ověřuje JSON dekodér.
- Před parsováním se kontrolují importy SSH a WoL, LibreSpeed getIP, NDT7 locate/měření
  a `latest.json`. Odmítnutí používá existující `FORMAT`, `null`/prázdný seznam nebo
  `INVALID_JSON`; nevzniká nový stav UI. Privátní úložiště SpeedHistory, DeviceStore
  a SshStorage se nemění, nejsou vstupní hranicí importu ani síťové odpovědi.
- Kopie výpisu SSH terminálu nese na API 33+ příznak citlivého obsahu. Potlačuje systémový
  náhled schránky, **nebrání vložení ani čtení oprávněnou aplikací**. Veřejný SSH klíč,
  fingerprint a LAN výsledky se tímto příznakem neoznačují; nejde o kopie přihlašovacích
  tajemství. Ověření implementace a neprovedené kontroly: report 30 (interní záznam).

## iOS síťové nástroje (P1, 2026-10-31)

Android pravidla výše se nemění. iOS používá SwiftUI a platformní síťová API:

- `NSLocalNetworkUsageDescription`: uživatelem spuštěné TCP/DNS/ICMP sondy, Bonjour a WoL.
  `NSBonjourServices` uvádí konkrétní `_ssh._tcp`; aplikace neprohlíží všechny typy služeb.
- `NSLocationWhenInUseUsageDescription`: vysvětlení pro aktuální Wi-Fi. Access Wi-Fi Information
  entitlement není přidaný; bez něj se zobrazí nedostupnost údajů a nevyžaduje se nepoužitelná poloha.
- Restricted multicast entitlement není přidaný ani vyžádaný. WoL broadcast je odmítnut před
  odesláním; povolen je pouze unicast ve zjištěné podsíti vybraného Wi-Fi rozhraní, bez mobilního
  fallbacku. Změna pozorované síťové cesty ruší operace. Změnu AP bez změny rozhraní nelze
  bez potřebných oprávnění spolehlivě identifikovat.
- TCP: jediný zadaný cíl, maximálně 64 portů, čtyři současná spojení, konečné timeouty.
  ICMP je datagramový, bez raw socketů. Síťové nástroje vyžadují potvrzení vlastní/povolené sítě;
  nic se nespouští automaticky. Zrušení operace a opuštění obrazovky ukončuje její transporty.
- DNS i názvy Bonjour jsou nedůvěryhodné: sdílené parsery a sanitizace, kontrola dotazu/odpovědi,
  omezená velikost odpovědi. Odmítnutá či zkrácená DNS zpráva se nezobrazuje jako úspěšná odpověď.
- Speedtest používá HTTPS/WSS, odmítá přesměrování a omezuje velikost odpovědí i fronty.
  Každý start potvrzuje datovou zátěž; NDT7 navíc uchování a veřejné zveřejnění výsledku včetně IP
  u M-Lab. Přístupové tokeny ani úplná přístupová URL se neukládají a nelogují. Žádná analytika
  aplikace, reklamy nebo sledování. Dobrovolné měření M-Lab přesto představuje externí sběr dat,
  který je uveden v privacy manifestu a upozornění uživatele.
- Testovací provoz v CI směřuje pouze na loopback nebo do lokálních mocků. Local Network dialog,
  skutečné oprávnění k Wi-Fi a chování fyzické sítě nejsou simulátorem ověřeny.

Zdroje ověřené 2026-10-31: [Apple TN3179](https://developer.apple.com/documentation/technotes/tn3179-understanding-local-network-privacy),
[Wi-Fi fetchCurrent](https://developer.apple.com/documentation/networkextension/nehotspotnetwork/fetchcurrent(completionhandler:)),
[M-Lab NDT](https://www.measurementlab.net/tests/ndt/index.html).


## iOS SSH (P2, 2026-10-31)

- `KeychainSecrets` ukládá hesla a raw Ed25519 privátní klíče jako generic-password položky,
  oddělené service/account, se synchronizací vypnutou a
  `kSecAttrAccessibleWhenUnlockedThisDeviceOnly`. Identifikátory a limit 256 KiB kontroluje
  také iOS adaptér společného `SecretStore`. Jen not-found znamená chybějící tajemství;
  zamčené nebo nedostupné úložiště nezpůsobí plaintext fallback. Pracovní kopie jsou dočasně
  v paměti Swift/Kotlin/knihovny; negarantujeme vymazání všech jejich kopií.
- Profily, veřejné klíče a důvěra jsou v app-private `ssh.json`, nikoli tajemství. Soubor je
  atomický, s complete file protection a v adresáři vyloučeném ze záloh. Vadný/novější obsah
  ani IO chyba se nepřepíší prázdnou databází. Import používá sdílené limity a compare-before-apply.
- Host key se ověřuje před předáním uživatelské autentizace. SHA256 otisk se počítá z raw SSH blobu;
  důvěra porovnává algoritmus, veřejný klíč a přesný normalizovaný endpoint. Unknown confirmation
  používá jednorázovou bránu s náhodným ID a atomický compare-and-insert. Changed je vždy odmítnut;
  potvrzovací callback jej nemůže povolit. Reset důvěry vyžaduje zvláštní potvrzení a zavření relace.
- Oficiální NIOSSH v připnuté verzi nabízí jen bezpečnou podmnožinu společné politiky. RSA/SHA-1,
  DSA ani staré šifry se nepřidávají pro kompatibilitu. SSH nevypíná VPN a používá systémovou trasu.
  Časové limity a rušení uzavírají transport; fronta zápisů a přenos na UI mají pevné limity.
- Schránka terminálu používá `UIPasteboard` s `localOnly`, expirací 60 s a podmíněným vyčištěním,
  jen pokud se obsah od kopie nezměnil. Omezuje sdílení mezi zařízeními a životnost, nezaručuje
  ochranu před vložením nebo čtením oprávněnou aplikací. Vkládání řídicích znaků je potvrzené a
  sanitizované sdílenou funkcí; paste není alternativní cesta k Enter/ESC sekvencím.
- Žádná SSH tajemství, privátní klíče, autentizační prompty, příkazy ani terminálový výstup se
  nelogují. Testy používají pouze za běhu generované klíče/hesla a loopback SSH server. Nové
  entitlementy ani oprávnění se kvůli SSH nepřidávají.

Zdroje: [Keychain accessibility](https://developer.apple.com/documentation/security/ksecattraccessiblewhenunlockedthisdeviceonly),
[schránka localOnly](https://developer.apple.com/documentation/uikit/uipasteboard/optionskey/localonly),
[NIOSSH 0.15.1](https://github.com/apple/swift-nio-ssh/tree/0.15.1).
Stav testů a omezení jsou v [ios.md §10](ios.md#10-ssh-klient-a-terminál-p2-2026-10-31).

## LAN rozšíření: IPv6, UDP sondy, SecureOn (zadání 39, 2026-12-01)

**Žádné nové oprávnění ani závislost.** Vše jede přes stávající `INTERNET` a
`ACCESS_NETWORK_STATE`, sockety vázané na vybranou síť (`Network.bindSocket`).

- **Info o síti** čte jen `LinkProperties` aktivní Wi-Fi (adresy, brána, DNS, doména hledání,
  DHCP server na API 30+, MTU). Neodchází žádný paket. Hodnoty jsou nedůvěryhodné (DHCP/RA
  je může nastavit kdokoli v síti): validují se jako číselné adresy / DNS jména, sanitizují a
  na řádek je nejvýš 8 hodnot (`lanNetworkInfoRows`).
- **IPv6 v nástrojích** jen pro jeden cíl (ping, kontrola portů TCP, DNS A/AAAA). **Discovery
  IPv6 podsítě neexistuje.** Potvrzení cíle platí stejně jako u IPv4: link-local a ULA/globální
  adresa v on-link prefixu Wi-Fi bez otázky, ostatní (včetně `::1` a cizích prefixů) s
  potvrzením; vše mimo link-local/ULA/loopback se navíc hlásí jako neprivátní. Link-local se
  posílá jen se scope rozhraní vybrané trasy; zadaná zóna jiného rozhraní se odmítne. Ping
  používá neprivilegovaný ICMPv6 datagram socket (`IPPROTO_ICMPV6`), traceroute a hledání
  MTU zůstávají IPv4.
- **UDP sondy „Identifikovat služby“** (SNMP v2c, NTP, DNS `version.bind`) se spouští jen
  ručně klepnutím v detailu jednoho zařízení z vlastního rozsahu (stejná kontrola jako u
  portů: `targetConfirmationReasons(/32, vlastní podsíť)` musí být prázdné). Každá sonda nejvýš
  2 datagramy po 1,5 s, žádné hromadné ani periodické odesílání. DNS dotaz jde jen hostu, který
  je DNS serverem Wi-Fi nebo má otevřený TCP 53 z kontroly portů. Odpovědi parsují ohraničené
  parsery v `commonMain` (SNMP ≤ 4096 B, definitní délky, hloubka ≤ 8; NTP ≤ 1024 B; DNS ≤ 9000 B
  se stávajícím kodekem), přijímají se jen z připojeného cíle a jen se shodným request ID /
  nonce. Texty se sanitizují.
- **SNMP komunita je tajemství.** Pole je maskované (`PasswordVisualTransformation`,
  klávesnice typu heslo bez autokorekce), výchozí prázdné; prázdné pole SNMP přeskočí —
  aplikace nikdy nezkouší výchozí komunity typu `public` (to by bylo hádání přístupů). Hodnota
  žije jen v kompozici (`remember`, ne `rememberSaveable` → nedostane se do saved-state
  bundlu), do ViewModelu jde jen jako argument jednoho běhu, není ve stavu, logu ani exportu a
  bajtové pole se po běhu přepíše nulami (best effort; `String` v paměti JVM nejde spolehlivě
  vymazat). Agent se špatnou komunitou mlčí, výsledek je „neodpovídá“.
- **WoL SecureOn heslo** (4 nebo 6 B za magic packetem) je tajemství: **není součástí
  `WolDevice`**, takže se strukturálně nedostane do JSON ani CSV exportu (sloupec `secure_on`
  Webb CSV zůstává prázdný) a import JSON s polem `secureOn` odmítne jako neznámé pole. Ukládá
  se šifrovaně přes `AndroidSecretStore` (AES-GCM, nevyexportovatelný klíč v Android Keystore,
  StrongBox když je, `noBackupFilesDir`) ve vlastním jmenném prostoru `wol` (alias
  `netkit.wol.aes.v1`), jako jeden šifrovaný slovník ID → (heslo, vazba na MAC + cíl + port). Heslo se
  odešle jen zařízení se shodnou vazbou; import nahrazující zařízení heslo jeho ID po uložení seznamu
  zahodí (revize 39/1). Chráněné zařízení, jehož heslo nejde použít, se neprobudí vůbec — nikdy
  nejde paket bez hesla ani s heslem jiné karty (fail-closed, revize 39/2). Trvalý příznak `secureOnRequired` v seznamu
  zařízení (netajný) drží ochranu i při ztrátě záznamu; widget ukládá jen hash konfigurace, ne cíl (revize 39/4). Formulář heslo nikdy nenačítá
  zpět (jen příznak „uloženo“), pole je maskované a `WolDeviceDraft.toString()` ho maskuje.
  Nečitelné úložiště (např. ztracený klíč) zablokuje odeslání u zařízení, které heslo mít
  může (`SECURE_ON_UNAVAILABLE`), místo aby paket odešel bez hesla; nové zadání hesla úložiště nahradí. Heslo jde po síti
  v otevřené podobě (tak SecureOn funguje): chrání jen proti náhodnému probuzení, ne proti
  odposlechu v LAN.

### Administrace brány (zadání 73)

Info o síti a detail brány předají uživatelem zvolenou číselnou HTTP(S) adresu
externímu prohlížeči přes `ACTION_VIEW`. HTTPS je první volba. Při volbě HTTP může
provoz včetně přihlašovacích údajů číst nebo měnit účastník na síťové cestě. Pro
link-local adresy se akce nenabízí.

## Zkratky, dlaždice a WoL widget (zadání 36, 2026-12-01)

Žádné nové runtime ani manifestové oprávnění. WorkManager (tranzitivně z Glance) deklaruje
`WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` a `FOREGROUND_SERVICE`; hlavní manifest je odebírá
(`tools:node="remove"`), protože NetKit nespouští práci na popředí ani po startu systému a Glance
session worker je nepotřebuje (zdroje v [zavislosti.md §11](zavislosti.md)). **Od zadání 42** se
odebírají jen `WAKE_LOCK` a `RECEIVE_BOOT_COMPLETED`; `FOREGROUND_SERVICE` je vlastní oprávnění
aplikace pro službu terminálových relací SSH, Telnet a USB (§ SSH na pozadí a SFTP, § Telnet a USB konzole). WorkManager ho dál nepoužívá
(`ForegroundInfo` ani expedited práce; `ManifestExportsTest` hlídá, že typ služby na popředí má jen
`SshSessionService`). Seznam oprávnění
a exportovaných komponent hlídá unit test `ManifestExportsTest` nad **sloučenými** manifesty, včetně knihovních
komponent. Manifesty jsou deklarované vstupy každé unit test úlohy (artefakt AGP `MERGED_MANIFEST`): debug
a dev vždy, release s `-PnetkitRequireReleaseManifest=true` (release workflow), kdy chybějící manifest test shodí.

**Exportované komponenty a jejich ochrana** (sloučený manifest debug, dev a release, revize kolo 1):

| Komponenta | Proč exportovaná | Ochrana |
|---|---|---|
| `MainActivity` | spouštěč; navigace ze zkratek, dlaždice a widgetu | explicitní intent s akcí `cz.netkit.app.action.OPEN` a jediným extra s cílem z whitelistu (`signal`, `spectrum`, `lan_tools/<nástroj>`, `ssh_profile/<id>`, `wol_device/<klíč>`, od S4 `speed`); SSH ID je aplikací generované UUID (i u importu), WoL nese jen neprůhledný klíč zařízení (16 hex, FNV-1a z ID, MAC a času vytvoření), nikdy ID ze souboru, které může vypadat jako hostname nebo IP; záznam musí existovat, jinak výchozí záložka; v intentu nikdy host, MAC, příkaz ani heslo. Nic se nespustí bez klepnutí: SSH profil otevře obvyklé potvrzení připojení, WoL zařízení se jen zvýrazní. Pro akci `OPEN` není intent filter (implicitní intenty ji nenajdou). |
| `tile.SignalTileService` | dlaždice rychlého nastavení | `permission=BIND_QUICK_SETTINGS_TILE` (váže jen systémové UI), filtr `QS_TILE`; klepnutí jen otevře Přehled (na zamčené obrazovce až po odemčení, `unlockAndRun`); dlaždice nezobrazuje SSID, IP ani jiná data |
| `wol.widget.WolWidgetConfigActivity` | spouštěč ji volá přes `APPWIDGET_CONFIGURE` | ID widgetu, které nepatří `WolWidgetReceiver`, aktivitu hned zavře; zařízení vybírá uživatel, nic se neposílá |
| `androidx.glance.appwidget.GlanceRemoteViewsService` (knihovna) | seznamy ve widgetech | `BIND_REMOTEVIEWS` (jen systém) |
| `androidx.work.impl.background.systemjob.SystemJobService` (knihovna) | JobScheduler spouští práci Glance | `BIND_JOB_SERVICE` (jen systém) |

`wol.widget.WolWidgetReceiver` je od revize kola 1 **neexportovaný** (`exported=false`): AppWidget
broadcasty posílá systém, který je doručí i neexportovanému receiveru (dokumentace Glance „Declare a widget
in the manifest“ ho tak deklaruje, <https://developer.android.com/develop/ui/compose/glance/create-app-widget>,
přečteno 2026-12-01); cizí aplikace tak nemůže vyvolat zděděné obsluhy `GlanceAppWidgetReceiver`
(např. `DEBUG_UPDATE` s ID z intentu). Přidání, aktualizace a klepnutí ověřeny na emulátoru API 35.
Probuzení jde výhradně přes vlastní neexportovaný `wol.widget.WolWidgetWakeReceiver` (bez intent filtru)
explicitním broadcastem z `PendingIntent` widgetu (revize kola 3, dříve `actionRunCallback` Glance).
`androidx.work.impl.diagnostics.DiagnosticsReceiver` (exportovaný, chráněný `DUMP`) je z manifestu
odebrán. Neexportované knihovní komponenty (trampolíny a receivery Glance, `SystemForegroundService`,
`RescheduleReceiver` WorkManageru) zůstávají beze změny.

Další služby z manifestů knihoven přidaných s widgety (kontrola proti AAR 2026-12-02):

| Služba | Účel a přístup |
|---|---|
| `androidx.core.widget.RemoteViewsCompatService` | Adaptér kolekcí RemoteViews pro starší verze Androidu. Manifest modulu Core RemoteViews nemá intent filter ani explicitní export, služba je tedy interní. Deklaruje také `BIND_REMOTEVIEWS`. |
| `androidx.room.MultiInstanceInvalidationService` | Interní služba Room pro oznámení změn databáze mezi jejími instancemi, `exported=false`. |
| `androidx.work.impl.foreground.SystemForegroundService` | Interní služba WorkManageru pro práci na popředí, `exported=false`. Aktualizace widgetů tento režim nepoužívají. |

**Data na ploše a v liště.** Widget ukazuje jen název zařízení, tlačítko a stav („Odesláno HH:MM“,
„Není Wi-Fi“, „Zařízení smazáno“); MAC ani cíl paketu ne. Stav widgetu (ID a klíč zařízení, název, stav, čas, token rezervace)
leží v soukromém úložišti aplikace (Glance preferences, `allowBackup=false`). Popisek pinned zkratky je
název profilu nebo zařízení, který zvolil uživatel (pokud v něm uvede hostname, bude na ploše).
Dlaždice žádná data nezobrazuje: na zamčené obrazovce by unikla a SSID by bez polohy na pozadí stejně
nedostala (WifiInfo bez viditelné aktivity vyžaduje polohu na pozadí; [Android: poloha na pozadí](https://developer.android.com/develop/sensors-and-location/location/background)). `ACCESS_BACKGROUND_LOCATION` zůstává zakázané.

**Běh na pozadí.** Widget nemá periodickou aktualizaci (`updatePeriodMillis=0`). Překresluje se po
klepnutí uživatele a po změně seznamu WoL zařízení v aplikaci. Odeslání z widgetu běží v receiveru
`WolWidgetWakeReceiver` (goAsync) se společným limitem 8 s od vstupu do akce (čtení stavu, načtení zařízení,
SENDING, odeslání i zápis výsledku; 1,5 s rezerva na zápis; rozpětí opakování max. 4 s), bez kontroly
probuzení. Klepnutí nese v data URI intentu ID widgetu, klíč zařízení a revizi, se kterou bylo tlačítko
vykresleno. Android rozlišuje `PendingIntent` podle data URI, takže každé vykreslení má vlastní
`PendingIntent` a překreslení pro zařízení B nemůže přepsat extras `PendingIntent`u, který drží starší
vykreslení pro A (Glance je vytváří s `FLAG_UPDATE_CURRENT`; dříve sdílené `actionRunCallback`); v jedné transakci nad preferences widgetu se
rezervace přijme jen při shodě obojího a revize se zvýší. Druhý callback téhož vykreslení (dvojí klepnutí,
Android je doručuje postupně), opožděný callback staršího vykreslení i tlačítko vykreslené pro zařízení A
po výběru B se odmítnou a widget se jen překreslí. Odesílání se zastaví před dalším paketem, jakmile
rezervace zmizí (nový výběr, smazání). Na Androidu se socket nejdřív připraví (DNS, otevření, bind) a
poslední kontrola rezervace i zápis do socketu proběhnou v jedné transakci stavu widgetu
(`GuardedPacketSender`, `PacketWriteGuard`): změna vazby proběhne celá před zápisem (nic se nepošle), nebo
počká na jeho konec. Výsledek zapíše jen držitel tokenu do aktuálního stavu. Zápis výsledku
dostane skutečný zbývající čas (zápis před překreslením); bez času rezervace vyprší po 15 s (wall-clock,
posun hodin zpět ji uvolní hned) a další klepnutí ji převezme.
Odebrané `RECEIVE_BOOT_COMPLETED` má přijatý dopad: po restartu telefonu WorkManager nepřeplánuje
čekající práci (Glance relace se obnoví při příští aktualizaci widgetu); NetKit žádnou plánovanou práci nemá.

**Smazání a nahrazení záznamu.** Smazaný profil nebo zařízení zakáže svou pinned zkratku s hláškou
(`disableShortcuts`); widget smazaného zařízení přejde do stavu „Zařízení smazáno, klepněte pro výběr“
a nikdy se nepřepne na jiné zařízení. WoL zkratka i widget jsou vázané na klíč zařízení (ID + MAC + čas
vytvoření): zařízení se stejným ID, ale jinou MAC nebo časem (např. CSV import `webb-<n>` po smazání)
je jiné zařízení — zkratka zůstane zakázaná a widget chce nový výběr. Změna MAC existujícího
zařízení se chová stejně (bezpečná varianta).

## Widget stavu sítě (zadání 37, 2026-12-01)

Žádné nové oprávnění ani závislost (Glance a WorkManager ze zadání 36). `ACCESS_BACKGROUND_LOCATION`
zůstává zakázané; widget ho nepotřebuje, protože SSID nikdy nečte sám.

**Komponenty.** `netstatus.NetStatusWidgetReceiver` je neexportovaný (stejně jako WoL widget, AppWidget
broadcasty doručuje systém). Obnovení jde od zadání 55 jen přes neexportovanou průhlednou aktivitu
`netstatus.NetStatusRefreshActivity` (dříve receiver `NetStatusRefreshReceiver`, odstraněn) bez intent
filtru, spuštěnou přímo `PendingIntent`em widgetu (`actionStartActivity`, žádná trampolína); data URI
`netkit-netstatus://refresh/<ID widgetu>` dává každému widgetu vlastní identitu `PendingIntent`u a nenese
nic dalšího. Aktivita ověří, že ID patří providerovi `NetStatusWidgetReceiver`, jinak hned skončí; je
`noHistory`, `excludeFromRecents`, vlastní `taskAffinity`, bez UI. Exportovaná je jen
konfigurační aktivita (spouštěč ji volá přes `APPWIDGET_CONFIGURE`):

| Komponenta | Proč exportovaná | Ochrana |
|---|---|---|
| `netstatus.NetStatusWidgetConfigActivity` | spouštěč ji volá přes `APPWIDGET_CONFIGURE` | ID widgetu, které nepatří `NetStatusWidgetReceiver`, aktivitu hned zavře; mění dvě volby a styl widgetu; po Uložit v popředí přečte SSID / zjistí veřejnou IP jen se zapnutými volbami (níže) |

Hlídá `ManifestExportsTest` (sloučené manifesty).

**Lokální snímek.** `noBackupFilesDir/netstatus_widget.json` (atomický zápis přes dočasný soubor, mimo
zálohu, `allowBackup=false`, přísný kodek se schématem, limit 16 KiB; poškozený soubor = prázdný stav
s vypnutými volbami). Obsah: volby, čas a hodnoty posledního měření z popředí (frekvence → kanál a pásmo,
RSSI, link rx/tx), šířka kanálu z analyzátoru (jen pro stejnou primární frekvenci), RTT brány z Přehledu,
poslední speedtest (down/up/ping, čas), od zadání 55 mobilní část datové SIM (operátor max. 40 znaků,
standard, RSRP/RSRQ/SINR — bez ID buňky, PCI, ARFCN či IMSI) a poskytovatel veřejné IP (max. 64 znaků),
volitelně SSID a veřejná IP. Každá část má vlastní čas. Zdroje:
Přehled (živá telemetrie), dokončený speedtest a analyzátor Wi-Fi — vždy jen při aplikaci v popředí. Zápis
měření nejvýš 1× za 30 s (první hned, zbytek jedním dozápisem v rozsahu procesu); volby, mazání a ruční
obnovení se zapisují hned. Od zadání 55 se hned zapisují i nové SSID, veřejná IP s poskytovatelem, změna
sítě (Wi-Fi ↔ mobilní, frekvence, operátor/standard), nový speedtest, šířka a první brána a při odchodu
z Přehledu se čekající část dozapíše (`flush`) — dřív se SSID a IP čekající na dozápis ztratily, když systém
proces zmrazil (příčina chyby „SSID/IP se nezobrazují“, `docs/funkce/widgety.md` §3). Starší část nikdy nepřepíše novější. Nic se neodesílá.
Revize kolo 1: každý zápis, mazání i změna volby běží pod jedním zámkem a kontrola soukromí (poloha,
zjišťování veřejné IP) se čte uvnitř něj těsně před zápisem — zápis, který kontrolu provedl dřív, už nemůže
přepsat smazání po odebrání oprávnění. Přehled smaže kopii veřejné IP až po uložení vypnutého nastavení.
Čekající části se slučují podle pořadí nabídnutí (monotónní čas), ne podle hodin; uložená část s časem
v budoucnosti (posun hodin zpět, tolerance 5 min) je nedůvěryhodná a další měření ji nahradí.

**SSID (volba, výchozí vypnutá).** Ukládá se jen SSID přečtené Přehledem nebo speedtestem v popředí,
a jen když je volba zapnutá **a** aplikace má `ACCESS_FINE_LOCATION`. Měření v popředí bez čitelného SSID
uložené SSID smaže. Vypnutí volby nebo chybějící oprávnění k poloze uložené SSID **smaže**; kontrola běží
při každém startu procesu aplikace (`NetKitApplication.onCreate`), při každé aktualizaci widgetu
(`provideGlance`) a při každém zápisu. Odebrání oprávnění v systému proces aplikace ukončí, takže smazání
proběhne při příštím startu nebo aktualizaci widgetu (ověřeno na emulátoru, report 41). Na zamčené
obrazovce (hostitel s kategorií `keyguard`, Android 15+) widget SSID ani veřejnou IP nezobrazí nikdy.

**Veřejná IP (volba, výchozí vypnutá).** Perzistentní kopie poslední hodnoty a poskytovatele (cache
`PublicIpRepository` je jinak jen v paměti). Ukládá se jen při zapnuté volbě a zapnutém
zjišťování veřejné IP v Přehledu (`isLookupEnabled`); vypnutí zjišťování v Přehledu kopii hned smaže.
Zdroj: Přehled v popředí, a od zadání 55 také klepnutí na obnovení a Uložit v konfiguraci widgetu —
tehdy aplikace (v popředí, průhledná aktivita) zjistí IP **stejnou cestou jako Přehled** (tok
[D15](public/data-toky.md#d15): HTTPS Cloudflare trace + DNS TXT Team Cymru), jen se zapnutou volbou
widgetu i zjišťováním v Přehledu, limit 12 s. Bez klepnutí widget nic nezjišťuje ani neposílá (D33 §6;
evidence [D26](public/data-toky.md#d26)).

**Obnovení z widgetu.** Od zadání 55 (průhledná aktivita v popředí) navíc: se zapnutou volbou SSID a
oprávněním `ACCESS_FINE_LOCATION` přečte SSID (`WifiManager.connectionInfo` — systém to zaznamená jako
přístup k poloze a může ukázat indikátor; uloží se jen přečtené SSID, nečitelné uložené nesmaže), se
zapnutou volbou veřejné IP zjistí IP (výše). Bez těchto voleb platí beze změny odstavec níže: bez polohy
a bez provozu. Přijatý kompromis: bod 2.0 „po obnovení nesvítí indikátor polohy“ platí jen s vypnutou
volbou SSID; alternativou by byla poloha na pozadí, kterou D33 §6 zakazuje.

Rádiová část (bez polohy, bez provozu): ikona obnovení přečte jen RSSI, frekvenci a link rx/tx:
API 31+ jednorázovým `ConnectivityManager.getNetworkCapabilities` bez `NetworkCallback`, tedy bez
`FLAG_INCLUDE_LOCATION_INFO` — platforma SSID/BSSID redigovala bez kontroly polohy. API 29–30
`NetworkCapabilities` `WifiInfo` nenese, zdrojem je `WifiManager.connectionInfo` (bere se jen rádiová část;
systém tam může svou kontrolu polohy provést — přijaté omezení starých verzí). Žádný soket, DNS ani HTTP;
SSID, brána, speedtest a veřejná IP zůstanou ze snímku s vlastním časem. Celé obnovení (čtení 3 s, zápis,
překreslení) má limit 8 s od startu aktivity (`NET_STATUS_REFRESH_BUDGET_MS`). Na emulátoru ověřeno
bez záznamu kontroly polohy v AppOps a bez jediného paketu UID aplikace (fáze `netstatus-widget`).

**Běh na pozadí.** `updatePeriodMillis=0`, žádná periodická práce, služba ani alarm. Widget se překreslí po
zápisu snímku a po obnovení. Stáří signálu je `Chronometer` v RemoteViews: počítá na ploše sám, bez
probouzení aplikace; ostatní části mají absolutní čas (relativní text by bez překreslování lhal). Snímek
starší 24 h ukáže při nejbližším překreslení šedý stav „Otevři NetKit pro měření“ s časem posledního měření.

**Styly a náhledy widgetů (zadání 55).** Styl každého widgetu je v SharedPreferences `widget_styles`
(`style.<appWidgetId>` a `style.default`, jen název stylu a krytí, nic citlivého); `onDeleted` záznam
smaže, `allowBackup=false` a konfigurační záloha widgety nezahrnuje. Generované náhledy výběru widgetů
(`setWidgetPreviews`, API 35+) a `previewLayout`/`previewImage` obsahují jen syntetická data (SSID
`NetKit-5G`, IP `203.0.113.7` z dokumentačního rozsahu, zařízení „PC“), nikdy skutečné hodnoty.
Žádné nové oprávnění, služba ani WorkManager úloha; `ManifestExportsTest` hlídá, že receiver obnovení
zmizel a nová aktivita není exportovaná.

## Widgety Mobilní síť a Veřejná IP (zadání 55, řez S3, 2026-12-02)

Žádné nové oprávnění, žádná nová závislost, žádný WorkManager, `updatePeriodMillis="0"`. Kontrola:
`ManifestExportsTest` (sloučené manifesty).

**Komponenty.** `cellular.widget.CellWidgetReceiver` a `publicip.widget.PublicIpWidgetReceiver` jsou
neexportované (AppWidget broadcasty doručuje systém). Klepnutí jdou jen přes neexportovanou průhlednou
`widget.NetWidgetActionActivity` bez intent filtru (stejný vzor jako `NetStatusRefreshActivity`: `noHistory`,
`excludeFromRecents`, vlastní `taskAffinity`, bez UI, spuštěná přímo `PendingIntent`em widgetu, žádná trampolína).
Data URI `netkit-widget://<cell|publicip>/<refresh|copy>/<ID widgetu>` nenese nic dalšího; přísný parser
(`parseNetWidgetActionData`) odmítne cokoli jiného včetně „copy“ u mobilního widgetu a aktivita ověří, že ID patří
providerovi daného druhu, jinak hned skončí. Exportovaná je jen sdílená konfigurační aktivita:

| Komponenta | Proč exportovaná | Ochrana |
|---|---|---|
| `widget.NetWidgetConfigActivity` | spouštěč ji volá přes `APPWIDGET_CONFIGURE` (oba widgety) | druh widgetu určí provider ID; ID jiného providera aktivitu hned zavře; mění jen styl; po Uložit v popředí přečte mobilní signál / zjistí veřejnou IP (jen se zapnutým zjišťováním) |

**Mobilní síť.** Snímek `noBackupFilesDir/cell_widget.json` (atomický zápis, přísný kodek se schématem, limit
8 KiB, mimo zálohu). Obsah na SIM: slot (index Androidu), příznak datové SIM, operátor (max. 40 znaků, bez řídicích
znaků), standard, příznak agregace (4G+), RAT měření, RSRP/RSCP/RSSI, RSRQ, SINR a čas hlášení signálu; dále režim
letadlo, „bez SIM“ a zda by oprávnění k telefonu ukázalo víc. Od 2.1.1 může snímek uchovat také technologii a číslo
pásma primární buňky, příznak odhadu a vlastní čas zjištění ze stavu služby (D34). **Nikdy** ID buňky (ECI/NCI), TAC, PCI, ARFCN,
MCC/MNC, IMSI, ICCID, `subscriptionId` ani číslo — detail buňky (D31) zůstává jen v paměti Přehledu, widget ho
nepřebírá. Zdroje: Přehled v popředí (stav `CellularMonitor`, zápis hned při změně struktury — SIM, operátor,
standard, pásmo, letadlo — jinak nejvýš 1× za 30 s, zbytek při odchodu z Přehledu) a klepnutí na obnovení / Uložit:
`CellularMonitor` krátce (max. 2,5 s) v popředí, tedy `TelephonyCallback` (signál, display info, service state; na
API 31+ bez oprávnění, `ServiceState` bez polohy vynechá jméno operátora ze sítě a použije se `getNetworkOperatorName`).
Poloha se nečte, žádný síťový provoz (fáze `net-widgets`: čítač odeslaných paketů UID se při obnovení nezmění). Hodnota převzatá ze staršího čtení (SIM bez hlášení) si nese vlastní čas.
Zamčená obrazovka: stejná kresba — neukládají se žádné identifikátory buňky a operátora ukazuje i stavový řádek
zamčené obrazovky.

**Veřejná IP.** Snímek `noBackupFilesDir/publicip_widget.json` (atomický zápis, přísný kodek, limit 4 KiB, mimo
zálohu): IPv4 a IPv6 jen jako veřejné numerické adresy (`classifyPublicAddress`), ASN, poskytovatel zkrácený na
64 znaků (jako snímek Stavu sítě, aby se výsledek tiše nezahodil), typ sítě, čas dotazu a čas posledního
neúspěšného obnovení (starší adresa si drží vlastní čas). Zdroje: výsledek Přehledu (D15), výsledek obnovení Stavu
sítě a klepnutí na widget / Uložit — vždy aplikace v popředí, nikdy na pozadí. **Zjišťování vypnuté v Přehledu:**
klepnutí nic neodešle, widget ukáže „Zjišťování vypnuto“; kopie se smaže při vypnutí v Přehledu, při každé
aktualizaci widgetu a při startu aplikace a každý zápis čte nastavení pod zámkem souboru těsně před zápisem.
**Zamčená obrazovka:** jen „Skryto na zamčené obrazovce“ (adresa, poskytovatel ani typ sítě, ani v TalkBack
souhrnu); klepnutí tam jen otevře Přehled. **Kopírování** vloží uloženou adresu do schránky (`ClipData` bez
příznaku citlivosti — veřejná IP je vidět každému serveru, na který se telefon připojí); Android 13+ zobrazí vlastní
potvrzení, starší verze krátký toast. Náhledy ve výběru i v konfiguraci jen dokumentační adresy (RFC 5737/3849)
a AS64500.

## Wi-Fi rozšíření (zadání 38, 2026-12-01)

- **Žádné nové oprávnění.** Export skenu a záznamu obchůzky jde jen přes systémový výběr
  souboru (`ACTION_CREATE_DOCUMENT`); kód země čte `TelephonyManager.getNetworkCountryIso()`,
  které oprávnění nevyžaduje (`docs/zavislosti.md`, ověřeno 2026-12-01).
- Exportované soubory obsahují identifikátory okolních sítí (SSID, BSSID, výrobce) a u záznamu
  obchůzky i značky míst. Před uložením je vždy dialog s varováním; nic se neodesílá. SSID a
  značky jsou nedůvěryhodný text: CSV je uzavírá do uvozovek a text začínající `= + - @`, TAB
  nebo CR dostane prefix `'` (CSV injection); JSON escapuje knihovna. Při selhání zápisu se právě
  vytvořený dokument smaže.
- Záznam obchůzky běží jen při otevřeném Přehledu a aplikaci v popředí, data jsou jen v paměti
  (max. 7200 vzorků), žádná služba ani práce na pozadí. Připnutí AP jsou také jen v paměti.

## Cíle nástrojů, TCP ping, MAC → výrobce (zadání 48, 2026-12-02)

- **Žádné nové oprávnění ani závislost.** TCP ping používá existující `INTERNET` a stejný
  socket vázaný na síť jako kontrola portů; MAC → výrobce je offline nad přibaleným IEEE OUI.
- Historie (10) a oblíbené (30) cíle jsou jen v `files/datastore/lan-tools.json`
  (`allowBackup=false`), nic se neodesílá. Automatická historie URL **neukládá query ani
  fragment** (tokeny v URL); oblíbená URL se uloží celá, protože ji uživatel výslovně označil.
  Hodnoty s řídicími/formátovacími znaky nebo mezerami se neuloží, popisek se sanitizuje.
  „Vymazat historii“ maže jen historii, oblíbené ne.
- TCP ping je nástroj na jeden cíl: stejné potvrzení cíle mimo vlastní síť jako Ping,
  nejvýše 1 spojení naráz a 1 pokus za sekundu, počet max. 1000 (prázdný = do zastavení
  tlačítkem). Nejde o zátěžový test ani SYN flood; připomínka „jen vlastní síť“ platí dál.
- Vložený výpis MAC tabulky je nedůvěryhodný text: limit 64 KiB / 2000 řádků se kontroluje před
  parsováním, výsledek obsahuje jen kanonické MAC; jména výrobců jdou do exportu přes stávající
  CSV ochranu proti vzorcům.

## SSH produktivita: snippety, log, `-L`/`-D`, ProxyJump (zadání 41, 2026-12-01)

Žádné nové oprávnění ani závislost: forwardy používají existující `INTERNET`
(loopback `ServerSocket` a JSch kanály), log jde přes SAF (`ACTION_CREATE_DOCUMENT`,
bez přístupu k úložišti).

- **Naslouchání jen na loopbacku.** `-L` (`LocalForwardServer`) i `-D` (`Socks5Server`)
  bindují literál `127.0.0.1` (žádný wildcard ani překlad jména), jen po dobu relace; zavření relace porty uvolní. Na emulátoru ověřeno odmítnutím spojení na
  externí IPv4 rozhraní (fáze `ssh-forward`). Riziko, které zůstává: **kterákoli aplikace
  v telefonu** se může na loopback port během relace připojit (confused deputy).
  `-D` proto ve výchozím stavu vyžaduje RFC 1929 přihlášení s náhodným heslem pro relaci
  (20 znaků z `SecureRandom`, porovnání v konstantním čase, jen v paměti/stavu UI, kopie do
  schránky jako citlivý obsah, nikdy uloženo ani exportováno); „bez přihlášení“ je výslovná
  volba v profilu s varováním. `-L` autentizovat nelze (protokol cílové služby), proto editor
  i stav relace jasně varují, že port je během relace dostupný všem aplikacím v telefonu,
  a forward existuje jen po dobu relace; souběžných klientů je nejvýše 32.
  Omezení na vlastní UID nejde: [`ConnectivityManager.getConnectionOwnerUid`](https://developer.android.com/reference/android/net/ConnectivityManager#getConnectionOwnerUid(int,%20java.net.InetSocketAddress,%20java.net.InetSocketAddress))
  (API 29+) podle oficiální dokumentace (ověřeno 2026-12-01) vyhazuje `SecurityException`,
  pokud volající není aktivní `VpnService` aktuálního uživatele; běžná aplikace tedy vlastníka
  příchozího loopback spojení zjistit nemůže. Remote `-R`, agent a X11 forwarding se
  neimplementují.
- **SOCKS5 jako nedůvěryhodný vstup.** Parser v `commonMain` má pevné limity (pozdrav
  ≤ 257 B, požadavek ≤ 262 B, doména ≤ 253 znaků jen `[A-Za-z0-9._-]`, port ≠ 0), jen
  CONNECT bez autentizace; server má limit 32 klientů, handshake 10 s a vlastní vlákna.
  Chybová hláška SSH serveru se klientovi nepředává (jen kód 05).
- **ProxyJump** ověřuje klíč serveru **pro každý skok zvlášť** stejnou politikou jako
  přímé spojení (TOFU, změněný klíč vždy odmítnut a zaznamenán do `rejectedHostKeys`);
  přihlášení k cíli nikdy neproběhne, pokud selže ověření klíče cíle. Každý skok má
  vlastní instanci JSch a vlastní tajemství z Keystore; dialog hesla jmenuje skok.
  Řetěz max. 3 skoky, cyklus a chybějící profil se odmítnou před spojením.
- **Log relace** je opt-in pro jednu relaci, s upozorněním na citlivý obsah; soubor
  vybírá uživatel. Do logu jde jen výstup serveru (echo psaného textu včetně případně
  vypsaných hesel), nikdy hesla z dialogů ověření. Escape sekvence se neukládají; limit
  50 MiB, zápis mimo hlavní vlákno, při zahlcení se log zastaví (paměť neroste).
- **Import snippetů** nesmí potichu změnit příkaz pod známým názvem: nové a změněné snippety
  z importu mají `sendEnter = false`, náhled ukáže starý i nový text a změnu je nutné výslovně
  potvrdit; stejný text zachová místní volbu Enter.
- **Snippety nejsou tajemství**: ukládají se nešifrovaně v `ssh.json` a exportují se.
  Text, který vypadá jako heslo/community/token, vyvolá varování před uložením. Nesmí
  obsahovat řídicí znaky (nevznikne skrytý Enter ani ESC sekvence); Enter přidá jen volba.
- Testy používají jen loopback fixture (`tools/testsrv/`) s klíči a heslem generovanými
  za běhu; fixture povolí `direct-tcpip` jen na své vlastní loopback porty (echo 18084,
  druhý SSH 22223) a nic nespouští.

## Systém a nastavení (zadání 46, 2026-12-01)

Žádné nové oprávnění ani knihovna (`ManifestExportsTest` hlídá seznam oprávnění beze změny).

- **Displej zapnutý během měření** je `View.keepScreenOn` (příznak okna `FLAG_KEEP_SCREEN_ON`),
  ne wake lock: platí jen pro zobrazené okno NetKitu v popředí, po skončení měření, odchodu
  z obrazovky nebo vypnutí volby se uvolní. `WAKE_LOCK` z WorkManageru zůstává odebraný.
- **Jazyk aplikace** ukládá systém (`LocaleManager`, Android 13+); NetKit ho nikam neodesílá.
  `android:localeConfig` generuje AGP jen s `cs` a `en`.
- **Predictive back** (`android:enableOnBackInvokedCallback="true"`) nemění exportované
  komponenty; zpět z jiné záložky vede na Přehled, na Přehledu aplikaci jen odsune do pozadí.
- **Soubor nastavení** `filesDir/datastore/settings.json` (motiv, displej): bez osobních údajů,
  mimo zálohy (`allowBackup=false`), přísný parser s limitem 4 KiB a hloubky JSON; poškozený
  soubor nahradí výchozí hodnoty.
- **Resety souhlasů** mění jen lokální stav: zapomenutí souhlasů automatického hledání v LAN
  smaže uložené odpovědi všech sítí (klíč instalace a časy hledání zůstávají), takže se aplikace
  znovu zeptá; „Zobrazit znovu“ u NDT7 vrátí upozornění M-Lab před dalším testem. Online dotazy
  (veřejná IP, poskytovatel) jsou přepínač se stejným úložištěm jako karta Přehledu; reset
  na výchozí „zapnuto“ se záměrně nedělá, aby reset souhlasů nikdy nezapnul odesílání dat.
- **Mazání historie** (rychlost, iperf3) a zapomenutí posledního serveru iperf3 přepisuje
  `speedtest.json` atomicky přes stávající `SpeedStore`; mazání historie vyžaduje potvrzení.
## SSH na pozadí a SFTP (zadání 42, 2026-12-02)

**Typ služby na popředí.** Ověřeno v oficiální dokumentaci
[Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types)
a [Android 15 behavior changes — dataSync timeout](https://developer.android.com/about/versions/15/behavior-changes-15#datasync-timeout)
(přečteno 2026-12-02):

| Kandidát | Co dokumentace říká | Hodnocení pro interaktivní SSH terminál |
|---|---|---|
| `dataSync` | přenos dat (upload/download, záloha, import/export, fetch); aplikace s targetSdk 35 mají limit **6 h za 24 h**, pak `onTimeout` a služba musí skončit | terminál není přenos dat; NetKit má targetSdk 35, takže by relace po 6 h spadla; použití pro interaktivní relaci by bylo zavádějící vůči Google Play |
| `remoteMessaging` | „Transfer text messages from one device to another“ (kontinuita zpráv mezi zařízeními) | jiný účel (messaging), neodpovídá |
| `connectedDevice` | interakce s externími zařízeními přes Bluetooth/NFC/IR/USB **nebo síť**; předpoklad např. `CHANGE_WIFI_STATE` (NetKit ho má) | technicky splnitelné, ale účel je párované externí zařízení, ne vzdálený server v síti; posun významu riskuje zamítnutí |
| `shortService` | jen ~3 min | nestačí |
| **`specialUse`** | „Covers any valid foreground service use cases that aren't covered by the other types“; povinná `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE">` s volným popisem, který **posuzuje Google Play při odeslání aplikace** | **zvoleno**: žádný jiný typ nepokrývá uživatelem otevřenou interaktivní relaci; bez časového limitu; bez runtime předpokladu |

Manifest: `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`; služba
`.ssh.SshSessionService` `exported=false`, bez intent filtru, `foregroundServiceType="specialUse"`,
subtyp „Interactive terminal session opened by the user to their own server or device: SSH (and SFTP
transfer within it), Telnet or USB serial console…“ (po integraci zadání 44 jedna služba pro všechny transporty). `startForeground(…, FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` na API 34+.

**Dopad na Google Play (fáze 2, `publikace-play.md`).** Aplikace s targetSdk 34+ musí v Play Console
(Policy → App content) deklarovat typy služeb na popředí a pro `specialUse` popsat případ použití, obvykle
s videem; reviewer může typ odmítnout. Připravený text: služba běží jen během uživatelem otevřené SSH
relace k jeho serveru, ukazuje trvalé oznámení s počtem relací a „Odpojit vše“ a končí s poslední relací.
Pokud by Play `specialUse` odmítl, náhradou je bez služby (limit 5 min jako dřív); `dataSync` ne (6 h).
GitHub/web distribuce (D9) deklaraci nepotřebuje.

**Kdy služba běží.** Po celou dobu, kdy existuje aspoň jedna živá relace (připojování nebo připojeno),
a jen když jsou povolená oznámení (`POST_NOTIFICATIONS` na API 33+ a oznámení aplikace zapnutá).
Zvoleno místo „jen na pozadí“: start služby na popředí z pozadí Android 12+ zakazuje
(`ForegroundServiceStartNotAllowedException`), kdežto relace vzniká vždy klepnutím ve viditelné aplikaci;
služba proto startuje při připojení a končí s poslední relací (`stopForeground` + `stopSelf`), také při
zániku ViewModelu. `START_NOT_STICKY`: smrt procesu ukončí všechna spojení, obnovená služba by nic nechránila.
Služba sama spojení nedrží; je to jen oznámení a priorita procesu (spojení vlastní `SshViewModel`).

**Oprávnění k oznámením.** Runtime dotaz jen jednou, při prvním připojení (příznak v soukromých
preferencích). Odmítnutí: služba neběží, relace na pozadí končí po 5 min jako dřív a nad terminálem je
varování s odkazem do nastavení oznámení aplikace. Povolení později v nastavení se projeví při návratu
do aplikace.

**Oznámení a zamčená obrazovka.** Kanál `ssh_sessions` s nízkou důležitostí, `VISIBILITY_PRIVATE`
a veřejná verze bez detailů („NetKit: relace terminálu běží“; od zadání 44 společné pro SSH, Telnet i USB). Soukromá verze ukazuje počet relací a názvy
profilů (zkrácené), **nikdy host, IP ani uživatele** — pozor: pokud uživatel pojmenuje profil adresou,
uvidí ji v odemčeném oznámení. Klepnutí otevře záložku SSH přes whitelist cíl `ssh` (`AppTarget.Ssh`,
nic nespouští). Akce „Odpojit vše“ je neměnný (`FLAG_IMMUTABLE`) explicitní `PendingIntent` na
neexportovanou službu; jiná aplikace ji vyvolat nemůže.

**Zbývající omezení.** Zavření aplikace z přehledu posledních (nebo Zpět na kořenové obrazovce, které
aktivitu ukončí) relace ukončí — spojení patří aktivitě; služba tím také skončí. Výrobci (MIUI/HyperOS
na testovacím telefonu) mohou i službu na popředí agresivně omezovat; ověřuje fyzický checklist.

**SFTP prohlížeč.** Kanál `sftp` na již ověřené relaci (stejná kontrola klíče serveru a přihlášení,
žádné nové spojení, žádné nové oprávnění; soubory jen přes SAF, který vybírá uživatel).

- *Cesty:* každý zobrazený adresář je odpověď serveru na `realpath`; „o úroveň výš“ posílá `<adresář>/..`
  jen do `realpath`, nikdy do operace. NetKit přijme jméno dlouhé 1–255 znakových jednotek UTF-16 jako jediný prvek cesty.
  Vyřadí `.`, `..` a jména obsahující `/`, C0 nebo DEL. Výpis uvede počet vyřazených položek.
  V přijatém jménu zobrazí C1, směrové a vybrané skryté formátovací znaky jako `?`.
  Souborové operaci předá původní jméno. Symlinky se zobrazují jako odkazy, otevření a stažení je sleduje na serveru.
- *Glob:* JSch rozbaluje `*`/`?` ve většině cest; NetKit je escapuje, jinak by smazání souboru `*`
  smazalo celý adresář (test na fixture).
- *Nahrání nikdy nepřepíše (bezpečnostní kontrola commitu, TOCTOU):* data jdou do náhodného
  `.netkit-upload-<96 bit>.part` ve stejném adresáři, cílové jméno dostanou přes `hardlink@openssh.com`
  (`link(2)` selže, když cíl existuje); bez hardlinku přes čisté `SSH_FXP_RENAME`, které SFTP v3
  definuje jako nepřepisující. **JSch 2.28.0 posílá místo RENAME rozšíření `posix-rename@openssh.com`
  (přepisuje), kdykoli ho server nabízí** (ověřeno v bajtkódu `ChannelSftp.rename`/`sendRENAME`
  2026-12-02); server s posix-rename bez hardlinku se proto pro nahrání odmítne („nepodporováno“).
  Zrušení nebo chyba maže jen vlastní dočasný soubor, nikdy cíl. **Přejmenování souboru i odkazu**
  (revize kolo 1) jde stejnou cestou: hardlink + smazání starého jména, bez hardlinku čisté RENAME jen
  na serveru bez posix-rename, jinak odmítnuto („nepodporováno“). Složku nelze hardlinkovat: má kontrolu
  existence a na serveru s posix-rename může `rename(2)` v okně mezi kontrolou a přejmenováním nahradit
  jen **prázdnou** složku (soubor ani neprázdnou složku ne) — zbytkový případ bez ztráty dat.
  Přepsání existujícího souboru aplikace nenabízí.
- *Limity:* soubor max. 2 GiB (kontrola ohlášené velikosti i během kopírování), výpis max. 5000 položek,
  přenos mimo hlavní vlákno, stažení při chybě smaže vytvořený dokument.
- *Zrušení a visící protistrana (revize kolo 1):* „Zrušit“ nejdřív požádá kopírovací smyčku (po 32 KiB);
  když do 2 s neskončí, kanál SFTP i stream SAF se zavřou z jiného vlákna. Každá operace má hlídač
  nečinnosti 30 s (žádný bajt ani odpověď) se stejným zásahem → „SFTP spojení selhalo“. Prohlížeč je
  hned použitelný na novém kanálu; zaseknuté vlákno už nesmí měnit stav ani si ponechat kanál (generace).
  Zavření prohlížeče během otevírání kanálu kanál otevřený po zavření hned uvolní. Stream, úklid
  dokumentu, hodiny nečinnosti i požadavek „Zrušit“ patří jedné operaci (`SftpRun`), takže pozdě vrácené
  vlákno nemůže sáhnout na další stahování a dokončené zrušení neukončí další obnovení výpisu; kanál,
  stream a smazání dokumentu se po přerušení zavírají nezávisle (revize kolo 2). Zavřené kanály se
  odregistrují z relace (`JschConnection.releaseSftp`), dlouhá relace se službou je nehromadí. Hláška serveru se nezobrazuje ani neloguje (pevné kategorie chyb). Přenos běží dál
  na pozadí v rámci služby relace.
- *Mazání* vždy s potvrzením; složka jen prázdná (`rmdir`), u odkazu se maže odkaz, ne cíl.

Testy: loopback fixture (`tools/testsrv/m1_fixture.py`) má SFTP sandbox s kořenem v soukromém
adresáři fixture; `realpath` a každá operace kontrolují, že skutečná cesta zůstává v kořeni (symlink
ven = `PERMISSION_DENIED`). Fixture nabízí `posix-rename` i `hardlink` jako OpenSSH.

## Telnet a USB konzole na Androidu (44)

Telnet používá TCP na cíl vybraný uživatelem. Odposlech nebo změna přenášených přihlašovacích údajů a příkazů
je možná po celé trase. Připojení i opětovné připojení zobrazí cílový host, port a varování.
Potlačení varování patří konkrétnímu profilu. Změna hostu či portu jej obnoví. Heslo se zadává
do živého terminálu při výzvě protistrany. Profil nemá pole pro heslo a Telnet nenabízí záznam relace do souboru.
Síťová politika HTTP ani kontrola certifikátů HTTPS ostatních nástrojů se kvůli Telnetu neuvolňuje.

USB host je volitelná hardwarová feature. Uživatel vybírá převodník i port při každém otevření relace.
Android rozhoduje o přístupu ke konkrétnímu zařízení. Explicitní jednorázový immutable PendingIntent
míří na neexportovaný receiver. Výsledek probudí jen čekající žádost podle unikátního URI. Před otevřením
aplikace znovu kontroluje systémové oprávnění a přítomnost zařízení. Připojení kabelu samo relaci neotevře.
BREAK je ruční akce během otevřené sériové relace a může přerušit činnost připojeného zařízení.
Lokální echo (zadání 72, výchozí vypnuto) ukazuje psaný text včetně hesel na displeji. Do logu relace nejde.

SSH, Telnet a sériová linka sdílejí jednu službu typu `specialUse` (§ SSH na pozadí a SFTP; subtyp v manifestu
jmenuje SSH včetně SFTP, Telnet i USB), společný limit čtyř živých relací a akci „Odpojit vše“.
SFTP je jen nad SSH relací (`JschConnection`); u Telnetu a sériové linky se nenabízí.
Ve veřejné verzi oznámení na zamčené obrazovce je jen informace o běžící relaci. Soukromá verze
může zobrazit názvy profilů. Bez služby platí dosavadní pětiminutový limit na pozadí.

## Identita AP při Wi-Fi 7 MLO

Přehled čte AP MLD jen s přesnou polohou a zapnutou službou polohy. Adresa a per-link údaje žijí v paměti. Poslední výsledky systémového skenu slouží pouze k přiřazení šířky podle stejného MLD, linky a frekvence. Tato data nevstupují do exportu obchůzky, logu ani historie. [Podmínky platformy](zavislosti.md#17-wi-fi-7-mlo-zadání-52)

## Sdílení výsledků (zadání 47, 2026-12-02)

- **Žádné nové oprávnění.** Kopírování jde do systémové schránky, sdílení přes `Intent.ACTION_SEND`
  (`text/plain`, systémový výběr), ukládání přes `ACTION_CREATE_DOCUMENT` (SAF). Nic se neodesílá
  samo; report se sestaví z hodnot, které Přehled už má (žádná nová sonda ani dotaz).
- **Diagnostický report:** SSID, BSSID a veřejná IP/ASN jsou ve výchozím stavu vypnuté. Přepínač
  „Zahrnout veřejné adresy“ platí i pro veřejně směrovatelné adresy vlastního rozhraní (globální IPv6,
  veřejná IPv4, veřejná brána, DHCP server a cíl latence brány); lokální rozsahy (RFC 1918, CGNAT,
  link-local, loopback, ULA) zůstávají (revize kolo 1, P1). Při mobilních datech/VPN se chybějící
  adresa aktivní sítě nedoplňuje z Wi-Fi (P2). Souhlas zahrnuje také jméno aktivního serveru Private DNS
  a endpoint iperf3 (host i port). Bez souhlasu může v reportu zůstat endpoint s číselnou lokální adresou.
  Přepínač je dostupný i při vypnutém online dotazu, pokud některý ze souhlasem chráněných údajů existuje.
- Report **neobsahuje** údaje o mobilní buňce (cell ID/ECI/NCI, TAC, PCI, ARFCN, operátora; D31 „jen
  lokálně“) ani tajemství SSH/SecureOn. Pojistky: test sériového deskriptoru a klíčů JSON
  (`DiagnosticReportTest.reportModelHasNoCellOrSecretFields`) a zdrojová kontrola, že soubory
  reportu nečtou `CellDetailViewModel`, `CellularState`, Keystore ani úložiště tajemství
  (`DiagnosticReportInputTest.reportSourcesDoNotReadCellDetailOrSecrets`).
- Texty jsou sanitizované jako LAN export (`sanitizeLanText`, adresy jen číselné, IPv6 kanonicky).
- **Kopírování dlouhým stiskem** (IP, brána, DNS, veřejná IP, BSSID, kanál): veřejná IP, BSSID a
  report s identifikátory mají na API 33+ `ClipDescription.EXTRA_IS_SENSITIVE` (systém náhled skryje).
  Schránku mohou číst jiné aplikace s fokusem nebo výchozí klávesnice — kopírování je volba uživatele.
- **Export seznamu zařízení:** varování v dialogu, sanitizace jmen/bannerů/UPnP, CSV buňky
  v uvozovkách s prefixem `'` pro `= + - @` (řídicí znaky jako TAB/CR už sanitizace nahradí mezerou).
  SSID do exportu nejde (jen rozsah sítě).
- **Sdílení výsledku měření:** SSID výchozí vypnuté; veřejná IP ani ISP v záznamu nejsou (D05).

## Zámek SSH

Volitelná brána před SSH, Telnetem, USB konzolí, správou klíčů a SFTP je při první instalaci vypnutá. Odemčení používá systémovou silnou biometrii nebo PIN, gesto či heslo obrazovky. Na API 29 AndroidX nepodporuje obě metody v jednom promptu. Aplikace zde používá samostatný prompt pro silnou biometrii a systémové potvrzení zámku zařízení. Zrušení, chyba nebo chybějící ověřovací metoda ponechá požadovanou akci neprovedenou. [Podporované kombinace na Androidu](https://developer.android.com/identity/sign-in/biometric-auth)

Platnost oprávnění se měří monotónními hodinami od úspěchu. Po zániku procesu je nutné nové ověření. Zámek se kontroluje také při připojení ze zkratky, otevření SFTP, zobrazení a kopírování hesla SOCKS5 a při dokončení exportu po návratu z výběru souboru. Probíhající spojení, forwardy a uživatelsky spuštěné přenosy mohou pokračovat na pozadí. Zkratka na ploše stále obsahuje uživatelem zvolený název profilu.

Brána chrání interakci v aplikaci. Existující AES klíč Android Keystore dál šifruje tajemství stejným způsobem. Navázáním tohoto klíče na autentizaci by změna registrace biometrie nebo systémového zámku mohla způsobit trvalou invalidaci klíče a ztrátu přístupu k uloženým heslům a privátním klíčům. Export profilů obsahuje jen povolená pole v2.

## Přenos konfigurační zálohy

Soubor vzniká na pokyn uživatele přes SAF. Čitelný dokument má identifikátor `netkit-backup-v1`,
šifrovaná obálka `netkit-backup-encrypted-v1`. PBKDF2-HMAC-SHA256 odvodí 256bitový klíč ze zadaného
hesla a náhodné 16B soli v 600 000 iteracích. AES-GCM používá čerstvé 12B IV, 128bitový tag
a ověřuje identifikátor formátu, KDF, počet iterací a šifru jako AAD. Čtečka před výpočtem KDF
vyžaduje přesné parametry verze 1. Špatné heslo a pozměněný ciphertext vedou ke stejné chybě.
Limit obálky je 6 MiB, rozbaleného JSON 4 MiB, vnořené SSH a WoL mají vlastní nižší limity.
Před parsováním se kontroluje UTF-8 a hloubka JSON.

Export vybírá konfigurační pole. Trezory SSH a SecureOn, lokální reference, klientské klíče, SOCKS
přihlašovací údaje, SNMP community, historie měření a souhlasy do souboru nevstupují. `knownHosts.publicKey`
je ověřitelný veřejný klíč **serveru**. Příkazy, poznámky a názvy pocházejí od uživatele. Export odmítne
rozpoznatelné vložené údaje, například příkaz nastavující SNMP community. Libovolné heslo napsané jako
volný text nelze spolehlivě rozpoznat, proto obrazovka před exportem připomíná kontrolu těchto polí.

Potvrzená obnova připraví nové soubory v soukromém `noBackupFilesDir/configuration-restore`. Při startu
se zkontrolují SHA-256 původních i připravených souborů. Jeden atomický přesun přepne mapu cest ještě
před vznikem vlastníků DataStore. Po přerušení se dokončí změna systémového jazyka a úklid odpojených
SSH hesel. U importovaných ID WoL se současně aktivuje seznam zneplatněných hesel, který respektuje
aplikace i widget. Před použitím trezoru se staré záznamy odstraní. Selhání tohoto kroku zabrání použití
starého hesla. Oprávnění a systémová politika `allowBackup=false` se řídí stávajícím manifestem.

## Akční widgety (zadání 55, řez S4, 2026-12-02)

Bez nového oprávnění, knihovny a WorkManageru. Tok dat [D32](public/data-toky.md#d32), funkce
`docs/funkce/widgety.md` §6–§9.

| Komponenta | Export | Ochrana |
|---|---|---|
| `wol.widget.WolMultiWidgetReceiver`, `ssh.widget.SshWidgetReceiver`, `speed.widget.SpeedWidgetReceiver`, `lan.widget.ReachWidgetReceiver` | ne (`APPWIDGET_UPDATE` doručí systém) | jako WoL widget výše |
| `wol.widget.WolMultiWakeReceiver`, `lan.widget.ReachWidgetRefreshReceiver` | ne, bez filtru | explicitní broadcast z `PendingIntent` widgetu; data URI nese ID widgetu, receiver ověří, že ID patří jeho provideru; WoL navíc slot, klíč zařízení a revizi (stejná rezervace jako u widgetu Probudit) |
| `speed.widget.SpeedWidgetLaunchActivity` | ne, bez filtru | spouští ji jen `PendingIntent` widgetu; ověří provider, vydá jednorázový token pro `MainActivity` |
| `*WidgetConfigActivity` (4×) | ano, jen `APPWIDGET_CONFIGURE` | ID cizího provideru aktivitu hned zavře; nic se neodesílá |

**Test rychlosti z plochy.** `MainActivity` je exportovaná, takže cíl `speed` z cizího intentu jen otevře
segment Rychlost. Test se spustí jen s tokenem z `SpeedWidgetLaunchActivity`: 24 B ze `SecureRandom`, jen
v paměti procesu, platnost 15 s, jednorázový (každý pokus o spotřebu token zruší), porovnání v konstantním
čase. Cizí aplikace neexportovanou aktivitu spustit nemůže a token neuhodne. Spuštění jde přes běžné
`SpeedTestViewModel.start()`: potvrzení odhadu dat na měřené síti a jednorázové upozornění M-Lab NDT7
platí beze změny. Riziko: kdo má odemčený telefon, test spustí stejně jako v aplikaci.

**SSH z plochy.** Stav widgetu drží jen ID, druh a název profilu (nikdy host, uživatele, port ani
tajemství). Klepnutí jde přes whitelistový cíl `ssh_profile/<id>`; `MainActivity` nejdřív zamkne přístup
(zámek SSH, D20) a připojení vždy potvrzuje uživatel. Widget je jen pro domovskou obrazovku; na zamčené
obrazovce by ukázal jen „Skryto“. Název profilu vidí každý, kdo vidí plochu (uživatel ho volí).

**Dostupnost cílů.** Sondy (ICMP echo / TCP connect, DNS přes resolver aktivní sítě) jen na cíle, které
uživatel zadal; konfigurace odmítne 0.0.0.0, 255.255.255.255 a multicast a připomíná „jen vlastní sítě
a zařízení“. Max. 4 cíle, souběžně ≤ 4 sondy, sonda ~2 s, celkový limit 8 s v receiveru (goAsync); běžící
kontrola se nespustí podruhé (zámek v preferences, platnost 15 s). Periodická kontrola je výchozí vypnutá;
`updatePeriodMillis` 30 min platí pro provider, sondy běží jen u instance s volbou a s výsledky staršími
25 min. Na emulátoru ověřeno jen proti vlastní adrese emulátoru.

## Ruční diagnostika připojení (zadání 75)

Výběr diagnostiky v Přehledu spustí jednorázový dotaz A a ICMP na aktuální cíle Přehledu. Na Wi-Fi se měří i výchozí brána. Resolver i oba sokety používají zachycenou aktivní síť, včetně aktivní VPN. Příjemci vidí zdrojovou IP a resolver vidí zvolené jméno. Měření používá stávající oprávnění. Portál hlásí systém. Tlačítka otevírají systémové nastavení bez zápisu konfigurace. Výsledek se neukládá. Ručně sdílený text připouští číselné lokální adresy rozhraní a brány, které mohou příjemci odhalit část topologie. Podrobnosti jsou v [popisu diagnostiky](funkce/diagnostika.md).

## Víceřádkové vložení do terminálu (zadání 72)

Vložený text může po volbě „Po řádcích“ rovnou spustit příkazy. Proti podvrženému obsahu schránky chrání povinný dialog
s počtem řádků a náhledem. U delšího textu ukazuje jen začátek a konec, střed musí uživatel znát.
Náhled i zápis vycházejí ze stejných očištěných řádků.
CR, LF a CRLF oddělují řádky. Ostatní C0, DEL, C1, směrové a vybrané skryté formátovací znaky
(včetně BOM a oddělovačů U+2028/U+2029) se nahradí mezerou. Dialog náhradu oznámí. Ze schránky tak
nelze vložit ukončovací značku bracketed paste ani změnit pořadí zobrazených znaků pomocí vloženého bidi příkazu.
Limit je 64 KiB a 2000 řádků, delší text se odmítne celý. Zastavení, odpojení a reconnect zahodí neodeslaný zbytek.
Vložený text i jeho náhled zůstávají v paměti. Aplikace je nepřidává do logu, oznámení ani `savedInstanceState`.
Pokud zařízení odešle příkaz zpět jako vlastní echo, zapnutý log relace ho může zachytit jako vzdálený výstup.
Pravidla a limity: [SSH §17](funkce/ssh.md#17-víceřádkové-vložení-klávesy-cli-a-konzole-zadání-72-2026-12-18).

## Trvalý soupis LAN (D39)

Uživatel může v konkrétní rozpoznané síti povolit uložení výsledků celého skenu. Samostatný
soukromý soubor aplikace `lan-inventory.json` obsahuje popisek sítě (obvykle SSID), náhodná ID,
poslední IPv4, dostupnou NetBIOS MAC, jméno se zdrojem, čas prvního a posledního výskytu,
příznaky nového a chybějícího zařízení, vlastní název a poznámku. Tyto údaje mohou odhalit
topologii zákaznické sítě. Soubor není samostatně šifrovaný. PINy, hesla ani jiné přístupové
údaje do poznámek nepatří. Při exportu a obnově záloha odmítne rozpoznatelné přihlašovací údaje
v popisku sítě, vlastním názvu i poznámce. Zjištěná jména procházejí validací zdroje, délky a znaků.
SSID připomínající přihlašovací údaj dostane při založení soupisu popisek „Wi-Fi“. Vazba na síť používá lokální klíčovaný otisk SSID, brány a podsítě.

Zápis nahrazuje soubor atomicky. Limit je 32 sítí, 512 zařízení na síť a 1 MiB celkem.
Při nedostatku místa nejdřív ustoupí nejdéle chybějící zařízení dané sítě bez anotací.
Pokud prostor nestačí, aplikace oznámí neuložené změny. Chybný nebo novější soubor zůstane
na místě až do potvrzené obnovy úložiště, která jej odloží jako soukromý archiv.
Úplné vymazání úložiště aplikace odstraní i archivy.

V Nastavení lze smazat jednu síť nebo všechny, v detailu jednotlivé zařízení. Souhlasy
s automatickým hledáním mají vlastní správu. Jediným výstupem celého soupisu je volitelná sekce
ruční zálohy (šifrovaná předvolena, otevřená vyžaduje výběr). Lokální otisk a souhlas se
nepřenášejí. Report, sdílení výsledků, widgety, logy a export živého skenu soupis nečtou.
