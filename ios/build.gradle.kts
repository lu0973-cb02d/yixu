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
            "TableSettings", "PlayTableView", "RestingPulse", "BoardDrawing", "XiangqiNotation", "FlightBoard", "FlightMotion", "FlightDie",
            "FlightGeometry", "ScoreSheet", "LocalScores", "Profile", "ProfileFields", "ShortTextField", "BackgroundSlots", "AccountField",
            "DealHome", "DealTables", "DealRulesEditors", "CardDrawing", "ChipDrawing", "FeltKit", "BlackjackScreen",
            "HoldemScreen", "ZhajinhuaScreen", "DoudizhuScreen", "MahjongScreen", "TileDrawing", "AiSettings", "AccountScreens", "RoomsScreen", "RoomsLobby",
            "RoomsWidgets", "RoomDealTable", "RoomSoundChanges", "RoomInviteInbox", "RoomQrCodec", "RoomQrWidgets", "LanRoomDetails",
            "PartyScreens", "PartyOnlineScreens", "PartyEmpty", "PartyStore", "PlayerProfileEditor", "PhotoRecipe", "TableSayings",
            "StickerPictures", "StickerScreens",
        ).forEach { include("com/kc/board/ui/$it.kt") }
        listOf("RoomController", "RoomAuthority", "PartyController", "InternetTransport", "LanEndpoint", "InboundGuard", "BleFraming")
            .forEach { include("com/kc/board/net/$it.kt") }
        listOf("AccountModels", "AccountStore", "ServerConfig", "OnlineApi", "OnlineRooms", "AiModels", "AiOpponents", "StickerBox")
            .forEach { include("com/kc/board/online/$it.kt") }
    }
    into(layout.buildDirectory.dir("appScreens"))
}

/**
 * The Android app's own tests: what holds on Android has to hold here. Two are left out: one needs a Java QR reader, and
 * the program that runs these tests has no version number for the other to look at.
 */
val appTests by tasks.registering(Sync::class) {
    from(rootProject.file("app/src/test/java")) { exclude("**/QrCodeZxingTest.kt", "**/BuildInfoTest.kt") }
    into(layout.buildDirectory.dir("appTests"))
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
                implementation("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.9.5")
            }
        }
        iosTest {
            kotlin.srcDir(appTests)
            dependencies {
                implementation(kotlin("test"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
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

// The connection tests look for a server of ours on the Mac; the simulator passes on only what carries this prefix.
tasks.withType<org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeSimulatorTest>().configureEach {
    listOf("KBOARD_TEST_PORT", "KBOARD_TEST_PIN", "KBOARD_TEST_INVITE")
        .forEach { name -> System.getenv(name)?.let { environment("SIMCTL_CHILD_$name", it) } }
    testLogging { showStandardStreams = true; exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
