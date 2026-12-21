# NetKit — ochrana soukromí

**Závazné české znění je na <https://www.daniel.losak.cz/netkit/privacy>. Datum účinnosti pro verzi 2.2.0: 20. 12. 2026.**
Správce a kontakt: Daniel Lošák, info@losak.cz.

Technická předloha zásad pro Android 2.2.0, zveřejněných na webu 20. 12. 2026.
Týž den po vydání byla na web i sem doplněna věta o adrese vlastního DNS serveru v exportu (oddíl 3).
Odkazy s číslem D vedou na technickou evidenci a na webu se vynechávají.
Při rozporu platí české znění na webu.

## 1. K čemu NetKit používá data

NetKit je nástroj pro diagnostiku a správu vlastních nebo povolených sítí.
Nemá uživatelský účet ani server pro ukládání vašich profilů. Neobsahuje reklamy,
analytiku používání ani automatické odesílání hlášení pádů autorovi. Některé funkce
komunikují se zařízeními ve vaší síti nebo s internetovými službami popsanými níže.
Příjemce spojení vidí jeho zdrojovou IP adresu, čas a provozní metadata.
[D01](data-toky.md#d01), [D09–D17](data-toky.md#d09)

## 2. Co zůstává uložené v aplikaci

V soukromém úložišti aplikace jsou zařízení Wake-on-LAN (včetně MAC a cíle),
SSH profily (jméno, adresa, uživatel, startovací příkaz), veřejné klíče a údaje
pro ověření SSH serverů. Tato metadata nejsou aplikací šifrována. Nevkládejte
hesla do názvů, poznámek ani startovacích příkazů.
[D02](data-toky.md#d02), [D03](data-toky.md#d03)

Heslo se ukládá, pokud si zvolíte jeho zapamatování. Uložená SSH hesla a privátní
klíče jsou v souborech šifrovaných AES-GCM; šifrovací klíč chrání Android Keystore.
Úroveň hardwarové ochrany závisí na telefonu. Při použití jsou tajemství také
dočasně v paměti. Původní soubor importovaného klíče aplikace nemaže.
[D04](data-toky.md#d04), [D18](data-toky.md#d18)

Historie rychlosti uchovává posledních 20 výsledků, čas, server, typ sítě a dostupné
údaje Wi-Fi včetně názvu sítě (SSID), frekvence, signálu a rychlosti linky. Ukládá
se také vlastní URL LibreSpeed, poslední hostitel a port iperf3, potvrzení upozornění M-Lab
a nastavení aplikace.
Souhlas s automatickým hledáním zařízení je přiřazen k síti pomocí lokálního
HMAC otisku; samotné SSID v této evidenci souhlasů není čitelné.
[D05](data-toky.md#d05), [D06](data-toky.md#d06)

Nástroje pro jeden cíl sdílejí místní historii posledních 10 cílů (IP adresy, názvy hostitelů
a DNS, ASN nebo URL) a až 30 oblíbených s volitelným názvem. U URL se do historie ukládá i cesta.
Parametry a fragment se uchovají jen při výslovném přidání celé URL mezi oblíbené. Historii lze
vymazat v Nastavení nebo v nabídce u pole cíle. Oblíbené cíle odeberete jednotlivě. Rozcestník si zvlášť pamatuje názvy tří naposledy otevřených nástrojů. Tato trojice se nezálohuje.
[D29](data-toky.md#d29)

Historie rychlosti zahrnuje i měření iperf3 včetně jména nebo adresy vašeho serveru
a portu. Poslední server iperf3 i obě historie lze v Nastavení samostatně smazat. K SSH profilům se ukládají také snippety (pojmenované texty k odeslání
do terminálu), pravidla přesměrování portů (`-L`), volba SOCKS proxy (`-D`) a volba
přeskokového serveru (ProxyJump). Ani tyto údaje aplikace nešifruje, do snippetů proto
nevkládejte hesla.
[D28](data-toky.md#d28), [D30](data-toky.md#d30)

Seznamy zařízení nalezených při Wi-Fi a LAN skenu, živé grafy, veřejná IP a údaje mobilní karty jsou
běžně v paměti. Trvale se z nich ukládají jen tyto výjimky: volitelný soupis LAN, vybrané údaje Wi-Fi u měření
rychlosti (viz výše), místní snímky widgetů Stav sítě, Mobilní síť, Veřejná IP, Rychlost
a Dostupnost cílů (viz níže), exporty, které sami vytvoříte, a zařízení Wake-on-LAN, které
z detailu nalezeného zařízení ve skenu LAN založíte (název, adresa a MAC se uloží až po vašem
potvrzení formuláře). Jiné údaje mobilní karty se neukládají (oddíl 7). NetKit čte počítadla
přenesených bajtů pro graf provozu, nikoli obsah cizích paketů.
[D07](data-toky.md#d07), [D08](data-toky.md#d08), [D15](data-toky.md#d15)

Soupis LAN zapínáte pro jednotlivou síť se známým SSID a bránou. V soukromém souboru telefonu
pak zůstane popisek sítě (obvykle SSID), IPv4, dostupná MAC z NetBIOS, zjištěné jméno a zdroj,
první a poslední výskyt, vlastní názvy a poznámky. Soubor není samostatně šifrovaný. Soupis se doplňuje po dokončeném skenu. Zapnutí soupisu samo nespouští sken ani sledování na pozadí. Vypnutím můžete soupis ponechat nebo smazat.
Zařízení můžete zapomenout v detailu, jednu či všechny sítě smazat v Nastavení.
[D35](data-toky.md#d35)

Widget stavu sítě zobrazuje na ploše poslední údaje o signálu a lince, odezvu brány,
poslední měření rychlosti a bez Wi-Fi operátora, typ a sílu signálu mobilní sítě.
Název Wi-Fi a veřejnou IP s poskytovatelem do snímku uloží jen po zapnutí příslušné
volby. Na zamčené obrazovce je skryje. Obnovení widgetu přečte rádiové údaje telefonu
bez síťového dotazu. Jen když máte zapnutou volbu veřejné IP i zjišťování veřejné IP
v Přehledu, klepnutí na obnovení nebo uložení nastavení widgetu zjistí veřejnou IP
stejně jako Přehled; se zapnutou volbou názvu Wi-Fi ho aplikace v tu chvíli přečte,
což systém zaznamená jako přístup k poloze. Náhledy ve výběru widgetů obsahují jen
vzorová data. WoL widget a připnuté zkratky ukazují vámi zvolené
názvy zařízení či profilů lidem, kteří vidí plochu. Dlaždice signálu jen otevře Přehled.
Widget Mobilní síť načte údaje při otevřeném Přehledu, po klepnutí na obnovení nebo při
uložení nastavení widgetu. Telefon k tomu neposílá síťový dotaz. Pro každou SIM si v telefonu uchová lokální index slotu, operátora, typ sítě,
sílu a kvalitu signálu a čas měření. Pokud systém poskytne kanál a jeho technologii, uloží se
také pásmo obsluhující buňky (například B3), čas jeho zjištění a případné označení odhadu.
Widget k tomu nežádá polohu. Číslo kanálu, identifikátory buňky ani čísla SIM se neukládají. Widget Veřejná IP ukazuje
veřejnou IPv4/IPv6 a poskytovatele, které zjistil Přehled nebo klepnutí na widget, a to
jen se zapnutým zjišťováním veřejné IP; vypnutí zjišťování jeho kopii smaže. Na zamčené
obrazovce adresu ani poskytovatele neukazuje. Tlačítko kopírování vloží adresu do schránky.
[D15](data-toky.md#d15), [D26](data-toky.md#d26)

Widgety WoL – více zařízení, SSH, Rychlost a Dostupnost cílů ukazují na ploše vámi zvolené názvy
zařízení, profilů a cílů a poslední výsledky. SSH widget neukládá adresu, uživatele ani klíč a připojení
vždy potvrzujete v aplikaci (včetně zámku SSH). Tlačítko testu rychlosti otevře aplikaci a spustí test
se stejnými dotazy a souhlasy jako v aplikaci. Widget Dostupnost cílů po klepnutí, a pokud to zapnete
i přibližně každých 30 minut, pošle zvoleným cílům ping nebo TCP spojení a přeloží jejich jména přes
DNS aktivní sítě. Kontrolujte jen vlastní sítě a zařízení.
[D32](data-toky.md#d32)

## 3. Diagnostika sítě, Wake-on-LAN a SSH

DNS dotazy obsahují hledané jméno nebo IP a dostává je resolver příslušné sítě
(a případně navazující DNS servery). Ping, traceroute a testy portů posílají sondy
na zvolené cíle. Vyhledávání zařízení používá také mDNS, SSDP a NetBIOS. Automatické
hledání v LAN se spustí až po vašem souhlasu pro danou síť; hledat lze i ručně.
Popis UPnP zařízení se načítá nešifrovaným HTTP jen z ověřené adresy nalezeného
zařízení ve vlastní podsíti. Tyto sondy a místní discovery protokoly nejsou
šifrované; šifrování DNS závisí na použitém resolveru a cestě.
[D09](data-toky.md#d09), [D10](data-toky.md#d10)

Živý Přehled automaticky měří odezvu brány a internetového cíle (výchozí
`1.1.1.1`, Cloudflare) a DNS odezvu (výchozí jméno `one.one.one.one`).
Sondy běží při aktivním živém Přehledu a končí při jeho opuštění nebo přechodu
aplikace do pozadí. Cíle lze změnit. Vypnutí zjišťování veřejné IP tyto sondy nevypíná.
[D16](data-toky.md#d16)

Ruční diagnostika připojení odešle na aktivní síti dotaz DNS na jméno z Přehledu a ping na zvolený cíl. Na Wi-Fi ověří také odezvu brány. Stav přihlašovacího portálu přečte od Androidu. Výsledek drží v paměti. Při sdílení dostane vybraná aplikace závěr, stavy kroků a případné místní adresy rozhraní a brány.
[D34](data-toky.md#d34)

Nástroj Sousedé na váš pokyn vyšle v připojené Wi-Fi nešifrované broadcasty MNDP a Ubiquiti. Odpovědi mohou obsahovat IP, MAC, název, model, verzi systému, rozhraní a dobu běhu zařízení. Výsledky zůstanou v paměti. Adresu můžete zkopírovat do schránky.
[D33](data-toky.md#d33)

Wake-on-LAN odesílá nešifrovaný paket obsahující MAC probouzeného zařízení na vámi
zvolený cíl nebo broadcast. Volitelně ověřuje odpověď zařízení. Výchozí cesta paketu i DNS cíle vede přes Wi-Fi mimo VPN.
Pokud u vlastního cíle povolíte VPN, jméno cíle překládá aktivní VPN, případně Wi-Fi, když VPN chybí.
Adresa v podsíti připojené Wi-Fi dostane paket přes Wi-Fi, i kdyby šlo o jinou síť se stejným rozsahem.
Ostatní adresy vyžadují aktivní VPN s cestou k cíli. VPN může běžet nad mobilními daty. Kontroly odpovědi
použijí stejnou síť jako paket. Volbu VPN přenáší export WoL v JSON a konfigurační záloha. CSV ji nepřenáší.
[D11](data-toky.md#d11)

Klepnutí na Probudit ve widgetu odešle stejný WoL paket. Pokud zařízení používá
SecureOn, jeho heslo se v telefonu ukládá šifrovaně pomocí Android Keystore.
WoL paket obsahuje heslo v čitelné podobě. Při exportu zařízení se heslo vynechá. Ruční identifikace služeb
posílá zvolenému místnímu zařízení nešifrované sondy NTP, DNS nebo SNMPv2c.
Komunita SNMP se odesílá čitelně, jen když ji zadáte, a v aplikaci se neukládá.

SSH předává zvolenému serveru uživatelské jméno, autentizační údaje podle metody,
příkazy a vstup terminálu přes šifrované SSH spojení s kontrolou klíče serveru.
Privátní klíč slouží k autentizaci lokálně a neposílá se jako soubor serveru.
SSH používá systémovou síťovou trasu včetně případné VPN. Provozovatel serveru
může vést vlastní záznamy relace. Při změně hostu, portu nebo uživatele si zvolíte, zda uložené heslo ponechat pro nový cíl, nebo smazat. Pro jednotlivý profil můžete místně povolit slabší algoritmy pro starší zařízení. Import ani obnova toto povolení nepřenáší. Režim „Jen tunel“ otevře přesměrování bez shellu a bez odeslání startovacího příkazu.
[D12](data-toky.md#d12)

Pro ProxyJump volíte i mezilehlé (přeskokové) SSH servery; každý z nich vidí adresu a port
dalšího cíle. Místní přesměrování portu (`-L`) a SOCKS5 (`-D`) naslouchají po dobu relace jen
na adrese `127.0.0.1` telefonu a provoz z nich jde šifrovaně přes SSH server, který pak navazuje
spojení k vybranému cíli. Na místní port se mohou připojit také jiné aplikace v telefonu. Šifrování
mezi SSH serverem a cílem závisí na protokolu cílové služby.

Uložené příkazy (snippety) jsou v aplikaci i v exportu SSH profilů čitelné. Volitelný log zapisuje výstup serveru včetně toho, co terminál vypíše zpět,
do souboru, který vyberete. Při vložení více řádků ze schránky se náhled drží jen v paměti. Po potvrzení přijme text protistrana relace. Volitelný log jej může zachytit, pokud jej protistrana vypíše zpět. Log může obsahovat citlivé údaje. [D30](data-toky.md#d30)

SFTP přenáší jen soubory, které sami vyberete. Jejich názvy a obsah jdou šifrovaně mezi vaším SSH
serverem a úložištěm vybraným v systémovém dialogu. Vybrat můžete místní soubor
i cloudové úložiště. [D12](data-toky.md#d12)

Telnet odesílá veškerý vstup včetně hesla a příkazů zvolenému serveru v čitelné podobě.
Profil ukládá název, cíl, port a volbu zobrazení varování. Přihlašovací údaje se zadávají
až v živé relaci. U sériové konzole dostává vstup zařízení na vybraném USB portu.
Android řídí přístup ke konkrétnímu USB převodníku. [D31](data-toky.md#d31)

Při spuštění nástroje DNS záznamy dostane jméno a typ záznamu standardně resolver aktivní sítě. Zadáte-li IP jiného DNS serveru, obdrží dotaz tento server nešifrovaně na portu 53 přes UDP a při zkrácené odpovědi také přes TCP. Cestu určuje adresa serveru. Dotaz na místní server může jít přes Wi-Fi mimo VPN. Adresa zadaného resolveru se neukládá do historie, předvoleb ani zálohy. Je však součástí výsledku, a tedy i jeho exportu, kopie nebo sdílení.
Volba porovnání odešle stejný dotaz také resolveru Wi-Fi mimo VPN a může mu prozradit
interní název. Porovnání je dostupné jen bez vlastního DNS serveru. Ve Web/TLS dostane zadaný server a případné cíle přesměrování zdrojovou
IP, čas, označení klienta `NetKit/<verze>` a požadovanou cestu včetně parametrů. HTTP přenáší tyto údaje nešifrovaně.
Spuštění RDAP odešle zadanou veřejnou IP nebo ASN službě rdap.org a regionálnímu
registru přes HTTPS. Oba dostanou také označení klienta `NetKit/<verze>`.
Službu rdap.org provozuje soukromá osoba. Podle provozovatele se jednotlivé dotazy
nelogují. Souhrnné statistiky člení podle zdrojové sítě (/24 u IPv4, /48 u IPv6),
User-Agentu, kódu odpovědi a HTTP originu. Jak dlouho uchovává údaje příslušný
regionální registr, NetKit neověřuje. [Informace provozovatele](https://about.rdap.org/)

RDAP lze vypnout společně se zjišťováním veřejné IP. Výsledky
zůstávají v paměti, DNS záznamy můžete sami exportovat.
[D23](data-toky.md#d23), [D24](data-toky.md#d24), [D25](data-toky.md#d25)

## 4. Rychlostní test

Při ručním testu iperf3 vidí vámi zvolený server zdrojovou IP, parametry a výsledek
měření. Parametry, testovací data a výsledky se přenášejí nešifrovaným TCP.
Poslední hostitel a port se ukládají pro další test. Výsledek včetně cíle je také ve společné
historii měření. Do diagnostického reportu se veřejná adresa nebo jméno serveru dostane jen
s vaším souhlasem. Délku uchování na serveru určuje jeho provozovatel. [D28](data-toky.md#d28)

Test začíná na vaši akci a může přenést velké množství dat i přes mobilní síť.
Vybraný LibreSpeed server (preset `rychlost.zelina.eu` nebo vaše vlastní HTTPS URL)
vidí veřejnou zdrojovou IP, čas a provoz testu a identifikaci klienta/verze.
Aplikace používá HTTPS, neodesílá uloženou historii ani seznam Wi-Fi sítí a nevolá
telemetrický endpoint LibreSpeed. Zjištění IP přes `getIP.php` nežádá zjištění ISP
pomocí `isp=true`. Nelze tím zaručit, že provozovatel serveru nevede přístupové logy.
[D05](data-toky.md#d05), [D13](data-toky.md#d13)

NDT7 používá vyhledání serveru M-Lab přes HTTPS a měření přes šifrované WSS.
M-Lab dostává veřejnou IP, výsledky a metadata spojení včetně klienta/verze a času.
**M-Lab výsledky včetně veřejné IP zveřejňuje a uchovává dlouhodobě.** Před prvním
testem NetKit vyžaduje potvrzení upozornění. Podrobnosti a kontakt pro žádosti
jsou v [zásadách M-Lab](https://www.measurementlab.net/privacy/).
[D14](data-toky.md#d14)

## 5. Veřejná IP a poskytovatel

Při otevřeném Přehledu je výchozí zjišťování veřejné IP zapnuté. NetKit volá
Cloudflare přes HTTPS na `1.1.1.1/cdn-cgi/trace` a
`[2606:4700:4700::1111]/cdn-cgi/trace`. Cloudflare vidí veřejnou IP, čas a
User-Agent `NetKit/<verze> (Android)`. Požadavek nepřidává cookies ani identifikátor instalace.

Pro zjištění poskytovatele posílá NetKit DNS TXT dotazy do `asn.cymru.com`.
Dotaz obsahuje veřejnou IP v obráceném zápisu a následně číslo autonomního systému
(ASN). Tyto údaje tedy získává resolver aktivní sítě a služba Team Cymru.
Přehled uchovává výsledek v paměti až 10 minut pro další zjištění na stejné síti. Pokud dotaz na poskytovatele nedostane odpověď včas, Přehled a widget zobrazí zjištěnou IP a při dalším zjištění lze dotazy zopakovat i dříve. Volba
„Zjišťovat veřejnou IP“ v menu karty Připojení funkci vypne, zruší probíhající
dotazy, vymaže výsledek z paměti a smaže případné kopie veřejné IP pro widgety.
Nevymaže záznamy u příjemců.
[D15](data-toky.md#d15)

## 6. Kontrola aktualizací a otevření webů

Při zapnuté kontrole NetKit při spuštění procesu v popředí automaticky nejvýš jednou za 60 minut a při dalších návratech nejvýš jednou za 24 hodin načte
přes HTTPS soubor `latest.json`: nejdřív z `https://www.daniel.losak.cz/netkit/latest.json`
a jen při chybě nebo neplatné odpovědi z GitHub Releases
(`https://github.com/Losminek/netkit/releases/latest/download/latest.json`, GitHub
přesměruje na své úložiště `release-assets.githubusercontent.com`). Výchozí stav je
zapnuto; v O aplikaci je vypínač „Kontrolovat aktualizace“ a ruční „Zkontrolovat teď“.
Požadavek neobsahuje cookies, identifikátor zařízení ani údaje o síti. Web autora,
jeho hosting Cloudflare a případně GitHub vidí veřejnou zdrojovou IP, čas, požadovanou
cestu a User-Agent `NetKit/<verze>`. Místně se uchovává nastavení, čas posledního pokusu
a úspěchu, zdroj poslední odpovědi, poslední platný `latest.json` a skrytá verze.
Pro GitHub platí jeho [prohlášení o ochraně soukromí](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).
[D17](data-toky.md#d17)

Aplikace APK sama nestahuje ani neinstaluje. Zvolený odkaz na aktualizaci otevírá
web autora nebo GitHub v prohlížeči. Také otevření webové správy zařízení probíhá
v prohlížeči. Pro tyto návštěvy platí nastavení prohlížeče a zásady navštíveného webu.
Obrazovka licencí open source v O aplikaci funguje bez sítě.
[D22](data-toky.md#d22)

## 7. Oprávnění a mobilní síť

Přístup k síti a Wi-Fi slouží k diagnostice a připojování. Oprávnění k přesné
a přibližné poloze se žádají kvůli Wi-Fi skenu a přístupu k údajům přístupových bodů;
NetKit nezjišťuje GPS souřadnice ani nesleduje polohu na pozadí. Již udělené
oprávnění může v systémovém stavu mobilní sítě zpřístupnit také jméno operátora.
Pro ruční hledání sousedů používá NetKit oprávnění `CHANGE_WIFI_MULTICAST_STATE`. Po dobu hledání umožní příjem místních oznamovacích paketů přes Wi-Fi.
[D20](data-toky.md#d20), [D33](data-toky.md#d33)

Při prvním připojení si NetKit na podporovaných verzích Androidu vyžádá oprávnění
k oznámením. Služba na popředí udržuje otevřené relace SSH, Telnetu a USB konzole.
Z oznámení je můžete všechny odpojit. Soukromé oznámení ukazuje počet a názvy profilů.
Pokud jste profil pojmenovali adresou serveru, zobrazí se i ta. Veřejná verze na zamčené
obrazovce ukazuje jen běžící relaci. Bez služby platí pětiminutový limit na pozadí.
[D20](data-toky.md#d20)

Volitelný zámek SSH (od verze 2.0.0, výchozí vypnutý) používá systémové ověření biometrií
nebo zámkem obrazovky. NetKit dostane jen výsledek ověření, ne biometrické údaje, a nic
se kvůli tomu neodesílá. [D20](data-toky.md#d20)

`READ_PHONE_STATE` slouží k zobrazení obou SIM a typu sítě; žádá se z mobilní karty.
`READ_BASIC_PHONE_STATE` slouží k základnímu typu sítě bez samostatného dialogu.
Mobilní karta používá jméno operátora, lokální index SIM/slot, typ sítě, sílu
signálu, roaming a stav služby. **Nečte telefonní čísla, IMEI, IMSI ani ICCID**,
obsah či historii hovorů. Údaje mobilní karty se neposílají ven. Místní snímky widgetů
Stav sítě a Mobilní síť uchovávají lokální index SIM, operátora, typ sítě a sílu a kvalitu
signálu. Mobilní síť může navíc uchovat pásmo obsluhující buňky (oddíl 2).
[D08](data-toky.md#d08), [D20](data-toky.md#d20), [D26](data-toky.md#d26)

Rozbalený „Detail buňky“ (od verze 2.0.0) čte s již udělenou přesnou polohou
a oprávněním k telefonu údaje o obsluhující a sousedních buňkách: pásmo, kanál
(EARFCN/NR-ARFCN), PCI, ID buňky, TAC, šířku kanálu, timing advance a sílu signálu.
ID buňky s TAC může prozradit přibližnou polohu, proto se tyto údaje **zpracují jen
v zařízení**: zobrazí se, drží se jen v paměti po dobu otevřeného detailu a nikdy se
neukládají, neexportují, nesdílejí, neposílají ven ani nejsou v diagnostickém reportu.
[D08](data-toky.md#d08)

## 8. Exporty a zálohy

Data se předávají do souboru, schránky nebo jiné aplikace, když použijete export,
kopírování či sdílení. Vybrané úložiště může být cloudové. Exporty WoL a LAN mohou
obsahovat adresy a názvy zařízení; export skenu Wi-Fi a záznamu obchůzky obsahuje
názvy a identifikátory (SSID, BSSID) okolních sítí, signál a vaše značky míst; export SSH profilů neobsahuje uložená hesla ani
privátní klíče, ale obsahuje údaje profilů včetně startovacích příkazů, čitelného textu snippetů,
přesměrování a volby přeskokového serveru.
Sdílený obsah terminálu může obsahovat citlivé údaje. Cíl vybíráte vy.
[D18](data-toky.md#d18)

Diagnostický report z Přehledu obsahuje údaje o připojení a posledních měřeních.
Teprve na váš pokyn jej NetKit zkopíruje do schránky, předá vybrané aplikaci nebo uloží
jako text či JSON. Volby pro SSID, BSSID a veřejné adresy jsou výchozí vypnuté.
Veřejnou IP/ASN, veřejně směrovatelné adresy, jméno serveru privátního DNS a adresu
vlastního serveru iperf3 mimo místní síť report obsahuje jen se zapnutou volbou
„Zahrnout veřejné adresy“. [D27](data-toky.md#d27)

Konfigurační zálohu vytvoříte v Nastavení jen na svůj pokyn do souboru, který vyberete.
Ve výchozím stavu je šifrovaná heslem, které zadáte. Obsahuje profily připojení, snippety,
přesměrování, ověřené klíče serverů, WoL zařízení, předvolby a oblíbené cíle nástrojů, servery
pro měření rychlosti a nastavení vzhledu. Uložená SSH hesla, privátní klíče, hesla SecureOn,
přihlašovací údaje SOCKS, historie měření ani souhlasy do ní nevstupují. Pokud šifrování vypnete,
soubor přečte každý, kdo k němu získá přístup. [D18](data-toky.md#d18)

Sekce soupisů je u šifrované zálohy předvolená, u otevřené ji můžete přidat ručně. Výběr platí
pro všechny uložené sítě a zahrnuje i názvy a poznámky. Instalační otisk sítě a souhlas s ukládáním zůstávají v telefonu. Sdílené výsledky, widgety, diagnostický report ani export živého skenu soupis nečtou.
Po obnově na jiném telefonu přiřadíte soupis k síti ručně. Kopii zálohy smažte u zvoleného poskytovatele.
[D35](data-toky.md#d35)

NetKit v konfiguraci Androidu zakazuje systémové zálohování i přenos soukromých
dat aplikace na jiné zařízení. Toto omezení se nevztahuje na soubory, které sami
exportujete do jiného úložiště.
[D19](data-toky.md#d19)

## 9. Vaše možnosti a mazání

Můžete odebrat oprávnění v nastavení Androidu, odvolat souhlas s automatickým
hledáním v LAN, vypnout veřejnou IP i kontrolu aktualizací.
Uložená WoL zařízení, SSH profily a snippety, nepoužívané SSH klíče a historii rychlosti lze
mazat v aplikaci. V Nastavení můžete zvlášť smazat výsledky iperf3, zapomenout posledního
hostitele a port a vymazat historii cílů nástrojů; historii cílů smaže i nabídka u pole cíle.
Oblíbené cíle odeberete jednotlivě zrušením hvězdičky. Pro odstranění všech místních dat včetně nastavení a archivů
použijte vymazání úložiště aplikace v Androidu nebo odinstalaci.
[D21](data-toky.md#d21), [D17](data-toky.md#d17)

V Nastavení můžete smazat soupis jedné sítě nebo všechny soupisy, v detailu lze zapomenout jedno zařízení. Souhlasy s automatickým hledáním spravujete samostatně.
[D35](data-toky.md#d35)

Exporty a původní importované klíče smažte samostatně tam, kam jste je uložili.
Smazání místní historie neodstraní data přijatá vzdáleným serverem ani zveřejněná
data M-Lab. Žádosti týkající se těchto dat směřujte příslušnému provozovateli.
[D18](data-toky.md#d18), [D14](data-toky.md#d14)

## 10. Správce, právní základ, práva a změny

Správce: Daniel Lošák, kontakt info@losak.cz. Na stejnou adresu můžete posílat žádosti
o ochranu osobních údajů i důvěrná hlášení zranitelností. Do veřejných hlášení nevkládejte
tajemství ani osobní údaje.

Správcem je autor jen u dat, která dostává jeho web (kontrola aktualizací a návštěvy webu).
Místní data v telefonu správce nevidí a nemá k nim vzdálený přístup; spojení na jiné služby
(LibreSpeed, M-Lab, Cloudflare trace, Team Cymru, GitHub, vaše servery) zpracovávají jejich
provozovatelé podle svých zásad.
[D01](data-toky.md#d01), [D02–D06](data-toky.md#d02)

### Web a kontrola aktualizací

Hosting zajišťuje Cloudflare Workers. Požadavky na web včetně `/netkit/latest.json`
zpřístupňují hostingu veřejnou zdrojovou IP, čas, požadovanou cestu a User-Agent. Aplikace
automaticky načítá tento soubor v popředí při startu procesu nejvýš jednou za 60 minut a při dalších návratech nejvýš jednou za 24 hodin; ruční kontrolu
spouštíte sami. Právním základem zpracování je oprávněný zájem správce na provozu
a zabezpečení webu a kontroly aktualizací (čl. 6 odst. 1 písm. f) GDPR).
[D17](data-toky.md#d17)

Záznamy jednotlivých požadavků (Workers Logs) jsou vypnuté. Souhrnné metriky provozu jsou
v účtu dostupné nejvýš tři měsíce zpětně. Požadavky, které ochrana Cloudflare zablokuje nebo
podrobí bezpečnostní výzvě, se v účtu zobrazují jako bezpečnostní události (IP adresa, země,
User-Agent, požadovaná adresa) nejvýš 31 dní. Údaje, které Cloudflare zpracovává pro
zabezpečení vlastní sítě, uchovává podle svých zásad. Tento text neslibuje mazání ani dobu
uchování dat u cizích služeb, které aplikace kontaktuje přímo.

Na stránkách NetKitu se nenačítá Turnstile ani skript analytiky. Cloudflare může při
podezřelém provozu u kterékoli stránky webu zobrazit bezpečnostní výzvu a po jejím splnění
uložit nezbytnou cookie; popisuje ji stránka Cookies a úložiště. Web používá pouze agregované
statistiky na straně Cloudflare (edge), bez analytického skriptu v prohlížeči. Cloudflare
Turnstile chrání pouze kontaktní formulář webu a načte se až při práci s ním; Resend slouží
pouze k odeslání zprávy z tohoto formuláře. Tyto služby aplikace při kontrole aktualizací
nepoužívá. Podrobnosti kontaktního formuláře a úložišť uvádějí zásady soukromí webu
a Cookies a úložiště.

### Předání do USA

Předání do USA ze strany správce se týká jen hostingu webu: Cloudflare, Inc. (USA)
zpracovává pro správce požadavky na web včetně `/netkit/latest.json` jako zpracovatel.
Předání se opírá o prováděcí rozhodnutí Komise (EU) 2023/1795 o rámci EU-US Data Privacy
Framework, v němž je Cloudflare certifikován; pro případ, že by se rámec neuplatnil,
sjednává smlouva o zpracování standardní smluvní doložky. GitHub, Inc. (USA) aplikace
kontaktuje přímo, a to jen při chybě nebo neplatné odpovědi webu u kontroly aktualizací;
odkazy na GitHub otevíráte sami v prohlížeči. GitHub tu není příjemcem ani zpracovatelem
správce, je samostatným správcem certifikovaným v témže rámci a údaje zpracovává podle
svých zásad.
[D22](data-toky.md#d22)

### Vaše práva

Máte právo na přístup, opravu, výmaz a omezení zpracování (čl. 15–18 GDPR). Stížnost můžete
podat u Úřadu pro ochranu osobních údajů. Úplný přehled práv a způsob jejich uplatnění
uvádějí zásady soukromí webu.

### Námitka podle čl. 21 GDPR

Z důvodů týkajících se vaší konkrétní situace máte právo kdykoli vznést námitku proti
zpracování osobních údajů, které je založeno na oprávněném zájmu správce (čl. 21 odst. 1
GDPR), tedy proti zpracování k provozu a zabezpečení webu a ke kontrole aktualizací.
Námitku pošlete e-mailem na info@losak.cz.

Po námitce správce údaje dál nezpracovává, pokud neprokáže závažné oprávněné důvody pro
zpracování, které převažují nad vašimi zájmy nebo právy a svobodami, nebo pokud údaje
nepotřebuje k určení, výkonu či obhajobě právních nároků.

Změny tohoto textu budou zveřejněny na výše uvedené adrese s novým datem účinnosti.
