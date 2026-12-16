plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }
android {
 namespace = "com.xiaoli.manager"
 compileSdk = 35
 buildToolsVersion = "35.0.0"
 defaultConfig { applicationId = "com.xiaoli.manager"; minSdk = 26; targetSdk = 35; versionCode = 2; versionName = "1.1-dev" }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
 kotlinOptions { jvmTarget = "17" }
}
dependencies { testImplementation("junit:junit:4.13.2") }
dependencies {
    implementation("com.android.tools.build:apksig:8.7.3")
    implementation("org.smali:baksmali:2.5.2")
    implementation("org.smali:smali:2.5.2") { exclude(group = "org.antlr", module = "antlr"); exclude(group = "org.antlr", module = "stringtemplate") }
}

tasks.withType<Test>().configureEach {
    if (name == "testDebugUnitTest") {
        dependsOn("assembleDebug")
        inputs.file(layout.buildDirectory.file("outputs/apk/debug/app-debug.apk"))
    }
}
