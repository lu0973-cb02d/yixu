plugins {
    kotlin("multiplatform")
    id("com.android.library")
}

kotlin {
    jvm("desktop") {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
    if (providers.gradleProperty("kboard.ios").isPresent) {
        iosArm64()
        iosSimulatorArm64()
    }
    androidTarget {
        compilations.all {
            compileTaskProvider.configure {
                compilerOptions {
                    jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
                }
            }
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(kotlin("stdlib"))
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

android {
    namespace = "com.kc.board.shared"
    compileSdk = 36
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    defaultConfig {
        minSdk = 23
    }
}

/**
 * Whole games between computers take most of an hour on a small machine and matter only after a change to how the
 * computers play, so `desktopTest` leaves them out and `strengthTest` runs just these.
 */
val strengthTests = listOf("*StrengthTest", "*XiangqiFormulaTest", "*XiangqiReplayTest")
val desktopTest = tasks.named<Test>("desktopTest") { filter { strengthTests.forEach(::excludeTestsMatching) } }
tasks.register<Test>("strengthTest") {
    group = "verification"
    description = "Plays the computers against each other and against the ones of earlier versions."
    val quick = desktopTest.get()
    testClassesDirs = quick.testClassesDirs
    classpath = quick.classpath
    filter { strengthTests.forEach(::includeTestsMatching) }
    testLogging { showStandardStreams = true }
}
