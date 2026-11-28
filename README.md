# Answer Site Native Android App

Android Studio source project for the Answer Site native shell. It opens the existing website at:

`https://massage-to-you.github.io/Answer-site-/login.html`

The website and Firebase project are not modified by this Android project.

## Included

- Native Android Activity with WebView.
- JavaScript, DOM storage and cookies enabled for the existing web login/embedded content.
- Branded launch/loading screen and page loading progress.
- Network connectivity check with retry action.
- Android Back button navigates WebView history.
- Saves the last trusted Answer Site URL and scroll position.
- App label and launcher vector icon.
- WorkUp floating mini-window is intentionally not included in this base version; it should be added after core testing.
- GitHub Actions workflow to build a debug APK automatically.

## Build APK from GitHub (mobile-friendly)

1. Upload the **contents of this project folder** to the root of your `Answer-page` repository (not the outer `AnswerSiteNative` folder itself).
2. Commit the files to the `main` branch.
3. Open the repository on GitHub and select **Actions**.
4. Open **Build Answer Site APK**. If it has not run automatically, tap **Run workflow**.
5. When the run finishes successfully, open it and download the artifact named **Answer-Site-debug-APK**.
6. Extract the artifact ZIP; install `app-debug.apk` on your Android phone.

## Build with Android Studio

1. Open this project folder in Android Studio.
2. Allow Gradle sync to complete (Android Gradle Plugin 8.7.3, Kotlin 2.0.21, compile SDK 35).
3. Select **Build > Build Bundle(s) / APK(s) > Build APK(s)**.
4. Install the debug APK on an Android phone and test login, page navigation, embedded content, offline retry and app resume.

This archive contains source code, not a prebuilt APK. A successful build and real-device test are still required before release.
