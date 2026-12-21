# Changelog

## 2.2.1 — živý ukazatel v Přehledu a Android 16 (2026-12-21)

### Česky

- Přehled v klidu méně často překresluje živý ukazatel. NetKit nyní cílí na Android 16 a dál podporuje Android 10 a novější.

- Tečka „živě“ a linky na kartě Připojení mění vzhled v krocích po 100 ms.
- Vydání aktualizuje mimo jiné knihovny Compose pro rozhraní aplikace, JSch pro SSH a OkHttp pro síťové požadavky.
- Ztráta paketů při pingu a skóre doporučených Wi-Fi kanálů se zobrazují ve formátu podle jazyka aplikace.
- Anglické popisky oblíbených cílů v záloze, sousedů v LAN a středového Wi-Fi kanálu používají britský pravopis.

### English

- Overview redraws the live indicator less often when idle. NetKit now targets Android 16 and continues to support Android 10 and later.
- The live dot and the lines on the connection card animate in 100 ms steps.
- Updated libraries include Compose for the interface, JSch for SSH and OkHttp for network requests.
- Ping packet loss and Wi-Fi channel recommendation scores use the number format for the app language.
- The English labels for favourite targets in backups, LAN neighbours and the Wi-Fi centre channel use British spelling.

## 2.2.0 — diagnostika připojení a soupis zařízení (2026-12-20)

### Česky

- Zjistíte, proč nefunguje připojení, co v síti přibylo nebo chybí, a probudíte zařízení přes VPN. V nástrojích si vyberete DNS server a najdete sousedy MikroTik a Ubiquiti. SSH umí samostatný tunel a terminál nabídne náhled víceřádkového vložení.

- Diagnostika připojení v Přehledu ukáže stav připojení, IP adresy, brány, DNS, internetu a přihlašovacího portálu. Výsledek s doporučením lze sdílet.
- SSH profil může sloužit jen k přesměrování portů. Při změně hostu, portu nebo uživatele se aplikace zeptá, co udělat s uloženým heslem. Pro starší zařízení lze povolit slabší algoritmy po jednotlivých profilech. Import přijímá i RSA klíče o délce 2048 bitů a označí je jako slabší.
- Při vložení více řádků do terminálu lze text zkontrolovat, zvolit prodlevu mezi řádky a odesílání zastavit. Lišta kláves usnadňuje zadání otazníku a svislé čáry i opakování šipek. U USB konzole lze nastavit konec řádku a lokální echo.
- V Nástrojích lze vybrat DNS server, najít sousední zařízení MikroTik a Ubiquiti, kopírovat MAC adresy ve třech zápisech a otevřít webovou správu brány.
- Nastavení se otevírá ze všech hlavních záložek a Zpět vrací na původní místo. Widget Mobilní síť rozliší chybějící měření signálu od odpojené SIM. Widget s IP adresou zobrazí zjištěnou adresu i po vypršení doplňujícího dotazu.
- Rozcestník nástrojů má dlaždice, poslední použité nástroje a štítek u probíhajícího měření. Na šířku mají Přehled a Spektrum dva samostatně posuvné sloupce. Spektrum při prvním otevření spustí sken, pokud to dovolí oprávnění, poloha, Wi-Fi a rozpočet skenů. Ciferník rychlosti po restartu ukáže poslední měření a jeho čas.
- U zařízení WoL s vlastním cílem můžete povolit VPN i pro probuzení z widgetu. Cíl v podsíti připojené Wi-Fi dostane paket přímo, i na jiné Wi-Fi se stejnou adresací. Ostatní cíle vyžadují aktivní VPN.
- Volba „Pamatovat zařízení“ uchová soupis jen pro zvolenou síť. Po dokončeném skenu uvidíte nová a chybějící zařízení, můžete jim přidat vlastní název a poznámku a soupis zahrnout do zálohy.
- Zálohu se soupisem zařízení nebo s SSH profilem „Jen tunel“ nelze obnovit ve verzi 2.1.1.

### English

- Diagnose connection problems, see which devices have joined or gone missing, and wake devices over a VPN. Choose a DNS server, discover MikroTik and Ubiquiti neighbours, use SSH for forwarding alone and preview multiline terminal input.
- Overview checks the network, IP address, gateway, DNS, internet access and captive portal status. You can share the result and suggested next step.
- An SSH profile can forward ports without opening a shell. When you change the host, port or username, you can choose what to do with the saved password. Individual profiles can opt into weaker algorithms for older equipment. Imported 2048-bit RSA keys are marked as weaker.
- Preview a multiline paste, set the delay between lines and stop sending. The terminal toolbar adds question mark and pipe keys and repeating arrows. USB serial consoles support configurable line endings and local echo.
- Tools lets you query a DNS server of your choice, discover MikroTik and Ubiquiti neighbours, copy MAC addresses in three formats and open the gateway’s web interface.
- Open Settings from any main tab and return to where you were. The Mobile network widget distinguishes a missing signal reading from a disconnected SIM. The Public IP widget keeps the address even if the provider lookup times out.
- The tool directory shows recent tools and active measurements. In landscape, Overview and Spectrum have two independently scrolling columns. On first opening, Spectrum scans if permissions, location, Wi-Fi and the scan budget allow it. The speed dial shows the last result and its time after restart.
- For a custom Wake-on-LAN target, you can allow VPN wakes from the app or widget. Targets on the connected Wi-Fi subnet receive the packet directly, even on a different Wi-Fi network with the same address range. Other targets require an active VPN.
- Turn on “Remember devices” for a network to keep its inventory. After a completed scan you can see new and missing devices, add your own names and notes, and include inventories in a backup.
- Version 2.1.1 cannot restore a backup containing a device inventory or a tunnel-only SSH profile.

## 2.1.1 — obě nohy 5G NSA a pásmo ve widgetu (2026-12-04)

### Česky

- Přehled v 5G NSA ukazuje měření LTE i 5G NR včetně SINR, widget Mobilní síť doplní chybějící SINR z LTE a ukáže pásmo hlavní buňky, detail buňky zobrazí NR měření a widgety mají opravené ořezy textů.
- Widget Mobilní síť na Androidu 11 a novějším ukáže dostupné pásmo hlavní buňky každé SIM. V 5G NSA jde o LTE kotvu. Otazník označuje odhad pásma.
- Přehled v 5G NSA ukazuje měření LTE i 5G NR a v grafu označuje změnu rádia. Detail rozlišuje samostatné NR měření a widget uvádí zdroj SINR.
- Konfigurace widgetů přebírá vzhled aplikace. Widgety mají více místa pro hodnoty a kopie veřejné IP je na Androidu 13+ označená jako citlivá.

### English

- In 5G NSA, Overview shows LTE and 5G NR readings including SINR, the Mobile network widget fills missing SINR from LTE and shows the serving band, cell detail shows the NR reading, and widget text no longer gets cut off.
- On Android 11 and later, the Mobile network widget shows the primary serving cell band for each SIM when available. In 5G NSA this is the LTE anchor. A question mark marks an estimated band.
- In 5G NSA, Overview shows LTE and NR measurements and marks radio changes on the chart. Cell detail identifies NR signal readings whose cell identity is unknown. The mobile widget labels SINR taken from LTE.
- Widget configuration follows the app theme. Widget layouts give readings more room, and copied public IPs are marked sensitive on Android 13 and later.

## 2.1.0 — nové widgety, vzhledy a vylepšení nástrojů (2026-12-03)

### Česky

- Šest nových widgetů a přepracované stávající se styly a náhledy, barevná schémata aplikace, akce u otevřených portů, ping běžící mezi záložkami a SINR v detailu buňky i na telefonech, které ho v údajích o buňce nehlásí.
- Widgety jsou přepracované: mají styly Systémový, Tmavý, Světlý a Průhledný s nastavitelným krytím, přizpůsobí obsah velikosti od 2×1 do 4×3 a ve výběru widgetů ukazují skutečný náhled.
- Nové widgety: Mobilní síť (operátor, standard, síla a kvalita signálu obou SIM), Veřejná IP (IPv4, IPv6 a poskytovatel, obnovení a kopírování), Dostupnost cílů (ping nebo TCP port až ke čtyřem vlastním cílům), Rychlost (poslední výsledek a spuštění testu), SSH (rychlé připojení k vybraným profilům) a Probudit více zařízení.
- Widget Stav sítě ukazuje SSID a veřejnou IP i v menších velikostech, pokud jsou povolené, a po obnovení je načte. Starší hodnota má vlastní čas, aby nevypadala jako nová.
- V Nastavení → Vzhled lze zvolit barevné schéma (NetKit, Dynamické podle tapety od Androidu 12, Oceán, Orchidej, Grafit) a v tmavém režimu Čistě černou. Aplikace při startu neproblikne světlým oknem.
- Přehled začíná měřidlem signálu a ukazuje, zda je internet ověřený, nebo síť vyžaduje přihlášení (captive portál).
- U otevřeného portu v detailu zařízení lze jedním klepnutím otevřít web, SSH nebo Telnet, spustit TCP ping nebo kontrolu Web/TLS.
- Ping a TCP ping běží dál i po přepnutí na jinou záložku. Čip v horní liště ukazuje průběh a umožní ho zastavit.
- Traceroute ukazuje u hopů jména z reverzního DNS.
- Když se se SSH serverem nepodaří dohodnout algoritmy, chyba ukáže, čeho se nesoulad týká a co server nabízí. Text lze zkopírovat.
- Seznamy SSH profilů a WoL zařízení mají jednu hlavní akci a ostatní volby v menu nebo pod dlouhým stiskem. Spektrum Wi-Fi zobrazuje sílu signálu v samostatném sloupci, zařízení v LAN dostala ikonu podle odhadnutého typu a dialogy i upozornění mají jednotný vzhled. Přibyla jemná haptická odezva a animace seznamů.
- Detail mobilní buňky ukazuje SINR i na telefonech, jejichž modem ho v údajích o buňce nehlásí: hodnotu doplní z měření signálu téže SIM, pokud ji lze jednoznačně přiřadit hlavní LTE nebo jediné 5G buňce.

### English

- Six new widgets and redesigned existing ones with styles and previews, app colour schemes, actions for open ports, ping that keeps running across tabs, and SINR in cell detail on phones that omit it from cell information.
- Widgets are redesigned: choose a System, Dark, Light or Transparent style with adjustable opacity, content adapts to sizes from 2×1 to 4×3, and the widget picker shows a real preview.
- New widgets: Mobile network (operator, technology, signal strength and quality for both SIMs), Public IP (IPv4, IPv6 and provider, refresh and copy), Reachability (ping or TCP port for up to four of your own targets), Speed (latest result and starting a test), SSH (quick connect to selected profiles) and Wake multiple devices.
- The Network status widget shows the SSID and public IP in smaller sizes too, when enabled, and reads them on refresh. An older value keeps its own time so it does not look current.
- In Settings → Appearance, pick a colour scheme (NetKit, Dynamic from the wallpaper on Android 12+, Ocean, Orchid, Graphite) and Pure black for the dark theme. The app no longer flashes a light window on start.
- Overview starts with the signal gauge and shows whether internet access is validated or the network requires sign-in (captive portal).
- Tap an open port in the device detail to open the web page, SSH or Telnet, or run a TCP ping or a Web/TLS check.
- Ping and TCP ping keep running when you switch tabs. A chip in the top bar shows progress and lets you stop it.
- Traceroute shows reverse DNS names for hops.
- When SSH algorithm negotiation fails, the error shows what did not match and what the server offers. The text can be copied.
- SSH profile and WoL device lists have one main action, with the other options in a menu or on long press. The Wi-Fi spectrum shows signal strength in its own column, LAN devices get an icon for their likely type, and dialogs and banners share one look. Subtle haptic feedback and list animations were added.
- Cell detail now shows SINR on phones whose modem omits it from cell information: it is filled in from the same SIM's signal measurement when it clearly belongs to the primary LTE cell or the only 5G cell.

## 2.0.0 — síťová diagnostika, SSH a konzole na pozadí (2026-12-02)

### Česky

- Velká aktualizace: widgety a zkratky na ploše, SSH na pozadí se SFTP, tunely a ProxyJump, Telnet a USB konzole, iperf3, nové síťové nástroje, sdílení výsledků, zámek SSH a záloha konfigurace.
- Stav sítě i probuzení zařízení přes Wake-on-LAN jsou dostupné přímo z plochy. Dlaždice rychlého nastavení otevře signál Wi-Fi a zkratky vedou na spektrum, ping, SSH profil nebo WoL zařízení.
- Spektrum Wi-Fi zpřesňuje osu 2,4 GHz a polohu širokých kanálů. Přístupové body lze připnout nebo seskupit podle SSID, sken exportovat a při obchůzce zaznamenat signál se značkami míst.
- V LAN lze přepnout na řádkový seznam, zobrazit parametry sítě, předat zařízení do WoL a použít SecureOn. V detailu zařízení lze ručně ověřit služby přes SNMPv2c, NTP a DNS.
- Nástroje přidávají IPv4 kalkulačku podsítí, porty pro správu zařízení, nastavitelný ping s DF a hledáním MTU tam, kde to systém podporuje. Traceroute může pokračovat po pěti tichých hopech. Ping, TCP porty a DNS podporují také jednotlivé IPv6 cíle.
- DNS záznamy ukazují typ, TTL a chyby resolveru. Na vyžádání porovnají odpovědi přes VPN a Wi-Fi. Web/TLS zobrazí přesměrování, časování a certifikát. RDAP vyhledá veřejnou IP nebo ASN.
- SSH přidává uložené příkazy, volitelný záznam výstupu relace do souboru, lokální přesměrování portů, SOCKS5 a připojení přes ProxyJump.
- Rychlost lze měřit proti vlastnímu iperf3 serveru v obou směrech přes TCP, s jedním až osmi paralelními streamy a volitelným limitem na stream.
- V Přehledu lze rozbalit obsluhující a sousední mobilní buňky včetně pásma, kanálu, PCI, Cell ID a TAC podle údajů modemu. Detail se zobrazí jen v telefonu.
- SSH, Telnet a USB sériová konzole mohou s povolenými oznámeními zůstat připojené na pozadí. V oznámení lze všechny relace odpojit. SFTP umožňuje procházet složky, nahrávat a stahovat soubory, přejmenovávat a mazat položky.
- Terminál podporuje 256 barev i truecolor, alternativní obrazovku, rolovací oblasti, bracketed paste a široké či kombinující znaky. K zařízení se lze připojit také nešifrovaným Telnetem nebo přes sériový převodník USB-OTG.
- Přístup k SSH, Telnetu a USB konzoli lze zamknout systémovou biometrií nebo zámkem obrazovky. Profily lze seskupit, vyhledávat a řadit.
- V Nastavení lze změnit jazyk a motiv, ponechat displej zapnutý při měření, obnovit dotazy na souhlas a samostatně vymazat historii speedtestu, iperf3 či cílů nástrojů. Systémové gesto Zpět vrací z ostatních záložek na Přehled.
- V Nastavení lze uložit konfiguraci do jednoho souboru, ve výchozím stavu šifrovaného heslem, a při obnově vybrat sekce podle náhledu. Uložená SSH hesla, privátní klíče a hesla SecureOn se do zálohy nedostanou.
- Diagnostický report z Přehledu lze zkopírovat, sdílet nebo uložit jako text či JSON. Sdílet lze také jednotlivé výsledky měření a exportovat seznam zařízení v LAN.
- Síťové nástroje nabízejí poslední a oblíbené cíle, TCP ping na zvolený port a offline vyhledání výrobce podle MAC adresy.
- TalkBack zpřístupňuje nadpisy, souhrny dokončených měření a hodnoty grafů. Vybrané ovládací prvky mají větší dotykovou plochu a drobné popisky vyšší kontrast.
- Na širším displeji se navigace přesune na bok. V terminálu na šířku lze sbalit ovládání. U Wi-Fi 7 ukazuje Přehled jednotlivé připojené linky MLO podle údajů telefonu.

### English

- Major update: home screen widgets and shortcuts, background SSH with SFTP, tunnels and ProxyJump, Telnet and USB console, iperf3, new network tools, result sharing, SSH lock and configuration backup.
- Check network status or wake a device right from the home screen. A Quick Settings tile opens Wi-Fi signal details, and shortcuts open the spectrum, ping, an SSH profile or a Wake-on-LAN device.
- The Wi-Fi spectrum improves the 2.4 GHz axis and wide-channel placement. Pin access points or group them by SSID, export a scan, or record signal levels with location labels during a walk.
- Switch to a compact LAN device list, inspect network settings, send a device to Wake-on-LAN and use SecureOn. Check an individual device for services over SNMPv2c, NTP and DNS.
- The network tools now include an IPv4 subnet calculator, more management ports, configurable ping with DF and MTU discovery where supported. Traceroute can continue after five silent hops. Ping, TCP port checks and DNS also support individual IPv6 targets.
- DNS records show types, TTLs and resolver errors. Compare VPN and Wi-Fi answers on request. Web/TLS shows redirects, timings and the certificate. Look up a public IP address or ASN with RDAP.
- SSH adds saved command snippets, optional session output logging to a file, local port forwarding, SOCKS5 and ProxyJump.
- Measure TCP upload or download speed against your own iperf3 server with one to eight parallel streams and an optional per-stream rate limit.
- Expand the serving and neighbouring mobile cells in Overview to see the band, channel, PCI, cell ID and TAC where available from the modem. Cell details stay on the phone.
- SSH, Telnet and USB serial sessions can stay connected in the background when notifications are enabled. Disconnect all sessions from the notification. Use SFTP to browse directories, upload or download files, and rename or delete items.
- The terminal supports 256 colours and truecolour, the alternate screen, scroll regions, bracketed paste, and wide and combining characters. Connect to devices over unencrypted Telnet or a USB OTG serial adapter.
- Protect access to SSH, Telnet and the USB console with system biometrics or your screen lock. Group, search and sort connection profiles.
- In Settings, change the language and theme, keep the screen on during measurements, reset consent prompts and clear speed test, iperf3 or tool target history separately. The system Back gesture returns to Overview from other tabs.
- Back up your configuration to a single file in Settings, password-encrypted by default, and pick the sections to restore from a preview. Saved SSH passwords, private keys and SecureOn passwords are never included.
- Copy, share or save a diagnostic report from Overview as text or JSON. Share individual speed test results or export the LAN device list.
- Network tools offer recent and favourite targets, TCP ping on a selected port and offline vendor lookup by MAC address.
- TalkBack reads headings, completed measurement summaries and chart values. Selected controls have larger touch targets, and secondary labels have higher contrast.
- Navigation moves to the side on wider screens. Collapse terminal controls in landscape. On Wi-Fi 7, Overview shows individual connected MLO links when the phone reports them.

## 1.1.0 — upozornění na novou verzi a výrobce Wi-Fi (2026-11-02)

- Při spuštění aplikace se zkontroluje nová verze a nabídne se v okně s volbami Stáhnout, Zavřít a Nepřipomínat tuto verzi; bez notifikací na pozadí.
- U skenu Wi-Fi je vidět, kolik skenů zbývá v limitu Androidu (4 za 2 minuty) a kdy bude další; aplikace přebírá i výsledky skenů, které telefon provedl sám, a nabízí návod k vypnutí omezení v Možnostech pro vývojáře.
- Výrobce přístupového bodu pod názvem sítě podle offline seznamu IEEE OUI (bez síťového dotazu; u náhodných BSSID se nezobrazuje).
- Chyby importu SSH profilů na iOS jsou konkrétní a nezahodí náhled; export z iOS se označuje vlastním zdrojem.

## 1.0.1 — SSH profily a iOS ve zdrojích (2026-11-01)

- Export SSH profilů v novém formátu v2 (typ ověření, startovací příkaz, keepalive, pořadí; bez hesel a klíčů) a import v1, v2 i starších exportů z telefonu.
- Pořadí SSH profilů šipkami, náhled změn před importem a varování u startovacího příkazu.
- Profil s ověřením klíčem bez přiřazeného klíče se nepřipojí a nabídne výběr nebo vytvoření klíče.
- Export funguje i po ukončení aplikace systémem během výběru souboru; varování lze zavřít.
- Zdrojový kód iOS verze (SwiftUI nad sdíleným jádrem) je součástí repozitáře; iOS se zatím nevydává.

## 1.0.0 — první veřejné vydání (2026-10-31)

- První veřejná verze: LAN skener, Wi-Fi analýza, SSH terminál, Wake-on-LAN, rychlostní testy a kontrola aktualizací.
- Kontrola aktualizací přes web autora se zálohou na GitHub Releases, nejvýš jednou za 24 hodin, lze vypnout.
- O aplikaci se zásadami ochrany soukromí a plnými texty licencí open source komponent.
- Bezpečnostní úpravy: limit vnoření JSON při importu, odkazy jen do vlastního repozitáře, citlivý obsah schránky.
- Podepsané APK s ověřením otisku certifikátu a `latest.json` u každého vydání.

## 0.7.0 — připravovaný zdrojový export (2026-10-28)

Verze odpovídá `netkitVersion` / `versionName` v `androidApp/build.gradle.kts`.
Nejde o oznámení vydání plánované verze 1.0.0.

- Diagnostika LAN, Wi-Fi spektrum a živé grafy signálu.
- SSH profily, terminál, Wake-on-LAN a přenos zařízení v JSON/CSV.
- LibreSpeed a NDT7 rychlostní testy s historií.
- Přehled aktivní sítě, mobilní signál a dual SIM, volitelná veřejná IP a poskytovatel.
- Příprava veřejných zdrojů, Apache-2.0, atribucí závislostí a exportu bez historie.
