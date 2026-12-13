package io.github.pintofi.beanbook.core.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppReleaseUpdateTest {

    private val armSha = "d4cf948057e999dd4e7be6307d3dfd4ca4a90f3255ddd6d380b32cb3a66c0998"
    private val x86Sha = "7112f161e5b3d491f3f98ba9f1d70d26e6e06a91198248f0aa1e384b71770d5a"
    private val uniSha = "e64d0f432ceccaccd778c4ecceb70d02b37481281a47b774215477038253866f"

    private fun sampleReleaseJson(
        tag: String = "cn-v1.0.8.2",
        draft: Boolean = false,
        prerelease: Boolean = false,
        includeDigests: Boolean = true,
        includeChecksums: Boolean = true,
        apkHost: String = "github.com",
    ): String {
        val digestArm = if (includeDigests) "\"digest\": \"sha256:$armSha\"," else ""
        val digestX86 = if (includeDigests) "\"digest\": \"sha256:$x86Sha\"," else ""
        val digestUni = if (includeDigests) "\"digest\": \"sha256:$uniSha\"," else ""
        val base = "https://$apkHost/ooobread/beanbook/releases/download/$tag"
        val checksumAsset = if (includeChecksums) {
            """,
            {
                "name": "checksums.txt",
                "size": 297,
                "browser_download_url": "https://github.com/ooobread/beanbook/releases/download/$tag/checksums.txt"
            }
            """.trimIndent()
        } else {
            ""
        }
        return """
        {
            "tag_name": "$tag",
            "name": "Beanbook CN v1.0.8.2",
            "draft": $draft,
            "prerelease": $prerelease,
            "published_at": "2026-12-13T08:00:00Z",
            "html_url": "https://github.com/ooobread/beanbook/releases/tag/$tag",
            "body": "### Highlights\n- In-app updates\n- Chinese UI",
            "assets": [
                {
                    "name": "beanbook-cn-1.0.8.2-arm64-v8a-debug.apk",
                    "size": 90000000,
                    "browser_download_url": "$base/beanbook-cn-1.0.8.2-arm64-v8a-debug.apk"
                },
                {
                    "name": "beanbook-cn-1.0.8.2-arm64-v8a.apk",
                    "size": 89078861,
                    $digestArm
                    "browser_download_url": "$base/beanbook-cn-1.0.8.2-arm64-v8a.apk"
                },
                {
                    "name": "beanbook-cn-1.0.8.2-x86_64.apk",
                    "size": 131229000,
                    $digestX86
                    "browser_download_url": "$base/beanbook-cn-1.0.8.2-x86_64.apk"
                },
                {
                    "name": "beanbook-cn-1.0.8.2-universal.apk",
                    "size": 177963285,
                    $digestUni
                    "browser_download_url": "$base/beanbook-cn-1.0.8.2-universal.apk"
                }
                $checksumAsset
            ]
        }
        """.trimIndent()
    }

    @Test
    fun `version comparison strips cn-v prefix and refuses equal or older versions`() {
        assertTrue(AppReleaseUpdate.isNewer("1.0.8.1", "cn-v1.0.8.2"))
        assertTrue(AppReleaseUpdate.isNewer("1.0.8.2", "cn-v1.0.8.10"))
        assertTrue(AppReleaseUpdate.isNewer("1.0.8", "cn-v1.0.8.1"))
        assertTrue(AppReleaseUpdate.isNewer("1.0.8.9", "v1.0.9"))
        assertFalse(AppReleaseUpdate.isNewer("1.0.8.2", "cn-v1.0.8.2"))
        assertFalse(AppReleaseUpdate.isNewer("1.0.8.2", "cn-v1.0.8.1"))
        assertFalse(AppReleaseUpdate.isNewer("1.0.8.2", "cn-v1.0.8"))
        assertFalse(AppReleaseUpdate.isNewer("1.0.8.1", "cn-v1.0.9-rc1"))
        assertNull(AppVersion.parseOrNull("beta"))
    }

    @Test
    fun `parses latest release and chooses matching arm64 apk over debug and universal`() {
        val release = AppReleaseUpdate.parseGitHubLatest(
            sampleReleaseJson(),
            listOf("arm64-v8a", "armeabi-v7a"),
        ).getOrThrow()

        assertEquals("cn-v1.0.8.2", release.tagName)
        assertEquals("1.0.8.2", release.version)
        assertEquals("beanbook-cn-1.0.8.2-arm64-v8a.apk", release.apk.name)
        assertEquals("arm64-v8a", release.apk.abiLabel)
        assertEquals(armSha, release.apk.apiSha256)
        assertEquals(89078861L, release.apk.sizeBytes)
        assertEquals(
            "https://github.com/ooobread/beanbook/releases/download/cn-v1.0.8.2/checksums.txt",
            release.checksumsUrl,
        )
    }

    @Test
    fun `selects x86_64 apk when emulator prefers x86_64 and falls back to universal otherwise`() {
        val x86Release = AppReleaseUpdate.parseGitHubLatest(
            sampleReleaseJson(),
            listOf("x86_64", "arm64-v8a"),
        ).getOrThrow()
        assertEquals("beanbook-cn-1.0.8.2-x86_64.apk", x86Release.apk.name)

        val fallback = AppReleaseUpdate.parseGitHubLatest(
            sampleReleaseJson(),
            listOf("armeabi-v7a"),
        ).getOrThrow()
        assertEquals("beanbook-cn-1.0.8.2-universal.apk", fallback.apk.name)
    }

    @Test
    fun `rejects draft, prerelease, untrusted host, and releases without checksums`() {
        assertTrue(AppReleaseUpdate.parseGitHubLatest(sampleReleaseJson(draft = true), listOf("arm64-v8a")).isFailure)
        assertTrue(
            AppReleaseUpdate.parseGitHubLatest(sampleReleaseJson(prerelease = true), listOf("arm64-v8a")).isFailure,
        )
        assertTrue(
            AppReleaseUpdate.parseGitHubLatest(
                sampleReleaseJson(apkHost = "evil.example.com"),
                listOf("arm64-v8a"),
            ).isFailure,
        )
        assertTrue(
            AppReleaseUpdate.parseGitHubLatest(
                sampleReleaseJson(includeDigests = false, includeChecksums = false),
                listOf("arm64-v8a"),
            ).isFailure,
        )
    }

    @Test
    fun `parses checksums and refuses mismatch between api digest and checksums file`() {
        val checksums = """
            $armSha  beanbook-cn-1.0.8.2-arm64-v8a.apk
            $uniSha *./beanbook-cn-1.0.8.2-universal.apk
            $x86Sha  ../evil.apk
        """.trimIndent()
        val parsed = AppReleaseUpdate.parseChecksums(checksums)
        assertEquals(armSha, parsed["beanbook-cn-1.0.8.2-arm64-v8a.apk"])
        assertEquals(uniSha, parsed["beanbook-cn-1.0.8.2-universal.apk"])
        assertNull(parsed["../evil.apk"])

        val release = AppReleaseUpdate.parseGitHubLatest(sampleReleaseJson(), listOf("arm64-v8a")).getOrThrow()
        assertEquals(armSha, AppReleaseUpdate.resolveExpectedSha256(release.apk, checksums).getOrThrow())

        val tamperedChecksums = "${"0".repeat(64)}  beanbook-cn-1.0.8.2-arm64-v8a.apk\n"
        assertTrue(AppReleaseUpdate.resolveExpectedSha256(release.apk, tamperedChecksums).isFailure)
    }

    @Test
    fun `url allowlist enforces https and exact trusted hosts`() {
        assertTrue(
            AppReleaseUpdate.isAllowedUrl(
                "https://release-assets.githubusercontent.com/file.apk",
                AppReleaseUpdate.DOWNLOAD_HOSTS,
            ),
        )
        assertFalse(
            AppReleaseUpdate.isAllowedUrl(
                "http://github.com/ooobread/beanbook/releases/download/cn-v1.0.8.2/app.apk",
                AppReleaseUpdate.DOWNLOAD_HOSTS,
            ),
        )
        assertFalse(
            AppReleaseUpdate.isAllowedUrl(
                "https://github.com.evil.example/app.apk",
                AppReleaseUpdate.DOWNLOAD_HOSTS,
            ),
        )
        assertFalse(
            AppReleaseUpdate.isAllowedUrl(
                "https://user@github.com/app.apk",
                AppReleaseUpdate.DOWNLOAD_HOSTS,
            ),
        )
    }

    @Test
    fun `formats download sizes clearly`() {
        assertEquals("85.0 MB", AppReleaseUpdate.formatBytes(89_078_861L))
        assertEquals("512 KB", AppReleaseUpdate.formatBytes(524_288L))
    }
}
