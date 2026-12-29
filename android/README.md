# Daglog Native Android-app (vergrendeld scherm / broekzak)

Deze map bevat de complete **native Kotlin + Jetpack Compose Android-app** van Daglog.
In tegenstelling tot een browser/PWA gebruikt deze app een echte **Android Foreground Service (`foregroundServiceType="microphone"`)** met `PARTIAL_WAKE_LOCK`, zodat opnames de hele dag doorlopen terwijl je telefoon vergrendeld in je broekzak zit.

## APK bouwen vanaf een Chromebook (zonder Android Studio!)
Omdat Android Studio erg zwaar is op een Chromebook, zit er een kant-en-klare cloud-build bij in `.github/workflows/build-android.yml`:

1. Koppel dit project met **GitHub** (knop rechtsboven / in de zijbalk) en push je code naar een eigen GitHub-repository.
2. Open die repository op je Chromebook in Chrome en ga naar het tabblad **Actions**.
3. Klik links op **Build Daglog Android APK** en daarna rechts op **Run workflow** (of wacht tot de automatische run klaar is).
4. Zodra er een groen vinkje staat, klik je op de run en download je onder **Artifacts** het bestand **`daglog-android-apk`** (pak de `.zip` uit voor `app-debug.apk`).
5. Zet `app-debug.apk` op je Android-telefoon (bijv. via Google Drive of Quick Share) en tik erop om te installeren (sta eenmalig *"Onbekende apps installeren"* toe).
6. Open Daglog → tik op **Batterijbesparing uitschakelen** → geef microfoon- en meldingentoestemming.
7. Controleer onder **Bestanden** de **Server-URL** (standaard ingesteld op jouw gepubliceerde Daglog-URL).

> Tip voor Samsung / Xiaomi / OnePlus: zet in de Android-appinstellingen de batterij voor Daglog op **Onbeperkt** zodat het toestel de achtergrondservice niet tussentijds sluit.
