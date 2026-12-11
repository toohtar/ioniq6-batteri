# Ioniq 6 Batteri

Android-app som leser batteri- og ladedata fra Hyundai Ioniq 6 (E-GMP) via en
Bluetooth LE OBD2-dongle. Ingen Bluelink-konto eller abonnement trengs, og ingen
data sendes ut av telefonen.

## Hva appen viser

- Ladenivå (det bilen viser og BMS-verdien), batterihelse (SOH)
- Effekt, spenning og strøm, også live under lading
- Batteritemperatur min/maks og innløpstemperatur
- Cellespenning min/maks, avvik i mV og alle cellene i et rutenett
- 12V-batterispenning, kilometerstand, totalt ladet og brukt energi
- Ladelogg: hver økt lagres med kWh, tid, SoC fra/til, maks effekt og laveste batteritemperatur

## Sikkerhet

Appen **leser bare**. All kommunikasjon går gjennom `SafeCommands`, som bare slipper
gjennom oppsett av donglen (AT-kommandoer) og UDS-tjeneste `0x22` (les data).
Skriving, koding, nullstilling og testmodus blokkeres i koden og er dekket av tester.

## Dongle

Bruk en dongle med **Bluetooth LE** og automatisk dvale, for eksempel vLinker MC+
eller OBDLink CX. Klassiske Bluetooth-dongler (SPP) støttes ikke ennå. Trekk ut
donglen hvis bilen skal stå lenge, for å spare 12V-batteriet.

## Bygge appen

**Alternativ A, Android Studio på Mac:**
1. Installer Android Studio fra developer.android.com/studio.
2. Velg *Open* og åpne denne mappen. Vent til Gradle-synk er ferdig.
3. Slå på *Utvikleralternativer* og *USB-feilsøking* på telefonen, koble den til Macen og trykk *Run*.

**Alternativ B, GitHub:** Legg prosjektet i et privat GitHub-repo. Arbeidsflyten i
`.github/workflows/build.yml` kjører testene og bygger en APK som kan lastes ned
fra fanen *Actions* og installeres på telefonen.

## Første test i bilen

1. Sett donglen i OBD-porten (under dashbordet på førersiden) og slå på bilen.
2. Åpne appen, trykk *Finn dongle* og velg donglen (vises med fet skrift).
3. Sammenlign SoC, SOH og cellespenninger med Car Scanner. Avvik meldes inn, så
   justeres byteposisjonene i `obd-core/.../EgmpDecoder.kt`.

## Struktur

- `obd-core/`: ren Kotlin uten Android. ELM327/ISO-TP, dekoding, ladeøkter og sikkerhetssperre, med enhetstester (`./gradlew :obd-core:test`).
- `app/`: Android-appen (Jetpack Compose) med Bluetooth LE-tilkobling, skjermbilder og lagring av ladelogg.

Byteposisjonene for BMS-data er hentet fra OVMS sin åpne Ioniq 5-modul
(`vehicle_hyundai_ioniq5/src/hif_can_poll.cpp`). Ioniq 6 bruker samme batteristyring,
men verdiene er ikke testet i en Ioniq 6 ennå.
