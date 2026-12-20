# DIYTVOS Community Marketplace Architecture

The DIYTVOS Community Marketplace is designed around a **Provider-Based Repository Architecture**.

---

## 🏗️ Architecture Design

1. **Decoupled Provider Interface (`CommunityEngine.kt`)**: The in-app marketplace connects to a provider interface fetching from GitHub HTTP JSON endpoints, allowing backend providers to be swapped seamlessly.
2. **Local Caching Layer**: Metadata and catalog indexes are cached locally in SharedPreferences (`diytvos_community_prefs`) to support offline operation.
3. **Integration with `PluginEngine.kt`**: Downloading or importing an extension validates the manifest against Extension API v2.0 and registers it safely into the launcher runtime.
