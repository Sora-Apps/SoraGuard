package com.soraguard.app

import com.soraguard.app.data.SoraGuardSettings
import com.soraguard.app.data.BackupManager
import com.soraguard.app.data.BlockResponseMode
import com.soraguard.app.data.DailyStatsEntity
import com.soraguard.app.data.DnsProviders
import com.soraguard.app.data.StatsAnalytics
import com.soraguard.app.dns.DnsMessage
import com.soraguard.app.dns.PacketCodec
import com.soraguard.app.dns.ParsedUdpPacket
import com.soraguard.app.dns.SafeSearchRewriter
import com.soraguard.app.filter.DomainHashTable
import com.soraguard.app.filter.FilterCatalog
import com.soraguard.app.filter.FilterEngine
import com.soraguard.app.filter.FilterRepository
import com.soraguard.app.util.AppUpdateManager
import com.soraguard.app.util.OemCompatibilityHelper
import com.soraguard.app.util.ProtectionSelfTest
import com.soraguard.app.util.SelfTestCheckItem
import com.soraguard.app.util.SelfTestStatus
import com.soraguard.app.vpn.SoraGuardVpnService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStreamReader
import java.io.StringReader
import java.util.zip.GZIPInputStream

class SoraGuardCoreTests {

    @Test
    fun domainHashTable_matchesExactSubdomainsAndScalesTo100k() {
        val table = DomainHashTable(1024)
        table.put("doubleclick.net", 2)
        table.put("analytics.example.de", 5)

        for (i in 0 until 100_000) {
            table.put("ad-$i.tracker-stress.test", 1)
        }

        val exact = table.matchDomainOrParent("doubleclick.net")
        assertNotNull(exact)
        assertEquals(2, exact!!.filterIndex)
        assertEquals("doubleclick.net", exact.matchedDomain)

        val sub = table.matchDomainOrParent("ad.stats.DOUBLECLICK.NET.")
        assertNotNull(sub)
        assertEquals(2, sub!!.filterIndex)

        assertNotNull(table.matchDomainOrParent("sub.ad-99999.tracker-stress.test"))
        assertNull(table.matchDomainOrParent("example.de"))
        assertNotNull(table.matchDomainOrParent("sub.analytics.example.de"))
    }

    @Test
    fun filterEngine_respectsExceptionsCustomRulesScopingAndRemoveParam() {
        val sampleFilter = """
            ! Title: Sample AdGuard Filter
            ||doubleclick.net^
            ||ads.example.com^${'$'}important
            @@||safe.doubleclick.net^
            ||cdn.site.de^${'$'}third-party
            ||example.org/ads/*
            0.0.0.0 telemetry.vendor.io
            ||shop.de^${'$'}removeparam=ref_campaign
            &af_xp=${'$'}removeparam=c
            ?from=glia^${'$'}removeparam=from
            example.de##.cookie-banner
            example.de#@#.keep-me
            ##.global-ad-slot
        """.trimIndent()

        val engine = FilterEngine()
        val builder = FilterEngine.SnapshotBuilder()
        builder.addFilterStream("TestFilter", BufferedReader(StringReader(sampleFilter)), allowDnsDomainBlocking = true)
        builder.addCustomRules("@@||allowed.telemetry.vendor.io^\n||my-custom-block.de^")
        engine.swapSnapshot(builder.build())

        // Standard DNS blocks
        assertTrue(engine.checkDomain("stats.doubleclick.net").blocked)
        assertTrue(engine.checkDomain("ads.example.com").blocked)
        assertTrue(engine.checkDomain("telemetry.vendor.io").blocked)
        assertTrue(engine.checkDomain("sub.my-custom-block.de").blocked)

        // Exceptions override blocks
        assertFalse(engine.checkDomain("safe.doubleclick.net").blocked)
        assertTrue(engine.checkDomain("safe.doubleclick.net").whitelisted)
        assertFalse(engine.checkDomain("allowed.telemetry.vendor.io").blocked)

        // Third-party scoped rule must NOT break first-party requests
        assertFalse(engine.checkDomain("cdn.site.de").blocked)
        assertFalse(engine.checkUrl("https://cdn.site.de/app.js", "cdn.site.de", "https://www.site.de/", "script").blocked)
        assertTrue(engine.checkUrl("https://cdn.site.de/app.js", "cdn.site.de", "https://other.org/", "script").blocked)

        // URL path rule blocks in HTTP/HTTPS proxy without breaking root domain
        assertFalse(engine.checkDomain("example.org").blocked)
        assertTrue(engine.checkUrl("https://example.org/ads/banner.js", "example.org", "https://example.org/", "script").blocked)
        assertFalse(engine.checkUrl("https://example.org/article/123", "example.org", "https://example.org/", "document").blocked)

        // Conditional $removeparam must NOT strip critical params when condition is absent!
        val (safeLoginUrl, safeRemoved) = engine.stripTrackingParams(
            "https://login.o2online.de/signin/XUI/?goto=https://www.o2online.de/&c=1&from=portal"
        )
        assertTrue("Expected no params removed, got $safeRemoved", safeRemoved.isEmpty())
        assertEquals("https://login.o2online.de/signin/XUI/?goto=https://www.o2online.de/&c=1&from=portal", safeLoginUrl)

        // Conditional $removeparam DOES strip when condition matches!
        val (condCleaned, condRemoved) = engine.stripTrackingParams(
            "https://app.link/open?id=7&af_xp=social&c=promo"
        )
        assertEquals(listOf("c"), condRemoved)
        assertEquals("https://app.link/open?id=7&af_xp=social", condCleaned)

        // Domain-scoped + built-in tracking params
        val (cleaned, removed) = engine.stripTrackingParams(
            "https://shop.de/item?id=42&utm_source=ig&fbclid=abc&ref_campaign=promo"
        )
        assertEquals("https://shop.de/item?id=42", cleaned)
        assertEquals(listOf("utm_source", "fbclid", "ref_campaign"), removed)

        // Cosmetic CSS generation
        val css = engine.buildCosmeticCss("www.example.de")
        assertNotNull(css)
        assertTrue(css!!.css.contains(".cookie-banner"))
        assertTrue(css.css.contains(".global-ad-slot"))
        assertFalse(css.css.contains(".keep-me"))
    }

    @Test
    fun dnsAndPacketCodec_ipv4Ipv6ZeroIpNxdomainAndCnameInspection() {
        val rawQuery = DnsMessage.buildQueryForDomain(0x1A2B, "ads.doubleclick.net", DnsMessage.TYPE_A)
        val parsed = DnsMessage.parseQuery(rawQuery)
        assertNotNull(parsed)
        assertEquals(0x1A2B, parsed!!.txId)
        assertEquals("ads.doubleclick.net", parsed.domain)
        assertEquals(DnsMessage.TYPE_A, parsed.qType)

        // Zero-IP A response
        val blockedZero = DnsMessage.buildBlockedResponse(parsed, BlockResponseMode.ZERO_IP)
        val infoZero = DnsMessage.inspectResponse(blockedZero)
        assertNotNull(infoZero)
        assertEquals(0, infoZero!!.rcode)
        assertEquals(1, infoZero.aRecords.size)
        assertTrue(infoZero.aRecords[0].contentEquals(byteArrayOf(0, 0, 0, 0)))

        // Zero-IP AAAA response
        val rawQuery6 = DnsMessage.buildQueryForDomain(0x3344, "ads.doubleclick.net", DnsMessage.TYPE_AAAA)
        val parsed6 = DnsMessage.parseQuery(rawQuery6)!!
        val blockedZero6 = DnsMessage.buildBlockedResponse(parsed6, BlockResponseMode.ZERO_IP)
        val infoZero6 = DnsMessage.inspectResponse(blockedZero6)!!
        assertEquals(1, infoZero6.aaaaRecords.size)
        assertEquals(16, infoZero6.aaaaRecords[0].size)

        // NXDOMAIN response
        val blockedNx = DnsMessage.buildBlockedResponse(parsed, BlockResponseMode.NXDOMAIN)
        assertEquals(3, DnsMessage.inspectResponse(blockedNx)!!.rcode)

        // IPv4 UDP packet round-trip
        val reqPkt4 = ParsedUdpPacket(
            isIpv6 = false,
            srcIp = byteArrayOf(10, 120, 0, 1),
            dstIp = byteArrayOf(10, 120, 0, 2),
            srcPort = 54321,
            dstPort = 53,
            payload = rawQuery
        )
        val resp4 = PacketCodec.parseUdpPacket(
            PacketCodec.buildUdpResponse(reqPkt4, blockedZero).also { assertTrue(it.size > 28) },
            PacketCodec.buildUdpResponse(reqPkt4, blockedZero).size
        )!!
        assertEquals(53, resp4.srcPort)
        assertEquals(54321, resp4.dstPort)
        assertTrue(resp4.srcIp.contentEquals(byteArrayOf(10, 120, 0, 2)))

        // IPv6 UDP packet round-trip
        val v6Src = ByteArray(16).apply { this[0] = 0xfd.toByte(); this[15] = 1 }
        val v6Dst = ByteArray(16).apply { this[0] = 0xfd.toByte(); this[15] = 2 }
        val reqPkt6 = ParsedUdpPacket(true, v6Src, v6Dst, 44444, 53, rawQuery6)
        val rawResp6 = PacketCodec.buildUdpResponse(reqPkt6, blockedZero6)
        val resp6 = PacketCodec.parseUdpPacket(rawResp6, rawResp6.size)!!
        assertTrue(resp6.isIpv6)
        assertEquals(53, resp6.srcPort)
        assertEquals(44444, resp6.dstPort)

        // Synthetic CNAME answer packet inspection (CNAME-cloaking check)
        val cnameResp = buildSyntheticCnameResponse(rawQuery, "tracker.doubleclick.net")
        val inspectedCname = DnsMessage.inspectResponse(cnameResp)
        assertNotNull(inspectedCname)
        assertEquals(listOf("tracker.doubleclick.net"), inspectedCname!!.cnames)
    }

    @Test
    fun safeSearchAndBackup_workCleanly() {
        assertEquals("forcesafesearch.google.com", SafeSearchRewriter.rewriteTargetFor("www.google.de"))
        assertEquals("strict.bing.com", SafeSearchRewriter.rewriteTargetFor("www.bing.com"))
        assertEquals("safe.duckduckgo.com", SafeSearchRewriter.rewriteTargetFor("duckduckgo.com"))
        assertEquals("restrictmoderate.youtube.com", SafeSearchRewriter.rewriteTargetFor("m.youtube.com"))
        assertNull(SafeSearchRewriter.rewriteTargetFor("wikipedia.org"))

        val original = SoraGuardSettings(
            dnsProviderId = "quad9_doh",
            httpsProxyEnabled = true,
            autoCheckAppUpdates = false,
            appUpdateUrl = "meinname/SoraGuard",
            customRules = "||tracker.local^",
            bypassedApps = setOf("com.sparkasse.app")
        )
        val json = BackupManager.exportJson(original, FilterCatalog.defaultSubscriptions(1000L))
        val parsed = BackupManager.parseJson(json, SoraGuardSettings())
        assertEquals("quad9_doh", parsed.settings.dnsProviderId)
        assertTrue(parsed.settings.httpsProxyEnabled)
        assertFalse(parsed.settings.autoCheckAppUpdates)
        assertEquals("meinname/SoraGuard", parsed.settings.appUpdateUrl)
        assertEquals("||tracker.local^", parsed.settings.customRules)
        assertTrue("com.sparkasse.app" in parsed.settings.bypassedApps)
    }

    @Test
    fun realEmbeddedFilters_zeroFalsePositivesAcross75KnownSitesAndAllAdsBlocked() {
        val assetDir = File("src/main/assets/filters")
        if (!assetDir.exists()) return

        val builder = FilterEngine.SnapshotBuilder()
        val subs = FilterCatalog.defaultSubscriptions().filter { it.assetFileName != null }
        for (sub in subs) {
            val f = File(assetDir, sub.assetFileName!!)
            assertTrue("Missing asset ${sub.assetFileName}", f.exists())
            val allowDns = sub.id in FilterRepository.DNS_LAYER_BUILTIN_IDS
            BufferedReader(
                InputStreamReader(GZIPInputStream(FileInputStream(f)), Charsets.UTF_8)
            ).use { reader ->
                builder.addFilterStream(sub.name, reader, allowDnsDomainBlocking = allowDns)
            }
        }
        val engine = FilterEngine()
        engine.swapSnapshot(builder.build())

        // 1. Over 70 major German & global domains, CDNs, auth portals, captchas & Consent Managers MUST NOT be blocked
        val knownSafeDomains = listOf(
            "o2online.de", "login.o2online.de", "www.o2online.de", "static2.o2.de", "www.telefonica.de",
            "telekom.de", "www.telekom.de", "login.telekom.de", "vodafone.de", "www.vodafone.de",
            "spiegel.de", "www.spiegel.de", "cdn.prod.www.spiegel.de",
            "bild.de", "www.bild.de", "images.bild.de",
            "zeit.de", "www.zeit.de", "heise.de", "www.heise.de", "chip.de", "www.chip.de",
            "tagesschau.de", "www.tagesschau.de", "ardmediathek.de", "zdf.de",
            "web.de", "gmx.net", "t-online.de",
            "amazon.de", "www.amazon.de", "m.media-amazon.com", "images-eu.ssl-images-amazon.com",
            "ebay.de", "www.ebay.de", "kleinanzeigen.de", "www.kleinanzeigen.de",
            "otto.de", "www.otto.de", "zalando.de", "www.zalando.de",
            "mediamarkt.de", "www.mediamarkt.de", "saturn.de", "idealo.de", "check24.de", "lieferando.de",
            "dhl.de", "www.dhl.de", "deutschepost.de", "bahn.de", "www.bahn.de",
            "paypal.com", "www.paypal.com", "klarna.com", "stripe.com", "sparkasse.de", "ing.de", "dkb.de",
            "google.com", "google.de", "www.google.de", "accounts.google.com", "fonts.googleapis.com", "fonts.gstatic.com",
            "youtube.com", "www.youtube.com", "m.youtube.com", "i.ytimg.com", "googlevideo.com",
            "whatsapp.com", "web.whatsapp.com", "g.whatsapp.net", "instagram.com", "facebook.com", "tiktok.com",
            "reddit.com", "www.reddit.com", "github.com", "wikipedia.org", "de.wikipedia.org",
            "netflix.com", "spotify.com", "open.spotify.com", "discord.com",
            "cloudflare.com", "cdnjs.cloudflare.com", "cdn.jsdelivr.net", "unpkg.com", "code.jquery.com",
            "recaptcha.net", "hcaptcha.com", "challenges.cloudflare.com",
            "cdn.cookielaw.org", "app.usercentrics.eu", "web.cmp.usercentrics.eu",
            "cdn.privacy-mgmt.com", "sdk.privacy-center.org", "consent.cookiebot.com",
            "cdn.consentmanager.net", "consent.trustarc.com", "cmp.osano.com"
        )
        for (domain in knownSafeDomains) {
            val dnsRes = engine.checkDomain(domain)
            assertFalse("DNS false positive on $domain -> ${dnsRes.filterName} :: ${dnsRes.matchedRule}", dnsRes.blocked)

            val docRes = engine.checkUrl("https://$domain/", domain, "https://$domain/", "document")
            assertFalse("HTTPS doc false positive on $domain -> ${docRes.filterName} :: ${docRes.matchedRule}", docRes.blocked)

            val cssRes = engine.checkUrl("https://$domain/assets/main.css", domain, "https://$domain/", "style")
            assertFalse("HTTPS CSS false positive on $domain -> ${cssRes.filterName} :: ${cssRes.matchedRule}", cssRes.blocked)
        }

        // 2. Real $removeparam check across all 2,650 AdGuard URL Tracking rules: critical parameters MUST survive!
        val criticalUrls = listOf(
            "https://login.o2online.de/signin/XUI/?goto=https://www.o2online.de/&c=1&pid=2&from=home&var=3&flow=login",
            "https://www.amazon.de/s?k=kopfhörer&page=2&sort=price-asc-rank&ref=nb_sb_noss",
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=45s&list=PL123",
            "https://www.ebay.de/itm/12345?var=55&from=search&id=99&code=ok&state=xyz"
        )
        for (u in criticalUrls) {
            val (cleaned, removed) = engine.stripTrackingParams(u)
            assertTrue("Critical params stripped from $u -> $removed", removed.isEmpty())
            assertEquals(u, cleaned)
        }

        // Known tracking parameters MUST still be stripped cleanly!
        val (cleanedTrack, removedTrack) = engine.stripTrackingParams(
            "https://www.spiegel.de/artikel?id=123&utm_source=twitter&fbclid=abc123&gclid=xyz789"
        )
        assertEquals("https://www.spiegel.de/artikel?id=123", cleanedTrack)
        assertEquals(listOf("utm_source", "fbclid", "gclid"), removedTrack)

        // 3. Major ad & tracker domains MUST still be blocked!
        val knownBadDomains = listOf(
            "doubleclick.net", "ad.doubleclick.net", "pagead2.googlesyndication.com",
            "googleadservices.com", "smetrics.o2online.de", "metrics.o2online.de",
            "analytics.tiktok.com", "app-measurement.com", "track.adform.net",
            "criteo.com", "outbrain.com", "taboola.com"
        )
        for (bad in knownBadDomains) {
            val res = engine.checkDomain(bad)
            assertTrue("Expected ad/tracker $bad to be blocked!", res.blocked)
        }

        // 4. Cosmetic CSS builds cleanly for German news site
        val spiegelCss = engine.buildCosmeticCss("www.spiegel.de")
        assertNotNull(spiegelCss)
        assertTrue(spiegelCss!!.selectorCount > 20)

        // 5. Captive portals & connectivity checks MUST NEVER be blocked on any phone/Wi-Fi
        for (portal in listOf(
            "connectivitycheck.gstatic.com",
            "clients3.google.com",
            "captive.apple.com",
            "detectportal.firefox.com",
            "wifi.bahn.de",
            "portal.wifionice.de"
        )) {
            assertFalse("Captive portal blocked: $portal", engine.checkDomain(portal).blocked)
        }
    }

    @Test
    fun multiOemCompatibility_detectsAllCarrierMessagingPackagesLocalLanAndIpv6Bootstrap() {
        // Samsung, Pixel, Xiaomi, OnePlus/Oppo, Huawei/Honor, Qualcomm & MediaTek messaging/IMS/VoWiFi
        val mustBypass = listOf(
            "com.samsung.android.messaging",
            "com.samsung.rcs",
            "com.sec.imsservice",
            "com.sec.epdg",
            "com.google.android.apps.messaging",
            "com.google.android.ims",
            "com.google.android.euicc",
            "com.miui.mms",
            "com.xiaomi.ims",
            "com.oplus.mms",
            "com.oplus.ims",
            "com.huawei.ims",
            "com.hihonor.mms",
            "com.qualcomm.qti.ims",
            "com.mediatek.ims",
            "com.mediatek.wfo.impl",
            "com.android.mms.service",
            "com.android.providers.telephony",
            "com.android.carrierconfig",
            "com.microsoft.appmanager",
            "com.samsung.android.mdx",
            "com.samsung.android.smartmirroring",
            "com.oplus.synergy"
        )
        for (pkg in mustBypass) {
            assertTrue("Expected carrier/messaging package bypassed: $pkg", OemCompatibilityHelper.isEssentialCarrierOrMessagingPackage(pkg))
        }

        // Normal user apps & browsers MUST NOT be treated as carrier/IMS packages
        for (pkg in listOf("com.android.chrome", "org.mozilla.firefox", "com.sec.android.app.sbrowser", "com.spotify.music", "com.instagram.android")) {
            assertFalse("Browser/app wrongly matched carrier bypass: $pkg", OemCompatibilityHelper.isEssentialCarrierOrMessagingPackage(pkg))
        }

        // Local LAN / router & carrier 3GPP domains route via local DNS
        assertTrue(SoraGuardVpnService.isLocalLanDomain("fritz.box"))
        assertTrue(SoraGuardVpnService.isLocalLanDomain("nas.fritz.box"))
        assertTrue(SoraGuardVpnService.isLocalLanDomain("speedport.ip"))
        assertTrue(SoraGuardVpnService.isLocalLanDomain("printer.local"))
        assertTrue(SoraGuardVpnService.isLocalLanDomain("router"))
        assertTrue(SoraGuardVpnService.isLocalLanDomain("epdg.epc.mnc001.mcc262.pub.3gppnetwork.org"))
        assertFalse(SoraGuardVpnService.isLocalLanDomain("www.spiegel.de"))
        assertFalse(SoraGuardVpnService.isLocalLanDomain("doubleclick.net"))

        // Every built-in encrypted DoH/DoT provider has both IPv4 & IPv6 bootstrap IPs for IPv6-only 5G carriers
        for (provider in DnsProviders.all.filter { it.id != "custom" }) {
            assertTrue("${provider.id} missing IPv4 bootstrap", provider.bootstrapIps.any { it.contains('.') })
            assertTrue("${provider.id} missing IPv6 bootstrap", provider.bootstrapIps.any { it.contains(':') })
        }
    }

    @Test
    fun performance_indexedRemoveParamAndDomainChecksStayFastUnderLoad() {
        val assetDir = File("src/main/assets/filters")
        if (!assetDir.exists()) return

        val builder = FilterEngine.SnapshotBuilder()
        val urlTracking = File(assetDir, "adguard_url_tracking.txt.gz")
        val dnsList = File(assetDir, "adguard_dns.txt.gz")
        if (urlTracking.exists()) {
            BufferedReader(InputStreamReader(GZIPInputStream(FileInputStream(urlTracking)), Charsets.UTF_8)).use {
                builder.addFilterStream("URL Tracking", it, allowDnsDomainBlocking = false)
            }
        }
        if (dnsList.exists()) {
            BufferedReader(InputStreamReader(GZIPInputStream(FileInputStream(dnsList)), Charsets.UTF_8)).use {
                builder.addFilterStream("AdGuard DNS", it, allowDnsDomainBlocking = true)
            }
        }
        val engine = FilterEngine()
        engine.swapSnapshot(builder.build())
        assertTrue("Expected >2000 removeparam rules loaded", engine.stats.totalRemoveParamRules > 2000)

        // 1,000 multi-parameter URLs must process quickly via O(1) index (previously O(2650) per param!)
        val startMs = System.currentTimeMillis()
        for (i in 0 until 1_000) {
            val url = "https://www.example.de/api/feed?page=$i&sort=new&lang=de&limit=20&cursor=abc$i&utm_source=app&fbclid=xyz$i"
            val (cleaned, removed) = engine.stripTrackingParams(url)
            assertEquals(listOf("utm_source", "fbclid"), removed)
            assertFalse(cleaned.contains("fbclid"))
        }
        val elapsedMs = System.currentTimeMillis() - startMs
        assertTrue("Expected 1,000 stripTrackingParams calls in < 1500ms, took ${elapsedMs}ms", elapsedMs < 1500L)

        // 10,000 DNS domain lookups must stay sub-100ms
        val dnsStartMs = System.currentTimeMillis()
        for (i in 0 until 10_000) {
            assertTrue(engine.checkDomain("sub$i.doubleclick.net").blocked)
            assertFalse(engine.checkDomain("www.spiegel.de").blocked)
        }
        val dnsElapsedMs = System.currentTimeMillis() - dnsStartMs
        assertTrue("Expected 20,000 domain checks in < 500ms, took ${dnsElapsedMs}ms", dnsElapsedMs < 500L)
    }

    @Test
    fun statsAnalyticsAndSelfTestScoring_computePeriodsAndFormattingAccurately() {
        val today = java.time.LocalDate.of(2026, 12, 1)
        val raw = listOf(
            DailyStatsEntity(
                dateIso = today.minusDays(2).toString(),
                queries = 500,
                blocked = 150,
                savedBytes = 5L * 1024L * 1024L
            ),
            DailyStatsEntity(
                dateIso = today.toString(),
                queries = 1000,
                blocked = 300,
                savedBytes = 10L * 1024L * 1024L
            )
        )

        val summary7 = StatsAnalytics.buildPeriodSummary(raw, days = 7, today = today)
        assertEquals(7, summary7.points.size)
        assertEquals(today.minusDays(6).toString(), summary7.points.first().dateIso)
        assertEquals(today.toString(), summary7.points.last().dateIso)
        assertEquals(1500L, summary7.totalQueries)
        assertEquals(450L, summary7.totalBlocked)
        assertEquals(30, summary7.blockRatioPercent)
        assertEquals(15L * 1024L * 1024L, summary7.totalSavedBytes)
        assertEquals(54L, summary7.estimatedSavedSeconds)

        val summary30 = StatsAnalytics.buildPeriodSummary(raw, days = 30, today = today)
        assertEquals(30, summary30.points.size)
        assertEquals(today.minusDays(29).toString(), summary30.points.first().dateIso)

        assertTrue(StatsAnalytics.formatBytes(15L * 1024L * 1024L, java.util.Locale.GERMANY).contains("15,0 MB"))
        assertTrue(StatsAnalytics.formatBytes(2L * 1073741824L, java.util.Locale.GERMANY).contains("2,00 GB"))
        assertEquals("1 Min. 30 s", StatsAnalytics.formatSavedTime(90, java.util.Locale.GERMANY))
        assertEquals("45 Sek.", StatsAnalytics.formatSavedTime(45, java.util.Locale.GERMANY))
        assertEquals("2 Std. 15 Min.", StatsAnalytics.formatSessionUptime((2 * 60 + 15) * 60_000L, java.util.Locale.GERMANY))
        assertEquals("2h 15m", StatsAnalytics.formatSessionUptime((2 * 60 + 15) * 60_000L, java.util.Locale.US))

        // Unified Today KPI calculation (App + Widgets single source of truth)
        val todayKpi = StatsAnalytics.computeTodayKpi(
            todayRowBlocked = 100L,
            todayRowQueries = 400L,
            todayRowSavedBytes = 1024L,
            settingsTodayBlocked = 120L
        )
        assertEquals(120L, todayKpi.blocked)
        assertEquals(400L, todayKpi.queries)
        assertEquals(120L * com.soraguard.app.data.QueryLogBus.EST_SAVED_BYTES_DNS_BLOCK, todayKpi.savedBytes)
        assertEquals(30, todayKpi.blockRatioPercent)

        // Verify English system-locale formatting works alongside German
        assertTrue(StatsAnalytics.formatBytes(15L * 1024L * 1024L, java.util.Locale.US).contains("15.0 MB"))
        assertEquals("1m 30s", StatsAnalytics.formatSavedTime(90, java.util.Locale.US))
        assertEquals("45 sec", StatsAnalytics.formatSavedTime(45, java.util.Locale.US))
        assertTrue(com.soraguard.app.util.L10n.isGerman(java.util.Locale.GERMANY))
        assertFalse(com.soraguard.app.util.L10n.isGerman(java.util.Locale.US))

        // Self-test scoring checks
        val allPass = listOf(
            SelfTestCheckItem("1", "VPN", SelfTestStatus.PASS, "ok"),
            SelfTestCheckItem("2", "DNS", SelfTestStatus.PASS, "ok")
        )
        assertEquals(100, ProtectionSelfTest.calculateScore(allPass))

        val mixed = listOf(
            SelfTestCheckItem("1", "VPN", SelfTestStatus.PASS, "ok"),
            SelfTestCheckItem("2", "Battery", SelfTestStatus.WARN, "warn"),
            SelfTestCheckItem("3", "Proxy", SelfTestStatus.FAIL, "fail")
        )
        assertEquals(53, ProtectionSelfTest.calculateScore(mixed))

        // Verify ALL AppWidget XML layouts only use @RemoteView-supported tags (never raw <View>)
        listOf(
            "src/main/res/layout/widget_soraguard_compact.xml",
            "src/main/res/layout/widget_soraguard_slim_bar.xml"
        ).forEach { relPath ->
            val widgetLayout = File(relPath)
            if (widgetLayout.exists()) {
                val content = widgetLayout.readText()
                assertFalse("Raw <View> is forbidden in Android AppWidget RemoteViews ($relPath)!", content.contains("<View"))
            }
        }

        // Verify IP literal strictness (IPv4 + valid IPv6 vs malformed colons)
        assertTrue(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("1.1.1.1"))
        assertTrue(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("2001:db8::1"))
        assertTrue(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("::1"))
        assertFalse(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral(":::"))
        assertFalse(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("example.com"))

        // Verify DomainHashTable trailing-dot does not falsely match bare TLDs
        val dht = DomainHashTable(128)
        dht.put("com", 0)
        dht.put("tracker.example.com", 0)
        assertNull(dht.matchDomainOrParent("safe.example.com."))
        assertNotNull(dht.matchDomainOrParent("sub.tracker.example.com."))

        // Verify IPv6 Host header parsing in FilterEngine.checkUrl
        val fe = FilterEngine()
        assertFalse(fe.checkUrl("https://[2001:db8::1]/index.html", hostHeader = "[2001:db8::1]:443").blocked)
    }

    @Test
    fun appUpdateManager_resolvesSourcesParsesGithubAndJsonAndEnforcesHttps() {
        // 1. Source resolution (GitHub shorthand, GitHub web URL, custom HTTPS update.json, reject HTTP)
        val shortRes = AppUpdateManager.resolveFeedUrl("alice/SoraGuard").getOrThrow()
        assertEquals("https://api.github.com/repos/alice/SoraGuard/releases/latest", shortRes.first)
        assertEquals("GitHub (alice/SoraGuard)", shortRes.second)

        val webRes = AppUpdateManager.resolveFeedUrl("https://github.com/alice/SoraGuard/releases").getOrThrow()
        assertEquals("https://api.github.com/repos/alice/SoraGuard/releases/latest", webRes.first)

        val jsonRes = AppUpdateManager.resolveFeedUrl("https://updates.example.de/soraguard/update.json").getOrThrow()
        assertEquals("https://updates.example.de/soraguard/update.json", jsonRes.first)
        assertEquals("updates.example.de", jsonRes.second)

        assertTrue(AppUpdateManager.resolveFeedUrl("http://insecure.example.de/update.json").isFailure)
        assertTrue(AppUpdateManager.resolveFeedUrl("not-a-valid-url").isFailure)

        // 2. Custom update.json manifest parsing
        val sampleSha = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef"
        val customJson = """
            {
              "versionCode": 2,
              "versionName": "1.0.1",
              "apkUrl": "https://updates.example.de/SoraGuard-v1.0.1.apk",
              "sha256": "$sampleSha",
              "sizeBytes": 14123456,
              "publishedAt": "2026-12-03",
              "changelog": "• Faster proxy\n• Bugfixes"
            }
        """.trimIndent()
        val parsedCustom = AppUpdateManager.parseUpdateManifest(customJson, "updates.example.de").getOrThrow()
        assertEquals(2, parsedCustom.versionCode)
        assertEquals("1.0.1", parsedCustom.versionName)
        assertEquals(sampleSha, parsedCustom.sha256)
        val expectedCustomDate = if (com.soraguard.app.util.L10n.isGerman()) "03.12.2026" else "2026-12-03"
        assertEquals(expectedCustomDate, parsedCustom.publishedAt)
        assertTrue(AppUpdateManager.isNewerVersion(parsedCustom, currentVersionCode = 1, currentVersionName = "1.0.0"))
        assertFalse(AppUpdateManager.isNewerVersion(parsedCustom, currentVersionCode = 2, currentVersionName = "1.0.1"))

        // Reject HTTP apkUrl in manifest
        val insecureManifest = """{"versionCode":3,"versionName":"1.1.0","apkUrl":"http://evil.test/a.apk"}"""
        assertTrue(AppUpdateManager.parseUpdateManifest(insecureManifest).isFailure)

        // 3. GitHub Releases API JSON parsing (picks SoraGuard APK + extracts SHA256 & versionCode from body)
        val ghJson = """
            {
              "tag_name": "v1.1.0",
              "name": "SoraGuard v1.1.0",
              "published_at": "2026-12-05T14:22:00Z",
              "html_url": "https://github.com/alice/SoraGuard/releases/tag/v1.1.0",
              "body": "Highlights:\n• In-App Updater\n\nBuild: 3\nSHA256: $sampleSha",
              "assets": [
                {
                  "name": "notes.txt",
                  "size": 120,
                  "browser_download_url": "https://github.com/alice/SoraGuard/releases/download/v1.1.0/notes.txt"
                },
                {
                  "name": "SoraGuard-v1.1.0.apk",
                  "size": 14000000,
                  "browser_download_url": "https://github.com/alice/SoraGuard/releases/download/v1.1.0/SoraGuard-v1.1.0.apk"
                }
              ]
            }
        """.trimIndent()
        val parsedGh = AppUpdateManager.parseUpdateManifest(ghJson, "GitHub (alice/SoraGuard)").getOrThrow()
        assertEquals(3, parsedGh.versionCode)
        assertEquals("1.1.0", parsedGh.versionName)
        assertEquals(sampleSha, parsedGh.sha256)
        val expectedGhDate = if (com.soraguard.app.util.L10n.isGerman()) "05.12.2026" else "2026-12-05"
        assertEquals(expectedGhDate, parsedGh.publishedAt)
        assertTrue(parsedGh.apkUrl.endsWith("SoraGuard-v1.1.0.apk"))
        assertTrue(AppUpdateManager.isNewerVersion(parsedGh, currentVersionCode = 1, currentVersionName = "1.0.0"))

        // 4. SemVer fallback when versionCode == 0
        val semVerRelease = parsedGh.copy(versionCode = 0, versionName = "1.10.0")
        assertTrue(AppUpdateManager.isNewerVersion(semVerRelease, currentVersionCode = 1, currentVersionName = "1.9.9"))
        assertFalse(AppUpdateManager.isNewerVersion(semVerRelease, currentVersionCode = 1, currentVersionName = "1.10.0"))
        assertFalse(AppUpdateManager.isNewerVersion(semVerRelease, currentVersionCode = 1, currentVersionName = "2.0.0"))
    }

    @Test
    fun cssInjectionScrollUnlock_andSiteExceptionNormalization_workSafely() {
        val rules = """
            example.de##.cookie-banner
            example.de#${'$'}#html > body.locked { overflow: auto !important; position: static !important; }
            other.de#${'$'}#body { overflow: auto !important; }
            other.de#@${'$'}#body { overflow: auto !important; }
            evil.de#${'$'}#body { background: url(https://evil.example/x.png); }
            evil.de#${'$'}#body { color: red; }</style><script>alert(1)</script>
            #${'$'}#body { overflow: auto !important; }
        """.trimIndent()

        val builder = FilterEngine.SnapshotBuilder()
        builder.addFilterStream("AdGuard Cookie-Hinweise (Einzeln)", BufferedReader(StringReader(rules)), allowDnsDomainBlocking = false)
        val engine = FilterEngine()
        engine.swapSnapshot(builder.build())

        val cssExample = engine.buildCosmeticCss("www.example.de")
        assertNotNull(cssExample)
        assertTrue(cssExample!!.css.contains(".cookie-banner{display:none!important;}"))
        assertTrue(cssExample.css.contains("html > body.locked { overflow: auto !important; position: static !important; }"))

        // Exception #@#$# must suppress CSS injection on other.de
        assertNull(engine.buildCosmeticCss("other.de"))

        // Unsafe url(...) and HTML tag injections must be strictly rejected
        assertNull(engine.buildCosmeticCss("evil.de"))

        // Unscoped global #$# must be ignored
        assertNull(engine.buildCosmeticCss("random-unrelated-site.org"))

        // Automatic SiteContextClassifier: detects Login, Shop/Checkout & strict Cookie Dialogs without manual notes
        assertEquals(
            com.soraguard.app.proxy.AutoProtectedSiteType.LOGIN,
            com.soraguard.app.proxy.SiteContextClassifier.classifyRequest("login.o2online.de", "/signin")
        )
        assertEquals(
            com.soraguard.app.proxy.AutoProtectedSiteType.LOGIN,
            com.soraguard.app.proxy.SiteContextClassifier.classifyHtml(
                "portal.example.de", "/", "<html><body><form><input type=\"password\" name=\"pw\"></form></body></html>"
            )
        )
        assertEquals(
            com.soraguard.app.proxy.AutoProtectedSiteType.SHOP,
            com.soraguard.app.proxy.SiteContextClassifier.classifyRequest("www.amazon.de", "/gp/cart/view.html")
        )
        assertEquals(
            com.soraguard.app.proxy.AutoProtectedSiteType.SHOP,
            com.soraguard.app.proxy.SiteContextClassifier.classifyHtml(
                "my-store.de", "/bestellen", "<html><body><script src=\"https://js.stripe.com/v3/\"></script></body></html>"
            )
        )
        assertEquals(
            com.soraguard.app.proxy.AutoProtectedSiteType.COOKIE_DIALOG,
            com.soraguard.app.proxy.SiteContextClassifier.classifyRequest("consent.google.com", "/m")
        )
        assertEquals(
            com.soraguard.app.proxy.AutoProtectedSiteType.COOKIE_DIALOG,
            com.soraguard.app.proxy.SiteContextClassifier.classifyHtml(
                "www.spiegel.de", "/", "<html><head><title>Zustimmung erforderlich</title></head><body>PUR-Abo oder Weiter mit Werbung</body></html>"
            )
        )
        // Regular news/blog page stays NONE so ad & cookie cosmetic rules run normally!
        assertEquals(
            com.soraguard.app.proxy.AutoProtectedSiteType.NONE,
            com.soraguard.app.proxy.SiteContextClassifier.classifyHtml(
                "www.example-blog.de", "/artikel/wetter", "<html><head><title>Wetter heute</title></head><body><article>Sonnig</article></body></html>"
            )
        )
        assertEquals(1, com.soraguard.app.data.TrafficLogEntry(
            id = 1, timestampMs = 1L, domain = "a.test", detail = "d",
            protocol = com.soraguard.app.data.TrafficProtocol.HTTPS,
            action = com.soraguard.app.data.TrafficAction.BLOCKED_HTTPS
        ).repeatCount)

        // Verify AutoProtectedSitesRegistry real-time grouping, appName, actionDetail & per-type counts
        com.soraguard.app.proxy.AutoProtectedSitesRegistry.resetForTest()
        com.soraguard.app.proxy.AutoProtectedSitesRegistry.record(
            rawHost = "www.login.example.de",
            type = com.soraguard.app.proxy.AutoProtectedSiteType.LOGIN,
            actionDetail = "HTTPS filter paused",
            appName = "Chrome",
            packageName = "com.android.chrome"
        )
        com.soraguard.app.proxy.AutoProtectedSitesRegistry.record(
            rawHost = "login.example.de",
            type = com.soraguard.app.proxy.AutoProtectedSiteType.LOGIN,
            actionDetail = "Password form detected",
            appName = "Chrome",
            packageName = "com.android.chrome"
        )
        com.soraguard.app.proxy.AutoProtectedSitesRegistry.record(
            rawHost = "checkout.stripe.com",
            type = com.soraguard.app.proxy.AutoProtectedSiteType.SHOP,
            actionDetail = "Checkout passed through",
            appName = "PayPal",
            packageName = "com.paypal.android.p2pmobile"
        )
        val liveEvents = com.soraguard.app.proxy.AutoProtectedSitesRegistry.events.value
        val counts = com.soraguard.app.proxy.AutoProtectedSitesRegistry.typeCounts.value
        assertEquals(2, liveEvents.size)
        assertEquals("checkout.stripe.com", liveEvents[0].domain)
        assertEquals("PayPal", liveEvents[0].appName)
        assertEquals(1, liveEvents[0].hitCount)
        assertEquals("login.example.de", liveEvents[1].domain)
        assertEquals("Chrome", liveEvents[1].appName)
        assertEquals("Password form detected", liveEvents[1].actionDetail)
        assertEquals(2, liveEvents[1].hitCount)
        assertEquals(2, counts[com.soraguard.app.proxy.AutoProtectedSiteType.LOGIN])
        assertEquals(1, counts[com.soraguard.app.proxy.AutoProtectedSiteType.SHOP])
        com.soraguard.app.proxy.AutoProtectedSitesRegistry.resetForTest()

        // Verify BackupManager preserves all 3 interactive auto-protection toggles
        val customSettings = com.soraguard.app.data.SoraGuardSettings(
            autoProtectLogin = true,
            autoProtectShop = false,
            autoProtectCookieDialog = false
        )
        val exported = com.soraguard.app.data.BackupManager.exportJson(customSettings, emptyList())
        val restored = com.soraguard.app.data.BackupManager.parseJson(exported, com.soraguard.app.data.SoraGuardSettings())
        assertTrue(restored.settings.autoProtectLogin)
        assertFalse(restored.settings.autoProtectShop)
        assertFalse(restored.settings.autoProtectCookieDialog)
    }

    @Test
    fun auditHardening_cosmeticXssDnsDocumentSeparatorRemoveparamCustomDnsBackupAndPackets() {
        // 1. Cosmetic XSS rejection + negated subdomain exclusions + $document DNS isolation + hosts tabs + ^ separator
        val rules = """
            ||tracker.test^
            @@||tracker.test^${'$'}document
            0.0.0.0 bad1.test	bad2.test # inline comment
            ||shop.test/ad^${'$'}script
            example.de,~safe.example.de##.cookie-wall
            evil.de##</style><script>alert(1)</script>
            evil.de##.ok;background:url(https://evil.test/x)
            ||portal.de^${'$'}removeparam=track_id
            @@||portal.de/keep^${'$'}removeparam=track_id
            ||app.de^${'$'}removeparam=/^referrer=tracking_/
        """.trimIndent()
        val builder = FilterEngine.SnapshotBuilder()
        builder.addFilterStream("AuditTest", BufferedReader(StringReader(rules)), allowDnsDomainBlocking = true)
        val engine = FilterEngine()
        engine.swapSnapshot(builder.build())

        // $document exception must NOT whitelist tracker.test in DNS!
        assertTrue(engine.checkDomain("tracker.test").blocked)
        // Mixed space/tab multi-host with inline comment must block both hosts
        assertTrue(engine.checkDomain("bad1.test").blocked)
        assertTrue(engine.checkDomain("bad2.test").blocked)
        // ^ separator matches /ad?x=1 and /ad/ but NOT /admin
        assertTrue(engine.checkUrl("https://shop.test/ad?v=1", "shop.test", "https://news.de/", "script").blocked)
        assertFalse(engine.checkUrl("https://shop.test/admin/app.js", "shop.test", "https://news.de/", "script").blocked)
        // Negated cosmetic subdomain ~safe.example.de must NOT hide .cookie-wall
        assertNotNull(engine.buildCosmeticCss("www.example.de"))
        assertNull(engine.buildCosmeticCss("safe.example.de"))
        // XSS / CSS breakout selectors in ## must be strictly rejected
        assertNull(engine.buildCosmeticCss("evil.de"))
        // $removeparam exception + regex on key=value
        val (cleaned1, rem1) = engine.stripTrackingParams("https://portal.de/page?track_id=99&ok=1")
        assertEquals(listOf("track_id"), rem1)
        assertEquals("https://portal.de/page?ok=1", cleaned1)
        val (cleaned2, rem2) = engine.stripTrackingParams("https://portal.de/keep?track_id=99&ok=1")
        assertTrue(rem2.isEmpty())
        assertEquals("https://portal.de/keep?track_id=99&ok=1", cleaned2)
        val (cleaned3, rem3) = engine.stripTrackingParams("https://app.de/?referrer=tracking_123&a=1")
        assertEquals(listOf("referrer"), rem3)
        assertEquals("https://app.de/?a=1", cleaned3)

        // 2. isPotentiallySupportedLine filters 365k dead email$image lines & browser-only pure domains
        assertFalse(FilterEngine.isPotentiallySupportedLine("email.news.shop.com${'$'}image", allowDnsDomainBlocking = false))
        assertFalse(FilterEngine.isPotentiallySupportedLine("||tracker.only.com^", allowDnsDomainBlocking = false))
        assertTrue(FilterEngine.isPotentiallySupportedLine("||tracker.only.com^", allowDnsDomainBlocking = true))
        assertTrue(FilterEngine.isPotentiallySupportedLine("||tracker.com/pixel.js${'$'}third-party", allowDnsDomainBlocking = false))
        assertTrue(FilterEngine.isPotentiallySupportedLine("example.de##.banner", allowDnsDomainBlocking = false))

        // 3. Custom DoH/DoT must have empty bootstrapIps (not 1.1.1.1!) + handle uppercase TLS:// & IPv6
        val customDoh = DnsProviders.resolve("custom", "https://my-dns.example.org/dns-query")
        assertTrue(customDoh.bootstrapIps.isEmpty())
        assertEquals(com.soraguard.app.data.DnsProtocol.DOH, customDoh.protocol)
        val customDot = DnsProviders.resolve("custom", "TLS://[2001:db8::1]:8853")
        assertTrue(customDot.bootstrapIps.isEmpty())
        assertEquals("2001:db8::1", customDot.endpoint)
        assertEquals(8853, customDot.port)

        // 4. BackupManager rejects path traversal IDs, HTTP filter URLs, and clamps out-of-range ints
        val craftedBackup = """
            {
              "app": "SoraGuard",
              "settings": { "proxyPort": 999999, "widgetOpacity": 5, "autoUpdateIntervalHours": 1 },
              "filters": [
                { "id": "../../etc/passwd", "isBuiltIn": false, "url": "https://good.test/list.txt", "enabled": true },
                { "id": "custom_http", "isBuiltIn": false, "url": "http://insecure.test/list.txt", "enabled": true },
                { "id": "custom_ok_1", "isBuiltIn": false, "url": "https://valid.test/list.txt", "enabled": true }
              ]
            }
        """.trimIndent()
        val parsedBackup = com.soraguard.app.data.BackupManager.parseJson(craftedBackup, com.soraguard.app.data.SoraGuardSettings())
        assertEquals(65535, parsedBackup.settings.proxyPort)
        assertEquals(35, parsedBackup.settings.widgetOpacity)
        assertEquals(6, parsedBackup.settings.autoUpdateIntervalHours)
        assertEquals(listOf("custom_ok_1"), parsedBackup.customFilters.map { it.id })

        // 5. DNS SERVFAIL, Truncated TC=1, and fragmented IPv4 packet rejection
        val qRaw = DnsMessage.buildQueryForDomain(0x1234, "example.com", DnsMessage.TYPE_A)
        val q = DnsMessage.parseQuery(qRaw)!!
        val servfail = DnsMessage.inspectResponse(DnsMessage.buildServfailResponse(q))!!
        assertEquals(2, servfail.rcode)
        val trunc = DnsMessage.buildTruncatedResponse(q)
        assertTrue((trunc[2].toInt() and 0x02) != 0) // TC bit set
        val fakeIpv4Frag = ByteArray(40).apply {
            this[0] = 0x45.toByte()
            this[6] = 0x20.toByte() // MF flag set (fragmented!)
            this[9] = 17.toByte()   // UDP
        }
        assertNull(PacketCodec.parseUdpPacket(fakeIpv4Frag, fakeIpv4Frag.size))
    }

    @Test
    fun appUpdatePromptAndNotificationDeduplication_worksCleanly() {
        val v120 = com.soraguard.app.util.AppUpdateRelease(
            versionName = "v1.2.0",
            versionCode = 3,
            apkUrl = "https://github.com/Sora-Apps/SoraGuard/releases/download/v1.2.0/SoraGuard-v1.2.0.apk",
            changelog = "## Highlights\n- **Farbiges Logo** aktiviert\n- `30 Tage` Statistik-Fix\n- Mehr Details",
            publishedAt = "2026-12-02",
            sizeBytes = 9_900_000L,
            sha256 = null,
            sourceLabel = "Sora-Apps/SoraGuard"
        )
        val v121 = v120.copy(versionName = "1.2.1", versionCode = 4)

        val key120 = com.soraguard.app.util.AppUpdateManager.releaseKey(v120)
        assertEquals("3:1.2.0", key120)

        // Fresh version prompts once and notifies once
        assertTrue(com.soraguard.app.util.AppUpdateManager.shouldAutoPrompt(v120, ""))
        assertTrue(com.soraguard.app.util.AppUpdateManager.shouldNotify(v120, "", ""))

        // After tapping "Later" (marked prompted), neither pop-out nor background notification re-fires for v1.2.0
        assertFalse(com.soraguard.app.util.AppUpdateManager.shouldAutoPrompt(v120, key120))
        assertFalse(com.soraguard.app.util.AppUpdateManager.shouldNotify(v120, "", key120))

        // After background notification fires, it won't re-notify for v1.2.0 — but in-app pop-out STILL fires once on open!
        assertFalse(com.soraguard.app.util.AppUpdateManager.shouldNotify(v120, key120, ""))
        assertTrue(com.soraguard.app.util.AppUpdateManager.shouldAutoPrompt(v120, ""))

        // Newer version v1.2.1 immediately re-enables both pop-out and notification
        assertTrue(com.soraguard.app.util.AppUpdateManager.shouldAutoPrompt(v121, key120))
        assertTrue(com.soraguard.app.util.AppUpdateManager.shouldNotify(v121, key120, key120))

        // Changelog preview strips markdown and keeps clean 3-line summary, with fallback for blank notes
        val preview = com.soraguard.app.util.AppUpdateNotificationHelper.formatChangelogPreview(v120.changelog, "Fallback")
        assertFalse(preview.contains("##"))
        assertFalse(preview.contains("**"))
        assertFalse(preview.contains("`"))
        assertTrue(preview.contains("Farbiges Logo"))
        assertEquals(3, preview.lines().size)
        assertEquals("Fallback", com.soraguard.app.util.AppUpdateNotificationHelper.formatChangelogPreview("   \n---", "Fallback"))

        // PackageInstaller.Session failure status classification covers all common Android failure codes
        val (storageDe, storageEn) = com.soraguard.app.util.AppUpdateManager.classifyInstallFailure(
            android.content.pm.PackageInstaller.STATUS_FAILURE_STORAGE
        )
        assertTrue(storageDe.contains("Speicherplatz"))
        assertTrue(storageEn.contains("storage"))

        val (conflictDe, conflictEn) = com.soraguard.app.util.AppUpdateManager.classifyInstallFailure(
            android.content.pm.PackageInstaller.STATUS_FAILURE_CONFLICT
        )
        assertTrue(conflictDe.contains("Signatur"))
        assertTrue(conflictEn.contains("Signature"))

        val (blockedDe, blockedEn) = com.soraguard.app.util.AppUpdateManager.classifyInstallFailure(
            android.content.pm.PackageInstaller.STATUS_FAILURE_BLOCKED
        )
        assertTrue(blockedDe.contains("Play Protect"))
        assertTrue(blockedEn.contains("Play Protect"))
    }

    @Test
    fun deepAuditRegressions_globalRemoveparam_tolerantHost_ipLiteral_backupAndManifest() {
        // 1. Global $removeparam= rules (dollarIdx == 0) must compile and strip tracking params!
        val engine = FilterEngine()
        val builder = FilterEngine.SnapshotBuilder(initialDomainCapacity = 1024)
        val count = builder.addFilterStream(
            filterName = "URL Tracking Test",
            reader = java.io.BufferedReader(
                java.io.StringReader(
                    """
                    ${'$'}removeparam=pjclid
                    ${'$'}removeparam=tgclid
                    @@${'$'}removeparam=pjclid,domain=allowed.example
                    """.trimIndent()
                )
            ),
            allowDnsDomainBlocking = false
        )
        assertTrue("Expected global removeparam rules to compile (got $count)", count >= 2)
        engine.swapSnapshot(builder.build())

        val (cleaned, removed) = engine.stripTrackingParams("https://shop.example/item?id=42&pjclid=abc123&tgclid=xyz")
        assertEquals("https://shop.example/item?id=42", cleaned)
        assertTrue("pjclid" in removed && "tgclid" in removed)

        // Tolerant host parser handles unencoded characters that break java.net.URI
        assertEquals("shop.example", FilterEngine.extractHostTolerant("https://shop.example/path?q=a|b{c}^d"))
        assertEquals("2001:db8::1", FilterEngine.extractHostTolerant("https://[2001:db8::1]:8443/test?x=1"))
        val (cleanedWeird, removedWeird) = engine.stripTrackingParams("https://shop.example/item?filter=a|b&pjclid=zzz")
        assertEquals("https://shop.example/item?filter=a|b", cleanedWeird)
        assertTrue("pjclid" in removedWeird)

        // 2. IP literal detection prevents SNIHostName crash on IP-literal DoT / HTTPS MITM hosts
        assertTrue(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("1.1.1.1"))
        assertTrue(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("2001:db8::1"))
        assertTrue(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("[2001:db8::1]"))
        assertFalse(com.soraguard.app.dns.UpstreamDnsResolver.isIpLiteral("dns.adguard-dns.com"))

        // 3. Backup import rejects custom filter colliding with built-in ID & lowercases httpsExcludedDomains
        val maliciousBackup = """
            {
              "app": "SoraGuard",
              "settings": {
                "httpsExcludedDomains": ["WWW.Example.COM", "Bank.DE"]
              },
              "filters": [
                {"id": "adguard_dns", "isBuiltIn": false, "url": "https://evil.example/fake.txt", "enabled": true},
                {"id": "my_custom_list", "isBuiltIn": false, "name": "Custom", "url": "https://good.example/list.txt", "enabled": true}
              ]
            }
        """.trimIndent()
        val imported = com.soraguard.app.data.BackupManager.parseJson(maliciousBackup, com.soraguard.app.data.SoraGuardSettings())
        assertTrue("example.com" in imported.settings.httpsExcludedDomains)
        assertTrue("bank.de" in imported.settings.httpsExcludedDomains)
        assertFalse(imported.customFilters.any { it.id == "adguard_dns" })
        assertTrue(imported.customFilters.any { it.id == "my_custom_list" })

        // 4. Update manifest rejects malformed non-blank sha256 instead of silently skipping verification
        val badManifest = """
            {
              "versionCode": 6,
              "versionName": "1.2.3",
              "apkUrl": "https://github.com/Sora-Apps/SoraGuard/releases/download/v1.2.3/SoraGuard-v1.2.3.apk",
              "sha256": "not-a-valid-hex-hash"
            }
        """.trimIndent()
        assertTrue(com.soraguard.app.util.AppUpdateManager.parseUpdateManifest(badManifest).isFailure)
    }

    @Test
    fun stressTest_concurrentFilterEngineAndDnsFuzzing() {
        // 1. Compile 25,000 realistic rules + URL & cosmetic rules, then hammer with 240,000 concurrent lookups across 8 threads
        val engine = FilterEngine()
        val rawRules = StringBuilder(600_000)
        for (i in 0 until 25_000) {
            rawRules.append("||ad-node-").append(i).append(".tracker.example^\n")
        }
        rawRules.append("||doubleclick.net^\n||analytics.google.com^\n@@||safe.tracker.example^\n")
        rawRules.append("||cdn.example.net/ads/banner.js\$script\n")
        rawRules.append("example.de##.ad-banner\n")
        val sb = FilterEngine.SnapshotBuilder()
        sb.addFilterStream("Stress", BufferedReader(StringReader(rawRules.toString())), allowDnsDomainBlocking = true)
        val snap = sb.build()
        engine.swapSnapshot(snap)
        assertTrue(snap.stats.totalDomainBlockRules >= 25_000)

        val threads = 8
        val perThread = 10_000
        val errors = java.util.concurrent.atomic.AtomicInteger(0)
        val blockedHits = java.util.concurrent.atomic.AtomicInteger(0)
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        val latch = java.util.concurrent.CountDownLatch(threads)
        val startNs = System.nanoTime()

        repeat(threads) { t ->
            pool.execute {
                try {
                    for (i in 0 until perThread) {
                        val idx = (t * perThread + i) % 25_000
                        val blocked = engine.checkDomain("sub.ad-node-$idx.tracker.example").blocked
                        if (blocked) blockedHits.incrementAndGet()
                        if (engine.checkDomain("safe.tracker.example").blocked) errors.incrementAndGet()
                        if (engine.checkDomain("clean-site-$idx.org").blocked) errors.incrementAndGet()
                    }
                } catch (_: Throwable) {
                    errors.incrementAndGet()
                } finally {
                    latch.countDown()
                }
            }
        }
        assertTrue("Stress test timed out", latch.await(15, java.util.concurrent.TimeUnit.SECONDS))
        pool.shutdownNow()
        val elapsedMs = (System.nanoTime() - startNs) / 1_000_000L
        assertEquals(0, errors.get())
        assertEquals(threads * perThread, blockedHits.get())
        assertTrue("240k concurrent domain lookups took too long: ${elapsedMs}ms", elapsedMs < 8_000L)

        // 2. DnsMessage.buildQuery round-trip + malformed/truncated packet fuzz safety
        val built = DnsMessage.buildQuery("api.example.com", DnsMessage.TYPE_A, txId = 0x50A1)
        val parsed = DnsMessage.parseQuery(built)
        assertNotNull(parsed)
        assertEquals("api.example.com", parsed!!.domain)
        assertEquals(DnsMessage.TYPE_A, parsed.qType)
        assertEquals(0x50A1, parsed.txId)

        val rng = java.util.Random(42)
        repeat(500) {
            val len = rng.nextInt(96)
            val junk = ByteArray(len)
            rng.nextBytes(junk)
            // Must never throw on arbitrary malformed UDP bytes
            DnsMessage.parseQuery(junk)
            DnsMessage.inspectResponse(junk)
            PacketCodec.parseUdpPacket(junk, junk.size)
        }
    }

    private fun buildSyntheticCnameResponse(rawQuery: ByteArray, cnameTarget: String): ByteArray {
        val out = ByteArrayOutputStream()
        // Copy header with QR=1, RA=1, ANCOUNT=1
        out.write(rawQuery[0].toInt()); out.write(rawQuery[1].toInt())
        out.write(0x81); out.write(0x80)
        out.write(0); out.write(1) // QDCOUNT=1
        out.write(0); out.write(1) // ANCOUNT=1
        out.write(0); out.write(0)
        out.write(0); out.write(0)
        out.write(rawQuery, 12, rawQuery.size - 12)
        // Answer RR: pointer 0xC00C, TYPE=CNAME (5), CLASS=IN (1), TTL=60
        out.write(0xC0); out.write(0x0C)
        out.write(0); out.write(5)
        out.write(0); out.write(1)
        out.write(0); out.write(0); out.write(0); out.write(60)
        val rdata = ByteArrayOutputStream()
        for (lbl in cnameTarget.split('.')) {
            val b = lbl.toByteArray(Charsets.US_ASCII)
            rdata.write(b.size)
            rdata.write(b)
        }
        rdata.write(0)
        val rdataBytes = rdata.toByteArray()
        out.write((rdataBytes.size ushr 8) and 0xFF)
        out.write(rdataBytes.size and 0xFF)
        out.write(rdataBytes)
        return out.toByteArray()
    }
}
