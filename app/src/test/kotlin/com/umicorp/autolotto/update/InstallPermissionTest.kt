package com.umicorp.autolotto.update

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class InstallPermissionTest {

    // Play 프로텍트가 이 권한을 가진 사이드로드 APK를 "유해한 앱 차단됨"으로 막는다(2026-12-13 Y700 실측).
    @Test fun manifestDoesNotRequestInstallPackages() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertFalse(manifest.contains("android.permission.REQUEST_INSTALL_PACKAGES"))
    }
}
