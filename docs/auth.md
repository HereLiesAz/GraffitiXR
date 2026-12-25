# Authentication & Security

## 1. No User Accounts
GraffitiXR has no accounts.
* There is no Login screen.
* There is no Sign Up.
* There are no User IDs.

## 2. No Remote Servers
The project runs no backend, and nothing is authenticated against one. The app still uses the network (ARCore Cloud
Anchors, the launch update check, LAN co-op); see [`en/PRIVACY_POLICY.md`](en/PRIVACY_POLICY.md).

## 3. Local Encryption
* **Current State:** Project files (`.gxr`) are standard ZIP archives. They are not encrypted.
* **Future Plan:** If user demand exists, we may implement AES-256 encryption for the `.gxr` files to protect proprietary artwork sketches on shared devices.

---
*Documentation updated on 2026-03-17 during website redesign and Stencil generation integration phase.*
