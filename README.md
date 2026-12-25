> Download and extract `smartcity-android-source.zip` to access the source files and run the setup below.

# SmartCity DigiBank for Android

A Java Android coursework prototype for simulated city services, built for CENG 403. It pairs an Android app with a local Node.js CityController; payments, chargers, gates and city services are simulated.

## Highlights

- Android UI with ViewModel/LiveData, Retrofit/OkHttp networking and Room persistence.
- Offline queue and cached transit passes; a local audit journal.
- Role checks, device authentication, location checks and signed commands in a controlled demo.
- Controller tests and design diagrams in `docs/`.

## Run locally

1. Open this folder in Android Studio. Install the required Android SDK and Node.js 22 or newer; the Gradle configuration uses Java 25.
2. In PowerShell run `./citycontroller/setup.ps1` to generate local test TLS credentials, then `node ./citycontroller/server.js`.
3. Run the Android app on an API 30+ emulator. Set the emulator location to latitude 39.9334, longitude 32.8597 and grant precise location. Rebuild after generating a certificate.
4. Use `resident / resident-demo` or `responder / responder-demo`. These accounts are for the local demonstration only.

## Verification and limitations

Run `node --test citycontroller/controller.test.js citycontroller/https.test.js` after setup. Android checks can be run using `./gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug` and, with an emulator, `./gradlew.bat :app:connectedDebugAndroidTest`.

The course report records successful emulator view and Room checks, but the recorded emulator sign-in could not reach the host controller; end-to-end actuation and offline reconciliation were not verified in that run. Local host timings are not handset or real-world availability measurements. This is an educational simulation, not a production banking or city-control system.
