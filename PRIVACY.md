# Datenschutzerklärung / Privacy Policy — SoraGuard

*Stand / Last updated: 2026-12-02*

---

## Deutsch

### 1. Grundsatz: 100 % lokal auf deinem Gerät
**SoraGuard** ist ein lokal arbeitender Werbe-, Tracker- und Netzwerkschutz für Android.
- **Keine eigenen Server:** Die Entwickler von SoraGuard betreiben keine Backend-Server und empfangen **keinerlei Daten** von deiner App.
- **Kein Konto, keine Werbung, keine Telemetrie:** SoraGuard erhebt, speichert, übermittelt oder verkauft **keine** personenbezogenen Daten, keine Nutzungsstatistiken und keine Absturzberichte.
- **Lokale Speicherung:** Alle Einstellungen, eigenen Regeln, Filterlisten, das Live-Protokoll, Statistiken (7/30 Tage) sowie dein optionales lokales Root-CA-Zertifikat verbleiben **ausschließlich im privaten Speicher deines Smartphones**.

### 2. Wann stellt SoraGuard selbst Netzwerkverbindungen her?
SoraGuard sendet Daten ausschließlich dann nach außen, wenn die jeweilige Funktion aktiv ist:
1. **DNS-Auflösung (DoH / DoT / UDP):** Erlaubte DNS-Anfragen werden direkt an den **von dir gewählten DNS-Anbieter** (z. B. AdGuard DNS, Cloudflare, Quad9, Mullvad oder deinen eigenen Server) weitergeleitet. Dabei gilt die Datenschutzerklärung des jeweiligen DNS-Anbieters.
2. **Filterlisten-Updates:** Bei manueller oder automatischer Aktualisierung lädt SoraGuard die ausgewählten Filterlisten direkt von deren offiziellen Quellen (z. B. AdGuard, HaGeZi, OISD oder deinen eigenen URLs).
3. **Optionaler In-App-Updater:** Offizielle Releases prüfen über HTTPS gegen `Sora-Apps/SoraGuard` (GitHub Releases) mit SHA-256- & Signaturprüfung. Unter *Setup → App-Updates* kannst du die automatische Prüfung jederzeit deaktivieren — dann erfolgen keinerlei automatische Update-Abfragen.

### 3. Lokales VPN & optionales Root-CA-Zertifikat
- SoraGuard nutzt Androids `VpnService`-API ausschließlich für einen **lokalen** Tunnel auf deinem Gerät – dein Datenverkehr wird **nicht** über fremde VPN-Server geleitet.
- Das optionale Root-CA-Zertifikat für die HTTPS-Tiefenfilterung wird individuell und zufällig auf deinem Gerät erzeugt und verlässt das Gerät niemals.

### 4. Löschen deiner Daten
Du kannst alle Statistiken jederzeit in der App unter **Setup → Blockier-Statistiken zurücksetzen** löschen oder durch Deinstallation von SoraGuard sämtliche lokal gespeicherten Daten vollständig entfernen.

---

## English

### 1. Core Principle: 100% On-Device
**SoraGuard** is a local ad, tracker, and privacy shield for Android.
- **No developer servers:** The developers of SoraGuard operate no backend servers and receive **no data** from your installation.
- **No accounts, no ads, no telemetry:** SoraGuard does not collect, transmit, share, or sell any personal data, analytics, or crash reports.
- **Local storage only:** All settings, custom rules, filter lists, live traffic logs, 7/30-day statistics, and your optional local Root CA certificate stay **strictly in private storage on your device**.

### 2. External Network Connections Made by SoraGuard
SoraGuard only connects to external servers for features you enable:
1. **DNS Resolution (DoH / DoT / UDP):** Allowed DNS queries are forwarded directly to the **DNS provider you select** (e.g. AdGuard DNS, Cloudflare, Quad9, Mullvad, or a custom server). That provider's privacy policy applies.
2. **Filter List Updates:** When updating filter lists manually or automatically, SoraGuard downloads them directly from their official upstream hosts (e.g. AdGuard, HaGeZi, OISD, or custom URLs you add).
3. **Optional In-App Updater:** Official releases check `Sora-Apps/SoraGuard` on GitHub Releases over HTTPS with SHA-256 & signature verification. You can disable automatic update checks anytime under *Setup → App Updates* — when disabled, no automatic update requests are made.

### 3. Local VPN & Optional Root CA Certificate
- SoraGuard uses Android's `VpnService` API strictly to create a **local on-device tunnel**; your traffic is **never** routed through remote VPN servers.
- The optional Root CA certificate used for HTTPS cosmetic filtering is generated uniquely on your device and never leaves it.

### 4. Deleting Your Data
You can clear all statistics anytime via **Setup → Reset blocking statistics**, or completely remove all local data by uninstalling SoraGuard.
