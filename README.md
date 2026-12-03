# SoraGuard

**On-Device Privacy Shield, Ad/Tracker Blocker & App Firewall for Android**  
**Lokaler Privacy- & Werbeschutz sowie App-Firewall für Android**

[![Latest Release](https://img.shields.io/github/v/release/Sora-Apps/SoraGuard?style=flat-square&color=0EA5E9)](https://github.com/Sora-Apps/SoraGuard/releases/latest)
[![Downloads](https://img.shields.io/github/downloads/Sora-Apps/SoraGuard/total?style=flat-square&color=10B981)](https://github.com/Sora-Apps/SoraGuard/releases)
[![Android 8-15+](https://img.shields.io/badge/Android-8.0--15%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://github.com/Sora-Apps/SoraGuard/releases/latest)
[![Obtainium Ready](https://img.shields.io/badge/Obtainium-Ready-7C3AED?style=flat-square)](https://github.com/ImranR98/Obtainium)
[![License: GPL-3.0](https://img.shields.io/github/license/Sora-Apps/SoraGuard?style=flat-square&color=3B82F6)](./LICENSE)
[![Zero Telemetry](https://img.shields.io/badge/Telemetry-Zero%20%7C%20100%25%20Local-6366F1?style=flat-square)](./PRIVACY.md)

[Website](https://sora-apps.github.io/SoraGuard/) · [English](#english) · [Deutsch](#deutsch) · [Download Latest APK](https://github.com/Sora-Apps/SoraGuard/releases/latest) · [Discussions](https://github.com/Sora-Apps/SoraGuard/discussions)

---

## Screenshots

<p align="center">
  <img src="./docs/screenshots/01-dashboard.png" alt="SoraGuard Dashboard" width="23%" />
  &nbsp;
  <img src="./docs/screenshots/02-selftest.png" alt="SoraGuard 8-Point Self-Test (100%)" width="23%" />
  &nbsp;
  <img src="./docs/screenshots/03-stats.png" alt="SoraGuard Statistics & Analytics" width="23%" />
  &nbsp;
  <img src="./docs/screenshots/04-filters.png" alt="SoraGuard Filter Engine" width="23%" />
</p>
<p align="center">
  <sub><em>Shown in German — SoraGuard automatically adapts to your device language (English &amp; German).</em></sub>
</p>

---

## English

A standalone, system-wide ad, tracker, and malware blocker with a per-app firewall for Android 8.0–15+ (API 26–35, Universal APK, no root, no cloud, no account, no telemetry). Automatically adapts to your system language (**English / German**).

### Key Features
- **System-Wide Local DNS VPN (IPv4 & IPv6, No Root):** Ultra-efficient kernel-blocking `Os.poll()` `VpnService` (**0.0% idle CPU**, full Android Doze sleep) with multi-OEM system bypass (SMS, RCS, IMS, VoWiFi, eSIM, and Link to Windows).
- **Encrypted DNS (DoH & DoT):** Built-in presets for AdGuard DNS (Unfiltered / Default), Cloudflare, Quad9, Mullvad, or any custom resolver (`https://`, `tls://`, IPv4/IPv6), plus `0.0.0.0 / ::` or `NXDOMAIN` blocking modes.
- **CNAME Cloaking Protection:** Automatically detects and blocks disguised first-party trackers inside DNS CNAME chains.
- **Up-to-Date Filter Lists + Auto-Updates (`WorkManager`):**
  - Bundled AdGuard & HaGeZi filter lists plus non-overlapping **AdGuard Cookie Notices** (with scroll-unlock) & **AdGuard Popups & Overlays**, optional curated lists (HaGeZi Multi PRO, OISD Small, HaGeZi Samsung Telemetry), and custom `https://` filter URLs.
  - Custom AdGuard-style rules (`||domain.com^`, `@@||allowed.com^`, `site.com##.ad`) with a built-in live rule & URL tester.
- **Local HTTPS Filter Proxy, Per-Device Root CA & Automatic Site Protection:**
  - Generates a unique 2048-bit RSA Root CA certificate (`SoraGuard_Root_CA.crt`) strictly on-device (`allowBackup="false"` — never leaves your phone).
  - URL filtering, hardened cosmetic CSS injection, `$removeparam` tracking cleanup, Stealth Mode (`DNT`, `Sec-GPC`, referer trimming, `X-Client-Data` stripping), and automatic certificate-pinning bypass.
  - **Automatic Site Protection:** Automatically detects Login, Shop/Checkout, and mandatory Cookie/Consent walls while browsing and pauses cosmetic/param interference on those pages — with clear individual ON/OFF toggles.
- **Per-App Firewall & Coalesced Live Traffic Log:**
  - Control every app individually (*Filtered*, *Bypassed*, *Blocked*) with real-time per-app traffic inspection, automatic burst coalescing (`×N` badge for rapid SDK retries), and 1-tap allow/block rules.
- **Activity Hub, Smart Recommendations & 8-Point Self-Test:**
  - Unified **Activity** tab combining 7/30-day dual-line charts, Top 10 blocked trackers & apps, estimated data/time saved, and the grouped live traffic log.
  - **Smart 1-Click Recommendations**, automatic **Android Private DNS conflict detection**, a live **8-point Self-Test**, Quick Settings tile, and an adaptive `4×1`/`2×1` homescreen widget.
- **Multi-Device UI (Phone, Tablet, Google TV & Fire TV) & Built-In Updater:**
  - Refined matte Obsidian Dark & Porcelain Light Material 3 UI across smartphones, foldables, tablets, **Google TV / Android TV** (Leanback launcher, vector TV banner, D-Pad focus rings, responsive side `NavigationRail`, TV-native DNS/CNAME setup), and **Amazon Fire TV Sticks** (Fire OS 7/8).
  - Checks official `Sora-Apps/SoraGuard` GitHub Releases over HTTPS with streaming SHA-256 & signature verification, automatic once-per-version in-app update pop-out, and a battery-friendly 1× background notification (or update directly via **Obtainium**).

### Installation
1. Download the latest `SoraGuard-v1.0.0.apk` from [GitHub Releases](https://github.com/Sora-Apps/SoraGuard/releases/latest) (or add `https://github.com/Sora-Apps/SoraGuard` in **Obtainium** for automatic release tracking) and install it on your Android device.
2. Open **SoraGuard**, follow the guided setup, and enable protection.
3. Run the **Self-Test** on the Dashboard to verify all 8 protection checks.
4. *(Optional)* For browser cosmetic filtering, export your device-unique `SoraGuard_Root_CA.crt` under **Setup → HTTPS Filtering** and install it in Android's Security settings.

### Building From Source
- **Build & verify a signed release APK** (using your local `keystore/soraguard-release.jks` + `keystore.properties`):
  ```powershell
  .\gradlew.bat clean testDebugUnitTest lintDebug assembleRelease
  ```
- **Override the default in-app update source (optional):**
  ```powershell
  .\gradlew.bat assembleRelease -PsoraguardUpdateUrl="Sora-Apps/SoraGuard"
  ```
- **Generate `update.json` & `.sha256` for GitHub Releases:**
  ```powershell
  .\scripts\create-update-manifest.ps1 `
    -ApkPath ".\SoraGuard-v1.0.0.apk" `
    -VersionCode 1 `
    -VersionName "1.0.0" `
    -ApkUrl "https://github.com/Sora-Apps/SoraGuard/releases/download/v1.0.0/SoraGuard-v1.0.0.apk" `
    -Changelog "- SoraGuard v1.0.0"
  ```

> **Note:** `keystore/soraguard-release.jks` and `keystore.properties` are excluded via `.gitignore`. Always keep your release signing key strictly local and backed up securely.

---

## Deutsch

Eigenständiger, systemweiter Werbe-, Tracker- und Malware-Blocker mit App-Firewall für Android 8.0–15+ (API 26–35, Universal-APK, ohne Root, ohne Cloud, ohne Konto, ohne Telemetrie). Die App passt sich automatisch an deine Systemsprache an (**Deutsch / Englisch**).

### Hauptfunktionen
- **Systemweiter lokaler DNS-VPN-Schutz (IPv4 & IPv6, ohne Root):** Extrem akkuschonendes `Os.poll()`-`VpnService` (**0,0 % Leerlauf-CPU**, voller Android-Doze-Standby) mit Multi-OEM-System-Bypass (SMS, RCS, IMS, VoWiFi, eSIM & Link zu Windows).
- **Verschlüsseltes DNS (DoH & DoT):** AdGuard DNS (Ungefiltert / Standard), Cloudflare, Quad9, Mullvad oder beliebiger eigener Server (`https://`, `tls://`, IPv4/IPv6) + `0.0.0.0 / ::` oder `NXDOMAIN`.
- **CNAME-Cloaking-Schutz:** Erkennt und blockiert versteckte First-Party-Tracker automatisch in DNS-Antworten.
- **Tagesaktuelle Filterlisten + Auto-Update (`WorkManager`):**
  - Eingebettete AdGuard- & HaGeZi-Filterlisten plus überschneidungsfreie **AdGuard Cookie-Hinweise** (mit Scroll-Entsperrung) & **AdGuard Popups & Overlays**, optionale Zusatzlisten (HaGeZi Multi PRO, OISD Small, HaGeZi Samsung-Telemetrie) & eigene `https://`-Filterlisten.
  - Eigene AdGuard-Regeln (`||domain.com^`, `@@||allowed.com^`, `site.com##.ad`) inkl. Live-Regel- & URL-Tester.
- **Lokaler HTTPS-Filter-Proxy, gerätespezifische Root-CA & Automatischer Seitenschutz:**
  - Erzeugt lokal auf jedem Gerät ein eigenes 2048-Bit-RSA-Root-CA-Zertifikat (`SoraGuard_Root_CA.crt`, `allowBackup="false"` — verlässt das Gerät niemals).
  - URL-Filterung, gehärtete Kosmetik-CSS-Injektion, `$removeparam`-Tracking-Bereinigung, Stealth-Mode (`DNT`, `Sec-GPC`, Referer-Kürzung, `X-Client-Data` strippen) & automatischer Pinning-Bypass.
  - **Automatischer Seitenschutz:** Erkennt Login-Seiten, Shop & Kasse sowie Pflicht-Cookie-Wände (z. B. PUR-Abo) beim Surfen automatisch und pausiert dort Cookie-/Popup-Eingriffe — jede Kategorie einzeln mit klarem AN/AUS-Schalter steuerbar.
- **App-Firewall & gebündeltes Echtzeit-Protokoll:**
  - Jede App einzeln steuerbar (*Gefiltert*, *Ausgenommen*, *Gesperrt*) + Live-Traffic-Log mit automatischer Burst-Bündelung (`×N`-Badge bei SDK-Wiederholungen) und 1-Klick-Regeln.
- **Aktivitäts-Hub, Smarte Empfehlungen & 8-Punkte-Selbsttest:**
  - Vereinter **Aktivität**-Tab mit 7-/30-Tage-Dual-Kurve, Top-10-Trackern & Top-10-Apps, gespartem Datenvolumen/Ladezeit sowie gebündeltem Live-Protokoll.
  - **Smarte 1-Klick-Empfehlungen**, automatische Erkennung von **Android Private DNS**-Konflikten, Live-**8-Punkte-Selbsttest**, Schnelleinstellungs-Kachel und adaptives `4×1`/`2×1`-Homescreen-Widget.
- **Multi-Device-Design (Handy, Tablet, Google TV & Fire TV) & In-App-Updater:**
  - Aufgeräumtes mattes Obsidian-Dark- & Porcelain-Light-Design für Smartphones, Foldables, Tablets, **Google TV / Android TV** (Leanback-Launcher, Vektor-TV-Banner, D-Pad-Fokusring, seitliche `NavigationRail`, TV-DNS-Modus) sowie **Amazon Fire TV Sticks** (Fire OS 7/8).
  - Prüft offizielle `Sora-Apps/SoraGuard`-GitHub-Releases per HTTPS inkl. SHA-256- & Signaturprüfung, automatischem einmaligen Update-Pop-up beim App-Start sowie akkuschonender 1×-Hintergrund-Benachrichtigung (oder direkt per **Obtainium**).

### Installation
1. Aktuelle `SoraGuard-v1.0.0.apk` unter [GitHub Releases](https://github.com/Sora-Apps/SoraGuard/releases/latest) herunterladen (oder `https://github.com/Sora-Apps/SoraGuard` in **Obtainium** eintragen) und auf dem Android-Gerät installieren.
2. **SoraGuard** öffnen, den geführten Einrichtungs-Assistenten durchlaufen und den Schutz aktivieren.
3. Im Dashboard den **Selbsttest** starten, um alle 8 Schutzprüfungen live zu verifizieren.
4. *(Optional)* Für Browser-Kosmetikfilter unter **Setup → HTTPS-Filterung** das lokale `SoraGuard_Root_CA.crt`-Zertifikat speichern und in den Android-Sicherheitseinstellungen installieren.

---

## License, Privacy & Disclaimer / Lizenz, Datenschutz & Hinweis

- **License / Lizenz:** GNU General Public License v3.0 ([`LICENSE`](./LICENSE))
- **Privacy Policy / Datenschutz:** 100% on-device, zero telemetry, no developer servers / 100 % lokal, keine Telemetrie, keine Server ([`PRIVACY.md`](./PRIVACY.md))
- **Third-Party Notices / Drittanbieter-Lizenzen:** [`THIRD_PARTY_NOTICES.md`](./THIRD_PARTY_NOTICES.md)
- **Development Transparency / Transparenzhinweis:** SoraGuard is designed, directed, and tested on real Android devices by Sora-Apps with AI-assisted coding. All source code is publicly available under GPLv3 — independent reviews, audits, and feedback are always welcome. / SoraGuard wird von Sora-Apps konzipiert, gesteuert und auf echter Android-Hardware getestet; die Code-Umsetzung erfolgt KI-gestützt. Der gesamte Quellcode liegt offen unter GPLv3 — unabhängige Reviews, Audits und Feedback sind jederzeit willkommen.
- **Disclaimer / Hinweis:** SoraGuard is an independent, non-commercial open-source project and is not affiliated with AdGuard, HaGeZi, OISD, Cloudflare, Quad9, or Mullvad. / SoraGuard ist ein unabhängiges, nicht-kommerzielles Open-Source-Projekt ohne Verbindung zu AdGuard, HaGeZi, OISD, Cloudflare, Quad9 oder Mullvad.
