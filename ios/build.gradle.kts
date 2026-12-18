// The iPhone app. It compiles the Android app's own screens (picked below) against Compose Multiplatform; what those
// screens ask of Android is answered by the small stand-ins in src/iosMain/kotlin/shims. See ios/README.md.
plugins {
    kotlin("multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
}

val appScreens by tasks.registering(Sync::class) {
    from(rootProject.file("app/src/main/java")) {
        listOf(
            "KBoardApp", "KBoardTheme", "StudioLook", "StudioComponents", "StudioAudio", "HomeScreen", "TableChrome",
            "TableSettings", "PlayTableView", "BoardDrawing", "XiangqiNotation", "FlightBoard", "FlightMotion", "FlightDie",
            "FlightGeometry", "ScoreSheet", "LocalScores", "Profile", "ProfileFields", "BackgroundSlots", "AccountField",
            "DealHome", "DealTables", "DealRulesEditors", "CardDrawing", "ChipDrawing", "FeltKit", "BlackjackScreen",
            "HoldemScreen", "ZhajinhuaScreen", "DoudizhuScreen", "AiSettings",
        ).forEach { include("com/kc/board/ui/$it.kt") }
        include("com/kc/board/net/ComputerPace.kt", "com/kc/board/net/RoomModel.kt", "com/kc/board/online/AiModels.kt")
    }
    into(layout.buildDirectory.dir("appScreens"))
}

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.executable { entryPoint = "com.kc.board.main" }
    }
    sourceSets {
        iosMain {
            kotlin.srcDir(appScreens)
            dependencies {
                implementation(project(":shared"))
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation("org.jetbrains.compose.ui:ui-backhandler:1.9.3")
            }
        }
    }
    compilerOptions {
        optIn.addAll(
            "androidx.compose.ui.ExperimentalComposeUiApi", "kotlinx.cinterop.ExperimentalForeignApi",
            "kotlinx.cinterop.BetaInteropApi", "kotlin.experimental.ExperimentalNativeApi",
        )
    }
}
