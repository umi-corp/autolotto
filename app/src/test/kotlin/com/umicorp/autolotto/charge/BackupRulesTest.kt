package com.umicorp.autolotto.charge

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** AC4-4: 기기 이전·백업으로 충전 비밀번호가 담긴 암호화 저장소가 새 기기로 옮겨지지 않는다. */
class BackupRulesTest {
    @Test
    fun `cloud backup and device transfer both exclude app data`() {
        val manifest = File("src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android:dataExtractionRules=\"@xml/data_extraction_rules\""))

        val rules = File("src/main/res/xml/data_extraction_rules.xml").readText()
        for (section in listOf("cloud-backup", "device-transfer")) {
            val body = rules.substringAfter("<$section>").substringBefore("</$section>")
            for (domain in listOf("root", "file", "database", "sharedpref", "external")) {
                assertTrue("$section excludes $domain", body.contains("<exclude domain=\"$domain\" path=\".\" />"))
            }
        }
    }
}
