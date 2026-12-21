# NetKit

[English](README.md) · **Česky**

Síťový nástroj pro Android 10 a novější: Wi-Fi analyzér, LAN skener, SSH klient a Wake-on-LAN
v jedné aplikaci. Kotlin a Jetpack Compose, české a anglické rozhraní, bez účtu, reklam a analytiky.

## Funkce

- Přehled aktivní sítě, Wi-Fi signálu a mobilního připojení (dual SIM) s řízenou diagnostikou připojení a sdílením výsledku.
- Wi-Fi spektrum, kanály, zabezpečení a živé grafy signálu.
- Vyhledání zařízení v LAN, ping, DNS záznamy, TCP porty, traceroute, kalkulačka podsítí, Web/TLS a RDAP.
- Dotaz na zvolený DNS server, hledání sousedů MikroTik a Ubiquiti a soupis pro jednotlivé sítě s názvy, poznámkami a označením nových a chybějících zařízení.
- Společný terminál pro SSH s ověřením klíče serveru, nešifrovaný Telnet a sériovou konzoli přes USB. Podporované převodníky zahrnují FTDI, CP210x, CH34x, PL2303 a CDC-ACM.
- SSH relace na pozadí, SFTP, snippety, lokální a SOCKS5 přesměrování, ProxyJump, profily jen pro tunel a volitelný zámek. Víceřádkové vložení nabízí náhled a prodlevu mezi řádky.
- Wake-on-LAN z aplikace i widgetu s volitelnou VPN pro vlastní cíle a importem a exportem v JSON/CSV. Zkratky zařízení a dlaždice signálu v rychlém nastavení.
- Widgety na ploše pro stav sítě, mobilní síť, veřejnou IP, dostupnost cílů, rychlost, SSH a Wake-on-LAN ve stylu systémovém, tmavém, světlém nebo průhledném.
- Poslední použité nástroje v rozcestníku, dvousloupcový Přehled a Spektrum na šířku, Nastavení ze všech hlavních záložek.
- Barevná schémata včetně dynamických barev (Android 12+) a čistě černé pro tmavý motiv.
- Měření rychlosti přes LibreSpeed, M-Lab NDT7 nebo vlastní server iperf3 s historií.
- Záloha konfigurace do jednoho souboru, ve výchozím stavu šifrovaná heslem.
- Volitelné zjištění veřejné IP a poskytovatele (Cloudflare, Team Cymru).

**Skenujte jen vlastní nebo výslovně povolené sítě.** Externí služby vidí vaši veřejnou IP adresu;
rychlostní test může přenést velký objem dat.

## Stažení

Podepsané APK z [GitHub Releases](https://github.com/Losminek/netkit/releases/latest) nebo ze
[stránky projektu](https://www.daniel.losak.cz/netkit) (kontrolní součty a postup instalace).
Automatickou kontrolu aktualizací lze vypnout. O instalaci nové verze rozhodujete sami.

SHA-256 podpisového certifikátu, ověření `apksigner verify --print-certs netkit-X.Y.Z.apk`:
`74:F3:95:FD:D9:FC:58:98:BF:20:0E:C4:23:5B:66:67:05:D1:35:9D:66:0C:84:5C:04:29:70:EF:08:D5:CB:8C`

Zásady ochrany soukromí: <https://www.daniel.losak.cz/netkit/privacy>.

## Sestavení

Potřebujete JDK 21, Android SDK Platform 37.1 a Build Tools 36.0.0.

```bash
export JAVA_HOME="<cesta-k-jdk-21>" ANDROID_HOME="<cesta-k-android-sdk>"
./gradlew --no-daemon --dependency-verification strict testDebugUnitTest :shared:allTests lintDebug assembleDebug
```

`assembleDev` vyrobí `cz.netkit.app.dev`, který jde nainstalovat vedle release aplikace.
Dokumentace je v [`docs/`](docs/) ([toolchain](docs/toolchain.md),
[architektura](docs/architektura.md), [bezpečnost](docs/bezpecnost.md)).

## Licence

NetKit je pod [Apache License 2.0](LICENSE). Komponenty třetích stran mají vlastní licence:
[NOTICE](NOTICE) a [licenční inventář](docs/project-license-inventory.tsv).
Zranitelnosti hlaste soukromě podle [SECURITY.md](SECURITY.md).
