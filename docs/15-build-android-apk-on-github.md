# Build the Android APK on GitHub

Ghostpad has a GitHub Actions workflow that installs the Android SDK in a temporary cloud runner, builds the debug APK, and keeps it available to download for 14 days.

## Start a build

1. Create a repository on GitHub. Choose public if you want GitHub-hosted Actions to be free without using a private repository allowance. A public repository makes its source code visible to everyone. Private repositories use the free usage allowance on the GitHub account.
2. Upload the complete contents of this project folder. Keep the `.github/workflows/android-apk.yml` file and the entire `android` folder in the repository.
3. Open the repository's **Actions** tab.
4. Select **Build Android APK**, then **Run workflow**.
5. Open the completed run and download **ghostpad-debug-apk** from the **Artifacts** section. The APK file is named `Ghostpad-debug.apk`.
6. Transfer the APK to the Android phone, open it, and allow installation from that browser or file manager if Android asks.

The workflow builds `Ghostpad-debug.apk` from the Android app. It runs when Android files change too. This debug APK is for personal installation and testing, not a Play Store release. A successful build does not verify that the app works on a physical phone.
