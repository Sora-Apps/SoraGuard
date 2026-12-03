# Third-Party Notices & Attributions

SoraGuard is an independent, non-commercial open-source project and is **not affiliated with, endorsed by, or sponsored by** AdGuard Software Limited, HaGeZi, OISD, Cloudflare, Quad9, Mullvad, Google, or Samsung. All trademarks and brand names belong to their respective owners and are used purely descriptively to identify selectable filter lists or public DNS providers.

---

## Filter Lists

### AdGuard Filters & AdGuard DNS Filter
- **Author / Maintainer:** AdGuard Team
- **Sources:**
  - <https://github.com/AdguardTeam/AdGuardFilters>
  - <https://github.com/AdguardTeam/AdguardSDNSFilter>
- **License:** GNU General Public License v3.0 (GPL-3.0)
- **Bundled assets:** `adguard_dns.txt.gz`, `adguard_base.txt.gz`, `adguard_mobile.txt.gz`, `adguard_tracking.txt.gz`, `adguard_url_tracking.txt.gz`, `adguard_german.txt.gz`, `adguard_cookies.txt.gz`, `adguard_popups.txt.gz`

### HaGeZi DNS Blocklists
- **Author / Maintainer:** Gerd Zimmermann (HaGeZi)
- **Source:** <https://github.com/hagezi/dns-blocklists>
- **License:** GNU General Public License v3.0 (GPL-3.0)
- **Bundled asset:** `hagezi_tif_mini.txt.gz`
- **Optional downloadable lists:** HaGeZi Multi PRO (`pro.txt`), HaGeZi Native Samsung Telemetry (`native.samsung.txt`)

### OISD Blocklist (Optional, not bundled)
- **Author / Maintainer:** sjhgvr (OISD)
- **Source:** <https://oisd.nl/>
- **Note:** Not bundled inside the APK or repository; downloaded directly from OISD only if explicitly enabled by the user.

---

## Open-Source Libraries

| Library | Copyright / Maintainer | License |
| :--- | :--- | :--- |
| **AndroidX** (Core, Activity, Lifecycle, Compose, Material 3, Room, WorkManager, DataStore) | Google / The Android Open Source Project | Apache License 2.0 |
| **Kotlin Standard Library & Coroutines** | JetBrains s.r.o. | Apache License 2.0 |
| **OkHttp** (`com.squareup.okhttp3:okhttp`) | Square, Inc. | Apache License 2.0 |
| **Bouncy Castle** (`bcprov-jdk18on`, `bcpkix-jdk18on`) | Legion of the Bouncy Castle Inc. | MIT License |
| **JUnit 4** (unit tests only) | JUnit Contributors | Eclipse Public License 1.0 |

Full license texts:
- GNU GPL v3.0: see [`LICENSE`](./LICENSE)
- Apache License 2.0: <https://www.apache.org/licenses/LICENSE-2.0>
- MIT License: <https://opensource.org/licenses/MIT>
