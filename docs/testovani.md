# NetKit — testování

**Stav 2026-10-26:** testovací postupy po revizi 07 a zadání 07. Výsledky finálního ověření patří do reportu 08; tento dokument sám není důkaz PASS.

## 1. Úrovně a co dokážou

| Úroveň | Kde běží | Dokáže | Nedokáže |
|---|---|---|---|
| JVM unit (`:shared` commonTest/jvmTest, `androidApp/src/test`) | `./gradlew testDebugUnitTest :shared:allTests` | čisté funkce (magic packet, parsery, výpočty adres, kanály, skóre), controllery s falešnými rozhraními, serializace | cokoli závislé na Android API |
| Lint | `lintDebug` | základní chyby manifestu, oprávnění, zastaralá API | logika |
| Emulátory `netkit-api35` a `netkit-api36` (headless) | `adb -s emulator-5556 …` | start aplikace, navigace, Compose UI, perzistence přes restart, WoL paket na host (`10.0.2.2`), TCP/ping/SSH proti hostu | **reálný Wi-Fi scan**, discovery fyzické LAN, WoL broadcast do reálné sítě, HyperOS chování, StrongBox |
| Fyzický telefon (správce) | ručně | vše výše uvedené „nedokáže“ | — |

Pravidlo: tvrzení „funguje na telefonu“ bez záznamu fyzického testu se nepíše. Report rozlišuje
**PASS (JVM) / PASS (emulátor) / NOT RUN (telefon)**.

## 2. Emulátor — přístup a omezení

Vlastní AVD `netkit-api35` a `netkit-api36` (cílové API od D41) bez zámku, port 5556, vždy jen jedno; požadavky na prostředí viz
[toolchain.md](toolchain.md). Sdílený `rex-api35`
na 5554 se nepoužívá a jeho PIN ani konfigurace se nemění.

```bash
adb -s emulator-5556 wait-for-device
adb -s emulator-5556 shell getprop sys.boot_completed   # očekávání: 1
```

- Adresy: host z pohledu emulátoru je **`10.0.2.2`**, emulátor leží za NATem `10.0.2.0/24`
  (router `10.0.2.1`, DNS `10.0.2.3`). LAN skener v emulátoru proto neuvidí domácí síť; slouží
  k ověření logiky a limitů, ne k ověření funkce.
- UDP broadcast z emulátoru se nedostane do reálné sítě. WoL se v emulátoru ověřuje odesláním
  na `10.0.2.2:9009` (cíl `CUSTOM`).
- Virtuální Wi-Fi emulátoru vrací jen simulované AP; neověřuje reálný scan.
- Automatizovaná instrumentace: v REX Mobile nešel `connectedAndroidTest` (UTP plugin vs
  dependency verification); postup tam byl `assemble…AndroidTest` + `adb -s … install -r -t` +
  `am instrument -w`. Pokud NetKit narazí na totéž, použít stejný postup.

## 3. Testovací cíle na hostu (build-host)

Všechno běží pod uživatelem `tester`, bez sudo, na vysokých portech a jen na `127.0.0.1`.
Alias `10.0.2.2` v emulátoru míří právě na loopback hostu (dokumentované chování Android
emulátoru), takže listener na `127.0.0.1` stačí.

**UDP listener pro WoL** (`python3 -I`): port 9 běžný uživatel na Ubuntu 24.04 neobsadí
(`net.ipv4.ip_unprivileged_port_start` = 1024), proto se testuje na portu **9009** — v aplikaci
se u zařízení nastaví cíl `CUSTOM` `10.0.2.2` a port 9009:

```bash
python3 -I - <<'PY'
import socket
s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
s.bind(("127.0.0.1", 9009))
data, addr = s.recvfrom(2048)
print(len(data), data[:6].hex(), data[6:12].hex())
PY
```

Obsah paketu musí být 102 B: 6× `ff` + 16× MAC. Před spuštěním ověř, že hodnotu
`net.ipv4.ip_unprivileged_port_start` lze číst (`sysctl net.ipv4.ip_unprivileged_port_start`)
a port 9009 je volný (`ss -lun`).

**TCP listener** pro port scan: `python3 -I -m http.server 8081 --bind 127.0.0.1` s explicitním bindem na loopback (nepoužívejte výchozí wildcard listener).

**SSH a LAN fixture M1:** `tools/testsrv/m1_fixture.py` poslouchá jen na
`127.0.0.1`: SSH 22222, banner 18081, odmítnuté spojení 18082, tichý TCP 18083.
Jednorázové údaje vytváří `tools/m1_provision.py` v soukromém dočasném adresáři;
na emulátor je posílá přes stdin, nikoli argv. Server neotvírá skutečný shell.
Provision/run-all/cleanup jsou v §10. Testy se nepřipojují k produkčnímu SSH.

## 4. Kontroly před předáním řezu

1. Po poslední změně kódu proveďte dva úplné strict clean buildy: příkaz níže jednou s `LC_ALL=cs_CZ.UTF-8 LANG=cs_CZ.UTF-8`, podruhé s `LC_ALL=C LANG=C`. Uložte oba výstupy, počty provedení i unikátních testovacích metod a lint (0 chyb, nejvýše 22 varování pro uzavření revize 07). Konfigurace Gradle `Test` předává testovacím procesům `LC_ALL=C`; to nenahrazuje regresní testy klasifikace errno bez textu.

   `./gradlew --no-daemon --dependency-verification strict clean testDebugUnitTest :shared:allTests lintDebug assembleDebug assembleDebugAndroidTest`
2. `grep -rE "^import (java|javax|android)\." shared/src/commonMain` prázdné.
3. Emulátor: instalace přes `adb -s emulator-5556`, start, scénáře řezu, screenshot.
4. `agent-semgrep shared androidApp tools` (základní pravidla nepokrývají Kotlin), Python testy a `pyright tools/`; secret-scan `--staged` před každým commitem, výstup každé kontroly uchovat v `artifacts/`.
5. Manifest diff: nové oprávnění je v [bezpecnost.md](bezpecnost.md).
6. Seznam všech spuštěných `adb` příkazů v reportu — žádný bez `-s emulator-*`.

## 5. Fyzický checklist — způsob zápisu

Jediný zdroj kontrol a jejich výsledků je [§9](#9-fyzický-checklist-m1--krok--očekávání--výsledek).
interní pracovní záznam je rozcestník, nikoli druhá editovaná kopie (A-5).
správce instaluje APK s identitou z reportu sám; agent na telefon nesahá.
Kontroly provádějte jen na vlastních nebo výslovně autorizovaných cílech. Změny AP,
VPN, polohy a throttlingu dělejte pouze v testovacím prostředí a potom je vraťte.
Výsledek se zapisuje k jednotlivému kroku do §9, případně formou odkazu na přílohu
se stejným ID, APK SHA-256 a datem. Nedostupný scénář je NOT RUN s důvodem.

## 6. Metriky, které se měří, ne odhadují

- Doba skenu /24 na telefonu (cíl ~20 s, potvrdit).
- Paměť aplikace při skenu (`dumpsys meminfo` na emulátoru, subjektivně na telefonu).
- Četnost obnovení Wi-Fi scanu s throttlingem zapnutým a vypnutým.
- Spotřeba baterie při 10 minutách pingu a skeneru (hrubě; až M2).

## 7. WoL IME E2E — historie, stav R2 a reprodukce

M0 F3 zůstává historicky otevřené (report 03 (interní záznam)).
Report 06 zaznamenal FAIL fokusu formuláře; dřívější ruční úspěch není důkazem
nového APK. V běhu zadání 07 proběhla jediná diagnostická matice R2
`bce50bab3d24409cb5a0d0ace881bc03`: varianta a doložila fokus a IME, b skončila
chybějícím polem a c–f jsou NOT RUN. První oprava viditelnosti/cache kořene i druhá
oprava místa dotyku znovu selhaly na fokusu MAC. Rozpočet A-1 je vyčerpaný;
nejde o úspěšný průchod a matice ani E2E se znovu automaticky nespouštějí.
Důkaz druhého pokusu: `artifacts/n7/wol-repair2/summary.json` a podřízený
`wol/f249776a90d7449fb83abb95c9b3ac4e/summary.json` se screenshotem/diagnostikou.
Identitu buildů a úplnou časovou osu uvádí report 08 (interní záznam).
Ruční kontrola **N7-203 PASS** na finálním APK (identita F v reportu 08):
MAC i Poznámka měly fokus a viditelnou IME při skutečném `input tap/text`,
neplatná MAC ukázala chybu, Uložit bylo nad IME a Back → Back otevřelo zahození.
Důkazy: `final-manual/summary.json` a screenshoty v sadě artefaktů reportu 08.
Nejde o UDP/restart/CRUD E2E. **Fyzický test NOT RUN**; A-2 dovoluje ponechat
E2E jako dluh teprve po obou kontrolách, konečné přijetí je na správci.

Lokální testy používají `kotlin.test` s TestNG (bez JUnit v projektových konfiguracích).
Společné testy se spouštějí pro JVM i Android unit target; `jvmTest` je proto nutné uvést
výslovně vedle příkazu ze sekce 4:

```bash
./gradlew --no-daemon --dependency-verification strict \
  testDebugUnitTest :shared:allTests lintDebug assembleDebug assembleDebugAndroidTest
```

Instrumentační runner je vlastní `android.app.Instrumentation` s platformní `UiAutomation`.
Ovládá skutečné Compose UI přes stabilní accessibility resource ID. Nepoužívá přímé volání
controlleru jako náhradu za klikání. Očekávané texty čte z resources aplikace, takže funguje
s českou i anglickou lokalizací; provedený běh je uveden v reportu.

Aktuální předpoklad: vlastní `netkit-api35` na `emulator-5556` a APK z předchozího strict buildu.
Testovací Application dostává pro každý běh nový identifikátor a vlastní soubor v
`files/netkit-test-data/<runId>/`; produkční `files/datastore/wol-devices.json` nepoužívá.
Stejný runId propojí write/read přes restart procesu, další běh používá nový. Testovací
Application se instancuje jen instrumentací, produkční UI neobsahuje testovací přepínač.

```bash
python3 -I tools/run_wol_e2e.py --serial emulator-5556 --install
```

Přímý příkaz výše je diagnostický postup M0 bez identity nainstalovaného buildu.
Pro povolený běh s identitou použijte obal `run_m1_checks.py --phase wol-e2e` (§10), který přidává
SHA obou APK a git SHA. Oba instrumentační runnery jsou ve stejném test APK;
přestavování varianty mezi WoL a M1 není potřeba.

Tento příkaz spustí listener na `127.0.0.1:9009`, ověří obě instrumentační fáze,
restart a data, stáhne screenshoty a odstraní pouze svůj testovací adresář. Všechny adb
příkazy nesou explicitní emulátor; zapisují se do `commands.jsonl` adresáře běhu.
`summary.json` a exit 0 znamenají společný PASS. Samotný exit kód `am instrument` nestačí:
runner vyžaduje PASS marker, správný runId/phase, dokončovací kód i jednotlivé kroky.
Listener musí přijmout přesných 102 B, 6× FF + 16× AA:BB:CC:DD:EE:FF. Timeout nebo
chybějící krok vrátí nenulový exit. WoL runner v `finally` nejprve sbírá diagnostiku
(screenshot, hierarchie, stav okna/IME, logcat), pak uklízí vlastní listener a izolovaná
testovací data. Pokud instrumentace může ještě běžet, zastaví testovaný proces
`cz.netkit.app` na zadaném emulátoru a ověří jeho nepřítomnost. Tento izolovaný WoL
runner proto nepoužívejte při cizích živých SSH relacích. Selhání úklidu mění výsledek
na FAIL; souhrn se zapisuje až po úklidu.
`--keep-test-data` lze použít pro diagnostiku; nikdy se neprovádí `pm clear`.

Write pokrývá navigaci, CRUD, neplatnou MAC, skutečnou IME a Back s potvrzením zahození,
a reálné odeslání na `10.0.2.2:9009`. Read po restartu ověří všechna uživatelská pole,
ID a další editaci/smazání. Accessibility čekání samo nescrolluje; hledání prvku ve
formuláři má samostatné omezené scrollování. Jde stále o platformní accessibility test,
ne Compose semantics test; proto nepokrývá každý vnitřní Compose stav.

Kontroly samotného runneru:

```bash
python3 -I -m unittest discover -s tools -p 'test_*.py' -v
pyright tools/run_wol_e2e.py tools/test_run_wol_e2e.py tools/testsrv/wol_listener.py
```

Původní měření jsou v reportu M0/M1a (interní záznam); opravy a nové běhy
jsou v interní pracovní záznam. Fyzický telefon zůstává odděleným ověřením.

## 8. Kontext fyzického ověření WoL

Původní kontroly M0/M1a jsou zahrnuté v jediné tabulce §9 (včetně AUTO/CUSTOM/LIMITED,
AP izolace, DNS/NXDOMAIN/`.local`, VPN, IME, Back a rotace). Hláška „odesláno“
dokládá předání socketu; doručení potvrzuje příjemce nebo nezávislý capture.
Neúspěšné probuzení samo neurčuje chybu aplikace.

[AOSP DNS Resolver](https://source.android.google.cn/docs/core/ota/modular-system/dns-resolver?hl=en)
popisuje mDNS pro `getaddrinfo` od aktualizace z listopadu 2021. To není důkaz
chování `DnsResolver.query(TYPE_A)` na konkrétním API/OEM; vlastní `.local` test
zůstává povinný, jeho nedostupnost se zaznamená. NetKit nepřidává vlastní mDNS klient.

## 9. Fyzický checklist M1 — krok → očekávání → výsledek

**Telefon: všechny řádky NOT RUN.** Vyplňuje správce po nezávislé revizi. Testuj jen
vlastní zařízení/sítě; serverové klíče měň pouze na izolované testovací instanci.
Před začátkem zaznamenej APK SHA-256, model, OS/HyperOS, datum a síťový kontext.
Do výsledků nepatří hesla, klíče ani zákaznická data. U každé kontroly zapiš
PASS / FAIL / NOT RUN a stručnou poznámku. Nedostupné API/OEM chování není PASS.
U SSH negativních přihlášení jen jeden pokus, žádný brute force. Po skončení
vrať původní testovací nastavení a odstraň dočasný testovací účet vlastní cestou.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| 001 | Příprava a zobrazení — Zapiš model, OS, verzi aplikace, datum a SHA-256 APK. | Identita odpovídá finálnímu reportu 08; zaznamenejte též IME a rozložení klávesnice. | NOT RUN |
| 002 | Příprava a zobrazení — Nainstaluj upgrade přes vlastní 0.1.0 se známým WoL záznamem. | Původní zařízení a nastavení zůstaly zachované. | NOT RUN |
| 003 | Příprava a zobrazení — Spusť záložku Wi-Fi česky. | Žádný nepřeložený text, prázdné stavy jsou srozumitelné. | NOT RUN |
| 004 | Příprava a zobrazení — Spusť záložku LAN česky. | Žádný nepřeložený text, prázdné stavy jsou srozumitelné. | NOT RUN |
| 005 | Příprava a zobrazení — Spusť záložku SSH česky. | Žádný nepřeložený text, prázdné stavy jsou srozumitelné. | NOT RUN |
| 006 | Příprava a zobrazení — Spusť záložku WoL česky. | Žádný nepřeložený text, prázdné stavy jsou srozumitelné. | NOT RUN |
| 007 | Příprava a zobrazení — Spusť záložku Wi-Fi anglicky. | Anglické texty odpovídají českým. | NOT RUN |
| 008 | Příprava a zobrazení — Spusť záložku LAN anglicky. | Anglické texty odpovídají českým. | NOT RUN |
| 009 | Příprava a zobrazení — Spusť záložku SSH anglicky. | Anglické texty odpovídají českým. | NOT RUN |
| 010 | Příprava a zobrazení — Spusť záložku WoL anglicky. | Anglické texty odpovídají českým. | NOT RUN |
| 011 | Příprava a zobrazení — Přepni světlý režim. Zkontroluj záložku Wi-Fi. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 012 | Příprava a zobrazení — Přepni světlý režim. Zkontroluj záložku LAN. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 013 | Příprava a zobrazení — Přepni světlý režim. Zkontroluj záložku SSH. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 014 | Příprava a zobrazení — Přepni světlý režim. Zkontroluj záložku WoL. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 015 | Příprava a zobrazení — Přepni tmavý režim. Zkontroluj záložku Wi-Fi. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 016 | Příprava a zobrazení — Přepni tmavý režim. Zkontroluj záložku LAN. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 017 | Příprava a zobrazení — Přepni tmavý režim. Zkontroluj záložku SSH. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 018 | Příprava a zobrazení — Přepni tmavý režim. Zkontroluj záložku WoL. | Texty, stavy a grafy jsou čitelné. | NOT RUN |
| 019 | Příprava a zobrazení — Nastav písmo na 200 %. Zkontroluj záložku Wi-Fi. | Akce se neřežou a obsah lze posouvat. | NOT RUN |
| 020 | Příprava a zobrazení — Nastav písmo na 200 %. Zkontroluj záložku LAN. | Akce se neřežou a obsah lze posouvat. | NOT RUN |
| 021 | Příprava a zobrazení — Nastav písmo na 200 %. Zkontroluj záložku SSH. | Akce se neřežou a obsah lze posouvat. | NOT RUN |
| 022 | Příprava a zobrazení — Nastav písmo na 200 %. Zkontroluj záložku WoL. | Akce se neřežou a obsah lze posouvat. | NOT RUN |
| 023 | Příprava a zobrazení — Otoč rozepsaný formulář WoL. | Rozepsaná netajná data zůstala. | NOT RUN |
| 024 | Příprava a zobrazení — Otoč rozepsaný formulář SSH. | Rozepsaná netajná data zůstala; tajemství nejsou v uloženém stavu. | NOT RUN |
| 025 | Příprava a zobrazení — Přepni záložku a vrať se k filtrům Wi-Fi a nástroji LAN. | Volby zůstaly zachované. | NOT RUN |
| 026 | Příprava a zobrazení — Otevři klávesnici: Wi-Fi filtr SSID. | Aktivní pole a hlavní akce jsou dosažitelné nad IME. | NOT RUN |
| 027 | Příprava a zobrazení — Otevři klávesnici: LAN cíl. | Aktivní pole a hlavní akce jsou dosažitelné nad IME. | NOT RUN |
| 028 | Příprava a zobrazení — Otevři klávesnici: SSH nový profil. | Aktivní pole a hlavní akce jsou dosažitelné nad IME. | NOT RUN |
| 029 | Příprava a zobrazení — Otevři klávesnici: SSH terminál. | Aktivní pole a hlavní akce jsou dosažitelné nad IME. | NOT RUN |
| 030 | Příprava a zobrazení — Otevři klávesnici: WoL zařízení. | Aktivní pole a hlavní akce jsou dosažitelné nad IME. | NOT RUN |
| 031 | Příprava a zobrazení — Stiskni Back v upraveném formuláři. | Zahození změn vyžaduje potvrzení. | NOT RUN |
| 032 | Wi-Fi — Při prvním skenu zamítni polohu. | Scan se nespustí a UI vysvětlí důvod. | NOT RUN |
| 033 | Wi-Fi — Povol jen přibližnou polohu. | UI vyžaduje přesnou polohu. | NOT RUN |
| 034 | Wi-Fi — Zamítni oprávnění trvale a otevři Nastavení aplikace. | Systém otevře detail NetKitu. | NOT RUN |
| 035 | Wi-Fi — Vypni systémovou polohu. | UI ukazuje vypnutou polohu. | NOT RUN |
| 036 | Wi-Fi — Použij Nastavení polohy. | Systém otevře příslušné nastavení. | NOT RUN |
| 037 | Wi-Fi — Vypni Wi-Fi. | UI pravdivě hlásí nedostupnost Wi-Fi. | NOT RUN |
| 038 | Wi-Fi — Povol přesnou polohu a Wi-Fi a spusť scan. | AP se zobrazí a údaj o čerstvosti odpovídá výsledku. | NOT RUN |
| 039 | Wi-Fi — Porovnej SSID známého AP. | Shoda s konfigurací AP nebo označená redakce OEM. | NOT RUN |
| 040 | Wi-Fi — Porovnej BSSID známého AP. | Shoda s rádiem AP. | NOT RUN |
| 041 | Wi-Fi — Porovnej frekvenci a kanál známého AP. | Shoda v podporovaném pásmu. | NOT RUN |
| 042 | Wi-Fi — Porovnej šířku kanálu AP. | Shoda nebo výslovně nedostupný údaj. | NOT RUN |
| 043 | Wi-Fi — Porovnej zabezpečení WPA2/WPA3 transition. | Zobrazen přechodný režim, nikoli čisté WPA3. | NOT RUN |
| 044 | Wi-Fi — Porovnej OWE transition na vlastním AP, pokud dostupné. | Není označen jako čisté šifrované OWE. | NOT RUN |
| 045 | Wi-Fi — Porovnej standard a link rate připojení. | Shoda se systémem nebo nedostupný údaj. | NOT RUN |
| 046 | Wi-Fi — Porovnej IPv4 Wi-Fi při aktivní VPN. | Údaje patří podkladové Wi-Fi; brána preferuje IPv4. | NOT RUN |
| 047 | Wi-Fi — Porovnej IPv4 bránu Wi-Fi při aktivní VPN. | Údaje patří podkladové Wi-Fi; brána preferuje IPv4. | NOT RUN |
| 048 | Wi-Fi — Porovnej DNS Wi-Fi při aktivní VPN. | Údaje patří podkladové Wi-Fi; brána preferuje IPv4. | NOT RUN |
| 049 | Wi-Fi — Použij filtr pásma 2,4 GHz. | Seznam obsahuje pouze zvolené pásmo. | NOT RUN |
| 050 | Wi-Fi — Použij filtr pásma 5 GHz. | Seznam obsahuje pouze zvolené pásmo. | NOT RUN |
| 051 | Wi-Fi — Použij filtr pásma 6 GHz. | Seznam obsahuje pouze zvolené pásmo. | NOT RUN |
| 052 | Wi-Fi — Vyhledej část SSID. | Seznam odpovídá dotazu. | NOT RUN |
| 053 | Wi-Fi — Přepni řazení Wi-Fi podle síly. | Pořadí odpovídá názvu/síle/kanálu. | NOT RUN |
| 054 | Wi-Fi — Přepni řazení Wi-Fi podle názvu. | Pořadí odpovídá názvu/síle/kanálu. | NOT RUN |
| 055 | Wi-Fi — Přepni řazení Wi-Fi podle kanálu. | Pořadí odpovídá názvu/síle/kanálu. | NOT RUN |
| 056 | Wi-Fi — Vyber AP pro historii. | Graf jmenuje AP a má časovou osu. | NOT RUN |
| 057 | Wi-Fi — Zopakuj výběr stejného AP. | Historie se nemaže. | NOT RUN |
| 058 | Wi-Fi — Zruš výběr AP. | Výběr je zrušen bez záměny se sousedním AP. | NOT RUN |
| 059 | Wi-Fi — Proveď nový scan stejného AP. | Historie přidá vzorek jen pro nový timestamp. | NOT RUN |
| 060 | Wi-Fi — Počkejte více než 30 s bez nového datasetu. | Viditelné varování o stáří; doporučení a graf nejsou ihned prázdné, do pěti minut používají původní dataset (R6). | NOT RUN |
| 061 | Wi-Fi — Prohlédni graf obsazení. | Má osu kanálu/frekvence a čitelnou legendu. | NOT RUN |
| 062 | Wi-Fi — Prohlédni doporučení bez AP v pásmu. | Pro takové pásmo není doporučení. | NOT RUN |
| 063 | Wi-Fi — Prohlédni doporučení 2,4 GHz. | Kandidáti 1/6/11, šířka/skóre/omezení uvedené. | NOT RUN |
| 064 | Wi-Fi — Prohlédni DFS doporučení, je-li k dispozici. | DFS je označeno. | NOT RUN |
| 065 | Wi-Fi — Se zapnutým throttlingem proveď omezenou sérii scanů. | Omezení/cache není vydáváno za čerstvý úspěch. | NOT RUN |
| 066 | Wi-Fi — Opakuj s vypnutým throttlingem, je-li volba dostupná. | Zapiš skutečné chování OEM, ne předpoklad. | NOT RUN |
| 067 | Wi-Fi — Vrať původní nastavení throttlingu a polohy. | Původní nastavení obnoveno. | NOT RUN |
| 068 | Wi-Fi — Během scanu odejdi z aplikace a vrať se. | Nezůstane trvalý busy stav ani falešně čerstvá cache. | NOT RUN |
| 069 | LAN — Otevři LAN poprvé. | Viditelné upozornění na autorizované sítě. | NOT RUN |
| 070 | LAN — Zvol jednotlivé nástroje. | Validují se jen relevantní pole. | NOT RUN |
| 071 | LAN — Zadejte vlastní nebo dokumentační rozsah RFC 5737 mimo Wi-Fi; potvrzení nepotvrzujte. Samostatně zadejte vlastní rozsah větší než /20 bez spuštění. | Dialog uvádí důvod a počty cílů/portů, případně původní jméno a vyřešené IP; odmítnutí neodesílá sondy. | NOT RUN |
| 072 | LAN — Odmítni potvrzení cíle. | Žádná sonda neproběhne. | NOT RUN |
| 073 | LAN — Změň Wi-Fi při otevřeném potvrzení cíle. | Starý pin se nepoužije pro novou síť. | NOT RUN |
| 074 | LAN — Spusťte discovery vlastní /24, měřte čas a souběžně sledujte zátěž vlastního routeru. | Zapište počet cílů, dobu a zátěž; cíl přibližně 20 s. Při nežádoucí zátěži test zrušte a odchylku zaznamenejte. | NOT RUN |
| 075 | LAN — Porovnej nalezený router/NAS/PC. | Metoda ICMP/TCP/TCP-RST je uvedena; absence není důkaz vypnutí. | NOT RUN |
| 076 | LAN — Zapni AP izolaci na vlastní testovací Wi-Fi. | Neodpovídající host se nevydává za dosažený; po testu izolaci vrať. | NOT RUN |
| 077 | LAN — Zruš discovery. | Stav CANCELLED a počet prohledaných cílů, nové sondy se zastaví. | NOT RUN |
| 078 | LAN — Nech discovery doběhnout. | Stav FINISHED a počty jsou viditelné. | NOT RUN |
| 079 | LAN — Ztrať Wi-Fi během skenu. | Žádný fallback na mobilní síť, srozumitelný stav. | NOT RUN |
| 080 | LAN — Pinguj vlastní router. | Sekvence roste, RTT a ztráta odpovídají odpovědím. | NOT RUN |
| 081 | LAN — Pinguj nereagující vlastní adresu. | Timeout/ztráta bez pádu. | NOT RUN |
| 082 | LAN — Prohlédni statistiku pingu. | Min/avg/max/jitter, osy grafu a bounded seznam. | NOT RUN |
| 083 | LAN — Exportuj ping během běhu. | Soubor je konzistentní snapshot. | NOT RUN |
| 084 | LAN — Pinguj vlastní cíl s aktivní VPN a mobilními daty. | ICMP jde po vybrané Wi-Fi nebo hlásí nedostupnost; dolož routerem. | NOT RUN |
| 085 | LAN — Spusť traceroute při jiné výchozí síti/VPN. | Před spuštěním vyžádá potvrzení možného provozu mimo Wi-Fi. | NOT RUN |
| 086 | LAN — Odmítni varování traceroute. | Sondy se nespustí. | NOT RUN |
| 087 | LAN — Potvrď traceroute k vlastnímu routovanému cíli. | Výsledek nese poznámku mohlo jít mimo Wi-Fi; chybějící hopy nejsou domyšlené. | NOT RUN |
| 088 | LAN — Skenuj známý otevřený TCP port. | Výsledek OPEN. | NOT RUN |
| 089 | LAN — Skenuj známý zavřený TCP port. | Výsledek REFUSED, sken pokračuje. | NOT RUN |
| 090 | LAN — Čti banner serveru přijímajícího spojení a posílajícího RST. | Port zůstane OPEN bez banneru. | NOT RUN |
| 091 | LAN — Čti banner vlastního serveru. | Pouze pasivní omezený text, řídicí znaky sanitizované. | NOT RUN |
| 092 | LAN — Vyřeš A/AAAA vlastního hostname. | Odpověď z DNS vybrané Wi-Fi. | NOT RUN |
| 093 | LAN — Vyřeš PTR vlastní IP s reverzním záznamem. | Sanitizované jméno bez vloženého řádku. | NOT RUN |
| 094 | LAN — Vyřeš PTR adresy bez záznamu. | Srozumitelná absence. | NOT RUN |
| 095 | LAN — Vyřeš vlastní .local jméno. | Zapiš skutečnou cestu a výsledek, ne předpokládanou podporu. | NOT RUN |
| 096 | LAN — Na API34+ vyhledej vlastní mDNS službu. | Název/typ/port a přednost IPv4. | NOT RUN |
| 097 | LAN — Zruš mDNS discovery. | Operace se ukončí. | NOT RUN |
| 098 | LAN — Na dostupném API29–33 otevři mDNS. | Pravdivě mimo rozsah; jinak NOT RUN. | NOT RUN |
| 099 | LAN — Exportuj LAN do TEXT přes SAF. | Obsah odpovídá výsledkům, bez překročení limitu. | NOT RUN |
| 100 | LAN — Exportuj LAN do CSV přes SAF. | Správné buňky a ochrana tabulkových vzorců. | NOT RUN |
| 101 | LAN — Exportuj LAN do JSON přes SAF. | Platné JSON včetně výchozích hodnot. | NOT RUN |
| 102 | LAN — Otoč telefon během SAF exportu. | Formát a snapshot nezmizí, soubor není prázdný. | NOT RUN |
| 104 | SSH — Připoj se na vlastní neznámý testovací server. | TOFU s čitelným SHA256 otiskem. | NOT RUN |
| 105 | SSH — Odmítni TOFU. | Důvěra se neuloží a autentizace neproběhne. | NOT RUN |
| 106 | SSH — Porovnej fingerprint nezávislou cestou a potvrď. | Spojení pokračuje jen se správným klíčem. | NOT RUN |
| 107 | SSH — Připoj se znovu ke stejnému klíči. | Bez nového TOFU. | NOT RUN |
| 108 | SSH — Na izolovaném testovacím serveru vyměň host key. | Tvrdé odmítnutí před autentizací; původní důvěra zachována. | NOT RUN |
| 109 | SSH — Otevři zapomenout host key. | Ukazuje původní i poslední odmítnutý otisk. | NOT RUN |
| 110 | SSH — Potvrď zapomenutí a připoj se znovu. | Nové TOFU zachovává kontext poslední změny. | NOT RUN |
| 111 | SSH — Přidej serveru nový algoritmus při zachování původního. | Preferuje uložený povolený algoritmus, bez falešné změny klíče. | NOT RUN |
| 112 | SSH — Přihlas se heslem na testovací účet. | Autentizace uspěje, tajemství nikde nevypsáno. | NOT RUN |
| 113 | SSH — Zadej jednou chybné heslo na účtu bez lockoutu. | Lokalizovaná chyba autentizace. | NOT RUN |
| 114 | SSH — Přihlas se keyboard-interactive. | Výzva je přiřazena správnému endpointu. | NOT RUN |
| 115 | SSH — Přihlas se Ed25519 klíčem. | Klíčová autentizace uspěje. | NOT RUN |
| 116 | SSH — Importuj vlastní šifrovaný klíč se správnou passphrase. | Uloží se pouze šifrovaně. | NOT RUN |
| 117 | SSH — Importuj s chybnou passphrase. | Rozlišená chyba bez tichého vytvoření nového klíče. | NOT RUN |
| 118 | SSH — Importuj testovací RSA pod 2048 bitů (od zadání 71; 2048 až 3071 projde se štítkem „slabší“). | Odmítnuto. | NOT RUN |
| 119 | SSH — Importuj testovací DSA klíč. | Odmítnuto. | NOT RUN |
| 120 | SSH — Připoj se k testovacímu serveru jen se SHA-1/DSA/CBC. | Odmítnuto bez slabého fallbacku. | NOT RUN |
| 121 | SSH — Vyvolej DNS chybu vlastním neexistujícím testovacím názvem. | Rozlišená DNS chyba. | NOT RUN |
| 122 | SSH — Vyvolej timeout vlastní nedostupnou adresou. | Rozlišená chyba timeoutu. | NOT RUN |
| 123 | SSH — U profilu nastav neškodný startupCommand. | Příkaz je součástí potvrzení před spuštěním. | NOT RUN |
| 124 | SSH — Otevři čtyři relace. | Každá má čitelný název a jde samostatně ovládat. | NOT RUN |
| 125 | SSH — Zkus pátou relaci. | Viditelný limit čtyř relací. | NOT RUN |
| 126 | SSH — Piš software klávesnicí přímo do terminálu. | Bajty jdou průběžně, není nutné Poslat text. | NOT RUN |
| 127 | SSH — Otevři a zavři IME s promptem na posledním řádku. | Prompt ani historie se neztratí. | NOT RUN |
| 128 | SSH — Spusť less na vlastním testovacím serveru. | Šipky, mezera a q fungují. | NOT RUN |
| 129 | SSH — Spusť nano na dočasném testovacím souboru. | Psaní, Ctrl a ukončení fungují. | NOT RUN |
| 130 | SSH — Spusť vim na dočasném testovacím souboru. | DECCKM a základní ovládání fungují v dokumentovaném rozsahu. | NOT RUN |
| 131 | SSH — Spusť htop na vlastním testovacím serveru. | Šipky a funkční klávesy fungují. | NOT RUN |
| 132 | SSH — Ověř klávesu Delete na vlastním SSH testovacím serveru. | Server obdrží odpovídající sekvenci. | NOT RUN |
| 133 | SSH — Ověř klávesu Insert na vlastním SSH testovacím serveru. | Server obdrží odpovídající sekvenci. | NOT RUN |
| 134–145 | SSH — Ověřte postupně klávesy F1, F2, F3, F4, F5, F6, F7, F8, F9, F10, F11 a F12 na vlastním testovacím serveru. | Pro každou klávesu zapište přijatou sekvenci; souhrnný PASS vyžaduje shodu všech 12. | NOT RUN |
| 146 | SSH — Ověř klávesu Shift-Tab na vlastním SSH testovacím serveru. | Server obdrží odpovídající sekvenci. | NOT RUN |
| 147 | SSH — Ověř klávesu Ctrl+nahoru na vlastním SSH testovacím serveru. | Server obdrží odpovídající sekvenci. | NOT RUN |
| 148 | SSH — Ověř klávesu Ctrl+dolů na vlastním SSH testovacím serveru. | Server obdrží odpovídající sekvenci. | NOT RUN |
| 149 | SSH — Ověř klávesu Ctrl+vlevo na vlastním SSH testovacím serveru. | Server obdrží odpovídající sekvenci. | NOT RUN |
| 150 | SSH — Ověř klávesu Ctrl+vpravo na vlastním SSH testovacím serveru. | Server obdrží odpovídající sekvenci. | NOT RUN |
| 151 | SSH — Vlož víceřádkový text. | Vyžaduje potvrzení a neprovede nečekaný Enter. | NOT RUN |
| 152 | SSH — Zapni zákaz screenshotů. | Terminál je na snímku chráněný; náhled recent aplikací také. | NOT RUN |
| 153 | SSH — V debug ověřte výchozí vypnutý zákaz screenshotů; zapněte a znovu vypněte přepínač. | Výchozí debug dovoluje snímek, zapnutí jej chrání a vypnutí znovu dovolí. Release má výchozí zákaz zapnutý. | NOT RUN |
| 154 | SSH — Otevři systémový picker při živé relaci. | Relace ani autentizační dialog nejsou zavřeny kvůli onStop. | NOT RUN |
| 155 | SSH — Přejdi HOME a vrať se do 5 minut. | Relace žije, pokud OS nezabil proces. | NOT RUN |
| 156 | SSH — Nech aplikaci na pozadí přes 5 minut. | Relace se uzavře. | NOT RUN |
| 157 | SSH — Zamkni a rychle odemkni telefon při relaci. | Krátký odchod nezavře relaci kvůli onStop. | NOT RUN |
| 158 | SSH — Odpoj síť během relace. | Stav spojení nejspíš ztraceno a možnost reconnect. | NOT RUN |
| 159 | SSH — Použij reconnect. | Vznikne nová ověřená relace. | NOT RUN |
| 160 | SSH — Připoj SSH s VPN a mobilními daty. | Použije výchozí trasu podle OS, na rozdíl od WoL/LAN ICMP. | NOT RUN |
| 161 | SSH — Použij Zavřít všechny relace. | Server potvrdí uzavření všech spojení. | NOT RUN |
| 162 | SSH — Exportuj profily přes SAF. | Žádná hesla, klíče ani reference tajemství. | NOT RUN |
| 163 | SSH — Smažte testovací profil s uloženým tajemstvím a vytvořte nový profil pro stejný testovací účet. | Profil zmizí a nový profil nemůže použít starou referenci tajemství; přímé smazání šifrovaných bytes ověřují automatizované testy, nikoli telefonní UI. | NOT RUN |
| 165 | Wake-on-LAN — Přidej vlastní zařízení s MAC a výchozím opakováním. | Uložené 3 pakety po 250 ms. | NOT RUN |
| 166 | Wake-on-LAN — Ověř odeslání na vlastním packet capture. | Správný 102B magic packet a počet opakování. | NOT RUN |
| 167 | Wake-on-LAN — Změň počet a interval opakování. | Nastavení platí pouze pro dané zařízení. | NOT RUN |
| 168 | Wake-on-LAN — Nastavte TCP kontrolu s probeHost/probePort a dobou kontroly 20 s; vlastní cíl předem vypněte a probuďte. | Po prechecku a paketech běží opakované kontroly po nejvýše 20 s; zachycená odpověď se odliší od odeslání. Neodpověď neprokazuje vypnutí. | NOT RUN |
| 169 | Wake-on-LAN — Nastav ICMP kontrolu s probeHost. | Kontrola jde po stejné Wi-Fi Network nebo hlásí nedostupnost. | NOT RUN |
| 170 | Wake-on-LAN — Zrušte běžící kontrolu probuzení. | Kontrola se ukončí, další sonda se nespustí a pozdní odpověď nepřepíše stav zrušení. | NOT RUN |
| 171 | Wake-on-LAN — Probuď zařízení bez volby Povolit VPN na Wi-Fi při aktivní VPN a mobilních datech. | UDP i DNS a kontrola jdou po Wi-Fi mimo VPN, dolož capturem. | NOT RUN |
| 172 | Wake-on-LAN — Vypni Wi-Fi při odeslání. | Žádný fallback na mobilní síť. | NOT RUN |
| 173 | Wake-on-LAN — Seřaďte názvy s diakritikou a dvojicí H, Ch, I. | České řazení zachová Ch mezi H a I; záznamy ani nastavení se neztratí. | NOT RUN |
| 174 | Wake-on-LAN — Přesuň zařízení ručně nahoru/dolů. | Pořadí přetrvá restart. | NOT RUN |
| 175 | Wake-on-LAN — Exportuj JSON přes SAF. | Obsahuje kompletní seznam bez tajemství. | NOT RUN |
| 176 | Wake-on-LAN — Importujte platný JSON s novým i přepisovaným záznamem. | Náhled uvádí počty a každý název, MAC, cíl, port, kontrolu a původní název přepisovaného zařízení; nic se neukládá před potvrzením. | NOT RUN |
| 177 | Wake-on-LAN — Odmítni náhled importu. | Data se nezmění. | NOT RUN |
| 178 | Wake-on-LAN — Potvrď náhled importu. | Přijme celý validovaný soubor. | NOT RUN |
| 179 | Wake-on-LAN — Importuj soubor s jedním neplatným záznamem. | Odmítne celý import, žádné tiché zahození. | NOT RUN |
| 180 | Wake-on-LAN — Importuj soubor větší než 1 MiB. | Odmítne jej bez změny dat. | NOT RUN |
| 181 | Wake-on-LAN — Ověř migraci schématu1 po upgrade. | Staré hodnoty zachované, nová nastavení mají výchozí hodnoty. | NOT RUN |
| 183 | SSH — Na fyzické klávesnici s českým rozložením napište pravým Alt znak @. | Server obdrží @ bez ESC prefixu; zaznamenejte model, IME a rozložení. | NOT RUN |
| 184 | SSH — Stejně napište zpětné lomítko (\). | Server obdrží jeden znak zpětného lomítka bez ESC prefixu. | NOT RUN |
| 185 | SSH — Stejně napište svislici (&#124;). | Server obdrží jednu svislici bez ESC prefixu. | NOT RUN |
| 186 | SSH — Stejně napište levou a pravou složenou závorku { }. | Oba znaky dorazí podle českého rozložení, nikoli jako Alt terminálová sekvence. | NOT RUN |
| 187 | SSH — V IME s composition rozepište text s diakritikou, upravte jej Backspace a potvrďte návrh. | Server obdrží potvrzený text právě jednou; neodešle předčasný Enter. Zapište konkrétní IME. | NOT RUN |
| 188 | SSH — V composition vložte emoji mimo BMP, smažte jej a potvrďte zbývající text. | Žádný osamocený surrogate ani náhradní poškozený znak; široké vykreslování terminálu není tímto testem slibováno. | NOT RUN |
| 189 | SSH — Rozepište composition a stiskněte klávesu z terminálové lišty. | Text odejde před klávesovou sekvencí, bez duplikace. | NOT RUN |
| 190 | SSH — Rozepište composition a použijte akci IME Enter. | Text odejde před Enterem, právě jednou. | NOT RUN |
| 191 | SSH — Rozepište composition a přesuňte fokus do jiného pole nebo záložky. | Rozpracovaný text se dokončí bez Enteru; po návratu se znovu neodešle. | NOT RUN |
| 192 | SSH — U profilu s neškodným startupCommand vyvolejte reconnect a odmítněte jeho potvrzení. | Příkaz se nespustí, starý buffer zůstane viditelný. | NOT RUN |
| 193 | SSH — Potvrďte stejný reconnect po nezávislém ověření host key. | Nová relace spustí potvrzený příkaz právě jednou. | NOT RUN |
| 194 | SSH — Vyčistěte obrazovku Ctrl+L, potom otevřete a zavřete IME. | Při kurzoru nahoře se nevrátí staré smazané řádky; prompt zůstává konzistentní. | NOT RUN |
| 195 | SSH — Při pomalém navazování SSH přejděte na jinou záložku ještě před zobrazením TOFU nebo autentizačního promptu. | Banner upozorní na čekající prompt a umožní návrat; aplikace jej drží nejvýše 180 s, server smí ukončit přihlášení dříve. | NOT RUN |
| 196 | Wi-Fi — Bez přijetí nového datasetu zkontrolujte doporučení přibližně po 4 min 59 s. | Dataset je označen starý, doporučení a graf jej stále používají. | NOT RUN |
| 197 | Wi-Fi — Totéž zkontrolujte po 5 min 1 s. | Doporučení a graf obsazení starého datasetu zmizí; UI vysvětlí expiraci (R6). | NOT RUN |
| 198 | Wi-Fi — Po expiraci vyvolejte pouze cache/odmítnutý scan bez nových výsledků. | Čas datasetu se neposune dopředu a doporučení se nevrátí jako čerstvé. | NOT RUN |
| 199 | Wi-Fi — Po expiraci přijměte skutečně nový scan. | Stáří a doporučení se obnoví podle nových dat, nikoli pouhým stiskem Scan. | NOT RUN |
| 200 | Wi-Fi — Ručně označte a odznačte vlastní druhé rádio jako Moje AP. | Změní se příspěvek ke skóre; AP zůstává v seznamu/grafu a výběr historie se nemaže. | NOT RUN |
| 201 | Wi-Fi — Výslovně zapněte vyloučení stejného SSID vlastní připojené mesh sítě. | Vlastní rádia se stejným neprázdným SSID nejsou skórována; po vypnutí se vrátí, neznámý vlastník se nehádá. | NOT RUN |
| 202 | Wi-Fi — V pásmu s alespoň sedmi viditelnými AP zkontrolujte graf; není-li dostupné, uveďte NOT RUN. | Nejvýše šest odlišných barev/tvarů má odpovídající číslovanou legendu; počet ostatních je viditelný a úplný seznam zůstává. | NOT RUN |
| 203 | Wake-on-LAN — Probuďte vlastní zařízení, které na probe odpovídá již před odesláním. | Zobrazí se odpověď již před odesláním; magic packet se přesto odešle, stav netvrdí kauzálně prokázané probuzení. | NOT RUN |
| 204 | Wake-on-LAN — Během ověřování upravte cílové zařízení. | Formulář je dostupný; po uložení změny stará kontrola skončí a její opožděný výsledek se nezapíše k novým datům. | NOT RUN |
| 205 | Wake-on-LAN — Během ověřování smažte cílové zařízení. | Záznam zmizí; pozdní výsledek jej neobnoví ani neovlivní jiné zařízení. | NOT RUN |
| 206 | Wake-on-LAN — Během ověřování změňte Wi-Fi při zapnutých mobilních datech/VPN. | Kontrola nepřejde na novou síť ani mobilní fallback; původně vybraný Network je neměnný, nedostupnost se přizná. | NOT RUN |
| 207 | Wake-on-LAN — Během kontroly změňte řazení nebo importujte změnu jiného zařízení. | UI není blokované kontrolou; nezměněný cíl zůstává přiřazen správně. | NOT RUN |
| 208 | Wake-on-LAN — Vyzkoušejte AUTO broadcast na vlastním přijímači. | Capture dokládá vypočtený broadcast, 102 B a správnou MAC. | NOT RUN |
| 209 | Wake-on-LAN — Vyzkoušejte CUSTOM IPv4 na vlastním přijímači. | Capture dokládá nakonfigurovaný cíl a 102 B. | NOT RUN |
| 210 | Wake-on-LAN — Vyzkoušejte LIMITED 255.255.255.255 na vlastní testovací Wi-Fi. | Capture/absence doručení se zaznamená odděleně od úspěšného odeslání socketem. | NOT RUN |
| 211 | Wake-on-LAN — Zapněte AP izolaci ve vlastní testovací síti a po testu ji vraťte. | Odeslání není vydáváno za doručení/probuzení, které může izolace blokovat. | NOT RUN |
| 212 | Wake-on-LAN — Použijte vlastní běžné DNS jméno přes Wi-Fi. | DNS i UDP používají stejnou Wi-Fi a capture dokládá cílovou IPv4. | NOT RUN |
| 213 | Wake-on-LAN — Použijte vlastní testovací NXDOMAIN. | Konkrétní chyba DNS, žádný dodatečný paket po chybě. | NOT RUN |
| 214 | Wake-on-LAN — Použijte ve vlastní izolované síti nedostupný DNS a operaci zrušte. | Časový limit/zrušení jsou rozlišené; pozdější resolver neodešle paket. | NOT RUN |
| 215 | Wake-on-LAN — Použijte vlastní .local jméno. | Zapište skutečný výsledek a OS/Resolver; při nepodpoře IPv4 nebo běžné DNS, ne falešná garance .local. | NOT RUN |
| 216 | Wake-on-LAN — Ve všech polích včetně poznámky vyvolejte skutečnou IME a pište. | Pole i Uložit lze posunout nad klávesnici; neúspěšný fokus je FAIL, nikoli přeskočení testu. | NOT RUN |
| 217 | Wake-on-LAN — Ve změněném draftu stiskněte Back při IME a znovu po jejím skrytí, odmítněte zahození. | Nejprve se skryje IME, potom dialog; odmítnutí zachová draft. | NOT RUN |
| 218 | Wake-on-LAN — Otočte telefon během odesílání, potom skutečně opusťte aplikaci. | Rotace zachová stav, odchod zruší běžící odesílání; zapište přijatý počet paketů. | NOT RUN |
| 219 | Wake-on-LAN — Importujte syntetický JSON s neznámým polem nebo nepodporovaným schématem. | Celý import je odmítnut konkrétním důvodem; původní seznam beze změny. | NOT RUN |
| 220 | Wake-on-LAN — Importujte syntetický JSON s nadlimitním názvem/poznámkou nebo hostem. | Celý import je odmítnut před náhledem a uložením. | NOT RUN |
| 221 | Wake-on-LAN — Importujte soubor s duplicitním ID. | Celý import je odmítnut; žádný tichý výběr posledního záznamu. | NOT RUN |
| 222 | Wake-on-LAN — Importujte platný soubor s různými ID a stejnou MAC. | Náhled obsahuje varování o duplicitní MAC; bez potvrzení se nic neuloží. | NOT RUN |
| 223 | Wake-on-LAN — Importujte náhled s DNS cílem a veřejnou/dokumentační IPv4, nepotvrzujte jej. | Náhled upozorní na cíl mimo soukromou IPv4; DNS se při náhledu neřeší a sonda se nespustí. | NOT RUN |
| 224 | Wake-on-LAN — Importujte platný UTF-8 soubor s BOM a samostatně poškozený UTF-8. | BOM se přijme; neplatné kódování odmítne celý soubor s rozlišeným důvodem. | NOT RUN |
| 225 | Wake-on-LAN — Zrušte přenos SAF během načítání nebo pomalého exportu, pokud provider scénář umožňuje. | UI dovoluje zrušení, stará operace nepřepíše novou zprávu; při neúspěšném exportu proběhne pokus smazat vytvořený dokument. | NOT RUN |
| 226 | LAN/WoL — Klepněte na text každého checkboxu, poté jej použijte s TalkBack. | Celý řádek přepíná stav právě jednou, čte se jedna položka s rolí checkboxu a aktuálním stavem. | NOT RUN |
| 227 | LAN — Během SAF exportu změňte výsledky nebo nástroj a dokončete picker. | Callback dokončí správný snapshot/formát; překreslení položky neztratí čekající výsledek. | NOT RUN |

Rozcestník 06 (interní záznam) odkazuje pouze sem; druhá editovaná kopie neexistuje.

Původní ID zůstávají dohledatelná: mechanické kontroly F1–F12 (134–145) jsou
sloučené s povinným výsledkem každé klávesy. Řádky **103, 164, 182** nejsou
povinné ruční telefonní kroky: běžné UI neumí vytvořit export nad 8 MiB ani bezpečně
poškodit privátní úložiště. Scénáře zůstávají povinné v automatizovaném ověření:
103 — `LanExportLimitsTest` a úklid neúspěšného SAF exportu;
164 — poškozené SSH metadata, explicitní obnova a shoda archivovaných bytes
(`SshRevisionTest.corruptMetadataIsArchivedVerbatimAndValidMetadataIsNotReset`);
182 — poškozené WoL úložiště, odmítnutí/potvrzení obnovy, archiv původních bytes
(testy úložiště/controlleru). U 163 telefon dokládá dostupné chování, nikoli
forenzní smazání Keystore. Automatizované výsledky s APK jsou v reportu, ne v této
tabulce. Žádný takový přesun není telefonní PASS.

## 10. Izolovaný M1 runner na emulátoru

`tools/run_m1_checks.py` spouští jednu fázi na explicitním emulátoru:
`ui`, `wifi-denied`, `wifi`, `wifi-freshness`, `wifi-spectrum`, `wifi-extensions`, `lan`, `lan-confirm`, `lan-discovery`,
`lan-icmp-rtt`, `ssh`, `ssh-ui`, `ssh-reconnect`, `ssh-rotated`, `ssh-legacy`, `ssh-lifecycle`,
`wol-e2e`, `wol-ime-matrix`, `wol-widget-intent`, `netstatus-widget`, `cell-detail`. Fáze `wol-e2e` a `wol-ime-matrix` podléhají rozpočtu R2 v §7.
`cell-detail` (zadání 53) jako jediná fáze před instrumentací odebere aplikaci na emulátoru
`READ_PHONE_STATE`, `ACCESS_FINE_LOCATION` a `ACCESS_COARSE_LOCATION` (`pm revoke`, zapsáno v `adb-commands.log`;
odebrání uvnitř instrumentace by zabilo její proces). Fáze ověří rozbalený „Detail buňky“ bez oprávnění
(vysvětlení, obě tlačítka, žádný dotaz), oprávnění udělí přes `UiAutomation`, a na syntetické LTE buňce modemu
emulátoru (skutečné `requestCellInfoUpdate`, žádná podvržená data) pořídí snímky CS a EN; sbalení údaje SIM zahodí.
Po fázi zůstanou oprávnění udělená.
`wol-widget-intent` (zadání 36, revize kola 3) vyžaduje na ploše emulátoru umístěný WoL widget: drží
PendingIntent starého vykreslení pro zařízení A, překreslí widget na B a ověří, že starý intent nepošle nic
a aktuální pošle 3 pakety B (posluchač v testu na vlastní Wi-Fi adrese emulátoru).

`netstatus-widget` (zadání 37) nepotřebuje umístěný widget: ověří obnovení widgetu stavu sítě (žádný záznam
kontroly polohy v `dumpsys appops`, žádný paket UID aplikace, pod 10 s, nové RSSI/kanál a nezměněné SSID;
obě kontroly mají pozitivní kontrolu) a složí skutečný widget přes Glance pro malý/střední layout a stavy
čerstvé, staré, bez dat, SSID zapnuto/vypnuto a zamčená obrazovka (PNG v `m1-evidence`). Fáze uděluje
aplikaci `ACCESS_FINE_LOCATION` (jen emulátor).

Výchozí `m1_provision.py run-all --phases` je přesně
`ui,lan,lan-confirm,wifi,wifi-denied,ssh,ssh-ui,ssh-rotated,ssh-legacy,wol-e2e`.
Neobsahuje discovery, měření ICMP, syntetické Wi-Fi UI, reconnect ani lifecycle; pro zadaný
rozsah vždy určete seznam výslovně. Výchozí seznam není doklad celého N7-403.
APK, fixture `files/m1-fixture.json`, klientský klíč `files/m1-client-key`
a loopback servery připravuje a uklízí `tools/m1_provision.py`. Samotný runner
je neinstaluje ani nepřepisuje. Každý běh používá nový 32znakový lowercase hex
`runId` a dosud neexistující adresář důkazů.

Příklad jedné fáze s předem připravenou fixture (nové run ID a cesta pro každý běh):

```bash
python3 -I tools/run_m1_checks.py \
  --adb "$ANDROID_HOME/platform-tools/adb" \
  --serial emulator-5556 \
  --git-sha "$(git rev-parse HEAD)" \
  --expect-apk-sha256 "$NETKIT_APK_SHA256" \
  --expect-test-apk-sha256 "$NETKIT_TEST_APK_SHA256" \
  --phase lan \
  --run-id 0123456789abcdef0123456789abcdef \
  --output-dir artifacts/m1/lan-0123456789abcdef0123456789abcdef
```

`NETKIT_APK_SHA256` a `NETKIT_TEST_APK_SHA256` jsou předem vypočtené SHA-256 app a test APK určených k testu.
Runner před instrumentací přečte obě nainstalované APK přes `pm path` a
`exec-out cat`, spočítá SHA-256 a získá `versionCode`/`lastUpdateTime`. Identita,
`--git-sha` a serial se zapíšou do `summary.json` před spuštěním;
`--expect-apk-sha256` vynutí shodu app APK a `--expect-test-apk-sha256` test APK; oba přepínače jsou volitelné v CLI, pro finální důkaz je zadejte oba. Git SHA je deklarace volajícího,
shodu zdrojů s APK musí navíc doložit build report.

Instrumentace používá `am instrument -w -r`, limit 125 s; `ssh-lifecycle`
a obaly `wol-e2e`/`wol-ime-matrix` mají 395 s. WoL spouští existující `run_wol_e2e.py` a vyžaduje
jeho write/read, packet listener i restart. Příkazy a serial jsou v
`adb-commands.log`, výsledky v `instrumentation.log` a `summary.json`.
Exit 0 vyžaduje exit 0 ADB, `netkit.result=PASS`, shodu phase/runId, právě jeden
`INSTRUMENTATION_CODE: -1` a všechny markery fáze. Exit 3 znamená SKIP,
exit 1 FAIL, exit 2 chybu argparse. SKIP není PASS. Runner neprovádí retry.
Při timeoutu/přerušení ukončí pouze vlastní hostitelský klientský proces,
dočte jeho výstup s náhradou neplatného UTF-8 a až pět sekund pozoruje
`pidof cz.netkit.app`. Každé pozorování zaznamená; samotný existující PID
neprokazuje běžící instrumentaci. Přímé M1 fáze aplikaci ani SSH relace násilně neukončují; podřízený izolovaný WoL runner má vlastní úklid testovaného procesu popsaný v §7.
Log a konečné summary zapisuje v `finally` i při timeoutu/přerušení.

Wi-Fi vyžaduje aktivní fokusovanou Activity. `wifi-denied` běží bez location
oprávnění, `wifi` po jejich udělení a se zapnutou polohou. Parser připustí SKIP
jen s důvodem a markerem `THROTTLED_CONFIRMED`; aktuální instrumentace nemá
spolehlivý důkaz throttlingu, proto prázdná data/chyba scanu vedou k FAIL.
`wifi-freshness` vykresluje produkční UI nad označenými syntetickými daty (pět
stavů stáří/cache, šest grafických stylů a řádek výrobce OUI pod SSID se syntetickým
seznamem a BSSID, od 1.1.0); není důkaz RF scanu ani OEM throttlingu. `wifi-spectrum` (zadání 34)
vykresluje kartu spektra 2,4 GHz se syntetickými AP na kanálech 1, 13, 13/40 MHz a 6/40 MHz bez středu
a detail AP se „střed neznámý“ (osa 1–14 s okrajem, stín nad 2483,5 MHz); také jen UI.
`wifi-extensions` (zadání 38) vykresluje se syntetickými AP spektrum s připojeným, dvěma připnutými
a jedním připnutým AP mimo sken, detail připnutého AP, regionální poznámku CZ, kartu Sítě seskupenou
podle SSID, kartu záznamu obchůzky (dialog značky, souhrn) a exportuje CSV i JSON přes **skutečný
systémový výběr souboru** (DocumentsUI, tlačítko Uložit); soubor přečte zpět, porovná, zkontroluje
escapování SSID s čárkou, uvozovkami a novým řádkem a smaže ho. Zápis volá stejné
`exportWifiScan` a `writeExportDocument` jako aplikace, ViewModel se neověřuje. Jen UI, ne RF.
`lan-icmp-rtt` měří dvacet ICMP odpovědí hostu a uvádí jednotlivé RTT i min/avg/max.
`lan-confirm` ověřuje skutečný ViewModel, zamítnutí změněného cíle a sondu až po
potvrzení; `lan-discovery` měří 127.0.0.0/24, nikoli fyzickou LAN. `ssh-ui`
rozlišuje kliknutí TOFU od ověřeného uloženého klíče a používá dotykové vyvolání
fokusu/viditelné IME přes `input tap` a psaní přes `input text`. Poslední příkaz
injektuje key eventy, není důkazem `InputConnection.commitText` nebo composition;
nevznikne-li fokus/IME, test selže. Prvky se kontrolují na viditelnost a překrytí
IME. `ssh-reconnect` navíc ověřuje banner čekajícího promptu, odmítnutí reconnectu
se zachováním starého bufferu a potvrzené nové připojení. `ssh-lifecycle` ověřuje HOME/návrat i zavření po pěti minutách.
`ssh-rotated` zachovává původní klíč a nepřipustí autentizaci změněnému serveru;
`ssh-legacy` zkouší odmítnutí zakázaných algoritmů.

Orchestrátor ověřuje AVD `netkit-api35` nebo `netkit-api36`, dokončený boot a nezamčené okno,
používá `umask 077` a křížově kontroluje fixture log (metoda autentizace,
banner, resize, uzavření; pro SSH také počty `SSH_INPUT_BYTES`, `SSH_COMMAND_OK`
a `AUTH_FAILED` podle fáze, bez výpisu vstupního textu). Každé opakování má vlastní fixture server s limitem
600 s a log `fixture-<phase>-<repeat>.log`; `summary.json` odkazuje na příslušný
log a offset. Pětiminutový lifecycle tak nezávisí na zbývající životnosti
serveru předchozího opakování. První FAIL včetně chybějící fixture evidence sérii
okamžitě zastaví; další fázi nespouští ani po timeoutu/abortu. `run-all` sám neodstraní provisioning; `cleanup`
spusť i po neúspěchu. Odstraňuje pouze vlastní ingress soubory a dočasnou fixture,
neprovádí `pm clear`. Hostitelský soukromý adresář `/tmp/netkit-fixture-*` se uklízí
ve `finally` i při nedostupném/zamčeném emulátoru; neúspěšný úklid zařízení ponechá
netajný receipt pro další pokus. Neodstraňuje historické adresáře `bootstrap-<uuid>` (T11).

```bash
python3 -I tools/m1_provision.py provision \
  --adb "$ANDROID_HOME/platform-tools/adb" --serial emulator-5556 \
  --state-dir artifacts/n7/final/runtime
python3 -I tools/m1_provision.py run-all \
  --adb "$ANDROID_HOME/platform-tools/adb" --serial emulator-5556 \
  --state-dir artifacts/n7/final/runtime --repeats 3 \
  --git-sha "$(git rev-parse HEAD)" --expect-apk-sha256 "$NETKIT_APK_SHA256" \
  --expect-test-apk-sha256 "$NETKIT_TEST_APK_SHA256" \
  --phases ui,lan,lan-confirm,lan-discovery,lan-icmp-rtt,wifi,wifi-denied,wifi-freshness,ssh,ssh-ui,ssh-reconnect,ssh-rotated,ssh-legacy
python3 -I tools/m1_provision.py cleanup \
  --adb "$ANDROID_HOME/platform-tools/adb" --serial emulator-5556 \
  --state-dir artifacts/n7/final/runtime
```

Příklad výše záměrně nespouští vyčerpané R2 znovu. `ssh-lifecycle` přidejte,
pokud se měnila politika/životní cyklus; jeho pětiminutový limit se nezkracuje.
Po neúspěchu musí následovat samostatný `cleanup`, ne bezhlavé pokračování série.
Výsledky, přesné příkazy a omezení patří do interní pracovní záznam.
Tři průchody jsou platná série jen nad shodným app i test APK a fixture bez zásahu
mezi běhy; neúspěch, oprava a nová série musí být popsány odděleně (TI2).
Historické pokusy o probuzení/zrušení keyguardu a swipe na sdíleném AVD
nejsou důkaz odemčení; revize 05 upozorňuje na neúplnost popisu v reportu 04.
V novém běhu se sdílený AVD nepoužívá. M0 F3 zůstává historicky otevřené.

Lokální kontroly infrastruktury (bez komunikace s emulátorem):

```bash
python3 -I -m unittest discover -s tools -p 'test_*.py' -v
pyright tools/
agent-semgrep tools
```

Semgrep zde pokrývá základní Python pravidla, nikoli Kotlin. V fixture zůstávají
lokální `pyright: ignore` pro chybějící typové informace závislostí/dynamické
atributy serveru (T16); čistý Pyright není důkaz jejich typové kontroly.

## 11. Fyzický checklist M2 — vzhled, Signál, Spektrum, Zařízení, import SSH

**Telefon: všechny řádky NOT RUN.** Stejná pravidla jako §9 (jen vlastní sítě a zařízení,
APK instaluje správce, do výsledků žádná hesla, klíče ani zákaznická data). Zapište SHA-256 APK.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| M2-01 | Nainstalujte M2 přes M1 se známými WoL a SSH daty. | Data zůstala, ikona „Trasa“ je v launcheru v kruhu i v tematické (monochromní) podobě. | NOT RUN |
| M2-02 | Projděte všech pět záložek ve světlém a tmavém režimu a při písmu 200 %. | Nic se nepřekrývá ani neořezává; hlavička, čipy a navigace čitelné. | NOT RUN |
| M2-03 | Trasa na vlastní veřejný cíl (jako v nálezu z 26. 10.). | Hop 1 je router, ne adresa telefonu; odpovídající hopy mají odezvu se štítkem echo; cíl ukončí trasu. | NOT RUN |
| M2-04 | Signál: choďte s telefonem po bytě 2 minuty. | Graf RSSI se plynule mění, hodnota odpovídá WiFimanu ±3 dB; při přechodu mezi AP mesh přibude záznam roamingu. | NOT RUN |
| M2-05 | Signál → Propustnost během stahování velkého souboru. | Graf RX roste; poznámka „za celé zařízení“ je vidět. | NOT RUN |
| M2-06 | Signál → Latence; pak odpojte WAN routeru. | Brána odpovídá, internet hlásí ztrátu; po obnovení se graf vrátí. DNS latence se aktualizuje po ~10 s. | NOT RUN |
| M2-07 | Změňte cíl internetové latence na neplatnou adresu a pak na vlastní. | Neplatná adresa je odmítnuta s vysvětlením, platná se použije a graf se vynuluje. | NOT RUN |
| M2-08 | Odejděte ze Signálu na jinou záložku a na plochu. | Měření se zastaví (žádné ICMP v packet capture routeru). | NOT RUN |
| M2-09 | Spektrum 2,4 a 5 GHz, porovnejte s WiFimanem. | Lichoběžníky na stejných kanálech a šířkách, počty v pásmech sedí, připojené AP zvýrazněné. | NOT RUN |
| M2-10 | Zdraví kanálů na vlastním routeru, který vysílá BSS Load (UniFi/MikroTik s WMM). | U kanálu se ukáže vytížení v %; hodnocení odpovídá řádově WiFimanu. Router bez BSS Load ukáže jen překryv. | NOT RUN |
| M2-11 | Zařízení na vlastní síti poprvé. | Zobrazí se dotaz „Je to vaše síť?“; nic se neskenuje před odpovědí. | NOT RUN |
| M2-12 | Odpovězte Ano, odejděte a vraťte se po 1 min a po 6 min. | Po 1 min se sken neopakuje, po 6 min proběhne automaticky; brána je první a má štítek. | NOT RUN |
| M2-13 | Připojte se k cizí/hostovské síti (vlastní testovací SSID). | Znovu dotaz, žádný automatický sken; po „Ne“ zůstává jen ruční obnovení. | NOT RUN |
| M2-14 | Detail Windows/Samba stroje a NAS. | NetBIOS jméno (např. NAS-DEMO), PTR jméno, ping 10 vzorků se ztrátou. | NOT RUN |
| M2-15 | Detail → Skenovat porty, pak Zrušit během skenu. | Najde otevřené porty z výchozí sady; Zrušit zastaví jen porty, ping běží dál. | NOT RUN |
| M2-16 | Detail hosta s portem 22 → Otevřít SSH. | Přepne na SSH a otevře nový profil s vyplněným hostem. | NOT RUN |
| M2-17 | Detail → Trasa. | Přepne na Nástroje → Trasa s vyplněným cílem. | NOT RUN |
| M2-18 | SSH → Klíče: vygenerujte Ed25519, „Sdílet veřejný klíč“ na PC. | Sdílí se jen řádek `ssh-ed25519 …`, nikdy privátní část. | NOT RUN |
| M2-19 | Na build-hostu `tools/netkit_ssh_export.py install-pubkey --key <soubor.pub> --only <alias>` a pak `export`. | Klíč přibude do `authorized_keys` jen u potvrzených aliasů; vznikne `~/netkit-ssh-profiles.json` s právy 600. | ČÁSTEČNĚ: `install-pubkey` PASS 2026-10-27 (správce; `pve`, `pbs`, `docker105`, `jellyfin`, každý host potvrzen, klíč přidán 1×). `export` a import v aplikaci NOT RUN. |
| M2-20 | SSH → menu → Importovat profily z PC, vyberte soubor. | Náhled ukáže nové, změněné a přeskočené aliasy (ProxyJump apod.) a nabídne klíč telefonu; nic se neuloží před potvrzením. | NOT RUN |
| M2-21 | Potvrďte import a připojte se k importovanému aliasu klíčem. | Přihlášení bez hesla; existující profily si ponechaly svá hesla a startovací příkazy. | NOT RUN |
| M2-22 | Zkuste import při otevřené relaci. | Import odmítnut s vysvětlením, nic se nezmění. | NOT RUN |
| M2-23 | Po importu smažte soubor `netkit-ssh-profiles.json` z telefonu i PC. | Soubor obsahuje hostnames a uživatele; neponechávat ho ve sdílených složkách. | NOT RUN |
| M2-24 | Na PC změňte u aliasu s uloženým heslem v telefonu host, port nebo uživatele, `export` a import do telefonu; druhý alias s heslem nechte beze změny. | Náhled u změněného aliasu varuje „Uložené heslo se odpojí a smaže; při připojení ho zadáte znovu.“, u nezměněného ne. Po potvrzení se připojení ke změněnému aliasu zeptá na heslo (staré se novému cíli nepošle), nezměněný alias se připojí s uloženým heslem. | NOT RUN |
| M2-30 | Zařízení na vlastní síti s Macem/iPhonem nebo Linuxem (Avahi): Obnovit a počkat ~5 s po dokončení. | Během identifikace je vidět „zjišťuji jména a služby…“; u zařízení přibude jméno `….local` se štítkem mDNS (pokud nemá NetBIOS). | NOT RUN |
| M2-31 | Detail tiskárny / Chromecastu / Apple TV → panel Identifikace. | Služby mDNS obsahují odpovídající typy (`_ipp._tcp`, `_googlecast._tcp`, `_airplay._tcp`); všechny tři řádky jmen jsou vidět, chybějící jako „nezjištěno“. | NOT RUN |
| M2-32 | Detail routeru (MikroTik/UniFi s UPnP) a chytré TV / NAS s UPnP. | Sekce UPnP: název, výrobce, model, typ, Server (SSDP); u routeru bez UPnP sekce chybí a je vidět „neodpovědělo na mDNS ani SSDP“, pokud neodpovídá ani mDNS. | NOT RUN |
| M2-33 | U zařízení s webovým rozhraním v UPnP klepněte „Otevřít v prohlížeči“. | Otevře se prohlížeč s adresou zařízení ve vlastní podsíti; bez klepnutí se nic neotevře. | NOT RUN |
| M2-34 | Packet capture na routeru (MikroTik `/tool sniffer`, filtr UDP 5353 a 1900) při jednom hledání. | Z telefonu odejdou nejvýše ~2× (počet živých/32 + 1) mDNS datagramů a 2× M-SEARCH, TTL M-SEARCH = 1; žádný mDNS/SSDP provoz mimo Wi-Fi rozhraní. | NOT RUN |
| M2-35 | Tentýž capture, filtr TCP na porty z LOCATION UPnP zařízení. | Jen HTTP GET na adresu odesílatele SSDP odpovědi, `HTTP/1.0`, `Connection: close`, nejvýše 8 souběžně; žádný redirect se nesleduje. | NOT RUN |
| M2-36 | Během identifikace stiskněte Zrušit, nebo odejděte na jinou záložku. | Indikátor zmizí, další mDNS/SSDP pakety ani HTTP požadavky už neodcházejí (capture). | NOT RUN |
| M2-37 | Cizí/hostovská síť s odpovědí „Ne“ (automatika vypnutá), bez ručního Obnovit. | Žádné mDNS ani SSDP pakety z telefonu; po ručním Obnovit proběhne identifikace jen v rozsahu podsítě. | NOT RUN |
| M2-38 | Zapněte mobilní data, vypněte Wi-Fi uprostřed identifikace. | Identifikace skončí (případně hláška o změně sítě), žádný mDNS/SSDP/HTTP provoz přes mobilní data. | NOT RUN |
| M2-39 | Síť s VPN aplikací (WireGuard) zapnutou. | Identifikace jde přes Wi-Fi (jako zbytek obrazovky Zařízení), výsledky stejné jako bez VPN, nebo prázdné bez chyby, pokud VPN lokální provoz blokuje. | NOT RUN |
| M2-40 | Signál → segment Rychlost, vyberte `rychlost.zelina.eu` a Spustit test (domácí Wi-Fi). | Fáze latence → stahování → odesílání, živý graf, výsledek s náběhem 2–4 s; kontext ukazuje SSID, pásmo/kanál, RSSI, PHY a ISP. Hodnota stahování řádově odpovídá Ookla/LibreSpeed v prohlížeči na stejném AP (±15 %). | NOT RUN |
| M2-41 | Na routeru (Winbox → Interfaces / Torch) sledujte provoz během M2-40. | Stahování ukazuje 6 souběžných TCP spojení na :443, odesílání 3 (+1 spojení latence); vše přes Wi-Fi rozhraní, nic přes LTE. | NOT RUN |
| M2-42 | Vypněte Wi-Fi (mobilní data zapnutá) a spusťte test. | Test odmítne s hláškou „není připojen k Wi-Fi“; čítač mobilních dat v Androidu se nezmění. | NOT RUN |
| M2-43 | Během stahování odejděte na jinou záložku; zopakujte s Zastavit a s tlačítkem Home. | Test se okamžitě zastaví (na routeru spojení zmizí do ~2 s), stav „zastaveno“, nic se neuloží do historie. Otočení telefonu test nepřeruší. | NOT RUN |
| M2-44 | Během testu vypněte Wi-Fi nebo přejděte mimo dosah AP. | Test skončí hláškou o ztrátě Wi-Fi, výsledek „neúplný“, žádný přechod na mobilní data. | NOT RUN |
| M2-45 | Vyberte M-Lab NDT7 poprvé. | Před testem dialog o zveřejnění IP v datech M-Lab; „Zpět“ nic neodešle (router: žádné spojení na measurement-lab.org); „Rozumím, spustit“ test spustí a příště se dialog neukáže. | NOT RUN |
| M2-46 | Dokončete NDT7 test. | Server (stroj · město), klient vs. pohled serveru (aplikační i TCP rychlost, opakované přenosy, MinRTT, RTT při stahování); stahování řádově jako speed.measurementlab.net / Google test ve stejném čase. | NOT RUN |
| M2-47 | Bufferbloat: test na lince bez SQM a pak se zapnutou frontou (MikroTik queue/CAKE), pokud je k dispozici. | Latence při stahování/odesílání a známka se mezi běhy viditelně liší; bez SQM vyšší nárůst. | NOT RUN |
| M2-48 | Vlastní server: zadejte `http://rychlost.zelina.eu`, pak `rychlost.zelina.eu/backend/`, pak neexistující host. | http odmítnuto s vysvětlením; druhá adresa se uloží jako `https://rychlost.zelina.eu/` (nebo se shoduje s presetem); neexistující host skončí chybou DNS. | NOT RUN |
| M2-49 | Po několika testech zkontrolujte Historii, restartujte aplikaci; smažte historii. | Až 20 posledních výsledků přežije restart, neobsahuje IP/ISP; „Smazat historii“ seznam vyprázdní. Data nejsou v Google záloze (allowBackup=false). | NOT RUN |

## 12. Fyzický checklist M3 — nový vzhled (0.5.1-dev)

Testovací telefon (Android 15, HyperOS), tmavý i světlý režim systému. Výsledek PASS / FAIL + poznámka.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| M3-01 | Projděte všech 5 záložek. | Písmo Manrope, mono jen u IP/MAC/BSSID a terminálu; karty bez rámečků; přechod mezi záložkami plynulý (120 Hz bez škubání). | NOT RUN |
| M3-02 | Signál: chvíli choďte po bytě. | dBm v měřidle je uprostřed (mínus předsazený), kvalita pod obloukem, oblouk a čísla plynule dojíždějí; IPv4 i brána v dlaždici celé; na úzkém displeji nebo s větším písmem se dlaždice zalomí na další řádek, hodnota se neusekne. | NOT RUN |
| M3-03 | Signál: přepínejte Signál / Příjem / Internet v kartách metrik. | Graf vyplňuje šířku podle času (5 min), osa vlevo, druhá série čárkovaná; žádný druhý segmentový přepínač. | NOT RUN |
| M3-04 | Rozbalit → otočte telefon proti směru hodinových ručiček. | Graf na šířku čitelně; okno 1/5/15 min, zoom −/+, sevření dvěma prsty, tažení ukáže kurzor s hodnotou a časem; vpravo min/průměr/max a seznam událostí. | NOT RUN |
| M3-05 | 5 min na Signálu, 10 min jiná záložka, zpět, rozbalit. | Za pauzu prázdné místo v grafu; časy v bublině a u událostí odpovídají skutečnému stáří. | NOT RUN |
| M3-06 | V rozbaleném grafu posuňte okno do historie (‹ ›) a počkejte 30 s. | Zobrazený úsek se nehýbe, i když přibývají vzorky. | NOT RUN |
| M3-07 | Vyvolejte roaming (přechod k jinému AP) nebo změňte cíl latence na nedosažitelnou IP. | V grafu barevná čárkovaná značka (roaming modrá, ztráta červená); událost v seznamu s časem. | NOT RUN |
| M3-08 | Rychlost: Spustit test (zelina). | Ciferník s ryskami, ručička nepřekrývá popisky, hodnota **pod** ciferníkem; fáze latence → stahování → odesílání s linkou průběhu; po testu latence pod zátěží a Průběh. | NOT RUN |
| M3-09 | Spektrum: 2,4 a 5 GHz, Zdraví kanálů, klepněte na buňku. | Čipy pásem se vejdou; tečka u pásma připojeného AP; tepelný pás místo seznamu, detail kanálu pod pásem; klepnutí na síť ji rozbalí (BSSID, OUI, Moje AP jen v rozbalení). | NOT RUN |
| M3-10 | Spektrum: vyberte jiné pásmo, pak znovu pásmo s tečkou. | Návrat k automatické volbě pásma připojeného AP. | NOT RUN |
| M3-11 | Zařízení: seznam a detail NASu. | Porty jako mřížka „N ze 110“, identifikace jen zjištěné údaje + „Nezjištěno: …“, akce Trasa a SSH. | NOT RUN |
| M3-12 | SSH: profily, klíč, relace s barevným výstupem (`ls --color`). | Terminál JetBrains Mono, tmavý i ve světlém režimu; „Připojit“ funguje jako dřív. | NOT RUN |
| M3-13 | WoL: ⋮ → Importovat, vyberte CSV z aplikace Wake On Lan (Mike Webb). | Náhled 9 zařízení, poznámka „Skupina: Frýdek/doma“, případné varování SecureOn; po potvrzení se zařízení probudí a kontrola portu odpovídá nastavení. | NOT RUN |
| M3-14 | Nastavení → Displej → Velikost písma na maximum, šířka displeje / zobrazení „větší“. | Nic se neořízne: popisky spodní lišty celé, karty metrik se přepnou na řádky, „Wake-on-LAN“ se neláme uprostřed slova. | NOT RUN |
| M3-15 | Vývojářské možnosti → Měřítko animace = vypnuto. | Hodnoty skočí rovnou na cíl, pulz „živě“ ani prstenec WoL neběží, aplikace funguje. | NOT RUN |
| M3-16 | Venku na slunci (jas max). | Čitelné hodnoty a stavy ve světlém i tmavém režimu. | NOT RUN |

#### Síťařské nástroje na telefonu ve vlastní síti

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| LAN-35-01 | Přes vlastní PPPoE nebo tunel se známým IPv4 MTU a odpovídajícím cílem zkuste s DF payload `MTU − 28`, poté o bajt více. Spusťte hledání MTU. Porovnejte s trasou, kde se zpráva ICMP frag-needed filtruje. | Na první trase projde hraniční velikost a další sonda ohlásí příliš velký paket. Na druhé trase ukáže měření po opakovaných timeoutech nad potvrzeným payloadem odhad s upozorněním na možnou PMTUD black hole. | NOT RUN |
| LAN-35-02 | Na stejné trase s MTU pod 1500 spusťte sérii pingů s vypnutým DF a payloadem 1472 B. | Při povolené fragmentaci a průchodu fragmentů přichází echo. Při jejich zahození se započítá ztráta a běh pokračuje další sondou. | NOT RUN |
| LAN-35-03 | Na vlastní trase s pěti úvodními filtrovanými hopy a další odpovídající bránou spusťte traceroute. Vyčkejte, klepněte na Pokračovat a při druhém běhu během pauzy na Zastavit. | Po TTL 5 trasa počká. Pokračování přidá TTL 6 ke stejným pěti řádkům. Zastavení ponechá dosavadní hopy. | NOT RUN |
| LAN-35-04 | Na vlastním resolveru porovnejte neexistující doménu, existující jméno bez A/AAAA a řízenou odpověď SERVFAIL. | UI rozliší NXDOMAIN (3), NOERROR bez záznamu a SERVFAIL (2), pokud resolver RCODE předá. Při chybě resolveru bez DNS odpovědi ukáže samostatnou diagnostiku. | NOT RUN |

Doplnění 1.1.0 (výrobce z offline IEEE OUI):

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| OUI-01 | Spektrum → Sítě: první sken po spuštění aplikace. | Seznam se objeví bez znatelného zpoždění oproti dřívějšku (první čtení seznamu OUI běží na pozadí); pod SSID známých AP je menším tlumeným písmem výrobce, u AP s lokálně administrovanou BSSID (např. mesh/hostované SSID) řádek chybí a nezůstává po něm mezera. | NOT RUN |
| OUI-02 | Klepněte na AP se známým výrobcem, s neznámým OUI a s lokální BSSID; CS i EN jazyk systému. | Detail: „Výrobce: X“ / „Vendor: X“, „Výrobce neznámý“ / „Vendor unknown“, u lokální BSSID vysvětlení, že výrobce nelze z OUI určit. | NOT RUN |
| OUI-03 | Výrobce u vlastního AP (např. MikroTik, Ubiquiti) porovnejte s nálepkou / Winboxem. | Odpovídá vlastníkovi OUI podle IEEE; dlouhý název se zkrátí výpustkou, nerozbije řádek. | NOT RUN |
| OUI-04 | O aplikaci → Licence open source. | Položka „IEEE OUI Public Listing“, po klepnutí text se zdrojem a citací IEEE. | NOT RUN |

## 13. Fyzický checklist M4 (0.6.0-dev)

Testovací telefon (Android 15, HyperOS), testovací SIM s podporou 5G NSA, druhá SIM podle testovacího scénáře, vlastní testovací Wi-Fi.
Mobilní data spotřebují data tarifu, test rychlosti na nich spouštějte vědomě. Cíle jen vlastní
nebo veřejné resolvery (1.1.1.1, 8.8.8.8). Výsledek PASS / FAIL + poznámka.

- M4-01 až M4-09: aktivní síť pro nástroje, rychlost a SSH.
- M4-10 až M4-19: mobilní signál ([mobilni-sit.md](funkce/mobilni-sit.md)).
- M4-20 až M4-37: Přehled (A3): karta cesty, veřejná IP, mobilní karta v UI, latence a DNS řádek, roaming, rychlost na mobilu.
- M4-38 až M4-41: WoL CSV (import, export, zpětný import do Wake On Lan).

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| M4-01 | Vypněte Wi-Fi (jen mobilní data). Nástroje → Ping `1.1.1.1`, potvrďte. | Štítek „Měří se přes · Mobilní data“; odpovědi přicházejí, RTT řádově desítky ms. | NOT RUN |
| M4-02 | Na mobilních datech: Traceroute `8.8.8.8`, pak Porty `1.1.1.1` (`53,80,443`). | Po potvrzení veřejného cíle běží trasa bez varování „Mohlo jít mimo Wi-Fi“; část hopů „bez odpovědi“ je v pořádku; 53/80/443 otevřené. | NOT RUN |
| M4-03 | Na mobilních datech bez VPN: Ping `192.168.0.1`; pak Skener sítě (Zařízení). | Ping: hláška „Adresa je v místní síti, připojte se k Wi-Fi nebo VPN“, nic se neodešle. Skener: hláška o chybějící Wi-Fi, beze změny proti M3. | NOT RUN |
| M4-04 | Na mobilních datech zapněte VPN do domácí sítě (WireGuard na MikroTiku), Ping `192.168.0.1`. | Štítek „VPN“, odpovědi přes tunel. Po vypnutí VPN během pingu: běh skončí hláškou „Síť se změnila…“. | NOT RUN |
| M4-05 | Na Wi-Fi: Ping `192.168.0.1` a `1.1.1.1`, Traceroute `1.1.1.1`. | Štítek „Wi-Fi“, chování jako v M3 (potvrzení veřejného cíle beze změny). | NOT RUN |
| M4-06 | Na mobilních datech: Rychlost → Spustit test (zelina). | Podtitul „Měří se přes: Mobilní data“; před startem dialog „Test spotřebuje přibližně 200 MB mobilních dat“ (bez historie na mobilu). „Zpět“ nic neodešle; „Spustit test“ provede plný test. | NOT RUN |
| M4-07 | Po M4-06 spusťte test znovu; otevřete Historii a Kontext měření. | Odhad v dialogu odpovídá poslednímu výsledku (≈ (stahování + odesílání) × 10 s / 8 × 1,2, zaokrouhleno na 10 MB). V historii u záznamu „Mobilní data“, starší záznamy „Wi-Fi“. Kontext: „Síť: Mobilní data“, bez řádků SSID/RSSI. | NOT RUN |
| M4-08 | Během testu na mobilních datech zapněte Wi-Fi (telefon se připojí doma). | Test skončí „Připojení se během testu odpojilo nebo změnilo“, výsledek neúplný; na Wi-Fi další test bez dialogu o datech. | NOT RUN |
| M4-09 | Na mobilních datech bez VPN: SSH → Připojit k profilu s adresou `192.168.x.x`; pak profil s veřejnou adresou. | U místní adresy v potvrzení varování „Cíl je v místní síti. Bez VPN se z mobilních dat nepřipojíte.“, připojit lze. U veřejné adresy varování není a spojení funguje. | NOT RUN |
| M4-10 | Čistá instalace, otevřete aplikaci a projděte záložky (Přehled zatím neotvírejte). | Žádný dialog k telefonu při startu; v nastavení aplikace je oprávnění „Telefon“ neudělené. | NOT RUN |
| M4-11 | Wi-Fi vypnutá, mobilní data O2 zapnutá, otevřete Přehled. | Karta mobilní sítě: SIM s daty, operátor O2, standard 5G NSA (nebo LTE, když telefon ve stavovém řádku ukazuje LTE), RSRP v dBm, RSRQ a SINR, štítek Data. Hodnota RSRP odpovídá *Nastavení → O telefonu → Stav SIM* (±3 dB). | NOT RUN |
| M4-12 | Na kartě klepněte „Povolit zobrazení obou SIM“ a povolte. | Systémový dialog Telefon; po povolení se do pár sekund objeví SIM 1 i SIM 2, každá s operátorem, standardem a signálem; štítek Data jen u datové SIM. | NOT RUN |
| M4-13 | V nastavení aplikace oprávnění Telefon odeberte, na kartě klepněte „Povolit zobrazení obou SIM“ a zvolte „Nepovolovat“. | Karta dál ukazuje datovou SIM, nabídka povolení zůstane; aplikace nepadá a nežádá znovu sama. | NOT RUN |
| M4-14 | V nastavení přepněte mobilní data na druhou SIM. | Do několika sekund se štítek Data přesune; bez oprávnění karta přejde na novou datovou SIM. | NOT RUN |
| M4-15 | Zapněte režim letadlo, po 30 s ho vypněte. | Stav „Režim letadlo“, signál zmizí; po vypnutí se SIM a signál vrátí bez restartu aplikace. | NOT RUN |
| M4-16 | Projděte se na místo se slabým signálem (sklep, výtah) a zpět. | dBm se mění po schodech (změna ≥ 2 dB, nejvýš jednou za 3 s), kvalita přechází výborný → dobrý → slabší → slabý podle prahů; žádné nesmyslné hodnoty (např. 2147483647). | NOT RUN |
| M4-17 | Zapněte Wi-Fi PODA a otevřete Přehled. | Wi-Fi karta funguje jako dřív; mobilní karta (pokud ji A3 zobrazuje) dál ukazuje SIM a signál. | NOT RUN |
| M4-18 | Zhasněte displej na 1 min, rozsviťte a vraťte se do Přehledu. | Signál se do pár sekund obnoví (při zhasnutém displeji modem reporty neposílá); stáří hodnoty odpovídá. | NOT RUN |
| M4-19 | Roaming (v zahraničí nebo SIM zahraničního operátora), jinak přeskočit a zapsat NOT RUN. | Štítek Roaming u dané SIM, operátor navštívené sítě. | NOT RUN |
| M4-20 | Na Wi-Fi PODA otevřete Přehled (záložka se jmenuje „Přehled“, segment Živě). | Hlavička SSID / „Připojeno · 5 GHz · kanál …“. Karta „Připojení“: Poskytovatel (jméno PODA, veřejná IPv4, případně IPv6, „AS…“) → Přístupový bod (pásmo, kanál) → Tento telefon (192.168.x.x). Linka mezi uzly jemně dýchá. IP odpovídá WiFimanu. | NOT RUN |
| M4-21 | Wi-Fi vypnutá, mobilní data O2, otevřete Přehled. | Hlavička „Mobilní data“ / „O2 · 5G NSA“. Karta cesty: Poskytovatel (O2, veřejná IPv4, štítek „za NAT operátora“) → Tento telefon (adresa z mobilní sítě). Bez uzlu přístupového bodu. | NOT RUN |
| M4-22 | Na M4-21 porovnejte hlavní kartu se *Stavem SIM* v nastavení. | Měřidlo RSRP (rozsah −140…−44), kvalita, vedle SIM 1, O2, štítek 5G NSA/LTE; dlaždice RSRQ, SINR (dB) a IPv4. RSRP ±3 dB proti nastavení. Wi-Fi hlášky („není připojen k Wi-Fi“) se nezobrazují. | NOT RUN |
| M4-23 | Na M4-21 v grafu ponechte „Signál“ 2 min, pak Rozbalit. | Čára RSRP schodovitá (modem hlásí po ≥ 2 dB, nejvýš 1× za 3 s), osa −140…−60; rozbalený graf se stejnými daty, podtitul „O2 · 5G NSA“. | NOT RUN |
| M4-24 | Na mobilních datech přejděte mezi místy s 5G a LTE (nebo vypněte 5G v nastavení sítě). | V grafu svislá oranžová čára „Změna standardu“ (LTE → 5G NSA / 5G NSA → LTE); štítek standardu se změní. | NOT RUN |
| M4-25 | S oprávněním Telefon (M4-12) přepněte datovou SIM v nastavení a vraťte se. | V grafu modrá čára „Přepnutí datové SIM“ („SIM 1 → SIM 2“), měřidlo přejde na novou datovou SIM. | NOT RUN |
| M4-26 | Čistá instalace, Wi-Fi vypnutá, na mobilní kartě klepněte „Zobrazit obě SIM“ a povolte. | Systémový dialog Telefon; po povolení se druhá SIM objeví do 1–2 s (bez čekání na další hlášení). Při odmítnutí místo tlačítka krátká poznámka „Bez oprávnění k telefonu je vidět jen SIM s daty“, aplikace se znovu sama nezeptá. | NOT RUN |
| M4-27 | Na Wi-Fi s oběma SIM otevřete Přehled. | Pod Wi-Fi kartou kompaktní „Mobilní síť“: řádek na SIM („SIM 1 · O2“, standard, dBm a kvalita, štítek „Data“ jen u datové SIM). | NOT RUN |
| M4-28 | V menu karty Připojení (tři tečky) vypněte „Zjišťovat veřejnou IP“; přepněte Wi-Fi ↔ mobilní data; pak zapněte zpět. | Po vypnutí uzel „zjišťování vypnuto“, čárkovaná první linka, žádný dotaz (ověřit na routeru: žádné spojení na 1.1.1.1:443 a žádný TXT dotaz `*.asn.cymru.com`). Po zapnutí se IP načte. Nastavení přežije restart aplikace. | NOT RUN |
| M4-29 | Na Wi-Fi zavřete a do 10 min znovu otevřete Přehled; pak „Obnovit“. | Opětovné otevření bez nového dotazu (cache 10 min, IP hned); „Obnovit“ dotaz zopakuje (krátce „zjišťuji veřejnou IP…“, pak stejné hodnoty). | NOT RUN |
| M4-30 | Na routeru zablokujte 1.1.1.1:443 (dočasné pravidlo jen pro telefon), otevřete Přehled, pak pravidlo zrušte. | Do ~5 s „veřejná IP nedostupná“, aplikace funguje dál; po zrušení pravidla a „Obnovit“ se IP načte. | NOT RUN |
| M4-31 | Na mobilních datech zapněte VPN (WireGuard domů) a otevřete Přehled. | Hlavička „VPN“ / „přes O2 · 5G NSA“; uzel telefonu se štítkem VPN a adresou tunelu; při plném tunelu je veřejná IP adresa domácí linky (PODA), ne O2. | NOT RUN |
| M4-32 | Latence na Wi-Fi a pak na mobilních datech. | Wi-Fi: řádky Brána (192.168.0.1 pod popiskem), Internet (1.1.1.1 pod popiskem), DNS, ztráta „brána / internet“. Mobilní data: bez řádku Brána, Internet a DNS dál měří (hodnoty desítky ms), ztráta a jitter jen „internet“. | NOT RUN |
| M4-33 | Řádek DNS na Wi-Fi bez soukromého DNS, pak *Soukromé DNS* v nastavení (např. `one.one.one.one`). | Bez soukromého DNS pod „DNS“ IP resolveru (192.168.0.1 nebo resolver operátora), pod ní `one.one.one.one`. Se soukromým DNS „Soukromé DNS · one.one.one.one“. | NOT RUN |
| M4-34 | Nastavení písma na největší (1,3) a zobrazení „menší“ (šířka ~360 dp); projděte Přehled na Wi-Fi i mobilu. | Uzly karty cesty pod sebou, IP celé (nezkrácené), řádky Latence s mezerou mezi popiskem a hodnotou, nic se nepřekrývá. | NOT RUN |
| M4-35 | Na Wi-Fi s mesh (dva AP) přejděte mezi AP a mezi pásmy. | Roaming: řádek „před 12 s“ se štítkem „k. 36 → 100“ nebo „2,4 → 5 GHz“, po pauze „po výpadku“; BSSID vpravo; řádek nejvýš na dva řádky. | NOT RUN |
| M4-36 | Rychlost na mobilních datech (po M4-06), otevřete Kontext měření. | Řádky Síť „Mobilní data“, Operátor „O2“, Standard „5G NSA“ (nebo LTE), Signál na začátku v dBm. | NOT RUN |
| M4-37 | Odejděte z Přehledu na jinou záložku a sledujte provoz (router / tcpdump) 1 min. | Žádné ICMP na 1.1.1.1, žádné dotazy na Cloudflare ani `asn.cymru.com`, dokud není Přehled znovu otevřený. | NOT RUN |
| M4-38 | WoL → ⋮ → Importovat (JSON nebo CSV), vyberte export z aplikace Wake On Lan (`wol-….csv`). | Soubor jde vybrat (není šedý); náhled ukáže zařízení, skupiny jsou v poznámce „Skupina: …“; po potvrzení jsou v seznamu včetně IP zařízení. | NOT RUN |
| M4-39 | WoL → ⋮ → Exportovat CSV (Wake On Lan), uložte do Stažených. | Dialog upozorní, co CSV nepřenáší; vznikne `wol-netkit.csv`. | NOT RUN |
| M4-40 | Soubor z M4-39 naimportujte v aplikaci Wake On Lan (Mike Webb) do prázdného seznamu, pak jedno zařízení probuďte. | Aplikace import přijme; jména, MAC, broadcast, port, IP a skupiny sedí; paket zařízení probudí. | NOT RUN |
| M4-41 | Přepněte jazyk telefonu na angličtinu, v NetKitu znovu exportujte CSV. | Skupiny z poznámek „Skupina: …“ zůstanou zachované (nespadnou do „NetKit“). | NOT RUN |

## 14. SSH profily v2 — fyzický checklist (zadání 29)

Pouze správce na fyzickém telefonu. Zapsat
verzi/commit APK, jazyk, písmo/zobrazení, výsledek a případný screenshot.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| SSH2-01 | Exportovat PASSWORD, KEY a INTERACTIVE s odlišným keepalive a neškodným startovacím příkazem; soubor importovat do čisté testovací instalace. | V2, pořadí a přenosná pole shodná; žádné ID/reference/klíče/důvěra serverů. | NOT RUN |
| SSH2-02 | Importovat starý export telefonu bez referencí a metadat důvěry. | Přenosná pole zachována; nové lokální identity. | NOT RUN |
| SSH2-03 | Importovat aktualizaci všech šesti polí existujícího profilu. | Každé změněné pole před → po, příkaz zvýrazněný; pozice profilu zachována, změna cíle odpojí heslo. | NOT RUN |
| SSH2-04 | Šipkami přesunout profily, zkontrolovat kraje, restartovat aplikaci a exportovat. | Pořadí trvá a souhlasí s JSON; krajní šipky neaktivní, TalkBack oznámí směr i jméno. | NOT RUN |
| SSH2-05 | Importovat nový KEY bez výběru klíče; Připojit a potvrdit. | Výzva k výběru klíče s přechodem do editoru, žádná nová relace ani změna typu na heslo. | NOT RUN |
| SSH2-06 | Opakovat SSH2-05 s jiným existujícím klíčem v telefonu. | Editor i tak explicitně požaduje přiřazení; po výběru lze uložit. | NOT RUN |
| SSH2-07 | V editoru KEY bez klíčů klepnout Vytvořit klíč, vygenerovat Ed25519 a vrátit se. | Rozepsaná netajná pole zůstala; lze klíč vybrat a uložit; neukládá se rozepsané heslo. | NOT RUN |
| SSH2-08 | V Klíčích vygenerovat Ed25519, importovat v1 bez klíče, Upravit → Privátní klíč → vybrat klíč → Uložit. Opakovat import → generování a restart mezi kroky. | Klíč je v editoru viditelný i volitelný, uložení aktivní. Zapsat zvlášť release a DEV/debug APK; případný prázdný blok zachytit včetně vybraného ověřování, klávesnice a velikosti písma. | NOT RUN |
| SSH2-09 | V CS i EN a se zvětšeným písmem projít náhled, editor a šipky. | Čitelné texty, dostupné akce a posuv; nic se neztratí za klávesnicí. | NOT RUN |
| SSH2-10 | Reconnect relace, jejíž KEY profil už nemá existující přiřazený klíč (v izolované testovací instalaci). | Stejná výzva do editoru před transportem; původní relace/výpis se nepřepíše. | NOT RUN |

### Doplnění R1 (revize zadání 29)

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| SSH2-R1-01 | Export dvou profilů stejného jména, pak validních profilů s celkovým JSON nad 256 KiB. | Konkrétní CS/EN hláška (u duplicit jejich jména), SAF se neotevře a nevznikne 0 B soubor; běžné ukládání duplicit funguje. | NOT RUN |
| SSH2-R1-02 | Import v1 s existujícím klíčem; přepínat klíč / bez klíče. | Náhled nového profilu přepíná KEY/PASSWORD stejně jako následné uložení. | NOT RUN |
| SSH2-R1-03 | Importem změnit PASSWORD → KEY/INTERACTIVE a KEY → PASSWORD/INTERACTIVE. | Nepoužívaná reference odstraněna, opuštěné heslo smazáno; při KEY bez přiřazení varování. Samotná změna cíle zachová keyRef. | NOT RUN |
| SSH2-R1-04 | KEY bez přiřazení s jiným klíčem v seznamu; TalkBack nad správou více profilů. | Vytvořit klíč dostupné; Upravit/Smazat oznamují i jméno profilu, monogram jako před změnou v2. | NOT RUN |
| SSH2-R1-05 | Reconnect a souběžná editace/smazání profilu v izolovaném testu. | Použije se potvrzený cíl/příkaz; smazání vyvolá jen chybu, nenabídne editor obnovující profil. | NOT RUN |

### Doplnění malého kola P3 (po merge zadání 29)

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| SSH2-P3-01 | Exportovat profily, během SAF ukončit proces aplikace a dokončit výběr cíle. | Export vznikne z aktuálního úložiště i bez připraveného snapshotu. Při duplicitách nebo překročení 256 KiB konkrétní hláška, žádné UNKNOWN; validace před zápisem. | NOT RUN |
| SSH2-P3-02 | Vyvolat chybu exportu / reconnectu smazaného profilu, klepnout OK. | Hláška i její OK zmizí. | NOT RUN |
| SSH2-P3-03 | V CS i EN importovat změnu PASSWORD → KEY/INTERACTIVE s uloženým heslem. | Varování říká jen, že heslo bude odpojeno a smazáno; neslibuje jeho opětovné zadání. | NOT RUN |


## 1.1.0 — dialog aktualizace a limit skenů (2026-11-02)

Automatické výsledky a přesné příkazy jsou v interním záznamu.

**Orientační test na telefonu 2026-11-02 (správce): PASS.** Vydaná 1.1.0 (APK SHA-256 `5852618b…3031`) je nainstalovaná přes 1.0.x na testovacím telefonu. Vše vypadá dobře a funguje. Jednotlivé kroky níže a OUI-01–04 nebyly potvrzené zvlášť, proto zůstávají **NOT RUN**:

- [ ] Testovací telefon (HyperOS): 4 přijaté ruční skeny, postupné ubývání odhadu a obnova po 120 s;
  při nule tlačítko stále funguje, „asi“ odpovídá odhadu, nikoli příslibu systému.
- [ ] Na Spektru vyčkat na systémový scan bez stisku: nová sada má skutečný čas měření;
  opakovaná cache/neudělaný scan ji neomladí. Po odchodu ze záložky a do pozadí nic neodebírá.
- [ ] Návod a tlačítko na HyperOS: při `DEVELOPMENT_SETTINGS_ENABLED=0` (i výchozí hodnota)
  se otevřou přímo informace o telefonu, i když je aktivita vývojářských voleb resolvovatelná.
  Při zapnutých volbách se otevřou vývojářské volby; chybějící/nepřístupná aktivita má fallback
  na informace o telefonu. Lokalizace a skutečná cesta k číslu sestavení / omezení vyhledávání Wi-Fi.
  Změnu systémového přepínače provádí pouze uživatel. Ověřit také omezení čtení hodnoty:
  současná Android reference uvádí pro aplikace třetích stran vždy 0 (pak aplikace otevírá
  informace o telefonu i při reálně zapnutých vývojářských volbách).
- [ ] Po vydání další verze: startovní dialog CS/EN s poznámkou, Stáhnout otevře správnou
  ověřenou stránku; Zavřít přežije rotaci/návrat; Nepřipomínat skryje dialog i kartu do vyšší
  verze. Vypnutá kontrola nic automaticky nekontroluje ani nezobrazuje.
- [ ] Offline start neotevře chybový dialog; kompatibilita minSdk zůstává vysvětlená v O aplikaci.
  Start do 60 min používá platnou cache; další návrat z pozadí po 24 h obnoví kartu bez dialogu.
- [ ] Přerušit start přechodem do pozadí; start zůstane čekající, úspěšná ruční kontrola ho dokončí.
  Při posunu hodin zpět je automatická kontrola opět splatná.

## 15. Zkratky, dlaždice a WoL widget — fyzický checklist (zadání 36)

Emulátorové ověření a jeho limity jsou v interním reportu 40 (zadání 36). Na telefonu
(HyperOS launcher, testovací telefon) zbývá:

- [ ] Dlouhý stisk ikony NetKit ukáže zkratky Signál, Spektrum, Ping a Podsítě (kalkulačka) a každá otevře správnou obrazovku.
- [ ] SSH profil → ⋮ → „Přidat na plochu“: HyperOS nabídne připnutí; zkratka otevře potvrzení
      připojení a bez „Potvrdit“ se nepřipojí. Totéž pro WoL zařízení (otevře WoL se zvýrazněním).
- [ ] Smazání profilu / zařízení: zkratka na ploše zešedne a klepnutí ukáže hlášku launcheru.
- [ ] Dlaždice „Signál Wi-Fi“ v liště: přidání v editaci lišty, klepnutí otevře Přehled; na zamčené
      obrazovce nejdřív odemknutí; dlaždice neukazuje SSID ani jiná data.
- [ ] Widget „Probudit (WoL)“: přidání na plochu otevře výběr zařízení; „Probudit“ probudí PC
      v domácí síti; stav „Odesláno HH:MM“; při vypnuté Wi-Fi „Není Wi-Fi“; tmavý režim čitelný.
- [ ] Widget po přejmenování zařízení ukáže nový název; po smazání „Zařízení smazáno, klepněte pro výběr“.
- [ ] Zařízení → detail Windows PC v LAN: „Přidat do WoL“ předvyplní MAC z NetBIOS (porovnat
      s `ipconfig /all`); u zařízení s uloženým WoL (`probeHost` = IP) „Probudit (WoL)“ PC probudí.

## 16. Zadání 38 — Wi-Fi rozšíření: fyzický checklist (2026-12-01)

Automatické výsledky a emulátorová evidence jsou v interním záznamu. Vše níže **NOT RUN**.
Jen vlastní síť a vlastní AP.

- [ ] Spektrum: dlouhý stisk slabého AP → hláška „Připnuto do grafu“, AP je v grafu hned za
  připojeným i když je nejslabší; v legendě „připnuto“. Přepínač v detailu AP dělá totéž.
  Čtvrté připnutí ohlásí limit 3 a nic nevyřadí.
- [ ] Nový sken (ruční i pasivní): připnutí zůstává podle BSSID. Vypnout připnutý AP (nebo odejít
  z dosahu) a skenovat: legenda pásma ukáže „SSID · nenalezen v posledním skenu“. Zavření aplikace
  (odstranění z posledních) připnutí zruší.
- [ ] Připnutý AP mimo poslední sken: v kartě spektra „Odepnout“ ho odebere a uvolní místo pro další připnutí.
- [ ] „Seskupit podle SSID“ na domácí síti s více AP / pásmy (mesh): řádek skupiny ukazuje počet AP,
  pásma s kanály a nejsilnější RSSI; rozbalení ukáže jednotlivá AP. Skryté sítě zůstanou zvlášť.
  Filtr SSID a řazení platí, graf ukazuje dál vybrané pásmo.
- [ ] Export skenu: ikona v kartě Sítě → dialog s varováním o identifikátorech sítí → CSV do
  Stažených; soubor otevřít v tabulkovém procesoru (LibreOffice / Google Sheets): diakritika, SSID
  s čárkou nebo uvozovkami v jedné buňce, RSSI jako číslo. Totéž JSON. Zrušení výběru souboru nic
  nevytvoří a nehlásí chybu.
- [ ] Záznam obchůzky v Přehledu: Spustit, projít byt/dům (aspoň jeden roaming mezi AP), přidat
  2 značky (diakritika, 40 znaků je maximum), Zastavit: souhrn sedí (roamingy, nejslabší RSSI,
  ztracené pingy brány). Export CSV i JSON, kontrola časů (UTC) a značek.
  Odpojit bránu (nebo odejít z dosahu) na pár sekund: každý ztracený ping v souhrnu má v CSV
  vzorek s `gateway_lost=true` (timeout se zapíše do následujícího vzorku).
- [ ] Během záznamu přepnout na jinou záložku nebo aplikaci → záznam se zastaví s hláškou
  o odchodu z Přehledu; nic neběží na pozadí (žádná notifikace, žádná služba).
- [ ] Zdraví kanálů 2,4 GHz se SIM v síti (CZ): poznámka „Region CZ (EU): kanály 2,4 GHz 1–13“;
  výběr kanálu 14 ukáže „není povolen“. V režimu letadlo / bez SIM poznámka chybí. Doporučení
  kanálu se nemění.
- [ ] Rotace a tmavý režim: dialog exportu, dialog značky, karta záznamu a skupiny čitelné.

## 17. iperf3 na loopbacku a v emulátoru

1. **JVM a vlastní server.** Z kořene repa spusťte
   `./gradlew --no-daemon --dependency-verification strict :androidApp:testDebugUnitTest --tests '*Iperf3ClientTest'`.
   Běžný přenos testuje Python fixture na dynamickém portu 127.0.0.1.
   Upload i reverse trvají 3 s, mají dva streamy a limit 2 Mbit/s na stream. Test porovná souhrn
   uploadu s počtem bajtů a časem přijímače. Při Stop očekává fixture CLIENT_TERMINATE. Další testy
   pokrývají timeout, EOF, neplatný stav a neúplné údaje po SERVER_ERROR. JVM fixture zkontroluje
   CLIENT_TERMINATE při překročení limitu o jediný bajt během reverse i po TEST_END.
   Při uploadu se 100 kbit/s očekává celý blok do první sekundy a vrátí souhrn bez end_time,
   aby test ověřil přechod na klientské čítače. Testy rámování Python fixture lze spustit přímo
   příkazem `python3 -I tools/testsrv/test_iperf3_fixture.py`.
2. **Interop.** Na build-hostu ověřte `command -v iperf3`. Chybějící binárku zaznamenejte jako
   NOT RUN. Pokud je přítomná, zaznamenejte verzi a spusťte v samostatném terminálu
   `iperf3 -s -B 127.0.0.1 -p 55201`. Test ověří upload, Stop uprostřed uploadu a následný reverse. Poté zopakuje Stop uprostřed reverse
   bez limitu s 8 streamy a dokončí nový běh se stejnými 8 streamy. Spusťte
   `NETKIT_IPERF3_INTEROP_PORT=55201 ./gradlew --no-daemon --dependency-verification strict :androidApp:testDebugUnitTest --tests '*Iperf3ClientTest.installedServerInterop' --rerun-tasks`.
   Na konci ukončete vlastní testovací server. Porovnejte počty streamů, Mbit/s a retransmise s výstupem serveru.
3. **Emulátor.** Použijte vlastní AVD podle [toolchainu §6](toolchain.md), port 5556.
   V aplikaci vyberte Přehled → Rychlost → iperf3. Nastavte host `10.0.2.2`, port 55201,
   dva streamy, 10 s a limit 2 Mbit/s na stream. Na hostu spusťte
   `python3 -I tools/testsrv/iperf3_fixture.py --port 55201` a do 30 s stiskněte Spustit test.
   Ověřte graf s jednosekundovými vzorky, výsledek kolem 4 Mbit/s a jediný směr v historii.
   Fixture obsluhuje jeden běh. Pro reverse jej spusťte znovu a přepněte směr. V souhrnu reverse
   očekávejte tři syntetické retransmise. Uložte graf a souhrn, podle potřeby po posunu obrazovky,
   pomocí `adb -s emulator-5556 exec-out screencap -p` do dvou PNG v `artifacts/`.
4. **Potvrzení cíle bez síťové zátěže.** Zadejte dokumentační adresu `192.0.2.1`, stiskněte
   Spustit test a v dialogu s IP a portem zvolte Zrušit. Ověřte zastavený test a historii.
   Po novém otevření aplikace má formulář obsahovat poslední spuštěný server a port.

### Fyzický checklist iperf3 (správce, vlastní server)

- [ ] Spusťte měření postupně přes Wi-Fi, mobilní data a VPN pokrývající aplikaci. Na směrovači nebo serveru podle rozhraní, trasy či zdrojové adresy ověřte, že řídicí spojení i všechny datové streamy používají zvolenou síť.
- [ ] Porovnejte upload i reverse proti skutečnému `iperf3 -s` s údajem `receiver` z iperf3 CLI na stejné trase. Zachovejte směr, počet streamů, délku i limit a zapište obě rychlosti a verzi serveru.
- [ ] Během přenosu stiskněte Stop a spusťte další běh proti stejnému serveru. Ověřte dokončení nového běhu a jediný nový záznam v historii.
- [ ] Na vlastní Wi-Fi spusťte reverse s 8 streamy a prázdným limitem. Ověřte ukončení po zvolené době, výměnu výsledků bez timeoutu a hodnotu stahování v historii.
- [ ] Při výsledku ≥ 1 000 Mbit/s (rychlá Wi-Fi nebo LAN k vlastnímu serveru) ověřte, že dlaždice Latence/Stahování/Odesílání přejdou do sloupce bez oříznutí čísla. Při ~4 Mbit/s (limit 2 × 2 Mbit/s) zůstanou tři vedle sebe. Emulátor dá jen ~480 Mbit/s.
- [ ] LibreSpeed nebo NDT7 na rychlé lince: jakmile se hodnota stahování během fáze odesílání nevejde do řádku, karta přejde do sloupce a do konce běhu se nevrací do řádku (žádné poskakování). U iperf3 dlaždice během běhu ukazují „—“, takže tuto hysterezi neověří.

## 18. SSH produktivita — snippety, log, `-L`/`-D`, ProxyJump (zadání 41)

**Emulátor (izolované AVD `netkit-api35`, `emulator-5556`, loopback fixture):** fáze
`ssh-forward` (`-L` echo přes tunel, naslouchání jen 127.0.0.1 ověřené odmítnutím na
externím IPv4, obsazený port → stav *port obsazený*, SOCKS5 IPv4/doména/BIND/odmítnutý
cíl, uvolnění portů po zavření, ProxyJump s TOFU pro každý skok, změněný klíč cíle,
cyklus) a `ssh-snippet-log` (odeslání snippetu z panelu UI, log přes výsledek
`CREATE_DOCUMENT`, čistý text bez escape sekvencí). Spuštění:
`tools/m1_provision.py provision|run-all|cleanup` s `--phases ssh-forward,ssh-snippet-log`
(fixture: echo 18084, druhý SSH 22223, `direct-tcpip` jen na tyto porty). Výsledky a SHA APK:
interní report 45. Emulátor neověří skutečný systémový dialog
výběru souboru (nahrazen monitorem instrumentace), použití proxy jinou aplikací, reálný
jump host ani výkon logu na telefonu — to je níže.

Pouze správce na fyzickém telefonu, jen vlastní servery. Zapsat verzi/commit APK, jazyk,
výsledek a případný screenshot.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| SSH41-01 | Snippety: vytvořit globální snippet (s Enter) a snippet jen pro jeden profil (bez Enter); připojit oba profily. | Panel nad klávesami ukazuje globální + vlastní snippety daného profilu; klepnutí pošle text, Enter jen u zapnuté volby; IME ani Ctrl/Alt se nerozbijí. | NOT RUN |
| SSH41-02 | Uložit snippet s textem `snmp-server community …`. | Varování „Vypadá jako heslo“ s volbou Uložit přesto / Zrušit. | NOT RUN |
| SSH41-03 | Menu relace → Zaznamenávat do souboru → upozornění → vybrat soubor v systémovém dialogu (Stažené/NAS přes SAF); spustit pár příkazů, `ls --color`, progress (např. `wget`) a Zastavit záznam. | Soubor má hlavičku a patičku s časem, čistý text bez barev a `^[[`; progress bar jako poslední stav řádku. | NOT RUN |
| SSH41-04 | Log nechat běžet a ukončit relaci (`exit`); v jiném běhu cílový soubor během zápisu smazat. | Konec relace log uzavře s patičkou; chyba zápisu ukáže hlášku, relace běží dál. | NOT RUN |
| SSH41-05 | Profil s `-L 8080 → router:80` (vlastní router); připojit, Kopírovat 127.0.0.1:8080, otevřít v prohlížeči telefonu. | Webové rozhraní routeru přes tunel; po zavření relace adresa nefunguje. | NOT RUN |
| SSH41-06 | Stejný místní port ve dvou profilech, připojit oba. | Druhá relace ukáže *port obsazený*, shell funguje. | NOT RUN |
| SSH41-07 | Profil s `-D 1080`; v aplikaci se SOCKS5 proxy s přihlášením nastavit 127.0.0.1:1080, uživatele `netkit` a heslo zkopírované u relace. Zkusit i špatné heslo a aplikaci bez přihlášení. | Se správným heslem se stránky z vnitřní sítě načtou; špatné heslo nebo klient bez přihlášení je odmítnut. Nové spojení relace má nové heslo. | NOT RUN |
| SSH41-12 | Import souboru, který mění text existujícího snippetu. | Náhled ukáže před → po, Importovat je aktivní až po zaškrtnutí; snippet po importu nemá Enter. | NOT RUN |
| SSH41-08 | ProxyJump: profil bastion + vnitřní server s jump hostem = bastion; první připojení. | Dva dialogy otisku (nejdřív bastion, pak cíl s jeho endpointem); dialog hesla jmenuje skok; shell cíle funguje. | NOT RUN |
| SSH41-09 | Ve vlastní síti změnit klíč vnitřního serveru (nebo zapomenout jen bastion) a připojit znovu. | Změněný klíč cíle → tvrdé varování, žádné přihlášení k cíli; zapomenutý bastion → nové TOFU jen pro bastion. | NOT RUN |
| SSH41-10 | Export profilů se snippety a jump hostem, import do čisté testovací instalace; import PC skriptem s `ProxyJump bastion`. | Jump odkaz i snippety obnoveny; `ProxyJump a,b` nebo `user@host` v PC configu je „Přeskočené (ProxyJump…)“. | NOT RUN |
| SSH41-11 | CS i EN, velké písmo: editor profilu (jump, -L, -D), karta Snippety, stav forwardů, dialog logu. | Vše čitelné, akce dostupné, nic za klávesnicí. | NOT RUN |

## 19. Zadání 53 — detail mobilní buňky: fyzický checklist (2026-12-01)

Emulátorová evidence (syntetická LTE buňka, CS/EN, bez oprávnění) je v reportu 58. Vše níže **NOT RUN**.
Testovací telefon, dual SIM; data, která detail ukáže (ID buňky, TAC), nikam nefotit ani nesdílet mimo test.

- [ ] M53-1 Bez polohy nebo bez oprávnění k telefonu: rozbalit „Detail buňky“ → vysvětlení a tlačítka
  „Povolit polohu“ / „Povolit telefon“; systémové dialogy se otevřou až po klepnutí. Po povolení
  a návratu do aplikace se detail načte sám. Po trvalém odmítnutí tlačítko „Nastavení aplikace“.
- [ ] M53-2 LTE (SIM 1): obsluhující buňka „LTE · Bx · frekvence“ se štítkem Hlavní; EARFCN, PCI, ECI
  s rozpadem eNB, TAC, šířka kanálu, TA (při datech), RSRP/RSRQ/SINR. Porovnat s jinou aplikací
  (např. NetMonster / Network Cell Info) nebo servisním menu `*#*#4636#*#*`: pásmo a EARFCN sedí,
  RSRP v rozmezí ±3 dB.
- [ ] M53-3 5G NSA: hlavní LTE kotva + sekundární „5G NR · n78 …“ (je-li modem hlásí jako
  `SECONDARY_SERVING`); jinak NR v sousedních buňkách. Zapsat, co HyperOS reálně vydá (PCI, NR-ARFCN,
  NCI často chybí v NSA).
- [ ] M53-4 5G SA (pokud operátor nabízí): hlavní „5G NR · n…“ s NR-ARFCN, PCI, NCI, TAC, SS-RSRP/RSRQ/SINR;
  TA jen na Androidu 14+ při aktivních datech. Pásmo „(odhad)“ jen bez `getBands`.
- [ ] M53-5 Sousední buňky: seřazené od nejsilnější, nejvýš 16, bez duplicit; při chůzi se pořadí mění.
- [ ] M53-6 Druhá SIM (bez dat): vlastní „Detail buňky“ s jejími buňkami (ne kopie SIM 1).
- [ ] M53-7 Obnova a zátěž: detail se mění nejvýš jednou za ~5 s; po sbalení, přechodu na jinou záložku
  nebo do pozadí se dotazy zastaví (logcat bez chyb, žádné zahřívání). Rychlé sbalení/rozbalení
  nevyvolá častější dotazy.
- [ ] M53-8 Vypnutá služba polohy (oprávnění zůstává): text „Systém nevrátil žádné buňky…“, nic nespadne.
- [ ] M53-9 Jen lokálně: po zavření a novém otevření aplikace je detail sbalený bez starých hodnot;
  export / sdílení / diagnostický report (zadání 47) cell ID, TAC ani PCI neobsahují.
- [ ] M53-10 Režim letadlo a hlavní mobilní karta (bez Wi-Fi): detail pod měřidlem i u druhé SIM; v letadle
  se řádek „Detail buňky“ neukáže. Rotace a tmavý režim čitelné, TalkBack přečte „Detail buňky, Sbaleno/Rozbaleno“.

### SINR v detailu buňky (zadání 54)

Testovací telefon, dual SIM. Výsledek zapíše správce pro každou SIM zvlášť, pouze v dB. Ověří se až na vydaném APK 2.1.0 (rozhodnutí správce 2026-12-02), samostatný testovací build se neinstaluje.

- [ ] M54-1 **NOT RUN** — Na LTE postupně vybrat každou SIM pro mobilní data. U téže SIM ve stejnou chvíli porovnat SINR hlavní LTE buňky s dlaždicí SINR v Přehledu. Tolerance ±2 dB.
- [ ] M54-2 **NOT RUN** — V 5G NSA ověřit SINR hlavní LTE kotvy i sekundární NR nohy, pokud ji modem v detailu ukáže. Zapsat obě hodnoty nebo chybějící nohu.
- [ ] M54-3 **NOT RUN** — Když modem SINR nehlásí ani v Přehledu, ověřit pomlčku také v detailu téže SIM a zapsat výsledek.

## 20. LAN rozšíření a SecureOn — fyzický checklist (zadání 39)

Pouze správce na fyzickém telefonu (testovací telefon) ve **vlastní** síti a na vlastních zařízeních.
Zapsat verzi/commit APK, jazyk, síť (IPv4/IPv6 od ISP, router) a výsledek. Emulátor neumí
skutečný DHCP server ani IPv6 od routeru, reálnou SNMP/NTP/DNS infrastrukturu ani SecureOn kartu.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| L39-01 | Zařízení v síti na /24 s desítkami hostů: rychle posouvat během hledání a po něm. | Plynulý posun; řádek pod prstem neposkakuje, když hledání doplňuje hosty nad ním; detail se otevře na klepnutí. | NOT RUN |
| L39-02 | Rozbalit „Info o síti“ na domácí Wi-Fi (Android 15). | IPv4/prefix, brána, DNS, doména (pokud ji DHCP dává), DHCP server = router, MTU (číslo nebo „neznámé“), IPv6 adresy podle rozsahu, pokud síť IPv6 má. Porovnat s routerem (Winbox, DHCP lease). | NOT RUN |
| L39-03 | Na IPv6 síti: Nástroje → Ping na link-local routeru (`fe80::…%wlan0` z Winboxu) a na globální adresu routeru. | Link-local bez potvrzení, odpovědi; globální adresa v prefixu Wi-Fi bez důvodu „mimo Wi-Fi“ (jen „neprivátní“). | NOT RUN |
| L39-04 | Kontrola portů na IPv6 adresu routeru (22, 80, 443, 8291). | Otevřené porty jako u IPv4; s cizí zónou (`%rmnet0`) chybová hláška, žádný pád. | NOT RUN |
| L39-05 | DNS nástroj na jméno s A i AAAA (vlastní doména nebo router). | Řádky `A` i `AAAA`; na síti bez IPv6 se AAAA i tak zobrazí. Traceroute na IPv6 → hláška „jen IPv4“. | NOT RUN |
| L39-06 | Detail routeru (MikroTik se zapnutým SNMP v2c, vlastní komunita): Identifikovat služby s komunitou. | sysName a sysDescr (RouterOS); NTP stratum/ref, pokud router běží jako NTP server; DNS verze nebo „neuvádí“. Pole komunity je maskované. | NOT RUN |
| L39-07 | Totéž se špatnou komunitou a s prázdným polem. | Špatná → „neodpovídá“ po ≈ 3 s; prázdná → „přeskočeno (bez komunity)“. Po zavření a otevření detailu je pole prázdné (komunita se neukládá). | NOT RUN |
| L39-08 | Identifikovat služby u hosta, který není DNS server a nemá TCP 53. | DNS „přeskočeno …“; žádný dotaz na port 53 (volitelně ověřit Torch na routeru). | NOT RUN |
| L39-09 | WoL zařízení s kartou se SecureOn (pokud je k dispozici): nastavit heslo, probudit z aplikace i z widgetu na ploše. | Karta se probudí; s chybným heslem ne. Bez karty aspoň ověřit sniffrem, že paket má 108 B. | NOT RUN |
| L39-10 | Export WoL JSON i Webb CSV se zařízením se SecureOn; otevřít soubory. | Heslo v souboru není (ani hex); úprava zařízení heslo neukáže, jen „uložené“; odebrání funguje. | NOT RUN |

## 21. Widget stavu sítě — fyzický checklist (zadání 37)

Emulátorová evidence je v reportu 41. Na telefonu (HyperOS launcher, testovací telefon) vše **NOT RUN**:

- [ ] Přidání widgetu „Stav sítě“ otevře nastavení (SSID a veřejná IP vypnuté); bez měření ukáže
      „Zatím bez měření / Otevři NetKit pro měření“. Velikost 2×1 i po roztažení na 4×2 čitelná, nic se neořezává.
- [ ] Otevřít Přehled na domácí Wi-Fi, po ≥ 30 s odejít: widget ukáže RSSI, kanál, pásmo, link,
      bránu a „Signál před mm:ss“; stáří na ploše běží samo (bez otevření aplikace).
- [ ] Zabít aplikaci (odstranit z posledních / HyperOS „vyčistit“), pak klepnout na ikonu obnovení:
      do pár sekund nové RSSI a „Obnoveno před 00:0x“, SSID se nezmění; v liště **nesvítí** indikátor polohy
      a Nastavení → Soukromí → Správce oprávnění / historie polohy NetKit neukazuje přístup v tu chvíli.
- [ ] Klepnutí na tělo widgetu otevře Přehled.
- [ ] Doběhnutý speedtest se do widgetu (4×2) propíše s časem.
- [ ] Volba SSID: zapnout v nastavení widgetu (dlouhý stisk → nastavení, pokud HyperOS rekonfiguraci
      nabízí), otevřít Přehled → SSID v hlavičce. Pak v systému odebrat NetKitu polohu → při
      nejbližším obnovení/otevření SSID zmizí a nevrátí se ani po návratu do Přehledu bez polohy.
      Vypnutí volby SSID smaže hned.
- [ ] Volba veřejné IP: zobrazí poslední IP z Přehledu; vypnutí zjišťování v Přehledu ji z widgetu smaže.
- [ ] Restart telefonu: widget po startu ukáže poslední snímek (stáří od měření, ne od restartu);
      bez otevření aplikace se nic neměří. Po 24 h bez měření šedý stav „Otevři NetKit pro měření“
      (při nejbližším překreslení, např. klepnutím na obnovení).
- [ ] Tmavý režim: texty i stáří čitelné. Jazyk widgetu odpovídá jazyku aplikace (emulátor:
      systém EN, aplikace CS — widget kreslený launcherem byl anglicky, viz report 41).
## 22. Systém a nastavení — jazyk, zpět, Nastavení, displej (zadání 46)

Emulátor (fáze `system-settings`, CS i EN, `tools/run_m1_checks.py --phase system-settings
--language cs|en`): zpět ze záložek na Přehled, z formuláře WoL, editoru SSH, O aplikaci a licencí,
Nastavení a odchod z Přehledu; Nastavení — motiv (pixel pozadí + soubor), displej během měření,
online dotazy, zapomenutí souhlasů LAN a NDT7, mazání historií a cíle iperf3 proti skutečným
úložištím, karta aktualizací, odkaz z O aplikaci, přepnutí jazyka z UI (aktivita se znovu vytvoří);
`KeepScreenOn` pod produkčním `SettingsHost` (příznak view i `KEEP_SCREEN_ON` okna v `dumpsys`).
Emulátor neověří systémové gesto zpět s animací (test posílá klávesu Zpět), skutečné zhasnutí
displeje po časovém limitu ani systémovou stránku jazyka aplikace na HyperOS. Emulátor
našel a po opravě ověřil češtinu znovu vytvořené aktivity při jazyku aplikace `cs` na systému `en_US`
(generované `values-cs`, `docs/funkce/nastaveni.md`). Výsledky
a SHA APK: interní report 51.

Pouze správce na fyzickém telefonu (testovací telefon). Zapsat verzi/commit APK, jazyk systému, výsledek.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| SYS46-01 | Přehled → ⋯ → Nastavení → Jazyk: English; pak Čeština; pak Systém. | Aplikace se přepne hned (krátké znovuvytvoření), Nastavení zůstane otevřené; „Systém“ vrátí jazyk telefonu. | NOT RUN |
| SYS46-02 | Systémové Nastavení → Aplikace → NetKit → Jazyk (nebo tlačítko „Systémové nastavení jazyka“). | NetKit nabízí jen Čeština a English; volba se projeví v aplikaci a v segmentu jazyka v Nastavení. | NOT RUN |
| SYS46-03 | Gesto zpět (tah od okraje) na záložkách Spektrum, Zařízení, SSH, WoL. | Náhled animace zpět, přepne na Přehled; aplikace se nezavře. Na Přehledu gesto ukáže animaci „domů“ a aplikace odejde. | NOT RUN |
| SYS46-04 | Gesto zpět ve formuláři WoL (i s otevřenou klávesnicí), v editoru SSH, v detailu zařízení LAN, v O aplikaci → licence, v Nastavení, v připojeném terminálu SSH. | Vždy zavře jen danou podobrazovku/klávesnici (terminál se zeptá na zavření relace), teprve další zpět jde na Přehled. | NOT RUN |
| SYS46-05 | Nastavení → Motiv: Tmavý, Světlý, Systém; přepnout systémový tmavý režim. | Barvy celé aplikace i ikony stavové a navigační lišty odpovídají volbě; „Systém“ sleduje telefon. Po restartu aplikace zůstane volba bez probliknutí. | NOT RUN |
| SYS46-06 | Displej zapnutý během měření = zapnuto; systémový limit zhasnutí 15 s; spustit rychlostní test (LibreSpeed) a iperf3 na vlastní server, ping s počtem 60, průběžný TCP ping, delší traceroute a kontrolu portů ve vlastní síti, záznam obchůzky, připojený terminál bez psaní. | Displej po celou dobu běhu nezhasne; po skončení/zastavení zhasne podle limitu. | NOT RUN |
| SYS46-07 | Totéž s vypnutou volbou. | Displej zhasne po 15 s a běžící měření skončí (aplikace na pozadí neměří). | NOT RUN |
| SYS46-08 | Nastavení → Automatické hledání v LAN → Zapomenout; otevřít Zařízení ve vlastní Wi-Fi. | Dotaz „Je to vaše síť?“ se zobrazí znovu. | NOT RUN |
| SYS46-09 | Zobrazit znovu u M-Lab (NDT7), pak test NDT7. | Před testem se znovu zobrazí upozornění M-Lab. | NOT RUN |
| SYS46-10 | Smazat historii rychlosti a historii iperf3, zapomenout server iperf3. | Potvrzení s počtem záznamů; v Rychlosti zmizí jen odpovídající záznamy; formulář iperf3 je prázdný. | NOT RUN |
| SYS46-11 | Online dotazy vypnout v Nastavení, vrátit na Přehled. | Karta cesty neukazuje veřejnou IP ani poskytovatele; zapnutí v Nastavení i na kartě je jedna volba. | NOT RUN |
| SYS46-12 | O aplikaci → Aktualizace → Nastavení; Zkontrolovat teď. | Karta aktualizací je v Nastavení a funguje jako dřív. | NOT RUN |
| SYS46-13 | CS i EN, velké písmo (systém 130 %): celé Nastavení. | Segmenty čitelné, texty se nezalamují do nečitelna, tlačítka dostupná. | NOT RUN |
| SYS46-14 | Systémový jazyk telefonu English (jen angličtina); v NetKitu Nastavení → Jazyk: Čeština; pak otočit telefon, odejít na plochu a vrátit se, zavřít NetKit zpět z Přehledu a otevřít znovu. | Celá aplikace zůstane česky ve všech krocích (žádné anglické texty po znovuvytvoření obrazovky). | NOT RUN |
| SYS46-15 | Systémové jazyky Čeština + English (dva jazyky v seznamu), v NetKitu Jazyk: Systém. | NetKit je česky (dřív hrozilo, že druhý jazyk seznamu přebije češtinu). | NOT RUN |
| SYS46-16 | Uložit dva cíle v Nástrojích, jeden označit jako oblíbený. V Nastavení u řádku Historie cílů nástrojů zvolit Smazat, poprvé zrušit a podruhé potvrdit. | Po zrušení oba cíle zůstanou v historii. Po potvrzení je počet nula a oblíbený cíl zůstane i po opětovném otevření Nástrojů. | NOT RUN |
| SYS46-17 | Umístit oba widgety, připojit relaci s názvem shodným s hostem a přepnout jazyk CS ↔ EN při běžící relaci. | Texty widgetů, název a popis kanálu i běžící oznámení včetně akce mají nový jazyk. Místo adresy se zobrazí „Relace 1“ / „Session 1“. | NOT RUN |
## 23. SSH na pozadí a SFTP (zadání 42) a opravy kódu 41

**Emulátor (izolované AVD `netkit-api35`, `emulator-5556`, loopback fixture):**

- `ssh-background` — `POST_NOTIFICATIONS` udělené runnerem (`m1_provision.py` předem smaže
  příznaky user-set/user-fixed): služba `SshSessionService` na popředí, oznámení `VISIBILITY_PRIVATE`
  s veřejnou verzí bez hostu/uživatele/názvu, aplikace na pozadí 3× déle než zkrácený limit (hook
  3 s místo 5 min), relace žije a odpoví na `netkit-check`, „Odpojit vše“ z lišty (záloha:
  `PendingIntent` akce) ukončí relace, službu i oznámení.
- `ssh-background-denied` — oprávnění odebrané: dotaz se objeví při prvním připojení, test ho
  odmítne; varování o limitu, žádná služba, po zkráceném limitu na pozadí se relace zavře.
- `ssh-sftp` — `SftpClient` nad skutečnou relací JSch proti SFTP sandboxu fixture (realpath,
  `..` normalizace serverem, symlink ven odmítnut, stažení se SHA-256, zrušení, nahrání a zpět,
  existující cíl nedotčen, zrušené nahrání uklidí dočasný soubor, publish bez přepsání, přejmenování,
  složky, mazání přesné položky včetně `star*.txt`), pak prohlížeč v UI (výpis, odkaz na složku,
  nahoru, stažení přes výsledek `CREATE_DOCUMENT`, smazání s potvrzením) se screenshoty.
- `ssh-forwards-panel` — oprava 41: profil s 8× `-L` a `-D`, s otevřenou klávesnicí má terminál
  výšku a nekryje ho IME; rozbalení detailů tunelů zavře klávesnici, detaily mají max. 120 dp a vlastní scroll a psaní je znovu sbalí.

Spuštění: `tools/m1_provision.py provision|run-all|cleanup` s
`--phases ssh-background,ssh-background-denied,ssh-sftp,ssh-forwards-panel`. Výsledky a SHA APK:
interní report 46. Emulátor neověří chování výrobce (HyperOS omezování služeb),
skutečný systémový výběr souboru, OpenSSH server s reálným souborovým systémem ani velké přenosy.

Pouze správce na fyzickém telefonu (testovací telefon), jen vlastní servery. Zapsat verzi/commit APK,
jazyk, výsledek a případný screenshot.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| SSH42-01 | Čistá instalace, první připojení k vlastnímu serveru. | Po potvrzení připojení systémový dotaz na oznámení (jen jednou). | NOT RUN |
| SSH42-02 | Povolit oznámení; připojit 2 relace; zamknout telefon, podívat se na zamčenou obrazovku. | Oznámení „2 aktivní relace terminálu“; na zamčené obrazovce jen „NetKit: relace terminálu běží“, žádný host/IP/uživatel. | NOT RUN |
| SSH42-03 | Relace otevřená, aplikace na pozadí **≥ 15 min** (displej zhasnutý, telefon na baterii, bez nabíječky); pak zpět. | Relace stále připojená, příkaz projde. Zapsat, zda HyperOS službu neukončil (případně nastavení baterie „Bez omezení“). | NOT RUN |
| SSH42-04 | V oznámení klepnout na text; jindy na „Odpojit vše“. | Text otevře záložku SSH (nic nespustí); „Odpojit vše“ zavře relace a oznámení zmizí. | NOT RUN |
| SSH42-05 | Zamítnout oznámení (nastavení aplikace), připojit, aplikace na pozadí > 5 min. | Nad terminálem varování o 5min limitu s tlačítkem do nastavení; po 5 min na pozadí relace zavřená. | NOT RUN |
| SSH42-06 | Zavřít aplikaci z přehledu posledních s otevřenou relací. | Relace i oznámení skončí (známé omezení). | NOT RUN |
| SSH42-07 | SFTP na vlastní server (OpenSSH): menu relace → Soubory; procházet, symlink na složku, o úroveň výš až do `/`. | Cesta se mění podle serveru, odkazy označené, `/` je konec. | NOT RUN |
| SSH42-08 | Stáhnout soubor ~100 MB do Stažené a na NAS přes SAF; během stahování přepnout do jiné aplikace. | Průběh, dokončení i na pozadí, kontrolní součet souhlasí (`sha256sum` na serveru vs. telefon). | NOT RUN |
| SSH42-09 | Nahrát soubor; nahrát znovu stejný název; nahrávání zrušit uprostřed. | 1. projde; 2. „Položka s tímto názvem už existuje“, původní soubor beze změny; 3. na serveru nezůstane `.netkit-upload-*.part` ani částečný soubor. | NOT RUN |
| SSH42-10 | Přejmenovat soubor na existující název; vytvořit složku, smazat neprázdnou a prázdnou složku. | Přejmenování odmítnuto bez přepsání; neprázdná složka chyba, prázdná smazána (vždy s potvrzením). | NOT RUN |
| SSH42-11 | SFTP na MikroTik RouterOS (vlastní) a případně vlastní NAS. | Výpis a stažení fungují; pokud server nenabízí hardlink a nabízí posix-rename, nahrání hlásí „nepodporováno“ (zapsat, který server). | NOT RUN |
| SSH42-12 | CS i EN, velké písmo: prohlížeč, dialogy, oznámení. | Čitelné, nic za klávesnicí. | NOT RUN |
| SSH41-13 | Oprava 41: profil s 8× `-L` a `-D`, připojit, otevřít klávesnici. | Nad terminálem jen řádek „9 tunelů“; terminál viditelný; rozbalení ukáže detaily ve scrollovatelném panelu; varování „SOCKS bez přihlášení“ viditelné i sbalené. | NOT RUN |
| SSH41-14 | Oprava 41: log relace do cloudového poskytovatele (např. Disk Google) bez sítě. | Do ~15 s hláška o chybě zápisu, nový log lze spustit. | NOT RUN |
## 24. Terminál xterm-256color (zadání 43)

**Automaticky (JVM, `commonTest`):** `TerminalXtermTest` — SGR 16/256/truecolor (i `38:2::r:g:b`),
atributy, alternativní obrazovka `?47`/`?1047`/`?1049` s obnovou kurzoru a atributů, DECSTBM
a DECOM, IL/DL/ICH/DCH/ECH, široké a kombinující znaky, resize, DEC Special Graphics, titulek
OSC 0/2, bracketed paste, limit sekvence 256 znaků, fuzz (náhodné znaky, osamocené surrogate,
změny velikosti) a propustnost 10 MB (řádek `TERMINAL_THROUGHPUT` ve výstupu testu).

**Emulátor:** fáze `ssh-xterm` (`tools/m1_provision.py run-all --phases ssh-xterm`): skutečná
relace přes UI a JSch proti loopback fixture; příkazy fixture `netkit-xterm-colors`,
`netkit-xterm-alt` a `netkit-xterm-main` posílají předpřipravené bajty (ekvivalent `printf`,
fixture nic nespouští). Ověří se snímek bufferu buňku po buňce (256 pozadí, truecolor, atributy),
alternativní obrazovka s titulkem, čárovou grafikou, scroll regionem a širokými znaky, titulek
v hlavičce a návrat primární obrazovky; snímky `ssh-xterm-colors.png`, `ssh-xterm-alt.png`,
`ssh-xterm-main.png`. Emulátor neověří skutečné aplikace (`vim`, `htop`, `mc`, `tmux`), čitelnost
na displeji telefonu ani výkon dlouhého výpisu na telefonu — to je níže.

Pouze správce na fyzickém telefonu, jen vlastní servery. Zapsat verzi APK, jazyk,
výsledek a případný screenshot.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| SSH43-01 | Na vlastním serveru `echo $TERM`, `tput colors`; skript s `printf '\e[48;5;%dm  ' {0..255}` a řádkem truecolor (`printf '\e[38;2;255;100;0mTRUE\e[0m'`). | `xterm-256color`, `256`; mřížka 256 barev bez posunu, truecolor oranžová. | NOT RUN |
| SSH43-02 | `vim` (syntax on, `:split`, `:q`), `less` dlouhého souboru, `man ls`. | Celoobrazovkový režim bez zbytků; po ukončení se vrátí původní výpis a prompt; PgUp/PgDn a šipky fungují. | NOT RUN |
| SSH43-03 | `htop` a `mc` (F1–F12 z lišty Další klávesy, rámečky). | Rámečky jsou souvislé čáry (ne písmena `q`/`x`), barvy sedí, F-klávesy reagují. | NOT RUN |
| SSH43-04 | `tmux` se dvěma panely pod sebou, v jednom `top`, ve druhém psát; `printf '\e]2;test-titulek\a'`. | Panely se nepřepisují (scroll region); titulek je v hlavičce terminálu za názvem profilu v uvozovkách. | NOT RUN |
| SSH43-05 | `echo $'čeština 中文 😀 é'`, ve `vim` vložit široké znaky a mazat je. | Široké znaky zabírají dvě buňky, kurzor a mazání nesedí mimo; diakritika se neztratí. | NOT RUN |
| SSH43-06 | V běžícím `vim`/`htop` otočit telefon a otevřít/zavřít klávesnici. | Obsah se překreslí na nový rozměr (window-change), nic nezamrzne. | NOT RUN |
| SSH43-07 | V bash 5+ (bracketed paste zapnutý) vložit přes menu Vložit `echo a; echo b` a odeslat záložním polem. | Text se objeví na řádku a nespustí se do stisku Enter; víceřádkový text se dál potvrzuje a nové řádky se nahradí mezerou. | NOT RUN |
| SSH43-08 | Velikost písma (menu ⋮ menší/větší) v `htop`. | Mřížka (sloupce × řádky v hlavičce) se přepočítá a `htop` se překreslí. | NOT RUN |
| SSH43-09 | `seq 1 2000000` nebo `cat` souboru ~10 MB; během výpisu posouvat a Ctrl+C. | Aplikace reaguje, Ctrl+C výpis zastaví, historie nejvýše 5000 řádků. | NOT RUN |
| SSH43-10 | Světlý i tmavý režim aplikace, CS i EN. | Terminál zůstává tmavý a čitelný (paleta s kontrastem), lišta kláves čitelná. | NOT RUN |

## 25. Telnet a USB-OTG — fyzický checklist (zadání 44)

JVM test `TelnetConsoleWireTest.loopbackFixture` spouští stdlib fixture na 127.0.0.1 s efemérním portem.
Stejnou výměnu lze v sandboxu pustit přes roury testem `pipeFixture`. `UsbConsoleWireTest` používá falešný
port. Elektrické chování převodníků a systémový dialog USB patří na telefon.

| Kontrola na vlastním zařízení | Očekávaný výsledek | Stav |
|---|---|---|
| Telnet, dvě uložené konfigurace, reconnect, následná změna hostu/portu | Varování se potlačí jen pro potvrzený profil na původním cíli. Heslo zadat až při výzvě protistrany. | NOT RUN |
| USB OTG, postupně FTDI / CP210x / CH34x / PL2303 / CDC-ACM, také víceportový adaptér | Správný port, zamítnutí oprávnění zavře pokus, nové připojení s povolením umožní číst i psát. | NOT RUN |
| Oba presety na odpovídající konzoli, parita, stop bity, RTS/CTS na podporovaném a nepodporovaném adaptéru | Čitelný obousměrný přenos, nepodporovaná konfigurace otevření odmítne. | NOT RUN |
| BREAK na izolované testovací lince s analyzátorem nebo druhým adaptérem | Viditelný přibližně 250ms impuls, linka se uvolní a opět přenáší data. | NOT RUN |
| Vytáhnout kabel během čtení i zápisu a opět připojit | Relace skončí čistě jako konec spojení (EOF), bez chybového banneru „Chyba USB“ — i při psaní (oprava P3 při integraci 2.0); záložka zachová výstup. Nový pokus znovu vybírá zařízení. | NOT RUN |
| Souvislý výpis ze zařízení při 115200 Bd a 921600 Bd, postupně FTDI a CP210x (např. `show running-config` / `export verbose` / `dmesg` ≥ 100 kB, nebo generátor znaků na druhém adaptéru) | Výpis je úplný a bez ztracených či zdvojených znaků (porovnat se zdrojem, např. kontrolním součtem); riziko ztráty dat u `bulkTransfer` s časovým limitem. | NOT RUN |
| Souběžně SSH, Telnet, USB; přepnout na pozadí s povoleným a zamítnutým oznámením | Společný počet relací, „Odpojit vše“ zavře všechny transporty. Bez služby se uplatní limit 5 minut. | NOT RUN |
## 26. TalkBack při měření — fyzický checklist (zadání 49)

Všechny fyzické kroky pro testovací telefon mají stav **NOT RUN**. Vyzkoušet s TalkBack v CS i EN,
ve světlém i tmavém motivu a se zvětšeným písmem. Síťové testy směřovat na vlastní zařízení.

- [ ] V Přehledu a v Nástrojích přejít gestem po nadpisech mezi pojmenovanými kartami. Ověřit, že gesto přeskočí datové řádky DNS, Web/TLS a RDAP. Akci v záhlaví zaměřit a aktivovat samostatně.
- [ ] Spustit konečný ping, traceroute, DNS a sken portů. Počkat na dokončení i při čtení výsledků níže v seznamu. Porovnat oznámené počty a průměr s obrazovkou. Zkusit také ping bez odpovědi a zrušený běh.
- [ ] Ve skenu zařízení porovnat oznámený počet s počtem ve štítku, včetně telefonu a ponechaných starších položek. Vyzkoušet ping a sken portů v detailu zařízení. Zaměřit chybový banner.
- [ ] U rychlostního testu a iperf3 (běžný i reverzní směr) ověřit, že se ozve dokončení s hodnotou každého měřeného směru. Zkontrolovat nulu a chybějící směr, pokud nastanou.
- [ ] Zaměřit graf signálu, rychlosti a spektra. Posunout okno rozbaleného grafu a porovnat jeho krajní hodnoty. U spektra porovnat nejsilnější AP v pásmu při připnutí slabší sítě.
- [ ] Zkontrolovat přepínače, sousední kanály v pásu zdraví a tlačítka rozbaleného grafu. V pásmu 2,4 GHz vybrat sousední kanál gestem TalkBack a dvojklepem. Po vypnutí TalkBack vyzkoušet výběr tažením v celém pásu bez posunu. U širšího pásma, které přesahuje displej, vybrat kanál i po vodorovném posunu. Zkontrolovat čitelnost popisků os.

Emulátorová fáze `accessibility` přepíná jazyk pouze uvnitř testovací kompozice. Ověřuje uzly
Compose ve stromu přístupnosti Androidu. Runner stáhne 12 PNG (šest scén v každém jazyce)
do adresáře zadaného přes `--output-dir`. Poslech skutečného hlasového výstupu patří k fyzickému checklistu.

## 27. Adaptivní navigace a Wi-Fi 7 MLO (zadání 52)

Fáze `landscape-mlo` vyžaduje izolovaný emulátor API 35 s běžící M1 SSH fixture a oběma debug APK odpovídajícími ověřovanému commitu. Na build-hostu pod stávajícím zámkem `/tmp/netkit-emu.lock` ji spusť pro každý jazyk s vlastním run ID a cílovým adresářem. Ověřené snímky se z privátního úložiště aplikace kopírují do `--output-dir`.

```bash
(
set -e
for lang in cs en; do
    run_id=$(python3 -I -c 'import uuid; print(uuid.uuid4().hex)')
    python3 -I tools/run_m1_checks.py --adb "$ANDROID_HOME/platform-tools/adb" --serial emulator-5556 \
        --phase landscape-mlo --language "$lang" --run-id "$run_id" --git-sha "$(git rev-parse HEAD)" \
        --output-dir "artifacts/landscape-mlo/$lang-$run_id"
done
)
```

Na emulátoru zkontroluj 13 PNG pro každý jazyk. Portrét telefonu má spodní navigaci. Telefon na šířku i tablet mají postranní navigaci a dostupných všech pět cílů. Snímek terminálu používá připojenou SSH fixture. MLO snímek vykresluje produkční kartu se dvěma syntetickými linkami. Fáze obnovuje původní přepis rozlišení, zámek otáčení a jazyk aplikace.

**Fyzický checklist pro správce (testovací telefon)**

- [ ] Otočit telefon ve všech pěti cílech v CS a EN. Zkontrolovat zachování výběru, čitelnost popisků a dostupnost poslední položky postranní navigace.
- [ ] Během SSH relace otočit telefon, otevřít a zavřít IME, porovnat `stty size` na vlastním hostu s rozměry v titulku. Přes nabídku zobrazit klávesy a přejít na Profily. Připojení musí zůstat použitelné.
- [ ] Na vlastním MLO AP porovnat s řadičem ID linek, pásma, kanály a jejich stav. Zkontrolovat RSSI po jednotlivých linkách a šířku proti čerstvému výsledku skenu. Při chybějícím výsledku má být u šířky pomlčka.
- [ ] Odebrat přesnou polohu, potom samostatně vypnout systémovou polohu. Po návratu do Přehledu musí zmizet AP MLD i šířka. Po obnovení ověřit návrat dostupných údajů.
- [ ] Přepnout na AP bez MLO a odpojit Wi-Fi. Karta předchozího spojení musí zmizet. Zapsat model AP, verzi Androidu a rozdíly proti řadiči.

## 28. Sdílení výsledků — fyzický checklist (zadání 47)

Emulátorová evidence (fáze `share-results`) je v reportu 52. Na telefonu (testovací telefon) vše **NOT RUN**:

- [ ] Přehled → ⋮ → Diagnostický report: přepínače SSID/BSSID/veřejná IP vypnuté; náhled bez SSID,
      BSSID, veřejné IP a bez globální IPv6 telefonu (domácí síť s IPv6 od ISP). Zapnutí „Zahrnout
      veřejnou IP“ je doplní.
- [ ] Sdílet → např. Gmail/Telegram: dorazí stejný text jako v náhledu; Uložit → soubor `.txt` i `.json`
      ve Stažených (HyperOS výběr souborů), obsah sedí.
- [ ] Na mobilních datech (Wi-Fi vypnutá): report bez sekce Wi-Fi a bez brány; s VPN nad Wi-Fi se
      IPv4 aktivní sítě nebere z Wi-Fi.
- [ ] Report neobsahuje nic z „Detailu buňky“ (ECI/TAC/PCI/EARFCN), ani když je detail rozbalený.
- [ ] Dlouhý stisk IPv4, Brány, DNS, BSSID, uzlu veřejné IP a AP (kanál): HyperOS ukáže potvrzení
      schránky; u BSSID a veřejné IP náhled skrytý (tečky); vložení do jiné aplikace funguje.
- [ ] Zařízení → ikona stažení → varování → CSV/JSON/TXT do Stažených; CSV otevřít v tabulce (žádný vzorec).
- [ ] Rychlost: po doběhnutém LibreSpeed/NDT7 i iperf3 „Sdílet výsledek“ → SSID výchozí vypnuté,
      zapnutí přidá řádek SSID; text dorazí do zvolené aplikace.
- [ ] CS i EN (jazyk aplikace): texty dialogů a popisky reportu přeložené.

## 29. Cíle nástrojů, TCP ping, MAC → výrobce — fyzický checklist (zadání 48)

Pouze správce na fyzickém telefonu (testovací telefon) ve **vlastní** síti a na vlastních zařízeních.
Emulátor (fáze `tools-targets`) ověřil UI v CS/EN, TCP ping na loopback a tabulku MAC se
syntetickými daty; neověřil reálnou Wi-Fi, mobilní data ani skutečné výpisy prvků.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| T48-01 | Ping na bránu, pak Traceroute, Porty a TCP ping: otevřít ikonu hodin u pole cíle. | Brána je v „Naposledy použité“ ve všech čtyřech; Web/TLS ji nenabízí, RDAP jen veřejné IP/ASN. | NOT RUN |
| T48-02 | Přidat bránu k oblíbeným s popiskem, zavřít a znovu spustit aplikaci. | Oblíbená s popiskem zůstává nahoře; „Vymazat historii“ smaže jen naposledy použité. | NOT RUN |
| T48-03 | Web/TLS na URL s `?token=…`, pak otevřít historii. | V historii je URL bez query; po výslovném přidání k oblíbeným zůstane celá URL. | NOT RUN |
| T48-04 | TCP ping na router port 8291 (Winbox) a 443 na veřejný web, počet 10, na Wi-Fi i mobilních datech. | ≈1 vzorek/s, min/avg/max/jitter odpovídají PC (`tcping`/`hping3 -S`), štítek sítě odpovídá; veřejný cíl vyžádá potvrzení. | NOT RUN |
| T48-05 | TCP ping na zavřený port routeru a na firewallem zahazovaný port. | Zavřený: „odmítnuto“ (RST) jako ztráta; zahazovaný: „vypršelo“ po časovém limitu; Zastavit ukončí běh hned. | NOT RUN |
| T48-06 | Na routeru firewall log / Torch během TCP pingu s počtem 5. | Vždy nejvýše jedno spojení naráz, 5 SYN celkem, nic po Zastavit. | NOT RUN |
| T48-07 | Vložit skutečný výpis `/interface bridge host print` (MikroTik) a `show mac address-table` (Cisco/Huawei, pokud je k dispozici). | Všechny MAC z výpisu, výrobce u známých OUI, telefony s náhodnou MAC jako „lokální“, multicast označený; export CSV otevřít v tabulkovém editoru. | NOT RUN |
| T48-08 | Vložit text větší než 64 KiB nebo s více než 2000 řádky. | Hláška o limitu, žádné zamrznutí UI. | NOT RUN |

## 30. Zámek SSH a skupiny profilů (zadání 50)

Fáze `ssh-lock` runneru M1 vyžaduje AVD API 35 s již nastaveným zámkem obrazovky. Ověřuje vstup zkratkou, zrušení skutečné systémové výzvy, odepřené akce, hledání a řazení. Ukládá snímky zámku, výsledku hledání a řazení v CS i EN. Pro následný průchod aplikací instrumentace simuluje úspěšný výsledek ověření. Následující kroky ověří systémový dialog a transporty na zařízení.

| Krok pro správce | Očekávaný výsledek | Stav |
|---|---|---|
| Zapnout Zámek SSH, potvrdit otiskem. Poté zopakovat odemčení přes PIN a se zrušením výzvy. | Úspěch otevře SSH. Zrušení uchová zámek. Správa klíčů i přepnutí zámku jsou chráněné. | NOT RUN |
| Nastavit 0 minut. Vyzkoušet SSH včetně zkratky, Telnet, USB konzoli a návrat přes oznámení relace. | Každé připojení vyžádá ověření. Zkratka navíc vyžádá potvrzení cíle. | NOT RUN |
| Nastavit 1 minutu. Překročit limit s otevřeným terminálem a znovu během výběru cíle exportu nebo přenosu SFTP. | Obsah se skryje. Další akce a zápis exportu vyžádají odemčení. Autorizovaný přenos může doběhnout. | NOT RUN |
| Otevřít správu klíčů a detail SOCKS5. Vyzkoušet kopírování po vypršení, rotaci v dialogu a opětovné spuštění aplikace po zániku procesu. | Citlivé údaje jsou přístupné až po ověření. Rotace nebo zrušení promptu samy neudělí přístup. | NOT RUN |
| Přiřadit stejnou skupinu SSH, Telnet a USB profilu. Hledat podle hostu, uživatele a skupiny. Přesunout dva řádky při aktivním filtru, úspěšně se připojit a změnit řazení. | Ruční pořadí i poslední použití přežijí restart. Export/import v2 přenese skupinu SSH profilu. | NOT RUN |

## 31. Konfigurační záloha (zadání 51)

Správce na testovacím telefonu s vlastní testovací konfigurací:

- [ ] V CS i EN otevřít Nastavení → Záloha. Ověřit biometrickou bránu včetně expirace při návratu ze SAF.
- [ ] Vytvořit šifrovanou zálohu přes systémový výběr souboru, vyzkoušet zrušení dialogu, nesprávné heslo a následně správné heslo.
- [ ] Vyzkoušet varování před čitelným exportem. Zkontrolovat sekce, příznak SecureOn a absenci lokálních referencí, hesel, komunit a privátních klíčů.
- [ ] Ověřit náhled na druhé testovací instalaci, volbu jednotlivých sekcí a zrušení bez zápisu. U důvěry zkontrolovat otisk nezávisle.
- [ ] Potvrdit obnovu, znovu otevřít aplikaci a ověřit skupiny, terminály, snippety, forwardy, místní historii, servery, motiv, jazyk a displej. Zopakovat s jedinou vybranou sekcí.
- [ ] Ověřit odmítnutí konfliktního otisku a zabezpečení SOCKS. U obnovené WoL karty vyžadující SecureOn ověřit aplikaci i widget před a po novém zadání hesla.
- [ ] Zkusit nedostupný dokument a poškozený JSON. U probíhající terminálové relace ověřit blokování potvrzení a zachování relace.
- [ ] Otočit telefon hned po „Vytvořit zálohu“ (během odvození klíče): výběr souboru se otevře jednou a bez pádu (revize 51, kolo 1).

## 32. Vzhledy aplikace — barevná schémata, Dynamické, Čistě černá (zadání 55 §3, řez S2)

Stav: **NOT RUN** (fyzický telefon testuje správce; emulátor v tomto řezu nebyl k dispozici).
Statický kontrast všech schémat ověřuje `tools/check_contrast.py`; Dynamické jen tady.

- [ ] Nastavení → Vzhled: výběr ukazuje NetKit, Dynamické, Oceán, Orchidej, Grafit, každé s miniaturou
  v barvách schématu pro aktuální režim; zvolené má vybraný přepínač, TalkBack čte název, popis a stav.
- [ ] Klepnutí na schéma přebarví aplikaci hned (bez restartu), včetně spodní navigace, karet, grafů
  Přehledu a Spektra; barvy kvality signálu (zelená/jantarová/červená) a série grafů (↓ modrá, ↑ fialová
  čárkovaná) jsou ve všech schématech stejné.
- [ ] Dynamické (testovací telefon, Android 15): barvy odpovídají tapetě; po změně tapety se aplikace přebarví;
  text, popisky a štítky jsou čitelné ve světlém i tmavém režimu (vizuálně, kontrast nejde ověřit skriptem).
- [ ] Čistě černá v tmavém režimu: pozadí obrazovky a spodní navigace černé, karty zůstanou odlišené;
  ve světlém režimu se nic nezmění a popisek říká „Projeví se jen v tmavém režimu“.
- [ ] Studený start (aplikaci zavřít z Nedávných): s vynuceným Tmavým na světlém systému (a obráceně)
  a s Čistě černou nepreblikne startovní okno jinou barvou. Volba Systém pak znovu sleduje přepnutí
  tmavého režimu v systému (ověřit, že `MODE_NIGHT_AUTO` = podle systému).
- [ ] Přepnutí motivu v Nastavení: aktivita se znovu vytvoří (změna konfigurace), Nastavení zůstane otevřené.
- [ ] Terminál SSH zůstává tmavý ve všech schématech.
- [ ] Záloha konfigurace: export se schématem Oceán + Čistě černá, obnova na jiném schématu → po
  restartu Oceán + Čistě černá. Obnova zálohy ze 2.0.0 → NetKit, Čistě černá vypnutá.
- [ ] Widgety (Stav sítě, WoL) se schématem aplikace nemění (styly widgetů řeší řez S1).

## 33. Vlna 6 — funkce S5b: porty, ping mezi záložkami, PTR hopů, SSH algoritmy, stav internetu (2026-12-02)

Pouze správce na fyzickém telefonu ve **vlastní** síti a na vlastních zařízeních. Emulátor: NOT RUN
(řez S5b emulátor nevlastnil); jednotkové testy logiky viz interní report 66.

| # | Krok | Očekávání | Výsledek |
|---|---|---|---|
| V6-01 | Zařízení → detail routeru → Skenovat porty; klepnout na 80/443/8291/22/23 (co je otevřené). | Nabídka: 80/8080 HTTP, 443/8443 HTTPS v prohlížeči, 22 Nový SSH profil, 23 Nová Telnet konzole; u všech TCP ping a Web/TLS. Nic se nespustí bez dalšího klepnutí. | NOT RUN |
| V6-02 | Z nabídky portu 22 a 23 otevřít formulář; z jiného portu TCP ping a Web/TLS. | SSH/Telnet formulář má host i port (nic se neuložilo ani nepřipojilo); Nástroje mají předvyplněný cíl/port nebo URL `https://host:port/`. | NOT RUN |
| V6-03 | Spustit Ping na bránu, přepnout na Přehled, SSH a segment Zařízení. | Ping běží; v liště čip „Ping … · ms · ztráta %“; klepnutí vrátí do Nástrojů, Zastavit ukončí. Stejně TCP ping (s `:port`). S volbou „Displej zapnutý během měření“ displej nezhasne ani na jiné záložce (déle než časový limit displeje); bez volby zhasne a ping skončí. | NOT RUN |
| V6-04 | Při běžícím pingu odejít na plochu (Home) a vrátit se; zvlášť přepnout při běhu Traceroute nebo Portů. | Po Home ping skončil (Zrušeno, čip zmizel); Traceroute/Porty se přepnutím záložky ruší jako dřív. | NOT RUN |
| V6-05 | Traceroute na veřejný cíl (např. `1.1.1.1`) na Wi-Fi i mobilních datech. | U hopů s PTR záznamem jméno pod adresou; trasa se nezdrží o víc než ≈1,5 s na hop; export obsahuje jména. | NOT RUN |
| V6-06 | SSH na vlastní testovací server s povolenými jen slabými algoritmy (např. jen `diffie-hellman-group1-sha1` nebo jen `aes128-cbc`). | Banner „není společný algoritmus“ + detail s kategorií (KEX / šifra), Podrobnosti ukážou nabídku serveru a povolené algoritmy NetKitu; Kopírovat dá stejný text. Připojení se neuskuteční. | NOT RUN |
| V6-07 | Přehled na domácí Wi-Fi, na mobilních datech a na Wi-Fi s captive portálem (hotel / hotspot s přihlášením), pokud je k dispozici. | Štítek „Internet ověřen“ / „Captive portál – vyžaduje přihlášení“ / „Internet bez ověření“ odpovídá stavu systému; diagnostický report má řádek Internet a JSON `network.internet`. | NOT RUN |

## 2.0.0 — souhrnný fyzický test vydaného APK (D30, 2026-12-02)

2.0.0 vychází bez předchozího fyzického testu (D30). Správce testuje oficiální podepsané APK
z GitHub Releases na testovacím telefonu (HyperOS, Android 15), jen ve vlastní síti a na vlastních
zařízeních. Nález řeší opravná verze 2.0.x. Emulátorové a automatické výsledky jsou v interním
záznamu. Podrobné kroky jsou v odkazovaných oddílech; zde jen pořadí a minimum. Vše **NOT RUN**.

**Instalace a vydání**

- [ ] Na telefonu s 1.1.0: startovní dialog nabídne 2.0.0 s českou i anglickou poznámkou;
      „Stáhnout“ otevře ověřenou stránku (dosud otevřený bod oddílu 1.1.0).
- [ ] APK nainstalovat přes 1.1.0 (stejný podpisový certifikát, viz `docs/distribuce.md` §2);
      WoL zařízení, SSH profily, uložená hesla a klíče i historie rychlosti zůstanou.
- [ ] O aplikaci ukazuje verzi 2.0.0 (20000); Licence open source obsahují položku Unicode
      Character Database s plným zněním Unicode License V3 (D32) a NOTICE s její atribucí.

**Nejdřív to, co emulátor neověří (HyperOS, pozadí, hardware)**

- [ ] Zkratky, dlaždice Signál Wi-Fi a WoL widget: §15.
- [ ] Widget stavu sítě: §21; od 2.1.0 widgety, styly a náhledy: §35.
- [ ] SSH na pozadí, oznámení, odpojení všech relací a SFTP: §23.
- [ ] Telnet a USB-OTG konzole (vlastní převodník): §25.
- [ ] Zámek SSH s otiskem a PIN, skupiny profilů: §30.
- [ ] Konfigurační záloha a obnova: §31.
- [ ] Detail mobilní buňky (dual SIM, nic nesdílet): §19.

**Funkce s reálnou sítí**

- [ ] Wi-Fi rozšíření (připnutí, skupiny SSID, export, obchůzka): §16; MLO a adaptivní navigace: §27.
- [ ] LAN rozšíření, info o síti, SecureOn: §20; cíle nástrojů, TCP ping, výrobce podle MAC: §29.
- [ ] iperf3 proti vlastnímu serveru: §17 (fyzický checklist iperf3).
- [ ] SSH produktivita (snippety, log, `-L`/`-D`, ProxyJump): §18; terminál xterm-256color: §24.
- [ ] Systém a nastavení (jazyk, Zpět, displej, mazání historií): §22.
- [ ] Sdílení výsledků a diagnostický report (veřejné adresy jen s volbou): §28.
- [ ] Vlna 6 (akce portů, ping mezi záložkami, PTR hopů, detail SSH algoritmů, stav internetu): §33.
- [ ] TalkBack při měření: §26.

**Zápis.** Ke každému bodu verze, SHA-256 instalovaného APK (z `SHA256SUMS` releasu) a PASS / FAIL;
FAIL s krokem a snímkem bez identifikátorů sítě (SSID, BSSID, veřejná IP, ID buňky).

## 34. Vlna 6, řez S5a — vzhled: fyzický checklist (2026-12-02)

Kód a kontroly: interní report 66. Emulátor ani telefon agent nepoužil; vše **NOT RUN**.
Jen vlastní síť a vlastní zařízení. Tmavý i světlý režim, písmo 1,0 a 1,3.

- [ ] **Přehled (V1):** na Wi-Fi i na mobilních datech je hlavní měřidlo první karta pod hlavičkou,
      karta Připojení až pod ním; uzel Přístupový bod nemá řádek s pásmem a kanálem (jsou jen
      v podtitulu); uzly pod sebou (IPv6, písmo 1,3) jsou hustší a linka dál spojuje středy ikon.
- [ ] **Banner (V5):** bez povolení polohy má banner trojúhelník a tlačítko „Povolit polohu“ uvnitř;
      chybový banner (např. SSH chyba) má kruh s × a „OK“ uvnitř banneru.
- [ ] **Segment (V6):** v tmavém režimu je vybraná položka segmentu (Zařízení/Nástroje, Spektrum,
      Rychlost) zřetelně světlejší než stopa; ve světlém beze změny.
- [ ] **SSH a WoL (V2):** položka má jen Připojit / Probudit a ⋮; menu ⋮ i dlouhý stisk položky
      nabídnou Upravit, Přidat na plochu, Nahoru, Dolů a oddělené červené Smazat; Nahoru u první a
      Dolů u poslední je vypnuté; Smazat se ptá. TalkBack na položce nabídne akce v „Akcích“
      (např. „Upravit profil …“) bez otevření menu.
- [ ] **Spektrum (V3):** řádky AP mají vlevo stejný tvar značky jako legenda grafu, RSSI v zarovnaném
      pravém sloupci v barvě kvality s čárkami a chevron, který se při rozbalení otočí.
- [ ] **Dialogy (V7):** potvrzení LAN, smazání WoL a SSH, export Wi-Fi a zařízení, diagnostický report,
      sdílení rychlosti, záloha a aktualizace mají stejný podklad, titulek a tlačítka (primární +
      neutrální).
- [ ] **Animace a haptika (V8):** položky Přehledu, Zařízení, Nástrojů a WoL se objeví a posunou
      plynule; s „Odstranit animace“ skočí bez animace. Odpověď probuzeného zařízení, dokončený test
      rychlosti a ručně spuštěný sken Zařízení dají potvrzující vibraci, selhání odmítavou; přepnutí
      segmentu jemný tik. S vypnutou „Odezvou při dotyku“ v systému nevibruje nic z toho.
- [ ] **Typ zařízení (V4):** v Zařízení má tiskárna, televize/Chromecast, NAS, kamera, iPhone a PC
      odpovídající ikonu; neznámé zařízení obecnou ikonu; brána router a telefon telefon.

## 35. Widgety: styly, Stav sítě, WoL, náhledy (zadání 55, řez S1)

Emulátor (`netkit-api35`, fáze `netstatus-widget`): vykreslení všech velikostí a stavů Stavu sítě,
galerie 4 stylů × velikostí obou widgetů a obrázky `previewImage` — report 66, snímky
`artifacts/vlna6/S1/`. Softwarové kreslení na emulátoru neořezává vnitřní rohy (tlačítka a dlaždice
vypadají hranatě); launcher je zaoblí. Na telefonu (HyperOS, Android 15) vše **NOT RUN**:

**Výběr widgetů**

- [ ] Dlouhý stisk plochy → Widgety → NetKit: oba widgety mají náhled skutečné podoby (ne ikonu
      aplikace). Zapsat, jestli HyperOS ukazuje generovaný náhled, `previewLayout`, nebo PNG `previewImage`.
- [ ] Náhledy jsou česky při češtině aplikace; po změně jazyka a dalším startu aplikace se generovaný
      náhled přegeneruje (systém to smí omezit na ~2× za hodinu).

**Stav sítě**

- [ ] Přidání bez konfigurace (pokud HyperOS nabídne přeskočení) i s konfigurací: výchozí styl Systémový.
- [ ] Zapnout SSID a veřejnou IP v konfiguraci a Uložit: do pár sekund widget ukáže SSID a IP
      s poskytovatelem **bez** otevření Přehledu (oprava 2.0.0). Krátký indikátor polohy při Uložit je
      očekávaný (SSID se čte v popředí).
- [ ] Velikosti 2×1, 4×1, 2×2, 4×2 (a 4×3, pokud HyperOS dovolí): nic se neořezává uprostřed slova
      hlavní hodnoty, žádná prázdná polovina; 2×1 ukáže RSSI, kvalitu, SSID a stáří.
- [ ] Ikona obnovení: krátce bliká průhledná aktivita (bez okna v posledních aplikacích), RSSI a stáří
      „Obnoveno před 00:0x“. Se zapnutým SSID se objeví indikátor polohy, s vypnutým ne.
- [ ] Veřejná IP po obnovení se zjišťováním vypnutým v Přehledu: widget ukáže „zjišťování vypnuto“
      a nic se neodešle; po zapnutí a obnovení IP i poskytovatel.
- [ ] Mobilní data: vypnout Wi-Fi, otevřít Přehled, odejít — widget ukáže operátora, LTE/5G a RSRP
      s barvou kvality a řádek RSRQ · SINR.
- [ ] Zamčená obrazovka (pokud ji HyperOS pro widgety nabízí): bez SSID a IP, „skryto na zamčené obrazovce“.
- [ ] Odejít z Přehledu do 30 s od otevření a nechat HyperOS aplikaci zmrazit: SSID a IP ve widgetu zůstanou
      (dříve se ztratily v čekajícím zápisu).

**WoL a styly**

- [ ] WoL 2×1 / 3×1: ikona typu zařízení (např. „NAS“ v názvu → NAS), název, stav; kulaté ⏻ 48 dp
      jde trefit palcem. 2×2: široké tlačítko „Probudit“. Po klepnutí „Paket odeslán HH:MM“ zeleně.
- [ ] Každý ze stylů Systémový / Tmavý / Světlý / Průhledný (0 %, 40 %, 100 %) na světlé i tmavé tapetě
      a v tmavém režimu systému: texty čitelné, stáří (Chronometer) má barvu stylu.
- [ ] Systémový styl na Android 12+ přebírá barvy tapety (HyperOS může dynamické barvy omezit — zapsat).
- [ ] Styl se drží per widget (dva widgety Stavu sítě s různým stylem) a po změně v konfiguraci se
      projeví bez restartu; nový widget začne naposledy uloženým stylem.
- [ ] TalkBack: widget přečte souhrn (název, signál, kvalita, SSID/IP jen když jsou zobrazené) a tlačítka
      „Obnovit signál“ / „Probudit“.

## 36. Widgety: WoL – více zařízení, SSH, Rychlost, Dostupnost cílů (zadání 55, řez S4)

Emulátor (`netkit-api35`, fáze `action-widgets`): galerie 4 stylů × velikostí všech čtyř widgetů s kontrolou
textů, obrázky `previewImage` a kontrola dostupnosti proti vlastní adrese emulátoru (otevřený port, zavřený
port, `.invalid`) — report 66 (S4), snímky `artifacts/vlna6/S4/`. Cizí intent `speed` s vymyšleným tokenem
na emulátoru jen otevřel Rychlost. Na telefonu (HyperOS, Android 15) vše **NOT RUN**:

**Výběr widgetů a náhledy**

- [ ] Widgety → NetKit: čtyři nové widgety (WoL – více zařízení, SSH, Rychlost, Dostupnost cílů) mají
      náhled skutečné podoby, ne ikonu aplikace; zapsat, který mechanismus HyperOS použil.

**WoL – více zařízení**

- [ ] Přidat 4×2, vybrat 3 zařízení: tři řádky, každý ≥ 48 dp, ⏻ jde trefit palcem; pořadí = pořadí výběru.
- [ ] ⏻ na řádku 1 a hned na řádku 2: oba „Paket odeslán HH:MM“, cíl (vlastní PC/NAS) se probudí; dvojí
      rychlé klepnutí na stejné ⏻ pošle jen jednu sekvenci.
- [ ] Zmenšit na 4×1 nebo 2×2 se 4 zařízeními: řádek „+N další v aplikaci“, nic se neořízne.
- [ ] Smazat jedno zařízení v aplikaci: jeho řádek „Zařízení smazáno“, klepnutí otevře konfiguraci; ostatní
      řádky dál probouzejí.

**SSH**

- [ ] Vybrat SSH, Telnet a USB profil: ikony a druhy odpovídají; ve widgetu jen názvy (žádný host/uživatel).
- [ ] Se zapnutým zámkem SSH: klepnutí → NetKit žádá biometrii, po odemknutí potvrzení připojení k danému
      profilu (u konzole dialog konzole); bez odemknutí se nic nepřipojí.
- [ ] Přejmenovat profil v aplikaci → widget ukáže nový název; smazat profil → „profil smazán“, klepnutí otevře konfiguraci.
- [ ] Widget není nabízen pro zamčenou obrazovku.

**Rychlost**

- [ ] Po testu v aplikaci widget ukáže ↓/↑, ping, typ sítě a datum s časem měření; 4×3 i tři starší měření.
      Druhý test hned po prvním (do minuty) se ve widgetu také projeví.
- [ ] ▶ Spustit test na Wi-Fi: NetKit se otevře na Rychlosti a test běží s naposledy vybraným serverem.
- [ ] ▶ na mobilních datech: nejdřív dotaz na odhad dat; Zrušit → test neběží. S M-Lab NDT7 bez předchozího
      souhlasu: nejdřív upozornění na otevřená data.
- [ ] Klepnutí na tělo widgetu (ne ▶) jen otevře Rychlost, test se nespustí.

**Dostupnost cílů**

- [ ] Nastavit 4 vlastní cíle (router bez portu, NAS:445, zavřený port, neexistující jméno `x.invalid`) —
      i z oblíbených Nástrojů. Konfigurace ukazuje upozornění „jen vlastní sítě a zařízení“.
- [ ] Klepnutí: „Kontroluji…“, do 8 s Dostupné s latencí / Odmítnuto / Chyba DNS; čas kontroly.
- [ ] Bez sítě (režim letadlo): „Bez sítě“. Na mobilních datech: cíle v LAN „Neodpovídá“.
- [ ] Zapnout periodickou kontrolu, nechat telefon 1–2 h: čas kontroly se sám posouvá (HyperOS může odkládat
      — zapsat skutečný interval). Bez volby se čas nemění.
- [ ] TalkBack u všech čtyř: souhrn obsahu (názvy, stavy, hodnoty) a popisky tlačítek.
- [ ] Všechny čtyři ve stylech Systémový / Tmavý / Světlý / Průhledný 40 % na světlé i tmavé tapetě: čitelné.

## 37. Widgety Mobilní síť a Veřejná IP (zadání 55, řez S3)

Emulátor: fáze `net-widgets` (stavy a velikosti obou widgetů, galerie stylů, `previewImage`, obnovení mobilní sítě
bez provozu, obnovení IP s vypnutým zjišťováním) — interní report 66, snímky
`artifacts/vlna6/S3/`. Na telefonu (HyperOS, Android 15, dvě SIM) vše **NOT RUN**:

**Výběr a přidání**

- [ ] Widgety → NetKit: „Mobilní síť“ a „Veřejná IP“ mají náhled skutečné podoby (zapsat, zda generovaný,
      `previewLayout`, nebo PNG).
- [ ] Přidání s konfigurací: sekce Vzhled se živým náhledem; Uložit → widget má hodnoty hned (mobilní signál
      přečtený v popředí; IP jen se zapnutým zjišťováním v Přehledu).

**Mobilní síť**

- [ ] 2×1, 4×1, 2×2, 4×2, 4×3: hodnota RSRP v barvě kvality + slovo, standard (4G / 4G+ / 5G NSA / 5G SA),
      operátor, RSRQ a SINR, živé stáří; nic se neořezává uprostřed hodnoty, žádná prázdná plocha.
- [ ] Dvě SIM s oprávněním k telefonu: od 4×2 obě, datová první a označená „Data“. Bez oprávnění výzva
      „Druhá SIM: povolte …“; po povolení v Přehledu a obnovení obě.
- [ ] Ikona obnovení: krátce průhledná aktivita, **žádný** indikátor polohy, stáří se vynuluje.
- [ ] 4G+ na místě s agregací nosných (porovnat se stavovým řádkem HyperOS); 5G NSA/SA podle sítě.
- [ ] Režim letadlo → obnovit: „Režim letadlo“. Bez SIM (vyjmout/vypnout eSIM): „Bez SIM karty“.
- [ ] 3G/2G (pokud je k dispozici): jednotka RSCP / RSSI, ne RSRP.

**Veřejná IP**

- [ ] 4×1: IPv4 v monospace, „AS… · poskytovatel · zjištěno před …“, kopírovat a obnovit (48dp cíle).
- [ ] Klepnutí obnoví (stáří se vynuluje); Kopírovat vloží IPv4 do schránky (potvrzení systému / toast).
- [ ] 4×2/4×3: i IPv6 (při IPv6 konektivitě) a typ sítě; po přepnutí Wi-Fi ↔ mobilní data a obnovení jiná IP.
- [ ] Vypnout „Zjišťovat veřejnou IP“ v Přehledu: widget hned ukáže „Zjišťování vypnuto“,
      klepnutí otevře Přehled, nic se neodešle; po zapnutí se IP objeví s prvním výsledkem Přehledu.
- [ ] Bez připojení obnovit: starší adresa zůstane se svým stářím, na 4×3 „Obnovení HH:MM se nezdařilo“.
- [ ] Zamčená obrazovka (pokud ji HyperOS nabízí): „Skryto na zamčené obrazovce“, žádná adresa.

**Styly a TalkBack**

- [ ] Systémový / Tmavý / Světlý / Průhledný (0, 40, 100 %) na světlé i tmavé tapetě: čitelné, stáří v barvě stylu.
- [ ] TalkBack: souhrn (operátor, standard, hodnota, kvalita; resp. adresy a poskytovatel), tlačítka „Obnovit
      mobilní signál“, „Zjistit veřejnou IP znovu“, „Kopírovat IP adresu“.

## 2.1.0 — souhrnný fyzický test vydaného APK (D30, D33, 2026-12-03)

2.1.0 vychází bez předchozího fyzického testu (D30, D33). Správce testuje oficiální podepsané APK
z GitHub Releases na testovacím telefonu, jen ve vlastní síti a na vlastních zařízeních. Nález řeší
opravná verze 2.1.x. Emulátorové a automatické výsledky jsou v interním záznamu. Podrobné kroky jsou
v odkazovaných oddílech; zde jen pořadí a minimum. Vše **NOT RUN**.

**Instalace a vydání**

- [ ] Na telefonu s 2.0.0: startovní dialog nabídne 2.1.0 s českou i anglickou poznámkou;
      APK nainstalovat přes 2.0.0 (stejný podpisový certifikát), data a widgety na ploše zůstanou.
- [ ] O aplikaci ukazuje verzi 2.1.0 (20100).

**Widgety (nejdřív, emulátor je neověří na HyperOS)**

- [ ] Výběr widgetů ukazuje náhled každého widgetu (ne ikonu aplikace); stávající widgety Stav sítě
      a Probudit se po aktualizaci překreslí novým vzhledem.
- [ ] Základ, styly, Stav sítě se SSID a veřejnou IP, WoL: §35.
- [ ] WoL – více zařízení, SSH, Rychlost, Dostupnost cílů: §36.
- [ ] Mobilní síť a Veřejná IP: §37.

**Aplikace**

- [ ] Barevná schémata, Dynamické, Čistě černá, studený start bez problikání: §32.
- [ ] Akce portů, ping mezi záložkami, PTR hopů, detail chyby SSH algoritmů, stav internetu: §33.
- [ ] Přehled, menu položek SSH a WoL, Spektrum, bannery, dialogy, haptika a animace: §34.
- [ ] SINR v detailu buňky u obou SIM: M54-1 až M54-3 (oddíl detailu mobilní buňky).

## 2.1.1 – fyzický test

Stav všech položek **NOT RUN**. Ověří správce na testovacím telefonu (Android 15, HyperOS) se dvěma SIM.

| Scénář | Co zapsat |
|---|---|
| Dobrý signál 5G NSA | V Přehledu štítek měřidla „5G NR“, dva řádky LTE / 5G NR s RSRP, RSRQ a SINR a IPv4. TalkBack přečte obě rádia včetně chybějících hodnot. |
| Porovnání SINR LTE | Zapsat čas i hodnotu z Přehledu a z detailu hlavní LTE buňky. Při současném odečtu očekávaný rozdíl nejvýš ±2 dB. |
| Odpadnutí NR nohy | Jen dlaždice, pod měřidlem „LTE“, v grafu „5G NR → LTE“. Při návratu zaznamenat opačnou událost. |
| Detail | NR soused zůstane mezi sousedy. Pokud modem vrací jediné platné NR měření bez obsluhující NR buňky, objeví se „5G NR – měření signálu (buňka neurčena)“. |
| Mobilní widget | SINR viditelné, při převzetí z LTE štítek „SINR LTE“ také v TalkBack. Na 4×2 zkontrolovat celý řádek SIM 1. |
| Pásmo obou SIM | Na 4×2 obnovit widget a porovnat pásmo každého slotu s hlavní buňkou v Detailu téhož slotu. V NSA očekávat jen pásmo LTE kotvy (např. B3). Zapsat časy porovnání. |
| Změna pásma a služby | Po přesunu na jiné pásmo klepnout na obnovení. Zkontrolovat změnu u správné SIM, zmizení pásma při ztrátě služby a opětovné načtení po návratu. |
| Bez polohy | Odebrat aplikaci polohu, zopakovat i s vypnutou systémovou polohou. Obnovení nesmí otevřít dialog. Pásmo může zůstat dostupné, pokud je modem dodá i v sanitizovaném stavu. |
| Zamčená obrazovka a TalkBack | Na podporovaném hostiteli ověřit stejné pásmo u správného slotu. Odečíst „pásmo B3“, u nejednoznačného NR také „odhad“. |
| DSDS | SIM 1 (nedatová): štítek standardu vs. stavový řádek; otevřít Detail buňky SIM 1 a zapsat typ hlavní buňky. Přepnout datovou SIM a odečty zopakovat. |
| Náhledy a plocha | WoL má kulaté tlačítko a čitelný stav včetně času, Rychlost ukazuje celé Mb/s, Veřejná IP 4×1 čitelného poskytovatele, Mobilní síť obě SIM. |
| Vzhled | Zvolit Oceán a postupně světlý, tmavý a čistě černý vzhled. Porovnat konfiguraci widgetů s aplikací. |
| Kopie IP | Na Androidu 13+ zkopírovat IP z widgetu. Náhled schránky má hodnotu skrýt, vložení má vrátit celou adresu. |

## Revize 69 – opravy po 2.1.1

Stav všech položek **NOT RUN**. Emulátor ověřil V3, V6, V7, V12 a nbsp u kanálu.

| Scénář | Co zapsat |
|---|---|
| V1 dlouhý výstup | SSH na prvek, `show run` / `/export` delší než obrazovka: pohled skončí u promptu. Během výpisu posun nahoru zůstane na místě, návrat úplně dolů znovu sleduje konec. |
| V2 reconnect | Zapnutý log relace a otevřené SFTP, přerušit spojení (Wi-Fi off/on), znovu připojit: log má předěl konce relace, SFTP po reconnectu funguje. |
| V3 dlaždice | V Přehledu nechat segment Rychlost, odejít, klepnout na dlaždici „Signál Wi-Fi“: otevře se Živě. Ikona aplikace segment nemění. |
| V4 widget Mobilní síť | 2×1 se dvěma SIM: když datová SIM nemá nové měření a druhá ano, widget ukáže zastaralý stav. 4×2: zastaralá SIM bez barvy kvality, čerstvá s barvou. |
| V5 záloha | V pingu nechat interval `1e0` a v portech `22,ssh`, udělat zálohu: export projde, po obnově interval 1.0 a výchozí porty. |
| V11 styl widgetu | Přidat widget bez konfigurace, jinému změnit styl: první widget si styl ponechá. |
| V12 editor konzole | Telnet editor s rozepsaným názvem, otočit telefon: hodnoty zůstanou. |

## Vlna 7 – ověření v emulátoru

Koordinátor testoval 2026-12-19 na vlastním AVD `netkit-api35` (API 35, port 5556, čeština, debug APK). Řezy 71–75 ověřil na APK z `9477674`, řez 76 na dvou následných APK. V crash logu za celý běh nebyl žádný pád. Fyzický telefon u všech řezů **NOT RUN**.

| Řez | Ověřeno v emulátoru | NOT RUN |
|---|---|---|
| 71 · SSH profily | **PASS.** „Jen tunel“ bez pravidla nešel uložit. Otisk při prvním připojení odpovídal otisku testovacího serveru. Tunel `-L 127.0.0.1:8084 → 18084` přenesl 13 bajtů oběma směry, po odpojení port odmítl spojení. Při změně hostu dialog ukázal oba cíle. „Smazat heslo“ uložilo nový cíl bez hesla. | „Ponechat heslo“, „Zrušit“ a slabé algoritmy v UI. |
| 72 · Terminál | **PASS přes Telnet na vlastní posluchač.** Přímé psaní, Backspace (`0x7f`), zalomení i mazání přes konec řádku. Dialog pro 18 řádků ukázal náhled, varování a prodlevy 0/50/200/500 ms. Při nastavených 200 ms dorazily řádky v pořadí s rozestupy 194–223 ms. Po zastavení hlásil terminál „11 z 18“, další řádek neodešel a šlo hned psát. Klávesy `?` a `\|` odeslaly znak, posun lišty nic. Podržení šipky na 1 s odeslalo 11 znaků s rozestupy přibližně 60 ms, klepnutí jeden. | „Jako jeden řádek“, lokální echo, USB konzole. |
| 73 · LAN | **PASS.** Hledání sousedů skončilo samo bez výjimky, v síti emulátoru našlo 0 zařízení. DNS dotaz šel na zvolený server `10.0.2.3`. | Odpovědi skutečných zařízení MikroTik a Ubiquiti. |
| 74 · Nastavení a widgety | **PASS.** Ze Spektra, Zařízení, Terminálu i WoL šlo otevřít Nastavení a vrátit se na stejné místo. | Widgety na ploše. |
| 75 · Diagnostika | **PASS.** Měření, otevření Nastavení nad diagnostikou, návrat a otočení. Změna Wi-Fi zneplatnila výsledek, na mobilních datech se vynechala brána. | Reálný přihlašovací portál, výpadek Soukromého DNS a další scénáře fyzického checklistu. |
| 76 · První APK | **PASS.** Mřížka nástrojů, jeden sloupec při písmu 1,6 a naposledy použité nástroje. Ping přežil Zpět, návrat přes dlaždici i otočení. Spektrum a Přehled na šířku měly dva samostatně posuvné sloupce. První otevření Spektra spustilo jeden sken, návrat žádný (zbývaly 3 ze 4). SSID u vrcholu, pásma kvality v grafu, barva jen u nenulové ztráty a obchůzka v jednom řádku. Vlastní iperf3 na loopbacku při limitu 80 Mbit/s naměřil odesílání 79,3 a stahování 80,0 Mbit/s (server 80,2). Po restartu ciferník ukázal poslední měření s časem a sloupce odpovídaly řádkům historie. **FAIL** – sbalená hlavička ve Výrobci MAC při písmu 1,3 bránila posunu na konec. | — |
| 76 · Po opravách | **PASS po opravě.** Ve Výrobci MAC při písmu 1,3 šlo dojet na konec se sbalenou hlavičkou a tahem dolů ji obnovit. Zpět bylo vlevo před názvem i po sbalení, Nastavení jen jako ikona, dlaždice měly vlastní ikony. Dlaždice pingu hlásila „Probíhá měření“. Ping pokračoval po otočení, ve Spektru (čip se Zastavit) i po návratu. Na šířku zůstala hlavička kompaktní, první řada čitelná a dolní okraj běžícího nástroje na hraně okna. Seznam Spektra zobrazil typografické minus. Kvůli `configChanges` se znovu prošlo i otočení mimo Nástroje: živá SSH relace změnila PTY z 50 na 97 sloupců a zpět a psaní šlo v obou polohách, test rychlosti proti vlastnímu iperf3 otočení za běhu nepřerušilo (79,8 Mbit/s v aplikaci i na serveru) a diagnostika otočená hned po spuštění doběhla. Aktivita se přitom nevytvořila znovu. Z pingu Nastavení a Zpět zachovalo zadaný cíl, druhé Zpět otevřelo rozcestník a čip běžícího pingu ve Spektru vrátil na ping. | Otočení při skenu a obchůzce, instrumentační scénáře (`androidTest` jen přeložené), TalkBack, tablet. |

## Zadání 72 – víceřádkové vložení, klávesy CLI, konzole

Na telefonu jsou všechny položky **NOT RUN**. Vkládat jen do vlastního testovacího prvku a nejdřív neškodné příkazy (`show clock`, `/system identity print`).

| Scénář | Co zapsat |
|---|---|
| T72-1 Po řádcích, SSH | 5 řádků `show …` s koncem řádku i bez něj, prodleva 50 ms. Pořadí, provedení posledního řádku, text v dialogu. |
| T72-2 Zastavit | 80 řádků s prodlevou 500 ms, po pár řádcích **Zastavit**. Na prvek už nic nepřijde, počet odpovídá výpisu (±1 právě zapisovaný řádek). Psaní hned funguje. |
| T72-3 Odpojení a reconnect | Během vkládání vypnout Wi-Fi, po chvíli připojit stejnou záložku. Zbytek textu se nesmí objevit. |
| T72-4 Bracketed paste | Linux s bash/zsh: dialog hlásí jeden blok, po odeslání text čeká na Enter. |
| T72-5 Sériová linka 9600 Bd | 80 řádků konfigurace s prodlevou 0 a 200 ms. Zapsat ztracené znaky. |
| T72-6 Limity a zdroje | 2001 řádků a text nad 64 KiB se odmítne. Zopakovat ze schránky klávesnice a v záložním poli. |
| T72-7 Náhled a zápis | Vložit syntetický text s tabulátorem, BOM na začátku, U+202E uvnitř slova a U+2028 na konci. V CS i EN ověřit hlášení o náhradě. V náhledu, v poli i na testovacím příjemci mají být stejné mezery, bez doplnění příkazu a bez Enter za U+2028. |
| T72-8 Lišta | `?`, svislá čára, Ctrl+C, Ctrl+Z. Posun řady se začátkem na šipce nic neodešle. |
| T72-9 Opakování | Podržet šipku a Backspace: začátek po 400 ms, konec při uvolnění, odpojení a přepnutí aplikace. Krátké klepnutí pošle jeden znak. |
| T72-10 TalkBack | Popis každé klávesy v obou řadách, dvojí poklepání pošle šipku jednou. |
| T72-11 Konec řádku | Sériové zařízení s CR, LF a CR LF: Enter z klávesnice, lišty i vložení provede příkaz jednou. |
| T72-12 Lokální echo | Zařízení bez echa: dopsat poslední buňku, smazat ji, znovu ji vyplnit a přejít na další řádek. Dvěma stisky Backspace smazat znak na novém řádku i poslední znak předchozího. Ověřit prompt, široký znak, šipky a absenci lokálně psaného textu v logu relace. |
| T72-13 Formulář konzole | Písmo 1,3 a šířka 411 dp: popisek rychlosti vcelku, předvolba má zaškrtnutí. Zpět se změnou se zeptá, beze změny ne. |
| T72-14 Jako jeden řádek | Vložit více řádků a zvolit „Jako jeden řádek“. V poli jsou místo konců řádků mezery, příjemci se nic neodešle. |

## LAN nástroje 73 – fyzický checklist

Stav všech položek **NOT RUN**. Zkoušet na vlastní Wi-Fi a vlastních zařízeních.

| Scénář | Očekávaný výsledek |
|---|---|
| DNS s prázdným serverem, poté s IP vlastního resolveru | Prázdné pole používá resolver sítě. Přímý dotaz ukáže adresu, UDP, čas, RCODE a příznaky. U odpovědi s TC ověřit TCP na témže serveru. Neodpovídající server skončí do 5 s. |
| VPN × Wi-Fi, IPv4 a IPv6 | Ověřit trasu pro adresu serveru, případně scope link-local. Porovnání je při vyplněném serveru zakázané. Po vyprázdnění funguje dosavadní porovnání. V historii a záloze není pole serveru. |
| MikroTik a Ubiquiti | Před spuštěním žádný broadcast. Po spuštění zkontrolovat model, verzi, rozhraní, uptime a zdroj, jediný řádek na MAC, oznámení bez IP a kopii všech formátů MAC. Ping a SSH předvyplní vybranou IP. Seznam Zařízení se hledáním nezmění. |
| Obsazený UDP 5678, opakovaný běh | Port obsadit jinou lokální aplikací na telefonu. Sousedé hlásí obsazený port a najdou odpovídající Ubiquiti. Po uvolnění portu znovu najdou i MikroTik. |
| Zrušení a lifecycle | Zopakovat Stop, změnu nástroje, záložky, otočení, zamčení telefonu a vypnutí Wi-Fi. Ověřit uvolnění socketů a zámku, na mobilních datech nelze hledání spustit. |
| Tabulky MAC | Vložit výpis každého vendora. Ověřit VLAN, port a jejich vynechání při konfliktu. Zkusit všechny tři zápisy také z detailu zařízení. |
| Administrace brány | V rozbaleném Info o síti a v detailu brány vybrat HTTPS, poté HTTP. Ověřit adresu externího prohlížeče včetně závorek IPv6, chybovou hlášku bez obslužné aplikace a chybějící nabídku u link-local. |

## Zadání 74 – Nastavení ze všech záložek, widgety Mobilní síť a Veřejná IP

Na telefonu jsou všechny položky **NOT RUN**.

| Scénář | Co zapsat |
|---|---|
| N74-1 cesta do Nastavení | Spektrum, Zařízení a Nástroje otevřou Nastavení ozubeným kolem v hlavičce. V seznamu Terminálu a ve WoL použít ⋮ → Nastavení. Zpět tlačítkem i gestem vrátí stejnou záložku, u Nástrojů i segment a vybraný nástroj. |
| N74-2 otočení | Z Nástrojů otevřít Nastavení, otočit telefon, Zpět: vrátí Nástroje. Při návratu neproblikne Přehled. |
| N74-3 běžící ping | Spustit průběžný ping, otevřít Nastavení: nahoře je čip s pingem, počet odpovědí roste. Po návratu ping běží dál. Klepnutí na čip v Nastavení otevře Nástroje. |
| N74-4 klepnutí na záložku | Nastavení otevřené ze Spektra, klepnout na Přehled, pak znovu ⋮ → Nastavení a Zpět: zůstane Přehled, ne Spektrum. |
| N74-5 otevřený terminál | V připojené relaci ani na zamčené záložce Terminál se Nastavení nenabízí. |
| N74-6 hlavičky | Písmo 130 % a šířka 360 dp: Spektrum (Skenovat + kolo) a Zařízení (tři tlačítka) bez oříznutí, případně akce pod titulkem. |
| N74-7 záloha | Nastavení → sekce Záloha → řádek otevře zálohu. Po obnově a novém startu je banner s výsledkem nahoře. |
| N74-8 SIM bez signálu | Místo se slabým signálem nebo SIM, u které modem hlásí síť bez hodnoty: widget ukáže operátora, standard a „signál nedostupný“ šedě, TalkBack totéž. Ve 2×1 text není oříznutý, klepnutí obnoví měření a TalkBack řekne „Klepnutím obnovíte“. |
| N74-9 SIM mimo síť | Vypnout jednu SIM v systému: zmizí jen ona. Režim letadlo: „Režim letadlo“. |
| N74-10 veřejná IP | V síti s nefunkční IPv6 nebo blokovaným DNS TXT klepnout na obnovení widgetu: IPv4 se ukáže do 12 s, i když poskytovatel chybí. V běžné síti ho doplní další obnovení nebo otevření Přehledu. |
| N74-11 sdílení klíče | Terminál → SSH klíče → Sdílet veřejný klíč: systémová nabídka, v e-mailu předmět `<název>.pub`. |

## Vlna 7 – SSH profily (71, telefon)

Všechny kroky čekají na fyzické ověření. Použít vlastní testovací prvky a jednorázové testovací přihlášení.

| Krok | Očekávaný výsledek | Stav |
|---|---|---|
| V prázdném adresáři otevřít přidání i import. Z detailu zařízení otevřít SSH s nečíselným hostem. | Obě akce otevřou správný formulář či výběr souboru, předvyplněný název odpovídá jazyku. | NOT RUN |
| Přímý server a následně ProxyJump s jedním starším hopem, např. jen AES-CBC. | Přísný profil selže, detail odkáže na příslušný profil. Po ručním zapnutí má jen povolený profil štítek „slabé“. Změněný host key se stále odmítne. | NOT RUN |
| Import RSA 1024, 2048 a 3072, zapnutí slabých algoritmů při autentizaci klíčem. | 1024 odmítnut, 2048 má štítek „slabší“, 3072 jej nemá. Volba algoritmů nemění štítek klíče. | NOT RUN |
| Změnit host, port či uživatele s uloženým heslem. Vyzkoušet všechny tři volby i přejmenování profilu. | Dialog uvádí oba cíle. Zrušení ponechá editor otevřený, ponechání použije heslo pro nový cíl, smazání vyžádá při připojení nové heslo. Samotné přejmenování proběhne přímo. | NOT RUN |
| Zapnout Jen tunel s prázdnými pravidly, potom s -L a -D. Vyzkoušet oba listenery a obsazený port. | Bez pravidla nelze uložit. Připojení ukáže stav, dobu a kopírovatelné adresy. Obsazený port má chybu, funkční pravidlo přenáší data. Neotevře se terminál ani klávesnice. | NOT RUN |
| Za běhu tunelu otočit displej, zamknout SSH, přejít na pozadí s povolenými oznámeními. Ukončit SSH na serveru, potom reconnect a Odpojit. | Doba přežije otočení, zámek skryje obsah, služba drží relaci. Ukončení na serveru se projeví v panelu a oznámení, reconnect obnoví listenery, odpojení uvolní porty. | NOT RUN |
| Přenést profil pomocí v2 a celé konfigurační zálohy do čisté instalace. | Oba přenosy vyžadují nový souhlas se slabou sadou. Pouze obnova přesměrování obnoví Jen tunel. | NOT RUN |

## Zadání 75 — diagnostika připojení na telefonu

Test provede správce. Pouze na vlastních sítích. Stav při implementaci **NOT RUN**.

- [ ] Na funkční Wi-Fi vyberte v Přehledu vlastní cíl a jméno. Spusťte diagnostiku přes ⋮. Zkontrolujte hodnoty v krocích, RSSI, adresy a pořadí všech šesti kroků. Na bráně, která filtruje echo, ověřte stav „Poznámka“, pokud Android ověřil internet nebo odpověděl vzdálený cíl. Bez obou důkazů má zůstat upozornění.
- [ ] Na neověřené síti spusťte totéž z karty Připojení. Na vlastním portálu ověřte přednost přihlášení a systémový panel. Na síti s nefunkčním vlastním Soukromým DNS a dostupným IP cílem ověřte doporučení a cestu do systémového nastavení.
- [ ] Na mobilních datech a VPN ověřte vynechání Wi-Fi a brány a popisek VPN. Přepněte síť během běhu, zopakujte jej a ověřte nové adresy. Běh dále zrušte tlačítkem, návratem, přepnutím záložky a zamknutím telefonu.
- [ ] Vyzkoušejte Wi-Fi pouze s IPv6, síť s link-local IPv4 a stav bez připojení. Nedostupný výchozí IPv4 cíl na IPv6-only síti s ověřeným internetem nemá vést k diagnóze výpadku za bránou.
- [ ] Na systémem ověřené síti s funkčním DNS zvolte cíl bez odpovědi na ICMP. Zopakujte s místním cílem a na IPv6-only síti bez cesty ke zvolenému IPv4 cíli. Internet má být „V pořádku“, závěr má uvést ověření Androidem, funkční DNS a chybějící potvrzení ICMP.
- [ ] Z hotového výsledku přejděte do systémového nastavení Wi-Fi a vraťte se na stejné připojení. Po několika sekundách nechte telefon přejít na jinou síť. Původní výsledek má vystřídat nabídka opakování. Přepněte síť také před návratem a ověřte okamžité zneplatnění.
- [ ] Otočte displej během měření. Ověřte dokončení stejného běhu. Spusťte měření znovu a přepněte aplikaci do pozadí. Po návratu musí být běh zastavený.
- [ ] Záhlavím diagnostiky otevřete Nastavení aplikace. Šipka i systémové Zpět vrátí stejnou kartu. Za běhu se měření při otevření Nastavení zastaví. Z diagnostiky i překrytého Nastavení klepněte na záložku (včetně Přehledu), otevřete cíl z widgetu a ze zkratky. Vždy se otevře požadovaný cíl a stará karta se při návratu neobnoví.
- [ ] V CS i EN při šířce 360 dp a písmu 1,3 ověřte zalomení, posun celé karty a pořadí TalkBack. Po změření má zaznít závěr. Zkontrolujte i dlouhou IPv6 a DNS jméno.
- [ ] Ve sdíleném textu porovnejte závěr, stavy a soukromou adresu s kartou. Zkontrolujte absenci SSID, BSSID, veřejné IPv4/IPv6, cíle ICMP a jména DNS. Příjemce není třeba potvrzovat.

## Řez 76 – vizuální kolo (koordinátor a telefon)

Na telefonu jsou všechny položky **NOT RUN**.

- [ ] Při písmu 1,3 otevřít Výrobce MAC. Tahem dojet ke konci, počkat na ustálení a dalším tahem k začátku obnovit podtitul. Ve dvou sloupcích vracet seznamy na začátek postupně.
- [ ] Pod 480 dp výšky zkontrolovat kompaktní hlavičku při otevření Spektra, Zařízení, Nástrojů a detailu. První dlaždice mají celou ikonu vedle názvu. Zpět je vlevo, Nastavení pouze v hlavičce.
- [ ] S TalkBackem ověřit roli dlaždice i stav obchůzky v klidu a za záznamu. Zkontrolovat tečku u běžícího nástroje, minus v diagnostice a na osách a primární volbu „Smazat heslo“ při změně cíle profilu.

- [ ] V CS i EN otevřít Nástroje. Ověřit pět skupin včetně Sousedů a volby resolveru v DNS záznamech. Při písmu 1,3 ověřit jeden sloupec a dostupné akce. Otevřít čtyři nástroje a ověřit pořadí posledních tří.
- [ ] Spustit ping na vlastní bránu, vrátit se na rozcestník a přes dlaždici zpět. Zkontrolovat spojitou sekvenci. Přepnout záložku a vrátit se přes čip. Otevřít Nastavení ozubeným kolem v kompaktní hlavičce a vrátit se do téhož nástroje. Vyzkoušet také přímý vstup ze zkratky, widgetu a detailu zařízení.
- [ ] Na telefonu na výšku, na šířku pod 480 dp a na tabletu od 840 dp zkontrolovat graf a seznam Spektra a měřidlo, cestu, graf a latenci Přehledu. Posun každého sloupce zvlášť, návrat obou na začátek, dostupnost Nastavení v hlavičce, diagnostika z Přehledu a návrat. Vyzkoušet i vypnuté animace a TalkBack.
- [ ] Odděleně otočit při pingu, skenu vlastní sítě, testu rychlosti a záznamu obchůzky. Po otočení i sbalení hlavičky musí pokračovat stejná operace s původním počítadlem, časem a vzorky. Ověřit sbalení obchůzky v klidu a dvojici ztrát s jednou nulovou hodnotou.
- [ ] Na telefonu otevřít poprvé Spektrum bez přesné polohy, s vypnutou polohou a v nové relaci s udělenou přesnou polohou a volným rozpočtem. Ověřit absenci samovolné systémové žádosti, jediný pokus a následně pouze ruční spuštění. Prohlédnout skutečné SSID různých délek a pásma signálu ve světlém, tmavém i dynamickém schématu.
- [ ] Po ukončení a novém otevření aplikace ověřit rychlost a čas posledního měření, záznam jen s uploadem, historii bez dat a shodu grafu s řádky. Při úzkém okně zkontrolovat zalomení kanálu, RSSI, jednotek a popisků SIM.

## Zadání 78 – soupis zařízení na telefonu (správce, dosud neprovedeno)

- [ ] V posunutém seznamu Zařízení klepnout u automatického hledání na „Změnit“. Dotaz na souhlas se ukáže na začátku seznamu. Samotné načtení sítě ani průběh skenu seznam neposunou.
- [ ] Ve dvou vlastních Wi-Fi A a B se stejnou podsítí ověřit, že ukládání začíná vypnuté. V A povolit jen soupis, provést ruční sken. Telefon není v soupisu a první sken nemá štítky Nové. Bez dostupného SSID či brány je volba nedostupná s důvodem.
- [ ] Přidat host, odpojit jiný. Zrušit probíhající sken a ověřit nezměněný soupis. Dokončit sken, rozbalit Chybějící a zkontrolovat poslední výskyt. Nové otevřít, uložit vlastní název a poznámku, ověřit předvyplnění WoL. Chybějící nemá ping, porty, SSH ani traceroute.
- [ ] Změnit IP jednoznačně identifikovaného hosta a původní IP přidělit jinému. Po doběhnutí identifikace zkontrolovat názvy, první výskyt a počet záznamů. Ověřit hromadné označení jako známé.
- [ ] Přepnout z A do B během skenu, potom během navazující identifikace. V B nesmí být jména z A. B povolit zvlášť, vrátit se do A a ověřit obě sítě po restartu aplikace.
- [ ] Vypnout ukládání a ponechat soupis, provést další sken. Zapomenout souhlasy s hledáním, ověřit původní vazbu. Vyzkoušet přejmenování, potvrzení i zrušení smazání jedné sítě a všech sítí. Ověřit zachování souhlasu s hledáním po smazání soupisu.
- [ ] U šifrovaného a otevřeného exportu ověřit výchozí stav zaškrtávátka. Na druhé instalaci obnovit vybranou sekci, ověřit zachování místních zařízení a ručně vybrat správný soupis v síti. Zkusit obnovu s odškrtnutou sekcí a ze starší zálohy.
- [ ] V češtině i angličtině s velikostí písma 1,3 ověřit dlouhý název, poznámku, oba časy, sbalený seznam, výběr obnovené sítě a potvrzovací dialogy včetně ovládání na výšku.
- [ ] Ve stejné Wi-Fi odebrat přístup k poloze a vrátit se do Zařízení. Pokud Android ponechal proces naživu, živý seznam a vybraný živý host zůstanou dostupné. Dokončit ruční sken, vrátit přístup a ověřit, že se čas posledního skenu v soupisu nezměnil.
- [ ] Rozepsat název a poznámku v živém detailu, odrolovat mimo formulář a zpět. Nechat doběhnout sken, ve kterém host chybí. V uloženém detailu ověřit oba rozepsané údaje. V seznamu u zařízení bez zjištěného jména ověřit běžné písmo vlastního názvu a adresní písmo IPv4.
- [ ] Při skrytém SSID nebo neznámé bráně odvolat automatické hledání. Po návratu obou hodnot se nesmí spustit. Zopakovat se zapomenutím souhlasů a potom ověřit nové výslovné povolení.
- [ ] Na výšku i na šířku s písmem 1,3 ověřit kompaktní volbu soupisu, potvrzení před zapnutím, štítek Nové, poslední výskyt a menu u dlouhého popisku sítě. TalkBack u Chybějících přečte počet i změnu mezi sbaleným a rozbaleným stavem.

## WoL přes VPN (D38) — telefon

Všechny scénáře čekají na správce. Použij vlastní cílový počítač a dvě vlastní testovací sítě. Druhá Wi-Fi simuluje
cizí síť. Použitou cestu ověř na routeru nebo listeneru podle rozhraní a počtu UDP paketů. Pro DNS použij dosud
nepoužité interní jméno. Skutečné probuzení a výsledek sondy zaznamenej zvlášť.

| Scénář | Očekávaný výsledek | Stav |
|---|---|---|
| WireGuard nad mobilními daty bez Wi-Fi, vlastní cíl s povolenou VPN | DNS na VPN, paket přes tunel, kontrola TCP/ICMP rovněž tunelem. Stejný profil s vypnutou volbou skončí bez Wi-Fi. | NOT RUN |
| WireGuard nad druhou Wi-Fi s odlišným prefixem | Paket pro vzdálenou IPv4 i pro interní jméno jde tunelem, žádný dotaz na jméno cíle u resolveru Wi-Fi. | NOT RUN |
| Doma na Wi-Fi, aktivní WireGuard, místní unicast a místní směrovaný broadcast | Oba pakety přes Wi-Fi. Zopakuj s názvem vracejícím místní IP přes DNS VPN. Na druhé vlastní Wi-Fi se shodným prefixem ověř stejnou místní cestu. | NOT RUN |
| Vzdálený cíl bez VPN na Wi-Fi a poté jen na mobilních datech | „VPN není připojená“, žádný UDP paket. Na samotné Wi-Fi jde případný překlad přes její DNS. | NOT RUN |
| Split tunnel bez trasy pro číselný cíl, ostatní prefixy ve WireGuardu povoleny | „VPN nemá trasu k cíli“, bez paketu a bez přechodu na Wi-Fi. | NOT RUN |
| Odpoj VPN po prvním paketu delší série | Ztráta sítě ukončí sérii, další pakety nepřejdou na Wi-Fi ani do nově připojeného tunelu. | NOT RUN |
| Jeden i vícenásobný widget, vzdálený cíl | Ověř úspěch a cestu, oba důvody odmítnutí a zrušení série po změně volby. Widget umístěný před upgradem zůstane svázaný. | NOT RUN |

## targetSdk 36 (D41) — telefon

Nad vydaným APK (D40). Emulátor tyto body nepokryl, protože v něm simulované gesto nefungovalo ani v systémové aplikaci.

| Scénář | Očekávaný výsledek | Stav |
|---|---|---|
| Gesto zpět přejetím z Nastavení, rozcestníku nástrojů, editoru WoL a editoru SSH | Vrátí o jednu úroveň, neukončí aplikaci. Při pomalém tažení je vidět náhled a po vrácení prstu se nic nezmění. | NOT RUN |
| Gesto zpět z jiné záložky a potom z Přehledu | Nejdřív návrat na Přehled, potom odchod z aplikace. | NOT RUN |
| Konfigurační obrazovky widgetů | Obsah nezasahuje pod stavový řádek ani navigaci, gesto zpět konfiguraci zruší. | NOT RUN |
| Spotřeba s otevřeným Přehledem, 10 minut | Zapiš úbytek baterie. Tečka „živě“ a linky karty Připojení se od zadání 82 mění 10× za sekundu; ověř, že pohyb nepůsobí trhaně. | NOT RUN |

## 2.2.1 — aktualizace z 2.2.0 na telefonu

Ve verzi 2.2.0 si poznamenej uložená zařízení WoL, SSH profily s klíči, soupis sítě a konfiguraci widgetů. Nainstaluj vydané podepsané APK 2.2.1 přes 2.2.0 bez odinstalace a bez obnovy ze zálohy.

| Kontrola po aktualizaci | Očekávaný výsledek | Stav |
|---|---|---|
| O aplikaci a seznam WoL | Verze 2.2.1 (20201), stejná uložená zařízení a jejich cíle. | NOT RUN |
| SSH profily a klíče | Profily mají původní nastavení. Připojení k vlastnímu serveru použije uložený klíč bez nového importu. | NOT RUN |
| Soupis zařízení | Na stejné síti se zobrazí původní soupis včetně vlastních názvů a poznámek. | NOT RUN |
| Widgety na ploše | Stávající widgety mají stejné nastavení a jejich akce míří na původní cíle. | NOT RUN |
| [targetSdk 36 (D41) — telefon](#targetsdk-36-d41--telefon) | Ověř gesto zpět, konfiguraci widgetů a živý ukazatel podle odkazovaného checklistu. | NOT RUN |
