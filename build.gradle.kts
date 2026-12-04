// Top-level build file where you can add configuration options common to all sub-projects/modules.
// Usamos una versión más nueva de Kotlin, necesaria para la librería de login de Firebase
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.20")
    }
}
plugins {
    alias(libs.plugins.android.application) apply false
    id("com.google.gms.google-services") version "4.6.0" apply false
}
