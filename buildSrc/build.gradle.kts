plugins {
    `kotlin-dsl`
    kotlin("plugin.serialization") version embeddedKotlinVersion
}

dependencies {
    // Precompiled scripts apply these plugins without their own version declarations.
    implementation(libs.gradle)
    implementation(libs.serialization.gradle)
    implementation(libs.serialization.json)
    implementation(libs.android.gradle)
    implementation(libs.ksp.gradle)
}
