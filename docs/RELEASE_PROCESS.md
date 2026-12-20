# DIYTVOS Release Process Guide

---

## 📦 How to Publish a Release

1. **Increment Version**:
   - Update `versionCode` and `versionName` in `tv/build.gradle.kts`.
   - Update `CHANGELOG.md` with new features and fixes.
2. **Build Release APK**:
   - Run `./gradlew :tv:assembleRelease`.
3. **Generate SHA-256 Checksum**:
   - `sha256sum tv/build/outputs/apk/release/tv-release.apk`
4. **Create GitHub Release**:
   - Go to `https://github.com/tharunmkt/DIYTVOS/releases/new`.
   - Set Tag (e.g. `v1.0.0`).
   - Copy release notes from `CHANGELOG.md`.
   - Attach `tv-release.apk`.
   - Publish Release.
5. **Verify Update Center**:
   - Open DIYTVOS Update Center on TV and click **Check for Updates**.
