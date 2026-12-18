# Privacy Policy (Pocket Music Remote)

Last Updated: December 19, 2026  
Developer: N4231  
Application: **Pocket Music Remote** (Android / Wear OS, `com.n4231.bluetoothlemusicremotecontroller`)

---

## 1. Overview
Pocket Music Remote ("the App") respects your privacy and is designed to protect your personal information.  
The App operates **completely offline via direct peer-to-peer Bluetooth Low Energy (BLE)** communication and does not use internet access. We do not collect, transmit, store, or share any personal data or usage analytics on external servers.

---

## 2. Information Stored Locally
The App does not collect any data on external servers.  
To provide its core functionality, only the following preferences are stored **strictly on your device (local storage)**:

- Selected app role (Controller or Receiver)
- Bluetooth display name and MAC address of receiver devices paired through the App
- App preferences (such as auto-reconnect and auto-start on boot)

All locally stored settings remain solely on your device and are permanently deleted when you uninstall the App or clear its app data.

---

## 3. Permissions and How They Are Used
The App requests only the permissions necessary to provide wireless Bluetooth music remote control:

1. **Bluetooth Permissions (Nearby Devices / Scan, Connect, Advertise)**
   - Used to discover, pair, and communicate directly between your Controller device and Receiver device over BLE.
2. **Location Permission (Android 6.0–11 only)**
   - Required by legacy Android OS versions solely to scan for nearby BLE devices. The App never reads, records, or transmits your geographic location (GPS).
3. **Notification Access (Receiver Mode only)**
   - Used exclusively to read active media session metadata (track title, artist, album, artwork, playback state, and queue) and execute playback controls on the Receiver device.
   - The App never reads, stores, or transmits personal notifications such as messages or emails.
4. **Notifications & Foreground Service Permissions**
   - Used to display ongoing standby and live media control notifications and keep BLE communication active in the background.
5. **Battery Optimization Exemption & Run at Startup (Optional)**
   - Used to prevent the OS from terminating background BLE standby while the Receiver device is sleeping inside a bag.
6. **Wear OS Companion Sync (Optional)**
   - Synchronizes playback state, album artwork, and remote commands locally between your paired Android phone and Wear OS watch.

---

## 4. Third-Party Sharing, Advertising, and Analytics
- The App does not share any data with third parties.
- The App contains **no advertising SDKs, no analytics trackers, and no external crash-reporting services**.

---

## 5. Children's Privacy
Because the App does not collect any personal information, it does not knowingly collect personal data from children under 13 or users of any age.

---

## 6. Changes to This Privacy Policy
We may update this Privacy Policy from time to time to reflect app updates or legal requirements. Any changes will be posted on this page with an updated effective date.

---

## 7. Contact
If you have any questions about this Privacy Policy, please contact the developer:

- Developer: N4231
- GitHub: https://github.com/N4231/Bluetooth_LE_Music_Remote_Controller
- Developer Privacy Policy Site: https://sites.google.com/view/n4231-privacypolicy
