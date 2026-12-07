# Tea Kap Orders — Android prototype

This is a native Android **offline demonstration**, not a live order receiver. It contains no login screen, menu browser, menu editing or upcoming orders. It uses a placeholder three-leaf icon, not the original logo asset. No live Supabase data is read or changed; no real sales or payments are created. Demo orders are held in memory and reset on process restart; settings persist. Background/locked-screen order delivery requires a secure backend integration and Android notification/foreground-service or push implementation. The alarm in this build loops only while its process is alive, and Android may suspend it. The printer supports paired classic Bluetooth SPP ESC/POS raster printers, assumed 384-dot printable width; actual model compatibility and physical output need testing. Receipts are marked SAMPLE and contain placeholder customer data. Demo sales are session totals, not live daily/monthly reports.

## Build
Use JDK 17, Gradle 8.9 and Android SDK platform 35 with build-tools 35.0.0. Run `gradle :app:assembleDebug` from the project root. A manual GitHub Actions workflow is included: upload the project contents to a separate repository, then run Actions → Build Tea Kap demo APK → Run workflow; download the TeaKap-demo-APK artifact after a successful build. No APK has been compiled in the current environment.

## Try the prototype
Open Settings → Simulate New Order. Accept it to stop the alarm (unless other new orders remain), edit delivery fee, preview receipt, confirm demo payment, mark ready, and complete. Zero fee is omitted from receipt. Settings include volume, silent mode, vibration, a five-second test alarm and paired Bluetooth printer setup. Pair printer in Android Bluetooth settings first. App never exposes real customer or sales data. 

## Before production
Obtain the deployed `teakap-api` source and its current request/response contract. Implement secure per-device authorization with revocation and encrypted token storage (no recurring login screen), server-validated order status and fees, idempotent payment confirmation, authoritative sales and receipt numbering, persistent order history, and push/background alarms. Verify app against a staging backend, including multiple simultaneous orders, network loss, permission denial, screen lock, printer pairing and receipt formatting. Do not embed a Supabase service-role key or bypass authorization. Existing websites must remain unchanged.

Branding: saved Tea Kap green three-leaf artwork is integrated in the app header and launcher icon (including adaptive icon). Launcher label: Tea Kap. This is source-only, not a compiled APK.
