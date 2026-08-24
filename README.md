# ScreenCast

Android telefon -> Android TV / Xiaomi TV Box ekran yansıtma prototipi.

## Modüller
- `sender`: Android telefon uygulaması.
- `receiver`: Android TV / TV Box uygulaması.

## GitHub Actions
Repository kökünde `gradlew` bulunur. Workflow önce Gradle 8.7'yi kurar, ardından `./gradlew assembleDebug` çalıştırır.

Her push'ta otomatik build yapılır. Ayrıca **Actions -> Build ScreenCast APKs -> Run workflow** ile manuel çalıştırılabilir.

Build sonunda iki artifact oluşur:
- `ScreenCast-Sender-debug`
- `ScreenCast-Receiver-debug`

## Klasör yapısı
```text
ScreenCast/
├── .github/workflows/build-app.yml
├── gradlew
├── gradlew.bat
├── gradle/wrapper/gradle-wrapper.properties
├── build.gradle.kts
├── settings.gradle.kts
├── sender/
└── receiver/
```

> Not: `gradlew` burada CI için hafif bir launcher olarak kullanılır; GitHub Actions Gradle 8.7'yi `gradle/actions/setup-gradle` ile sağlar.
