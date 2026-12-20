package com.kc.board.shared

import com.kc.board.BuildConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/** The web page shows [BuildInfo.versionName]; it is written by hand and once stayed behind for six releases. */
class BuildInfoTest {
    @Test fun versionIsTheOneOfThisApp() = assertEquals(BuildConfig.VERSION_NAME, BuildInfo.versionName)
}
