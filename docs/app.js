(() => {
  "use strict";

  const REPO = "Sora-Apps/SoraGuard";
  const LATEST_API = `https://api.github.com/repos/${REPO}/releases/latest`;
  const RELEASES_API = `https://api.github.com/repos/${REPO}/releases?per_page=5`;

  const I18N = {
    de: {
      doc_title: "SoraGuard — Open-Source Android Werbeblocker, Privacy Shield & App-Firewall",
      nav_screenshots: "Screenshots",
      nav_features: "Funktionen",
      nav_compare: "Vergleich",
      nav_install: "Installation",
      nav_changelog: "Changelog",
      nav_faq: "FAQ",
      nav_download: "APK laden",
      hero_pill: "Open Source (GPLv3) · Android 8–15+ · 0 % Telemetrie",
      hero_title_1: "Systemweiter Werbe- & Trackerschutz –",
      hero_title_2: "100 % lokal auf deinem Android.",
      hero_sub: "SoraGuard blockiert Werbung, Tracker, Malware und CNAME-Cloaking über ein akkuschonendes lokales DNS-VPN mit verschlüsseltem DoH/DoT, optionalem HTTPS-Kosmetikfilter und App-Firewall — ganz ohne Root, ohne Cloud und ohne Konto.",
      hero_github: "Quellcode auf GitHub",
      download_btn: (v) => `SoraGuard ${v} herunterladen`,
      copy_short: "Kopieren",
      copied: "Kopiert ✓",
      copy_url: "URL kopieren",
      metric_cpu: "Leerlauf-CPU (Os.poll & Doze)",
      metric_local: "Lokal · Keine Cloud, kein Konto",
      metric_rules: "Eingebettete Regeln (549k+ optional)",
      metric_android: "Handy, Tablet, Google TV & Fire TV",
      shots_eyebrow: "Einblick in die App",
      shots_title: "Klar, modern & für jedes Display optimiert",
      shots_sub: "Aufgenommen auf echter Android-Hardware. Tippe auf einen Screenshot zum Vergrößern.",
      shot_1_t: "Schutz & Echtzeit-Seitenschutz",
      shot_1_s: "Kumiko-Schild, Abwehr nach Technik & Live-Seitenschutz.",
      shot_2_t: "8-Punkte-Selbsttest",
      shot_2_s: "Prüft VPN, DoH/DoT, Filter, Proxy & Akku-Freigabe live.",
      shot_3_t: "Aktivität & Live-Protokoll",
      shot_3_s: "7-/30-Tage-Kurve, Datenersparnis, Top-Tracker & Live-Log.",
      shot_4_t: "Regeln, Listen & App-Firewall",
      shot_4_s: "Schutzmodule, AdGuard/HaGeZi-Listen, Apps & eigene Regeln.",
      shots_lang_note: "Screenshots auf Deutsch — SoraGuard passt sich automatisch an deine Systemsprache an (Deutsch & Englisch).",
      feat_eyebrow: "Technik ohne Kompromisse",
      feat_title: "Alles drin für echten Datenschutz im Alltag",
      feat_sub: "Entwickelt für minimale Akkulast, hohe Stabilität auf Smartphones, Tablets, Google TV & Fire TV Sticks und volle Kontrolle.",
      f1_t: "Lokales DNS-VPN (gepooltes DoT & DoH)",
      f1_d: "Kernel-blockierende Os.poll()-Schleife (0,0 % Leerlauf-CPU) mit IPv4 & IPv6, TLS-Connection-Pooling für DoT, CNAME-Cloaking-Schutz, AdGuard/Cloudflare/Quad9/Mullvad oder eigenem DNS sowie automatischem SMS-/RCS-/VoWiFi-Bypass.",
      f2_t: "Lokaler HTTPS-Proxy & Stealth-Mode",
      f2_d: "Optionaler lokaler Proxy mit gerätespezifischer Root-CA (allowBackup=false) für Kosmetik-CSS im Browser, $removeparam-Tracking-Bereinigung, DNT/Sec-GPC, Referer-Kürzung und automatischem Pinning-Bypass für Banking-Apps.",
      f3_t: "Automatischer Echtzeit-Seitenschutz",
      f3_d: "Erkennt Login-Seiten, Shops/Kassen und Pflicht-Cookie-Wände live beim Surfen, pausiert dort Cookie-/Popup-Filter und zeigt direkt im Schutz-Tab in Echtzeit, welche App geschützt wurde.",
      f4_t: "Per-App-Firewall & Live-Protokoll",
      f4_d: "Steuere jede installierte App einzeln (Gefiltert, Ausgenommen, Gesperrt), verfolge DNS- und HTTPS-Anfragen live mit automatischer Burst-Bündelung (×N) und lege Ausnahmen mit einem Tipp an.",
      f5_t: "AdGuard- & HaGeZi-Filter + Tester",
      f5_d: "Kuratierte Listen inkl. überschneidungsfreier Cookie-Hinweise & Popups/Overlays, automatische WLAN-Updates per WorkManager, eigene AdGuard-Regeln und eingebauter Live-Regel- & URL-Tester.",
      f6_t: "Multi-Device, Widget & SHA-256-Updater",
      f6_d: "Optimiert für Smartphones, Tablets, Google TV & Amazon Fire TV Sticks (Leanback-Banner & D-Pad-Fokus), adaptives 4×1/2×1-Homescreen-Widget, Quick-Settings-Kachel und SHA-256-geprüfter In-App-Updater.",
      cmp_eyebrow: "Warum SoraGuard?",
      cmp_title: "Auf einen Blick verglichen",
      cmp_col_feat: "Eigenschaft",
      cmp_col_dns: "Reines Private DNS",
      cmp_col_cloud: "Cloud-VPN-Blocker",
      cmp_r1: "100 % lokal · kein Server / kein Konto",
      cmp_r2: "App-Firewall (Apps einzeln sperren/ausnehmen)",
      cmp_r3: "Browser-Kosmetikfilter & Tracking-Parameter ($removeparam)",
      cmp_r4: "Automatischer Login-, Shop- & Cookie-Wand-Schutz",
      cmp_r5: "Live-Protokoll, 7-/30-Tage-Statistik & 8-Punkte-Selbsttest",
      cmp_r6: "Kostenlos, werbefrei & 0 Telemetrie",
      cmp_yes_local: "Ja (GPLv3)",
      cmp_ext_dns: "Externer Resolver",
      cmp_cloud_srv: "Server + Abo",
      cmp_yes: "Ja",
      cmp_yes_opt: "Ja (optional)",
      cmp_no: "Nein",
      cmp_part: "Teils",
      cmp_limited: "Begrenzt",
      cmp_free: "100 % kostenlos",
      cmp_paid: "Oft kostenpflichtig",
      inst_eyebrow: "In 2 Minuten startklar",
      inst_title: "Schnelle Installation auf jedem Android-Gerät",
      s1_t: "Signierte APK herunterladen",
      s1_d: "Lade die Universal-APK direkt oben über GitHub Releases herunter (SHA-256-Prüfsumme und Signatur sind offen verifizierbar) und installiere sie.",
      s2_t: "Einrichtungs-Assistent folgen",
      s2_d: "Öffne SoraGuard, aktiviere Akku-Freigabe & VPN-Schutz im geführten Assistenten – danach läuft der Schutz stabil im Hintergrund.",
      s3_t: "Selbsttest & optionaler HTTPS-Filter",
      s3_d: "Prüfe alle 8 Schutzpunkte live im Dashboard. Für Browser-Kosmetikfilter kannst du optional deine lokale Root-CA unter Setup installieren.",
      obt_title: "Du nutzt Obtainium?",
      obt_desc: "Füge einfach die GitHub-URL in Obtainium ein, um neue SoraGuard-Releases automatisch neben dem In-App-Updater zu verfolgen.",
      chg_eyebrow: "Aktive Entwicklung",
      chg_title: "Aktuelle Releases & Änderungen",
      chg_sub: "Automatisch synchronisiert mit den offiziellen GitHub Releases.",
      faq_title: "Häufige Fragen",
      q1_q: "Warum ist SoraGuard nicht im Google Play Store?",
      q1_a: "Google erlaubt im Play Store keine systemweiten Werbeblocker, die Werbung in anderen Apps und Browsern filtern. Deshalb wird SoraGuard komplett offen mit Quellcode und signierten APKs direkt über GitHub Releases verteilt.",
      q2_q: "Warum zeigt Android beim Installieren eine Warnung („Unbekannte Quelle“ / Play Protect)?",
      q2_a: "Das ist der normale Android-Sicherheitshinweis für jede App außerhalb des Play Store. Falls Google Play Protect nachfragt, tippe einfach auf „App scannen“ (dauert ca. 1–2 Sek.) oder wähle unter „Weitere Details“ → „Ohne Scan installieren“. Jede SoraGuard-APK ist mit demselben Release-Schlüssel signiert und per SHA-256 & GPLv3-Quellcode verifizierbar.",
      q3_q: "Sammelt SoraGuard Daten oder läuft mein Traffic über fremde Server?",
      q3_a: "Nein. Das lokale VPN läuft ausschließlich auf deinem Smartphone – es gibt keine SoraGuard-Server, kein Konto und 0 % Telemetrie. DNS-Anfragen gehen nur direkt verschlüsselt (DoH/DoT) an den von dir gewählten DNS-Anbieter (z. B. AdGuard, Cloudflare, Quad9 oder Mullvad).",
      q4_q: "Wie hoch ist der Akkuverbrauch?",
      q4_a: "Extrem gering: SoraGuard nutzt eine echte Kernel-blockierende Os.poll()-Schleife mit 0,0 % Leerlauf-CPU und vollem Android-Doze-Standby. Das lokale VPN verbraucht nur dann minimal Strom, wenn tatsächlich neue DNS-Anfragen gestellt werden.",
      q5_q: "Brauche ich den lokalen HTTPS-Proxy und die Root-CA zwingend?",
      q5_a: "Nein – der DNS- & CNAME-Schutz funktioniert sofort ohne CA-Zertifikat und blockiert bereits den Großteil aller Werbung und Tracker. Der optionale HTTPS-Proxy + lokal erzeugte Root-CA (allowBackup=false) lohnt sich zusätzlich, wenn du leere Werbeboxen und Tracking-Parameter direkt in Browsern entfernen möchtest.",
      q6_q: "Wie bleibe ich auf dem neuesten Stand?",
      q6_a: "SoraGuard prüft automatisch gegen offizielle GitHub Releases (HTTPS + SHA-256 + Signaturprüfung) und informiert dich genau einmal pro neuer Version per Pop-up und Benachrichtigung. Alternativ kannst du SoraGuard auch bequem über Obtainium aktualisieren.",
      foot_privacy: "Datenschutz (PRIVACY.md)",
      foot_license: "Lizenz (GPL-3.0)",
      foot_transparency: "Transparenzhinweis: SoraGuard wird von Sora-Apps konzipiert, gesteuert und auf echter Android-Hardware getestet; die Code-Umsetzung erfolgt KI-gestützt. Der gesamte Quellcode liegt offen unter GNU GPLv3. Diese Website setzt 0 Cookies und nutzt kein Tracking.",
      foot_disclaimer: "Unabhängiges, nicht-kommerzielles Open-Source-Projekt ohne Verbindung zu AdGuard, HaGeZi, OISD, Cloudflare, Quad9 oder Mullvad."
    },
    en: {
      doc_title: "SoraGuard — Open-Source Android Privacy Shield, Ad Blocker & App Firewall",
      nav_screenshots: "Screenshots",
      nav_features: "Features",
      nav_compare: "Compare",
      nav_install: "Install",
      nav_changelog: "Changelog",
      nav_faq: "FAQ",
      nav_download: "Get APK",
      hero_pill: "Open Source (GPLv3) · Android 8–15+ · Zero Telemetry",
      hero_title_1: "System-wide ad & tracker blocking –",
      hero_title_2: "100% on-device for Android.",
      hero_sub: "SoraGuard blocks ads, trackers, malware, and CNAME cloaking through a battery-friendly local DNS VPN with encrypted DoH/DoT, an optional local HTTPS cosmetic proxy, and a per-app firewall — no root, no cloud, no account.",
      hero_github: "Source on GitHub",
      download_btn: (v) => `Download SoraGuard ${v}`,
      copy_short: "Copy",
      copied: "Copied ✓",
      copy_url: "Copy URL",
      metric_cpu: "Idle CPU (Os.poll & Doze)",
      metric_local: "On-device · No cloud, no account",
      metric_rules: "Bundled rules (549k+ optional)",
      metric_android: "Phone, Tablet, Google TV & Fire TV",
      shots_eyebrow: "Inside the App",
      shots_title: "Clean, modern & responsive on every display",
      shots_sub: "Captured on real Android hardware. Tap any screenshot to enlarge.",
      shot_1_t: "Shield & Live Site Protection",
      shot_1_s: "Kumiko shield, defense breakdown & live site protection.",
      shot_2_t: "8-Point Self-Test",
      shot_2_s: "Live verification of VPN, DoH/DoT, filters, proxy & battery.",
      shot_3_t: "Activity & Live Log",
      shot_3_s: "7/30-day dual chart, saved data, top trackers & live log.",
      shot_4_t: "Rules, Lists & App Firewall",
      shot_4_s: "Protection modules, AdGuard/HaGeZi lists, apps & custom rules.",
      shots_lang_note: "Screenshots shown in German — SoraGuard automatically adapts to your device language (English & German).",
      feat_eyebrow: "Built Without Compromises",
      feat_title: "Everything you need for everyday privacy",
      feat_sub: "Engineered for minimal battery drain and rock-solid reliability across smartphones, tablets, Google TV & Fire TV Sticks.",
      f1_t: "Local DNS VPN (Pooled DoT & DoH)",
      f1_d: "Kernel-blocking Os.poll() loop (0.0% idle CPU) with IPv4 & IPv6, persistent DoT TLS connection pooling, CNAME cloaking protection, AdGuard/Cloudflare/Quad9/Mullvad or custom resolvers, plus automatic SMS/RCS/VoWiFi carrier bypass.",
      f2_t: "Local HTTPS Proxy & Stealth Mode",
      f2_d: "Optional local proxy with a device-unique Root CA (allowBackup=false) for browser cosmetic CSS hiding, $removeparam tracking cleanup, DNT/Sec-GPC, referer trimming, and auto certificate-pinning bypass for banking apps.",
      f3_t: "Real-Time Automatic Site Protection",
      f3_d: "Automatically detects Login pages, Shops/Checkouts, and mandatory Cookie walls while browsing, pauses cosmetic/popup interference, and displays protected apps live in the Shield tab.",
      f4_t: "Per-App Firewall & Live Log",
      f4_d: "Control every installed app individually (Filtered, Bypassed, Blocked), inspect live DNS & HTTPS requests with burst coalescing (×N), and add 1-tap allow/block rules.",
      f5_t: "AdGuard & HaGeZi Filters + Tester",
      f5_d: "Curated lists including non-overlapping Cookie Notices & Popups/Overlays, automatic Wi-Fi updates via WorkManager, custom AdGuard rules, and a built-in live rule & URL tester.",
      f6_t: "Multi-Device, Widget & SHA-256 Updater",
      f6_d: "Built for smartphones, tablets, Google TV & Amazon Fire TV Sticks (Leanback banner & D-Pad focus), adaptive 4×1/2×1 homescreen widget, Quick Settings tile, and SHA-256 verified in-app updater.",
      cmp_eyebrow: "Why SoraGuard?",
      cmp_title: "At-a-glance comparison",
      cmp_col_feat: "Capability",
      cmp_col_dns: "Private DNS Only",
      cmp_col_cloud: "Cloud VPN Blocker",
      cmp_r1: "100% local · no server / no account",
      cmp_r2: "Per-app firewall (bypass / block apps)",
      cmp_r3: "Browser cosmetic CSS & tracking params ($removeparam)",
      cmp_r4: "Automatic Login, Shop & Cookie-Wall protection",
      cmp_r5: "Live traffic log, 7/30-day stats & 8-point Self-Test",
      cmp_r6: "Free, ad-free & zero telemetry",
      cmp_yes_local: "Yes (GPLv3)",
      cmp_ext_dns: "External resolver",
      cmp_cloud_srv: "Server + subscription",
      cmp_yes: "Yes",
      cmp_yes_opt: "Yes (optional)",
      cmp_no: "No",
      cmp_part: "Partial",
      cmp_limited: "Limited",
      cmp_free: "100% free",
      cmp_paid: "Usually paid",
      inst_eyebrow: "Ready in 2 Minutes",
      inst_title: "Quick installation on any Android device",
      s1_t: "Download the signed APK",
      s1_d: "Grab the universal APK directly from GitHub Releases above (openly verifiable via SHA-256 checksum & signing certificate) and install it.",
      s2_t: "Follow the guided setup",
      s2_d: "Open SoraGuard and complete the quick setup wizard for battery exemption and VPN protection — then it runs reliably in the background.",
      s3_t: "Run Self-Test & optional HTTPS filter",
      s3_d: "Verify all 8 live protection checks on the Dashboard. For browser cosmetic hiding, optionally install your on-device Root CA under Setup.",
      obt_title: "Using Obtainium?",
      obt_desc: "Simply add the GitHub URL in Obtainium to track official SoraGuard releases automatically alongside the built-in updater.",
      chg_eyebrow: "Active Development",
      chg_title: "Latest Releases & Changelog",
      chg_sub: "Automatically synced with official GitHub Releases.",
      faq_title: "Frequently Asked Questions",
      q1_q: "Why isn't SoraGuard on the Google Play Store?",
      q1_a: "Google Play policies prohibit system-wide ad blockers that filter ads inside other apps and browsers. SoraGuard is distributed openly with full source code and signed APKs directly via GitHub Releases.",
      q2_q: "Why does Android show an \"Unknown app\" or Play Protect prompt during install?",
      q2_a: "That is Android's standard prompt for any APK installed outside Google Play. If Play Protect asks, simply tap \"Scan app\" (~1–2s) or expand \"More details\" → \"Install without scanning\". Every SoraGuard APK is signed with the same release key and verifiable with published SHA-256 checksums and public GPLv3 source code.",
      q3_q: "Does SoraGuard collect data or route my traffic through remote servers?",
      q3_a: "No. The local VPN runs strictly on your smartphone — there are no SoraGuard servers, no accounts, and zero telemetry. DNS queries only go directly encrypted (DoH/DoT) to your chosen DNS provider (e.g., AdGuard, Cloudflare, Quad9, or Mullvad).",
      q4_q: "How much battery does it use?",
      q4_a: "Minimal: SoraGuard uses a true kernel-blocking Os.poll() loop with 0.0% idle CPU and full Android Doze sleep. The local VPN only wakes briefly when apps actually send new DNS requests.",
      q5_q: "Do I have to use the local HTTPS proxy and Root CA?",
      q5_a: "No — DNS & CNAME blocking work immediately without a CA certificate and already block the vast majority of ads and trackers. The optional HTTPS proxy + on-device Root CA (allowBackup=false) adds browser cosmetic CSS hiding and tracking parameter cleanup.",
      q6_q: "How do I receive updates?",
      q6_a: "SoraGuard automatically checks official GitHub Releases (HTTPS + SHA-256 + signature verification) and notifies you once per new version via an in-app pop-out and notification. You can also update via Obtainium.",
      foot_privacy: "Privacy Policy (PRIVACY.md)",
      foot_license: "License (GPL-3.0)",
      foot_transparency: "Development transparency: SoraGuard is designed, directed, and tested on real Android devices by Sora-Apps with AI-assisted coding. All source code is publicly available under GNU GPLv3. This website uses 0 cookies and zero tracking.",
      foot_disclaimer: "Independent, non-commercial open-source project not affiliated with AdGuard, HaGeZi, OISD, Cloudflare, Quad9, or Mullvad."
    }
  };

  let currentLang = "de";
  let latestVersionTag = "v1.0.0";
  let latestMeta = { sizeMb: 6.72, date: "2026-12-03" };
  let cachedReleases = [];

  function detectInitialLang() {
    try {
      const saved = localStorage.getItem("soraguard_lang");
      if (saved === "de" || saved === "en") return saved;
    } catch (_) {}
    const navLang = (navigator.language || "en").toLowerCase();
    return navLang.startsWith("de") ? "de" : "en";
  }

  function formatMetaText() {
    const sizeStr = currentLang === "de"
      ? `${latestMeta.sizeMb.toFixed(1).replace(".", ",")} MB`
      : `${latestMeta.sizeMb.toFixed(1)} MB`;
    return `Universal APK · ${sizeStr} · ${latestMeta.date}`;
  }

  const FALLBACK_RELEASES = [
    {
      name: "SoraGuard v1.0.0",
      tag_name: "v1.0.0",
      published_at: "2026-12-03",
      html_url: `https://github.com/${REPO}/releases/tag/v1.0.0`,
      bullets_de: [
        "Erstes stabiles Release von SoraGuard: 100 % lokaler Open-Source-Werbeblocker, Tracker-/Malware-Schutz & App-Firewall für Smartphones, Tablets, Google TV & Fire TV (Android 8–15+).",
        "Systemweites DNS-VPN (IPv4 & IPv6, 0,0 % Leerlauf-CPU), gepooltes DoT & DoH, CNAME-Cloaking-Schutz & 4-Tab-Oberfläche (Schutz, Aktivität, Regeln, Setup).",
        "Über 460.000 eingebettete AdGuard- & HaGeZi-Regeln (549.000+ mit optionalen Listen), URL-Bereinigung ($removeparam), Echtzeit-Seitenschutz & optionaler HTTPS-Kosmetikproxy.",
        "Per-App-Firewall, 8-Punkte-Selbsttest, adaptives 4×1/2×1-Homescreen-Widget, Android-TV-Support (Leanback + D-Pad) & signierter SHA-256-In-App-Updater."
      ],
      bullets_en: [
        "Initial stable release of SoraGuard: 100% on-device open-source ad, tracker & malware blocker with per-app firewall for smartphones, tablets, Google TV & Fire TV (Android 8–15+).",
        "System-wide local DNS VPN (IPv4 & IPv6, 0.0% idle CPU), pooled DoT & DoH, CNAME cloaking protection & streamlined 4-tab UI (Shield, Activity, Rules, Setup).",
        "460,000+ bundled AdGuard & HaGeZi rules (549,000+ with optional lists), $removeparam URL cleanup, live Automatic Site Protection & optional HTTPS cosmetic proxy.",
        "Per-app firewall, live 8-point Self-Test, adaptive 4×1/2×1 homescreen widget, Android TV support (Leanback + D-Pad) & SHA-256 verified in-app updater."
      ]
    }
  ];

  function renderFallbackChangelog() {
    const list = document.getElementById("changelog-list");
    if (!list) return;
    list.textContent = "";
    for (const rel of FALLBACK_RELEASES) {
      const card = document.createElement("article");
      card.className = "release-card";
      const head = document.createElement("div");
      head.className = "release-card-head";
      const link = document.createElement("a");
      link.className = "release-tag";
      link.href = rel.html_url;
      link.target = "_blank";
      link.rel = "noopener noreferrer";
      link.textContent = rel.name;
      const date = document.createElement("span");
      date.className = "release-date";
      date.textContent = rel.published_at;
      head.append(link, date);
      card.append(head);

      const ul = document.createElement("ul");
      ul.className = "release-bullets";
      const bullets = currentLang === "en" ? rel.bullets_en : rel.bullets_de;
      for (const b of bullets) {
        const li = document.createElement("li");
        li.textContent = b;
        ul.append(li);
      }
      card.append(ul);
      list.append(card);
    }
  }

  function applyLanguage(lang) {
    currentLang = lang === "en" ? "en" : "de";
    document.documentElement.lang = currentLang;
    const dict = I18N[currentLang];
    document.title = dict.doc_title;

    document.querySelectorAll("[data-i18n]").forEach((el) => {
      const key = el.getAttribute("data-i18n");
      if (dict[key] && typeof dict[key] === "string") {
        el.textContent = dict[key];
      }
    });

    const dlLabel = document.getElementById("hero-download-label");
    if (dlLabel) dlLabel.textContent = dict.download_btn(latestVersionTag);

    const metaEl = document.getElementById("release-meta-text");
    if (metaEl) metaEl.textContent = formatMetaText();

    document.querySelectorAll(".lang-btn").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.lang === currentLang);
    });

    if (cachedReleases.length > 0) {
      renderChangelogCards(cachedReleases);
    } else {
      renderFallbackChangelog();
    }

    try {
      localStorage.setItem("soraguard_lang", currentLang);
    } catch (_) {}
  }

  function extractSha256(bodyText) {
    if (!bodyText) return null;
    const m = bodyText.match(/SHA-256[^a-fA-F0-9]{1,12}([a-fA-F0-9]{64})/);
    if (m) return m[1].toLowerCase();
    const fallback = bodyText.match(/\b([a-fA-F0-9]{64})\b/);
    return fallback ? fallback[1].toLowerCase() : null;
  }

  function compareSemver(a, b) {
    const pa = String(a || "").replace(/^v/i, "").split(".").map((n) => parseInt(n, 10) || 0);
    const pb = String(b || "").replace(/^v/i, "").split(".").map((n) => parseInt(n, 10) || 0);
    const len = Math.max(pa.length, pb.length);
    for (let i = 0; i < len; i++) {
      const diff = (pa[i] || 0) - (pb[i] || 0);
      if (diff !== 0) return diff;
    }
    return 0;
  }

  function parseReleaseBullets(bodyText, lang) {
    if (!bodyText) return [];
    const lines = bodyText.split(/\r?\n/);
    const buckets = { de: [], en: [], other: [] };
    let section = "other";

    for (const raw of lines) {
      const t = raw.trim();
      if (/^#{2,4}\s+/.test(t)) {
        if (/verification|verifizierung|installation/i.test(t)) {
          section = "skip";
        } else if (/deutsch|änderungen|neuerungen/i.test(t)) {
          section = "de";
        } else if (/english/i.test(t)) {
          section = "en";
        } else if (/^#{2,3}\s+/.test(t) && /changes|highlights/i.test(t)) {
          section = "en";
        }
        continue;
      }
      if (section === "skip") continue;

      const isTopLevelBullet = /^[-*]\s+/.test(raw);
      const isNestedBullet = /^\s+[-*]\s+/.test(raw);
      if (isTopLevelBullet) {
        const clean = t
          .slice(2)
          .replace(/\*\*/g, "")
          .replace(/\*([^*]+)\*/g, "$1")
          .replace(/`/g, "")
          .trim();
        if (
          clean &&
          !/^(APK|APK Size|SHA-256|SHA256|Signing Cert|Package|Build|In-App & Obtainium)\b/i.test(clean)
        ) {
          buckets[section].push(clean);
        }
      } else if (isNestedBullet && buckets[section].length > 0) {
        const lastIdx = buckets[section].length - 1;
        if (buckets[section][lastIdx].endsWith(":")) {
          const sub = t
            .slice(2)
            .replace(/\*\*/g, "")
            .replace(/\*([^*]+)\*/g, "$1")
            .replace(/`/g, "")
            .trim();
          if (sub) {
            buckets[section][lastIdx] = `${buckets[section][lastIdx]} ${sub}`;
          }
        }
      }
    }

    const preferred = lang === "en"
      ? (buckets.en.length ? buckets.en : buckets.other.length ? buckets.other : buckets.de)
      : (buckets.de.length ? buckets.de : buckets.other.length ? buckets.other : buckets.en);
    return preferred.slice(0, 4).map((b) => b.replace(/:\s*$/, ""));
  }

  function renderChangelogCards(releases) {
    const list = document.getElementById("changelog-list");
    if (!list || !releases || releases.length === 0) return;
    if (compareSemver(releases[0].tag_name, latestVersionTag) < 0) return;

    const validReleases = releases.slice(0, 4);
    list.textContent = "";
    for (const rel of validReleases) {
      const card = document.createElement("article");
      card.className = "release-card";

      const head = document.createElement("div");
      head.className = "release-card-head";

      const link = document.createElement("a");
      link.className = "release-tag";
      link.href = rel.html_url || `https://github.com/${REPO}/releases`;
      link.target = "_blank";
      link.rel = "noopener noreferrer";
      link.textContent = rel.name || rel.tag_name || "Release";

      const date = document.createElement("span");
      date.className = "release-date";
      date.textContent = (rel.published_at || "").slice(0, 10);

      head.append(link, date);
      card.append(head);

      const bullets = parseReleaseBullets(rel.body, currentLang);
      if (bullets.length > 0) {
        const ul = document.createElement("ul");
        ul.className = "release-bullets";
        for (const b of bullets) {
          const li = document.createElement("li");
          li.textContent = b;
          ul.append(li);
        }
        card.append(ul);
      }

      list.append(card);
    }
  }

  async function loadLiveReleases() {
    try {
      const headers = { Accept: "application/vnd.github+json" };
      const [latestRes, listRes] = await Promise.all([
        fetch(LATEST_API, { headers }).catch(() => null),
        fetch(RELEASES_API, { headers }).catch(() => null)
      ]);

      const latestFromEndpoint = latestRes && latestRes.ok ? await latestRes.json() : null;
      const listRaw = listRes && listRes.ok ? await listRes.json() : [];
      const releases = Array.isArray(listRaw) ? listRaw.filter((r) => !r.draft) : [];

      if (latestFromEndpoint && !releases.some((r) => r.tag_name === latestFromEndpoint.tag_name)) {
        releases.unshift(latestFromEndpoint);
      }

      const candidate = latestFromEndpoint || releases.find((r) => !r.prerelease) || releases[0];
      if (candidate && candidate.tag_name && compareSemver(candidate.tag_name, latestVersionTag) >= 0) {
        const apkAsset = (candidate.assets || []).find((a) => /\.apk$/i.test(a.name || ""));
        latestVersionTag = candidate.tag_name;

        if (apkAsset && apkAsset.browser_download_url) {
          const heroBtn = document.getElementById("hero-download-btn");
          const hdrBtn = document.getElementById("header-download-btn");
          if (heroBtn) heroBtn.href = apkAsset.browser_download_url;
          if (hdrBtn) hdrBtn.href = apkAsset.browser_download_url;
          if (apkAsset.size > 0) {
            latestMeta.sizeMb = apkAsset.size / (1024 * 1024);
          }
        }
        if (candidate.published_at) {
          latestMeta.date = candidate.published_at.slice(0, 10);
        }

        const sha = extractSha256(candidate.body);
        if (sha) {
          const shaBtn = document.getElementById("copy-sha-btn");
          const shaShort = document.getElementById("sha-short");
          if (shaBtn) shaBtn.dataset.sha = sha;
          if (shaShort) shaShort.textContent = `${sha.slice(0, 8)}…${sha.slice(-8)}`;
        }

        applyLanguage(currentLang);
      }

      // Render live changelog cards safely with textContent only (only if API is up to date)
      cachedReleases = releases;
      renderChangelogCards(cachedReleases);
    } catch (_) {
      // Static fallback stays cleanly visible
    }
  }

  function wireCopy(buttonId, getText, labelTargetId, defaultKey) {
    const btn = document.getElementById(buttonId);
    if (!btn) return;
    let resetTimer = null;
    btn.addEventListener("click", async () => {
      const value = getText(btn);
      if (!value) return;
      try {
        await navigator.clipboard.writeText(value);
        const target = labelTargetId ? document.getElementById(labelTargetId) : btn;
        if (target) {
          target.textContent = I18N[currentLang].copied;
          if (resetTimer) clearTimeout(resetTimer);
          resetTimer = setTimeout(() => {
            target.textContent = I18N[currentLang][defaultKey];
            resetTimer = null;
          }, 1800);
        }
      } catch (_) {}
    });
  }

  function wireLightbox() {
    const modal = document.getElementById("lightbox");
    const img = document.getElementById("lightbox-img");
    const cap = document.getElementById("lightbox-caption");
    const closeBtn = document.getElementById("lightbox-close");
    if (!modal || !img || !cap || !closeBtn) return;

    let lastFocused = null;
    const close = () => {
      modal.hidden = true;
      document.body.style.overflow = "";
      img.removeAttribute("src");
      if (lastFocused && typeof lastFocused.focus === "function") {
        lastFocused.focus();
      }
      lastFocused = null;
    };

    document.querySelectorAll("[data-lightbox]").forEach((btn) => {
      btn.addEventListener("click", () => {
        lastFocused = btn;
        img.src = btn.getAttribute("data-lightbox") || "";
        cap.textContent = currentLang === "de"
          ? (btn.getAttribute("data-caption-de") || "")
          : (btn.getAttribute("data-caption-en") || "");
        modal.hidden = false;
        document.body.style.overflow = "hidden";
        closeBtn.focus();
      });
    });

    closeBtn.addEventListener("click", close);
    modal.addEventListener("click", (e) => {
      if (e.target === modal) close();
    });
    document.addEventListener("keydown", (e) => {
      if (e.key === "Escape" && !modal.hidden) close();
    });
  }

  document.addEventListener("DOMContentLoaded", () => {
    document.querySelectorAll(".lang-btn").forEach((btn) => {
      btn.addEventListener("click", () => applyLanguage(btn.dataset.lang));
    });
    applyLanguage(detectInitialLang());
    wireCopy("copy-sha-btn", (el) => el.dataset.sha || "", "sha-copy-state", "copy_short");
    wireCopy("copy-obt-btn", () => `https://github.com/${REPO}`, null, "copy_url");
    wireLightbox();
    loadLiveReleases();
  });
})();
