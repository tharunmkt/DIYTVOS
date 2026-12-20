# DIYTVOS Update Center Guide

DIYTVOS includes a built-in Update Center connected to official GitHub Releases.

---

## 🔍 How Updates Work

1. **Check for Updates**: DIYTVOS queries `https://api.github.com/repos/tharunmkt/DIYTVOS/releases` for the latest published tag.
2. **Version Comparison**: Compares tag semver (e.g. `v1.0.0`) and build code against the installed package version.
3. **Download**: Downloads compatible `.apk` assets into app-specific external storage (`Android/data/com.example.diytvos/files/Download`).
4. **Validation**: Inspects downloaded package archive header (`packageName` matching `com.example.diytvos` and version verification).
5. **Installation**: Prompts native package installer via Android `FileProvider`.
