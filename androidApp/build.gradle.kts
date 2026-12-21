import com.android.build.api.artifact.SingleArtifact
import java.util.Properties

plugins {
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
}
/** Release version; versionCode = major*10000 + minor*100 + patch (docs/distribuce.md §2). */
val netkitVersion = "2.2.1"
val netkitVersionCode = netkitVersion.split('.').map(String::toInt).let { (major, minor, patch) ->
    require(minor in 0..99 && patch in 0..99) { "minor and patch must be 0..99" }
    major * 10000 + minor * 100 + patch
}

/**
 * Web base of the update check and project page (D17): `https://www.<domain>/netkit`, without a
 * trailing slash; `latest.json` lives at `<base>/latest.json`. The committed value is a placeholder:
 * debug/dev builds then compile with the update check off, a release build refuses to build
 * (see `checkReleaseConfig`). `-PnetkitAllowPlaceholderWeb=true` lets a local release build through
 * for an R8 test on the emulator; CI never passes it (release.yml).
 */
val netkitWebBase: String = providers.gradleProperty("netkitWebBase").get().trim()
val netkitSourceUrl: String = providers.gradleProperty("netkitSourceUrl").get().trim()
val netkitAllowPlaceholderWeb = providers.gradleProperty("netkitAllowPlaceholderWeb").map { it == "true" }.getOrElse(false)
val httpsUrl = Regex("^https://[a-z0-9]([a-z0-9-]*[a-z0-9])?(\\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+(/[A-Za-z0-9._~-]+)*$")
require(httpsUrl.matches(netkitWebBase)) { "netkitWebBase must be https://<lowercase host>[/path] without a trailing slash" }
require(httpsUrl.matches(netkitSourceUrl)) { "netkitSourceUrl must be https://<lowercase host>[/path] without a trailing slash" }
/** Reserved names (RFC 2606/6761) and template markers are placeholders, never a real web. */
val netkitWebConfigured = netkitWebBase.removePrefix("https://").substringBefore('/').let { host ->
    host.split('.').last() !in setOf("invalid", "test", "example", "localhost", "local") &&
        host.removePrefix("www.") !in setOf("example.com", "example.net", "example.org")
}

android {
    namespace = "cz.netkit.app"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "cz.netkit.app"
        val testSuite = providers.gradleProperty("netkitTestSuite").getOrElse("m1")
        require(testSuite in setOf("m1", "wol")) { "netkitTestSuite must be m1 or wol" }
        testInstrumentationRunner = if (testSuite == "wol")
            "cz.netkit.app.test.NetKitInstrumentation"
        else "cz.netkit.app.test.M1Instrumentation"
        minSdk = 29
        targetSdk = 36
        versionCode = netkitVersionCode
        versionName = netkitVersion
        buildConfigField("String", "UPDATE_BASE_URL", "\"$netkitWebBase\"")
        buildConfigField("boolean", "UPDATE_CONFIGURED", netkitWebConfigured.toString())
        buildConfigField("String", "SOURCE_URL", "\"$netkitSourceUrl\"")
    }
    // Release signing (D11): only from a local, git-ignored keystore.properties in the repo root.
    // Without it assembleRelease still succeeds and produces an unsigned APK (CI, R8 tests).
    val keystoreFile = rootProject.file("keystore.properties")
    val releaseSigning = if (keystoreFile.isFile) {
        val props = Properties().apply { keystoreFile.inputStream().use { load(it) } }
        // Keys of keystore.properties, in this order; the values never leave that local file.
        val (file, storeSecret, alias, keySecret) = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")
            .map { key -> props.getProperty(key) ?: error("keystore.properties: missing $key") }
        signingConfigs.create("release") {
            storeFile = rootProject.file(file)
            storePassword = storeSecret
            keyAlias = alias
            keyPassword = keySecret
        }
    } else null
    buildTypes {
        // Instrumentation and unit tests keep the plain debug variant (cz.netkit.app).
        debug { versionNameSuffix = "-debug" }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = releaseSigning
        }
        // Phone test builds (D21): installed next to the release app, debug-signed.
        create("dev") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".dev"
            versionNameSuffix = "-dev"
            matchingFallbacks += listOf("debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    // Per-app language (zadání 46 §1, Android 13+): AGP generates the LocaleConfig from the res/values-*
    // locales; the default (unqualified) locale is Czech, see src/main/res/resources.properties.
    // Czech texts stay in values/; generateCzechLocaleStrings adds a values-cs copy (see below).
    androidResources { generateLocaleConfig = true }
    // The dependency block is encrypted for Google only; an APK from GitHub has no use for it.
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    packaging.resources {
        // OSGi bundle descriptors are not consumed by Android; keep library licenses.
        excludes += "META-INF/versions/*/OSGI-INF/MANIFEST.MF"
        merges += setOf("META-INF/LICENSE*", "META-INF/NOTICE*")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
}
kotlin { jvmToolchain(21) }

/**
 * Czech is the unqualified default (values/), English is values-en. With a locale list such as
 * per-app language cs + system en_US = [cs,en_US], Android 15 resolves every string that has no
 * cs-qualified entry from values-en: a recreated activity (language switch, rotation) showed English
 * although the app language was Czech (zadání 46, emulator API 35). This task copies every
 * translatable string, plural and string array of src/main/res/values into a generated values-cs, so
 * Czech has an explicit locale match. values/ stays the only source; non-translatable entries (app_name,
 * overridden by the dev build type) are not copied. Checked by CzechLocaleResourcesTest.
 */
@CacheableTask
abstract class CzechLocaleStrings : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction fun generate() {
        val tools = "http://schemas.android.com/tools"
        val factory = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            setFeature("http://apache.org/xml/features/disallow-doctype-decl", true)
        }
        val out = factory.newDocumentBuilder().newDocument()
        val root = out.createElement("resources")
        root.setAttributeNS("http://www.w3.org/2000/xmlns/", "xmlns:tools", tools)
        out.appendChild(root)
        root.appendChild(out.createComment(" Generated by generateCzechLocaleStrings from src/main/res/values; do not edit. "))
        for (file in sources.files.sortedBy { it.name }) {
            val nodes = factory.newDocumentBuilder().parse(file).documentElement.childNodes
            for (index in 0 until nodes.length) {
                val node = nodes.item(index) as? org.w3c.dom.Element ?: continue
                if (node.tagName in setOf("string", "plurals", "string-array") && node.getAttribute("translatable") != "false") {
                    root.appendChild(out.importNode(node, true))
                }
            }
        }
        val directory = outputDir.get().asFile
        directory.deleteRecursively()
        val target = File(directory, "values-cs/netkit_cs_strings.xml").apply { parentFile.mkdirs() }
        javax.xml.transform.TransformerFactory.newInstance().newTransformer().apply {
            setOutputProperty(javax.xml.transform.OutputKeys.ENCODING, "utf-8")
            setOutputProperty(javax.xml.transform.OutputKeys.INDENT, "yes")
        }.transform(javax.xml.transform.dom.DOMSource(out), javax.xml.transform.stream.StreamResult(target))
    }
}
androidComponents {
    onVariants { variant ->
        val task = tasks.register<CzechLocaleStrings>("generate${variant.name.replaceFirstChar(Char::uppercase)}CzechLocaleStrings") {
            sources.from(fileTree("src/main/res/values") { include("*.xml") })
        }
        variant.sources.res?.addGeneratedSourceDirectory(task, CzechLocaleStrings::outputDir)
    }
}

/** D17: a release must carry the real web base; a placeholder would ship a dead update check. */
val checkReleaseConfig by tasks.registering {
    val configured = netkitWebConfigured
    val allowed = netkitAllowPlaceholderWeb
    val base = netkitWebBase
    doLast {
        if (!configured && !allowed) throw GradleException(
            "netkitWebBase is a placeholder ($base); set the real web in gradle.properties (D17). " +
                "Local R8 test only: -PnetkitAllowPlaceholderWeb=true")
    }
}
tasks.configureEach { if (name == "preReleaseBuild") dependsOn(checkReleaseConfig) }
/**
 * ManifestExportsTest reads the merged manifests (zadání 36, revize kolo 1–2) of every unit test task
 * (debug, dev, release). They are declared inputs taken from the AGP artifact `MERGED_MANIFEST`, so
 * the producing tasks run first and a changed manifest re-runs the test. Debug and dev are always
 * checked. The release manifest needs the real web (checkReleaseConfig) or the local placeholder escape,
 * so it is added only with `-PnetkitRequireReleaseManifest=true` (release workflow); then the test
 * fails when it is missing instead of skipping it.
 */
val mergedManifests = mutableMapOf<String, Provider<RegularFile>>()
androidComponents {
    onVariants { variant -> mergedManifests[variant.name] = variant.artifacts.get(SingleArtifact.MERGED_MANIFEST) }
}
val requireReleaseManifest = providers.gradleProperty("netkitRequireReleaseManifest").map { it == "true" }.getOrElse(false)
val checkedManifestVariants = listOf("debug", "dev") + if (requireReleaseManifest) listOf("release") else emptyList()
/** Configuration-cache safe: holds only the variant names, file providers and the flag, no script reference. */
class MergedManifestArgs(
    @get:Input val variants: List<String>,
    @get:Internal val files: List<Provider<RegularFile>>,
    @get:Input val requireRelease: Boolean,
) : CommandLineArgumentProvider {
    override fun asArguments(): Iterable<String> = listOf(
        "-Dnetkit.mergedManifests=" + variants.zip(files).joinToString(",") { (name, file) -> "$name=${file.get().asFile.path}" },
        "-Dnetkit.requireReleaseManifest=$requireRelease")
}
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    val variants = checkedManifestVariants.toList()
    val artifacts = mergedManifests
    val manifests = variants.map { name -> providers.provider { artifacts.getValue(name) }.flatMap { it } }
    inputs.files(manifests).withPropertyName("mergedManifests").withPathSensitivity(PathSensitivity.RELATIVE)
    // ManifestExportsTest compares the manifest with the permission table of docs/bezpecnost.md (zadání 42).
    inputs.file(rootProject.layout.projectDirectory.file("docs/bezpecnost.md")).withPropertyName("securityDoc")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    jvmArgumentProviders += MergedManifestArgs(variants, manifests, requireReleaseManifest)
}
tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    useTestNG()
    // Reproducible native diagnostics; production classification must not depend on these texts.
    environment("LC_ALL", "C")
    inputs.file(rootProject.file("tools/testsrv/m1_fixture.py")).withPropertyName("sshTunnelFixture")
    inputs.property("sshTunnelIntegration", providers.environmentVariable("NETKIT_TEST_SSH_FIXTURE").orElse(""))
    // UdpServicesFixtureTest runs this loopback fixture; a change to it must rerun the tests.
    inputs.file(rootProject.file("tools/testsrv/udp_services.py")).withPropertyName("udpServicesFixture")
}

dependencies {
    implementation(libs.jsch)
    implementation(libs.biometric)
    // MainActivity is a FragmentActivity (BiometricPrompt); pinned over biometric's fragment 1.6.2.
    implementation(libs.fragment)
    implementation(libs.bcprov)
    // Speed test: HTTPS (LibreSpeed) and WebSocket (NDT7) bound to the Wi-Fi Network.
    implementation(libs.okhttp)
    testImplementation(kotlin("test-testng"))
    testImplementation(libs.testng)
    testImplementation(libs.coroutines.test)
    implementation(libs.coroutines.core)
    implementation(libs.serialization.json)
    implementation(libs.datastore.core)
    // Also compile-visible so lint can resolve the removed manifest receiver.
    implementation(libs.profileinstaller)
    implementation(project(":shared"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.viewmodel)
    // WoL home-screen widget (zadání 36 §2.6); WorkManager pinned over Glance's transitive 2.7.1.
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)
    implementation(libs.work.runtime.ktx)
}
