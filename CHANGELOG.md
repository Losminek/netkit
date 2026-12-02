# Changelog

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
