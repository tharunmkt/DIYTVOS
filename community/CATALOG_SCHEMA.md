# DIYTVOS Catalog JSON Schema

All catalog entries in `community/catalog/index.json` must conform to the following schema specification.

---

## 📄 Extension Schema

```json
{
  "id": "ext_unique_identifier",
  "name": "Extension Display Name",
  "version": "1.0.0",
  "minLauncherApi": 2.0,
  "category": "THEME",
  "developer": "Developer Name",
  "developerGithub": "https://github.com/developer",
  "description": "Full description of extension capabilities.",
  "downloadUrl": "https://raw.githubusercontent.com/...",
  "sizeKb": 15,
  "iconGlyph": "🎨",
  "rating": 4.9,
  "reviewCount": 10,
  "capabilities": ["THEME_ACCESS"]
}
```
