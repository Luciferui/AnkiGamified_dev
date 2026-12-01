plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

dependencies {
    implementation(libs.androidx.sqlite.bundled)
    implementation(libs.jsoup)
    compileOnly(libs.zstd.jni)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.zstd.jni)
}

tasks.test {
    useJUnit()
    systemProperty("sample.deck.path", rootProject.file("../tests/fixtures/sample_deck.apkg").absolutePath)
}
