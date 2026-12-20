# DIYTVOS Extension Security Policy

1. **Sandboxing**: Extensions do not execute dynamic `.dex` or `.jar` bytecodes.
2. **Capability Grants**: Permissions (`DASHBOARD_WIDGET`, `THEME_ACCESS`, `CONTENT_PROVIDER`, `SMART_HOME_ACCESS`, `NETWORK_ACCESS`) must be explicitly approved by the user upon installation.
3. **Revocation**: Users can revoke capabilities or uninstall extensions at any time via **Control Center -> Extension Manager**.
