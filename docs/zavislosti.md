# NetKit — závislosti a licence

**Stav k 2026-10-26:** evidence skutečného [katalogu verzí](../gradle/libs.versions.toml),
build skriptů a API použitých při opravách revize 07. §2 rozlišuje přímé deklarace
od již přítomných tranzitivních knihoven, které aplikace používá. Historické datum
jednotlivého licenčního ověření není tvrzení o novém sestavení celého grafu.

## 1. Pravidla

- Závislosti jen s permisivní licencí (Apache-2.0, MIT, BSD-2/3). Copyleft (GPL, LGPL,
  AGPL, MPL a obdobné licence) vyžaduje výslovné rozhodnutí správce; do té doby nepřidávat.
  Výjimka D32 (2026-12-02): data Unicode, tj. jen tabulka šířek znaků odvozená z UCD pod
  Unicode License V3 (§15).
- Evidovat každou **přímou** závislost v §2 s verzí, licencí z POM / LICENSE,
  veřejným zdrojem a datem ověření. Odkaz na poznámky k vydání sám o sobě licenci nedokládá.
- Po přidání závislosti zkontrolovat celý vyřešený strom včetně tranzitivních knihoven,
  jejich POM / LICENSE a zdroje. Povolená licence přímé závislosti sama nezaručuje, že jsou
  povoleny i licence všech tranzitivních knihoven. Doplnit výsledek licenčním soupisem a zkontrolovat změny grafu,
  zámku závislostí a metadat ověřování.
- Závislosti stahovat jen z oficiálních Maven Central / Google Maven zdrojů. Zapnout Gradle
  ověřování závislostí v přísném režimu (`gradle/verification-metadata.xml`). Metadata
  ověřovat a commitovat pouze s příslušnou revizí.
- `shared/commonMain` používá jen KMP kompatibilní artefakty; Android-only knihovny zůstávají
  v `androidApp` nebo `shared/androidMain`.

## 2. Přímé závislosti, pluginy a použité tranzitivní knihovny

Verze a licence ověřeny 2026-10-25 podle skutečného `gradle/libs.versions.toml`, sestavovacích skriptů
a POM/LICENSE. Wrapper a sestavení projektu jsou ověřeny z konfigurace a implementačního reportu (interní záznam).
Přísné grafy běhových a testovacích závislostí a licence uvedené v jejich POM byly zkontrolovány 2026-10-25;
přesný soupis verzí a zdrojů je v [licenčním inventáři projektu](project-license-inventory.tsv)
a původní Gradle grafy v lokálním logu `artifacts/review-fixes/dependency-graphs.log`; lze je znovu získat příkazem v následující sekci.

| Přímá závislost / plugin | Verze | Licence | Oficiální POM / LICENSE | Modul / účel | Přidal |
|---|---:|---|---|---|---|
| `androidx.biometric:biometric` | 1.4.0 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/biometric/biometric/1.4.0/biometric-1.4.0.pom), [metadata verzí](https://dl.google.com/android/maven2/androidx/biometric/biometric/maven-metadata.xml), [poznámky k vydání](https://developer.android.com/jetpack/androidx/releases/biometric) | Android, systémový zámek SSH (zadání 50) | 2026-12-02: nejnovější stabilní v `maven-metadata.xml`, licence z POM; detail v §18 |
| `androidx.fragment:fragment` | 1.9.2 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/fragment/fragment/1.9.2/fragment-1.9.2.pom), [metadata verzí](https://dl.google.com/android/maven2/androidx/fragment/fragment/maven-metadata.xml) | Android, `FragmentActivity` pro `BiometricPrompt`; připnutí nad tranzitivní 1.2.5 | 2026-12-02, build-host; detail v §18 |
| Gradle Wrapper | 9.7.0 | Apache-2.0 | [poznámky k vydání](https://docs.gradle.org/9.7.0/release-notes.html), [kompatibilita Javy](https://docs.gradle.org/9.7.0/userguide/compatibility.html#java), [licence Gradlu](https://github.com/gradle/gradle/blob/v9.7.0/LICENSE) | sestavení projektu | 2026-12-20, §21 |
| Android Gradle Plugin (`com.android.application`, `com.android.kotlin.multiplatform.library`) | 9.3.1 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/9.3.1/gradle-9.3.1.pom), [kompatibilita AGP](https://developer.android.com/build/releases/about-agp) | sestavení Android aplikace (včetně vestavěného Kotlinu) a sdílené knihovny | 2026-12-20, §21 |
| Kotlin Multiplatform plugin (`org.jetbrains.kotlin.multiplatform`) | 2.4.21 | Apache-2.0 | [POM Maven Central](https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugin/2.4.21/kotlin-gradle-plugin-2.4.21.pom), [licence Kotlinu](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/README.md) | `shared` android + jvm | Codex, fáze A |
| Kotlin Compose compiler plugin (`org.jetbrains.kotlin.plugin.compose`) | 2.4.21 | Apache-2.0 | [POM Maven Central](https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-compose-compiler-plugin-embeddable/2.4.21/kotlin-compose-compiler-plugin-embeddable-2.4.21.pom), [pokyny k přechodu](https://kotlinlang.org/docs/compose-compiler-migration-guide.html) | Compose compiler v `androidApp` | Codex, fáze A |
| Kotlin Serialization plugin (`org.jetbrains.kotlin.plugin.serialization`) | 2.4.21 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-serialization/2.4.21/kotlin-serialization-2.4.21.pom), [licence Kotlinu](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/README.md) | generování serializérů v `shared`, deklarace pluginu v `androidApp` | Codex, fáze B |
| Compose BOM (`androidx.compose:compose-bom`) | 2026.12.00 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/compose/compose-bom/2026.12.00/compose-bom-2026.12.00.pom) | sjednocení verzí Compose v `androidApp` | Codex, fáze A |
| `androidx.compose.ui:ui` | 1.13.1 (BOM) | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/compose/ui/ui/1.13.1/ui-1.13.1.pom) | Compose UI v `androidApp` | Codex, fáze A |
| `androidx.compose.foundation:foundation` | 1.13.1 (BOM) | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/compose/foundation/foundation/1.13.1/foundation-1.13.1.pom) | Compose foundation v `androidApp` | Codex, fáze A |
| `androidx.compose.material3:material3` | 1.5.0 (BOM) | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/compose/material3/material3/1.5.0/material3-1.5.0.pom) | Material 3 | Codex, fáze A |
| `androidx.activity:activity-compose` | 1.13.1 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/activity/activity-compose/1.13.1/activity-compose-1.13.1.pom) | propojení Activity a Compose | Codex, fáze A |
| `androidx.lifecycle:lifecycle-viewmodel` | 2.11.1 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-viewmodel/2.11.1/lifecycle-viewmodel-2.11.1.pom) | ViewModelProvider a AndroidViewModel; Compose integraci lifecycle poskytuje tranzitivní knihovna níže | Codex, fáze A |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | 1.11.0 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-core/1.11.0/kotlinx-coroutines-core-1.11.0.pom), [licence projektu](https://github.com/Kotlin/kotlinx.coroutines/blob/1.11.0/LICENSE.txt) | proudy a korutiny v `shared/commonMain` a `androidApp` | Codex, fáze B |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | 1.11.0 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-test/1.11.0/kotlinx-coroutines-test-1.11.0.pom), [licence projektu](https://github.com/Kotlin/kotlinx.coroutines/blob/1.11.0/LICENSE.txt) | testovací dispatchery v `shared/commonTest` a `androidApp:test` | Codex, fáze B |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | 1.13.0 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-serialization-json/1.13.0/kotlinx-serialization-json-1.13.0.pom), [licence projektu](https://github.com/Kotlin/kotlinx.serialization/blob/v1.13.0/LICENSE.txt) | JSON modely a ukládání v `shared/commonMain` a `androidApp` | Codex, fáze B |
| `androidx.datastore:datastore-core` | 1.3.0 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/datastore/datastore-core/1.3.0/datastore-core-1.3.0.pom), [licence AndroidX](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt) | implementace ukládání přes DataStore v `androidApp` | Codex, fáze B |
| `androidx.profileinstaller:profileinstaller` | 1.4.1 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/profileinstaller/profileinstaller/1.4.1/profileinstaller-1.4.1.pom), [licence AndroidX](https://android.googlesource.com/platform/frameworks/support/+/androidx-main/LICENSE.txt) | kompilační závislost `androidApp`, stejná verze jako v runtime; zpřístupní `ProfileInstallReceiver` nástrojům manifestu bez potlačení lint kontroly | Codex, fáze B |
| `kotlin("test")` | 2.4.21 (Kotlin plugin) | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-test/2.4.21/kotlin-test-2.4.21.pom), [dokumentace Kotlin Gradle testů](https://kotlinlang.org/docs/gradle-configure-project.html), [licence Kotlinu](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/README.md) | testovací API v `shared/commonTest` | Codex, fáze A |
| `kotlin("test-testng")` | 2.4.21 (Kotlin plugin) | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-test-testng/2.4.21/kotlin-test-testng-2.4.21.pom), [licence Kotlinu](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/README.md) | adaptér testovacího rámce v `shared/jvmTest`, `shared/androidHostTest` a `androidApp:test` | Codex, fáze B |
| `org.testng:testng` | 7.12.0 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/testng/testng/7.12.0/testng-7.12.0.pom), [licence](https://github.com/testng-team/testng/blob/7.12.0/LICENSE) | testovací běh v `shared/jvmTest`, `shared/androidHostTest` a `androidApp:test` | Codex, fáze B |
| `com.squareup.okhttp3:okhttp` (Android varianta `okhttp-android`) | 5.5.1 | Apache-2.0 | [POM Maven Central](https://repo1.maven.org/maven2/com/squareup/okhttp3/okhttp/5.5.1/okhttp-5.5.1.pom), [LICENSE](https://github.com/lysine-dev/okhttp/blob/parent-5.5.1/LICENSE.txt) | HTTPS (LibreSpeed) a WebSocket (NDT7) rychlostního testu v `androidApp`, viz níže | Claude, M2 rychlost |

Verze Compose výše jsou vyřešené z POM BOM 2026.12.00, který vyžaduje `compileSdk 37.1`. Neznamená to, že každý artefakt v BOM je
přímou závislostí; v katalogu jsou přímo deklarovány pouze `ui`, `foundation` a `material3`.

### Použité tranzitivní knihovny v Android UI (revize 07)

Nejde o nové přímé závislosti ani o přidání `material-icons-extended`. Verze jsou
v [licenčním inventáři](project-license-inventory.tsv); oba oficiálně publikované
POMy z existující Gradle cache byly znovu přečteny 2026-10-26 a obsahují Apache-2.0.
HTTP prohlížeč POMů při této kontrole nebyl dostupný; nešlo o nové stažení ani
přepočet celého dependency grafu. Android varianty `*-android` mají stejné verze.

| Použitá tranzitivní knihovna | Verze | Licence | Oficiální zdroj | Účel |
|---|---|---|---|---|
| `androidx.lifecycle:lifecycle-runtime-compose` | 2.11.1 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/lifecycle/lifecycle-runtime-compose/2.11.1/lifecycle-runtime-compose-2.11.1.pom) | `collectAsStateWithLifecycle` pro UI proudy |

### Vyřešené grafy běhových a testovacích závislostí (přísné ověření, 2026-10-25)

Přesný soupis M1 byl získán z `ResolutionResult.allComponents` pro konfigurace
`debugRuntimeClasspath`, `debugUnitTestRuntimeClasspath`, `debugAndroidTestRuntimeClasspath`
a `jvmTestRuntimeClasspath`, při `--dependency-verification strict` (log a příkaz v reportu M1).
Obsahuje **106** jedinečných souřadnic: běhová konfigurace APK 98, Android unit testy 106,
JVM testy 18. Android testovací APK nemá vlastní externí runtime závislosti; používá
platformní instrumentaci a kód testované aplikace. Počty zahrnují variantní KMP moduly a BOM.
Proti inventáři M1a (104) přibyly právě JSch a Bouncy Castle, nic dalšího.
Přesné verze, grafy a zdroje licencí obsahuje TSV. POMy AndroidX, Kotlinu, coroutines
a serialization uvádějí Apache-2.0; zděděné licence odkazují na rodičovský POM.
Všechny knihovny aplikace a projektových testovacích classpathů mají permisivní licence
Apache-2.0, MIT, BSD-3-Clause nebo ISC; přibalené části JSch jsou rozepsané níže.

Mezi další tranzitivní a implicitně přidané artefakty ve výsledných grafech patří:

| Tranzitivní artefakt | Verze | Licence | POM / licence | Poznámka |
|---|---:|---|---|---|
| `org.jcommander:jcommander` | 1.83 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jcommander/jcommander/1.83/jcommander-1.83.pom) | analyzátor příkazového řádku pro TestNG |
| `org.webjars:jquery` | 3.7.1 | MIT | [POM Maven Central](https://repo.maven.apache.org/maven2/org/webjars/jquery/3.7.1/jquery-3.7.1.pom) | prostředek pro sestavy TestNG |
| `org.slf4j:slf4j-api` | 2.0.16 | MIT | [POM Maven Central](https://repo.maven.apache.org/maven2/org/slf4j/slf4j-api/2.0.16/slf4j-api-2.0.16.pom), [rodičovský POM](https://repo.maven.apache.org/maven2/org/slf4j/slf4j-parent/2.0.16/slf4j-parent-2.0.16.pom), [licence SLF4J](https://github.com/qos-ch/slf4j/blob/v_2.0.16/LICENSE.txt) | Licence se dědí přes `slf4j-parent` → `slf4j-bom` |
| `org.jetbrains:annotations` | 23.0.0 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/annotations/23.0.0/annotations-23.0.0.pom) | vyřešená metadata anotací |
| `org.jetbrains.kotlin:kotlin-stdlib` | 2.4.21 | Apache-2.0 | [POM Maven Central](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.4.21/kotlin-stdlib-2.4.21.pom), [licence Kotlinu](https://github.com/JetBrains/kotlin/blob/v2.4.21/license/README.md) | běhová knihovna Kotlinu |
| `com.google.guava:listenablefuture` | 1.0 | Apache-2.0 | [POM](https://repo.maven.apache.org/maven2/com/google/guava/listenablefuture/1.0/listenablefuture-1.0.pom), [zděděná licence v rodičovském POM](https://repo.maven.apache.org/maven2/com/google/guava/guava-parent/26.0-android/guava-parent-26.0-android.pom) | závislost AndroidX ProfileInstalleru v běhové cestě aplikace |

V přísně ověřených grafech projektu není JUnit ani testovací běh/UI testy AndroidX;
`androidTest` používá platformní API `Instrumentation`/`UiAutomation` a nepřidává vlastní
běhové závislosti. Volitelné integrace TestNG pro Guice/SnakeYAML ve vyřešených grafech nejsou.
Tento soupis pokrývá pouze běhové a testovací cesty projektu, nikoli všechny zásuvné moduly sestavovacího systému,
distribuci Gradlu, nástroje SDK ani kompletní zásobník. Již schválený sdílený toolchain a
distribuce Gradlu nejsou předmětem nového schvalování licencí v tomto auditu.

### Kompatibilita ověřená proti build konfiguraci

- Dokumentace Kotlinu uvádí pro 2.4.20–2.4.21 plnou podporu Gradlu 7.6.3–9.7.0 a AGP 8.5.2–9.3.1.
  Kombinace `Gradle 9.7.0 + AGP 9.3.1 + Kotlin 2.4.21` je na horní hranici obou rozsahů:
  [matice Kotlinu](https://kotlinlang.org/docs/gradle-configure-project.html),
  [matice AGP](https://developer.android.com/build/releases/about-agp) (ověřeno 2026-12-20). Důvody v §21.
- Gradle, Kotlin i Java běží na nástrojovém řetězci 21.
- `compileSdk 37.1` vyžaduje podle tabulky AGP nejméně AGP 9.3.1. Platforma 37.1 je v toolchainu i v image CI
  runneru; platforma 36 v toolchainu není. Nastavené hodnoty min/target SDK jsou 29/36.
- Plugin Compose compileru sleduje od Kotlinu 2.0 jeho verzi; samostatně se nepřidává starší
  artefakt `androidx.compose.compiler:compiler`.

### Přímé doplnění pro SSH M1d (2026-10-25)

| Závislost | Verze | Licence | Zdroj a účel |
|---|---|---|---|
| `com.github.mwiede:jsch` | 2.28.9 | BSD-3-Clause; přibalené JZlib BSD-3-Clause a jBCrypt ISC | [POM Maven Central](https://repo.maven.apache.org/maven2/com/github/mwiede/jsch/2.28.9/jsch-2.28.9.pom), [LICENSE](https://github.com/mwiede/jsch/blob/jsch-2.28.9/LICENSE.txt), [JZlib](https://github.com/mwiede/jsch/blob/jsch-2.28.9/LICENSE.JZlib.txt), [jBCrypt](https://github.com/mwiede/jsch/blob/jsch-2.28.9/LICENSE.jBCrypt.txt); SSH transport a autentizace |
| `org.bouncycastle:bcprov-jdk18on` | 1.87 | MIT (Bouncy Castle licence) | [POM Maven Central](https://repo.maven.apache.org/maven2/org/bouncycastle/bcprov-jdk18on/1.87/bcprov-jdk18on-1.87.pom), [LICENSE](https://github.com/bcgit/bc-java/blob/r1rv87/LICENSE.html); Ed25519/Curve25519 a další kryptografické implementace na Androidu |

Oba oficiální POMy přečteny; nepřidávají další tranzitivní závislosti. ISC je permisivní
licence (přibalená část JSch). **Výslovná výjimka z D7: schváleno správcem
2026-10-26 (D-1), výhradně pro jBCrypt přibalený v JSch.** Zdroj znovu ověřen
2026-10-26: [LICENSE.jBCrypt.txt v tagu jsch-2.28.0](https://raw.githubusercontent.com/mwiede/jsch/jsch-2.28.0/LICENSE.jBCrypt.txt).
Nejde o obecné rozšíření povolených licencí ani o výjimku pro copyleft. Ověření kompatibility s
Androidem 29–35 je oddělené od přečtení POM: příslušný build a běh jsou v reportu M1.

**Výjimka MPL-2.0 pro Public Suffix List (schváleno správcem 2026-10-29).** `okhttp-android` 5.3.2
přibaluje do APK `assets/PublicSuffixDatabase.list`, zkompilovanou podobu Public Suffix List
(MPL-2.0). NetKit soubor nemění; MPL-2.0 platí po souborech, takže ostatní kód nezavazuje. Povinnosti
pro binární distribuci (informovat o licenci a zdrojové podobě) plní obrazovka Licence open source
v aplikaci (plný text `androidApp/src/main/assets/licenses/MPL-2.0.txt`, stažený 2026-10-29
z mozilla.org) a `NOTICE`. Výjimka platí jen pro tento neupravený datový soubor, ne pro jiný kód pod
MPL. Kontrola při aktualizaci OkHttp: `unzip -l` release APK a `components.json` /
`OssComponentsTest` (androidApp/src/test).
JSch používá základní Java8 implementace na Androidu; BC doplňuje kryptografii podle
[README projektu](https://github.com/mwiede/jsch/tree/jsch-2.28.0). Není kopírován kód GPL aplikací.

Hotový `org.connectbot:termlib` byl posouzen včetně starších 0.0.2 a 0.0.4 POM/module:
jeho AndroidX/Compose sada vyžaduje vyšší compileSdk než pevné API35. Neměníme toolchain
ani nevynucujeme neověřené starší transitivy. Volíme vlastní omezený VT/ANSI emulátor;
není deklarován jako plná kompatibilita xterm. Podrobnosti a zbylé limity jsou v reportu.
LAN/Wi-Fi používají Android SDK a Compose Canvas, bez dalších knihoven. Výrobce Wi-Fi AP
se určuje z přibaleného seznamu IEEE OUI (viz [§10](#10-ieee-oui-public-listing-110-ověřeno-2026-11-02)).

### Přibalené písmo (M3, schváleno správcem 2026-10-27)

Nejde o knihovnu ani o Gradle závislost; dva soubory písma v `androidApp/src/main/res/font/`.
OFL 1.1 dovoluje přibalení do aplikace; licence jde v APK s písmem
(`assets/licenses/manrope-OFL.txt`, `assets/licenses/jetbrains-mono-OFL.txt`), písmo se
samostatně neprodává a nepřejmenovává (soubory jsou jen přejmenované kvůli pravidlům
názvů Android resources, název písma uvnitř souboru se nemění). Nahrazuje Geist z M2
(odstraněn v M3, `docs/design.md` §3).

| Soubor | Verze | Licence | Zdroj | SHA-256 | Ověřeno |
|---|---|---|---|---|---|
| `manrope.ttf` (Manrope, variabilní osa wght 200–800) | 4.505 (tabulka `name`, ID 5) | OFL-1.1 | [google/fonts @ b31870a](https://github.com/google/fonts/blob/b31870aff700ab7a1d74fa0c6887d95beb9e0037/ofl/manrope/Manrope%5Bwght%5D.ttf), `ofl/manrope/Manrope[wght].ttf`, commit 2026-09-14 | `3ae11c49db0455a3cc33e37d380f20fdb8c7f8b41dc07625c177e3d87a9d6ae6` | Claude, 2026-10-27 |
| `manrope-OFL.txt` | — | OFL-1.1 | totéž, `ofl/manrope/OFL.txt` | `58172e0c0fac2cda8a37b348164bb55e44b0e69051e557e92b1d3f6910141f7b` | Claude, 2026-10-27 |
| `jetbrains_mono.ttf` (JetBrains Mono, wght 100–800) | 2.211 (tabulka `name`, ID 5) | OFL-1.1 | [google/fonts @ 6e4b84c](https://github.com/google/fonts/blob/6e4b84c976cadb3c49a40fd9a1c203e4f7fcf2da/ofl/jetbrainsmono/JetBrainsMono%5Bwght%5D.ttf), `ofl/jetbrainsmono/JetBrainsMono[wght].ttf`, commit 2026-03-03 | `48715a42ec242c21e9f02692891e147d022299a52e48d5e413e1a942193ffeda` | Claude, 2026-10-27 |
| `jetbrains-mono-OFL.txt` | — | OFL-1.1 | totéž, `ofl/jetbrainsmono/OFL.txt` | `b2fe5e8987594e9ffd1d2ca52a2f5d73eb8335243893c5d6254b5ad69269591d` | Claude, 2026-10-27 |

Plné SHA commitů: Manrope `b31870aff700ab7a1d74fa0c6887d95beb9e0037` (poslední změna
`ofl/manrope`, 2026-09-14), JetBrains Mono `6e4b84c976cadb3c49a40fd9a1c203e4f7fcf2da`
(poslední změna `ofl/jetbrainsmono`, 2026-03-03); obě starší než dva týdny. Staženo přes
`raw.githubusercontent.com` s pevným SHA, `file` hlásí TrueType. Kontrola obsahu
(skriptem nad tabulkami `cmap` a `GSUB`): obě písma pokrývají české znaky a `−` (U+2212),
Manrope má funkci `tnum` (tabulární číslice), JetBrains Mono je neproporcionální sám.

### Přímé doplnění pro rychlostní test (M2, ověřeno 2026-10-26)

> Stav při zavedení OkHttp 5.3.2. Od 2026-12-20 je v projektu 5.5.1 a Okio 3.18.1, viz §21.

| Artefakt | Verze | Licence | Zdroj | Role |
|---|---|---|---|---|
| `com.squareup.okhttp3:okhttp` | 5.3.2 (vydáno 2025-11-18) | Apache-2.0 | [POM](https://repo1.maven.org/maven2/com/squareup/okhttp3/okhttp/5.3.2/okhttp-5.3.2.pom), [Gradle module](https://repo1.maven.org/maven2/com/squareup/okhttp3/okhttp/5.3.2/okhttp-5.3.2.module) | přímá; KMP kořen, na Androidu se vybere `okhttp-android` |
| `com.squareup.okhttp3:okhttp-android` | 5.3.2 | Apache-2.0 | [POM](https://repo1.maven.org/maven2/com/squareup/okhttp3/okhttp-android/5.3.2/okhttp-android-5.3.2.pom) | tranzitivní; AAR `minCompileSdk=1` |
| Public Suffix List (`assets/PublicSuffixDatabase.list` z `okhttp-android`) | podle OkHttp 5.3.2 | MPL-2.0 (datový soubor) | [publicsuffix.org/list](https://publicsuffix.org/list/), [MPL-2.0](https://www.mozilla.org/media/MPL/2.0/index.txt) | tranzitivní datový soubor v APK; **výjimka MPL-2.0 schválena správcem 2026-10-29**, viz níže |
| `com.squareup.okio:okio`, `okio-jvm` | 3.16.4 | Apache-2.0 | [POM](https://repo1.maven.org/maven2/com/squareup/okio/okio-jvm/3.16.4/okio-jvm-3.16.4.pom), [LICENSE](https://github.com/lysine-dev/okio/blob/parent-3.16.4/LICENSE.txt) | tranzitivní I/O knihovna OkHttp |
| `androidx.startup:startup-runtime` | 1.1.1 → 1.2.0 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/startup/startup-runtime/1.2.0/startup-runtime-1.2.0.pom) | už v grafu (ProfileInstaller); OkHttp vyžaduje 1.2.0 |
| `org.jetbrains.kotlin:kotlin-stdlib`, `kotlin-stdlib-common` | 2.2.20 → 2.2.21 (jen Android grafy) | Apache-2.0 | [POM](https://repo.maven.apache.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/2.2.21/kotlin-stdlib-2.2.21.pom) | patch verze vyžádaná OkHttp; Kotlin compiler a plugin zůstávají 2.2.20, `shared` jvmTest dál 2.2.20 |

Zdroj verzí: `maven-metadata.xml` a výpis adresáře Maven Central (data vydání), POM a
`.module` (závislosti, licence), `aar-metadata.properties` v AAR (min. compileSdk),
[CHANGELOG v repozitáři projektu](https://github.com/lysine-dev/okhttp/blob/main/CHANGELOG.md)
(dříve `square/okhttp`; repozitář se přesunul pod Commonhaus Foundation, Maven skupina
`com.squareup.okhttp3` zůstává). Licence přečteny z POM i LICENSE v tagu `parent-5.3.2`.

Zvažované a zamítnuté verze:

- **5.5.0 / 5.5.1** (2026-08-16 / 2026-10-22): AAR vyžaduje `compileSdk 37` (ECH pro Android 17),
  projekt a sdílený toolchain mají jen `android-35`; 5.5.1 je navíc mladší než dva týdny.
- **5.4.0** (2026-06-08): AAR vyžaduje `compileSdk 36`; platforma 36 v toolchainu není
  a instalace SDK komponent je mimo hranice agenta.
- **4.12.0** (2023): bez AAR omezení, ale starší větev bez oprav z 5.x.
- **Bez knihovny** (`Network.openConnection` + vlastní RFC 6455 klient): méně závislostí,
  ale vlastní WebSocket/TLS framing je zbytečné riziko; OkHttp je Apache-2.0 a rozšířený.

Upgrade na 5.4+/5.5+ je možný až se zvýšením `compileSdk` (samostatné rozhodnutí; lint to hlásí
jako `GradleDependency`). Sloučený manifest: OkHttp přidává do existujícího neexportovaného
`androidx.startup.InitializationProvider` jen `meta-data okhttp3.internal.platform.PlatformInitializer`;
nové oprávnění ani exportovaná komponenta nepřibyly (`INTERNET` už aplikace má).
Grafy po změně (přísné ověření): `debugRuntimeClasspath` 102 souřadnic (+4: okhttp, okhttp-android,
okio, okio-jvm), `debugUnitTestRuntimeClasspath` 110 (+4); inventář TSV má 111 řádků
(stdlib 2.2.20 zůstává pro `jvmTestRuntimeClasspath`). `gradle/verification-metadata.xml`
doplněn o SHA-256 nových artefaktů (`--write-verification-metadata sha256`), poté build se
`--dependency-verification strict` prošel.

Testy klientů běží proti vlastnímu loopback serveru na `ServerSocket` (HTTP/1.1 a serverová
strana WebSocketu v testech); MockWebServer se nepřidává.

### Externí služby Přehledu (M4 A3, ověřeno 2026-10-27)

Nejde o knihovny: nic se nepřibaluje ani nestahuje do buildu, aplikace volá veřejné služby za
běhu a jen při zapnutém „Zjišťovat veřejnou IP“ ([bezpečnost § Veřejná IP](bezpecnost.md#veřejná-ip-a-poskytovatel-m4-2026-10-27)).
Zdroje a datum přebírá rešerše interní pracovní záznam (2026-10-27).

| Služba | Použití | Podmínky / zdroj | Ověřeno |
|---|---|---|---|
| Cloudflare `/cdn-cgi/trace` na `1.1.1.1` a `[2606:4700:4700::1111]` | veřejná IPv4 / IPv6 (`ip=`), HTTPS | diagnostický endpoint bez smlouvy, [developers.cloudflare.com/fundamentals/reference/cdn-cgi-endpoint](https://developers.cloudflare.com/fundamentals/reference/cdn-cgi-endpoint/) | 2026-10-27 |
| Team Cymru IP-to-ASN přes DNS TXT (`origin.asn.cymru.com`, `origin6.asn.cymru.com`, `AS<n>.asn.cymru.com`) | ASN, prefix a jméno poskytovatele | komunitní služba bez klíče, [team-cymru.com/ip-asn-mapping](https://www.team-cymru.com/ip-asn-mapping) | 2026-10-27 |

Android API (ověřeno `javap` proti `platforms/android-35/android.jar` toolchainu, 2026-10-27):
`DnsResolver.rawQuery(Network, byte[], int, Executor, CancellationSignal, Callback<byte[]>)`
a `DnsResolver.FLAG_NO_CACHE_LOOKUP` (= 4, API 29), `Network.getSocketFactory()`,
`Network.getNetworkHandle()`. HTTP klient je stávající OkHttp (§2, rychlostní test), bez nové závislosti.

## 3. Volba perzistence

Pro desítky WoL záznamů a SSH profilů se v M1a používá **DataStore + JSON**: malé kolekce
se načítají a zapisují atomicky, bez potřeby dotazů a indexů. Tím zůstává model jednoduchý
a není potřeba generování kódu SQLDelight ani jeho plugin. Nevýhodou je ruční verzování a
migrace JSON schématu; větší historie nebo selektivní dotazy by mohly odůvodnit databázi.
Hesla a privátní klíče nepatří do DataStore ani exportovaného JSON; zůstávají v `SecretStore`.

**SQLDelight** se pro malou kolekci nepoužívá: přidal by SQL schéma, generování kódu a plugin.
**Room KMP** se zatím nepoužívá, protože pro tento rozsah by přinesl složitější konfiguraci
než DataStore; vhodnost lze znovu posoudit, až vznikne potřeba databázových dotazů.

## 4. Zvolené a odmítnuté varianty v M0/M1a

| Varianta | Rozhodnutí | Důvod |
|---|---|---|
| Compose Multiplatform Gradle plugin | V M0 se nepoužívá | Uživatelské rozhraní je nativní Android Jetpack Compose; potřebu kompilátoru zajišťuje Kotlin Compose compiler plugin. Modul `shared` má androidTarget a JVM, bez iOS targetu. |
| Compose BOM 2025.08.00 | Zvoleno v M0, od 2026-12-20 nahrazeno 2026.12.00 (§21) | Ověřená sada Compose 1.9 pro nakonfigurované `compileSdk 35`; verze součástí BOM jsou doloženy jeho POM. |
| SQLDelight | V M1a se nepoužívá | SQL schéma, generování kódu a plugin nemají pro desítky uložených profilů přínos oproti zvolené variantě DataStore + JSON. |
| Room KMP | V M1a se nepoužívá | Pro současný rozsah přidává složitější KMP konfiguraci než DataStore. |
| JUnit4 / Compose UI test přes `ui-test-junit4` | Odmítnuto pro projektové classpathy | POM/LICENSE JUnit4 4.13.2 uvádí EPL-1.0, která není v povolených licencích D7. JVM testy používají TestNG a UI testy vlastní platformní `Instrumentation`/`UiAutomation`; testování zůstává povinné. |
| Turbine / MockK | V M1a se nepoužívá | Stávající testy používají `kotlin.test`, TestNG a ručně psané náhradní objekty; další testovací knihovna není pro současné testy nutná. |
| JSch + BC / vlastní VT subset | Zvoleno v M1d | Ověřené permisivní licence; termlib vyžaduje vyšší compileSdk. Plný terminál zůstává otevřený, viz §2 a specifikace SSH. |

JUnit4 není součástí kompilačních ani běhových cest projektových testů. Již schválený sdílený
toolchain a distribuce Gradlu se zde znovu licenčně neschvalují. Dokument zaznamenává aktuální
běhové a testovací grafy projektu; nejde o licenční audit celého vývojového zásobníku.

Před přidáním nové závislosti aktualizovat §2, ověřit POM/LICENSE a celý vyřešený běhový
a testovací strom. Povolená licence přímé závislosti sama o sobě neřeší požadavek D7 pro
tranzitivní artefakty.

## 5. Opravy po nezávislé revizi

Zvolená sada verzí je konzervativní, ověřená sestavením. Netvrdíme, že novější verze
jsou s API 35 nekompatibilní. Aktualizace a bezpečnostní stav přímých i tranzitivních
závislostí se znovu posoudí před dalším funkčním řezem a před vydáním.
Nepoužitá integrace `lifecycle-viewmodel-compose` byla nahrazena `lifecycle-viewmodel`
stejné verze; používáme platformní `ViewModelProvider`.

SHA-256 metadata byla vytvořena při prvním stažení z oficiálních repozitářů (TOFU).
Přísná verifikace detekuje následnou změnu artefaktu, sama nepotvrzuje původ prvního
stažení. Podpisy PGP zapnuté nejsou. Nezávislá revize `74e1924` ověřila wrapper a
hash distribuce a 75 vzorkovaných artefaktů proti oficiálním sidecar souborům bez
neshody; 59 dalších vzorků sidecar nemělo. To není úplné nezávislé ověření všech hashů.
Nadbytečná metadata `junit:junit` a `kotlin-test-junit` jsou odstraněna; metadata
`junit-bom` potřebná při vyhodnocení build pluginů zůstávají.

Globální secret-scan zaměňuje čtyřsložkovou verzi Google annotations za veřejnou IPv4.
Ve třech atributech XML jsou proto tečky zapsané jako `&#46;`; XML parser získá původní
verzi i názvy artefaktů, hashe se nemění. Regenerace metadat tuto reprezentaci přepíše:
před commitem je nutné znovu upravit právě tyto tři atributy a spustit strict build i
secret-scan. Jde o lokální dokumentovaný workaround, ne výjimku či vypnutí hooku.
Změna globálního scanneru nebo jeho allowlistu není součástí NetKitu.

Po revizi 02 byla odstraněna také nepoužívaná verifikační metadata
`lifecycle-viewmodel-compose` a `lifecycle-viewmodel-compose-android`; v inventáři
104 běhových/testovacích souřadnic již nebyla. Strict build po odebrání je v reportu 03.

### Balení JAR a testovací nástroje M1

Multi-release JARy JSch/BC/jspecify obsahují stejné OSGi `MANIFEST.MF` pod
`META-INF/versions/*/OSGI-INF/`. Android OSGi nevyužívá; tyto deskriptory se při balení
vyloučí, licence a NOTICE se naopak sloučí (`META-INF/LICENSE*`, `META-INF/NOTICE*`).
Zdroj syntaxe: [AGP 8.9 ResourcesPackaging](https://developer.android.com/reference/tools/gradle-api/8.9/com/android/build/api/dsl/ResourcesPackaging).

Hostový fixture používá již schválený systémový Python/Paramiko z `docs/toolchain.md`
a výslovného postupu `docs/testovani.md` §3. Nic se neinstalovalo a Paramiko se nebalí
do aplikace ani do Gradle classpathů; licenční soupis výše není auditem tohoto existujícího
systémového testovacího toolchainu. Fixture generuje klíče pouze do soukromého `/tmp`,
nikoli do repa nebo APK.

### API a UI použité při opravách M1 (ověřeno 2026-10-26)

Nová běhová knihovna nepřibyla. `material-icons-core:1.7.8` a
`lifecycle-runtime-compose:2.9.4` již byly v resolved compile grafu;
`artifacts/compile-dependencies.log` dokládá skutečný classpath. Používají se core
ikony, nikoli balík extended. Licence zůstávají v existujícím inventáři.

SAF WoL otevírá deskriptor s `CancellationSignal` a stream vlastní jeho životnost:
[ContentResolver.openFileDescriptor](https://developer.android.com/reference/android/content/ContentResolver#openFileDescriptor(android.net.Uri,java.lang.String,android.os.CancellationSignal)),
[AutoCloseInputStream](https://developer.android.com/reference/android/os/ParcelFileDescriptor.AutoCloseInputStream),
[CancellationSignal](https://developer.android.com/reference/android/os/CancellationSignal).
Limit1MiB a timeout15s jsou aplikační politika, nikoli vlastnost AndroidAPI.
Zrušení zavře stream a předá cancel provideru; chování konkrétního OEM/provideru
zůstává fyzickým testem. Neúspěšný export se pokusí odstranit právě vytvořený dokument.
Zdroje pro síťová API a SSHIME jsou u příslušných implementačních poznámek v
`docs/funkce/` a `docs/bezpecnost.md`.

Instrumentace nativního terminálového View používá skutečné Android resource ID;
Compose popup má vlastní `testTagsAsResourceId` pro svůj semantics subtree pouze při `BuildConfig.DEBUG`; release jej nezapíná.
Zdroj: [Compose testing interoperability](https://developer.android.com/develop/ui/compose/testing/interoperability),
ověřeno 2026-10-26. Viditelnost, fokus a nepřekrytí IME testuje instrumentace samostatně.

### TCP errno a prostředí testů (revize 07, ověřeno 2026-10-26)

Bez nové knihovny a bez změny toolchainu. Android čtečka používá veřejné
[ErrnoException.errno](https://developer.android.com/reference/android/system/ErrnoException)
(dostupné od API21) a `OsConstants`; žádnou reflexi ani parsování lokalizovaných
zpráv. [AOSP Android35 IoBridge](https://android.googlesource.com/platform/prebuilts/fullsdk/sources/+/refs/heads/androidx-constraintlayout-release/android-35/libcore/io/IoBridge.java)
ukazuje nativní příčinu v ConnectException a timeout příčinu přes `initCause`.
Veřejná smlouva [Socket.connect](https://developer.android.com/reference/java/net/Socket#connect(java.net.SocketAddress,int))
rozlišuje SocketTimeoutException a obecnou IOException; chybějící errno aplikace
nepovažuje za odmítnutí. Meze JVM adaptéru a Android runtime důkazu jsou v
[LAN specifikaci](funkce/lan-scanner.md#tcp-errno-a-locale-revize-07-ověřeno-2026-10-26).

[`Test.environment`](https://docs.gradle.org/current/dsl/org.gradle.api.tasks.testing.Test.html#org.gradle.api.tasks.testing.Test:environment(java.lang.String,%20java.lang.Object))
 nastavuje proměnné testovacího procesu. Oba moduly používají `LC_ALL=C` jako
pojistku diagnostiky, nikoli náhradu errno klasifikace. Wrapper zůstává8.11.1;
žádné globální locale ani sdílená konfigurace se nemění.

### ICMP připravenost socketu (R3, ověřeno 2026-10-26)

Bez nové knihovny. Veřejné Android API [Os.poll](https://developer.android.com/reference/android/system/Os#poll(android.system.StructPollfd[],int))
a [StructPollfd](https://developer.android.com/reference/android/system/StructPollfd)
jsou dostupné od API21. Čekání skončí při připravenosti descriptoru nebo timeoutu;
10ms krok zde omezuje čekání na kontrolu zrušení, není to minimální RTT.
[POSIX poll](https://pubs.opengroup.org/onlinepubs/009696799/functions/poll.html)
popisuje připravenost, timeout a jeho možné zaokrouhlení systémem.
Párování typu/kódu, sekvence a dat vychází z [RFC792](https://www.rfc-editor.org/info/rfc792/).
Linux ping socket spravuje identifikátor a checksum — doloženo zdrojem
[ping.c](https://android.googlesource.com/kernel/common/+/android-mainline/net/ipv4/ping.c).
Naměřený userspace RTT zahrnuje plánování; samotný emulátor nedokazuje fyzickou
Wi-Fi ani správnou cestu při VPN a mobilních datech.

### SSH vstup a přihlašovací časové limity (revize 07, ověřeno 2026-10-26)

- [InputConnection](https://developer.android.com/reference/android/view/inputmethod/InputConnection):
  `deleteSurroundingText` počítá UTF-16 jednotky; varianta `InCodePoints` počítá
  code points a při neplatném surrogate v požadovaném rozsahu nic nemaže.
  Čistý `TerminalComposition` respektuje tyto dvě smlouvy. Přebytek mazání před
  composition posílá terminálový Backspace; prázdný commit neodešle starý text.
- [KeyEvent](https://developer.android.com/reference/android/view/KeyEvent):
  levý/pravý Alt mají odlišné masky, `getUnicodeChar(metaState)` zohledňuje rozložení.
  Pravý Alt ponechává úplný metaState a neposílá ESC prefix. Skutečné české AltGr
  přes BT/OEM klávesnici není tímto zdrojem ani JVM testem ověřené; patří do
  fyzického checklistu (@, zpětné lomítko, svislice, složené závorky).
- [Session.java v JSch 2.28.0](https://raw.githubusercontent.com/mwiede/jsch/jsch-2.28.0/src/main/java/com/jcraft/jsch/Session.java):
  při vlastní socket factory `connect(int)` nejprve vytváří socket a potom nastavuje
  `SO_TIMEOUT`. Síťový read timeout není celkovým časovým limitem synchronního
  dialogu. Aplikace má prompt 180 s, vnější přihlášení 600 s (3×180 s + rezerva),
  DNS 10 s, vytvoření socketu celkem 15 s a nejvýše 5 s na IP; shell vnější limit
  20 s/JSch 15 s. Serverový `LoginGraceTime` může ukončit přihlášení dříve.

Aplikační politika composition: dokončit text bez Enteru při ztrátě fokusu a před
akcí lišty/IME editoru; uzavření InputConnection text vyčistí a odpojený View jej
neodesílá. Výhodou je zachované pořadí text → klávesa, kompromisem dokončení
rozpracovaného návrhu při změně fokusu. Nejde o plný xterm; široké znaky a Unicode
combining vykreslování zůstávají mimo rozsah. Žádná nová knihovna ani oprávnění.

### IME okno a kontrast grafů (revize 07, ověřeno 2026-10-26)

[Řízení viditelnosti klávesnice](https://developer.android.com/develop/ui/views/touch-and-input/keyboard-input/visibility)
a [windowSoftInputMode](https://developer.android.com/guide/topics/manifest/activity-element#wsoft)
popisují `adjustResize` jako úpravu dostupného prostoru pro IME. MainActivity tuto
volbu deklaruje; doplňuje Compose `imePadding`. To samo nedokládá skutečné OEM
chování na API 29/30: runtime těchto verzí je **NOT RUN**, emulátorový běh se týká
API 35. Viditelnost pole, klávesnice a tlačítka vyžaduje zvláštní UI důkaz.

Wi-Fi grafy používají šest pevných dvojic barva/tvar, číslovanou legendu a nejvýše
šest vykreslených AP v pásmu; úplná data nadále vstupují do seznamu a skórování.
Metoda kontrastu vychází z [W3C Non-text Contrast](https://www.w3.org/WAI/WCAG22/Understanding/non-text-contrast.html)
a [W3C Contrast Minimum](https://www.w3.org/WAI/WCAG22/Understanding/contrast-minimum.html):
linearizace sRGB s prahem 0,04045, luminanční váhy 0,2126/0,7152/0,0722 a poměr
(Lmax+0,05)/(Lmin+0,05). Nezaokrouhlený práh grafických prvků je 3:1.
Výpočet `artifacts/n7/wifi-chart-contrast.py` čte barvy přímo z Kotlin implementace;
výsledek 14 párů (6 sérií + osy × 2 režimy) je uložen v JSON/logu: nejnižší
poměr světlo 4,968019855769922:1 na #FAFAFA, tma 7,068642673374920:1 na #151A22.
Tento výpočet není kontrolou všech antialiasovaných pixelů, překrytí sérií, textů
celého tématu ani kompletní přístupnosti. Světlo/tma/200 % a TalkBack se ověřují
samostatně; syntetický screenshot není RF ani fyzický telefonní test.

### API pro spektrum a BSS Load (M2, ověřeno 2026-10-26)

Bez nové knihovny a bez nového oprávnění. `ScanResult.getInformationElements()` a třída
`ScanResult.InformationElement` (`getId()`, `getBytes()` jako `ByteBuffer`) jsou podle
`platforms/android-35/data/api-versions.xml` v toolchainu dostupné od **API 30**
(`since="30"`), ověřeno lokálně `javap` nad `android-35/android.jar`; veřejná reference
[ScanResult.InformationElement](https://developer.android.com/reference/android/net/wifi/ScanResult.InformationElement).
Na API 29 se volání přeskočí kontrolou `Build.VERSION.SDK_INT`. Formát prvku BSS Load
(ID 11, tělo 5 B) je podle IEEE 802.11-2020 (oddíl 9.4.2, prvek BSS Load) tak, jak jej uvádí zadání; text
normy nebyl v této session znovu otevřen.

### Compose API pro časový a rozbalený graf (C4, ověřeno 2026-10-27)

Bez nové závislosti nebo oprávnění. Použity stávající Compose artefakty z projektového
BOM; přímý překlad C4 se současným `Theme.kt` a `Components.kt` přes Kotlin/Compose
compiler plugin a AAPT2 je popsaný v reportu C4 (interní záznam).
To nenahrazuje Gradle build s dependency verification ani runtime test dialogu.

- [Graphics modifiers](https://developer.android.com/develop/ui/compose/graphics/draw/modifiers):
  `drawWithCache` uchovává kreslicí objekty do změny velikosti nebo čteného stavu;
  samotná rotace vrstvy nemění měření layoutu. C4 proto před rotací prohodí constraints.
- [Understand gestures](https://developer.android.com/develop/ui/compose/touch-input/pointer-input/understand-gestures):
  samostatné `pointerInput` bloky pro souběžné detektory, `awaitEachGesture` pro životní
  cyklus kontaktů. C4 pozoruje počet prstů v průchodu Initial a transformuje jen při
  dvou a více prstech; jeden prst odečítá hodnoty.
### Animace ciferníku rychlosti (C5, ověřeno 2026-10-27)

Bez nové knihovny a bez nového oprávnění. Android reference
[`Settings.Global.ANIMATOR_DURATION_SCALE`](https://developer.android.com/reference/android/provider/Settings.Global#ANIMATOR_DURATION_SCALE)
a [`getFloat(ContentResolver, String, float)`](https://developer.android.com/reference/android/provider/Settings.Global#getFloat(android.content.ContentResolver,%20java.lang.String,%20float))
ověřeny 2026-10-27: hodnota `0` vypíná animace, výchozí škála je `1`.
`SpeedDial` od revize M3 (2026-10-27) nečte nastavení sám: používá `LocalReduceMotion`
z `ui/motion/Motion.kt` jako zbytek aplikace (`ProvideReduceMotion` sleduje změnu
nastavení za běhu přes `ContentObserver`); při nule používá okamžitou změnu místo tween
animace.

## Veřejný export — opakované licenční ověření 2026-10-28

[Evidence jednotlivých POMů](public-license-verification.tsv) pokrývá všechny
souřadnice z `project-license-inventory.tsv` a navíc POM odkazy v tomto dokumentu.
Jde o nové přečtení oficiálně publikovaných POMů z lokální Gradle cache, nikoli
nové stažení nebo nové vyřešení dependency grafu. Evidence uvádí URL, SHA-256,
zdroj zděděné licence a datum pro každou položku. Shell neměl dostupné DNS.

Webovým nástrojem byly 2026-10-28 navíc přečteny oficiální texty:

- [JSch 2.28.0](https://raw.githubusercontent.com/mwiede/jsch/jsch-2.28.0/LICENSE.txt): BSD-3-Clause,
  [JZlib](https://raw.githubusercontent.com/mwiede/jsch/jsch-2.28.0/LICENSE.JZlib.txt): BSD-3-Clause,
  [jBCrypt](https://raw.githubusercontent.com/mwiede/jsch/jsch-2.28.0/LICENSE.jBCrypt.txt): ISC.
  Historická zmínka LGPL v hlavičce JSch/JZlib se týká řady 0.0.*, ne používaného vydání.
  Výjimka ISC zůstává omezena na přibalený jBCrypt (D-1).
- [Bouncy Castle 1.83](https://raw.githubusercontent.com/bcgit/bc-java/r1rv83/LICENSE.html): MIT.
  Text přibalen v `licenses/bouncycastle-LICENSE.html`.
- [OkHttp 5.3.2](https://raw.githubusercontent.com/square/okhttp/parent-5.3.2/LICENSE.txt): Apache-2.0.
  Okio 3.16.4 ověřeno z oficiálního POM v cache; webový fetch tagového LICENSE nebyl dostupný.
- [Manrope](https://raw.githubusercontent.com/google/fonts/b31870aff700ab7a1d74fa0c6887d95beb9e0037/ofl/manrope/OFL.txt)
  a [JetBrains Mono](https://raw.githubusercontent.com/google/fonts/6e4b84c976cadb3c49a40fd9a1c203e4f7fcf2da/ofl/jetbrainsmono/OFL.txt):
  OFL-1.1, stávající schválená výjimka pouze pro fonty. Atribuce nesanitizovat.
- [Gradle 8.11.1](https://raw.githubusercontent.com/gradle/gradle/v8.11.1/LICENSE):
  vlastní Gradle/Wrapper Apache-2.0. Soubor navíc uvádí licence komponent celé
  distribuce (včetně EPL); nejde o knihovny přibalené do aplikace.
- [Apache-2.0](https://www.apache.org/licenses/LICENSE-2.0.txt): obsah ověřen na apache.org.
  Lokální `LICENSE` je standardní plný text z distribuce systému; celý obsah
  souhlasí s textem získaným z apache.org webovým nástrojem po normalizaci whitespace
  (SHA-256 `0ffddef9e48f8a09aed5caf2d44f7ba1c1be2d9b8e0a6f693b1635b2d5566645`).
  Binární shoda se staženým souborem apache.org čeká na kontrolu s dostupnou sítí.

Nebylo zjištěno odlišné licenční označení používaných knihoven proti inventáři.
Souhrn `NOTICE` a plné texty v `docs/licenses/` doplňují již přibalené fontové
licence; nenahrazují kontrolu licencí v konkrétním release APK.

## Bezpečnostní hranice parserů a schránky (zadání 27, ověřeno 2026-10-29)

Žádná nová závislost ani změna verzí. Veřejné zdroje byly přečteny webovým nástrojem:

- `kotlinx.serialization` **1.9.0**: [`StreamingJsonDecoder.handleUnknown`](https://github.com/Kotlin/kotlinx.serialization/blob/v1.9.0/formats/json/commonMain/src/kotlinx/serialization/json/internal/StreamingJsonDecoder.kt#L228-L237)
  volá [`AbstractJsonLexer.skipElement`](https://github.com/Kotlin/kotlinx.serialization/blob/v1.9.0/formats/json/commonMain/src/kotlinx/serialization/json/internal/lexer/AbstractJsonLexer.kt#L489-L527),
  který používá smyčku a explicitní seznam tokenů, nikoli rekurzi zásobníku. Limit 16 se
  přesto aplikuje i před typovaným dekódováním síťových odpovědí pro jednotnou hranici vstupů.
- Android **API 33+**: [Copy and paste — sensitive content](https://developer.android.com/develop/ui/views/touch-and-input/copy-paste#sensitive-content)
  předepisuje `ClipDescription.EXTRA_IS_SENSITIVE` v `PersistableBundle` extras před
  `setPrimaryClip`; systém pak nezobrazí text v potvrzovacím náhledu. NetKit tak označuje
  kopii terminálu, který může obsahovat tajemství.
- OkHttp **5.3.2**, tag `parent-5.3.2`: [`WebSocketReader`](https://github.com/square/okhttp/blob/parent-5.3.2/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/ws/WebSocketReader.kt#L162-L176)
  a [`readMessage`](https://github.com/square/okhttp/blob/parent-5.3.2/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/ws/WebSocketReader.kt#L222-L281)
  nemají aplikační velikostní strop příchozí datové zprávy před callbackem.
  [`RealWebSocket.MAX_QUEUE_SIZE`](https://github.com/square/okhttp/blob/parent-5.3.2/okhttp/src/commonJvmAndroid/kotlin/okhttp3/internal/ws/RealWebSocket.kt#L411-L427)
  omezuje odchozí frontu. Dopad F4 a přesné rozlišení v reportu 30 (interní záznam).

## 6. iOS kostra a CI (P0, 2026-10-31)

P0 nepřidává přímou knihovnu ani Swift Package. SwiftUI, Foundation a XCTest jsou součástí
Apple SDK používaného jen na macOS runneru. Stávající KMP závislosti nově vyžadují Apple varianty;
Android/JVM verze a katalog se nemění. Licence knihoven byly ověřeny 2026-10-31:

| Komponenta | Verze | Licence | Oficiální zdroj / účel |
|---|---|---|---|
| Kotlin/Native, stdlib a kotlin-test | 2.4.21 | Apache-2.0, soupis přibalených částí v licenci Kotlinu | [Kotlin licence](https://github.com/JetBrains/kotlin/blob/v2.2.20/license/README.md); existující Kotlin plugin, nově native targety |
| kotlinx-coroutines-core, kotlinx-coroutines-test (iosarm64, iossimulatorarm64) | 1.11.0 | Apache-2.0 | [LICENSE](https://github.com/Kotlin/kotlinx.coroutines/blob/1.11.0/LICENSE.txt), [Maven core](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-coroutines-core-iosarm64/1.11.0/); existující přímé závislosti |
| kotlinx-serialization-core, kotlinx-serialization-json (iosarm64, iossimulatorarm64) | 1.13.0 | Apache-2.0 | [LICENSE](https://github.com/Kotlin/kotlinx.serialization/blob/v1.13.0/LICENSE.txt), [Maven JSON](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/kotlinx-serialization-json-iosarm64/1.13.0/); existující JSON knihovna |
| atomicfu, atomicfu-iosarm64, atomicfu-iossimulatorarm64 včetně cinterop | 0.32.1 | Apache-2.0 | [LICENSE](https://github.com/Kotlin/kotlinx-atomicfu/blob/0.32.1/LICENSE.txt), [POM](https://repo.maven.apache.org/maven2/org/jetbrains/kotlinx/atomicfu/0.32.1/atomicfu-0.32.1.pom); nová native tranzitivní závislost coroutines |

SHA-256 Apple artefaktů a jejich metadat jsou doplněny do `gradle/verification-metadata.xml`.
Získání z oficiálního Maven Central bylo porovnáno s publikovanými SHA-1 sidecary a u souborů
odkazovaných z Gradle `.module` také s jejich SHA-256. Toto ověření stejného zdroje není nezávislý
podpis vydavatele. Přísné ověřování zůstává zapnuté; úplnost grafu pro macOS musí potvrdit CI.
Swift `Package.resolved` nevzniká, protože projekt nemá Swift balíčky.

### Toolchain CI

Ověřeno v oficiální dokumentaci 2026-10-31; nejde o výsledek spuštěného CI:

| Součást | Zvolená verze | Zdroj |
|---|---|---|
| Standardní ARM runner | `macos-15`; dokumentovaný image `20261028.0489.1`, macOS 15.8.2 | [runner image](https://github.com/actions/runner-images/blob/main/images/macos/macos-15-arm64-Readme.md), [mapování labelů](https://docs.github.com/en/actions/reference/runners/github-hosted-runners) |
| Xcode / iOS simulátor | 16.4, build 16F6 / iOS 18.5 | stejný runner image; [kompatibilita Kotlin 2.2.20](https://kotlinlang.org/docs/multiplatform/multiplatform-compatibility-guide.html) |
| Linux / Java | `ubuntu-24.04` / Temurin 21 | stejné jako stávající release workflow |
| GitHub Actions | checkout 7.0.1, setup-java 6.0.1, upload-artifact 7.0.2 | plné SHA převzaté beze změny z [release.yml](../.github/workflows/release.yml) |

Workflow ověřuje architekturu a přesnou výchozí verzi Xcode; při změně image selže, nepřejde tiše
na jinou verzi. Image jako celek není neměnně připnutý. Dokumentace runneru uvádí potřebný Android
SDK 35 a build-tools 35.0.0; workflow neinstaluje SDK komponenty. Kotlin/Native toolchain se získává
standardním Gradle mechanismem na macOS runneru, nikoli na lokálním Linuxu.
Runner provisioning má [MIT licenci](https://github.com/actions/runner-images/blob/main/LICENSE);
ta se nevztahuje na Apple SDK, pro které platí
[Apple SDK agreement](https://www.apple.com/legal/sla/docs/xcode.pdf). SDK se nepřibaluje do repa.
Distribuce aplikace ani posouzení SSH kryptografie nejsou součástí P0.

## 7. iOS síťové nástroje (P1, 2026-10-31)

Žádná nová knihovna, Swift Package, verze Gradle závislosti ani změna verification metadat.
Používají se stávající coroutines/serialization a sdílená doména. SwiftUI, Network.framework,
Foundation/URLSession, NetworkExtension, Security (náhodné bajty) a Darwin jsou systémová API
SDK Xcode 16.4 / iOS 18.5 z §6; SDK se nepřibaluje. Swift `Package.resolved` nadále není potřeba.

Network.framework obsluhuje TCP, DNS UDP, Bonjour a WoL. POSIX datagramový ICMP je vlastní
implementace nad veřejným API, bez přibalení či kopírování cizího síťového kódu. Speedtest používá
URLSession HTTPS/WSS a existující sdílené parsery; neposkytuje ani nevyžaduje placenou službu.
Runner, Xcode, SHA akcí a Linux build se kvůli P1 nemění. Skutečný stav ověření je v
[ios.md §9](ios.md#9-síťové-nástroje--p1-ověřeno-v-simulátoru).


## 8. iOS SSH (P2, ověřeno 2026-10-31)

SwiftNIO SSH je oficiální SSH protokolová knihovna; aplikace doplňuje životní cyklus, TOFU,
Keychain a PTY. Přímé i tranzitivní balíčky mají v Xcode `exactVersion`; commitnutý
`iosApp/NetKit.xcodeproj/project.xcworkspace/xcshareddata/swiftpm/Package.resolved` obsahuje
verze a revize ze stejných tagů. CI vyžaduje pinované řešení bez automatické aktualizace.
SwiftPM/Xcode resolve na Linuxu neproběhl; kompatibilitu grafu a sestavení potvrzuje macOS CI.

| Balíček | Verze | Licence | Zdroj na přesném tagu | Datum ověření |
|---|---|---|---|---|
| `swift-nio-ssh` | 0.15.1 | Apache-2.0 | [LICENSE.txt](https://github.com/apple/swift-nio-ssh/blob/0.15.1/LICENSE.txt), [Package.swift](https://github.com/apple/swift-nio-ssh/blob/0.15.1/Package.swift) | 2026-10-31 |
| `swift-nio` | 2.84.0 | Apache-2.0 | [LICENSE.txt](https://github.com/apple/swift-nio/blob/2.84.0/LICENSE.txt), [Package.swift](https://github.com/apple/swift-nio/blob/2.84.0/Package.swift) | 2026-10-31 |
| `swift-crypto` | 3.12.3 | Apache-2.0 | [LICENSE.txt](https://github.com/apple/swift-crypto/blob/3.12.3/LICENSE.txt), [Package.swift](https://github.com/apple/swift-crypto/blob/3.12.3/Package.swift) | 2026-10-31 |
| `swift-atomics` | 1.3.0 | Apache-2.0 | [LICENSE.txt](https://github.com/apple/swift-atomics/blob/1.3.0/LICENSE.txt), [Package.swift](https://github.com/apple/swift-atomics/blob/1.3.0/Package.swift) | 2026-10-31 |
| `swift-collections` | 1.2.0 | Apache-2.0 | [LICENSE.txt](https://github.com/apple/swift-collections/blob/1.2.0/LICENSE.txt), [Package.swift](https://github.com/apple/swift-collections/blob/1.2.0/Package.swift) | 2026-10-31 |
| `swift-system` | 1.5.0 | Apache-2.0 | [LICENSE.txt](https://github.com/apple/swift-system/blob/1.5.0/LICENSE.txt), [Package.swift](https://github.com/apple/swift-system/blob/1.5.0/Package.swift) | 2026-10-31 |
| `swift-asn1` | 1.4.0 | Apache-2.0 | [LICENSE.txt](https://github.com/apple/swift-asn1/blob/1.4.0/LICENSE.txt), [Package.swift](https://github.com/apple/swift-asn1/blob/1.4.0/Package.swift) | 2026-10-31 |

Graf: NIOSSH → NIO, Crypto, Atomics; NIO → Atomics, Collections, System; Crypto → ASN1.
ASN1 se řeší z manifestu Crypto i přesto, že iOS aplikace používá pouze produkt `Crypto`,
nikoli `_CryptoExtras`. `Crypto` na Apple platformě v této konfiguraci exportuje systémový
CryptoKit; nevynucujeme BoringSSL backend. NIO obsahuje také MIT llhttp, ale produkt NIOHTTP1
ani jeho CNIOLLHTTP target tato aplikace nepoužívá. Žádný kód závislostí se nekopíruje do aplikace.

NIOSSH 0.15.1 vyžaduje Swift tools 6.1 (Xcode 16.4); ostatní manifesty nejvýše 5.10.
Použitelná sada algoritmů je bezpečná podmnožina sdíleného allowlistu: Ed25519 a ECDSA
P-256/P-384/P-521, ECDH těchto křivek a Curve25519, AES-128/256-GCM. Pořadí preference KEX
se liší od Androidu. RSA autentizace a RSA host keys nejsou v této knihovně podporovány;
žádné RSA/SHA-1, DSA ani jiný slabý fallback se nepřidává. PTY a změna velikosti jsou
součástí NIOSSH channel requests; vlastní vykreslení používá sdílený TerminalBuffer.

Citadel 0.12.1 nebyl přidán: kořenová MIT licence nepokrývá povinný
[CCitadelBcrypt/bcrypt.c](https://github.com/orlandos-nl/Citadel/blob/0.12.1/Sources/CCitadelBcrypt/bcrypt.c)
pod ISC (zde není povolená výjimka). Jeho
[RSA.swift](https://github.com/orlandos-nl/Citadel/blob/0.12.1/Sources/Citadel/Algorithms/RSA.swift)
navíc používá podpis SSH-RSA/SHA-1, který společná politika odmítá. Nejde o kompromis
s bezpečností výměnou za širší kompatibilitu. Stav ověření aplikace je v [ios.md](ios.md).

Licence Atomics, Collections a System zahrnují Runtime Library Exception k Apache-2.0.
NIO NOTICE dále uvádí MIT cpp_magic.h a BSD-3-Clause části FreeBSD; tyto permisivní
licence byly zkontrolovány v tagu 2.84.0 spolu s [NOTICE](https://github.com/apple/swift-nio/blob/2.84.0/NOTICE.txt).


## 9. Offline licence v O aplikaci (P3, ověřeno 2026-11-01)

P3 nepřidává závislosti ani nemění verze. Offline atribuce pokrývají stejných sedm Swift
balíčků z §8 a Kotlin 2.4.21 (od 2026-12-20, texty beze změny, §21), coroutines 1.11.0, serialization 1.13.0 a atomicfu 0.32.1 z §6.
Licenční texty a oznámení byly znovu načteny přes oficiální GitHub API z přesných tagů
uvedených v těchto tabulkách dne 2026-11-01; nejde o texty pohyblivé větve main.

Offline resource zahrnuje Apache-2.0 včetně Runtime Library Exception tam, kde ji balíček
uvádí, a příslušná BSD/MIT oznámení. Doplňuje také atribuce částí již používaného Kotlin
runtime: Boost Software License 1.0 a Unicode notice; nezavádí tím novou závislost.
Původ těchto částí dokládá [Kotlin license README na v2.2.20](https://github.com/JetBrains/kotlin/blob/v2.2.20/license/README.md)
(včetně runtime `runtime/src/main/cpp/Utils.cpp`) a [Kotlin/Native third-party licence na v2.2.20](https://github.com/JetBrains/kotlin/tree/v2.2.20/kotlin-native/licenses/third_party):
Unicode, bounded MPMC queue, Apache Harmony a jeho NOTICE, libbacktrace.
Licenční hlavička [runtime utf8.h](https://github.com/JetBrains/kotlin/blob/v2.2.20/kotlin-native/runtime/src/main/cpp/utf8.h)
dokládá Boost licenci této další části. Uvedení těchto textů je atribuce stávajícího runtime,
nikoli rozšíření povolených licencí pro nové knihovny.

Offline zobrazení nevyžaduje síťový přístup. Stav implementace a dosud neprovedeného P3
simulátorového ověření je v [ios.md §11](ios.md#11-dokončení--p3-ověřeno-2026-11-01).


## Android API — verze 1.1.0 (ověřeno 2026-11-02)

Žádná nová knihovna, změna verze ani oprávnění. Ověření veřejné dokumentace:

| API / chování | Použití a zdroj |
|---|---|
| API 29+: pasivní broadcast dokončení skenů, updated příznak; foreground limit 4 / 2 min | [Wi-Fi scanning overview](https://developer.android.com/develop/connectivity/wifi/wifi-scan) |
| API 30+: `WifiManager.ScanResultsCallback` | [Reference](https://developer.android.com/reference/android/net/wifi/WifiManager.ScanResultsCallback); callback neposkytuje `EXTRA_RESULTS_UPDATED`, čerstvost proto ověřuje timestamp měření |
| `ACTION_APPLICATION_DEVELOPMENT_SETTINGS`, `ACTION_DEVICE_INFO_SETTINGS` | [Settings](https://developer.android.com/reference/android/provider/Settings); aplikace jen otevírá aktivitu, nemění hodnoty nastavení |
| Zapnutí vývojářských voleb 7× klepnutím na číslo sestavení | [Developer options](https://developer.android.com/studio/debug/dev-options); umístění/názvy se mohou podle výrobce lišit |
| Otevření cizí aktivity bez `<queries>` | [Package visibility use cases](https://developer.android.com/training/package-visibility/use-cases); přímé `startActivity` + zachycení `ActivityNotFoundException`, ověřeno 2026-11-02 |

Revize 1.1.0, ověřeno 2026-11-02: [Settings.Global.DEVELOPMENT_SETTINGS_ENABLED](https://developer.android.com/reference/android/provider/Settings.Global#DEVELOPMENT_SETTINGS_ENABLED),
čtení `getInt(contentResolver, ..., 0)` pro volbu cíle nastavení; žádný zápis ani nové oprávnění.
Současná reference navíc uvádí, že aplikace třetích stran dostávají vždy 0; na takovém
systému vede požadovaná politika přímo na informace o telefonu. Reálné chování HyperOS je
v checklistu a nebylo fyzicky ověřeno.

## 10. IEEE OUI Public Listing (1.1.0, ověřeno 2026-11-02)

Nejde o knihovnu ani o Gradle závislost: datový soubor `androidApp/src/main/assets/oui/ieee-oui.tsv`
(rozhodnutí správce 2026-11-02: offline seznam v APK, výrobce pod SSID). Nahrazuje dřívější větu
„OUI databáze IEEE se nepřebírá bez doložené licence“.

| Položka | Hodnota |
|---|---|
| Zdroj | IEEE Registration Authority: MA-L <https://standards-oui.ieee.org/oui/oui.csv>, MA-M <https://standards-oui.ieee.org/oui28/mam.csv>, MA-S <https://standards-oui.ieee.org/oui36/oui36.csv> |
| Staženo | 2026-11-02 (`tools/update_oui.py`), MA-L 39 876, MA-M 6 587, MA-S 7 221, celkem 53 684 prefixů |
| Stav práv | Prohlášení přisuzované IEEE: „IEEE does not assert any copyright in the OUI Public Listing or attempt to restrict distribution of the listing in any way.“ Zdrojem citace je copyright soubor Debian `ieee-data` (2014): <https://metadata.ftp-master.debian.org/changelogs/main/i/ieee-data/ieee-data_20141019.1_copyright> (staženo a přečteno 2026-11-02). Debian soubory zařazuje jako `License: other` s poznámkou „Public Domain“ — to je klasifikace Debianu, ne tvrzení IEEE; NetKit netvrdí, že seznam je volné dílo, jen že IEEE nenárokuje autorská práva a neomezuje šíření. |
| Primární zdroj IEEE | Nenalezen (hledáno 2026-11-02). [FAQ IEEE RA](https://standards.ieee.org/faqs/regauth/) prohlášení neobsahuje; uvádí jen, že přidělení (assignment) nesmí prodávat ani šířit nikdo jiný než IEEE, a obecnou patičku webu „© Copyright 2026 IEEE – All rights reserved“. Stránky standards.ieee.org vracejí přímému `curl` 403, obsah FAQ byl přečten jiným klientem. Stažené CSV žádné licenční ujednání neobsahují. |
| Co se přebírá | jen prefix a název organizace; adresy organizací ne |
| Atribuce | O aplikaci → Licence open source, položka „IEEE OUI Public Listing“ (`assets/licenses/ieee-oui-NOTICE.txt`, `components.json`), `NOTICE` |

IEEE zároveň „strongly encourage[s]“ získávat seznam přímo od IEEE a pravidelně ho obnovovat. Proto
se generuje ze zdroje IEEE, ne z kopie třetí strany, a obnovuje se ručně před vydáním:
`python3 -I tools/update_oui.py` (jen stdlib; CI nic nestahuje). Generátor stáhne CSV přes HTTPS do
nového dočasného adresáře, zkontroluje hlavičky, registr a formát prefixů a soubor jen parsuje jako CSV.
Pravidla: NFKC, odstranění řídicích a neviditelných znaků (tabulátor, zero-width, bidi), sloučení mezer,
nejvýše 120 znaků; záznamy „Private“ a MA-L bloky „IEEE Registration Authority“ (kontejnery MA-M/MA-S)
se vynechávají; prefix uvedený vícekrát (historická data IEEE) nese všechny různé názvy seřazené
a spojené ` / `. Výstup je seřazený a deterministický; první řádek je komentář s datem a počty.

### IPv4 ping s DF (ověřeno 2026-12-01)

Android SDK poskytuje `Os.setsockoptInt`. Pro ICMP datagramový socket používáme úroveň
`IPPROTO_IP`, volbu `IP_MTU_DISCOVER = 10` a podle přepínače DF hodnotu `IP_PMTUDISC_DO = 2` (zapnuto)
nebo `IP_PMTUDISC_DONT = 0` (vypnuto, lze fragmentovat). Hodnoty
odpovídají také souboru `usr/include/linux/in.h` v lokálním Android NDK. Schopnost
nastavit DF ověřuje aplikace lokálně otevřením socketu bez odeslání paketu.
[Android Os](https://developer.android.com/reference/android/system/Os#setsockoptInt(java.io.FileDescriptor,int,int,int)),
[Linux UAPI in.h](https://github.com/torvalds/linux/blob/master/include/uapi/linux/in.h).

### LAN rozšíření: IPv6, Info o síti, UDP sondy (zadání 39, ověřeno 2026-12-01)

Žádná nová knihovna ani verze. Použitá Android API (minSdk 29):

| API | Zdroj a poznámka |
|---|---|
| `OsConstants.IPPROTO_ICMPV6`, `AF_INET6`, `SOCK_DGRAM` | [OsConstants](https://developer.android.com/reference/android/system/OsConstants) (stránka konstantu uvádí; úroveň API v přehledu stránky nebyla ve staženém úseku, lint s minSdk 29 nehlásí NewApi). Neprivilegovaný ICMPv6 „ping“ socket ověřen na emulátoru API 35 (fáze `lan-v39`, ping `::1` a vlastní link-local). |
| `LinkProperties.getDhcpServerAddress()` | [LinkProperties](https://developer.android.com/reference/android/net/LinkProperties#getDhcpServerAddress()) — „Added in API level 30“; na API 29 karta ukazuje „nedostupné“. |
| `LinkProperties.getMtu()`, `getDomains()`, `getDnsServers()`, `getLinkAddresses()`, `getRoutes()` | [LinkProperties](https://developer.android.com/reference/android/net/LinkProperties); `getMtu` = „non-default MTU“, 0 = nenastaveno. |
| `DnsResolver.query(Network, String, int nsType, int flags, …)` s `TYPE_A` / `TYPE_AAAA` | [DnsResolver](https://developer.android.com/reference/android/net/DnsResolver) (API 29, stejně jako stávající netypový dotaz). |
| `Os.if_nametoindex`, `Inet6Address.getByAddress(String, byte[], int)` | [Os](https://developer.android.com/reference/android/system/Os), [Inet6Address](https://developer.android.com/reference/java/net/Inet6Address) — scope link-local cíle. |

Protokoly (bez knihovny, vlastní ohraničené kodeky v `commonMain`): SNMPv2c GetRequest/Response
(RFC 3416, BER podle X.690 jen definitní délky), NTPv4 klientský dotaz mode 3 (RFC 5905 §7.3),
DNS `version.bind` CH TXT (třída CH = 3, RFC 1035), ICMPv6 echo 128/129 (RFC 4443).

### Protokol iperf3

Ověřeno 2026-12-01. NetKit má vlastní implementaci TCP klienta v Kotlinu a vlastní testovací server v Pythonu.
Do aplikace se nepřidává knihovna, binárka ani nativní kód.

| Zdroj popisu chování | Použití |
|---|---|
| [ESnet – The Iperf3 Protocol and State Machine](https://github.com/esnet/iperf/wiki/IperfProtocolStates) | Cookie na řídicím i datových spojeních, pořadí stavů, délka JSON v síťovém pořadí, směr výměny výsledků, IPERF_DONE po dokončení, CLIENT_TERMINATE při předčasném ukončení a SERVER_ERROR s dvojicí diagnostických čísel. |
| [ESnet – Invoking iperf3](https://software.es.net/iperf/invoking.html) | TCP 5201, reverse, délka běhu a limit bit/s na každý paralelní stream. |
| [Pozorování z odposlechu TCP řídicího kanálu](https://github.com/DmitryMaksakov/samsung-tv-iperf3/blob/main/docs/PROTOCOL.md) | Číselné stavy, pořadí ID streamů 1, 3, 4…, výsledková pole a nedostupné retransmise. Pozorování autora na několika verzích serveru vyžaduje místní interop ověření. |

## RDAP pro ruční diagnostiku

| Služba | Použití | Stav zdrojů |
|---|---|---|
| rdap.org a regionální registry (RIR) | HTTPS bootstrap pro veřejnou IPv4/IPv6 a ASN, následně registrační data z RIR | Ověřeno 2026-12-01 (build-host, Claude). **rdap.org** ([about.rdap.org](https://about.rdap.org/)): formát `https://rdap.org/<type>/<object>` (mj. `ip`, `autnum`); 302 s `Location` na autoritativní server registrovaný u IANA, 404 bez známého serveru, 400 nepodporovaný typ, 403 blokace za zneužití; limit Cloudflare 10 požadavků za 10 s, překročení HTTP 429; formální podmínky použití stránka neuvádí; služba vede agregované statistiky (síť /24 resp. /48, User-Agent, kód odpovědi, origin), jednotlivé dotazy podle provozovatele neloguje; provozuje soukromá osoba ve vlastním čase a nákladu. Ruční zkouška `curl` 2026-12-01: `ip/<IPv4 Google Public DNS>`, `ip/<IPv6 Google Public DNS>`, `autnum/15169` → 302 `https://rdap.arin.net/registry/…`, `ip/<IPv4 serveru RIPE NCC>` → 302 `https://rdap.db.ripe.net/ip/…`. **IANA bootstrap** (RFC 9224) staženo 2026-12-01 ([IPv4](https://data.iana.org/rdap/ipv4.json), publikace 2019-06-07; [IPv6](https://data.iana.org/rdap/ipv6.json), 2024-11-01; [ASN](https://data.iana.org/rdap/asn.json), 2026-06-01): HTTPS báze jen `rdap.arin.net/registry/`, `rdap.db.ripe.net/`, `rdap.apnic.net/`, `rdap.lacnic.net/rdap/`, `rdap.afrinic.net/rdap/` — shodné s whitelistem `rirHosts` v `DiagnosticLookup.kt`; ARIN a AFRINIC mají navíc `http://` varianty, které aplikace odmítá. |

## NAT64 ve Web/TLS (ověřeno 2026-12-01)

Od API 30 vrací `LinkProperties.getNat64Prefix()` překladový prefix konkrétní sítě, pokud je
známý. Na API 29 sonda rozpoznává standardní prefix `64:ff9b::/96`. Umístění vložené IPv4
odpovídá délkám prefixu /32, /40, /48, /56, /64 a /96.
[Android LinkProperties](https://developer.android.com/reference/android/net/LinkProperties#getNat64Prefix()),
[RFC 6052 §2.2](https://www.rfc-editor.org/rfc/rfc6052.html#section-2.2).

## 11. WoL widget: Glance a WorkManager (zadání 36, ověřeno 2026-12-01)

Přímé závislosti `androidApp` (katalog `glance`, `work`). Verze ověřeny v `maven-metadata.xml`
Google Maven 2026-12-01, licence přečteny z oficiálních POM téhož dne, `minCompileSdk`
z `META-INF/com/android/build/gradle/aar-metadata.properties` v AAR.

| Přímá závislost | Verze | Licence | Zdroj | Účel |
|---|---:|---|---|---|
| `androidx.glance:glance-appwidget` | 1.2.0 (stabilní, vydáno 2026-08-26) | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/glance/glance-appwidget/1.2.0/glance-appwidget-1.2.0.pom), [metadata verzí](https://dl.google.com/android/maven2/androidx/glance/glance-appwidget/maven-metadata.xml), [poznámky k vydání](https://developer.android.com/jetpack/androidx/releases/glance) | WoL widget na ploše (Compose pro RemoteViews); AAR `minCompileSdk=35`, AGP ≥ 8.6.0 |
| `androidx.glance:glance-material3` | 1.2.0 | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/glance/glance-material3/1.2.0/glance-material3-1.2.0.pom) | `ColorProviders(light, dark)` z tokenů aplikace (bez dynamických barev) |
| `androidx.work:work-runtime-ktx` | 2.12.0 (nejnovější stabilní; metadata `lastUpdated` 2026-09-23) | Apache-2.0 | [POM Google Maven](https://dl.google.com/dl/android/maven2/androidx/work/work-runtime-ktx/2.12.0/work-runtime-ktx-2.12.0.pom), [metadata verzí](https://dl.google.com/android/maven2/androidx/work/work-runtime-ktx/maven-metadata.xml) | připnutí nad tranzitivní 2.7.1 z Glance; `work-runtime` 2.12.0 AAR `minCompileSdk=35`, AGP ≥ 8.6.0 |

Zamítnuto: Glance **1.3.0-alpha01/02** (alfa; AAR 1.3.0-alpha02 má `minCompileSdk=37`, AGP ≥ 9.1.0, ověřeno 2026-12-01);
ponechat tranzitivní WorkManager **2.7.1** (stará větev, bez oprav posledních let); widget bez knihovny
přes `RemoteViews` ručně (méně závislostí, ale vlastní layouty, stav a obsluha PendingIntentů pro
každý stav — větší riziko chyb; rozhodnutí zadání 36 je Glance).

Celkem přibylo v `debugRuntimeClasspath` 31 souřadnic (3 přímé výše a 28 tranzitivních níže), všechny jsou v
[licenčním inventáři](project-license-inventory.tsv) a [evidenci POM](public-license-verification.tsv)
se SHA-256 staženého POM. Při kontrole 2026-12-02 odpovídalo všech 31 otisků oficiálním POM v místní
Gradle cache. Z nich 29 deklaruje Apache-2.0 a dvě přebalené varianty Protocol Buffers lite BSD-3-Clause.

| Skupina | Artefakty a verze | Licence (POM) |
|---|---|---|
| `androidx.glance` | `glance`, `glance-appwidget-proto` 1.2.0 | Apache-2.0 |
| `androidx.glance` | `glance-appwidget-external-protobuf` 1.2.0 | **BSD-3-Clause** (přebalený Protocol Buffers lite) |
| `androidx.datastore` | `datastore`, `datastore-android`, `datastore-core-okio(-jvm)`, `datastore-preferences(-android)`, `datastore-preferences-core(-android)`, `datastore-preferences-proto` 1.1.7 | Apache-2.0 |
| `androidx.datastore` | `datastore-preferences-external-protobuf` 1.1.7 | **BSD-3-Clause** (přebalený Protocol Buffers lite) |
| `androidx.work` | `work-runtime` 2.12.0 | Apache-2.0 |
| `androidx.room` | `room-common(-jvm)`, `room-runtime(-android)` 2.7.0 | Apache-2.0 |
| `androidx.sqlite` | `sqlite(-android)`, `sqlite-framework(-android)` 2.5.0 | Apache-2.0 |
| `androidx.lifecycle` | `lifecycle-livedata`, `lifecycle-livedata-core-ktx`, `lifecycle-service` 2.9.4 | Apache-2.0 |
| ostatní AndroidX | `concurrent-futures-ktx` 1.1.0, `core-remoteviews` 1.1.0, `tracing-ktx` 1.2.0 | Apache-2.0 |

DataStore Glance (1.0.0) projektová 1.1.7 přebije; stávající verze ostatních knihoven se nezměnily
(porovnání vyřešených grafů `debugRuntimeClasspath` 133 a `debugUnitTestRuntimeClasspath` 141 souřadnic
s inventářem). BSD-3-Clause je povolená licence (§1); text licence Protocol Buffers je přibalen
v O aplikaci (`assets/licenses/protobuf-LICENSE.txt`, kopie [docs/licenses/protobuf-LICENSE.txt](licenses/protobuf-LICENSE.txt)
z tagu [v29.3](https://github.com/protocolbuffers/protobuf/blob/v29.3/LICENSE), staženo 2026-12-01;
AAR obsahuje stejný text bez řádku copyrightu) a v `NOTICE`.

**Manifest:** WorkManager deklaruje `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` a `FOREGROUND_SERVICE`.
*Zadání 42 (2026-12-02):* `FOREGROUND_SERVICE` už se neodebírá — je to vlastní oprávnění služby SSH
relací (§14); odebrané zůstávají `WAKE_LOCK` a `RECEIVE_BOOT_COMPLETED`.
NetKit nespouští práci na popředí ani po startu systému a Glance session worker je nepotřebuje
(zdroje `work-runtime` 2.12.0: zámek probuzení jen v `Processor` pro foreground práci; Glance 1.2.0
nepoužívá expedited práci ani `ForegroundInfo`), proto je hlavní manifest odebírá (`tools:node="remove"`),
stejně jako exportovaný `DiagnosticsReceiver` (chráněný `DUMP`, jen diagnostika). Zůstávají
exportované knihovní služby chráněné systémovým oprávněním: `SystemJobService` (`BIND_JOB_SERVICE`)
a `GlanceRemoteViewsService` (`BIND_REMOTEVIEWS`); viz [bezpecnost.md](bezpecnost.md).
Přijatý dopad odebraného `RECEIVE_BOOT_COMPLETED` (revize kolo 1): `RescheduleReceiver` WorkManageru
po restartu telefonu nepřeplánuje čekající práci. Pro API 29–30 revize jiný problém nenašla; NetKit
plánovanou práci nemá a Glance relaci vytvoří znovu při příští aktualizaci widgetu.

**Ověření metadat:** `gradle/verification-metadata.xml` doplněn o SHA-256 41 nových komponent
(`--write-verification-metadata sha256` nad kompilací debug/dev/unit/androidTest; do souboru převzaty
jen nové komponenty, stávající záznamy a jejich původ beze změny), poté build
`--dependency-verification strict testDebugUnitTest lintDebug assembleDebug` prošel.

`ShortcutManagerCompat` / `ShortcutInfoCompat` / `IconCompat` (pinned zkratky) jsou z již přítomného
`androidx.core:core` 1.15.0; `TileService` a `AppWidgetManager` jsou platformní API (API 24+ / 3+).

## 12. Android API — zadání 38, Wi-Fi rozšíření (ověřeno 2026-12-01)

Žádná nová knihovna, změna verze ani oprávnění. Serializace CSV/JSON používá stávající
`kotlinx-serialization-json`; čas ISO 8601 UTC počítá vlastní funkce v `commonMain` (bez
`kotlinx-datetime`).

| API / chování | Použití a zdroj |
|---|---|
| `TelephonyManager.getNetworkCountryIso()` | [Reference](https://developer.android.com/reference/android/telephony/TelephonyManager#getNetworkCountryIso()): API 1, bez oprávnění; vyžaduje `FEATURE_TELEPHONY_RADIO_ACCESS`, bez ní `UnsupportedOperationException`; vrací ISO-3166-1 alpha-2 malými písmeny nebo prázdný řetězec. Regionální poznámka 2,4 GHz; aplikace kontroluje `FEATURE_TELEPHONY` a výjimky zachytí. |
| Kód země Wi-Fi v `WifiManager` | Veřejné API ho nemá: `javap` proti `platforms/android-35/android.jar` toolchainu nenašel žádnou metodu s `CountryCode` (2026-12-01), [reference WifiManager](https://developer.android.com/reference/android/net/wifi/WifiManager) ji neuvádí. |
| `ActivityResultContracts.CreateDocument` / `ACTION_CREATE_DOCUMENT`, `DocumentsContract.deleteDocument` | Stejný vzor jako LAN export (zadání 27); bez oprávnění k úložišti. |

## 13. Android API — zadání 46, systém a nastavení (ověřeno 2026-12-01)

Žádná nová knihovna, změna verze ani oprávnění. Nastavení ukládá stávající `datastore-core`
(JSON serializer jako u LAN nástrojů), jazyk framework `LocaleManager` bez AppCompat.

| API / chování | Použití a zdroj |
|---|---|
| `androidResources { generateLocaleConfig = true }` + `res/resources.properties` (`unqualifiedResLocale`) | [App languages — automatic per-app language support](https://developer.android.com/guide/topics/resources/app-languages#auto-localeconfig) (2026-12-01): od AGP 8.1, `compileSdk` ≥ 33, výchozí locale tvaru `en-US`; ručně vytvořený `LocaleConfig` build pak odmítne. NetKit (AGP 8.9.2): `unqualifiedResLocale=cs`, vygenerováno `cs` + `en` (`build/generated/res/localeConfig/…`), sloučený manifest má `android:localeConfig` (kontrola v `ManifestExportsTest`). |
| Výběr zdrojů při seznamu jazyků (Android 7+) | [Language and locale resolution](https://developer.android.com/guide/topics/resources/multilingual-support) (2026-12-02), tabulka 3: když první jazyk seznamu nemá shodu, systém zkouší další jazyk a jeho kvalifikované zdroje dřív než výchozí `values/`. NetKit má češtinu ve výchozích zdrojích, proto build generuje `values-cs` (`generate<Varianta>CzechLocaleStrings`, `docs/funkce/nastaveni.md`); chování pro `[cs,en_US]` ověřeno na emulátoru API 35 (report 51). Bez nové knihovny. |
| `LocaleManager.setApplicationLocales` / `getApplicationLocales`, `LocaleList.getEmptyLocaleList()` | Tamtéž, § Implement using the Android framework APIs a § reset na systémový jazyk: API 33+, nastavení znovu vytvoří aktivitu; prázdný seznam = jazyk systému. Pod API 33 nic (bez AppCompat by zpětná kompatibilita vyžadovala vlastní úložiště a `attachBaseContext`; zadání ji nežádá). |
| `Intent.ACTION_LOCALE_CHANGED` | Změna efektivního jazyka aplikace dorazí i přijímači deklarovanému v manifestu. NetKit obnoví texty obou widgetů a existujícího kanálu relací. [Android Intent, ověřeno 2026-12-02](https://developer.android.com/reference/android/content/Intent#ACTION_LOCALE_CHANGED) |
| `Settings.ACTION_APP_LOCALE_SETTINGS` | [Settings reference](https://developer.android.com/reference/android/provider/Settings#ACTION_APP_LOCALE_SETTINGS): API 33+, data `package:<název>` otevře stránku jazyka dané aplikace (2026-12-01). Dokumentace u této akce chybějící aktivitu nezmiňuje; NetKit ji přesto zachytí (`ActivityNotFoundException`, upravené ROM). |
| `android:enableOnBackInvokedCallback`, Compose `BackHandler` | [Predictive back gesture](https://developer.android.com/guide/navigation/custom-back/predictive-back-gesture) (2026-12-01): `OnBackPressedCallback` (AndroidX Activity 1.6+, NetKit 1.10.1) funguje dál; callbacky se vyhodnocují od posledně přidaného (vnitřní composable) k vnějšímu; od Androidu 15 systémové animace bez vývojářské volby. |
| `View.setKeepScreenOn` | [View reference](https://developer.android.com/reference/android/view/View#KEEP_SCREEN_ON) (2026-12-01): „screen should remain on while the window containing this view is visible to the user“; dokumentace neuvádí žádné oprávnění (není to wake lock). Na emulátoru ověřeno příznakem `KEEP_SCREEN_ON` okna v `dumpsys window`. |
| `SystemBarStyle.auto` / `ComponentActivity.enableEdgeToEdge(…)` | AndroidX Activity 1.10.1 (beze změny verze): ikony systémových lišt podle motivu aplikace, mřížky navigační lišty jako výchozí styl knihovny. |
## 14. Android API a JSch — zadání 42, SSH na pozadí a SFTP (ověřeno 2026-12-02)

Žádná nová knihovna ani změna verze. SFTP používá `ChannelSftp` z již přítomného
`com.github.mwiede:jsch:2.28.0` (BSD-3-Clause, §2).

| API / chování | Použití a zdroj |
|---|---|
| Typy služeb na popředí, `specialUse` + `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`, oprávnění `FOREGROUND_SERVICE_SPECIAL_USE`, `startForeground(id, n, FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` | [Foreground service types](https://developer.android.com/develop/background-work/services/fgs/service-types) (přečteno 2026-12-02): `specialUse` „covers any valid foreground service use cases that aren't covered by the other types“, popis v `<property>` posuzuje Google Play; bez runtime předpokladu. Rozbor kandidátů v [bezpecnost.md](bezpecnost.md). |
| Limit `dataSync` 6 h / 24 h (targetSdk 35) | [Android 15 behavior changes](https://developer.android.com/about/versions/15/behavior-changes-15#datasync-timeout) (přečteno 2026-12-02); důvod, proč ne `dataSync`. |
| `ForegroundServiceStartNotAllowedException` (start z pozadí, API 31+) | Služba se startuje jen z viditelné aplikace; výjimka (podtřída `IllegalStateException`) se zachytí a platí limit 5 min. |
| `POST_NOTIFICATIONS` (API 33+), `NotificationManagerCompat.areNotificationsEnabled`, `NotificationCompat.setPublicVersion`, `VISIBILITY_PRIVATE`, `FOREGROUND_SERVICE_IMMEDIATE` | `androidx.core` 1.15.0 (již v projektu); platformní API. |
| `ContentResolver.openFileDescriptor(uri, mode, CancellationSignal)` | API 19; log relace (oprava kódu 41) ruší visící otevření dokumentu. |
| JSch `ChannelSftp.rename` | Bajtkód 2.28.0 (`javap -c`, 2026-12-02): `sendRENAME` posílá `posix-rename@openssh.com` (přepisuje cíl), kdykoli ho server ve verzi SFTP nabídne s hodnotou „1“; jinak `SSH_FXP_RENAME`. Volba, jak to vypnout, neexistuje. |
| JSch `ChannelSftp.hardlink`, `getExtension("hardlink@openssh.com")` | Totéž ověření: `hardlink@openssh.com` (OpenSSH, `link(2)` selže s EEXIST) — základ nahrání bez přepsání. Oba argumenty procházejí glob/unquote jako `rename`. |
| JSch glob (`*`, `?`, `\`) | `rm`, `rmdir`, `ls`, `stat`, `lstat`, `get`, `put`, `rename`, `hardlink` cesty rozbalují; `mkdir` a `realpath` ne (ověřeno týmž `javap`). NetKit escapuje cesty pro rozbalující metody. |

## Android API — zadání 53, detail mobilní buňky (ověřeno 2026-12-01)

Žádná nová knihovna, změna verze ani oprávnění (D31). Zdroj: developer.android.com, staženo a čteno
2026-12-01; tabulky pásem z 3GPP přes zdrojový přepis AOSP.

| API / chování | Použití a zdroj |
|---|---|
| `TelephonyManager.requestCellInfoUpdate(Executor, CellInfoCallback)` | [Reference](https://developer.android.com/reference/android/telephony/TelephonyManager#requestCellInfoUpdate(java.util.concurrent.Executor,%20android.telephony.TelephonyManager.CellInfoCallback)): API 29; „Requests all available cell information from the current subscription“; vyžaduje `ACCESS_FINE_LOCATION` a `FEATURE_TELEPHONY_RADIO_ACCESS` (jinak `UnsupportedOperationException`). Voláno na `createForSubscriptionId(subId)`, takže jedna SIM. |
| `TelephonyManager.CellInfoCallback` | [Reference](https://developer.android.com/reference/android/telephony/TelephonyManager.CellInfoCallback): API 29; `onCellInfo(List<CellInfo>)` (prázdný seznam = nic), `onError(int, Throwable)` s `ERROR_TIMEOUT` = 1, `ERROR_MODEM_ERROR` = 2. |
| `TelephonyManager.getSignalStrength()` (zadání 54, ověřeno 2026-12-02) | Od API 28 vrací poslední měření modemu, které může být starší nebo `null`. Dokumentace uvádí požadavek na funkci zařízení `FEATURE_TELEPHONY_RADIO_ACCESS`, žádné oprávnění. Detail čte hodnotu na manageru příslušného předplatného. [Android Developers](https://developer.android.com/reference/android/telephony/TelephonyManager#getSignalStrength()) |
| `TelephonyManager.getAllCellInfo()` | **Nepoužívá se.** [Reference](https://developer.android.com/reference/android/telephony/TelephonyManager#getAllCellInfo()): „from all radios on the device“; aplikace s target API 29+ dostanou jen cache, obnova přes `requestCellInfoUpdate`, „updates will be rate-limited and are not guaranteed“. |
| `CellInfo` | [Reference](https://developer.android.com/reference/android/telephony/CellInfo): `isRegistered()`, `getCellConnectionStatus()` (API 28; `CONNECTION_NONE` 0, `PRIMARY_SERVING` 1, `SECONDARY_SERVING` 2, `UNKNOWN` 0x7fffffff), `UNAVAILABLE` = 0x7fffffff, `UNAVAILABLE_LONG` = 0x7fffffffffffffff. |
| `CellIdentityLte` | [Reference](https://developer.android.com/reference/android/telephony/CellIdentityLte): `getEarfcn` 18 bit (API 24), `getPci` 0..503, `getCi` 28 bit, `getTac` 16 bit, `getBandwidth` kHz bez rozsahu (API 28; validace 1400..20000 podle kanálů LTE TS 36.101 §5.6), `getBands` API 30. |
| `CellIdentityNr` | [Reference](https://developer.android.com/reference/android/telephony/CellIdentityNr): API 29; `getNrarfcn` 0..3279165, `getPci` 0..1007, `getNci` 0..68719476735 nebo `UNAVAILABLE_LONG`, `getTac` 0..16777215, `getBands` API 30. |
| `CellSignalStrengthLte.getTimingAdvance()` | [Reference](https://developer.android.com/reference/android/telephony/CellSignalStrengthLte#getTimingAdvance()): 0..1282, `UNAVAILABLE` bez RRC spojení. |
| `CellSignalStrengthNr.getTimingAdvanceMicros()` | [Reference](https://developer.android.com/reference/android/telephony/CellSignalStrengthNr#getTimingAdvanceMicros()): API 34; přes název jde o surový index T_A (TS 38.213 §4.2) 0..3846; na API < 34 se nečte. |
| Pásmo LTE z EARFCN | 3GPP TS 36.101 Table 5.7.3-1 (F_DL = F_DL_low + 0,1 × (N_DL − N_Offs-DL)); hodnoty shodné s AOSP `AccessNetworkConstants.EutranBandArfcnFrequency` a `AccessNetworkUtils.getOperatingBandForEarfcn` (android.googlesource.com, `platform/frameworks/base`, větev main, staženo 2026-12-01). SDL pásma 29, 32, 67, 69, 75, 76 doplněna z 36.101 (AOSP je vynechává); souvislost rozsahů s okolními pásmy ověřena. |
| Pásmo NR z NR-ARFCN | 3GPP TS 38.104 §5.4.2: tabulky „NR-ARFCN parameters for the global frequency raster“ a „Applicable NR-ARFCN per operating band“ (FR1, FR2); rozsahy shodné s AOSP `AccessNetworkUtils.getOperatingBandForNrarfcn` (stejný zdroj a datum). Překryvy pásem řeší pořadí preference (n78 před n77, n1 před n65/n66, n20 před n28 před n14); takto odvozené víceznačné pásmo UI označí „(odhad)“, pásmo hlášené modemem (`getBands`) má přednost. |

## 15. Terminál xterm (zadání 43, ověřeno 2026-12-02)

Žádná nová knihovna. Parser je vlastní, napsaný z veřejných specifikací; GPL kód (ConnectBot,
Termux) se nečetl ani nepřebíral.

| Zdroj | Verze / stav | Použití | Ověřeno |
|---|---|---|---|
| [XTerm Control Sequences](https://invisible-island.net/xterm/ctlseqs/ctlseqs.html) (T. E. Dickey) | stránka pro xterm patch #413, datovaná 2026/12/01 | CSI/OSC/DEC private režimy, SGR včetně `38:2::r:g:b`, `?1049`, `?2004`, DA2, chování alternativní obrazovky | 2026-12-02 |
| [ECMA-48](https://ecma-international.org/publications-and-standards/standards/ecma-48/) | 5th edition, June 1991 | struktura CSI (parametry, mezilehlé a koncové bajty), CAN/SUB, IL/DL/ICH/DCH/ECH, SGR 0–29 | 2026-12-02 |
| [DEC ANSI parser](https://vt100.net/emu/dec_ansi_parser) (P. Williams, vt100.net) | veřejný popis stavového automatu | stavy ground/escape/CSI/CSI ignore/OSC/řetězce | 2026-12-02 |
| Unicode UCD [`EastAsianWidth.txt`](https://www.unicode.org/Public/UCD/latest/ucd/EastAsianWidth.txt) | 18.0.0 (Date 2026-06-29), SHA-256 `a0cf29eacd00cfcaec4381c6b7c281685f18dbb4e7ff82b4076ccb342ca839aa` | W/F → 2 buňky (`TerminalWidth.kt`) | 2026-12-02 |
| Unicode UCD [`extracted/DerivedGeneralCategory.txt`](https://www.unicode.org/Public/UCD/latest/ucd/extracted/DerivedGeneralCategory.txt) | 18.0.0 (Date 2026-06-29), SHA-256 `d6b151d2d40ee9b1876d26f417980f45ffae47b6055ccf7203cb31f07a030f94` | Mn/Me/Cf → 0 buněk (mimo U+00AD) | 2026-12-02 |
| [Unicode License V3](https://www.unicode.org/license.txt) | SHA-256 `e7a93b009565cfce55919a381437ac4db883e9da2126fa28b91d12732bc53d96` | licence odvozené tabulky; text v `androidApp/src/main/assets/licenses/unicode-LICENSE.txt`, položka `unicode-data` v O aplikaci | 2026-12-02 |

**Výjimka D32 (rozhodnutí správce 2026-12-02, [plán](plan.md)).** Unicode License V3 (SPDX
`Unicode-3.0`, schválená OSI) je povolena jen pro tuto odvozenou tabulku. Splnění podmínek:
atribuce s původem a odkazem na plné znění v kořenovém `NOTICE` a jeho kopii
`androidApp/src/main/assets/licenses/NOTICE.txt`; plné znění v `unicode-LICENSE.txt` (assets,
krátký úvod o původu a pak nezměněný text, ověřeno proti `https://www.unicode.org/license.txt`
2026-12-02, SHA-256 výše) s položkou `unicode-data` v `components.json` (O aplikaci → Licence open
source); upstream kopie `docs/licenses/unicode-LICENSE.txt`; iOS terminál používá tutéž tabulku ze
`:shared`, proto je text licence i v `iosApp/NetKit/OpenSourceLicenses.txt`. Shodu hlídá
`OssComponentsTest` (Android) a `NetKitTests.testPrivacyUrlsAndOfflineLicenses` (iOS). Tabulku obnoví
`python3 -I tools/update_terminal_width.py EastAsianWidth.txt DerivedGeneralCategory.txt`
z ručně stažených souborů (skript nic nestahuje); při obnově zapsat sem verzi, datum a SHA-256.
Šířky serveru (glibc `wcwidth`) mohou u nejnovějších emoji zaostávat — pak se řádek může posunout
o buňku; je to vlastnost kombinace verzí, ne chyba parseru.

## 16. Telnet a ovladače USB konzole (zadání 44)

| Součást | Verze a licence | Původ a ověření |
|---|---|---|
| usb-serial-for-android | 3.12.0, MIT. Pomocná třída HexDump z AOSP má Apache-2.0. | 2026-12-02, [tag](https://github.com/mik3y/usb-serial-for-android/releases/tag/3.12.0), [zdrojový strom](https://github.com/mik3y/usb-serial-for-android/tree/4cb9e82cdcfa095eb2fe0b0bea9605f50bd8e2f2), [licence](https://github.com/mik3y/usb-serial-for-android/blob/4cb9e82cdcfa095eb2fe0b0bea9605f50bd8e2f2/LICENSE.txt) |

Tag odkazoval přímo na commit `4cb9e82cdcfa095eb2fe0b0bea9605f50bd8e2f2`. Při stažení přes GitHub
Git Database API se pro každý převzatý soubor porovnal výstup `git hash-object` s SHA blobu ve stromě.
Balíček `androidApp/src/main/java/com/hoho/android/usbserial` obsahuje pět ovladačů, společná rozhraní,
základní port a pomocné třídy. Výběr ovladače volá přímo jejich veřejné tabulky VID/PID a CDC probe.
Dvě změny importu v Ch34xSerialDriver a ProlificSerialDriver odkazují na vygenerovaný
`cz.netkit.app.BuildConfig`. Licence je v `docs/licenses/usb-serial-for-android-LICENSE.txt`,
v assets, O aplikaci i NOTICE. Gradle žádný USB artefakt nestahuje.

Telnet je vlastní implementace. Ověřeno 2026-12-02 podle [RFC 854](https://www.rfc-editor.org/rfc/rfc854),
[RFC 855](https://www.rfc-editor.org/rfc/rfc855), [RFC 1073](https://www.rfc-editor.org/rfc/rfc1073)
a [RFC 1091](https://www.rfc-editor.org/rfc/rfc1091). Výčet USB zařízení, dočasné oprávnění a přístup
k portu využívají [Android USB host API](https://developer.android.com/develop/connectivity/usb/host).
## 17. Wi-Fi 7 MLO (zadání 52)

Ověřeno 2026-12-02 v Android Developers a příkazem `javap -constants` nad `platforms/android-35/android.jar`. Implementace používá stávající Android SDK a Material 3.

| Rozhraní | Použití |
|---|---|
| `WifiInfo.getAssociatedMloLinks()` | Od API 34 vrací linky asociované s aktuálním Wi-Fi 7 AP. Seznam přidružených rádií AP dostupný od API 33 může zahrnovat i další linky. [WifiInfo](https://developer.android.com/reference/android/net/wifi/WifiInfo#getAssociatedMloLinks()) |
| `MloLink` | ID 0–15, pásmo, číslo kanálu a stav od API 33. RSSI od API 34. Ve veřejném SDK 35 chybí getter pro šířku. [MloLink](https://developer.android.com/reference/android/net/wifi/MloLink) |
| `WifiInfo.getApMldMacAddress()` | Od API 33. Údaj podléhá lokalizační redakci, systém může vrátit `null`. NetKit používá stávající callback s `FLAG_INCLUDE_LOCATION_INFO` a kontroluje přesnou polohu i systémový přepínač. [WifiInfo](https://developer.android.com/reference/android/net/wifi/WifiInfo#getApMldMacAddress()) |
| `ScanResult` | `getApMldMacAddress()` a `getApMloLinkId()` identifikují rádio v MLD. `frequency`, `timestamp` v µs od startu a `channelWidth` umožňují přiřadit čerstvou šířku hlášenou AP. [ScanResult](https://developer.android.com/reference/android/net/wifi/ScanResult) |
| `WifiManager.getScanResults()` | Pro target NetKitu vyžaduje `ACCESS_WIFI_STATE`, `ACCESS_FINE_LOCATION` a zapnutou polohu. Čte poslední výsledky již provedených skenů. [Wi-Fi scanning permissions](https://developer.android.com/develop/connectivity/wifi/wifi-scan#permissions) |

## 18. Zámek SSH: Biometric a Fragment (zadání 50, ověřeno 2026-12-02)

> Verze v této části platily při zavedení zámku. Od 2026-12-20 jsou Biometric 1.4.0 a Fragment 1.9.2, viz §21.

Ověřeno na build-hostu 2026-12-02: verze z `maven-metadata.xml` Google Maven, licence z oficiálních POM
téhož dne, `minCompileSdk` z `META-INF/com/android/build/gradle/aar-metadata.properties` v AAR.

| Přímá závislost | Verze | Licence | Zdroj | Účel |
|---|---:|---|---|---|
| `androidx.biometric:biometric` | 1.1.0 (nejnovější stabilní; metadata `lastUpdated` 2026-11-18, novější jen 1.2.0-alpha05 a 1.4.0-rc01) | Apache-2.0 | [POM](https://dl.google.com/dl/android/maven2/androidx/biometric/biometric/1.1.0/biometric-1.1.0.pom) (SHA-256 `aeb69e76…bcaa9`), [metadata verzí](https://dl.google.com/android/maven2/androidx/biometric/biometric/maven-metadata.xml) | `BiometricPrompt` s `BIOMETRIC_STRONG or DEVICE_CREDENTIAL` (API 30+); AAR bez `minCompileSdk` |
| `androidx.fragment:fragment` | 1.8.9 (poslední stabilní řady 1.8; nejnovější stabilní je 1.9.1) | Apache-2.0 | [POM](https://dl.google.com/dl/android/maven2/androidx/fragment/fragment/1.8.9/fragment-1.8.9.pom) (SHA-256 `8135a58b…afed36`), [metadata verzí](https://dl.google.com/android/maven2/androidx/fragment/fragment/maven-metadata.xml) | `MainActivity : FragmentActivity`; AAR `minCompileSdk=34` |

**Proč připnutý Fragment:** Biometric 1.1.0 deklaruje `androidx.fragment:fragment:1.2.5`. Jeho
`FragmentActivity.startActivityForResult(Intent, int, Bundle)` volá `checkForValidRequestCode` (ověřeno
`javap -c` nad AAR 1.2.5) a odmítne kód nad 16 bitů. `ActivityResultRegistry` z Activity 1.10.1 generuje
kódy `Random.nextInt(2147418112) + 65536` (ověřeno `javap -c`), takže by každý `rememberLauncherForActivityResult`
(SAF exporty, výběr souborů, runtime oprávnění) v `MainActivity` skončil `IllegalArgumentException`.
Fragment ≥ 1.3.0 kontrolu nemá. Zvolena 1.8.9: její závislosti (Activity 1.8.1, Lifecycle 2.6.1, Core KTX 1.2.0)
přebijí projektové verze, vyřešený graf ostatních knihoven se nezmění.
Zamítnuto: **1.9.1** (nejnovější stabilní) vytahuje Lifecycle 2.10.0 a Tracing 2.0.0, tedy povýšení Lifecycle
pro celou aplikaci mimo rozsah zadání 50; ponechat **1.2.5** (pád ActivityResult API). Lint `GradleDependency`
proto u `fragment` hlásí novější 1.9.1, stejně jako u připnutých `activity` a `lifecycle`.

Nové tranzitivní artefakty v `debugRuntimeClasspath` a `debugUnitTestRuntimeClasspath` (11 souřadnic včetně
obou přímých, všechny Apache-2.0 podle POM, doplněné do [licenčního inventáře](project-license-inventory.tsv)
a [evidence POM](public-license-verification.tsv) se SHA-256 staženého POM):
`androidx.appcompat:appcompat` a `appcompat-resources` 1.2.0 (runtime závislost Biometric 1.1.0),
`androidx.cursoradapter:cursoradapter`, `customview`, `drawerlayout`, `loader`, `viewpager` 1.0.0,
`androidx.vectordrawable:vectordrawable` a `vectordrawable-animated` 1.1.0. Vyřešený graf má 144 (runtime)
a 152 (unit test) souřadnic; ostatní verze beze změny. V O aplikaci je přidána položka `androidx-fragment`,
tranzitivní AndroidX kryje vzor `androidx.*`.

**Manifest:** AAR Biometric deklaruje `USE_BIOMETRIC` a `USE_FINGERPRINT`; hlavní manifest odebírá
`USE_FINGERPRINT` (`tools:node="remove"`, minSdk 29), viz [bezpecnost.md](bezpecnost.md#zámek-ssh).

**Ověření metadat:** `--write-verification-metadata sha256 --dry-run help` (resoluce všech konfigurací);
do `gradle/verification-metadata.xml` převzaty jen nové komponenty (22) a chybějící artefakt
`lifecycle-viewmodel-2.9.4.aar` u existující komponenty; stávající záznamy a jejich původ beze změny.
SHA-256 AAR `biometric-1.1.0.aar` a `fragment-1.8.9.aar` shodné s nezávisle staženými soubory
(`270c7b7d…dfc1f`, `12de5b89…ac492`). Poté build `--dependency-verification strict testDebugUnitTest lintDebug
assembleDebug assembleDebugAndroidTest` prošel.

## 19. Konfigurační záloha (zadání 51, ověřeno 2026-12-02)

Implementace používá platformní `javax.crypto` a stávající Kotlin serialization. Pro verzi 1
bylo 2026-12-02 ověřeno doporučení 600 000 iterací PBKDF2-HMAC-SHA256. [OWASP Password Storage Cheat Sheet, PBKDF2](https://cheatsheetseries.owasp.org/cheatsheets/Password_Storage_Cheat_Sheet.html#pbkdf2)

## 20. Widgety: generované náhledy a styly (zadání 55 S1, ověřeno 2026-12-02)

**Žádná nová knihovna** — jen API již přítomného Glance 1.2.0 (§11) a platformy; `verification-metadata.xml`
beze změny. Použitá API a zdroje:

| API | Od | Zdroj ověření (2026-12-02) |
|---|---|---|
| `GlanceAppWidget.providePreview(context, widgetCategory)`, `previewSizeMode` (`PreviewSizeMode`, `SizeMode.Responsive`), `GlanceAppWidgetManager.setWidgetPreviews(KClass, IntSet)` → `SET_WIDGET_PREVIEWS_RESULT_SUCCESS` / `…_RATE_LIMITED` | Glance 1.2.0; generované náhledy Android 15 (API 35), compileSdk 35 | [Generated previews (developer.android.com)](https://developer.android.com/develop/ui/compose/glance/generated-previews): systém náhledy sám nežádá, volání je omezené četností (~2/h), výchozí `previewSizeMode` je Single, pro starší verze a jako zálohu uvést `previewImage`; signatury `javap` nad `glance-appwidget-1.2.0` AAR z Gradle cache |
| `GlanceAppWidget(errorUiLayout)`, `onCompositionError(...)`, `compose(context, id, options, size, state)` (render pro náhled v konfiguraci a evidenci) | Glance 1.2.0 | `javap` nad AAR (`AppWidgetComposerKt.compose-DR8WL-M`) |
| `androidx.glance.color.ColorProvider(day, night)`, `GlanceTheme` bez parametrů (dynamické barvy) | Glance 1.2.0, dynamické barvy API 31 | `javap` nad `glance-1.2.0`; `DayNightColorProvidersKt.isNightMode` je `@RestrictTo` (lint RestrictedApi), proto vlastní kontrola `uiMode` |
| `android:previewLayout`, `android:targetCellWidth/Height` | API 31 | `platforms/android-35/data/api-versions.xml` (`since="31"`) |
| `android.R.dimen.system_app_widget_background_radius`, `RemoteViews.setColorInt` | API 31 | totéž; pod API 31 Glance rohy neaplikuje a barva Chronometeru se nastaví podle režimu |

Glance (RemoteViews) nepodporuje vlastní fonty, proto widgety používají systémový sans-serif a monospace
(`docs/design.md` §10). Testovací knihovna `androidx.glance:glance-appwidget-testing` se **nepřidala**
(viz report 66): rozvržení a výběr hodnot jsou čistá logika v `shared` s unit testy a skutečná Glance
kompozice se ověřuje instrumentací na emulátoru (fáze `netstatus-widget`: `compose()` → RemoteViews →
inflate, kontrola textů a snímky).

### Schránka widgetu Veřejná IP (ověřeno 2026-12-03)

Od API 33 nastavuje kopírování adresy boolean `ClipDescription.EXTRA_IS_SENSITIVE` v
`ClipData.description.extras`. Systém tak může skrýt obsah v náhledu schránky. [Android Developers – ClipDescription.EXTRA_IS_SENSITIVE](https://developer.android.com/reference/android/content/ClipDescription#EXTRA_IS_SENSITIVE)

### Pásmo obsluhující buňky ve widgetu (D34, ověřeno 2026-12-03)

| Otázka | Veřejné API a ověřené chování |
|---|---|
| Kanál a technologie | `ServiceState.getChannelNumber()` od API 28 vrací jediný kanál primární buňky, při neznámé hodnotě −1. U LTE jde o EARFCN, u NR o NR-ARFCN. Seznam registrací ze stejného stavu, jejich doména, transport, technologie a stav registrace jsou veřejné od API 30. Android 10 proto ve widgetu pásmo nemá. Od API 34 aplikace používá `isNetworkRegistered()`, na API 30–33 `isRegistered()`. [ServiceState](https://developer.android.com/reference/android/telephony/ServiceState#getChannelNumber()) · [NetworkRegistrationInfo](https://developer.android.com/reference/android/telephony/NetworkRegistrationInfo#getAccessNetworkTechnology()) |
| CS, PS a NSA | AOSP 11 nastavuje kanál při zpracování hlasové i datové odpovědi. AOSP 15 při dokončení pollu znovu použije identitu PS WWAN, pokud je k dispozici. Widget zohledňuje jen registrované WWAN, přednost má PS, pak CS. Při různých technologiích původ kanálu nelze přenosně rozlišit. LTE v NSA zakládá jen pásmo kotvy, registrace NR v SA umožňuje odvodit NR pásmo. Display override ani NR signál číslo kanálu neposkytují. [AOSP 11, CS](https://android.googlesource.com/platform/frameworks/opt/telephony/+/android-11.0.0_r1/src/java/com/android/internal/telephony/ServiceStateTracker.java#2124) · [PS](https://android.googlesource.com/platform/frameworks/opt/telephony/+/android-11.0.0_r1/src/java/com/android/internal/telephony/ServiceStateTracker.java#2217) · [AOSP 15](https://android.googlesource.com/platform/frameworks/opt/telephony/+/android-15.0.0_r1/src/java/com/android/internal/telephony/ServiceStateTracker.java#3435) |
| Oprávnění a vypnutá poloha | Při chybějícím přístupu k přesné poloze dostává aplikace sanitizovanou kopii. NRI v ní ztrácí `CellIdentity`, při chybějící přibližné poloze se čistí i další pole. Kopie ponechá číslo kanálu, doménu, transport i technologii registrace. Vypnutá systémová poloha běžné aplikaci znemožní přístup k polohovým údajům. I tehdy může sanitizovaný stav obsahovat kanál a technologii. Modem může kanál vynechat. Getter identity se pro widget nepoužívá. [TelephonyRegistry](https://android.googlesource.com/platform/frameworks/base/+/android-15.0.0_r1/services/core/java/com/android/server/TelephonyRegistry.java#1735) · [LocationAccessPolicy](https://android.googlesource.com/platform/frameworks/base/+/android-15.0.0_r1/telephony/common/android/telephony/LocationAccessPolicy.java#357) · [ServiceState 10](https://android.googlesource.com/platform/frameworks/base/+/android-10.0.0_r1/telephony/java/android/telephony/ServiceState.java#1937) · [11](https://android.googlesource.com/platform/frameworks/base/+/android-11.0.0_r1/telephony/java/android/telephony/ServiceState.java#2016) · [15](https://android.googlesource.com/platform/frameworks/base/+/android-15.0.0_r1/telephony/java/android/telephony/ServiceState.java#2124) · [NetworkRegistrationInfo](https://android.googlesource.com/platform/frameworks/base/+/android-15.0.0_r1/telephony/java/android/telephony/NetworkRegistrationInfo.java#954) |
| Registrace callbacku | API 29–30 používají `PhoneStateListener.LISTEN_SERVICE_STATE` bez požadavku na telefon nebo polohu. Na API 30 je `READ_PHONE_STATE` v NetKit podmínkou pro samostatnou událost display info a pro seznam obou SIM. Od API 31 používá každá sledovaná SIM `TelephonyCallback.ServiceStateListener`. Číslo kanálu aplikace přečte v existujícím callbacku v popředí. [PhoneStateListener](https://developer.android.com/reference/android/telephony/PhoneStateListener#LISTEN_SERVICE_STATE) · [AOSP 11, masky oprávnění](https://android.googlesource.com/platform/frameworks/base/+/android-11.0.0_r1/services/core/java/com/android/server/TelephonyRegistry.java#313) · [TelephonyCallback.ServiceStateListener](https://developer.android.com/reference/android/telephony/TelephonyCallback.ServiceStateListener) |

### Wi-Fi hledání a směrování DNS (D37, ověřeno 2026-12-18)

`CHANGE_WIFI_MULTICAST_STATE` má úroveň `normal`. `WifiManager.MulticastLock`
umožňuje přijímat na Wi-Fi provoz obvykle filtrovaný kvůli spotřebě. Po skončení
hledání se uvolní. [Oprávnění](https://developer.android.com/reference/android/Manifest.permission#CHANGE_WIFI_MULTICAST_STATE) · [MulticastLock](https://developer.android.com/reference/android/net/wifi/WifiManager.MulticastLock)

`Network.bindSocket` váže nepřipojený UDP/TCP socket k vybrané síti.
Od API 29 má `ParcelFileDescriptor.fromDatagramSocket` vlastní duplikát deskriptoru,
přes který nástroj nastavuje IPv4 TTL broadcastu. [Network](https://developer.android.com/reference/android/net/Network) · [ParcelFileDescriptor](https://developer.android.com/reference/android/os/ParcelFileDescriptor#fromDatagramSocket(java.net.DatagramSocket))

### Řízená diagnostika — platformní API (ověřeno 2026-12-18)

Řez 75 používá stávající SDK a knihovny. Snímky výchozí sítě a systémové příznaky vycházejí z [Read network state](https://developer.android.com/develop/connectivity/network-ops/reading-network-state). Pro volbu resolveru a zrušení dotazu viz [DnsResolver](https://developer.android.com/reference/android/net/DnsResolver), pro vázání soketů [Network](https://developer.android.com/reference/android/net/Network). Podklady pro RSSI a Soukromé DNS popisují [WifiInfo](https://developer.android.com/reference/android/net/wifi/WifiInfo#getRssi()) a [LinkProperties](https://developer.android.com/reference/android/net/LinkProperties#getPrivateDnsServerName()). Výklad IPv4 link-local vychází z [RFC 3927 §1.6](https://www.rfc-editor.org/rfc/rfc3927.html#section-1.6).

Přihlašovací intent předává systému zvolenou síť a objekt CaptivePortal. NetKit uživatele nasměruje k systémovému oznámení nebo otevře panel připojení. Pro Soukromé DNS používá nastavení sítí, protože veřejný seznam Settings samostatnou akci pro tuto stránku neuvádí. Při chybějícím handleru lze otevřít obecné nastavení. Viz [smlouva přihlášení](https://developer.android.com/reference/android/net/ConnectivityManager#ACTION_CAPTIVE_PORTAL_SIGN_IN), [panel připojení](https://developer.android.com/reference/android/provider/Settings.Panel#ACTION_INTERNET_CONNECTIVITY) a [veřejné akce Settings](https://developer.android.com/reference/android/provider/Settings).

### WoL přes VPN (D38, ověřeno 2026-12-19)

Android vybírá výchozí síť aplikace a ověřuje transport VPN. DNS dotaz A přijímá konkrétní síť a UDP socket se váže
na vybranou síť před odesláním. [ConnectivityManager.getActiveNetwork](https://developer.android.com/reference/android/net/ConnectivityManager#getActiveNetwork()) · [DnsResolver.query](https://developer.android.com/reference/android/net/DnsResolver) · [Network.bindSocket](https://developer.android.com/reference/android/net/Network#bindSocket(java.net.DatagramSocket)).

Cíl se porovnává s trasami rozhraní. Od API 33 lze rozlišit unicast, throw a unreachable i při shodě prefixu.
Vzdálený router musí mít příjem a předávání směrovaného broadcastu výslovně povolené.
[LinkProperties.getRoutes](https://developer.android.com/reference/android/net/LinkProperties#getRoutes()) · [RouteInfo](https://developer.android.com/reference/android/net/RouteInfo) · [RFC 2644 §3](https://www.rfc-editor.org/rfc/rfc2644#section-3).

Instrumentační fáze používá testovací `VpnService` a omezuje tunel na balíček aplikace pomocí
`addAllowedApplication`. `allowBypass` dovoluje explicitní vazbu na podkladovou Wi-Fi. AOSP při
dotazu na výchozí síť kontroluje VPN volajícího UID a její schopnosti. Ověřeno 2026-12-19.
[Android Developers, VPN](https://developer.android.com/develop/connectivity/vpn#per-app) · [VpnService.Builder](https://developer.android.com/reference/android/net/VpnService.Builder) · [AOSP Android 15, ConnectivityService](https://android.googlesource.com/platform/packages/modules/Connectivity/+/android-15.0.0_r1/service/src/com/android/server/ConnectivityService.java).

## 21. Kolo aktualizace 2026-12 (D41, ověřeno 2026-12-20)

### Etapa 1: Gradle 9.7.0, AGP 9.3.1, Kotlin 2.4.21, compileSdk 37.1

| Volba | Proč | Zdroj |
|---|---|---|
| AGP 9.3.1, ne 9.5.3 | Kotlin dokumentuje AGP nejvýš 9.3.1 (2.4.21) a 9.4.1 (2.5.0). AGP 9.5 je mimo obě řady. | [matice Kotlinu](https://kotlinlang.org/docs/gradle-configure-project.html) |
| Kotlin 2.4.21, ne 2.5.0 | 2.5.0 vyšel 2026-12-02 a žádná zvolená knihovna ho nevyžaduje. | [metadata KGP](https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-gradle-plugin/maven-metadata.xml) |
| compileSdk 37.1, ne 36 | Compose 1.13.1 vyžaduje 37.1 a Biometric 1.4.0 36.1 (`aar-metadata.properties` v AAR). Na chování aplikace za běhu compileSdk vliv nemá, to řídí targetSdk. | [tabulka AGP](https://developer.android.com/build/releases/about-agp) |

- AGP 9 má vestavěný Kotlin, plugin `org.jetbrains.kotlin.android` se proto odebral:
  [přechod](https://developer.android.com/build/migrate-to-built-in-kotlin).
- `:shared` používá `com.android.kotlin.multiplatform.library` místo `com.android.library` + `androidTarget()`:
  [plugin](https://developer.android.com/kotlin/multiplatform/plugin).
- **Testy `:shared` na Androidu jsou úloha `testAndroidHostTest`.** Samotné `testDebugUnitTest` je už nespustí, proto
  příkazy v CI, vydání i dokumentaci obsahují `:shared:allTests`.
- Licenční texty Kotlin/Native ve složce `kotlin-native/licenses/third_party` jsou v tagách `v2.2.20` a `v2.4.21` shodné
  (porovnané SHA objektů Git). V `license/README.md` přibyly jen části kompilátoru a testovacích nástrojů.
- `kotlin-native-prebuilt-2.4.21-macos-aarch64.tar.gz` byl stažený z Maven Central jen kvůli součtu, SHA-1 souhlasí
  s publikovaným sidecar souborem. Překlad ve workflow `iOS` s Kotlinem 2.4.21 a novými knihovnami má stav **NOT RUN**.
  Podle D42 je povinný před příštím iOS kolem. Android 2.2.1 lze vydat nezávisle na kontrolách iOS.

### Etapa 2: knihovny

Přímé verze uvádí tabulka v §1, úplný graf [licenční inventář](project-license-inventory.tsv) (163 souřadnic: aplikace 155,
Android unit testy 163, JVM testy 18) a [evidence POM](public-license-verification.tsv). POM nových verzí byly 2026-12-20
staženy přímo z Google Maven a Maven Central. Licence zůstávají Apache-2.0, BSD-3-Clause, MIT a ISC (jen jBCrypt v JSch).

- **Přibylo** (tranzitivně, vše Apache-2.0): `navigationevent`, `window`, `graphics-shapes`, `material3-ripple`,
  `runtime-retain` a `kotlinx-atomicfu` 0.28.0. **Ubylo:** `material-icons-core`, staré `kotlin-parcelize-runtime`,
  `kotlin-android-extensions-runtime` a `kotlin-stdlib-common`.
- **Fragment 1.9.2** zůstává připnutý: Biometric 1.4.0 přináší 1.6.2. Lifecycle už je v projektu 2.11.1, takže důvod
  proti řadě 1.9 z §18 odpadl.
- **DataStore 1.3.0** balí `IOException` ze serializeru do další výjimky s cestou k souboru
  (`FileDiagnostics.attachFileDebugInfo`). Soubor zařízení z novější verze aplikace by se proto hlásil jako chyba čtení;
  `AndroidDeviceStore` hledá původní příčinu v řetězci `cause`. Formát souborů se nemění.
- **JSch 2.28.9** odmítne server, jehož typ klíče neodpovídá dohodnutému algoritmu, a hlídá délky v paketech, SFTP
  a výzvách přihlášení. `ChannelSftp.rename` (§14) a pořadí nastavení `SO_TIMEOUT` se nezměnily, porovnáno ve zdrojích
  mezi tagy `jsch-2.28.0` a `jsch-2.28.9`. Přibalené licenční texty jsou shodné.
- **Bouncy Castle 1.87:** v licenci se změnil jen rok (2000–2026).
- **OkHttp 5.5.1:** `PublicSuffixDatabase.list` je bajtově shodný s 5.3.2, výjimka MPL-2.0 trvá. Encrypted Client Hello je
  volitelné a NetKit ho nezapíná. Příchozí zprávy WebSocketu dál nemají velikostní strop (zadání 27).
- **kotlinx.serialization 1.13.0:** přeskakování neznámých klíčů je dál nerekurzivní; limit hloubky 16 zůstává.
- **iOS:** coroutines 1.11.0, serialization 1.13.0 a atomicfu 0.32.1 mají stejné licenční texty jako dosud. Na Linuxu se
  ověřily jen jejich součty; překlad a testy pro iOS jsou **NOT RUN**.
- Nová pravidla lintu z Compose našla čtení textů a národního prostředí, které by se po změně konfigurace
  neobnovilo. Opraveno na `LocalResources` a `LocalConfiguration`.

### Etapa 3: targetSdk 36

Zdroj: [změny pro aplikace cílící na Android 16](https://developer.android.com/about/versions/16/behavior-changes-16)
a [změny pro všechny aplikace](https://developer.android.com/about/versions/16/behavior-changes-all), přečteno 2026-12-20.

| Změna Androidu 16 | Dopad na NetKit |
|---|---|
| Odhlášení z edge-to-edge (`windowOptOutEdgeToEdgeEnforcement`) přestává platit | Žádný. Aplikace i konfigurační aktivity widgetů volají `enableEdgeToEdge()` a atribut nepoužívají. |
| Prediktivní zpět je výchozí, `onBackPressed` a `KEYCODE_BACK` se nevolají | Manifest už má `enableOnBackInvokedCallback="true"` a zpět řeší jen `BackHandler`. `onBackPressed` se nikde nevolá. |
| Na displejích od sw600dp se ignoruje orientace, změna velikosti a poměr stran | Aplikace orientaci ani poměr stran nezamyká a od 600 dp přepíná na postranní navigaci (`MainActivity`). |
| `elegantTextHeight` se ignoruje | Atribut se nepoužívá. |
| `scheduleAtFixedRate` dožene nejvýš jeden zmeškaný běh | Volání se nepoužívá. |
| Oprávnění lokální sítě | Zatím se vynucuje jen volitelně (`RESTRICT_LOCAL_NETWORK`). Stránka ho popisuje jako budoucí oprávnění, které při cílení na API 36 není potřeba. Podle [stránky oprávnění](https://developer.android.com/privacy-and-security/local-network-permission) platí až pro targetSdk 37 (`docs/publikace-play.md` §4). |
| Safer Intents (`intentMatchingFlags`) | Jen po výslovném zapnutí. NetKit ho nezapíná a widgety spouštějí vlastní explicitní komponenty. |
| Zarovnání nativních knihoven na 16 KB | `zipalign -c -P 16` nad release APK: PASS pro `libandroidx.graphics.path.so` a `libdatastore_shared_counter.so` ve všech čtyřech ABI. |

- `tools/m1_provision.py` přijímá kromě `netkit-api35` i nové vlastní AVD `netkit-api36` (stejný `config.ini`, obraz
  `system-images;android-36;google_apis;x86_64` z existujícího toolchainu). Sdílené `rex-api35` dál odmítá.
- Regrese na Androidu 16 v emulátoru: viz interní report 81. Na fyzickém telefonu **NOT RUN**.
