import java.net.URI
import java.time.Duration
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.room)
}

val debugApi = providers.gradleProperty("teaformDebugApi").orElse("http://10.0.2.2:3001/")
val releaseLocalApi = providers.gradleProperty("teaformReleaseLocalApi").orNull?.let(::URI)
val localHosts = setOf("10.0.2.2", "127.0.0.1", "localhost")
require(releaseLocalApi == null || (
    releaseLocalApi.scheme == "http" && releaseLocalApi.host in localHosts && releaseLocalApi.path == "/" &&
        releaseLocalApi.userInfo == null && releaseLocalApi.query == null && releaseLocalApi.fragment == null
)) { "teaformReleaseLocalApi must be a local HTTP origin ending with /" }

val signingFile = File(providers.systemProperty("user.home").get(), ".teaform/keystore.properties")
val signingProperties = Properties()
if (signingFile.isFile) signingFile.inputStream().use(signingProperties::load)
val signingKeys = mapOf(
    "storeFile" to "TEAFORM_KEYSTORE",
    "storePassword" to "TEAFORM_STORE_PASSWORD",
    "keyAlias" to "TEAFORM_KEY_ALIAS",
    "keyPassword" to "TEAFORM_KEY_PASSWORD",
)
val releaseSigning = signingKeys.mapValues { (property, environment) ->
    if (signingFile.isFile) signingProperties.getProperty(property)
    else providers.environmentVariable(environment).orNull
}
val hasSigning = signingFile.isFile || releaseSigning.values.any { it != null }
require(!hasSigning || releaseSigning.values.all { !it.isNullOrBlank() }) {
    "Set all four release signing values in $signingFile or the environment"
}
val keystoreExists = hasSigning && rootProject.file(checkNotNull(releaseSigning["storeFile"])).isFile

android {
    namespace = "ru.teaform.app"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "ru.teaform.app"
        minSdk = 26
        targetSdk = 37
        versionCode = 2
        versionName = "0.2.0"
    }

    if (keystoreExists) {
        signingConfigs.create("release") {
            storeFile = rootProject.file(checkNotNull(releaseSigning["storeFile"]))
            storePassword = releaseSigning["storePassword"]
            keyAlias = releaseSigning["keyAlias"]
            keyPassword = releaseSigning["keyPassword"]
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystoreExists) signingConfig = signingConfigs.getByName("release")
            if (releaseLocalApi != null) applicationIdSuffix = ".smoke"
            val api = releaseLocalApi?.toString() ?: "https://teaform.ru/api/"
            buildConfigField("String", "API_URL", "\"$api\"")
        }
        debug {
            val url = URI(debugApi.get())
            val local = url.host in localHosts
            val allowed = url.host != null && (url.scheme == "https" || (url.scheme == "http" && local))
            require(allowed && url.userInfo == null && url.query == null && url.fragment == null && url.path.endsWith("/")) {
                "teaformDebugApi must be an HTTPS or local HTTP URL ending with /"
            }
            buildConfigField("String", "API_URL", "\"$url\"")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    bundle { language { enableSplit = false } }
    testOptions { unitTests.isIncludeAndroidResources = true }
    sourceSets.getByName("test").resources.directories.add("schemas")
    if (releaseLocalApi != null) sourceSets.getByName("release").res.srcDir("src/debug/res")
}

room { schemaDirectory("$projectDir/schemas") }

dependencies {
    implementation(project(":speech"))
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.compose.icons)
    implementation(libs.activity.compose)
    implementation(libs.browser)
    implementation(libs.coil.compose)
    implementation(libs.navigation)
    implementation(libs.room.runtime)
    implementation(libs.work)
    implementation(libs.okhttp)
    implementation(libs.serialization)
    implementation(libs.coroutines)
    implementation(libs.graphics.path)
    implementation(libs.lifecycle.runtime)
    ksp(libs.room.compiler)

    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.test)
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.test.core)
    testImplementation(libs.mockwebserver)
}

val verifyDictionaries = tasks.register<Exec>("verifyDictionaries") {
    val api = rootProject.layout.projectDirectory.dir("../tea-taste-api")
    val site = rootProject.layout.projectDirectory.dir("../tea-taste-frontend")
    onlyIf("sibling API and site repositories exist") {
        listOf(api, site).all { it.asFile.resolve(".git").exists() }
    }
    commandLine("node", rootProject.file("tools/export-app-data.cjs"), api.asFile, "--site=${site.asFile}", "--check")
}

val verifyTeaMap = tasks.register<Exec>("verifyTeaMap") {
    val site = rootProject.layout.projectDirectory.dir("../tea-taste-frontend")
    onlyIf("sibling site repository exists") { site.asFile.resolve(".git").exists() }
    commandLine("node", rootProject.file("tools/export-tea-map.cjs"), site.asFile, "--check")
}

tasks.named("check") { dependsOn(verifyDictionaries, verifyTeaMap) }
tasks.named("lint") { dependsOn(verifyDictionaries, verifyTeaMap) }


val sdk = configurations.create("robolectricSdk")
dependencies { add(sdk.name, libs.robolectric.sdk) }
val offlineSdk = tasks.register<Copy>("prepareRobolectricSdk") {
    from(sdk)
    into(layout.buildDirectory.dir("robolectric-sdk"))
}
tasks.withType<Test>().configureEach {
    dependsOn(offlineSdk)
    systemProperty("robolectric.offline", "true")
    systemProperty("robolectric.dependency.dir", layout.buildDirectory.dir("robolectric-sdk").get().asFile.absolutePath)
    systemProperty("robolectric.logging.enabled", "false")
    timeout.set(Duration.ofMinutes(5))
    useJUnit {
        if (name == "integrationTest") includeCategories("ru.teaform.app.data.RealApi")
        else excludeCategories("ru.teaform.app.data.RealApi")
    }
}

tasks.register<Test>("integrationTest") {
    group = "verification"
    description = "Runs the Room and HTTP integration tests against the throwaway local TeaForm API."
    val debug = tasks.named<Test>("testDebugUnitTest").get()
    dependsOn(debug.taskDependencies.getDependencies(debug))
    classpath = debug.classpath
    testClassesDirs = debug.testClassesDirs
    workingDir = debug.workingDir
    inputs.property("integrationServer", providers.environmentVariable("TEAFORM_INTEGRATION_URL").orElse(""))
    outputs.upToDateWhen { false }
    doFirst {
        require(providers.environmentVariable("TEAFORM_INTEGRATION_URL").isPresent) {
            "Run node tools/run-integration.cjs to start the disposable local API."
        }
    }
}
