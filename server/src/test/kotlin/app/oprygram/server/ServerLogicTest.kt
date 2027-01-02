package app.oprygram.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ServerLogicTest {
    @Test fun usernameValidation() {
        assertNull(Validation.username("black_01"))
        assertNotNull(Validation.username("ab"))
        assertNotNull(Validation.username("bad name"))
        assertNotNull(Validation.username("кириллица"))
    }

    @Test fun passwordValidation() {
        assertNull(Validation.password("12345678"))
        assertNotNull(Validation.password("short"))
        assertNotNull(Validation.password("x".repeat(73)))
    }

    @Test fun displayNameAndBioValidation() {
        assertNull(Validation.displayName("Black User"))
        assertNotNull(Validation.displayName("x".repeat(65)))
        assertNull(Validation.bio("Коллекционер редких подарков DamonGram"))
        assertNotNull(Validation.bio("x".repeat(301)))
    }

    @Test fun fileNameValidationBlocksTraversal() {
        assertTrue(Validation.fileName("0123456789abcdef0123456789abcdef.png"))
        assertFalse(Validation.fileName("../etc/passwd"))
        assertFalse(Validation.fileName("0123456789abcdef0123456789abcdef.png/../x"))
    }

    @Test fun sniffDetectsRealTypesAndDocuments() {
        val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
        assertEquals("png", sniffType(png)?.ext)
        assertEquals("json", sniffType("  {\"v\":\"5.0\"}".toByteArray())?.ext)
        assertNull(sniffType("<script>alert(1)</script>".toByteArray(), allowDocuments = true))
        assertNull(sniffType(ByteArray(0), allowDocuments = true))
        val pdf = "%PDF-1.7\n...".toByteArray()
        assertEquals("pdf", sniffType(pdf, allowDocuments = true)?.ext)
        assertNull(sniffType(pdf, allowDocuments = false))
    }

    @Test fun rateLimiterBlocksAfterLimit() {
        val rl = RateLimiter(maxHits = 3, windowMs = 1000)
        repeat(3) { assertTrue(rl.allow("ip", now = 0)) }
        assertFalse(rl.allow("ip", now = 10))
        assertTrue(rl.allow("ip", now = 2000))
    }

    @Test fun otpGenerationAndHashing() {
        val code = generateOtpCode()
        assertTrue(Regex("^[0-9]{6}$").matches(code))
        val h1 = sha256Hex(code)
        val h2 = sha256Hex(code)
        assertEquals(64, h1.length)
        assertTrue(constantTimeEquals(h1, h2))
        assertNotEquals(h1, sha256Hex("000000".takeIf { it != code } ?: "111111"))
    }

    @Test fun recoveryKeyGenerationAndNormalization() {
        val k1 = generateRecoveryKey()
        val k2 = generateRecoveryKey()
        assertTrue(Regex("^OPRY-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}-[A-Z2-9]{4}$").matches(k1))
        assertNotEquals(k1, k2)
        assertEquals(normalizeRecoveryKey(k1), normalizeRecoveryKey(" ${k1.lowercase().replace("-", " ")} "))
        assertEquals(sha256Hex(normalizeRecoveryKey(k1)), sha256Hex(normalizeRecoveryKey(k1.lowercase())))
    }

    @Test fun clientIpExtractionRespectsTrustProxyAndPreventsSpoofing() {
        assertEquals("10.0.0.1", extractClientIp("10.0.0.1", "1.2.3.4", trustProxy = false))
        assertEquals("1.2.3.4", extractClientIp("10.0.0.1", "1.2.3.4", trustProxy = true))
        // Спуфинг заголовка клиентом: доверяем последнему (правому) хопу от reverse proxy
        assertEquals("203.0.113.9", extractClientIp("10.0.0.1", "6.6.6.6, 203.0.113.9", trustProxy = true))
        assertEquals("10.0.0.1", extractClientIp("10.0.0.1", "   ", trustProxy = true))
    }

    @Test fun parseDatabaseUrlConvertsPostgresUriToJdbc() {
        val parsed = parseDatabaseUrl("postgresql://myuser:p%40ss@ep-test.neon.tech:5432/neondb?sslmode=require")
        assertNotNull(parsed)
        assertEquals("jdbc:postgresql://ep-test.neon.tech:5432/neondb?sslmode=require", parsed.first)
        assertEquals("myuser", parsed.second)
        assertEquals("p@ss", parsed.third)

        val shortUri = parseDatabaseUrl("postgres://u:p@db.example.com/oprygram")
        assertNotNull(shortUri)
        assertEquals("jdbc:postgresql://db.example.com/oprygram", shortUri.first)
        assertNull(parseDatabaseUrl("http://not-a-db"))
    }

    @Test fun unifiedAndSplitBotConfiguration() {
        val base = mapOf(
            "DATABASE_URL" to "postgresql://u:p@ep-test.neon.tech/neondb?sslmode=require",
            "JWT_SECRET" to "12345678901234567890123456789012",
            "OWNER_USERNAME" to "owner",
            "OWNER_PASSWORD" to "owner-pass-123",
            "PUBLIC_BASE_URL" to "https://oprygram.onrender.com/",
        )

        // 1. Один общий бот: задан только BOT_TOKEN
        val single = AppConfig.fromEnv(base + mapOf("BOT_TOKEN" to "123:abc", "BOT_USERNAME" to "@damongram_bot"))
        assertTrue(single.sharedBot)
        assertEquals("123:abc", single.botToken)
        assertEquals("123:abc", single.authBotToken)
        assertEquals("damongram_bot", single.botUsername)
        assertEquals("damongram_bot", single.authBotUsername)
        assertEquals(50L * 1024 * 1024, single.botMaxSendBytes)

        // 2. Один и тот же токен в BOT_TOKEN и AUTH_BOT_TOKEN не запускает второй poller
        val sameToken = AppConfig.fromEnv(base + mapOf("BOT_TOKEN" to "123:abc", "AUTH_BOT_TOKEN" to "123:abc", "BOT_USERNAME" to "MainBot"))
        assertTrue(sameToken.sharedBot)
        assertEquals("MainBot", sameToken.authBotUsername)

        // 3. Два разных токена — раздельный режим
        val split = AppConfig.fromEnv(
            base + mapOf(
                "BOT_TOKEN" to "111:apk",
                "BOT_USERNAME" to "ApkBot",
                "AUTH_BOT_TOKEN" to "222:auth",
                "AUTH_BOT_USERNAME" to "AuthBot",
            ),
        )
        assertFalse(split.sharedBot)
        assertEquals("ApkBot", split.botUsername)
        assertEquals("AuthBot", split.authBotUsername)

        // 4. Без токенов оба бота отключены
        val disabled = AppConfig.fromEnv(base)
        assertFalse(disabled.sharedBot)
        assertNull(disabled.botToken)
        assertNull(disabled.authBotToken)
    }

    @Test fun publicBaseUrlIsOptionalAndPortDefaultsTo3000() {
        val cfg = AppConfig.fromEnv(
            mapOf(
                "DB_URL" to "jdbc:postgresql://localhost:5432/oprygram",
                "DB_USER" to "u",
                "DB_PASSWORD" to "p",
                "JWT_SECRET" to "12345678901234567890123456789012",
                "OWNER_USERNAME" to "owner",
                "OWNER_PASSWORD" to "owner-pass-123",
            ),
        )
        assertEquals(3000, cfg.port)
        assertEquals("", cfg.publicBaseUrl)
        assertEquals("/files/example.png", Urls(cfg.publicBaseUrl).file("example.png"))
    }
}

class PhoneNumberTest {
    @Test fun normalizeAcceptsFormattedInput() {
        assertEquals("+88812345678", PhoneNumbers.normalize(" +888 1234-5678 "))
        assertEquals("+8881488", PhoneNumbers.normalize("+888 1488"))
        assertEquals("+15551234567", PhoneNumbers.normalize("+1 (555) 123-4567"))
        assertNull(PhoneNumbers.normalize("alice"))
        assertNull(PhoneNumbers.normalize("+0123456"))
        assertNull(PhoneNumbers.normalize("+12"))
        assertNull(PhoneNumbers.normalize("88812345678"))
    }

    @Test fun custom888Validation() {
        assertEquals("+8881488", PhoneNumbers.normalizeCustom("+888", "1488", 4, 10).first)
        assertEquals("+888123456", PhoneNumbers.normalizeCustom("+888", "+888 123456", 4, 10).first)
        assertEquals("+88877777777", PhoneNumbers.normalizeCustom("+888", "77777777", 4, 10).first)
        assertNotNull(PhoneNumbers.normalizeCustom("+888", "12", 4, 10).second)
        assertNotNull(PhoneNumbers.normalizeCustom("+888", "0123", 4, 10).second)
        assertNotNull(PhoneNumbers.normalizeCustom("+888", "12ab", 4, 10).second)
    }

    @Test fun generatedNumbersHaveRegionPrefixAndLength() {
        val rnd = java.util.Random(42)
        repeat(200) {
            val n = PhoneNumbers.generate("+222", 8, rnd)
            assertTrue(n.startsWith("+222"))
            assertEquals(4 + 8, n.length)
            assertTrue(n.drop(4).first() != '0')
            assertEquals(n, PhoneNumbers.normalize(n))
        }
        assertEquals(3 + 8, PhoneNumbers.generate("+52", 8, rnd).length)
    }

    @Test fun usernameCannotLookLikeNumber() {
        assertNotNull(Validation.username("+15551234567"))
    }
}

class ReleaseLogicTest {
    private fun fakeApk(withDex: Boolean = true): java.io.File {
        val f = java.io.File.createTempFile("fake", ".apk")
        java.util.zip.ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(java.util.zip.ZipEntry("AndroidManifest.xml")); z.write(byteArrayOf(1, 2, 3)); z.closeEntry()
            if (withDex) { z.putNextEntry(java.util.zip.ZipEntry("classes.dex")); z.write(byteArrayOf(4, 5)); z.closeEntry() }
        }
        return f
    }

    @Test fun apkStructureIsChecked() {
        assertTrue(looksLikeApk(fakeApk()))
        assertFalse(looksLikeApk(fakeApk(withDex = false)))
        val notZip = java.io.File.createTempFile("nozip", ".apk").apply { writeText("hello") }
        assertFalse(looksLikeApk(notZip))
    }

    @Test fun sha256MatchesKnownValue() {
        val f = java.io.File.createTempFile("hash", ".bin").apply { writeText("abc") }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256(f))
    }

    @Test fun sizeFormatting() {
        assertEquals("24.3 МБ", Fmt.size((24.3 * 1048576).toLong()))
        assertEquals("512 КБ", Fmt.size(512 * 1024))
        assertEquals("10 Б", Fmt.size(10))
    }

    @Test fun captionFitsTelegramLimitAndEscapesHtml() {
        val r = ReleaseInfo(1, "0.1.5<b>", 5, "f.apk", 25_000_000, "a".repeat(64), "b".repeat(64), "x".repeat(5000), null, java.time.Instant.now())
        val c = releaseCaption(r)
        assertTrue(c.length <= 1024)
        assertTrue(c.contains("&lt;b&gt;"))
        assertFalse(c.contains("0.1.5<b>"))
    }

    @Test fun callbackParsing() {
        assertEquals(BotAction.Latest, parseCallback("dl:latest"))
        assertEquals(BotAction.Versions, parseCallback("list"))
        assertEquals(BotAction.Download(42), parseCallback("dl:42"))
        assertNull(parseCallback("dl:abc"))
        assertNull(parseCallback("evil"))
    }

    @Test fun telegramInitDataVerification() {
        val token = "123456:ABC-DEF1234ghIkl-zyx57W2v1u123ew11"
        val now = 1_700_000_000L
        val userJson = """{"id":99887766,"first_name":"Damon","username":"damon_v"}"""
        val dataCheck = "auth_date=$now\nuser=$userJson"
        fun hmac(k: ByteArray, d: ByteArray): ByteArray {
            val m = javax.crypto.Mac.getInstance("HmacSHA256")
            m.init(javax.crypto.spec.SecretKeySpec(k, "HmacSHA256"))
            return m.doFinal(d)
        }
        val secret = hmac("WebAppData".toByteArray(), token.toByteArray())
        val hash = hmac(secret, dataCheck.toByteArray()).joinToString("") { "%02x".format(it) }
        val encodedUser = java.net.URLEncoder.encode(userJson, "UTF-8")
        val initData = "auth_date=$now&user=$encodedUser&hash=$hash"

        val verified = verifyTelegramInitData(initData, token, nowEpochSec = now + 60)
        assertNotNull(verified)
        assertEquals(99887766L, verified.telegramUserId)
        assertEquals("damon_v", verified.username)

        // Tampered hash must fail
        assertNull(verifyTelegramInitData(initData.dropLast(1) + "0", token, nowEpochSec = now + 60))
        // Expired auth_date must fail
        assertNull(verifyTelegramInitData(initData, token, nowEpochSec = now + 90_000L))
    }

    @Test fun fragmentCatalogPricesMatchSpec() {
        val byId = FRAGMENT_CATALOG.associateBy { it.id }
        assertEquals(500L, byId["vip_888"]?.priceRub)
        assertEquals(275L, byId["vip_888"]?.priceXtr)
        assertEquals(150L, byId["verified_badge"]?.priceRub)
        assertEquals(110L, byId["verified_badge"]?.priceXtr)
        assertEquals(300L, byId["nft_username"]?.priceRub)
        assertEquals(165L, byId["nft_username"]?.priceXtr)
        assertEquals(1500L, byId["admin_rights"]?.priceRub)
        assertEquals(825L, byId["admin_rights"]?.priceXtr)
    }
}
