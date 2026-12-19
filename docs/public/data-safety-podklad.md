# NetKit — podklad pro Google Play Data safety

**Pracovní podklad, nikoli vyplněné nebo schválené prohlášení.** Původní inventura z 2026-10-28,
doplněná pro připravovaný Android 2.0.0 dne 2026-12-02. Viz [evidence datových toků](data-toky.md). Play je budoucí
fáze. Před odesláním posoudit skutečnou distribuovanou variantu včetně F3 a všech SDK.

## Jak používat podklad

Google rozlišuje zpracování pouze v zařízení a přenos mimo zařízení; příjemcem
může být i třetí strana. Dočasné zpracování má vlastní podmínky a formulářové
zacházení. Přenos na výslovnou akci uživatele může mít výjimku pro „sharing“,
nikoli automaticky pro všechny otázky formuláře. Zařazení IP záleží na jejím
použití. Samotné oprávnění Androidu neurčuje odpověď Data safety.
[Oficiální nápověda Data safety](https://support.google.com/googleplay/android-developer/answer/10787469?hl=en)
(ověřeno 2026-10-28).

Tato pravidla nejsou důkazem skutečné retence u příjemce. Návrhy kategorií níže
jsou podklady ke kontrole v konzoli, ne rozhodnutí o jejich povinném zaškrtnutí.

## Souhrnné otázky formuláře

| Otázka | Podklad k odpovědi | Stav |
|---|---|---|
| Sbírá aplikace některý z požadovaných typů uživatelských dat? | Nelze vyplnit globální „ne“ jen proto, že NetKit nemá účty a analytiku. Existují přenosy D09–D18, ruční sdílení a terminálové relace (D27–D31) a ruční diagnostika D23–D25 (jméno mimo VPN, URL s parametry, veřejná IP/ASN pro rdap.org a RIR). **Je veřejná IP odeslaná speedtest serverům sbíraná data? OTEVŘENO — ověřit v Play Console, nerozhodnuto.** Stejně ověřit Cloudflare trace, Cymru, živé sondy a web aktualizací. | OTEVŘENO |
| Sdílí aplikace data s třetími stranami? | Technickými příjemci jsou DNS resolvery, zvolené servery, Cloudflare (trace i hosting webu), Team Cymru, GitHub (záloha kontroly aktualizací, D22), LibreSpeed, M-Lab, zvolený iperf3 server, SSH skoky a cíle tunelů, Telnet server (D28, D30, D31) a poskytovatelé souborů při SFTP, logování, ručním exportu či konfigurační záloze. Výjimku „user-initiated transfer“ ověřit pro konkrétní tok; nepřenášet ji na automatický Přehled nebo kontrolu aktualizací. | OTEVŘENO |
| Jsou všechna sbíraná uživatelská data šifrována při přenosu? | HTTPS/WSS a SSH ano pro svůj obsah; UPnP HTTP, WoL, ICMP/TCP sondy, mDNS/SSDP/NetBIOS, Telnet a iperf3 používají nešifrovaný přenos. DNS nemá univerzální garanci šifrování. **Globální „ano“ není doložené.** Konečná odpověď vyžaduje přiřadit deklarované datové typy ke konkrétním přenosům. | OTEVŘENO; technická inventura PASS |
| Lze požádat o smazání dat? | Lokální data lze smazat (D21), exporty zvlášť. Není zavedený serverový mazací endpoint autora. Nelze slíbit smazání M-Lab výsledků ani logů cizích serverů. Před „ano“ ověřit, na jaká deklarovaná data se otázka vztahuje, a uvést funkční kontakt/postup. | OTEVŘENO pro vzdálená data |
| Vytváří aplikace účty? | NetKit účet nevytváří (D01). SSH profil je připojení k cizímu serveru, nikoli účet u autora. | Podklad: ne |
| Je sběr povinný, nebo volitelný? | Ruční nástroje a speedtest jsou volitelné. Veřejná IP je výchozí zapnutá s vypínačem, živý Přehled spouští sondy při otevření. F3 plánuje zapnuté kontroly s vypínačem. V konzoli posoudit podle konkrétního datového typu, nikoli jednou odpovědí za aplikaci. | OTEVŘENO |
| K jakému účelu se data používají? | Z kódu: funkčnost aplikace (diagnostika, správa, měření a oznámení verze); žádné reklamní či marketingové SDK. M-Lab své výsledky používá také pro výzkum, viz jeho zásady. | Podklad, ověřit účely u příjemců |
| Jsou data zpracována pouze dočasně? | Paměťová cache v aplikaci nedokazuje dočasné zpracování na serveru. M-Lab výsledky zveřejňuje a dlouhodobě uchovává; u ostatních příjemců retence není doložena. | Nelze plošně označit ano |

## Matice datových typů a toků

| Data / možné kategorie k ověření | Technický podklad: sbírá/sdílí | Přenos / uchování / smazání | Evidence |
|---|---|---|---|
| WoL seznam, SSH metadata, lokální historie rychlosti a souhlasy | Běžné ukládání je pouze místní. Přenosy při použití funkce a exportu posoudit zvlášť. | Metadata nejsou šifrována aplikací; privátní úložiště, systémové zálohy zakázané; smazání lokálně. | [D02–D06](data-toky.md#d02), [D19](data-toky.md#d19), [D21](data-toky.md#d21) |
| Wi-Fi identifikátory a mobilní stav; případně „Device or other IDs“ / „Location“ podle skutečného použití | Mobilní karta nic neodesílá. Wi-Fi seznam se neuploaduje; SSID může být v místní historii. GPS poloha se nezjišťuje. Nevydávat oprávnění FINE za sběr GPS. | RAM, místní historie rychlosti a snímek pro widget (viz doplnění níže). Pozor na uživatelem vytvořený export, nikoli analytický upload. | [D05](data-toky.md#d05), [D07–D08](data-toky.md#d07), [D20](data-toky.md#d20) |
| IP, hostname, MAC, uživatelské jméno, příkazy, autentizace; případně „Personal info“, „Device or other IDs“ a obsah dle akce | Cíle sond, DNS resolvery, WoL příjemci a SSH server dostávají nezbytná data. Konkrétní kategorii a výjimky pro přímý přenos ověřit. | SSH šifrovaně, ostatní viz souhrn. Serverové logy neřídí NetKit. Privátní SSH klíč není odesílán jako soubor. SFTP (zadání 42) přenáší jen soubory, které uživatel sám vybere, mezi telefonem (SAF) a jeho SSH serverem. | [D09–D12](data-toky.md#d09) |
| Veřejná IP a měření rychlosti; možné „Device or other IDs“, „App info and performance“, případně „Approximate location“ pouze dle skutečného použití IP | **Klasifikace IP odeslané speedtest serverům jako „collected“ zůstává otevřená v Play Console.** Příjemcem je LibreSpeed, M-Lab nebo zvolený iperf3 server. | Ruční test přes HTTPS/WSS u LibreSpeed/NDT7 nebo nešifrované TCP u iperf3 (D28). M-Lab publikuje IP a výsledky. Smazání místní historie neodstraní vzdálená data. | [D13](data-toky.md#d13), [D14](data-toky.md#d14) |
| Veřejná IP, ASN, verze klienta, provozní metadata | Cloudflare trace a resolver/Team Cymru; kategorie IP i „collection/sharing“ otevřené. Živý ping a DNS nejsou řízené vypínačem IP. | HTTPS trace, DNS dle cesty, ICMP bez šifrování. Vypínač IP vyčistí místní cache i případnou kopii IP pro widget. Cizí logy spravují příjemci. | [D15–D16](data-toky.md#d15) |
| F3: IP, verze klienta, čas/cesta požadavku | Web autora `www.daniel.losak.cz` a hosting Cloudflare (Workers Logs vypnuté); záloha GitHub jen při chybě webu (D22). | Plán HTTPS GET při startu procesu nejvýš 1×/60 min, při dalších návratech nejvýš 1×/24 h automaticky, vypínač; ruční kontrola. Žádný doložený vzdálený mazací mechanismus. | [D17](data-toky.md#d17), ověřeno nad kódem 2026-10-29 |
| Exportované soubory, sdílený text, schránka; „Files and docs“ / obsah dle exportu | Příjemce volí uživatel, může to být i cloud. Prověřit výjimku pro uživatelem vyžádaný přenos. | Soubor či IPC, šifrování/retenci příjemce nelze zaručit. Kopie maže uživatel i u příjemce. | [D18](data-toky.md#d18) |
| Reklamní identifikátor, analytika používání, automatické hlášení pádů, telefonní číslo, IMEI, IMSI, ICCID; Cell ID/TAC jen lokálně | V prověřené implementaci se nečtou/neodesílají; Cell ID a TAC čte od D31 jen rozbalený „Detail buňky“ a zpracuje je výhradně v zařízení (bez uložení, exportu a odeslání), což podle Play není „collection“; nedeklarovat pouze na základě širokého názvu oprávnění. | Statická inventura, ne kompletní audit binárních závislostí. | [D01](data-toky.md#d01), [D08](data-toky.md#d08), [D20](data-toky.md#d20) |

### Doplnění pro Android 2.0.0

| Funkce | Příjemce, uchování a význam pro formulář |
|---|---|
| Widget stavu sítě | Snímek v soukromém úložišti obsahuje poslední rádiové údaje, odezvu brány a rychlost. SSID a veřejnou IP ukládá jen při zapnutí jednotlivých voleb, SSID navíc potřebuje udělenou polohu a IP zapnuté zjišťování v Přehledu. Na zamčené obrazovce se tyto dvě hodnoty skryjí. Obnovení čte rádio bez síťového provozu. Od 2.1.0 (zadání 55) snímek nese i mobilní část datové SIM (operátor, standard, síla signálu, bez ID buňky) a poskytovatele IP; klepnutí na obnovení / Uložit se zapnutou volbou IP zjistí IP stejným dotazem jako Přehled (D15, iniciováno uživatelem) a se zapnutou volbou SSID ho přečte v popředí. Jde o místní uchování a zobrazení launcherem. Online příjemce IP posuzovat podle D15. Od 2.1.0 (S3) widgety Mobilní síť (operátor, standard a signál obou SIM, bez identifikátorů buňky; obnovení bez provozu a bez polohy) a Veřejná IP (IPv4/IPv6, ASN, poskytovatel; dotaz D15 jen po klepnutí a se zapnutým zjišťováním, na zamčené obrazovce skryto, kopie se smaže po vypnutí zjišťování). |
| Zkratky, dlaždice a WoL widget | Launcher zobrazí uživatelský název profilu či zařízení. Dlaždice otevře Přehled. Stisk Probudit předá lokálnímu cíli stejný nešifrovaný paket jako aplikace (D11), včetně volitelného SecureOn. Heslo SecureOn je na disku šifrované a export je vynechá. |
| Akční widgety (zadání 55, S4) | Stav widgetů (názvy zařízení, profilů a cílů, poslední stavy) je místní v Glance preferences. SSH widget drží jen ID a název profilu. ▶ Rychlost spustí stejný test jako aplikace (D13/D14/D28) po souhlasech aplikace; cizí intent test nespustí. Dostupnost cílů posílá ICMP/TCP sondy a DNS dotazy zvoleným cílům po klepnutí a volitelně periodicky (výchozí vypnuto); příjemci jsou zařízení uživatele a resolver. Iniciováno uživatelem, nic se nesbírá pro vývojáře. [D32](data-toky.md#d32) |
| Trvalý soupis LAN | Po souhlasu pro síť zůstávají popisek sítě, IPv4, dostupná MAC, jména, časy výskytu a anotace v privátním souboru. Smazání po zařízení, síti nebo všech sítích. Při ručním exportu může tyto údaje přijmout poskytovatel dokumentu včetně cloudu. Sekce je předvolená jen při šifrování. [D35](data-toky.md#d35) |
| Ruční UDP sondy | Příjemcem je zvolené zařízení v LAN. NTP, DNS a SNMPv2c používají nešifrované UDP. Zadanou komunitu SNMP přijme agent v otevřené podobě, v NetKitu žije jen v paměti. Zohlednit v otázce šifrování. |
| Ruční iperf3 | Server zvolený uživatelem dostane zdrojovou IP, parametry, testovací provoz a výsledek přes nešifrované TCP. Hostitel a port se pamatují pro další běh. Naměřený výsledek včetně cíle zůstává v místní historii. Obě položky lze samostatně vymazat v Nastavení (D21, D28). Kategorie IP a měření a retenci u provozovatele posoudit samostatně vedle LibreSpeed/M-Lab. |
| SSH tunely, snippety a log | Zvolené skoky ProxyJump a koncový SSH server jsou příjemci spojení. Lokální přesměrování (`-L`) nebo dynamický SOCKS5 (`-D`) přenese data aplikace připojené na místní port k vybrané službě, šifrování posledního úseku záleží na jejím protokolu. Snippety jsou v nešifrovaných metadatech i exportu. Ruční log ukládá výstup včetně případně vypsaných tajemství do souboru u zvoleného poskytovatele, jímž může být cloud. Posoudit obsah a uživatelem vyžádaný přenos podle D12, D18 a D30. |
| Cíle nástrojů | IP, DNS jména, ASN, URL a popisky zůstávají v soukromém souboru `lan-tools.json`. Historie ukládá až 10 cílů, u URL vynechá parametry a fragment. Až 30 ručně označených oblíbených může obsahovat celou URL. Smazání historie zachová oblíbené. Síťový přenos vzniká při použití konkrétního nástroje. [D29](data-toky.md#d29) |
| SFTP, Telnet a USB | SFTP přenáší názvy a obsah souborů mezi SSH serverem a úložištěm zvoleným přes SAF, včetně cloudu („Files and docs“). Retenci u poskytovatele řešit zvlášť. Telnet zpřístupňuje příkazy a hesla na celé nešifrované trase. Sériový vstup dostane vybrané zařízení po USB. Soukromé oznámení služby zobrazuje v telefonu počet relací a názvy profilů. [D12](data-toky.md#d12), [D20](data-toky.md#d20), [D31](data-toky.md#d31) |
| Diagnostický report | Sestavení v Přehledu je místní. Kopírování, předání jiné aplikaci nebo zápis TXT/JSON přes SAF spouští uživatel. SSID, BSSID a zjištěná veřejná IP/ASN jsou výchozí vypnuté. Veřejně směrovatelné adresy, server iperf3 mimo místní adresy a jméno privátního DNS přidá jen volba „Zahrnout veřejné adresy“. Retenci kopie řeší zvolený příjemce. [D27](data-toky.md#d27) |
| Konfigurační záloha | Soubor vzniká jen na pokyn uživatele v Nastavení a ukládá se přes SAF, i do cloudu („Files and docs“). Ve výchozím stavu je šifrovaný heslem (AES-256-GCM, PBKDF2-HMAC-SHA256). Obsahuje profily, snippety, přesměrování, důvěru serverům, WoL zařízení, předvolby a oblíbené cíle nástrojů, servery rychlosti a nastavení vzhledu; SSH hesla, privátní klíče, hesla SecureOn, SOCKS údaje, SNMP community, historie měření a souhlasy v něm nejsou. Nešifrovanou variantu čte každý, kdo soubor získá. [D18](data-toky.md#d18) |
| Wi-Fi, split DNS, Web/TLS, RDAP a detail buňky | Export skenu/obchůzky zpřístupní zvolenému příjemci SSID, BSSID a případné značky míst (D18). DNS porovnání mimo VPN, URL a přesměrování a dotazy na veřejnou IP/ASN mají samostatné příjemce (D23–D25). Cell ID/TAC zůstávají jen v paměti otevřeného detailu (D08). |

Technické důvody a rozsah přenosů popisují [bezpečnostní dokumentace](../bezpecnost.md)
a [síťové toky](data-toky.md). Odpovědi v Play Console se uzavírají až nad distribuovanou variantou.

## Co zbývá před odesláním

1. Ověřit F3 po sloučení: endpoint, skutečné hlavičky, cookies/identifikátory,
   automatický limit i chování ruční kontroly, vypnutí, lokální stav a odkazy.
2. Kontakt správce, doména a logování webu (Workers Logs vypnuté) jsou doplněné
   2026-10-31 (privacy oddíl 10). Potvrdit s provozovatelem `rychlost.zelina.eu` provozní podmínky a souhlas (D20).
3. V Play Console rozhodnout otevřené zařazení veřejné IP a ostatních dat,
   výjimky „sharing“, dočasné zpracování a souhrnnou odpověď na šifrování.
4. Zkontrolovat všechny varianty distribuované přes Play a skutečné SDK;
   zdokumentovat odpovědi a datum. Tento soubor neslouží jako tvrzení „Data not collected“.
5. Policy je od 2026-10-31 na `https://www.daniel.losak.cz/netkit/privacy` (česky; předloha
   [CS](privacy-cs.md), překlad [EN](privacy-en.md)). Tuto URL uvést v Play Console.

Další ověřené primární zdroje (2026-10-28):
[M-Lab NDT](https://www.measurementlab.net/tests/ndt/) potvrzuje IP a zveřejňování výsledků;
[M-Lab privacy](https://www.measurementlab.net/privacy/) popisuje uchování a kontakt pro žádosti.
