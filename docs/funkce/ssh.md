# Funkce: SSH klient

**Stav:** specifikace pro M1d. Náhrada ConnectBotu. Nejnáročnější funkce na bezpečnost
i UX; implementuje se poslední.

## 1. Co umí (M1)

- **Profily hostů**: název, host, port, uživatel, způsob autentizace (heslo / klíč),
  odkaz na klíč, volitelný startovací příkaz, keepalive.
- **Autentizace**: heslo, keyboard-interactive, veřejný klíč. Typy klíčů: Ed25519 (výchozí
  pro generování), ECDSA, RSA (min. 3072 bitů pro generování). Import privátního klíče
  (OpenSSH, PEM) s passphrase; generování klíče v aplikaci; zobrazení/kopírování veřejného klíče.
- **Ověření host key**: první připojení ukáže otisk (SHA256) a vyžádá potvrzení (TOFU);
  uložené otisky; **změna klíče = tvrdé varování, výchozí je odmítnout**.
- **Terminál**: `xterm-256color`, změna velikosti, scrollback (nejvýše 5000 řádků a rozpočet 8 MiB/relaci), barvy,
  řádek přídavných kláves (Esc, Tab, Ctrl, Alt, šipky, Home/End, PgUp/PgDn, `|`, `~`, `/`),
  výběr a kopírování, vkládání, nastavitelná velikost písma.
- **Více relací** vedle sebe (záložky nebo přepínač), čistý odchod (`exit`, zavření záložky).

## 2. Mimo rozsah M1

- Port forwarding (local/remote/dynamic), SFTP/SCP, jump host/ProxyJump, agent forwarding,
  X11, mosh, Telnet, sériová konzole. Zapsat do roadmapy po M1.
  *Doplněno zadáním 41 (2026-12-01):* local `-L`, dynamic `-D` (SOCKS5) a ProxyJump jsou
  implementované (§10); `-R`, agent forwarding a X11 zůstávají mimo rozsah.
- Foreground service je mimo M1. Podle rozhodnutí správce D-7 (2026-10-26) relace
  na pozadí přežívá nejvýše **5 minut**, pak se zavře; systém může proces ukončit dříve.
  *Doplněno zadáním 42 (2026-12-02, D30):* s povolenými oznámeními drží relace služba na
  popředí bez limitu; bez oznámení platí 5 minut (§11). SFTP prohlížeč je implementován; SCP ne.

## 3. Bezpečnostní požadavky

- Hesla a privátní klíče **jen** přes `SecretStore` ([architektura.md](../architektura.md) §6),
  nikdy v databázi/JSON, logu ani v `savedInstanceState`.
- Výchozí profil používá uzavřenou nabídku. Volba pro starší zařízení je lokální pro každý
  hop a vyžaduje výslovné zapnutí. Přesná nabídka a rizika jsou v [bezpečnostní politice](../bezpecnost.md#5-politika-ssh-algoritmů).
- Žádné automatické přijetí neznámého ani změněného host key.
- Nelogovat vstup uživatele ani obsah terminálu; ladicí logy jen bez tajemství a vypnuté
  v release.
- Schránka: při kopírování z terminálu nepřidávat automatiku; vkládání neprovádí příkaz
  bez potvrzení (ochrana před paste-jackingem). Víceřádkový text ukáže dialog s počtem řádků a
  náhledem; teprve volba „Po řádcích“ pošle řádky s Enter (§17).
- `FLAG_SECURE` v SSH je přepínatelný; podle D-3 výchozí release zapnuto, debug vypnuto.
  Na API 33+ se při stejné volbě vypne i náhled v přehledu aplikací.
- Volitelný zámek SSH vyžaduje ověření uživatele při přístupu k chráněným funkcím (zadání 50, viz níže).

## 4. Technické volby (rozhodne implementátor po rešerši, zápis do `zavislosti.md`)

| Oblast | Kandidáti | Na co se dívat |
|---|---|---|
| SSH protokol | sshj, Apache MINA SSHD, ConnectBot `sshlib`, JSch (fork mwiede) | licence (jen permisivní), poslední aktivita, funkce s Ed25519 a moderními KEX/šiframi, chování s Bouncy Castle na Androidu (Android má vlastní zkrácený provider), velikost |
| Terminálový emulátor + view | `termlib` z ConnectBotu, `terminal-emulator`/`terminal-view` z Termuxu, vlastní minimální | licence jednotlivých modulů (ověřit v repu, ne z paměti), kvalita VT100/xterm, podpora Compose/View, údržba |
| Úložiště klíčů | Android Keystore + AES-GCM v `noBackupFilesDir` | StrongBox dostupnost, export |

Pokud jediná použitelná varianta má nepermisivní licenci, implementátor **zastaví** a předloží
rozhodnutí (D7), nekopíruje kód.

## 5. Kritéria funkce

- Profily a otisky host key se ukládají a čtou; heslo/klíč nikdy mimo `SecretStore`
  (test, že serializovaný JSON neobsahuje tajemství).
- Policy algoritmů je zakódovaná a testovaná (konkrétní algoritmy odmítnuty).
- Proti **testovacímu sshd na hostu** (`10.0.2.2:<port>`, postup v [testovani.md](../testovani.md)):
  přihlášení heslem, přihlášení klíčem, odmítnutí špatného hesla, TOFU potvrzení, odmítnutí
  po změně host key, `ls`/`top` renderuje správně, změna velikosti se přenese, Ctrl-C funguje.
- Zavření záložky ukončí spojení (na straně hosta zmizí relace).
- **Fyzický test (správce):** připojení k reálným strojům (Linux server, MikroTik, Cisco/Huawei
  přes Tabby alternativně), práce v `nano`/`htop`/CLI síťových prvků; porovnat s ConnectBotem
  (klávesy, barvy, škálování) a zapsat rozdíly.

## 6. Implementační stav M1d (2026-10-25)

§1–5 zůstávají specifikací a akceptačními kritérii. Tento oddíl popisuje napsaný kód,
**neoznačuje M1d za přijaté**. Souhrn skutečných běhů testů je v interním reportu příslušného
řezu; samotná implementace nebo unit test nenahrazuje ověření v emulátoru
ani na správcově telefonu.

| Oblast | Implementace | Zbývající rozdíl / ověření |
|---|---|---|
| Profily | DataStore + JSON, CRUD, host/port/uživatel, heslo/klíč/keyboard-interactive, keepalive, jednorádkový startovací příkaz; export profilů bez tajemství i bez secret/key referencí | Import/export celého úložiště klíčů není součástí; výchozí příkaz se vykoná po explicitním potvrzení připojení |
| Klíče | Generování Ed25519, ECDSA P-256 a RSA 3072; import OpenSSH/PEM s passphrase; veřejný klíč lze zobrazit/kopírovat | Import RSA od 2048 bitů, do 3071 bitů včetně štítek „slabší“; privátní export není v UI |
| Host key | SHA256 fingerprint, explicitní TOFU, atomické vložení nového klíče, přesné připnutí veřejného klíče pro `[host]:port` | Změněný klíč nelze přijmout v připojovacím dialogu. Po nezávislém ověření lze starý záznam explicitně zapomenout; tím se zavřou relace |
| Autentizace | JSch password, publickey, keyboard-interactive; dialog identifikuje lokální profil a `uživatel@endpoint` odděleně od textu serveru | Interoperabilita vendorů a skutečného MFA zůstává fyzickému testu |
| Terminál | Vlastní parser podmnožiny xterm (zadání 43, oddíl „Terminál xterm-256color“ níže): `xterm-256color`, SGR 16/256/truecolor a atributy, alternativní obrazovka, scroll region, DECOM, vkládání/mazání znaků a řádků, široké a kombinující znaky, DEC čárová grafika, titulek OSC 0/2 (jen zobrazení), bracketed paste; PTY resize s debounce, nastavení písma, max. 5000 řádků a 8 MiB kompaktní historie | **Není úplný xterm:** myš, sixel/obrázky, OSC 52, dotazy na barvy/titulek, VT52, levý/pravý okraj (DECLRMM), dvojitá šířka/výška řádku a 8bitové C1 nejsou implementované; ZWJ emoji sekvence se kreslí po složkách. Skutečné `vim`/`htop`/`mc`/`tmux` ověřuje fyzický checklist |
| Vstup | Přímý `InputConnection` bez lokálního echa; Enter, Backspace, Tab, Ctrl/Alt, DECCKM šipky, Home/End, PgUp/PgDn, Insert/Delete, F1–F12, Shift-Tab a Ctrl+šipky. Maskované pole „Text pro terminál“ zůstává jako rozbalitelná záloha | Nová přímá IME cesta musí projít instrumentací s reálným fokusem a viditelnou klávesnicí; interaktivní aplikace ověří správce |
| Schránka | Výběr/kopírování a explicitní kopie výpisu; vložení vždy přes potvrzovací dialog (od zadání 72, §17): po řádcích s Enter, nebo jako jeden řádek do vstupního pole | Řídicí znaky se nahrazují mezerou. „Po řádcích“ příkazy opravdu spustí, dialog to řekne předem |
| Relace | Nejvýše čtyři aktivní relace, zavření jednotlivě/všech, reconnect; standardní Android route včetně VPN; `NetworkCallback` upozorní na možnou ztrátu spojení | Pozadí max. 5 minut bez oznámení; s oznámeními služba na popředí `specialUse` (zadání 42, §11); stav „nejspíš ztraceno“ je varování podle změny sítě, nikoli důkaz TCP disconnect |
| Soukromí obrazovky | `FLAG_SECURE` + recents API33, no-learning/no-suggestions, bez ukládání vstupu do saved state | IME příznaky jsou žádost vůči klávesnici. Biometrika zůstává M2 |

Vybráno `com.github.mwiede:jsch` (od 2026-12-20 verze 2.28.9) s Bouncy Castle lightweight API pro moderní
algoritmy na Androidu. Systémový BC provider se nenahrazuje. Licence a oficiální POM
jsou v [evidenci závislostí](../zavislosti.md); přesné allowlisty v
[bezpečnostní politice](../bezpecnost.md#5-politika-ssh-algoritmů).

Pro terminál byl zvolen vlastní parser. Ověřená nejstarší publikovaná varianta
`org.connectbot:termlib:0.0.2` již požaduje novější sadu AndroidX/Compose; její
[POM](https://repo.maven.apache.org/maven2/org/connectbot/termlib/0.0.2/termlib-0.0.2.pom)
uvádí Core 1.17.0, Kotlin 2.2.21 a Compose BOM 2025.11.00. Do aktuálně ověřené sady
SDK 35 se proto nepřidala bez samostatného posouzení kompatibility. To není tvrzení,
že `termlib` má nepovolenou licenci: projekt deklaruje Apache-2.0 a libvterm MIT.
Výhodou vlastního parseru je žádná další nativní závislost; cenou je výše uvedená
neúplná emulace, kterou musí další řez vyřešit před tvrzením o plné náhradě ConnectBotu.

## 7. Opravy revize 05 (2026-10-26, stav implementace)

Následující stav nahrazuje odpovídající historické buňky §6; skutečné výsledky testů
jsou v interní pracovní záznam.

- Resize primární obrazovky drží kurzor viditelný a přesune horní řádky do historie;
  zvětšení je vrací jen s kurzorem na posledním řádku. Alternativní obrazovka vlastní historii nemá a nezahazuje uloženou
  primární obrazovku při přepnutí klávesnice. Nepodporované CSI prefixy a mezilehlé
  bajty se ignorují, nejsou interpretovány jako SGR.
- Relace se při otevření pickeru, zamčení či přepnutí aplikace okamžitě nezavírají.
  Na pozadí mají limit **5 minut** (`SshBackgroundPolicy.BACKGROUND_GRACE_MILLIS`),
  měřený monotónním časem včetně uspání. Návrat po limitu také relace zavře, i kdyby
  systém pozdržel coroutine. Ukončení aktivity/ViewModelu a explicitní zavření relace
  je uzavře; dostupná je akce „Zavřít všechny relace“. Android může proces ukončit
  dříve; bez foreground service nejde o garanci pěti minut živého spojení.
  Revize R5 (2026-10-26) opravila také CS/EN text `ssh_network_notice`, který chybně
  sliboval okamžité zavření při odchodu do pozadí. Audit textů v README, této
  specifikaci, architektuře, bezpečnosti a testovacím checklistu potvrdil shodu
  jejich pětiminutové lhůty s konstantou v kódu. Tato kontrola textů nenahrazuje
  runtime ověření životního cyklu.
- Přepínač „Zakázat snímky obrazovky“ používá `FLAG_SECURE`, na API 33+ také zákaz
  náhledu v přehledu aplikací. Výchozí stav: release zapnuto, debug vypnuto (D-3).
- Záložní vstup je maskovaný, bez autocorrect, s `TYPE_TEXT_FLAG_NO_SUGGESTIONS`
  a `IME_FLAG_NO_PERSONALIZED_LEARNING`. Android tyto příznaky popisuje jako požadavek,
  ne záruku chování všech klávesnic. Obsah vstupu se neukládá do saved state.
- Chyby rozlišují změnu klíče, autentizaci, algoritmy, DNS, timeout a nedostupné
  šifrované údaje. Import rozlišuje slabý RSA, DSA, passphrase a formát; nevypisuje
  původní výjimku knihovny ani obsah klíče.
- Preferuje se již uložený typ serverového klíče v rámci uzavřeného allowlistu.
  RSA blob `ssh-rsa` znamená pouze preferenci podpisů RSA/SHA-2, nikoli povolení SHA-1.
  AES-GCM má přednost před chacha20. Strict KEX se nabízí; podpora protistrany se
  nevynucuje. Tím nevzniká garance stejné ochrany u starých serverů.
- Poslední odmítnutý otisk zůstává v metadatech i po zapomenutí důvěry a je vidět
  v potvrzení zapomenutí i dalším TOFU. Poškozené/nepodporované SSH metadata lze
  výslovně potvrzenou akcí atomicky archivovat; IO chyba ani opravený soubor se
  neresetují. Archiv je soukromý a šifrovaná tajemství se při této obnově nemažou.

Oficiální zdroje ověřené 2026-10-26:
[EditorInfo](https://developer.android.com/reference/android/view/inputmethod/EditorInfo#IME_FLAG_NO_PERSONALIZED_LEARNING),
[InputType](https://developer.android.com/reference/android/text/InputType#TYPE_TEXT_FLAG_NO_SUGGESTIONS),
[recents screenshot](https://developer.android.com/reference/android/app/Activity#setRecentsScreenshotEnabled(boolean)),
[FLAG_SECURE](https://developer.android.com/reference/android/view/WindowManager.LayoutParams#FLAG_SECURE),
[JSch Session](https://github.com/mwiede/jsch/blob/jsch-2.28.0/src/main/java/com/jcraft/jsch/Session.java).

### Doplňující implementace 2a a UI

Přímý vstup je vlastní `DirectTerminalInput` (`TextView` + `BaseInputConnection`).
Dotyk výslovně žádá fokus a soft keyboard; `commitText` posílá text ihned, Enter
samostatný řídicí bajt. Kompozice je dočasná do potvrzení, není ukládána do zařízení;
IME nedostává okolní text terminálu. Víceřádkové/řídicí vložení se potvrzuje a
sanitizuje; bez potvrzení nespustí příkaz (volby popisuje §17). Klávesová lišta podporuje
stejné mapování jako hardware klávesnice. DECCKM `?1h/l` mění šipky i Home/End.

Veškeré aplikační textové a resize zápisy sdílejí `TerminalWritePump`, FIFO s 32
položkami. Resize je slučovaný za 100 ms; při zahlcení textové fronty se zobrazí
chyba, nevzniká neomezená fronta. Layout také slučuje změny před změnou lokální mřížky.
Historie ukládá immutable pole znaků, barev a atributů; run objekty vznikají jen
na požádání rendereru. Rozpočet historie je konzervativně `16 × počet buněk + 256`
bajtů na řádek, nejvýše 8 MiB a 5000 řádků. **Jde o rozpočet uchovávaných dat,
nikoli měření celého JVM/Android heapu** (screen, přechodné snapshoty a UI mají režii).
Test používá 6000 řádků po 240 znacích s jiným atributem každé buňky.

Profily/formuláře bez tajemství a velikost písma používají saveable stav. Hesla,
passphrase, terminálový vstup a obsah schránky se do saved state nikdy neukládají.
Akce se zalamují nebo jsou v menu; dlouhé popisy jsou sbalitelné, výzva k přístupu
jen na autorizované servery zůstává viditelná. Stav změněného klíče používá chybové
barvy tématu a otisky monospace s kopírováním. Základní barvy terminálu vycházejí
z tématu, explicitní ANSI/256/truecolor barvy představují data protokolu.

Další oficiální zdroje ověřené 2026-10-26:
[BaseInputConnection](https://developer.android.com/reference/android/view/inputmethod/BaseInputConnection),
[NetworkCallback](https://developer.android.com/reference/android/net/ConnectivityManager#registerDefaultNetworkCallback(android.net.ConnectivityManager.NetworkCallback)).

### Opravy vstupu a připojení po revizi 07

- `TerminalComposition` drží pouze dočasný composing text. UTF-16 i codepoint mazání
  zachovává celé surrogate páry; přebytek před lokálním textem odešle Backspace na
  server. Codepoint mazání při neplatném surrogate v rozsahu nic nemění. Množství
  práce jednoho delete požadavku je omezené na 256 znaků v každém směru.
- Před klávesou či akcí terminálové lišty, editor action a při ztrátě fokusu se
  composing text dokončí **bez přidání Enteru**. Také přepnutí fokusu tedy může odeslat
  dosud rozpracovaný text. Uzavření InputConnection text vyčistí; odpojená relace
  nic neodesílá. Víceřádkový/řídicí obsah stále vyžaduje potvrzení vložení.
- Pravý Alt (AltGr) používá znak vypočtený Androidem s plným meta stavem a nepřidává
  terminálový ESC/Ctrl prefix; levý Alt dál funguje jako terminálový Meta. Čisté testy
  pokrývají české symboly `@`, `\`, `|`, `{`, `}` přes injektovaný layoutový resolver;
  skutečné české rozložení Bluetooth klávesnice zůstává fyzickým testem.
- Reconnect nejprve vyžaduje stejné potvrzení cíle a `startupCommand` jako nové
  připojení. Výpis původní relace zůstává viditelný při potvrzení i navazování nového
  spojení; nový terminál jej nahradí až po připojení. Při neúspěchu původní výpis
  zůstane. Generace transportu brání pozdním callbackům starého spojení přepsat nový stav.
- Zvětšení primární obrazovky obnovuje historii jen s kurzorem na posledním řádku;
  smazaná obrazovka po Ctrl+L se tedy při změně IME nenaplní starými řádky. Uložený
  kurzor se posouvá spolu s obnovenými řádky.
- Chyba zápisu nebo změny PTY velikosti je chyba spojení, nikoli běžný konec. První
  konkrétní příčina se zachová i přes následný timeout či zavření socketu. Odmítnutí
  neznámého klíče má vlastní kategorii; timeout dialogu změněného klíče zůstává změnou
  klíče. Aktuálně nabídnutý klíč není duplicitně označen jako předchozí odmítnutí.
- TOFU a autentizační dialogy mají limit **180 s** (`SshPromptPolicy`). Celý handshake
  má rozpočet **600 s = 3 × 180 s + 60 s síťové rezervy**. Jde o horní hranici, server
  může přihlášení ukončit dříve. DNS má zvlášť 10 s; vlastní socket factory má 15 s
  celkem a nejvýše 5 s pro jednu IP. `Session.connect(20000)` nastavuje během handshake
  socket read timeout 20 s, ne 20s limit pro uživatelský dialog. Navázání shell kanálu
  má vnější limit 20 s a JSch limit 15 s. Pětiminutová politika pozadí se nemění.

Tyto změny mají regresní testy v `TerminalCompositionTest`, `TerminalBufferTest`,
`SshPromptPolicyTest`, `SshConnectionOutcomeTest` a `SshAttemptGateTest`. Stav skutečně
provedeného buildu a emulátorových/telefonních scénářů patří do reportu 08;
existence testu není tvrzením o jeho průchodu.

Oficiální zdroje pro tuto opravu ověřené 2026-10-26:
[InputConnection — jednotky mazání a surrogate páry](https://developer.android.com/reference/android/view/inputmethod/InputConnection),
[KeyEvent — levý/pravý Alt a výpočet znaku](https://developer.android.com/reference/android/view/KeyEvent),
[JSch 2.28.0 Session.connect — socket timeout](https://github.com/mwiede/jsch/blob/jsch-2.28.0/src/main/java/com/jcraft/jsch/Session.java).

## 8. Import profilů z PC

Tento oddíl popisuje formát v1 z PC skriptu. Importní dialog nyní přijímá
také v2 a starý export telefonu; jejich přenos nastavení a omezení popisuje §9.

PC skript `tools/netkit_ssh_export.py` (jen standardní knihovna Pythonu 3.12) převede
aliasy z `~/.ssh/config` na importní soubor `netkit-ssh-profiles` v1 (formát je závazně
popsaný v interní pracovní záznam) a volitelně rozdá veřejný klíč telefonu.
Spouští se na vlastním PC, ne v repozitáři ani v CI.

Při změně hostu, portu nebo uživatele existujícího profilu import odpojí uložené heslo a po úspěšném zápisu ho smaže; při dalším připojení ho uživatel zadá znovu. Pokud smazání šifrovaného souboru selže nebo proces skončí mezi zápisem profilů a smazáním, zůstane soubor bez reference: nic ho nepoužije, ale ani neuklidí (toto omezení importu trvá i po zadání 71; editor při odpojení hesla ukládá lokální požadavek na dokončení úklidu). Úklid osiřelých tajemství je otevřený bod pro další milník.

### Doporučený postup

1. V aplikaci vygenerovat Ed25519 klíč s komentářem např. `netkit@telefon` a veřejnou
   část uložit/přenést na PC jako soubor `.pub`.
2. Rozdat veřejný klíč na hosty:
   `python3 -I tools/netkit_ssh_export.py install-pubkey --key ~/netkit.pub --only pve,pbs`
   (nebo `--all`). U každého hosta se zeptá `Přidat klíč na <alias> (<user>@<host>:<port>)? [y/N]`,
   `--yes` dotaz vynechá, `--dry-run` jen vypíše příkazy `ssh-copy-id -f -i <klíč> <alias>`.
   Heslo/2FA se zadává v terminálu; limit 120 s na hosta, nenulový návratový kód při selhání.
   `-f` znamená, že ssh-copy-id nekontroluje, zda klíč na serveru už je (bez privátní části
   to neumí); opakované spuštění tedy přidá duplicitní řádek do `authorized_keys`.
3. Vytvořit importní soubor:
   `python3 -I tools/netkit_ssh_export.py export --out ~/netkit-ssh-profiles.json`
   (výchozí podpříkaz i cesta; `--only a,b`, `--config`, `--default-user`, `--source`).
4. Soubor přenést do telefonu, v aplikaci importovat (nové profily dostanou vybraný klíč)
   a soubor na PC i v telefonu smazat.

### Co skript dělá

- Aliasy hledá v řádcích `Host` včetně `Include` (glob, relativní cesty vůči `~/.ssh` jako
  OpenSSH, hloubka max. 16, ochrana proti cyklu). Vzory s `*`, `?`, `!` jdou do `skipped`
  jako `WILDCARD` (`Host *` se nevypisuje).
- Každý alias vyhodnotí `ssh -G <alias>` (bez připojení, bez shellu, limit 5 s). Tím platí
  `Match`, `Include` i výchozí hodnoty přesně jako u OpenSSH. Pozor: `Match exec` v configu
  se při tom spustí. `ssh -G` vždy doplní uživatele (místní login), proto `--default-user`
  se uplatní hlavně ve zjednodušeném vlastním resolveru, který se použije, když `ssh` chybí
  (první shoda vyhrává, `Host *` jako výchozí; aliasy ze souborů s `Match` → `MATCH`).
- Přeskočí `ProxyJump` (`PROXY_JUMP`), `ProxyCommand` (`PROXY_COMMAND`), prázdný host
  (`MISSING_HOST`) a vše, co neprojde pravidly `SshProfile.valid()` nebo chybí uživatel
  (`UNSUPPORTED_OPTION`); důvod vypíše na stderr. Nejvýše 200 profilů, jinak chyba
  s doporučením `--only`.
- Skupina: komentář `# netkit-group: <název>` přímo nad řádkem `Host` (max. 60 znaků),
  jinak název souboru z `Include` bez přípony.

### Bezpečnost

- Soubor neobsahuje hesla, klíče, passphrase ani cesty `IdentityFile`; obsahuje ale názvy
  hostů, adresy, porty a uživatelská jména → **citlivý**. Přenášet kabelem nebo přes vlastní
  NAS, ne přes cloud/chat; po importu smazat.
- Výstup se zapisuje atomicky s právy `0600`. Zápis do git pracovního stromu skript odmítne
  (ochrana proti omylem commitnutému souboru), `--force` to vědomě povolí.
- `install-pubkey` odmítne soubor obsahující privátní klíč, víc řádků nebo jiný typ než
  `ssh-ed25519`, `ecdsa-sha2-nistp256/384/521`, `ssh-rsa`. Klíč na server přidává jen
  ssh-copy-id po potvrzení; odvolání = smazat řádek s komentářem `netkit@…` v `authorized_keys`.
- Git hosting (`github.com`, `gitlab.com`, `bitbucket.org`, `codeberg.org`, Azure DevOps) se
  v exportu i v `install-pubkey` vynechá jako `UNSUPPORTED_OPTION`, protože nemá shell.
- `install-pubkey --all` varuje u aliasů se slovem `audit`, `prod` nebo `production` (omezené
  a produkční účty) a připomene, že RouterOS `ssh-copy-id` nepodporuje (MikroTik: `/user ssh-keys`).

Testy: `tools/test_netkit_ssh_export.py` (syntetické configy, podvržený `ssh -G` runner,
žádné skutečné připojení). Fyzický průchod importu na telefonu ověřuje správce.

## 9. Výměnný formát v2, starý export a pořadí profilů

Android exportuje `netkit-ssh-profiles.json`: `format: "netkit-ssh-profiles"`,
`schema: 2`, `source: "netkit-android"`, pole `profiles` a prázdné `skipped`.
iOS používá stejný formát se zdrojem `netkit-ios`; import přijímá oba zdroje.
Každý profil obsahuje `alias`, `host`, `port`, `username`, `authentication`
(`PASSWORD`, `KEY`, `INTERACTIVE`), `startupCommand` a `keepaliveSeconds`.
Pořadí pole odpovídá ručnímu pořadí SSH profilů. Export v2 přidá `group` jen u vyplněné skupiny.
Import v1/v2 uloží dodanou skupinu a při chybějícím poli zachová skupinu existujícího profilu.
Telnet, sériové profily a historie použití zůstávají v zařízení.

Export neobsahuje lokální ID, `secretRef`, `keyRef`, klíče ani důvěru serverů.
Obsahuje však cíle, uživatelská jména a startovací příkazy: před přenosem ověřte,
že příkaz sám neobsahuje citlivé údaje. Limity importu jsou 256 KiB, 200 profilů
(a nejvýše 200 přeskočených řádků), omezená hloubka JSON a allowlist polí.
Před otevřením systémového dialogu pro vytvoření souboru se připraví a ověří
neměnný export. Duplicitní jména (včetně jejich výčtu) nebo překročení 256 KiB
mají konkrétní CS/EN hlášku a dialog se neotevře; nevznikne prázdný soubor.
Stejná jména při uložení profilů zůstávají povolená. Změny profilů během
otevřeného dialogu neovlivní již připravený export. Pokud Android během SAF
ukončí proces a snapshot se ztratí, po návratu se export znovu vytvoří z
aktuálního úložiště. Duplicity/velikost se znovu ověří před otevřením cíle
pro zápis a zobrazí stejnou konkrétní chybu. Soubor, který už vytvořil SAF,
může při této chybě zůstat prázdný; aplikace ho neotevře ani nepřepíše.
Varování exportu a smazaného profilu lze zavřít tlačítkem OK.

Import přijímá také v1 z PC skriptu (§8) a původní export telefonu: objekt bez
`format`, `schema: 1`, pole profilů s `name` místo aliasu a starými ID.
Staré ID se nepřebírá. `hostKeys`, `keys`, `rejectedHostKeys` musí být prázdné
seznamy a reference `secretRef`/`keyRef` null (nebo chybět); jinak se celý soubor
odmítne. **Nejde o import zálohy úložiště nebo důvěry serverů.**

Párování používá přesnou shodu aliasu a jména. V1 mění pouze host, port a
uživatele. V2 a starý export navíc aktualizují ověřování, startovací příkaz a
keepalive; náhled ukazuje každý změněný údaj jako „před → po“. Změna příkazu
má varování, protože se příkaz spustí po potvrzení připojení. Změna cíle
(host/port/uživatel) odpojí uložené heslo jako v §8. Existující `keyRef` se
podle rozhodnutí správce 2026-11-01 zachovává i při změně cíle. Při změně
samotného typu ověřování se ale nepoužívaná reference odpojí: odchod z KEY
odstraní `keyRef`, odchod z PASSWORD odstraní `secretRef` a po úspěšném zápisu
smaže uložené heslo. Náhled při aktualizaci na KEY bez existujícího klíče
výslovně požaduje jeho výběr. U nového profilu v1 ukazuje ověřování podle
aktuální volby klíče v importním dialogu.

Nové profily se přidají na konec v pořadí souboru; existující profily si
ponechají pozici. Vybraný lokální klíč dostanou nové v1 profily a nové
v2/legacy profily typu `KEY`. Ostatním typům v2 se ověřování výběrem klíče
nemění. Bez výběru zůstane nový v2/legacy `KEY` bez přiřazeného klíče.
Připojení i reconnect v tom případě nevytvoří transport a nabídnou přechod
do editoru. Totéž platí pro odkaz na již neexistující klíč. Editor výslovně
vyžádá výběr; vždy při chybějícím přiřazení nabídne „Vytvořit klíč“, i s jinými klíči v seznamu. Návrat z Klíčů
zachovává netajná rozepsaná pole, nikoli heslo. Reconnect použije přesný profil potvrzený v dialogu, včetně
cíle a startovacího příkazu. Smazaný profil odmítne chybou bez nabídky editoru,
aby editace neobnovila již smazaný profil.

Řádek správy profilu nabízí úpravu, smazání a šipky nahoru/dolů ve stylu WoL.
Na kraji seznamu a během operace jsou příslušné šipky zakázané; mají CS/EN
popisky pro TalkBack. Pořadí se ukládá v seznamu profilů, přežije restart,
promítne se do exportu a nemění se běžnou editací profilu.

Implementační a testovací důkazy jsou v reportu 32 (interní záznam);
fyzické přijetí zůstává v checklistu správce.

## 10. Produktivita: snippety, log relace, `-L`/`-D`, ProxyJump (zadání 41, 2026-12-01)

**Snippety.** Globální seznam (nejvýše 100) s volitelným omezením na jeden profil: název
(1–60 znaků), příkaz (jeden řádek, 1–4096 znaků, bez řídicích znaků včetně ESC a nového
řádku) a volba „Odeslat Enter“. Správa je v kartě *Snippety* na seznamu profilů, panel
v terminálu je vodorovný řádek nad přídavnými klávesami (nejdřív globální, pak snippety
profilu). Odeslání jde stejnou omezenou frontou zápisu jako psaní. Snippet není tajemství:
ukládá se nešifrovaně v `ssh.json` a exportuje se. Text se slovy typu `password`,
`secret`, `community`, `token`, `psk`, `heslo` vyvolá před uložením varování s volbou
„Uložit přesto“ (heuristika, neblokuje). Smazání profilu smaže i jeho snippety. Dvojice
(název, rozsah) musí být jedinečná — editor duplicitu odmítne s vysvětlením (jinak by
export selhal na `DUPLICATE_ALIAS`).

**Log relace.** Menu relace → *Zaznamenávat do souboru*: nejdřív upozornění, že log může
obsahovat citlivé údaje, potom systémový dialog pro vytvoření souboru (SAF, `text/plain`).
Nikdy není zapnuté samo. Zapisuje se od okamžiku zapnutí: hlavička s názvem relace a
časem začátku, čistý text výstupu, patička s časem konce (a důvodem, pokud log zastavil
limit nebo přetečení). Filtr (`TerminalLogFilter`, `commonMain`) odstraní CSI/OSC/DCS,
volby znakové sady a C1; CR, backspace, posun kurzoru vlevo/vpravo a mazání řádku
aplikuje jako řádkový editor, takže editace v shellu a progress bary dají viditelný text.
Celoobrazovkové programy (cursor addressing) se nerekonstruují, jejich text zůstane v
pořadí příchodu. Zápis běží mimo hlavní vlákno přes frontu 512 bloků; když ji výstup
předběhne, log se zastaví (hláška), paměť neroste. Limit 50 MiB včetně hlavičky a patičky,
pak stop s hláškou. Log končí zastavením, koncem relace nebo zavřením záložky.

**Local `-L`.** V profilu až 8 pravidel `místní port → host:port` (místní porty 1024–65535,
navzájem různé). Naslouchání **jen 127.0.0.1** (literál, vlastní `LocalForwardServer`; JSch
`setPortForwardingL` se nepoužívá, protože po EOF klienta kanál hned odpojí a zahodí odpověď)
a jen po dobu relace; cílový host překládá SSH server. Stav pravidel
je pod stavovým řádkem relace: *aktivní* s tlačítkem „Kopírovat 127.0.0.1:port“, nebo
*port obsazený* / *chyba* — chyba jednoho pravidla neruší shell ani ostatní pravidla.
Nejvýše 32 současně přesměrovaných klientů na relaci (klient nad limit se hned zavře, JSch
pro něj neotevře kanál ani vlákno). Editor upozorní, že port je během relace dostupný všem
aplikacím v telefonu. EOF jednoho směru jen polouzavře druhý (odpověď po EOF klienta dorazí).
`-R` není.

**Dynamic `-D`.** Volitelný SOCKS5 na 127.0.0.1:port, jen CONNECT, IPv4/IPv6/doména (doménu
překládá SSH server). **Výchozí je přihlášení RFC 1929**: uživatel `netkit` a náhodné heslo
(20 znaků, `SecureRandom`) nové pro každou relaci, jen v paměti a ve stavu UI (u relace se
zobrazí a lze ho zkopírovat jako citlivý obsah schránky), nikam se neukládá. Volba „Bez
přihlášení (nedoporučeno)“ v profilu je výslovná a s varováním. Parser (`Socks5`, `commonMain`) bere
vstup jako nedůvěryhodný: doména 1–253 znaků jen `[A-Za-z0-9._-]`, port ≠ 0, typované
odpovědi (07 nepodporovaný příkaz, 08 typ adresy, 05 když server cíl odmítne). Server
nejvýše 32 souběžných klientů, handshake do 10 s, otevření kanálu do 15 s, vlastní vlákna
(nezatěžují `Dispatchers.IO`); kanál se odpojí při jakémkoli selhání před předáním tunelu.

**ProxyJump.** Profil může odkazovat na jiný profil jako jump host; řetěz nejvýše 3 skoky,
cyklus i chybějící odkaz se odmítnou před jakýmkoli spojením (`resolveSshJumpChain`,
chyba *Řetěz jump hostů je neplatný*). Výběr v editoru nabízí jen profily, které cyklus
nevytvoří. Každý skok má vlastní instanci JSch, vlastní ověření klíče serveru proti
`hostKeys` pro svůj endpoint (stejné TOFU/změněný klíč jako přímé spojení) a vlastní
přihlášení; dialog ověření uvádí, pro který skok je (`jump · user@[host]:port → cíl`).
Další skok vede přes `direct-tcpip` kanál předchozí relace (vlastní `Proxy` nad
`getStreamForwarder`), takže host cíle překládá jump host jako u `ssh -J`. Keepalive
běží na prvním (socketovém) skoku; vnitřní skoky nemají vlastní socket timeout.
Startovací příkaz a forwardy patří jen cílovému profilu. Smazání profilu, který je jump
hostem, upozorní na závislé profily; ty pak ztratí odkaz a připojují se přímo.

**Výměnný formát.** Export v2 přidává volitelná pole: u profilu `proxyJump` (alias jiného
profilu ze stejného souboru) a v kořeni `snippets` (`name`, `text`, `sendEnter`, volitelně
`profile` = alias). Bez snippetů a jump hostů je soubor bajtově stejný jako dřív, takže
ho přijme i starší verze aplikace; soubor s novými poli starší verze odmítne celý
(`UNKNOWN_FIELD`, nic se nezapíše). Forwardy se neexportují (zůstávají v telefonu; import
existujícího profilu je zachová). Import: `proxyJump` je povolený v1 (PC skript) i v2,
`snippets` jen v2. Alias se hledá nejdřív v souboru, pak mezi jednoznačnými jmény profilů
v telefonu; nenalezený, cyklus nebo řetěz delší než 3 skoky přesune řádek do
„Přeskočené“ (PROXY_JUMP), i tranzitivně. Řádek bez `proxyJump` místní odkaz zachová.
Snippety se slučují podle (název, profil); snippety přeskočeného profilu se vynechají.
Nový nebo textově změněný snippet z importu má vždy `sendEnter = false` (Enter zapne uživatel
ručně); stejný text zachová místní volbu. Náhled vypíše u každého snippetu nový text, u
změněného „před → po“, a změnu existujícího snippetu je nutné výslovně potvrdit
zaškrtnutím. Potvrzení importu přehrává všechna ID vygenerovaná v náhledu
(`SshImportPlan.generatedIds`: nové profily včetně řádků přeskočených kvůli ProxyJump a
nové snippety).
Starý (legacy) export toleruje nová pole úložiště jen v jejich výchozí hodnotě.
`tools/netkit_ssh_export.py` při exportu mapuje `ProxyJump` s jediným aliasem, který je
sám exportovaný, na `proxyJump`; `a,b`, `user@host:port`, cyklus nebo delší řetěz zůstávají
přeskočené s varováním. `install-pubkey` ProxyJump dál přeskakuje.

iOS: sdílené modely a import/export jsou společné; UI pro snippety, log, forwardy a
ProxyJump na iOS není (mimo rozsah). Po změně sdíleného SSH API spustí koordinátor
workflow `iOS`. Důkazy: interní report 45.

## 11. Relace na pozadí a SFTP (zadání 42, 2026-12-02)

**Služba na popředí (`SshSessionService`, D30).** Typ `specialUse` (rozbor typů a zdroje:
[bezpecnost.md § SSH na pozadí a SFTP](../bezpecnost.md)). Běží od první živé relace do poslední,
jen s povolenými oznámeními; spojení dál vlastní `SshViewModel`, služba drží jen prioritu procesu
a oznámení.

- **Oznámení:** počet relací a názvy profilů (bez hostu/IP/uživatele), na zamčené obrazovce jen
  „NetKit: relace terminálu běží“ (od 44 společné pro SSH, Telnet a USB); klepnutí otevře záložku SSH (whitelist cíl `ssh`), akce **Odpojit vše**
  zavře všechny relace a služba skončí.
- **Oprávnění `POST_NOTIFICATIONS`:** dotaz jednou při prvním připojení. Odmítnuto → relace na
  pozadí končí po 5 minutách jako dřív a nad terminálem je varování s tlačítkem do nastavení
  oznámení aplikace. Povolení později se projeví po návratu do aplikace.
- **Konec relace = konec služby:** poslední zavřená relace, „Odpojit vše“, zavření aplikace z
  přehledu posledních (aktivita končí) i zánik procesu.
- Testovací hook: `NetKitApplication.sshBackgroundGraceMillis` (instrumentace zkracuje 5 min na 3 s).

**SFTP prohlížeč.** Menu relace → **Soubory (SFTP)**: kanál `sftp` na stávající relaci (žádné nové
přihlášení). Výpis (složky první, symlinky jako odkazy), navigace do složky/odkazu na složku a o
úroveň výš, stažení do SAF, nahrání ze SAF, nová složka, přejmenování, smazání s potvrzením (složka jen
prázdná, u odkazu jen odkaz). Průběh s velikostí, zrušení; přenos pokračuje na pozadí, dokud žije
relace. Limit 2 GiB, výpis max. 5000 položek. Jména s `/`, C0 či DEL a položky `.` a `..` se skryjí.
V zobrazených jménech prohlížeč nahradí zbývající rizikové znaky ze stejné množiny jako při vkládání (§17) otazníkem.

- Cesty: zobrazený adresář je vždy odpověď serveru na `realpath`; `..` jde jen do `realpath`.
- Nahrání a přejmenování nikdy nepřepíše existující položku: dočasný `.netkit-upload-*.part` +
  `hardlink@openssh.com`, jinak čisté RENAME; server s `posix-rename@openssh.com` bez hardlinku
  nahrání i přejmenování souboru odmítne (JSch by jinak poslal přepisující posix-rename). Zbytkový
  případ u přejmenování složek: bezpecnost.md.
- Zrušení zabere i u visícího serveru nebo poskytovatele SAF (po 2 s se kanál a stream zavřou), každá
  operace má limit nečinnosti 30 s.
- Jeden prohlížeč najednou (na vybrané relaci); zavření relace zavře i prohlížeč.
- Mimo rozsah: SCP, synchronizace složek, editace souborů, přepsání existujícího souboru, iOS.

Důkazy: interní report 46 (fáze `ssh-background`, `ssh-background-denied`,
`ssh-sftp`, `ssh-forwards-panel`).

## 12. Terminál xterm-256color (zadání 43, 2026-12-02)

**Parser a buffer** (`shared/.../ssh/TerminalBuffer.kt`, `commonMain`, převezme i iOS) jsou napsané
z veřejné specifikace xterm ctlseqs a ECMA-48 podle modelu DEC ANSI parseru (zdroje a data
v [evidenci závislostí](../zavislosti.md#15-terminál-xterm-zadání-43-ověřeno-2026-12-02)); kód
ConnectBotu ani Termuxu se nečetl. PTY hlásí `xterm-256color`, změna mřížky jde jako `window-change`.

- **Podporováno:** SGR 0–9, 21–29, 30–37/90–97/40–47/100–107, 38/48 `;5;n`, `;2;r;g;b` i dvojtečkové
  `38:2::r:g:b`; alternativní obrazovka `?47`/`?1047`/`?1049` (s DECSC/DECRC) bez scrollbacku;
  DECSTBM, DECOM, IND/RI/NEL, IL/DL/ICH/DCH/ECH/EL/ED, IRM, REP, tabulátory (HTS/TBC/CHT/CBT),
  DECSC/DECRC s atributy a znakovou sadou, DECCKM, DECAWM, DECTCEM, DECSTR, DECALN, DEC Special
  Graphics (`ESC ( 0`, SO/SI), DSR/CPR, DA1/DA2. Mazání barví pozadí aktuální barvou (BCE).
- **Široké znaky:** šířka podle Unicode 18.0 East Asian Width (W/F = 2 buňky), Mn/Me/Cf = 0
  (připojí se k předchozí buňce, nejvýše 16 znaků). Široký znak se na pravém okraji nerozdělí;
  přepsání poloviny vymaže i druhou. Tabulku generuje `tools/update_terminal_width.py`
  z lokálních souborů UCD. Vykreslení: JetBrains Mono nemá CJK ani emoji, glyf ze záložního písma
  nemá přesně dvě buňky, takže zbytek řádku za širokým znakem může být vodorovně mírně posunutý
  (snímek `ssh-xterm-alt.png`); pozice v bufferu, kurzor a kopírování jsou správně. Přesné
  zarovnání by vyžadovalo kreslení po buňkách (Canvas) — otevřený bod pro další řez.
- **Titulek OSC 0/2:** jen zobrazení v hlavičce za názvem profilu v uvozovkách (název profilu
  zůstává první, server se tak nevydává za jiný profil); řídicí a bidi znaky se odstraní, nejvýše
  128 znaků. Titulek se nikdy neposílá zpět (`CSI 21 t` ignorováno).
- **Bracketed paste (`?2004`)** obalí běžné odeslání ze záložního pole značkami
  `ESC[200~ … ESC[201~`. Řídicí znaky včetně ESC a nových řádků se před odesláním nahradí mezerou.
  Víceřádkové vložení „Po řádcích“ pošle v tomto režimu jeden blok (§17).
  Při zapnutém Ctrl nebo Alt odešle pole odpovídající klávesovou sekvenci i v režimu `?2004`.
- **Limity a bezpečnost:** escape sekvence nejvýše 256 znaků (delší se zahodí bez účinku,
  OSC/DCS se dočtou do ST/BEL), CAN/SUB ruší sekvenci, nejvýše 32 parametrů po 65535; neznámé
  sekvence se tiše zahodí. OSC 52, dotazy na barvy, odkazy OSC 8, myš a obrázky se ignorují.
- **Výkon:** buffer vrací pro nezměněný řádek stejnou instanci `TerminalRow`, Compose díky strong
  skipping překresluje jen změněné řádky a řádek kurzoru; historie se kopíruje jen při změně.
  Propustnost parseru měří `TerminalXtermTest.throughputOfTypicalAndRandomOutput` (10 MB).
- **Paleta** (`TerminalPalette`): xterm 6×6×6 a šedá rampa, základních 16 barev laděných pro
  tmavý povrch terminálu (kontrast ≥ 4,5:1, šedá 8 ≥ 3:1, test). Terminál je tmavý ve světlém
  i tmavém režimu aplikace (design.md §2); dim = poloviční míchání s pozadím, hidden = barva pozadí.
- **Klávesová lišta:** Esc/Tab/Ctrl/Alt/šipky/Enter/Backspace, rozšíření Home/End/PgUp/PgDn/
  Insert/Delete/Shift-Tab/F1–F12. Zadání 72 přidalo `?`, `|`, Ctrl+C a Ctrl+Z a opakování (§17). Myš záměrně není.

Ověření: `TerminalXtermTest` (JVM), emulátorová fáze `ssh-xterm` proti loopback fixture a fyzický
checklist SSH43 v [testování](../testovani.md). iOS UI zatím nové atributy (dim/italic/underline,
titulek) nekreslí; sdílené API zůstalo zpětně kompatibilní.

## 13. Telnet a sériová konzole přes USB-OTG (Android, zadání 44)

V záložce **Terminál** vytvoří tlačítko **SSH profil** stávající typ profilu. V nabídce **Další akce**
lze přidat profil Telnet nebo sériové linky. Všechny relace sdílejí záložky, mřížku terminálu,
klávesy, změny rozměru i akci „Odpojit vše“ v oznámení. Import a export „SSH profily“ pracuje s typem SSH.
Služba na popředí (§11) je jedna pro všechny transporty, limit čtyř živých relací i pětiminutový limit
bez oznámení platí stejně. SFTP prohlížeč (§11) je jen u SSH relace; Telnet ani sériová linka ho nenabízí.

- **Telnet** standardně používá TCP/23. Klient přijímá vzdálené ECHO a SGA, místní SGA, NAWS a TTYPE.
  Název terminálu je `xterm-256color`. Velikost okna se posílá po dohodě NAWS a při změně mřížky.
  Obsah terminálu pochází z protistrany. Enter odesílá NVT CR LF. Přihlašovací údaje se zadávají do živé relace.
- **Sériová linka** nabízí 1200–921600 Bd, 5–8 datových bitů, paritu None/Odd/Even/Mark/Space,
  1/1,5/2 stop bity a řízení toku žádné nebo RTS/CTS. Dostupné kombinace určuje ovladač konkrétního čipu.
  Chybu otevření uživatel uvidí v záložce relace. Presety pro Cisco/Huawei/Fortigate a MikroTik
  obnovují celou konfiguraci na 9600 nebo 115200 Bd, 8N1, bez řízení toku.
- Při připojení vyberte port podle VID/PID, čísla USB zařízení a portu převodníku. Odebrání kabelu
  ukončí relaci, její výpis zůstane v záložce. Nabídka klávesnice obsahuje „Odeslat BREAK (250 ms)“.
## 14. Připojený terminál na šířku (zadání 52)

V připojené relaci dostane terminál na šířku prostor hlavní navigace i lišt relace. Přepočet řádků a sloupců po otočení a otevření IME používá rozměr výstupu a předává jej vzdálenému PTY. V nabídce u přímého vstupu otevře **Zobrazit relace a klávesy** přepínač relací, profily, snippety a speciální klávesy. Při sbaleném ovládání ho rozbalí také gesto **Zpět**. Další **Zpět** otevře dialog pro zavření relace. Přechodem na Profily se obnoví navigace a SSH spojení může běžet dál.

## Zámek a seznam profilů na Androidu

Přepínač **Zámek SSH** je v seznamu profilů u ochrany obrazovky. Zapnutí i vypnutí potvrzuje systém. Odemčení platí standardně pět minut od ověření. Uživatel může zvolit 0 až 15 minut. Při nule se ověřuje každý nový vstup do SSH a každá chráněná akce. Vypršení zakryje i otevřený terminál, dialog klíčů nebo SFTP. Běžící spojení může dál obsluhovat služba na pozadí. Připnutá zkratka po odemčení ukáže obvyklé potvrzení připojení.

SSH, Telnet a USB konzole sdílejí seznam. Hledání odpovídá části aliasu, hostu, uživatelského jména nebo skupiny bez ohledu na velikost písmen. Skupina se nastavuje v editoru, maximum je 60 znaků. Ruční přesun vymění dvě zobrazené položky stejné skupiny. Abecední řazení a řazení podle posledního úspěšného připojení zachovávají uložené ruční pořadí. Nepoužité profily jsou v režimu podle použití poslední.

## 15. Vlna 6: detail chyby vyjednání algoritmů, předvyplnění z portu (2026-12-02)

- **Detail vyjednání (F5).** Když se se serverem neshodne žádný povolený algoritmus, JSch vyhodí
  `JSchAlgoNegoFailException`. Kategorie zůstává `ALGORITHMS` a banner beze změny; pod ním je nově
  detail z veřejných getterů JSch 2.28 (`getAlgorithmName`, `getJSchProposal`, `getServerProposal`):
  - nadpis s kategorií: výměna klíčů (KEX), klíč serveru (host key), šifra, integrita (MAC), komprese,
    u šifry/MAC/komprese i směr (klient → server / server → klient);
  - po rozbalení „Server nabízí“ a „NetKit povoluje“ a poznámka k možnostem řešení; tlačítko
    **Kopírovat** dá totéž jako prostý text do schránky (pro správce serveru nebo tiket).
- Návrh serveru je text řízený serverem: `shared/ssh/SshAlgorithmMismatch.kt` ponechá jen tokeny ze znaků
  názvů algoritmů (`[A-Za-z0-9][A-Za-z0-9@._+-]`, max. 64 znaků), nejvýš 40 položek, ostatní spočítá jako
  vynechané; značky `ext-info-*` a `kex-strict-*` se nevypisují. Zpráva výjimky se nezobrazuje ani neloguje.
  Testy: `SshAlgorithmMismatchTest` (commonTest), `SshRevisionTest.algorithmMismatchUsesOnlyJschGettersAndIsSanitized` (JVM).
- Při shodě nabídky serveru v neúspěšné kategorii se slabou sadou vysvětlí detail možnost
  ručního zapnutí v konkrétním profilu (§16). Další pokus spouští uživatel.
- **Předvyplnění z detailu zařízení (F1).** Port 22 otevře formulář nového SSH profilu s hostem
  a portem, port 23 formulář nové Telnet konzole s hostem a portem. Nic se neuloží ani nepřipojí bez
  potvrzení uživatele; dosavadní „Otevřít SSH“ v detailu zůstává (port 22).
- Ověření v aplikaci (banner s detailem proti serveru jen se slabými algoritmy, Kopírovat, předvyplnění):
  NOT RUN v emulátoru, fyzický checklist `docs/testovani.md`.

## 16. SSH profily v terénu (Android, D36)

- **Povolit slabé algoritmy** přidává kompatibilní nabídku až za moderní algoritmy.
  Zapnutý profil má štítek „slabé“ v seznamu i editoru. Tento souhlas platí pouze na zařízení.
  Samostatný import i obnova sekce SSH nastaví přijaté profily na výchozí přísnou sadu.
- **Změna cíle** s uloženým heslem zobrazí původní a nový cíl. Při prázdném poli hesla a zapnutém
  zapamatování se čeká na výslovnou volbu. Hlavní tlačítko „Smazat heslo“ uloží změnu bez hesla. „Ponechat heslo“ a „Zrušit“ jsou neutrální.
- **Jen tunel** vyžaduje alespoň jedno platné přesměrování `-L` nebo `-D`. Po autentizaci
  profil otevře nakonfigurované listenery na IPv4 loopbacku. Shell, PTY a startovací příkaz vynechá.
  Panel obsahuje dobu připojení, stav a adresy jednotlivých pravidel ke kopírování. Obsazený port
  má vlastní chybu. Zobrazení přihlášení SOCKS používá obvyklé odemčení.
  Životní cyklus relace, zámek, odpojení i opětovné připojení používají stejné ovládání jako SSH.
  Konec transportu se sleduje i bez čtení terminálu. Nulový interval v profilu vypíná keepalive.
- Přenos režimu „Jen tunel“ vyžaduje konfigurační zálohu se sekcí přesměrování.
  Samostatný export v2 přenáší startovací příkaz podle svého dosavadního formátu.
  Po importu nového profilu se při připojení použije běžný shell.
- Prázdný adresář nabízí „Přidat SSH profil“ a „Importovat“. Otevření editoru z detailu zařízení
  pro nečíselný název používá název „Zařízení“ z textů SSH.

Význam `-N`, `-L` a `-D` podle [manuálu OpenSSH](https://man.openbsd.org/ssh).
Interval a počet neúspěšných odpovědí používá [JSch Session](https://github.com/mwiede/jsch/blob/jsch-2.28.0/src/main/java/com/jcraft/jsch/Session.java).
Doba připojení se počítá z monotónních hodin včetně spánku zařízení. [Android SystemClock](https://developer.android.com/reference/android/os/SystemClock#elapsedRealtime()). Ověřeno 2026-12-18.

## 17. Víceřádkové vložení, klávesy CLI a konzole (zadání 72, 2026-12-18)

Platí pro SSH, Telnet i sériovou linku na Androidu. Logika je v `shared/.../ssh/TerminalPaste.kt`,
`TerminalPasteRun.kt`, `TerminalKeyRepeat.kt` a `ConsoleText.kt`; iOS ji zatím nepoužívá.

**Dialog.** Víceřádkový text ze schránky, z klávesnice i ze záložního pole vždy nejdřív ukáže počet řádků a náhled
(přes 8 řádků prvních 5 a poslední 3). CR, LF i CR LF je jeden konec řádku, prázdné řádky zůstanou.

| Volba | Co se stane |
|---|---|
| **Po řádcích** (výchozí) | Každý řádek odejde s Enter a zařízení ho hned provede. Prodleva mezi řádky 0, 50 (výchozí), 200 nebo 500 ms. Poslední řádek dostane Enter, jen když text končil koncem řádku. |
| **Po řádcích** při zapnutém bracketed paste (`?2004`) | Jeden blok `ESC[200~ … ESC[201~` bez prodlev, konce řádků uvnitř jako CR. Kdy se provede, určuje vzdálená strana; shell obvykle čeká na ruční Enter. |
| **Jako jeden řádek** | Konce řádků se nahradí mezerami, text jde do vstupního pole a neodešle se. |

**Řídicí znaky.** Kódy 0–31 a 127–159 kromě konce řádku se ve všech volbách nahradí mezerou, i tabulátor (v CLI
prvků spouští doplňování). Stejné pravidlo platí pro U+00AD, U+061C, U+180E, U+200B, U+200E, U+200F,
U+2028–U+202E, U+2060–U+206F, U+FEFF a U+FFF9–U+FFFB. U+2028 a U+2029 tedy nevyvolají Enter.
U+200C a U+200D zůstávají kvůli tvarování písma a spojeným emoji. Dialog oznámí náhradu a zobrazí náhled
z očištěných řádků, ze kterých se sestaví i přenos. Ukončovací značku bracketed paste přidává aplikace.

**Limity.** 64 KiB v UTF-8 a 2000 řádků, měřeno na původním textu. Delší text se odmítne s vysvětlením,
nic se neuřízne ani neodešle.

**Průběh a zastavení.**

- Nad vstupem je „řádek 12 z 80“ a **Zastavit**. Klávesnice, lišta, snippety, záložní pole i BREAK jsou mezitím vypnuté;
  automatické odpovědi terminálu (např. poloha kurzoru) odcházejí dál.
- Ve frontě zápisu je vždy nejvýš jeden vkládaný řádek. Další se zařadí, až transport ten předchozí zapíše. Plná fronta
  tedy znamená čekání a pořadí se nemění. Počítadlo ukazuje řádky, které transport převzal, ne které prvek zpracoval.
- Zastavení, odpojení, zavření relace a reconnect stáhnou i řádek čekající ve frontě. Zbytek se neodešle nikdy později:
  vložení patří konkrétnímu spojení, ne záložce. Nad vstupem zůstane počet potvrzeně odeslaných řádků.
- Část, kterou transport právě zapisuje (nejvýš 1024 znaků), vrátit nejde. U bloku se po zastavení ještě pošle
  `ESC[201~`, jinak by vzdálená strana zůstala v režimu vkládání.
- Přechod aplikace do pozadí vkládání nezastaví; platí stejná pravidla života relace jako jindy (§11).
- Text se neloguje, neukládá do `savedInstanceState` a nepřežije proces. Otočení displeje dialog zavře.

**Lišta kláves.** Hlavní řada: Ctrl, Alt, Esc, Tab, `?`, `|`, Ctrl+C, Ctrl+Z, šipky, Enter, Backspace, další klávesy.
Klepnutí odešle klávesu při zvednutí prstu, posun řady tedy nic nenapíše. Podržená šipka nebo Backspace se
začne opakovat po 400 ms a pak každých 60 ms; skončí uvolněním, odpojením, posunem řady i odchodem z obrazovky.
Ctrl a Alt zapnuté při stisku platí pro celé podržení. Každá klávesa má slovní popis pro TalkBack.

**Konzolové profily.**

- Sériová linka: **Enter odesílá** CR (výchozí), LF nebo CR LF. Platí pro klávesnici, lištu, snippety i vkládání.
- Telnet posílá vždy CR LF (RFC 854), nově i na konci celého řádku odeslaného najednou.
- **Lokální echo** (výchozí vypnuto) ukáže psané znaky, Enter a Backspace. Řídicí sekvence kláves neopakuje a Backspace
  maže lokálně napsané znaky i na pravém okraji a přes automatické zalomení. Pokud vzdálený výstup
  přepíše řádek nebo přesune kurzor, echo přestane tento text mazat. Rozdělené vzdálené escape sekvence
  se dokončí i při souběžném psaní. Vidět budou i hesla, proto echo nejde do logu relace.
- Zápis na sériovou linku se dělí po 256 bajtech, aby se dlouhý řádek vešel do pětisekundového limitu ovladače i při 1200 Bd.
- Zrušení formuláře se změnami se zeptá na zahození. Starší profily a zálohy se načtou beze změny. Profil s novým
  nastavením ale starší verze NetKitu ze zálohy nenačte.

Zdroje (ověřeno 2026-12-18): [xterm ctlseqs](https://invisible-island.net/xterm/ctlseqs/ctlseqs.html),
[RFC 854](https://www.rfc-editor.org/rfc/rfc854.txt),
[Compose: gesta a spotřebování událostí](https://developer.android.com/develop/ui/compose/touch-input/pointer-input/understand-gestures),
[Channel a nedoručené prvky](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.channels/-channel/).
